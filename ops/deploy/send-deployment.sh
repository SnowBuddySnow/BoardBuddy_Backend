#!/usr/bin/env bash
set -euo pipefail
set +x
: "${SSH_CONFIG_PATH:?SSH config is required}"
: "${TARGET_IMAGE:?Target image is required}"
: "${ENV_NAME:?Environment prefix is required}"
: "${APP_REVISION:?Application revision is required}"
: "${GHCR_ACTOR:?Registry username is required}"
: "${GHCR_AUTH_TOKEN:?Registry token is required}"
export BACKEND_DEPLOYMENT_MODE=${BACKEND_DEPLOYMENT_MODE:-single}
SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
script_body() {
  printf 'unset TUNNEL_SERVICE_TOKEN_ID TUNNEL_SERVICE_TOKEN_SECRET\n'
  cat "${SCRIPT_DIR}/deploy-remote.sh"
}
DEPLOY_SCRIPT_SHA256=$(script_body | sha256sum | cut -d ' ' -f 1)
export DEPLOY_SCRIPT_SHA256
# Receive the complete, checksummed non-secret body before executing it. Running
# Bash directly from the SSH stream lets child processes consume subsequent
# script lines from stdin, and a truncated transfer must never start a release.
REMOTE_WRAPPER='set -euo pipefail
set +x
umask 077
for NAME in TARGET_IMAGE ENV_NAME APP_REVISION GHCR_ACTOR GHCR_AUTH_TOKEN BACKEND_DEPLOYMENT_MODE DEPLOY_SCRIPT_SHA256; do
  IFS= read -r ASSIGNMENT
  [[ $ASSIGNMENT == "export ${NAME}="* ]] || exit 1
  eval "$ASSIGNMENT"
done
SCRIPT=$(mktemp /opt/boardbuddy/.incoming/deploy-script.XXXXXX)
trap '\''rm -f -- "$SCRIPT"'\'' EXIT
cat > "$SCRIPT"
[[ $(sha256sum "$SCRIPT" | cut -d " " -f 1) == "$DEPLOY_SCRIPT_SHA256" ]] || exit 1
bash "$SCRIPT" </dev/null'
# Pass shell-escaped values over encrypted stdin, not remote command arguments.
{
  for NAME in TARGET_IMAGE ENV_NAME APP_REVISION GHCR_ACTOR GHCR_AUTH_TOKEN BACKEND_DEPLOYMENT_MODE DEPLOY_SCRIPT_SHA256; do
    printf 'export %s=%q\n' "${NAME}" "${!NAME}"
  done
  script_body
} | timeout 40m ssh -F "${SSH_CONFIG_PATH}" boardbuddy-deploy "bash -c $(printf '%q' "${REMOTE_WRAPPER}")"
