#!/usr/bin/env bash

set -Eeuo pipefail

if [[ "${EUID}" -ne 0 ]]; then
  echo 'ERROR: run this installer as root.' >&2
  exit 1
fi

readonly NODE_EXPORTER_VERSION=1.11.1
readonly SOURCE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

for command_name in curl sha256sum systemctl tar; do
  command -v "${command_name}" >/dev/null 2>&1 || {
    echo "ERROR: required command is unavailable: ${command_name}" >&2
    exit 1
  }
done

case "$(uname -m)" in
  x86_64|amd64)
    architecture=amd64
    expected_sha256=9f5ea48e5bc7b656f8a91a32e7d7deb89f70f73dabd0d974418aca15f37d6810
    ;;
  aarch64|arm64)
    architecture=arm64
    expected_sha256=ba1886efbd76cb96b0087c695ea8d1b9cb6e8aa946c996d744e9ee16c8e3591a
    ;;
  *)
    echo "ERROR: unsupported architecture: $(uname -m)" >&2
    exit 1
    ;;
esac

work_dir="$(mktemp -d)"
cleanup() {
  rm -rf -- "${work_dir}"
}
trap cleanup EXIT

archive="node_exporter-${NODE_EXPORTER_VERSION}.linux-${architecture}.tar.gz"
download_url="https://github.com/prometheus/node_exporter/releases/download/v${NODE_EXPORTER_VERSION}/${archive}"
curl --fail --location --proto '=https' --tlsv1.2 --output "${work_dir}/${archive}" "${download_url}"
printf '%s  %s\n' "${expected_sha256}" "${work_dir}/${archive}" | sha256sum --check --status
tar --extract --gzip --file "${work_dir}/${archive}" --directory "${work_dir}"

if ! getent group node_exporter >/dev/null; then
  groupadd --system node_exporter
fi
if ! id node_exporter >/dev/null 2>&1; then
  useradd --system --gid node_exporter --home-dir /nonexistent --shell /usr/sbin/nologin node_exporter
fi

install -d -m 0755 /etc/boardbuddy /var/lib/node_exporter/textfile_collector
install -m 0755 \
  "${work_dir}/node_exporter-${NODE_EXPORTER_VERSION}.linux-${architecture}/node_exporter" \
  /usr/local/bin/node_exporter
install -m 0644 "${SOURCE_DIR}/node-exporter.service" /etc/systemd/system/node-exporter.service
install -m 0755 "${SOURCE_DIR}/collect-container-metrics.sh" /usr/local/sbin/boardbuddy-collect-container-metrics
install -m 0644 \
  "${SOURCE_DIR}/boardbuddy-container-metrics.service" \
  "${SOURCE_DIR}/boardbuddy-container-metrics.timer" \
  /etc/systemd/system/

systemctl daemon-reload
systemctl enable --now node-exporter.service
systemctl enable --now boardbuddy-container-metrics.timer
systemctl start boardbuddy-container-metrics.service
systemctl --no-pager --full status node-exporter.service
systemctl --no-pager --full status boardbuddy-container-metrics.timer
