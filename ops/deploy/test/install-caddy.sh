#!/usr/bin/env bash
# Isolated routing tests use the same minimum Caddy version observed on STG.
# This never installs or changes the proxy on a deployment host.
set -euo pipefail
case "$(uname -s)/$(uname -m)" in
  Linux/x86_64)
    PLATFORM=linux_amd64
    EXPECTED=ae18c0facae7c8ee872492a1ba63a4c7608915d6d9fe267aef4f869cf65ebd4b7f9ff57f609aff2bd52db98c761d877b574aea2c0c9ddc2ec53d0d5e174cb542
    ;;
  Darwin/arm64)
    PLATFORM=mac_arm64
    EXPECTED=183eafe744c414fc569351b689ed4f4eda67531267c621620a7a4e9644d0e2c0768b037723917fb16b5c2244d32f95191afed0b824e2031fe0067cd5fc6a4c6c
    ;;
  *) echo 'Unsupported Caddy test platform' >&2; exit 1 ;;
esac
DIRECTORY=$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/boardbuddy-caddy-test.XXXXXX")
ARCHIVE="${DIRECTORY}/caddy.tar.gz"
curl --fail --silent --show-error --location --retry 2 --connect-timeout 10 --max-time 120 \
  "https://github.com/caddyserver/caddy/releases/download/v2.6.2/caddy_2.6.2_${PLATFORM}.tar.gz" -o "${ARCHIVE}"
python3 - "${ARCHIVE}" "${EXPECTED}" <<'PY'
import hashlib, pathlib, sys
if hashlib.sha512(pathlib.Path(sys.argv[1]).read_bytes()).hexdigest() != sys.argv[2]:
    raise SystemExit('Caddy archive checksum mismatch')
PY
tar -xzf "${ARCHIVE}" -C "${DIRECTORY}" caddy
chmod 0755 "${DIRECTORY}/caddy"
printf '%s\n' "${DIRECTORY}/caddy"
