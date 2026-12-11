#!/usr/bin/env bash
set -euo pipefail
echo "==> Starting deployment of ${TARGET_IMAGE} (${ENV_NAME})..."

DEPLOY_DIR="${DEPLOY_DIR:-/opt/boardbuddy}"
cd "${DEPLOY_DIR}"

# Serialize backend and any operator-driven releases on this host.
exec 9>"${DEPLOY_DIR}/.deploy.lock"
flock -w 600 9

INCOMING_DIR="${DEPLOY_DIR}/.incoming/.deploy-bundle"
INCOMING_COMPOSE="${INCOMING_DIR}/docker-compose.yml"
test -f "${INCOMING_COMPOSE}"
test -f "${INCOMING_DIR}/atlas.hcl"
test -x "${INCOMING_DIR}/atlas"
test -f "${INCOMING_DIR}/ops/deploy/readiness-bridge.sh"
PROXY_HELPER="${INCOMING_DIR}/ops/deploy/caddy-upstream.py"
test -f "${PROXY_HELPER}"
source "${INCOMING_DIR}/ops/deploy/readiness-bridge.sh"
source "${INCOMING_DIR}/ops/deploy/cleanup-images.sh"

case "$(uname -m)" in
  x86_64|amd64) ;;
  *)
    echo "ERROR: The pinned Atlas bundle targets linux/amd64, but the host is $(uname -m)."
    exit 1
    ;;
esac

# Install the reviewed candidate only after taking the deployment
# lock. The previous definition and environment remain available
# for a complete application rollback.
ROLLBACK_COMPOSE="${DEPLOY_DIR}/.docker-compose.yml.rollback"
ROLLBACK_ENV="${DEPLOY_DIR}/.env.rollback"
PREVIOUS_BACKEND_IMAGE_ID=$(docker inspect --format='{{.Image}}' boardbuddy-backend)
PREVIOUS_BACKEND_IMAGE=$(docker inspect --format='{{.Config.Image}}' boardbuddy-backend)
PREVIOUS_BACKEND_REVISION=$(docker exec boardbuddy-backend sh -lc 'printf %s "$APP_REVISION"')
case "${ENV_NAME}" in
  stg) API_HOST=api-stg.boardbuddy.kr ;;
  prod) API_HOST=api.boardbuddy.kr ;;
  *) echo 'ERROR: Unsupported deployment environment.' >&2; exit 1 ;;
esac
# Fail before modifying definitions, database state or traffic when the host
# cannot safely overlap the old backend and the new candidate.
prepare_deployment_disk "${PREVIOUS_BACKEND_IMAGE_ID}"
bridge_preflight
cleanup_deployment_storage "${PREVIOUS_BACKEND_IMAGE_ID}" || echo 'WARNING: Pre-pull cleanup was incomplete.' >&2
require_deployment_disk_space

echo "==> Pulling target image..."
printf '%s\n' "${GHCR_AUTH_TOKEN}" | docker login ghcr.io -u "${GHCR_ACTOR}" --password-stdin
unset GHCR_AUTH_TOKEN
docker pull "${TARGET_IMAGE}"
require_deployment_disk_space

cp "${DEPLOY_DIR}/docker-compose.yml" "${ROLLBACK_COMPOSE}"
cp "${DEPLOY_DIR}/.env" "${ROLLBACK_ENV}"

DEPLOY_SUCCEEDED=0
ATLAS_USER_VALUE=""
MYSQL_ROOT_PASSWORD_VALUE=""
rollback_on_exit() {
  STATUS=$?
  if [ "${DEPLOY_SUCCEEDED}" -eq 1 ]; then
    return
  fi

  set +e
  if [[ ${BRIDGE_COMMITTED} == 1 ]]; then
    echo 'ERROR: Release is serving on the canonical backend, but candidate cleanup is incomplete. Keep the new environment and follow the recovery runbook.' >&2
    return "${STATUS}"
  fi
  echo "==> Deployment failed; restoring the previous Compose definition and environment..."
  if [ -n "${ATLAS_USER_VALUE}" ] && [ -n "${MYSQL_ROOT_PASSWORD_VALUE}" ]; then
    docker exec boardbuddy-mysql mysql -uroot -p"${MYSQL_ROOT_PASSWORD_VALUE}" -e "DROP USER IF EXISTS '${ATLAS_USER_VALUE}'@'%';" >/dev/null 2>&1 || true
  fi
  cd "${DEPLOY_DIR}"
  cp "${ROLLBACK_COMPOSE}" docker-compose.yml
  cp "${ROLLBACK_ENV}" .env
  if ! bridge_rollback; then
    echo 'ERROR: Automatic recovery is incomplete. Any serving candidate was retained; follow the recovery runbook.' >&2
  fi
  return "${STATUS}"
}
trap rollback_on_exit EXIT
trap 'exit 130' INT
trap 'exit 143' TERM HUP
cp "${INCOMING_COMPOSE}" docker-compose.yml

