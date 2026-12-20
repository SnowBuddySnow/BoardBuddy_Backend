#!/usr/bin/env bash

set -Eeuo pipefail

if [[ "${EUID}" -ne 0 ]]; then
  echo 'ERROR: run this installer as root.' >&2
  exit 1
fi

readonly SOURCE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
readonly VERSION=1.21.2
readonly TARGET_DIR=/opt/boardbuddy-monitoring-agent
readonly CONFIG_DIR=/etc/boardbuddy/monitoring-agent
readonly SECRETS_DIR="${CONFIG_DIR}/secrets"
readonly ENV_FILE="${CONFIG_DIR}/agent.env"

for command_name in awk curl df dpkg-deb docker find getent grep groupadd id install python3 sha256sum setfacl stat systemctl useradd; do
  command -v "${command_name}" >/dev/null 2>&1 || {
    echo "ERROR: required command is unavailable: ${command_name}" >&2
    exit 1
  }
done

if ! grep -qE '^ID=(ubuntu|debian)$' /etc/os-release; then
  echo 'ERROR: this installer supports Debian-family Linux only.' >&2
  exit 1
fi

case "$(uname -m)" in
  x86_64|amd64)
    architecture=amd64
    expected_sha256=80750b6740147ee6d9d860988989dd28bdb048ab0b27b7c02da7876ea5015dad
    ;;
  aarch64|arm64)
    architecture=arm64
    expected_sha256=cb6c1e655c09b48ec516628c2d85ee4aae5df5a46d10052bd9e75c2e3631c6fa
    ;;
  *)
    echo "ERROR: unsupported architecture: $(uname -m)" >&2
    exit 1
    ;;
esac

available_kib="$(df -Pk /opt | awk 'NR == 2 { print $4 }')"
available_memory_kib="$(awk '/^MemAvailable:/ { print $2 }' /proc/meminfo)"
if [[ ! "${available_kib}" =~ ^[0-9]+$ ]] || (( available_kib < 2097152 )); then
  echo 'ERROR: at least 2 GiB of free disk space is required before installing Alloy.' >&2
  exit 1
fi
if [[ ! "${available_memory_kib}" =~ ^[0-9]+$ ]] || (( available_memory_kib < 262144 )); then
  echo 'ERROR: at least 256 MiB of available memory is required before installing Alloy.' >&2
  exit 1
fi

install -d -m 0755 "${TARGET_DIR}" "${TARGET_DIR}/bin"
install -d -o root -g root -m 0755 /etc/boardbuddy
install -d -o root -g root -m 0750 "${CONFIG_DIR}" "${SECRETS_DIR}"

if [[ ! -f "${ENV_FILE}" ]]; then
  install -o root -g root -m 0644 "${SOURCE_DIR}/agent.env.example" "${ENV_FILE}"
  echo "ERROR: review and edit ${ENV_FILE}, then rerun this installer." >&2
  exit 1
fi
env_mode="$(stat -c '%a' "${ENV_FILE}")"
if [[ -L "${ENV_FILE}" ]] || [[ "$(stat -c '%u' "${ENV_FILE}")" != 0 ]] || (( (8#${env_mode} & 0022) != 0 )); then
  echo "ERROR: ${ENV_FILE} must be root-owned and not writable by group or other users." >&2
  exit 1
fi

declare -A seen_settings=()
while IFS= read -r setting_line || [[ -n "${setting_line}" ]]; do
  [[ -z "${setting_line}" || "${setting_line}" == \#* ]] && continue
  if [[ ! "${setting_line}" =~ ^([A-Z][A-Z0-9_]*)=([^[:space:]]*)$ ]]; then
    echo 'ERROR: agent.env contains a malformed setting; use one KEY=value per line without shell syntax.' >&2
    exit 1
  fi
  setting_name="${BASH_REMATCH[1]}"
  setting_value="${BASH_REMATCH[2]}"
  case "${setting_name}" in
    OBSERVABILITY_ENVIRONMENT|OBSERVABILITY_HOST|BACKEND_LOG_VOLUME|GRAFANA_METRICS_WRITE_URL|GRAFANA_METRICS_USER|GRAFANA_LOKI_WRITE_URL|GRAFANA_LOGS_USER) ;;
    *) echo "ERROR: unsupported setting in agent.env: ${setting_name}" >&2; exit 1 ;;
  esac
  if [[ -n "${seen_settings[${setting_name}]:-}" ]]; then
    echo "ERROR: duplicate setting in agent.env: ${setting_name}" >&2
    exit 1
  fi
  seen_settings["${setting_name}"]=1
  printf -v "${setting_name}" '%s' "${setting_value}"
  export "${setting_name}"
done < "${ENV_FILE}"

case "${OBSERVABILITY_ENVIRONMENT:-}" in
  staging) expected_host=boardbuddy-stg ;;
  production) expected_host=boardbuddy-prod ;;
  *) echo 'ERROR: OBSERVABILITY_ENVIRONMENT must be staging or production.' >&2; exit 1 ;;
