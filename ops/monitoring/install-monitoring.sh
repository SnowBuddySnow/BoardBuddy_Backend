#!/usr/bin/env bash

set -Eeuo pipefail

if [[ "${EUID}" -ne 0 ]]; then
  echo 'ERROR: run this installer as root.' >&2
  exit 1
fi

readonly SOURCE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
readonly TARGET_DIR=/opt/boardbuddy-monitoring
readonly CONFIG_DIR=/etc/boardbuddy/monitoring
readonly SECRETS_DIR="${CONFIG_DIR}/secrets"
readonly ENV_FILE="${CONFIG_DIR}/monitoring.env"

command -v docker >/dev/null 2>&1 || {
  echo 'ERROR: Docker is required.' >&2
  exit 1
}
docker compose version >/dev/null

install -d -m 0755 "${TARGET_DIR}" "${TARGET_DIR}/targets"
install -d -m 0700 "${CONFIG_DIR}" "${SECRETS_DIR}"
install -m 0755 "${SOURCE_DIR}/manage-staging-workload.sh" \
  /usr/local/sbin/boardbuddy-staging-workload

if [[ ! -f "${ENV_FILE}" ]]; then
  install -m 0600 "${SOURCE_DIR}/monitoring.env.example" "${ENV_FILE}"
fi

required_secrets=(
  grafana-admin-password
  loki-ingest-password-hash
  staging-metrics-token
  production-metrics-token
)
if [[ "${1:-}" == '--with-glitchtip' ]]; then
  required_secrets+=(glitchtip-postgres-password glitchtip-secret-key)
elif [[ -n "${1:-}" ]]; then
  echo 'ERROR: supported option: --with-glitchtip' >&2
  exit 1
fi

for secret_name in "${required_secrets[@]}"; do
  secret_path="${SECRETS_DIR}/${secret_name}"
  if [[ ! -s "${secret_path}" ]]; then
    echo "ERROR: create non-empty root-owned secret file: ${secret_path}" >&2
    exit 1
  fi
  chmod 0600 "${secret_path}"
done

if cmp --silent "${SECRETS_DIR}/staging-metrics-token" "${SECRETS_DIR}/production-metrics-token"; then
  echo 'ERROR: staging and production must use different scrape tokens.' >&2
  exit 1
fi

install -m 0644 \
  "${SOURCE_DIR}/blackbox.yml" \
  "${SOURCE_DIR}/compose.yml" \
  "${SOURCE_DIR}/loki.yml" \
  "${SOURCE_DIR}/loki-ingest.Caddyfile" \
  "${SOURCE_DIR}/prometheus.yml" \
  "${SOURCE_DIR}/rules.yml" \
  "${TARGET_DIR}/"
install -m 0644 "${SOURCE_DIR}"/targets/*.json "${TARGET_DIR}/targets/"
rm -rf -- "${TARGET_DIR}/grafana"
cp -R "${SOURCE_DIR}/grafana" "${TARGET_DIR}/grafana"

cd "${TARGET_DIR}"
docker compose --env-file "${ENV_FILE}" config --quiet
if [[ "${1:-}" == '--with-glitchtip' ]]; then
  docker compose --env-file "${ENV_FILE}" --profile glitchtip up -d
else
  docker compose --env-file "${ENV_FILE}" up -d
fi
docker compose --env-file "${ENV_FILE}" ps