# 2. Keep non-secret environment routing aligned with the branch.
case "${ENV_NAME}" in
  stg)
    FRONTEND_BASE_URL="https://stg.boardbuddy.kr"
    CORS_ALLOWED_ORIGINS="https://stg.boardbuddy.kr"
    FEATURE_FLAGS_ENVIRONMENT="staging"
    ;;
  prod)
    FRONTEND_BASE_URL="https://boardbuddy.kr"
    CORS_ALLOWED_ORIGINS="https://boardbuddy.kr,https://www.boardbuddy.kr"
    FEATURE_FLAGS_ENVIRONMENT="production"
    ;;
  *)
    echo "ERROR: Unsupported deployment environment: ${ENV_NAME}"
    exit 1
    ;;
esac

upsert_env() {
  python3 - "$1" "$2" <<'PY'
import os, pathlib, sys, tempfile
path = pathlib.Path('.env')
key, value = sys.argv[1:]
lines = path.read_text().splitlines()
output = [f'{key}={value}' if line.startswith(key+'=') else line for line in lines]
if not any(line.startswith(key+'=') for line in lines):
    output.append(f'{key}={value}')
metadata = path.stat()
fd, temporary = tempfile.mkstemp(prefix='.env-next-', dir='.')
try:
    with os.fdopen(fd, 'w') as target:
        os.fchmod(target.fileno(), metadata.st_mode & 0o777)
        if os.geteuid() == 0:
            os.fchown(target.fileno(), metadata.st_uid, metadata.st_gid)
        target.write('\n'.join(output)+'\n')
        target.flush()
        os.fsync(target.fileno())
    os.replace(temporary, path)
finally:
    if os.path.exists(temporary): os.unlink(temporary)
PY
}

echo "==> Updating deployment routing for ${ENV_NAME}"
upsert_env BACKEND_IMAGE "${TARGET_IMAGE}"
upsert_env APP_REVISION "${APP_REVISION}"
upsert_env FRONTEND_BASE_URL "${FRONTEND_BASE_URL}"
upsert_env CORS_ALLOWED_ORIGINS "${CORS_ALLOWED_ORIGINS}"
upsert_env FEATURE_FLAGS_ENVIRONMENT "${FEATURE_FLAGS_ENVIRONMENT}"

if ! docker compose config --images | grep --fixed-strings --line-regexp "${TARGET_IMAGE}" >/dev/null; then
  echo "ERROR: Compose does not resolve boardbuddy-backend to ${TARGET_IMAGE}."
  docker compose config --images
  exit 1
fi

# 3. Start MySQL on the stable volume, back it up, and let Atlas OSS
# reconcile the actual schema with this commit's desired state.
# Reject enabled-but-incomplete mail settings before touching the database.
bash "${INCOMING_DIR}/ops/validate-school-email-env.sh" "${DEPLOY_DIR}/.env"

echo "==> Preparing database..."
# Logging settings and DB image changes must not cause an incidental MySQL restart.
# Existing DB containers are preserved; planned maintenance applies immutable log options.
docker compose up -d --no-build --no-recreate boardbuddy-mysql

MYSQL_HEALTHY=0
for i in $(seq 1 60); do
  MYSQL_STATUS=$(docker inspect --format='{{.State.Health.Status}}' boardbuddy-mysql 2>/dev/null || true)
  if [ "${MYSQL_STATUS}" = "healthy" ]; then
    MYSQL_HEALTHY=1
    break
  fi
  if [ "${MYSQL_STATUS}" = "unhealthy" ]; then
    echo "ERROR: MySQL container became unhealthy."
    docker compose logs --tail=100 boardbuddy-mysql
    exit 1
  fi
  echo "Attempt $i: waiting for MySQL startup (2s)..."
  sleep 2
done
if [ "${MYSQL_HEALTHY}" -ne 1 ]; then
  echo "ERROR: MySQL did not become healthy."
  docker compose logs --tail=100 boardbuddy-mysql
  exit 1
fi

mkdir -p backups
BACKUP_PATH="backups/pre-deploy-${APP_REVISION}.sql.gz"
echo "==> Backing up target database to ${BACKUP_PATH}..."
docker compose exec -T boardbuddy-mysql sh -lc 'mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --single-transaction --routines --triggers --no-tablespaces "$MYSQL_DATABASE"' | gzip -c > "${BACKUP_PATH}"
gzip -t "${BACKUP_PATH}"

