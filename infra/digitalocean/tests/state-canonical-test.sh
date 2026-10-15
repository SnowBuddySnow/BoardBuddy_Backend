#!/usr/bin/env bash
set -Eeuo pipefail
root_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
filter="${root_dir}/scripts/state-canonical.jq"
canonicalize() { jq -S -f "${filter}"; }

state="$(jq -n '{
  version: 4, terraform_version: "1.12.2", serial: 2, lineage: "test-lineage",
  outputs: {name: {value: "test-droplet", type: "string", sensitive: false}},
  resources: [{mode: "managed", type: "digitalocean_droplet", name: "app",
    instances: [{attributes: {id: "123", tags: ["prod", "terraform"], user_data: "test-only-sensitive"}}]}],
  check_results: [
    {object_kind: "var", config_addr: "var.z", status: "pass", objects: [
      {object_addr: "var.z[1]", status: "pass"}, {object_addr: "var.z[0]", status: "pass"}]},
    {object_kind: "var", config_addr: "var.a", status: "pass", objects: [
      {object_addr: "var.a", status: "pass"}]}
  ]
}')"
expected="$(printf '%s\n' "${state}" | canonicalize)"
reordered="$(printf '%s\n' "${state}" | jq '.check_results |= (reverse | map(.objects |= reverse))' | canonicalize)"
test "${expected}" = "${reordered}"
test "$(printf '%s\n' "${expected}" | canonicalize)" = "${expected}"

expect_changed() {
  local changed
  changed="$(printf '%s\n' "${state}" | jq "$1" | canonicalize)"
  if [[ "${changed}" == "${expected}" ]]; then
    echo 'ERROR: Canonicalization hid a state value change.' >&2
    exit 1
  fi
}
expect_changed '.serial = 3'
expect_changed '.lineage = "different-lineage"'
expect_changed '.outputs.name.value = "different-name"'
expect_changed '.resources[0].instances[0].attributes.id = "456"'
expect_changed '.resources[0].instances[0].attributes.tags += ["unexpected"]'
expect_changed '.resources[0].instances[0].attributes.tags |= reverse'
expect_changed '.resources[0].instances[0].attributes.user_data = "different-sensitive-value"'
expect_changed '.check_results[0].status = "fail"'
expect_changed '.check_results[0].objects[0].status = "fail"'
expect_changed '.check_results[0].objects[0].failure_messages = ["failed check"]'
expect_changed 'del(.check_results[0])'
expect_changed '.check_results += [.check_results[0]]'

missing="$(printf '%s\n' "${state}" | jq 'del(.check_results)' | canonicalize)"
null="$(printf '%s\n' "${state}" | jq '.check_results = null' | canonicalize)"
empty="$(printf '%s\n' "${state}" | jq '.check_results = []' | canonicalize)"
test "${missing}" != "${null}"
test "${null}" != "${empty}"
printf '%s\n' "${missing}" | jq -e 'has("check_results") | not' >/dev/null
printf '%s\n' "${null}" | jq -e '.check_results == null' >/dev/null
echo 'Stable state comparison preserves all values and check-result membership/status.'
