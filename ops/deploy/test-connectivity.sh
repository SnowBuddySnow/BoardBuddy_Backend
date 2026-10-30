#!/usr/bin/env bash
set -euo pipefail
: "${SSH_CONFIG_PATH:?SSH config is required}"
[[ ${RUNNER_TEMP:-} =~ ^/[a-zA-Z0-9_./-]+$ ]] || { echo 'Unsafe runner path' >&2; exit 1; }
case "${SSH_ENVIRONMENT:-}" in
  staging) EXPECTED_HOST=boardbuddy-stg ;;
  production) EXPECTED_HOST=boardbuddy-prod ;;
  *) echo 'Invalid SSH_ENVIRONMENT' >&2; exit 1 ;;
esac
ACTUAL_HOST=$(timeout 120s ssh -F "${SSH_CONFIG_PATH}" boardbuddy-deploy hostname)
[[ ${ACTUAL_HOST} == "${EXPECTED_HOST}" ]] || { echo 'Unexpected target host' >&2; exit 1; }
umask 077
PROBE=$(mktemp "${RUNNER_TEMP}/boardbuddy-ssh-probe.XXXXXX")
REMOTE_PROBE="/opt/boardbuddy/.incoming/$(basename "${PROBE}")"
cleanup() {
  rm -f -- "${PROBE}"
  timeout 30s ssh -F "${SSH_CONFIG_PATH}" boardbuddy-deploy "rm -f -- '${REMOTE_PROBE}'" || true
}
trap cleanup EXIT
printf 'BoardBuddy SSH/SFTP connectivity probe\n' > "${PROBE}"
timeout 120s ssh -F "${SSH_CONFIG_PATH}" boardbuddy-deploy 'install -d /opt/boardbuddy/.incoming'
timeout 120s scp -F "${SSH_CONFIG_PATH}" "${PROBE}" "boardbuddy-deploy:${REMOTE_PROBE}"
LOCAL_SHA=$(sha256sum "${PROBE}" | cut -d ' ' -f 1)
REMOTE_SHA=$(timeout 120s ssh -F "${SSH_CONFIG_PATH}" boardbuddy-deploy "sha256sum '${REMOTE_PROBE}'" | cut -d ' ' -f 1)
[[ ${LOCAL_SHA} == "${REMOTE_SHA}" ]] || { echo 'Transferred probe checksum mismatch' >&2; exit 1; }
echo "Verified unattended SSH and SFTP to ${EXPECTED_HOST}; no application deployment performed."
