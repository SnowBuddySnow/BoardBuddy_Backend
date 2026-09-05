#!/usr/bin/env bash

set -Eeuo pipefail
umask 077

readonly MYSQL_CONTAINER="${MYSQL_CONTAINER:-boardbuddy-mysql}"
readonly BACKEND_CONTAINER="${BACKEND_CONTAINER:-boardbuddy-backend}"
readonly BACKUP_LOCAL_DIR="${BACKUP_LOCAL_DIR:-/var/lib/boardbuddy-backup}"
readonly BACKUP_LOCAL_RETENTION_DAYS="${BACKUP_LOCAL_RETENTION_DAYS:-3}"
readonly BACKUP_SCHEMA_DIR="${BACKUP_SCHEMA_DIR:-/opt/boardbuddy/schema-current}"
readonly BACKUP_METRICS_FILE="${BACKUP_METRICS_FILE:-}"
readonly BACKUP_LOCK_FILE="${BACKUP_LOCK_FILE:-/opt/boardbuddy/.deploy.lock}"

require_command() {
  command -v "$1" >/dev/null 2>&1 || {
    echo "ERROR: required command is unavailable: $1" >&2
    exit 1
  }
}

require_variable() {
  local name="$1"
  if [[ -z "${!name:-}" ]]; then
    echo "ERROR: required environment variable is unset: ${name}" >&2
    exit 1
  fi
}

write_metric() {
  local success="$1"
  local completed_at="$2"
  local last_success_at="$3"

  [[ -n "${BACKUP_METRICS_FILE}" ]] || return 0
  install -d -m 0755 "$(dirname "${BACKUP_METRICS_FILE}")"
  local metrics_tmp
  metrics_tmp="$(mktemp "${BACKUP_METRICS_FILE}.XXXXXX")"
  {
    echo '# HELP boardbuddy_backup_last_run_success Whether the most recent R2 backup completed successfully.'
    echo '# TYPE boardbuddy_backup_last_run_success gauge'
    printf 'boardbuddy_backup_last_run_success{environment="%s"} %s\n' "${BOARD_BUDDY_ENVIRONMENT}" "${success}"
    echo '# HELP boardbuddy_backup_last_run_timestamp_seconds Unix timestamp of the most recent backup attempt.'
    echo '# TYPE boardbuddy_backup_last_run_timestamp_seconds gauge'
    printf 'boardbuddy_backup_last_run_timestamp_seconds{environment="%s"} %s\n' "${BOARD_BUDDY_ENVIRONMENT}" "${completed_at}"
    echo '# HELP boardbuddy_backup_last_success_timestamp_seconds Unix timestamp of the most recent successful R2 backup.'
    echo '# TYPE boardbuddy_backup_last_success_timestamp_seconds gauge'
    printf 'boardbuddy_backup_last_success_timestamp_seconds{environment="%s"} %s\n' "${BOARD_BUDDY_ENVIRONMENT}" "${last_success_at}"
  } > "${metrics_tmp}"
  chmod 0644 "${metrics_tmp}"
  mv "${metrics_tmp}" "${BACKUP_METRICS_FILE}"
}

for command_name in age docker flock gzip jq rclone sha256sum stat; do
  require_command "${command_name}"
done

for variable_name in \
  BOARD_BUDDY_ENVIRONMENT \
  R2_ACCESS_KEY_ID \
  R2_BUCKET \
  R2_ENDPOINT \
  R2_SECRET_ACCESS_KEY \
  BACKUP_AGE_RECIPIENT; do
  require_variable "${variable_name}"
done

if [[ ! "${BOARD_BUDDY_ENVIRONMENT}" =~ ^[a-z0-9][a-z0-9-]*$ ]]; then
  echo 'ERROR: BOARD_BUDDY_ENVIRONMENT must contain only lowercase letters, digits, and hyphens.' >&2
  exit 1
fi

if [[ ! "${BACKUP_LOCAL_RETENTION_DAYS}" =~ ^[0-9]+$ ]]; then
  echo 'ERROR: BACKUP_LOCAL_RETENTION_DAYS must be a non-negative integer.' >&2
  exit 1