esac
if [[ "${OBSERVABILITY_HOST:-}" != "${expected_host}" ]]; then
  echo "ERROR: OBSERVABILITY_HOST must be ${expected_host} for this environment." >&2
  exit 1
fi
if [[ "${BACKEND_LOG_VOLUME:-boardbuddy_backend_logs}" != boardbuddy_backend_logs ]]; then
  echo 'ERROR: the stable boardbuddy_backend_logs volume is required.' >&2
  exit 1
fi
if ! python3 - "${GRAFANA_METRICS_WRITE_URL:-}" "${GRAFANA_LOKI_WRITE_URL:-}" <<'PY'
import sys
from urllib.parse import urlsplit

expected = ("/api/prom/push", "/loki/api/v1/push")
for value, path in zip(sys.argv[1:], expected):
    parsed = urlsplit(value)
    if (parsed.scheme != "https" or not parsed.hostname or "<" in parsed.hostname or ">" in parsed.hostname
            or parsed.username or parsed.password
            or parsed.path != path or parsed.query or parsed.fragment):
        raise SystemExit(1)
PY
then
  echo 'ERROR: configure HTTPS Grafana Cloud metrics and Loki push URLs in agent.env.' >&2
  exit 1
fi
for setting_name in GRAFANA_METRICS_USER GRAFANA_LOGS_USER; do
  setting_value="${!setting_name:-}"
  if [[ -z "${setting_value}" || "${setting_value}" == *'<'* || "${setting_value}" == *'>'* ]]; then
    echo "ERROR: ${setting_name} must be set to the non-secret Grafana Cloud instance ID." >&2
    exit 1
  fi
done

if ! getent group boardbuddy-alloy >/dev/null; then
  groupadd --system boardbuddy-alloy
fi
if ! id boardbuddy-alloy >/dev/null 2>&1; then
  useradd --system --gid boardbuddy-alloy --home-dir /nonexistent --shell /usr/sbin/nologin boardbuddy-alloy
fi

readonly metrics_secret="${SECRETS_DIR}/grafana-metrics-write-token"
readonly logs_secret="${SECRETS_DIR}/grafana-logs-write-token"
readonly backend_secret="${SECRETS_DIR}/backend-metrics-scrape-token"
for secret_file in "${metrics_secret}" "${logs_secret}" "${backend_secret}"; do
  if [[ -L "${secret_file}" ]] || [[ ! -s "${secret_file}" ]] || [[ "$(stat -c '%u' "${secret_file}")" != 0 ]]; then
    echo "ERROR: create a non-empty root-owned secret file at ${secret_file}." >&2
    exit 1
  fi
  chown root:boardbuddy-alloy "${secret_file}"
  chmod 0640 "${secret_file}"
done

docker volume inspect boardbuddy_backend_logs >/dev/null || {
  echo 'ERROR: the stable backend log volume boardbuddy_backend_logs does not exist.' >&2
  exit 1
}
if [[ "$(docker volume inspect --format '{{.Mountpoint}}' boardbuddy_backend_logs)" != /var/lib/docker/volumes/boardbuddy_backend_logs/_data ]]; then
  echo 'ERROR: the backend log volume has a non-standard Docker root; update the Alloy paths after review.' >&2
  exit 1
fi
readonly backend_logs_dir=/var/lib/docker/volumes/boardbuddy_backend_logs/_data
setfacl -m u:boardbuddy-alloy:--x /var/lib/docker/volumes /var/lib/docker/volumes/boardbuddy_backend_logs
find "${backend_logs_dir}" -type d -exec setfacl -m u:boardbuddy-alloy:r-x,d:u:boardbuddy-alloy:r-x {} +
find "${backend_logs_dir}" -type f -name 'application*.log*' -exec setfacl -m u:boardbuddy-alloy:r-- {} +
if [[ -d /var/log/caddy ]]; then
  setfacl -m u:boardbuddy-alloy:r-x,d:u:boardbuddy-alloy:r-x /var/log/caddy
  find /var/log/caddy -type f -exec setfacl -m u:boardbuddy-alloy:r-- {} +
