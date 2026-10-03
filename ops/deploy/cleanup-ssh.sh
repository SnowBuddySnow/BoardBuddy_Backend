#!/usr/bin/env bash
set -euo pipefail
[[ -n ${SSH_CONFIG_PATH:-} ]] || exit 0
DIRECTORY=$(dirname -- "${SSH_CONFIG_PATH}")
[[ ${RUNNER_TEMP:-} =~ ^/[a-zA-Z0-9_./-]+$ ]] || exit 1
[[ ${SSH_CONFIG_PATH} == "${RUNNER_TEMP}"/boardbuddy-ssh.??????/config ]] || exit 1
rm -f -- "${DIRECTORY}/identity" "${DIRECTORY}/known_hosts" "${DIRECTORY}/config"
rmdir -- "${DIRECTORY}"
