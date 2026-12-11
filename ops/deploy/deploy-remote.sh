#!/usr/bin/env bash
set -euo pipefail
# The current 1 GiB staging host uses the single-backend rollout by default.
# Bridging requires explicit selection and passes its own memory preflight.
case "${BACKEND_DEPLOYMENT_MODE:-single}" in
  single) ;;
  bridge)
    exec bash "${DEPLOY_DIR:-/opt/boardbuddy}/.incoming/.deploy-bundle/ops/deploy/deploy-with-bridge.sh"
    ;;
  *) echo 'ERROR: BACKEND_DEPLOYMENT_MODE must be single or bridge.' >&2; exit 1 ;;
esac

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
source "${INCOMING_DIR}/ops/deploy/cleanup-images.sh"

case "$(uname -m)" in
  x86_64|amd64) ;;
  *)
    echo "ERROR: The pinned Atlas bundle targets linux/amd64, but the host is $(uname -m)."
    exit 1
    ;;
esac

HEALTH_ATTEMPTS=${HEALTH_ATTEMPTS:-120}
HEALTH_SLEEP_SECONDS=${HEALTH_SLEEP_SECONDS:-3}
HEALTH_TIMEOUT_SECONDS=${HEALTH_TIMEOUT_SECONDS:-360}
[[ ${HEALTH_ATTEMPTS} =~ ^[1-9][0-9]*$ && ${HEALTH_SLEEP_SECONDS} =~ ^[0-9]+$ && ${HEALTH_TIMEOUT_SECONDS} =~ ^[1-9][0-9]*$ ]] || exit 1

diagnose_backend_failure() {
  local container=$1 expected_revision=$2
  echo "=== Pre-rollback diagnostics for ${container} (expected revision: ${expected_revision}) ===" >&2
  docker inspect --format='{{json .State}}' "${container}" 2>&1 | python3 -c '
import json, sys
raw = sys.stdin.read().strip()
try:
    state = json.loads(raw)
except Exception:
    print(f"docker_state_raw={raw[:500]}")
    sys.exit(0)
health = state.get("Health") or {}
logs = health.get("Log") or []
summary = {
    "status": state.get("Status"),
    "running": state.get("Running"),
    "oomKilled": state.get("OOMKilled"),
    "exitCode": state.get("ExitCode"),
    "startedAt": state.get("StartedAt"),
    "healthStatus": health.get("Status"),
    "failingStreak": health.get("FailingStreak"),
    "recentHealthChecks": [
        {
            "start": item.get("Start"),
            "exitCode": item.get("ExitCode"),
            "output": (item.get("Output") or "").strip()[:300],
        }
        for item in logs[-3:]
    ],
}
print("docker_state=" + json.dumps(summary, ensure_ascii=False))
' >&2 || true
  local path response
  for path in /actuator/health /actuator/health/readiness /actuator/info; do
    response=$(docker exec "${container}" curl -sS --max-time 5 -w '\nHTTP_STATUS=%{http_code}' "http://localhost:8080${path}" 2>&1 || true)
    printf 'actuator %s => %s\n' "${path}" "$(printf '%s' "${response}" | tr '\n' ' ' | cut -c1-400)" >&2
  done
  echo "--- ${container} recent startup logs (last 80 lines) ---" >&2
  docker logs --tail=80 "${container}" 2>&1 | tail -n 80 >&2 || true
  echo "=== End diagnostics for ${container} ===" >&2
}

wait_for_backend() {
  local revision=$1 attempt started=$SECONDS deadline=$((SECONDS + HEALTH_TIMEOUT_SECONDS))
  for ((attempt=0; attempt<HEALTH_ATTEMPTS; attempt++)); do
    (( SECONDS < deadline )) || break
    if [[ $(docker inspect --format='{{.State.Health.Status}}' boardbuddy-backend 2>/dev/null) == healthy ]] &&
       docker exec boardbuddy-backend curl -fsS --max-time 5 http://localhost:8080/actuator/health | python3 -c 'import json,sys; sys.exit(json.load(sys.stdin).get("status") != "UP")' 2>/dev/null &&
       docker exec boardbuddy-backend curl -fsS --max-time 5 http://localhost:8080/actuator/health/readiness | python3 -c 'import json,sys; sys.exit(json.load(sys.stdin).get("status") != "UP")' 2>/dev/null &&
       docker exec boardbuddy-backend curl -fsS --max-time 5 http://localhost:8080/actuator/info | python3 -c 'import json,sys; sys.exit(json.load(sys.stdin).get("revision") != sys.argv[1])' "${revision}" 2>/dev/null; then
      echo "==> Backend healthy, ready, and serving revision ${revision} after $((SECONDS - started))s."
      return 0
    fi
    sleep "${HEALTH_SLEEP_SECONDS}"
  done
  echo "ERROR: Backend health/readiness/revision checks failed after $((SECONDS - started))s; collecting diagnostics before rollback." >&2
  diagnose_backend_failure boardbuddy-backend "${revision}"
  return 1
}

