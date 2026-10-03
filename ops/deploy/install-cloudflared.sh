#!/usr/bin/env bash
set -euo pipefail
VERSION=2026.9.3
SHA256=77e26d8d900e0b8469f416239d14b5f296525fdf79fee6f511ef55609e3fbac2
[[ $(uname -s) == Linux && $(uname -m) == x86_64 ]] || { echo 'Pinned cloudflared requires Linux amd64' >&2; exit 1; }
: "${RUNNER_TEMP:?RUNNER_TEMP is required}"
umask 077
DOWNLOAD_DIRECTORY=$(mktemp -d "${RUNNER_TEMP}/boardbuddy-cloudflared.XXXXXX")
trap 'rm -f -- "${DOWNLOAD_DIRECTORY}/cloudflared"; rmdir -- "${DOWNLOAD_DIRECTORY}"' ERR
curl --fail --silent --show-error --location --proto '=https' --proto-redir '=https' \
  --connect-timeout 10 --max-time 120 --retry 3 \
  "https://github.com/cloudflare/cloudflared/releases/download/${VERSION}/cloudflared-linux-amd64" \
  --output "${DOWNLOAD_DIRECTORY}/cloudflared"
printf '%s  %s\n' "${SHA256}" "${DOWNLOAD_DIRECTORY}/cloudflared" | sha256sum --check --status
chmod 0700 "${DOWNLOAD_DIRECTORY}/cloudflared"
"${DOWNLOAD_DIRECTORY}/cloudflared" --version >&2
trap - ERR
printf '%s\n' "${DOWNLOAD_DIRECTORY}/cloudflared"
