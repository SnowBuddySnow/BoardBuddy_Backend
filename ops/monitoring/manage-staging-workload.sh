#!/usr/bin/env bash

set -Eeuo pipefail

readonly DEPLOY_DIR=/opt/boardbuddy
readonly STATE_FILE=/etc/boardbuddy/staging-workload.state
readonly COLLECTOR=/usr/local/sbin/boardbuddy-collect-container-metrics

if [[ "${EUID}" -ne 0 ]]; then
  echo 'ERROR: run this command as root.' >&2
  exit 1
fi
if [[ "$(hostname)" != boardbuddy-stg ]]; then
  echo 'ERROR: staging workload control may only run on boardbuddy-stg.' >&2
  exit 1
fi
if [[ ! -f "${DEPLOY_DIR}/docker-compose.yml" ]]; then
  echo "ERROR: missing ${DEPLOY_DIR}/docker-compose.yml." >&2
  exit 1
fi

write_state() {
  local value="$1"
  local temporary_file
  install -d -m 0755 "$(dirname "${STATE_FILE}")"
  temporary_file="$(mktemp "${STATE_FILE}.tmp.XXXXXX")"
  printf '%s\n' "${value}" >"${temporary_file}"
  chmod 0644 "${temporary_file}"
  mv -f -- "${temporary_file}" "${STATE_FILE}"
  "${COLLECTOR}"
}

show_status() {
  local desired_state=disabled
  [[ -f "${STATE_FILE}" ]] && desired_state="$(tr -d '[:space:]' <"${STATE_FILE}")"
  echo "desired=${desired_state}"
  docker compose --project-directory "${DEPLOY_DIR}" \
    -f "${DEPLOY_DIR}/docker-compose.yml" ps boardbuddy-backend boardbuddy-mysql
}

exec 9>"${DEPLOY_DIR}/.deploy.lock"
flock -w 600 9
cd "${DEPLOY_DIR}"

case "${1:-status}" in
  on)
    docker compose up -d --no-build --wait --wait-timeout 180 \
      boardbuddy-mysql boardbuddy-backend
    write_state enabled
    show_status
    ;;
  off)
    # Suppress planned-down alerts before stopping the application workload.
    write_state disabled
    docker compose stop --timeout 30 boardbuddy-backend boardbuddy-mysql
    "${COLLECTOR}"
    show_status
    ;;
  status)
    show_status
    ;;
  *)
    echo 'Usage: boardbuddy-staging-workload {on|off|status}' >&2
    exit 2
    ;;
esac
