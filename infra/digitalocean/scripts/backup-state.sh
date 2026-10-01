#!/usr/bin/env bash
set -Eeuo pipefail

if [[ $# -ne 2 ]]; then
  echo "Usage: $0 BACKUP_DIRECTORY EXPECTED_DROPLET_ID" >&2
  exit 2
fi

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
repo_root="$(git -C "${script_dir}" rev-parse --show-toplevel)"
backup_dir="$(cd "$1" && pwd -P)" || {
  echo 'ERROR: Backup directory must already exist.' >&2
  exit 1
}
expected_id="$2"
terraform_bin="${TERRAFORM_BIN:-terraform}"

if [[ "${backup_dir}" == "${repo_root}" || "${backup_dir}" == "${repo_root}/"* ]]; then
  echo 'ERROR: Refusing to write a state backup inside the repository.' >&2
  exit 1
fi
if [[ ! "${expected_id}" =~ ^[1-9][0-9]+$ ]]; then
  echo 'ERROR: Expected Droplet ID must be a positive numeric ID.' >&2
  exit 1
fi

umask 077
snapshot="$(mktemp "${backup_dir}/boardbuddy-staging-$(date -u +%Y%m%dT%H%M%SZ).tfstate.XXXXXXXX")"
cleanup() { rm -f -- "${snapshot}"; }
trap cleanup EXIT

"${terraform_bin}" state pull > "${snapshot}"
if ! jq -e --arg expected_id "${expected_id}" '
  .lineage != null and (.serial | type == "number") and
  ([.resources[]?
    | select(.mode == "managed" and .type == "digitalocean_droplet" and .name == "app")
    | .instances[]?.attributes.id | tostring] == [$expected_id])
' "${snapshot}" >/dev/null; then
  echo 'ERROR: Snapshot does not contain exactly the expected imported Droplet.' >&2
  exit 1
fi

chmod 0600 "${snapshot}"
trap - EXIT
printf 'Validated state snapshot: %s\n' "${snapshot}"
shasum -a 256 "${snapshot}"
echo 'Keep a separate encrypted, off-device copy before any state-changing operation.'
