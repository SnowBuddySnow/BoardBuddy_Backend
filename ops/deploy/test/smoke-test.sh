#!/usr/bin/env bash
set -euo pipefail
SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
TEST_DIRECTORY=$(mktemp -d)
export TEST_DIRECTORY
trap 'rm -rf -- "${TEST_DIRECTORY}"' EXIT
export RUNNER_TEMP="${TEST_DIRECTORY}"
ssh-keygen -q -t ed25519 -N '' -f "${TEST_DIRECTORY}/test-key"
export SERVER_SSH_KEY
SERVER_SSH_KEY=$(<"${TEST_DIRECTORY}/test-key")
export SSH_ENVIRONMENT=staging SERVER_USER=root SERVER_PORT=22 SERVER_HOST=152.42.195.70
export SSH_TRANSPORT=direct
CONFIG=$(bash "${SCRIPT_DIR}/prepare-ssh.sh")
ssh -G -F "${CONFIG}" boardbuddy-deploy 2>/dev/null > "${TEST_DIRECTORY}/resolved-config"
grep -qx 'hostname 152.42.195.70' "${TEST_DIRECTORY}/resolved-config"
grep -qx 'hostkeyalias boardbuddy-staging' "${TEST_DIRECTORY}/resolved-config"
grep -qx 'batchmode yes' "${TEST_DIRECTORY}/resolved-config"
grep -qx 'stricthostkeychecking true' "${TEST_DIRECTORY}/resolved-config"
! grep -q 'proxycommand' "${TEST_DIRECTORY}/resolved-config"
ssh-keygen -F boardbuddy-staging -f "$(dirname "${CONFIG}")/known_hosts" >/dev/null
[[ $(find "$(dirname "${CONFIG}")" -type f ! -perm 0600 | wc -l | tr -d ' ') == 0 ]]
SSH_CONFIG_PATH="${CONFIG}" bash "${SCRIPT_DIR}/cleanup-ssh.sh"
[[ ! -e ${CONFIG} ]]
CONFIG=$(SSH_ENVIRONMENT=production SERVER_HOST=206.189.93.103 bash "${SCRIPT_DIR}/prepare-ssh.sh")
ssh -G -F "${CONFIG}" boardbuddy-deploy 2>/dev/null > "${TEST_DIRECTORY}/resolved-config"
grep -qx 'hostkeyalias boardbuddy-production' "${TEST_DIRECTORY}/resolved-config"
ssh-keygen -F boardbuddy-production -f "$(dirname "${CONFIG}")/known_hosts" >/dev/null
SSH_CONFIG_PATH="${CONFIG}" bash "${SCRIPT_DIR}/cleanup-ssh.sh"

expect_failure() {
  if "$@" > "${TEST_DIRECTORY}/failure-log" 2>&1; then
    echo 'Expected configuration to fail closed' >&2
    exit 1
  fi
  [[ $(find "${RUNNER_TEMP}" -type d -name 'boardbuddy-ssh.*' | wc -l | tr -d ' ') == 0 ]]
}
expect_failure env SERVER_PORT=65536 bash "${SCRIPT_DIR}/prepare-ssh.sh"
expect_failure env SERVER_PORT=0 bash "${SCRIPT_DIR}/prepare-ssh.sh"
expect_failure env SERVER_HOST='host;touch-injected' bash "${SCRIPT_DIR}/prepare-ssh.sh"
expect_failure env SERVER_USER='root extra-config' bash "${SCRIPT_DIR}/prepare-ssh.sh"
expect_failure env SERVER_SSH_KEY=invalid-key bash "${SCRIPT_DIR}/prepare-ssh.sh"
expect_failure env SSH_ENVIRONMENT=other bash "${SCRIPT_DIR}/prepare-ssh.sh"
expect_failure env SSH_TRANSPORT=other bash "${SCRIPT_DIR}/prepare-ssh.sh"

export SSH_TRANSPORT=cloudflare CF_ACCESS_SSH_HOSTNAME=ssh-stg.example.com
export CLOUDFLARED_BIN="${SCRIPT_DIR}/test/fakes/cloudflared"
expect_failure bash "${SCRIPT_DIR}/prepare-ssh.sh"
export TUNNEL_SERVICE_TOKEN_ID=test-client-id TUNNEL_SERVICE_TOKEN_SECRET=test-client-secret
expect_failure env CF_ACCESS_SSH_HOSTNAME='' bash "${SCRIPT_DIR}/prepare-ssh.sh"
expect_failure env SERVER_PORT=2222 bash "${SCRIPT_DIR}/prepare-ssh.sh"
CONFIG=$(bash "${SCRIPT_DIR}/prepare-ssh.sh")
ssh -G -F "${CONFIG}" boardbuddy-deploy 2>/dev/null > "${TEST_DIRECTORY}/resolved-config"
grep -qx 'hostname ssh-stg.example.com' "${TEST_DIRECTORY}/resolved-config"
grep -q '^proxycommand /bin/bash .*/cloudflare-proxy.sh %h$' "${TEST_DIRECTORY}/resolved-config"
! grep -q 'test-client-' "${CONFIG}"
bash "${SCRIPT_DIR}/cloudflare-proxy.sh" ssh-stg.example.com
[[ $(tr '\n' ' ' < "${TEST_DIRECTORY}/proxy-arguments") == 'access ssh --hostname ssh-stg.example.com ' ]]