fi

if [[ "${R2_ENDPOINT}" != https://*.r2.cloudflarestorage.com ]]; then
  echo 'ERROR: R2_ENDPOINT must be an HTTPS Cloudflare R2 S3 endpoint.' >&2
  exit 1
fi

if [[ ! "${R2_BUCKET}" =~ ^[a-z0-9][a-z0-9.-]*[a-z0-9]$ ]]; then
  echo 'ERROR: R2_BUCKET is not a valid bucket name.' >&2
  exit 1
fi

if [[ ! -d "${BACKUP_SCHEMA_DIR}" ]]; then
  echo "ERROR: Atlas schema directory does not exist: ${BACKUP_SCHEMA_DIR}" >&2
  exit 1
fi

install -d -m 0700 "${BACKUP_LOCAL_DIR}"
install -d -m 0755 "$(dirname "${BACKUP_LOCK_FILE}")"
exec 9>"${BACKUP_LOCK_FILE}"
if ! flock -n 9; then
  echo 'ERROR: another BoardBuddy backup or deployment is already running.' >&2
  exit 1
fi

readonly STARTED_AT="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
readonly TIMESTAMP="$(date -u +%Y%m%dT%H%M%SZ)"
readonly R2_PREFIX="${R2_PREFIX:-boardbuddy/${BOARD_BUDDY_ENVIRONMENT}/mysql}"
readonly WORK_DIR="$(mktemp -d "${BACKUP_LOCAL_DIR}/.backup-${TIMESTAMP}.XXXXXX")"

last_success_at=0
if [[ -n "${BACKUP_METRICS_FILE}" && -f "${BACKUP_METRICS_FILE}" ]]; then
  last_success_at="$(awk '/^boardbuddy_backup_last_success_timestamp_seconds/ { print $2 }' "${BACKUP_METRICS_FILE}" | tail -1)"
  last_success_at="${last_success_at:-0}"
fi

backup_succeeded=0
cleanup() {
  local status=$?
  if [[ "${backup_succeeded}" -ne 1 ]]; then
    write_metric 0 "$(date -u +%s)" "${last_success_at}" || true
  fi
  rm -rf -- "${WORK_DIR}"
  exit "${status}"
}
trap cleanup EXIT

database_name="$(docker exec "${MYSQL_CONTAINER}" sh -lc 'printf %s "$MYSQL_DATABASE"')"
if [[ ! "${database_name}" =~ ^[A-Za-z0-9_]+$ ]]; then
  echo 'ERROR: MySQL database name contains unsupported characters.' >&2
  exit 1
fi
mysql_version="$(docker exec "${MYSQL_CONTAINER}" sh -lc \
  'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u"$MYSQL_USER" "$MYSQL_DATABASE" --batch --skip-column-names -e "SELECT VERSION();"')"
if [[ -z "${mysql_version}" || "${mysql_version}" == *$'\n'* ]]; then
  echo 'ERROR: could not read a valid MySQL server version.' >&2
  exit 1
fi

table_names=()
while IFS= read -r table_name; do
  table_names+=("${table_name}")
done < <(
  docker exec "${MYSQL_CONTAINER}" sh -lc \
    'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u"$MYSQL_USER" "$MYSQL_DATABASE" --batch --skip-column-names -e "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE() AND table_type = CHAR(66,65,83,69,32,84,65,66,76,69) AND table_name <> CHAR(102,108,121,119,97,121,95,115,99,104,101,109,97,95,104,105,115,116,111,114,121) ORDER BY table_name;"'
)

if [[ "${#table_names[@]}" -eq 0 ]]; then
  echo 'ERROR: no application base tables were found to back up.' >&2
  exit 1
fi

for table_name in "${table_names[@]}"; do
  if [[ ! "${table_name}" =~ ^[A-Za-z0-9_]+$ ]]; then
    echo 'ERROR: a discovered MySQL table name contains unsupported characters.' >&2
    exit 1
  fi
done

app_revision="$(docker exec "${BACKEND_CONTAINER}" sh -lc 'printf %s "${APP_REVISION:-unknown}"')"
safe_revision="$(printf '%s' "${app_revision}" | tr -cd 'A-Za-z0-9._-' | cut -c1-64)"
safe_revision="${safe_revision:-unknown}"

schema_files=("${BACKUP_SCHEMA_DIR}"/*.sql)
if [[ ! -e "${schema_files[0]}" ]]; then
  echo 'ERROR: Atlas schema directory contains no SQL files.' >&2
  exit 1
fi
if [[ ! -f "${BACKUP_SCHEMA_DIR}/REVISION" ]]; then
  echo 'ERROR: Atlas schema snapshot has no REVISION marker.' >&2
  exit 1
fi
schema_revision="$(tr -d '\r\n' < "${BACKUP_SCHEMA_DIR}/REVISION")"
if [[ ! "${schema_revision}" =~ ^[A-Za-z0-9._-]{1,64}$ ]]; then
  echo 'ERROR: Atlas schema REVISION marker is invalid.' >&2
  exit 1
fi
schema_sha256="$({
  for schema_file in "${schema_files[@]}"; do
    printf '%s\0' "$(basename "${schema_file}")"
    cat "${schema_file}"
  done
} | sha256sum | awk '{print $1}')"

readonly OBJECT_BASENAME="boardbuddy-${BOARD_BUDDY_ENVIRONMENT}-${TIMESTAMP}-${safe_revision}.sql.gz.age"
if [[ "${R2_PREFIX}" == /* || "${R2_PREFIX}" == *..* || "${R2_PREFIX}" == */ ]]; then
  echo 'ERROR: R2_PREFIX must be a relative object prefix without parent traversal or trailing slash.' >&2
  exit 1
fi
readonly OBJECT_KEY="${R2_PREFIX}/${OBJECT_BASENAME}"
readonly MANIFEST_KEY="${OBJECT_KEY}.manifest.json"
readonly ENCRYPTED_DUMP="${WORK_DIR}/${OBJECT_BASENAME}"
readonly MANIFEST="${WORK_DIR}/${OBJECT_BASENAME}.manifest.json"
readonly LOCAL_ENCRYPTED_DUMP="${BACKUP_LOCAL_DIR}/${OBJECT_BASENAME}"
readonly LOCAL_MANIFEST="${BACKUP_LOCAL_DIR}/${OBJECT_BASENAME}.manifest.json"

echo "Creating encrypted ${BOARD_BUDDY_ENVIRONMENT} MySQL data backup..."
docker exec "${MYSQL_CONTAINER}" sh -lc \
  'MYSQL_PWD="$MYSQL_PASSWORD" exec mysqldump -u"$MYSQL_USER" --single-transaction --quick --skip-lock-tables --no-create-info --skip-triggers --no-tablespaces --set-gtid-purged=OFF "$MYSQL_DATABASE" "$@"' \
  boardbuddy-backup "${table_names[@]}" \
  | gzip -9 \
  | age --encrypt --recipient "${BACKUP_AGE_RECIPIENT}" --output "${ENCRYPTED_DUMP}"

encrypted_sha256="$(sha256sum "${ENCRYPTED_DUMP}" | awk '{print $1}')"
encrypted_bytes="$(stat --format='%s' "${ENCRYPTED_DUMP}")"

jq --null-input \
  --arg formatVersion '1' \
  --arg environment "${BOARD_BUDDY_ENVIRONMENT}" \
  --arg createdAt "${STARTED_AT}" \
  --arg hostname "$(hostname -s)" \
  --arg database "${database_name}" \
  --arg mysqlVersion "${mysql_version}" \
  --arg appRevision "${app_revision}" \
  --arg schemaRevision "${schema_revision}" \
  --arg schemaSha256 "${schema_sha256}" \
  --arg objectKey "${OBJECT_KEY}" \
  --arg encryptedSha256 "${encrypted_sha256}" \
  --argjson encryptedBytes "${encrypted_bytes}" \
  --argjson tableCount "${#table_names[@]}" \
  '{
    formatVersion: $formatVersion,
    environment: $environment,
    createdAt: $createdAt,
    hostname: $hostname,
    database: $database,
    mysqlVersion: $mysqlVersion,
    appRevision: $appRevision,
    schemaRevision: $schemaRevision,
    schemaSha256: $schemaSha256,
    objectKey: $objectKey,
    encryptedSha256: $encryptedSha256,
    encryptedBytes: $encryptedBytes,
    tableCount: $tableCount,
    content: "mysql-base-table-data-only",
    compression: "gzip",
    encryption: "age",
    excludedSchemaObjects: ["views", "flyway_schema_history"]
  }' > "${MANIFEST}"

