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
test "${changed_summary}" = $'update\tdigitalocean_droplet.app\n  tags: ["stg"] -> ["boardbuddy","staging","stg","terraform"]\n  other changed fields (values omitted): user_data'
if [[ "${changed_summary}" == *do-not-print* ]]; then
  echo 'ERROR: Plan summary revealed a non-allowlisted field.' >&2
  exit 1
fi

production_summary="$(jq -n '
  {resource_changes: [{
    address: "digitalocean_droplet.app",
    change: {
      actions: ["update"],
      before: {tags: ["prod"], ipv6: true, user_data: "do-not-print"},
      after: {tags: ["boardbuddy", "prod", "production", "terraform"], ipv6: true, user_data: "still-do-not-print"}
    }
  }]}
' | jq -r -f "${summary_filter}")"
test "${production_summary}" = $'update\tdigitalocean_droplet.app\n  tags: ["prod"] -> ["boardbuddy","prod","production","terraform"]\n  other changed fields (values omitted): user_data'

shutdown_summary="$(jq -n '
  {resource_changes: [{
    address: "digitalocean_droplet.app",
    change: {
      actions: ["update"],
      before: {graceful_shutdown: null},
      after: {graceful_shutdown: false}
    }
  }]}
' | jq -r -f "${summary_filter}")"
test "${shutdown_summary}" = $'update\tdigitalocean_droplet.app\n  graceful_shutdown: null -> false'

unlisted_summary="$(jq -n '
  {resource_changes: [{
    address: "digitalocean_droplet.app",
    change: {
      actions: ["update"],
      before: {user_data: "private-before"},
      after: {user_data: "private-after"}
    }
  }]}
' | jq -r -f "${summary_filter}")"
test "${unlisted_summary}" = $'update\tdigitalocean_droplet.app\n  other changed fields (values omitted): user_data'

ipv6_summary="$(jq -n '
  {resource_changes: [{
    address: "digitalocean_droplet.app",
    change: {
      actions: ["update"],
      before: {ipv6: true},
      after: {ipv6: false}
    }
  }]}
' | jq -r -f "${summary_filter}")"
test "${ipv6_summary}" = $'update\tdigitalocean_droplet.app\n  ipv6: true -> false'

resize_summary="$(jq -n '
  {resource_changes: [{
    address: "digitalocean_droplet.app",
    change: {
      actions: ["update"],
      before: {size: "s-1vcpu-1gb", resize_disk: true},
      after: {size: "s-1vcpu-2gb", resize_disk: false}
    }
  }]}
' | jq -r -f "${summary_filter}")"
test "${resize_summary}" = $'update\tdigitalocean_droplet.app\n  size: "s-1vcpu-1gb" -> "s-1vcpu-2gb"\n  resize_disk: true -> false'

echo 'Plan summary contract passed.'