MYSQL_ROOT_PASSWORD_VALUE=$(docker compose exec -T boardbuddy-mysql sh -lc 'printf %s "$MYSQL_ROOT_PASSWORD"')
MYSQL_DATABASE_VALUE=$(docker compose exec -T boardbuddy-mysql sh -lc 'printf %s "$MYSQL_DATABASE"')
MYSQL_HOST_PORT=$(docker inspect --format='{{(index (index .NetworkSettings.Ports "3306/tcp") 0).HostPort}}' boardbuddy-mysql)

if ! printf '%s' "${MYSQL_DATABASE_VALUE}" | grep -Eq '^[A-Za-z0-9_]+$'; then
  echo "ERROR: MYSQL_DATABASE contains unsupported identifier characters."
  exit 1
fi

source "${INCOMING_DIR}/ops/deploy/require-shared-house-transition.sh"
require_shared_house_transition

ATLAS_USER_VALUE=atlas_deployer
ATLAS_PASSWORD_VALUE=$(openssl rand -hex 32)
docker compose exec -T boardbuddy-mysql mysql -uroot -p"${MYSQL_ROOT_PASSWORD_VALUE}" -e "CREATE USER IF NOT EXISTS '${ATLAS_USER_VALUE}'@'%' IDENTIFIED BY '${ATLAS_PASSWORD_VALUE}'; ALTER USER '${ATLAS_USER_VALUE}'@'%' IDENTIFIED BY '${ATLAS_PASSWORD_VALUE}'; GRANT ALL PRIVILEGES ON \`${MYSQL_DATABASE_VALUE}\`.* TO '${ATLAS_USER_VALUE}'@'%';"

url_encode() {
  printf '%s' "$1" | python3 -c 'import sys, urllib.parse; print(urllib.parse.quote(sys.stdin.read(), safe=""))'
}

ATLAS_DB_URL="mysql://$(url_encode "${ATLAS_USER_VALUE}"):$(url_encode "${ATLAS_PASSWORD_VALUE}")@127.0.0.1:${MYSQL_HOST_PORT}/$(url_encode "${MYSQL_DATABASE_VALUE}")"
export ATLAS_DB_URL

ATLAS_PLAN_PATH="${DEPLOY_DIR}/backups/atlas-plan-${APP_REVISION}.sql"
cd "${INCOMING_DIR}"
./atlas version
./atlas schema validate --env deploy
./atlas schema apply --env deploy --dry-run | tee "${ATLAS_PLAN_PATH}"
./atlas schema apply --env deploy --auto-approve

POST_APPLY_PLAN=$(./atlas schema apply --env deploy --dry-run)
echo "${POST_APPLY_PLAN}"
if echo "${POST_APPLY_PLAN}" | grep --fixed-strings 'Planning migration statements' >/dev/null; then
  echo "ERROR: Atlas still reports pending schema changes after apply."
  exit 1
fi

# Publish the converged desired schema under the immutable app
# revision. Backups share this deployment lock and hash only the
# atomic schema-current target, never the mutable incoming bundle.
SCHEMA_RELEASE_DIR="${DEPLOY_DIR}/schema-releases/${APP_REVISION}"
install -d "${SCHEMA_RELEASE_DIR}"
cp src/main/resources/db/schema/*.sql "${SCHEMA_RELEASE_DIR}/"
printf '%s\n' "${APP_REVISION}" > "${SCHEMA_RELEASE_DIR}/REVISION"
python3 - "${SCHEMA_RELEASE_DIR}" "${DEPLOY_DIR}/schema-current" <<'PY'
import os, sys
source, target = sys.argv[1:]
temporary = target + '.next'
if os.path.lexists(temporary): os.unlink(temporary)
os.symlink(source, temporary)
os.replace(temporary, target)
PY

docker compose exec -T boardbuddy-mysql mysql -uroot -p"${MYSQL_ROOT_PASSWORD_VALUE}" -e "DROP USER IF EXISTS '${ATLAS_USER_VALUE}'@'%';"
ATLAS_USER_VALUE=""
cd "${DEPLOY_DIR}"

# 4. Warm the candidate, switch traffic, then replace the canonical container.
# Background jobs only run on the canonical backend, never on the HTTP bridge.
bridge_upgrade

DEPLOY_SUCCEEDED=1
cleanup_deployment_storage "${PREVIOUS_BACKEND_IMAGE_ID}" || echo 'WARNING: Post-deploy cleanup was incomplete.' >&2
echo "==> Deployment completed successfully."