fi
if ! systemctl is-active --quiet node-exporter.service; then
  echo 'ERROR: node_exporter.service must be installed and active first.' >&2
  exit 1
fi
if ! curl --fail --silent --show-error --max-time 4 http://127.0.0.1:9100/metrics >/dev/null; then
  echo 'ERROR: node_exporter must respond on loopback port 9100.' >&2
  exit 1
fi

if docker inspect boardbuddy-backend >/dev/null 2>&1; then
  backend_ports="$(docker inspect --format '{{json .NetworkSettings.Ports}}' boardbuddy-backend)"
  if ! python3 -c 'import json,sys; ports=json.loads(sys.argv[1]); binds=[(port,b) for port,mappings in ports.items() for b in (mappings or []) if b.get("HostPort")=="9091"]; sys.exit(0 if len(binds)==1 and binds[0][0]=="8080/tcp" and binds[0][1].get("HostIp")=="127.0.0.1" else 1)' "${backend_ports}"; then
    echo 'ERROR: backend metrics port 9091 must be mapped only to 127.0.0.1:9091.' >&2
    exit 1
  fi
  if ! python3 - "${backend_secret}" <<'PY'
import sys
import urllib.error
import urllib.request

try:
    with open(sys.argv[1], encoding="utf-8") as handle:
        token = handle.read().strip()
    request = urllib.request.Request(
        "http://127.0.0.1:9091/actuator/prometheus",
        headers={"Authorization": "Bearer " + token, "Accept": "text/plain"},
    )
    with urllib.request.urlopen(request, timeout=5) as response:
        sample = response.read(4096)
    if response.status != 200 or b"# TYPE" not in sample:
        raise SystemExit(1)
except (OSError, TimeoutError, urllib.error.URLError):
    raise SystemExit(1)
PY
  then
    echo 'ERROR: authenticated backend Prometheus metrics scrape failed on loopback.' >&2
    exit 1
  fi
else
  echo 'ERROR: boardbuddy-backend is not running; deploy it before installing the metrics agent.' >&2
  exit 1
fi

temporary_dir="$(mktemp -d)"
cleanup() { rm -rf -- "${temporary_dir}"; }
trap cleanup EXIT
package="alloy-${VERSION}-1.${architecture}.deb"
curl --fail --location --proto '=https' --tlsv1.2 \
  --output "${temporary_dir}/${package}" \
  "https://github.com/grafana/alloy/releases/download/v${VERSION}/${package}"
printf '%s  %s\n' "${expected_sha256}" "${temporary_dir}/${package}" | sha256sum --check --status
dpkg-deb --extract "${temporary_dir}/${package}" "${temporary_dir}/root"
test -x "${temporary_dir}/root/usr/bin/alloy"

"${temporary_dir}/root/usr/bin/alloy" fmt --test "${SOURCE_DIR}/config.alloy"
"${temporary_dir}/root/usr/bin/alloy" validate "${SOURCE_DIR}/config.alloy"

install -m 0755 "${temporary_dir}/root/usr/bin/alloy" "${TARGET_DIR}/bin/alloy.new"
"${TARGET_DIR}/bin/alloy.new" --version >/dev/null
mv -f "${TARGET_DIR}/bin/alloy.new" "${TARGET_DIR}/bin/alloy"
install -o root -g boardbuddy-alloy -m 0640 "${SOURCE_DIR}/config.alloy" "${CONFIG_DIR}/config.alloy.new"
mv -f "${CONFIG_DIR}/config.alloy.new" "${CONFIG_DIR}/config.alloy"
install -o root -g root -m 0644 "${SOURCE_DIR}/boardbuddy-alloy.service" /etc/systemd/system/boardbuddy-alloy.service
install -d -o root -g root -m 0755 /var/log/caddy
systemctl daemon-reload
systemctl enable --now boardbuddy-alloy.service
systemctl restart boardbuddy-alloy.service
systemctl --no-pager --full status boardbuddy-alloy.service
