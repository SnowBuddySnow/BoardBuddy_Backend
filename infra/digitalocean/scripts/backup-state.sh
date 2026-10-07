#!/usr/bin/env bash
set -Eeuo pipefail

if [[ $# -ne 3 ]]; then
  echo "Usage: $0 BACKUP_DIRECTORY EXPECTED_DROPLET_ID AGE_RECIPIENT" >&2
  exit 2
fi

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
repo_root="$(git -C "${script_dir}" rev-parse --show-toplevel)"
backup_dir="$(cd "$1" && pwd -P)" || {
  echo 'ERROR: Backup directory must already exist.' >&2
  exit 1
}
expected_id="$2"
age_recipient="$3"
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
snapshot="$(mktemp "${backup_dir}/boardbuddy-droplet-${expected_id}-$(date -u +%Y%m%dT%H%M%SZ).tfstate.XXXXXXXX")"
encrypted_snapshot="${snapshot}.age"
cleanup() { rm -f -- "${snapshot}" "${encrypted_snapshot}"; }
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

raw_sha256="$(shasum -a 256 "${snapshot}" | awk '{print $1}')"
canonical_sha256="$(jq -S -f "${script_dir}/state-canonical.jq" "${snapshot}" | shasum -a 256 | awk '{print $1}')"
age --encrypt --recipient "${age_recipient}" --output "${encrypted_snapshot}" "${snapshot}"
chmod 0600 "${encrypted_snapshot}"
rm -f -- "${snapshot}"
trap - EXIT
printf 'Validated encrypted state snapshot: %s\n' "${encrypted_snapshot}"
shasum -a 256 "${encrypted_snapshot}"
printf 'Decrypted archive SHA-256 (exact bytes): %s\n' "${raw_sha256}"
printf 'Canonical state SHA-256 (stable comparison): %s\n' "${canonical_sha256}"
echo 'Upload this encrypted snapshot off-device and verify a downloaded copy before any state-changing operation.'
