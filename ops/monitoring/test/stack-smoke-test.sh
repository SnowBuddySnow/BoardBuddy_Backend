#!/usr/bin/env bash

set -Eeuo pipefail

readonly MONITORING_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
readonly PROJECT_NAME="boardbuddy-monitoring-smoke-${GITHUB_RUN_ID:-local}"
readonly SECRETS_DIR="${MONITORING_DIR}/test/secrets"
readonly SMOKE_PROMETHEUS_PORT=19090
readonly SMOKE_GRAFANA_PORT=13000
readonly SMOKE_LOKI_INGEST_PORT=13100
readonly SMOKE_GLITCHTIP_PORT=18000

compose() {
  MONITORING_SECRETS_DIR="${SECRETS_DIR}" \
    MONITORING_BIND_IP=127.0.0.1 \
    PROMETHEUS_PORT="${SMOKE_PROMETHEUS_PORT}" \
    GRAFANA_PORT="${SMOKE_GRAFANA_PORT}" \
    LOKI_INGEST_PORT="${SMOKE_LOKI_INGEST_PORT}" \
    GLITCHTIP_PORT="${SMOKE_GLITCHTIP_PORT}" \
    docker compose --project-name "${PROJECT_NAME}" \
      --file "${MONITORING_DIR}/compose.yml" --profile glitchtip "$@"
}

cleanup() {
  compose down --volumes --remove-orphans >/dev/null 2>&1 || true
}
trap cleanup EXIT

curl_ready() {
  curl --fail --silent --show-error \
    --retry 30 --retry-delay 2 --retry-all-errors "$@"
}

compose up --detach --wait --wait-timeout 120
curl_ready "http://127.0.0.1:${SMOKE_PROMETHEUS_PORT}/-/ready" >/dev/null
curl_ready "http://127.0.0.1:${SMOKE_GRAFANA_PORT}/api/health" |
  jq --exit-status '.database == "ok"' >/dev/null
curl_ready "http://127.0.0.1:${SMOKE_GLITCHTIP_PORT}/" >/dev/null

unauthorized_status="$(curl --silent --output /dev/null --write-out '%{http_code}' \
  --request POST "http://127.0.0.1:${SMOKE_LOKI_INGEST_PORT}/loki/api/v1/push")"
query_status="$(curl --silent --output /dev/null --write-out '%{http_code}' \
  "http://127.0.0.1:${SMOKE_LOKI_INGEST_PORT}/loki/api/v1/query")"
timestamp_ns="$(date +%s)000000000"
authorized_status="$(curl --silent --show-error --output /dev/null --write-out '%{http_code}' \
  --user boardbuddy-agent:test-only-loki-password \
  --header 'Content-Type: application/json' \
  --request POST "http://127.0.0.1:${SMOKE_LOKI_INGEST_PORT}/loki/api/v1/push" \
  --data "{\"streams\":[{\"stream\":{\"service\":\"smoke\",\"environment\":\"staging\"},\"values\":[[\"${timestamp_ns}\",\"monitoring smoke test\"]]}]}")"

[[ "${unauthorized_status}" == 401 ]]
[[ "${query_status}" == 404 ]]
[[ "${authorized_status}" == 204 ]]
compose ps
