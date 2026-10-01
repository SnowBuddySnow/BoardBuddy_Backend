#!/usr/bin/env bash
set -Eeuo pipefail
test "$*" = 'state pull'
if [[ "${MOCK_STATE_PULL_FAIL:-0}" == 1 ]]; then
  exit 1
fi
printf '%s\n' '{"version":4,"lineage":"test-only-lineage","serial":2,"resources":[{"mode":"managed","type":"digitalocean_droplet","name":"app","instances":[{"attributes":{"id":"123","user_data":"test-only-sensitive-content"}}]}]}'