export SSH_CONFIG_PATH="${CONFIG}"
export TARGET_IMAGE='ghcr.io/test/backend:stg-sha' ENV_NAME=stg APP_REVISION=abc GHCR_ACTOR=test-actor
export GHCR_AUTH_TOKEN='dummy token;$(touch should-not-exist)'
# A fake receiver records only the preamble and command args, never executes the
# deployment body. Validate quoting by evaluating the preamble in a clean Bash.
PATH="${SCRIPT_DIR}/test/fakes:${PATH}" bash "${SCRIPT_DIR}/send-deployment.sh"
! grep -Fq "${GHCR_AUTH_TOKEN}" "${TEST_DIRECTORY}/remote-arguments"
bash -c 'unset GHCR_AUTH_TOKEN TUNNEL_SERVICE_TOKEN_ID TUNNEL_SERVICE_TOKEN_SECRET; source "$1"; [[ $GHCR_AUTH_TOKEN == "$2" && -z ${TUNNEL_SERVICE_TOKEN_ID:-} && -z ${TUNNEL_SERVICE_TOKEN_SECRET:-} ]]' \
  _ "${TEST_DIRECTORY}/remote-preamble" "${GHCR_AUTH_TOKEN}"
[[ ! -e should-not-exist ]]
install -d "${TEST_DIRECTORY}/sender" "${TEST_DIRECTORY}/remote"
cp "${SCRIPT_DIR}/send-deployment.sh" "${TEST_DIRECTORY}/sender/"
cp "${SCRIPT_DIR}/test/fakes/deploy-remote.sh" "${TEST_DIRECTORY}/sender/"
TEST_EXECUTE_RECEIVER=yes PATH="${SCRIPT_DIR}/test/fakes:${PATH}" bash "${TEST_DIRECTORY}/sender/send-deployment.sh"
grep -qx 'mock release completed' "${TEST_DIRECTORY}/receiver-ran"
[[ $(find "${TEST_DIRECTORY}/remote" -type f | wc -l | tr -d ' ') == 0 ]]
rm -f -- "${TEST_DIRECTORY}/receiver-ran"
if TEST_EXECUTE_RECEIVER=yes TEST_TRUNCATE_RECEIVER=yes PATH="${SCRIPT_DIR}/test/fakes:${PATH}" bash "${TEST_DIRECTORY}/sender/send-deployment.sh"; then
  echo 'A truncated deployment body must not execute' >&2
  exit 1
fi
[[ ! -e ${TEST_DIRECTORY}/receiver-ran ]]
[[ $(find "${TEST_DIRECTORY}/remote" -type f | wc -l | tr -d ' ') == 0 ]]
if TEST_EXECUTE_RECEIVER=yes TEST_FAIL_RECEIVER=yes PATH="${SCRIPT_DIR}/test/fakes:${PATH}" bash "${TEST_DIRECTORY}/sender/send-deployment.sh"; then
  echo 'A failed remote release must fail the sender' >&2
  exit 1
fi
[[ ! -e ${TEST_DIRECTORY}/receiver-ran ]]
[[ $(find "${TEST_DIRECTORY}/remote" -type f | wc -l | tr -d ' ') == 0 ]]

# A file deleted from the repository must also disappear from the host.
sync_bundle() {
  (cd "${TEST_DIRECTORY}/checkout" && TEST_EXECUTE_RECEIVER=yes PATH="${SCRIPT_DIR}/test/fakes:${PATH}" \
    bash "${SCRIPT_DIR}/sync-bundle.sh")
}
BUNDLE="${TEST_DIRECTORY}/checkout/.deploy-bundle"
HOST_BUNDLE="${TEST_DIRECTORY}/remote/.deploy-bundle"
APPROVALS=db/destructive-approvals
SCHEMA=src/main/resources/db/schema
install -d "${BUNDLE}/${APPROVALS}" "${BUNDLE}/${SCHEMA}" "${BUNDLE}/ops"
touch "${BUNDLE}/${APPROVALS}/README.md" "${BUNDLE}/${APPROVALS}/retired.sql" \
  "${BUNDLE}/${SCHEMA}/10_kept.sql" "${BUNDLE}/${SCHEMA}/20_retired.sql" "${BUNDLE}/ops/tool.sh"
sync_bundle
[[ -f ${HOST_BUNDLE}/${APPROVALS}/retired.sql && -f ${HOST_BUNDLE}/${SCHEMA}/20_retired.sql ]]
rm -- "${BUNDLE}/${APPROVALS}/retired.sql" "${BUNDLE}/${SCHEMA}/20_retired.sql"
touch "${BUNDLE}/ops/new-tool.sh"
if TEST_LOCK_BUSY=yes sync_bundle; then
  echo 'A bundle in use by a running release must not be replaced' >&2
  exit 1
fi
[[ -f ${HOST_BUNDLE}/${APPROVALS}/retired.sql && ! -e ${HOST_BUNDLE}/ops/new-tool.sh ]]
sync_bundle
[[ $(cd "${HOST_BUNDLE}" && find . -type f | LC_ALL=C sort | tr '\n' ' ') == \
  "./${APPROVALS}/README.md ./ops/new-tool.sh ./ops/tool.sh ./${SCHEMA}/10_kept.sql " ]]
grep -q '^-w 600 /opt/boardbuddy/.deploy.lock rm -rf -- ' "${TEST_DIRECTORY}/flock-arguments"

bash "${SCRIPT_DIR}/cleanup-ssh.sh"
echo 'SSH transport smoke tests passed.'
