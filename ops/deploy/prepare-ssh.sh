#!/usr/bin/env bash
set -euo pipefail
set +x

fail() { echo "ERROR: $*" >&2; exit 1; }
SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
TRANSPORT=${SSH_TRANSPORT:-direct}
case "${SSH_ENVIRONMENT:-}" in
  staging|production) HOST_ALIAS="boardbuddy-${SSH_ENVIRONMENT}" ;;
  *) fail 'SSH_ENVIRONMENT must be staging or production' ;;
esac
[[ ${SERVER_USER:-} =~ ^[a-z_][a-z0-9_-]*$ ]] || fail 'Invalid SERVER_USER'
PORT=${SERVER_PORT:-22}
[[ ${PORT} =~ ^[0-9]{1,5}$ ]] || fail 'Invalid SERVER_PORT'
(( 10#${PORT} >= 1 && 10#${PORT} <= 65535 )) || fail 'Invalid SERVER_PORT'
case "${TRANSPORT}" in
  direct) HOST=${SERVER_HOST:-} ;;
  cloudflare)
    HOST=${CF_ACCESS_SSH_HOSTNAME:-}
    [[ -n ${TUNNEL_SERVICE_TOKEN_ID:-} && -n ${TUNNEL_SERVICE_TOKEN_SECRET:-} ]] || fail 'Cloudflare service credentials are required'
    [[ -x ${CLOUDFLARED_BIN:-} ]] || fail 'Verified cloudflared binary is required'
    [[ ${PORT} == 22 ]] || fail 'Cloudflare SSH routes must use port 22'
    ;;
  *) fail 'SSH_TRANSPORT must be direct or cloudflare' ;;
esac
[[ ${HOST} =~ ^[a-zA-Z0-9][a-zA-Z0-9.-]*$ ]] || fail 'Invalid SSH hostname'
[[ -n ${SERVER_SSH_KEY:-} ]] || fail 'SERVER_SSH_KEY is required'
# GitHub runner paths contain no shell/config substitutions. Reject unsafe paths
# instead of trying to quote multiple nested SSH/ProxyCommand grammars.
[[ ${RUNNER_TEMP:-} =~ ^/[a-zA-Z0-9_./-]+$ && ${SCRIPT_DIR} =~ ^/[a-zA-Z0-9_./-]+$ ]] || fail 'Unsafe runner or checkout path'
umask 077
SSH_DIRECTORY=$(mktemp -d "${RUNNER_TEMP}/boardbuddy-ssh.XXXXXX")
KEEP_CONFIG=0
cleanup_on_exit() {
  if [[ ${KEEP_CONFIG} == 0 ]]; then
    rm -f -- "${SSH_DIRECTORY}/identity" "${SSH_DIRECTORY}/known_hosts" "${SSH_DIRECTORY}/config"
    rmdir -- "${SSH_DIRECTORY}"
  fi
}
trap cleanup_on_exit EXIT
printf '%s\n' "${SERVER_SSH_KEY}" | tr -d '\r' > "${SSH_DIRECTORY}/identity"
ssh-keygen -y -f "${SSH_DIRECTORY}/identity" </dev/null >/dev/null 2>&1 || fail 'SSH private key must be valid and unencrypted'
cp "${SCRIPT_DIR}/known_hosts" "${SSH_DIRECTORY}/known_hosts"
{
  printf 'Host boardbuddy-deploy\n'
  printf '  HostName %s\n  User %s\n  Port %s\n' "${HOST}" "${SERVER_USER}" "${PORT}"
  printf '  IdentityFile %s/identity\n  UserKnownHostsFile %s/known_hosts\n' "${SSH_DIRECTORY}" "${SSH_DIRECTORY}"
  printf '  HostKeyAlias %s\n' "${HOST_ALIAS}"
  printf '  StrictHostKeyChecking yes\n  IdentitiesOnly yes\n  BatchMode yes\n'
  printf '  ConnectTimeout 20\n  ServerAliveInterval 15\n  ServerAliveCountMax 3\n'
  if [[ ${TRANSPORT} == cloudflare ]]; then
    printf '  ProxyCommand /bin/bash %s/cloudflare-proxy.sh %%h\n' "${SCRIPT_DIR}"
  fi
} > "${SSH_DIRECTORY}/config"
chmod 0600 "${SSH_DIRECTORY}/identity" "${SSH_DIRECTORY}/known_hosts" "${SSH_DIRECTORY}/config"
KEEP_CONFIG=1
printf '%s\n' "${SSH_DIRECTORY}/config"
