#!/usr/bin/env bash

set -Eeuo pipefail

readonly TEST_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
readonly BACKUP_DIR="$(cd "${TEST_DIR}/.." && pwd)"
readonly REPOSITORY_DIR="$(cd "${BACKUP_DIR}/../.." && pwd)"
readonly TEST_WORK_DIR="$(mktemp -d)"

cleanup() {
  rm -rf -- "${TEST_WORK_DIR}"
}
trap cleanup EXIT

install -d \
  "${TEST_WORK_DIR}/local" \
  "${TEST_WORK_DIR}/metrics" \
  "${TEST_WORK_DIR}/remote" \
  "${TEST_WORK_DIR}/schema"
cp "${REPOSITORY_DIR}"/src/main/resources/db/schema/*.sql "${TEST_WORK_DIR}/schema/"
printf '%s\n' 'abcdef1234567890' > "${TEST_WORK_DIR}/schema/REVISION"

export PATH="${TEST_DIR}/fakes:${PATH}"
export MOCK_R2_DIR="${TEST_WORK_DIR}/remote"
export BOARD_BUDDY_ENVIRONMENT=staging
export R2_ENDPOINT=https://00000000000000000000000000000000.r2.cloudflarestorage.com
export R2_BUCKET=boardbuddy-backups-test
export R2_ACCESS_KEY_ID=test-access-key
export R2_SECRET_ACCESS_KEY=test-secret-key
export R2_PREFIX=boardbuddy/staging/mysql
export BACKUP_AGE_RECIPIENT=age1testrecipient
export BACKUP_SCHEMA_DIR="${TEST_WORK_DIR}/schema"
export BACKUP_LOCAL_DIR="${TEST_WORK_DIR}/local"
export BACKUP_LOCK_FILE="${TEST_WORK_DIR}/backup.lock"
export BACKUP_METRICS_FILE="${TEST_WORK_DIR}/metrics/boardbuddy_backup.prom"

"${BACKUP_DIR}/boardbuddy-r2-backup.sh" > "${TEST_WORK_DIR}/backup.log"

manifest_path="$(find "${TEST_WORK_DIR}/remote" -type f -name '*.manifest.json')"
encrypted_path="$(find "${TEST_WORK_DIR}/remote" -type f -name '*.sql.gz.age')"
[[ -f "${manifest_path}" ]]
[[ -f "${encrypted_path}" ]]

jq --exit-status \
  '.environment == "staging"
    and .appRevision == "abcdef1234567890"
    and .schemaRevision == "abcdef1234567890"
    and .mysqlVersion == "8.4.10"
    and .tableCount == 2
    and .content == "mysql-base-table-data-only"
    and .excludedSchemaObjects == ["views", "flyway_schema_history"]' \
  "${manifest_path}" >/dev/null

expected_sha256="$(sha256sum "${encrypted_path}" | awk '{print $1}')"
recorded_sha256="$(jq -r '.encryptedSha256' "${manifest_path}")"
[[ "${expected_sha256}" == "${recorded_sha256}" ]]
grep --quiet 'boardbuddy_backup_last_run_success{environment="staging"} 1' "${BACKUP_METRICS_FILE}"

if grep --fixed-strings --quiet "${R2_SECRET_ACCESS_KEY}" "${TEST_WORK_DIR}/backup.log"; then
  echo 'ERROR: the backup log exposed the R2 secret access key.' >&2
  exit 1
fi

install -d \
  "${TEST_WORK_DIR}/local-corrupt" \
  "${TEST_WORK_DIR}/metrics-corrupt" \
  "${TEST_WORK_DIR}/remote-corrupt"
export MOCK_R2_DIR="${TEST_WORK_DIR}/remote-corrupt"
export MOCK_R2_CORRUPT_ARTIFACT=1
export BACKUP_LOCAL_DIR="${TEST_WORK_DIR}/local-corrupt"
export BACKUP_LOCK_FILE="${TEST_WORK_DIR}/backup-corrupt.lock"
export BACKUP_METRICS_FILE="${TEST_WORK_DIR}/metrics-corrupt/boardbuddy_backup.prom"

if "${BACKUP_DIR}/boardbuddy-r2-backup.sh" > "${TEST_WORK_DIR}/backup-corrupt.log" 2>&1; then
  echo 'ERROR: checksum corruption did not fail the backup.' >&2
  exit 1
fi
if find "${MOCK_R2_DIR}" -type f -name '*.manifest.json' | grep --quiet .; then
  echo 'ERROR: a failed backup uploaded a completion manifest.' >&2
  exit 1
fi
[[ "$(find "${BACKUP_LOCAL_DIR}" -type f -name '*.sql.gz.age' | wc -l | tr -d ' ')" == 1 ]]
[[ "$(find "${BACKUP_LOCAL_DIR}" -type f -name '*.manifest.json' | wc -l | tr -d ' ')" == 1 ]]
grep --quiet 'boardbuddy_backup_last_run_success{environment="staging"} 0' "${BACKUP_METRICS_FILE}"
grep --quiet 'uploaded R2 object checksum does not match' "${TEST_WORK_DIR}/backup-corrupt.log"

echo 'R2 backup smoke test passed.'
