#!/usr/bin/env bash
set -euo pipefail
[[ ${GHCR_AUTH_TOKEN} == 'dummy token;$(touch should-not-exist)' ]]
[[ -z ${TUNNEL_SERVICE_TOKEN_ID:-} && -z ${TUNNEL_SERVICE_TOKEN_SECRET:-} ]]
# Simulate a command that would consume a streaming script's subsequent lines.
cat >/dev/null
[[ ${TEST_FAIL_RECEIVER:-} != yes ]] || exit 42
printf 'mock release completed\n' > "${TEST_DIRECTORY}/receiver-ran"
