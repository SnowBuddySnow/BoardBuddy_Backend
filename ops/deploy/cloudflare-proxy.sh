#!/usr/bin/env bash
set -euo pipefail
set +x
: "${CLOUDFLARED_BIN:?CLOUDFLARED_BIN is required}"
: "${TUNNEL_SERVICE_TOKEN_ID:?Cloudflare service token ID is required}"
: "${TUNNEL_SERVICE_TOKEN_SECRET:?Cloudflare service token secret is required}"
[[ $# -eq 1 && $1 =~ ^[a-zA-Z0-9][a-zA-Z0-9.-]*$ ]] || exit 1
# The token stays in the process environment, never command arguments or config.
exec "${CLOUDFLARED_BIN}" access ssh --hostname "$1"
