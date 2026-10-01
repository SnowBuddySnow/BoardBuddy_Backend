#!/usr/bin/env bash
set -Eeuo pipefail

root_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
summary_filter="${root_dir}/scripts/plan-summary.jq"

no_change_summary="$(printf '%s\n' '{"resource_changes":[]}' | jq -r -f "${summary_filter}")"
test "${no_change_summary}" = 'No infrastructure changes.'

changed_summary="$(jq -n '
  {resource_changes: [{
    address: "digitalocean_droplet.app",
    change: {
      actions: ["update"],
      before: {name: "boardbuddy-stg", tags: ["stg"], user_data: "do-not-print"},
      after: {name: "boardbuddy-stg", tags: ["boardbuddy", "staging", "stg", "terraform"], user_data: "still-do-not-print"}
    }
  }]}
' | jq -r -f "${summary_filter}")"
test "${changed_summary}" = $'update\tdigitalocean_droplet.app\n  tags: ["stg"] -> ["boardbuddy","staging","stg","terraform"]'
if [[ "${changed_summary}" == *do-not-print* ]]; then
  echo 'ERROR: Plan summary revealed a non-allowlisted field.' >&2
  exit 1
fi

echo 'Plan summary contract passed.'
