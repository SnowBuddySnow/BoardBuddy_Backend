#!/usr/bin/env bash

set -Eeuo pipefail

if [[ "${EUID}" -ne 0 ]]; then
  echo 'ERROR: run this installer as root.' >&2
  exit 1
fi

readonly SOURCE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
readonly CONFIG_PATH=/etc/boardbuddy/r2-backup.env

for command_name in age docker jq rclone systemctl; do
  command -v "${command_name}" >/dev/null 2>&1 || {
    echo "ERROR: install required command before continuing: ${command_name}" >&2
    exit 1
  }
done

install -d -m 0755 /usr/local/libexec/boardbuddy
install -d -m 0700 /etc/boardbuddy /var/lib/boardbuddy-backup
install -d -m 0755 /opt/boardbuddy
if [[ ! -e /opt/boardbuddy/.deploy.lock ]]; then
  install -m 0600 /dev/null /opt/boardbuddy/.deploy.lock
fi
install -m 0755 "${SOURCE_DIR}/boardbuddy-r2-backup.sh" /usr/local/libexec/boardbuddy/boardbuddy-r2-backup
install -m 0644 "${SOURCE_DIR}/boardbuddy-r2-backup.service" /etc/systemd/system/boardbuddy-r2-backup.service
install -m 0644 "${SOURCE_DIR}/boardbuddy-r2-backup.timer" /etc/systemd/system/boardbuddy-r2-backup.timer

if [[ ! -f "${CONFIG_PATH}" ]]; then
  install -m 0600 "${SOURCE_DIR}/r2-backup.env.example" "${CONFIG_PATH}"
  echo "Created ${CONFIG_PATH}; replace every placeholder before enabling the timer."
  exit 2
fi

chmod 0600 "${CONFIG_PATH}"
if grep -Eq 'replace-(with|on-host)' "${CONFIG_PATH}"; then
  echo "ERROR: ${CONFIG_PATH} still contains placeholders; timer was not enabled." >&2
  exit 1
fi
configured_environment="$(sed -n 's/^BOARD_BUDDY_ENVIRONMENT=//p' "${CONFIG_PATH}" | tail -1)"
if [[ "${configured_environment}" != production ]]; then
  echo "ERROR: R2 backups are production-only; ${CONFIG_PATH} must set BOARD_BUDDY_ENVIRONMENT=production." >&2
  exit 1
fi

systemctl daemon-reload
systemctl enable --now boardbuddy-r2-backup.timer
systemctl list-timers boardbuddy-r2-backup.timer --no-pager