# Persist only encrypted recovery material before attempting the network
# upload. A failed upload remains available for operator retry, while bounded
# retention prevents repeated failures from consuming the host indefinitely.
install -m 0600 "${ENCRYPTED_DUMP}" "${LOCAL_ENCRYPTED_DUMP}"
install -m 0600 "${MANIFEST}" "${LOCAL_MANIFEST}"
find "${BACKUP_LOCAL_DIR}" -maxdepth 1 -type f \
  \( -name 'boardbuddy-*.sql.gz.age' -o -name 'boardbuddy-*.sql.gz.age.manifest.json' \) \
  -mtime "+${BACKUP_LOCAL_RETENTION_DAYS}" -delete

export RCLONE_CONFIG_R2_TYPE=s3
export RCLONE_CONFIG_R2_PROVIDER=Cloudflare
export RCLONE_CONFIG_R2_ACCESS_KEY_ID="${R2_ACCESS_KEY_ID}"
export RCLONE_CONFIG_R2_SECRET_ACCESS_KEY="${R2_SECRET_ACCESS_KEY}"
export RCLONE_CONFIG_R2_ENDPOINT="${R2_ENDPOINT}"
export RCLONE_CONFIG_R2_REGION=auto
export RCLONE_CONFIG_R2_NO_CHECK_BUCKET=true

