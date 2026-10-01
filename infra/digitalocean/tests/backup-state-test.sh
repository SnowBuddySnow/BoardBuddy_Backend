#!/usr/bin/env bash
set -Eeuo pipefail
root_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
scratch="$(mktemp -d)"
trap 'rm -rf -- "${scratch}"' EXIT
age-keygen --output "${scratch}/identity" 2>/dev/null
recipient="$(age-keygen -y "${scratch}/identity")"
export TERRAFORM_BIN="${root_dir}/tests/mock-terraform-state.sh"
mkdir "${scratch}/success" "${scratch}/failure"

bash "${root_dir}/scripts/backup-state.sh" "${scratch}/success" 123 "${recipient}" >/dev/null
archives=("${scratch}/success/"*.age)
test "${#archives[@]}" -eq 1
test "$(find "${scratch}/success" -type f | wc -l | tr -d ' ')" -eq 1
age --decrypt --identity "${scratch}/identity" "${archives[0]}" | jq -e '
  .resources[0].instances[0].attributes.user_data == "test-only-sensitive-content"
' >/dev/null

expect_failure() {
  if bash "${root_dir}/scripts/backup-state.sh" "$@" >/dev/null 2>&1; then
    echo 'ERROR: Invalid backup request unexpectedly succeeded.' >&2
    exit 1
  fi
  test "$(find "${scratch}/failure" -type f | wc -l | tr -d ' ')" -eq 0
}
expect_failure "${scratch}/failure" 456 "${recipient}"
expect_failure "${scratch}/failure" 123 invalid-recipient
expect_failure "${scratch}/missing" 123 "${recipient}"
expect_failure "${root_dir}" 123 "${recipient}"
export MOCK_STATE_PULL_FAIL=1
expect_failure "${scratch}/failure" 123 "${recipient}"
echo 'Encrypted state snapshot and failure-cleanup contracts passed.'
