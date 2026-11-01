#!/usr/bin/env bash

set -Eeuo pipefail

readonly TEST_DIR="$(mktemp -d)"
cleanup() {
  rm -rf -- "${TEST_DIR}"
}
trap cleanup EXIT
install -d "${TEST_DIR}/bin" "${TEST_DIR}/metrics"

cat >"${TEST_DIR}/bin/docker" <<'SCRIPT'
#!/usr/bin/env bash
if [[ "${*: -1}" == boardbuddy-backend ]]; then
  echo 'running healthy 2'
  exit 0
fi
exit 1
SCRIPT
chmod +x "${TEST_DIR}/bin/docker"

PATH="${TEST_DIR}/bin:${PATH}" \
  NODE_EXPORTER_TEXTFILE_DIR="${TEST_DIR}/metrics" \
  "$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/collect-container-metrics.sh"

readonly METRICS_FILE="${TEST_DIR}/metrics/boardbuddy_containers.prom"
grep -Fx 'boardbuddy_container_present{container="boardbuddy-backend"} 1' "${METRICS_FILE}"
grep -Fx 'boardbuddy_container_running{container="boardbuddy-backend"} 1' "${METRICS_FILE}"
grep -Fx 'boardbuddy_container_healthy{container="boardbuddy-backend"} 1' "${METRICS_FILE}"
grep -Fx 'boardbuddy_container_restart_count{container="boardbuddy-backend"} 2' "${METRICS_FILE}"
grep -Fx 'boardbuddy_container_present{container="boardbuddy-mysql"} 0' "${METRICS_FILE}"
grep -E '^boardbuddy_container_metrics_last_run_timestamp_seconds [0-9]{10}$' "${METRICS_FILE}"
test -z "$(find "${TEST_DIR}/metrics" -name '*.tmp.*' -print -quit)"