# Database image/volume changes require separately planned maintenance. Read only
# these non-secret fields from rendered Compose; never print the full environment.
DESIRED_DATABASE=$(docker compose --project-directory "${DEPLOY_DIR}" --env-file "${DEPLOY_DIR}/.env" \
  -f "${INCOMING_COMPOSE}" config --format json | python3 -c '
import json,sys
config=json.load(sys.stdin)
print(config["services"]["boardbuddy-mysql"]["image"], config["volumes"]["db_data"]["name"])
')
read -r MYSQL_DESIRED_IMAGE MYSQL_DESIRED_VOLUME <<< "${DESIRED_DATABASE}"
MYSQL_RUNNING_IMAGE=$(docker inspect --format='{{.Config.Image}}' boardbuddy-mysql)
MYSQL_RUNNING_VOLUME=$(docker inspect --format='{{range .Mounts}}{{if eq .Destination "/var/lib/mysql"}}{{.Name}}{{end}}{{end}}' boardbuddy-mysql)
if [[ ${MYSQL_RUNNING_IMAGE} != "${MYSQL_DESIRED_IMAGE}" || ${MYSQL_RUNNING_VOLUME} != "${MYSQL_DESIRED_VOLUME}" ]]; then
  echo 'ERROR: Database image/volume change requires separate maintenance; no containers were changed.' >&2
  exit 1
fi

ROLLBACK_COMPOSE="${DEPLOY_DIR}/.docker-compose.yml.rollback"
ROLLBACK_ENV="${DEPLOY_DIR}/.env.rollback"
PREVIOUS_BACKEND_IMAGE_ID=$(docker inspect --format='{{.Image}}' boardbuddy-backend)
PREVIOUS_BACKEND_IMAGE=$(docker inspect --format='{{.Config.Image}}' boardbuddy-backend)
PREVIOUS_BACKEND_REVISION=$(docker exec boardbuddy-backend sh -lc 'printf %s "$APP_REVISION"')
prepare_deployment_disk "${PREVIOUS_BACKEND_IMAGE_ID}"
wait_for_backend "${PREVIOUS_BACKEND_REVISION}"
docker tag "${PREVIOUS_BACKEND_IMAGE_ID}" "boardbuddy-backend-rollback:${ENV_NAME}"
cleanup_deployment_storage "${PREVIOUS_BACKEND_IMAGE_ID}" || echo 'WARNING: Pre-pull cleanup was incomplete.' >&2
require_deployment_disk_space

# Pull before touching the deployment files. A full disk during a pull
# must not leave rollback dependent on rewriting those files.
echo "==> Pulling target image..."
printf '%s\n' "${GHCR_AUTH_TOKEN}" | docker login ghcr.io -u "${GHCR_ACTOR}" --password-stdin
unset GHCR_AUTH_TOKEN
docker pull "${TARGET_IMAGE}"
require_deployment_disk_space

cp "${DEPLOY_DIR}/docker-compose.yml" "${ROLLBACK_COMPOSE}"
cp "${DEPLOY_DIR}/.env" "${ROLLBACK_ENV}"

DEPLOY_SUCCEEDED=0
PRIMARY_TOUCHED=0
ATLAS_USER_VALUE=""
MYSQL_ROOT_PASSWORD_VALUE=""
rollback_on_exit() {
  STATUS=$?
  if [[ ${DEPLOY_SUCCEEDED} == 1 ]]; then return; fi
  set +e
  echo '==> Deployment failed; restoring the previous Compose definition and environment...'
  if [[ -n ${ATLAS_USER_VALUE} && -n ${MYSQL_ROOT_PASSWORD_VALUE} ]]; then
    docker exec boardbuddy-mysql mysql -uroot -p"${MYSQL_ROOT_PASSWORD_VALUE}" -e "DROP USER IF EXISTS '${ATLAS_USER_VALUE}'@'%';" >/dev/null 2>&1 || true
  fi
  cd "${DEPLOY_DIR}"
  cp "${ROLLBACK_COMPOSE}" docker-compose.yml
  cp "${ROLLBACK_ENV}" .env
  if [[ ${PRIMARY_TOUCHED} == 1 ]]; then
    if docker tag "${PREVIOUS_BACKEND_IMAGE_ID}" "${PREVIOUS_BACKEND_IMAGE}" &&
       APP_REVISION="${PREVIOUS_BACKEND_REVISION}" BACKEND_IMAGE="${PREVIOUS_BACKEND_IMAGE}" \
         docker compose up -d --no-deps --no-build boardbuddy-backend &&
       wait_for_backend "${PREVIOUS_BACKEND_REVISION}"; then
      echo '==> Previous backend image and revision restored and healthy.'
    else
      echo 'ERROR: Automatic recovery is incomplete; the previous definition/image are retained for operator recovery.' >&2
    fi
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

# Reject enabled-but-incomplete mail settings before touching the database.
bash "${INCOMING_DIR}/ops/validate-school-email-env.sh" "${DEPLOY_DIR}/.env"

# 3. Start MySQL on the stable volume, back it up, and let Atlas OSS
# reconcile the actual schema with this commit's desired state.
echo "==> Preparing database..."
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

# This host uses one backend process. Replacement has a startup interruption;
# graceful shutdown drains existing work, and failure restores the verified image.
echo '==> Replacing the single backend; a startup interruption is expected...'
PRIMARY_TOUCHED=1
docker compose up -d --no-deps --no-build boardbuddy-backend
RUNNING_IMAGE=$(docker inspect --format='{{.Config.Image}}' boardbuddy-backend)
[[ ${RUNNING_IMAGE} == "${TARGET_IMAGE}" ]] || { echo 'ERROR: Backend image mismatch.' >&2; exit 1; }
wait_for_backend "${APP_REVISION}"
DEPLOY_SUCCEEDED=1
cleanup_deployment_storage "${PREVIOUS_BACKEND_IMAGE_ID}" || echo 'WARNING: Post-deploy cleanup was incomplete.' >&2
echo '==> Deployment completed successfully.'
