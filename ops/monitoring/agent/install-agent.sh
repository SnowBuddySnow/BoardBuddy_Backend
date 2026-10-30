#!/usr/bin/env bash

set -Eeuo pipefail

if [[ "${EUID}" -ne 0 ]]; then
  echo 'ERROR: run this installer as root.' >&2
  exit 1
fi

readonly SOURCE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
readonly TARGET_DIR=/opt/boardbuddy-monitoring-agent
readonly CONFIG_DIR=/etc/boardbuddy/monitoring-agent
readonly SECRETS_DIR="${CONFIG_DIR}/secrets"
readonly ENV_FILE="${CONFIG_DIR}/agent.env"

command -v docker >/dev/null 2>&1 || {
  echo 'ERROR: Docker is required.' >&2
  exit 1
}
docker compose version >/dev/null

install -d -m 0755 "${TARGET_DIR}"
install -d -m 0700 "${CONFIG_DIR}" "${SECRETS_DIR}"

if [[ ! -f "${ENV_FILE}" ]]; then
  install -m 0600 "${SOURCE_DIR}/agent.env.example" "${ENV_FILE}"
  echo "ERROR: edit ${ENV_FILE}, then rerun this installer." >&2
  exit 1
fi

set -a
# shellcheck disable=SC1090
source "${ENV_FILE}"
set +a

case "${OBSERVABILITY_ENVIRONMENT:-}" in
  staging|production) ;;
  *) echo 'ERROR: OBSERVABILITY_ENVIRONMENT must be staging or production.' >&2; exit 1 ;;
esac
case "${LOKI_PUSH_URL:-}" in
  http://*/loki/api/v1/push|https://*/loki/api/v1/push) ;;
  *) echo 'ERROR: LOKI_PUSH_URL must end in /loki/api/v1/push.' >&2; exit 1 ;;
esac

readonly PASSWORD_FILE="${SECRETS_DIR}/loki-ingest-password"
if [[ ! -s "${PASSWORD_FILE}" ]]; then
  echo "ERROR: create non-empty root-owned secret file: ${PASSWORD_FILE}" >&2
  exit 1
fi
chmod 0600 "${PASSWORD_FILE}"

readonly LOG_VOLUME="${BACKEND_LOG_VOLUME:-boardbuddy_backend_logs}"
docker volume inspect "${LOG_VOLUME}" >/dev/null || {
  echo "ERROR: backend log volume does not exist yet: ${LOG_VOLUME}" >&2
  echo 'Deploy the backend Compose project once before installing the log agent.' >&2
  exit 1
}
install -d -m 0755 /var/log/caddy

install -m 0644 "${SOURCE_DIR}/compose.yml" "${SOURCE_DIR}/config.alloy" "${TARGET_DIR}/"

cd "${TARGET_DIR}"
docker compose --env-file "${ENV_FILE}" config --quiet
docker compose --env-file "${ENV_FILE}" up -d
docker compose --env-file "${ENV_FILE}" ps
