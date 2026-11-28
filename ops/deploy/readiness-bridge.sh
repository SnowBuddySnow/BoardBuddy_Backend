#!/usr/bin/env bash
# Sourced by deploy-remote.sh. The canonical container/port remain unchanged at rest.
BRIDGE_CREATED=0
PRIMARY_TOUCHED=0
BRIDGE_COMMITTED=0
PRIMARY_PORT=8080
CANDIDATE_PORT=8081
CANDIDATE=boardbuddy-backend-candidate
CADDY_CONFIG_PATH=${CADDY_CONFIG_PATH:-/etc/caddy/Caddyfile}
CADDY_ADMIN_URL=${CADDY_ADMIN_URL:-http://127.0.0.1:2019}
HEALTH_ATTEMPTS=${HEALTH_ATTEMPTS:-120}
HEALTH_SLEEP_SECONDS=${HEALTH_SLEEP_SECONDS:-3}
HEALTH_TIMEOUT_SECONDS=${HEALTH_TIMEOUT_SECONDS:-360}
DRAIN_SECONDS=${DRAIN_SECONDS:-5}

proxy_route() {
  python3 "${PROXY_HELPER}" "$@" --config "${CADDY_CONFIG_PATH}" \
    --host "${API_HOST}" --ports "${PRIMARY_PORT}" "${CANDIDATE_PORT}" --admin "${CADDY_ADMIN_URL}"
}

json_up() {
  python3 -c 'import json,sys; sys.exit(0 if json.load(sys.stdin).get("status") == "UP" else 1)' 2>/dev/null
}

json_revision() {
  python3 -c 'import json,sys; sys.exit(0 if json.load(sys.stdin).get("revision") == sys.argv[1] else 1)' "$1" 2>/dev/null
}

container_ready() {
  local container=$1 revision=$2
  [[ $(docker inspect --format='{{.State.Health.Status}}' "${container}" 2>/dev/null) == healthy ]] &&
    docker exec "${container}" curl -fsS --max-time 5 http://localhost:8080/actuator/health | json_up &&
    docker exec "${container}" curl -fsS --max-time 5 http://localhost:8080/actuator/health/readiness | json_up &&
    docker exec "${container}" curl -fsS --max-time 5 http://localhost:8080/actuator/info | json_revision "${revision}"
}

diagnose_container_failure() {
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
    "healthStatus": health.get("Status"),
    "failingStreak": health.get("FailingStreak"),
    "recentHealthChecks": [
        {"start": item.get("Start"), "exitCode": item.get("ExitCode"), "output": (item.get("Output") or "").strip()[:300]}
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

wait_ready() {
  local container=$1 revision=$2 attempt started=$SECONDS deadline=$((SECONDS + HEALTH_TIMEOUT_SECONDS))
  for ((attempt=0; attempt<HEALTH_ATTEMPTS; attempt++)); do
    (( SECONDS < deadline )) || break
    if container_ready "${container}" "${revision}"; then return 0; fi
    if [[ $(docker inspect --format='{{.State.Health.Status}}' "${container}" 2>/dev/null) == unhealthy ]]; then break; fi
    sleep "${HEALTH_SLEEP_SECONDS}"
  done
  echo "ERROR: ${container} failed health/readiness/revision checks after $((SECONDS - started))s; collecting diagnostics before rollback." >&2
  diagnose_container_failure "${container}" "${revision}"
  return 1
}

proxy_revision() {
  curl -fsS --max-time 10 --resolve "${API_HOST}:443:127.0.0.1" \
    "https://${API_HOST}/actuator/info" | json_revision "$1"
}

bridge_memory_available() {
  local available required
  available=$(awk '/^MemAvailable:/ { printf "%.0f\n", $2 * 1024 }' "${MEMINFO_PATH:-/proc/meminfo}")
  [[ ${available} =~ ^[0-9]+$ ]] || { echo 'ERROR: Cannot establish available host memory.' >&2; return 1; }
  required=$((CANDIDATE_MEMORY + 256 * 1024 * 1024))
  if (( available < required )); then
    echo "ERROR: Candidate needs $((required / 1048576)) MiB available including reserve; host has $((available / 1048576)) MiB. Existing traffic is unchanged." >&2
    return 1
  fi
}

bridge_preflight() {
  local settings current_volume mysql_image port_mapping
  command -v caddy >/dev/null
  command -v curl >/dev/null
  [[ ${HEALTH_ATTEMPTS} =~ ^[1-9][0-9]*$ && ${HEALTH_TIMEOUT_SECONDS} =~ ^[1-9][0-9]*$ && ${HEALTH_SLEEP_SECONDS} =~ ^[0-9]+$ && ${DRAIN_SECONDS} =~ ^[0-9]+$ ]] || return 1
  # Compose JSON contains secrets: consume it privately and print only non-secret settings.
  settings=$(BACKEND_IMAGE="${TARGET_IMAGE}" docker compose --project-directory "${DEPLOY_DIR}" \
    --env-file "${DEPLOY_DIR}/.env" -f "${INCOMING_COMPOSE}" --profile deployment config --format json | python3 -c '
import json,sys
d=json.load(sys.stdin); p=d["services"]["boardbuddy-backend"]; c=d["services"]["boardbuddy-backend-candidate"]
def port(s):
    items=[x for x in s["ports"] if x["target"]==8080]
    assert len(items)==1
    return items[0]
assert port(c).get("host_ip")=="127.0.0.1"
assert str(c["environment"]["BOARD_BUDDY_BACKGROUND_JOBS_ENABLED"]).lower()=="false"
assert c["image"]==p["image"]
memory=int(c["deploy"]["resources"]["limits"]["memory"])
assert memory>0
print(port(p)["published"],port(c)["published"],memory,d["services"]["boardbuddy-mysql"]["image"],d["volumes"]["db_data"]["name"])
')
  read -r PRIMARY_PORT CANDIDATE_PORT CANDIDATE_MEMORY MYSQL_DESIRED_IMAGE MYSQL_DESIRED_VOLUME <<< "${settings}"
  [[ ${PRIMARY_PORT} =~ ^[0-9]+$ && ${CANDIDATE_PORT} =~ ^[0-9]+$ && ${PRIMARY_PORT} != "${CANDIDATE_PORT}" ]] || return 1
  [[ $(proxy_route check) == "${PRIMARY_PORT}" ]] || {
    echo 'ERROR: Proxy is not on the canonical backend; retain the serving bridge and follow the recovery runbook.' >&2; return 1;
  }
  if docker inspect "${CANDIDATE}" >/dev/null 2>&1; then
    echo 'ERROR: A previous candidate remains; resolve it before starting another release.' >&2; return 1
  fi
  port_mapping=$(docker inspect --format='{{(index (index .NetworkSettings.Ports "8080/tcp") 0).HostPort}}' boardbuddy-backend)
  [[ ${port_mapping} == "${PRIMARY_PORT}" ]] || { echo 'ERROR: Canonical port differs from the running backend.' >&2; return 1; }
  container_ready boardbuddy-backend "${PREVIOUS_BACKEND_REVISION}" || {
    echo 'ERROR: A healthy canonical backend is required before an availability-preserving upgrade.' >&2; return 1;
  }
  proxy_revision "${PREVIOUS_BACKEND_REVISION}" || return 1
  [[ $(docker inspect --format='{{.State.Health.Status}}' boardbuddy-mysql) == healthy ]] || return 1
  mysql_image=$(docker inspect --format='{{.Config.Image}}' boardbuddy-mysql)
  current_volume=$(docker inspect --format='{{range .Mounts}}{{if eq .Destination "/var/lib/mysql"}}{{.Name}}{{end}}{{end}}' boardbuddy-mysql)
  [[ ${mysql_image} == "${MYSQL_DESIRED_IMAGE}" && ${current_volume} == "${MYSQL_DESIRED_VOLUME}" ]] || {
    echo 'ERROR: Database image/volume change requires separate maintenance; no containers were changed.' >&2; return 1;
  }
  bridge_memory_available || return 1
  # Preserve the previous immutable image even when older unused images are pruned.
  docker tag "${PREVIOUS_BACKEND_IMAGE_ID}" "boardbuddy-backend-rollback:${ENV_NAME}"
}

bridge_remove_if_safe() {
  local revision=$1 owner
  [[ ${BRIDGE_CREATED} == 1 ]] || return 0
  if [[ $(proxy_route check 2>/dev/null) != "${PRIMARY_PORT}" ]] || ! container_ready boardbuddy-backend "${revision}"; then
    echo 'ERROR: Candidate retained because the canonical route/health is not confirmed.' >&2
    return 1
  fi
  sleep "${DRAIN_SECONDS}"
  [[ $(proxy_route check 2>/dev/null) == "${PRIMARY_PORT}" ]] || return 1
  if ! docker inspect "${CANDIDATE}" >/dev/null 2>&1; then BRIDGE_CREATED=0; return 0; fi
  owner=$(docker inspect --format='{{index .Config.Labels "com.docker.compose.project"}}/{{index .Config.Labels "com.docker.compose.service"}}' "${CANDIDATE}")
  [[ ${owner} == boardbuddy/boardbuddy-backend-candidate ]] || {
    echo 'ERROR: Candidate ownership is not confirmed; refusing to stop it.' >&2; return 1;
  }
  # The restored previous Compose file may predate the candidate service.
  docker stop -t 45 "${CANDIDATE}" || return 1
  docker rm "${CANDIDATE}" || return 1
  BRIDGE_CREATED=0
}

bridge_upgrade() {
  echo '==> Starting the candidate while the existing backend continues serving...'
  bridge_memory_available || return 1
  BRIDGE_CREATED=1
  docker compose --profile deployment up -d --no-deps --no-build "${CANDIDATE}" || return 1
  [[ $(docker inspect --format='{{.Config.Image}}' "${CANDIDATE}") == "${TARGET_IMAGE}" ]] || return 1
  wait_ready "${CANDIDATE}" "${APP_REVISION}" || return 1
  proxy_route switch --expected "${PRIMARY_PORT}" --target "${CANDIDATE_PORT}" || return 1
  proxy_revision "${APP_REVISION}" || return 1
  sleep "${DRAIN_SECONDS}"

  echo '==> Candidate is serving; replacing the canonical backend...'
  PRIMARY_TOUCHED=1
  docker compose up -d --no-deps --no-build boardbuddy-backend || return 1
  [[ $(docker inspect --format='{{.Config.Image}}' boardbuddy-backend) == "${TARGET_IMAGE}" ]] || return 1
  wait_ready boardbuddy-backend "${APP_REVISION}" || return 1
  proxy_route switch --expected "${CANDIDATE_PORT}" --target "${PRIMARY_PORT}" || return 1
  proxy_revision "${APP_REVISION}" || return 1
  # After verified final handoff, cleanup errors must not roll back a healthy release.
  BRIDGE_COMMITTED=1
  bridge_remove_if_safe "${APP_REVISION}"
}

bridge_rollback() {
  # Called with errexit disabled; each gate must be explicit before touching traffic.
  local port
  port=$(proxy_route check) || return 1
  if [[ ${PRIMARY_TOUCHED} == 1 ]]; then
    if [[ ${port} == "${PRIMARY_PORT}" ]]; then
      container_ready "${CANDIDATE}" "${APP_REVISION}" || return 1
      proxy_route switch --expected "${PRIMARY_PORT}" --target "${CANDIDATE_PORT}" || return 1
      proxy_revision "${APP_REVISION}" || return 1
      port=${CANDIDATE_PORT}
    fi
    [[ ${port} == "${CANDIDATE_PORT}" ]] || return 1
    docker tag "${PREVIOUS_BACKEND_IMAGE_ID}" "${PREVIOUS_BACKEND_IMAGE}" || return 1
    # SSH exports the target revision; it must not override the restored .env.
    APP_REVISION="${PREVIOUS_BACKEND_REVISION}" BACKEND_IMAGE="${PREVIOUS_BACKEND_IMAGE}" \
      docker compose up -d --no-deps --no-build boardbuddy-backend || return 1
    wait_ready boardbuddy-backend "${PREVIOUS_BACKEND_REVISION}" || return 1
  fi
  if [[ ${port} == "${CANDIDATE_PORT}" ]]; then
    container_ready boardbuddy-backend "${PREVIOUS_BACKEND_REVISION}" || return 1
    proxy_route switch --expected "${CANDIDATE_PORT}" --target "${PRIMARY_PORT}" || return 1
    proxy_revision "${PREVIOUS_BACKEND_REVISION}" || return 1
  fi
  bridge_remove_if_safe "${PREVIOUS_BACKEND_REVISION}"
}