echo "Uploading encrypted backup to R2..."
rclone copyto "${ENCRYPTED_DUMP}" "r2:${R2_BUCKET}/${OBJECT_KEY}"
remote_bytes="$(rclone size --json "r2:${R2_BUCKET}/${OBJECT_KEY}" | jq -er 'select(.count == 1) | .bytes')"
if [[ "${remote_bytes}" -ne "${encrypted_bytes}" ]]; then
  echo 'ERROR: uploaded R2 object size does not match the local encrypted artifact.' >&2
  exit 1
fi
remote_sha256="$(rclone cat "r2:${R2_BUCKET}/${OBJECT_KEY}" | sha256sum | awk '{print $1}')"
if [[ "${remote_sha256}" != "${encrypted_sha256}" ]]; then
  echo 'ERROR: uploaded R2 object checksum does not match the local encrypted artifact.' >&2
  exit 1
fi

# The manifest is uploaded last and acts as the completion marker. Consumers
# must ignore an encrypted object that does not have its matching manifest.
rclone copyto "${MANIFEST}" "r2:${R2_BUCKET}/${MANIFEST_KEY}"
manifest_count="$(rclone size --json "r2:${R2_BUCKET}/${MANIFEST_KEY}" | jq -er '.count')"
if [[ "${manifest_count}" -ne 1 ]]; then
  echo 'ERROR: R2 manifest verification failed.' >&2
  exit 1
fi
local_manifest_sha256="$(sha256sum "${MANIFEST}" | awk '{print $1}')"
remote_manifest_sha256="$(rclone cat "r2:${R2_BUCKET}/${MANIFEST_KEY}" | sha256sum | awk '{print $1}')"
if [[ "${remote_manifest_sha256}" != "${local_manifest_sha256}" ]]; then
  echo 'ERROR: uploaded R2 manifest checksum does not match the local manifest.' >&2
  exit 1
fi

backup_succeeded=1
last_success_at="$(date -u +%s)"
write_metric 1 "${last_success_at}" "${last_success_at}"
echo "Backup completed: ${OBJECT_KEY} (${encrypted_bytes} encrypted bytes, ${#table_names[@]} tables)."
