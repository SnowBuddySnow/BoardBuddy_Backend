#!/usr/bin/env bash

set -Eeuo pipefail

readonly OUTPUT_DIR="${NODE_EXPORTER_TEXTFILE_DIR:-/var/lib/node_exporter/textfile_collector}"
readonly OUTPUT_FILE="${OUTPUT_DIR}/boardbuddy_containers.prom"
readonly WORKLOAD_STATE_FILE="${BOARDBUDDY_WORKLOAD_STATE_FILE:-/etc/boardbuddy/staging-workload.state}"
install -d -m 0755 "${OUTPUT_DIR}"
temporary_file="$(mktemp "${OUTPUT_FILE}.tmp.XXXXXX")"
cleanup() {
  rm -f -- "${temporary_file}"
}
trap cleanup EXIT

workload_state=enabled
if [[ -f "${WORKLOAD_STATE_FILE}" ]]; then
  workload_state="$(tr -d '[:space:]' <"${WORKLOAD_STATE_FILE}")"
fi
case "${workload_state}" in
  enabled) workload_enabled=1 ;;
  disabled) workload_enabled=0 ;;
  *)
    echo "ERROR: unsupported workload state in ${WORKLOAD_STATE_FILE}: ${workload_state}" >&2
    exit 1
    ;;
esac

{
  echo '# HELP boardbuddy_workload_enabled Whether the application workload is intentionally enabled.'
  echo '# TYPE boardbuddy_workload_enabled gauge'
  printf 'boardbuddy_workload_enabled %d\n' "${workload_enabled}"
  echo '# HELP boardbuddy_container_present Whether the expected container exists.'
  echo '# TYPE boardbuddy_container_present gauge'
  echo '# HELP boardbuddy_container_running Whether the expected container is running.'
  echo '# TYPE boardbuddy_container_running gauge'
  echo '# HELP boardbuddy_container_healthy Whether the expected container health check is healthy.'
  echo '# TYPE boardbuddy_container_healthy gauge'
  echo '# HELP boardbuddy_container_restart_count Docker restart count for the current container instance.'
  echo '# TYPE boardbuddy_container_restart_count gauge'

  for container_name in boardbuddy-backend boardbuddy-mysql; do
    if ! values="$(docker inspect --format '{{.State.Status}} {{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}} {{.RestartCount}}' "${container_name}" 2>/dev/null)"; then
      printf 'boardbuddy_container_present{container="%s"} 0\n' "${container_name}"
      printf 'boardbuddy_container_running{container="%s"} 0\n' "${container_name}"
      printf 'boardbuddy_container_healthy{container="%s"} 0\n' "${container_name}"
      printf 'boardbuddy_container_restart_count{container="%s"} 0\n' "${container_name}"
      continue
    fi

    read -r state health restart_count <<<"${values}"
    running=0
    healthy=0
    [[ "${state}" == running ]] && running=1
    [[ "${health}" == healthy ]] && healthy=1
    printf 'boardbuddy_container_present{container="%s"} 1\n' "${container_name}"
    printf 'boardbuddy_container_running{container="%s"} %d\n' "${container_name}" "${running}"
    printf 'boardbuddy_container_healthy{container="%s"} %d\n' "${container_name}" "${healthy}"
    printf 'boardbuddy_container_restart_count{container="%s"} %d\n' "${container_name}" "${restart_count}"
  done
} >"${temporary_file}"

chmod 0644 "${temporary_file}"
mv -f -- "${temporary_file}" "${OUTPUT_FILE}"
trap - EXIT
