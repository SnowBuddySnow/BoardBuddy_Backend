#!/usr/bin/env bash
set -euo pipefail

REPO_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
VALIDATOR="${REPO_DIR}/ops/validate-school-email-env.sh"
TEST_DIR=$(mktemp -d)
trap 'rm -rf "${TEST_DIR}"' EXIT

cat > "${TEST_DIR}/disabled.env" <<'EOF'
SCHOOL_EMAIL_SMTP_ENABLED=false
EOF
"${VALIDATOR}" "${TEST_DIR}/disabled.env" >/dev/null

cat > "${TEST_DIR}/ready.env" <<'EOF'
SCHOOL_EMAIL_SMTP_ENABLED=true
SCHOOL_EMAIL_FROM_ADDRESS=no-reply@boardbuddy.kr
SCHOOL_EMAIL_VERIFICATION_PROOF_PEPPER=0123456789abcdef0123456789abcdef
FRONTEND_BASE_URL=https://boardbuddy.kr
SMTP_HOST=smtp.resend.com
SMTP_PORT=587
SMTP_USERNAME=resend
SMTP_PASSWORD=re_test_value
SMTP_AUTH=true
SMTP_STARTTLS=true
EOF
"${VALIDATOR}" "${TEST_DIR}/ready.env" >/dev/null

sed 's|SMTP_PASSWORD=re_test_value|SMTP_PASSWORD=|' "${TEST_DIR}/ready.env" > "${TEST_DIR}/missing-secret.env"
if "${VALIDATOR}" "${TEST_DIR}/missing-secret.env" >/dev/null 2>&1; then
  echo "ERROR: Validator accepted an empty SMTP password." >&2
  exit 1
fi

sed 's|FRONTEND_BASE_URL=https://boardbuddy.kr|FRONTEND_BASE_URL=http://boardbuddy.kr|' "${TEST_DIR}/ready.env" > "${TEST_DIR}/insecure-url.env"
if "${VALIDATOR}" "${TEST_DIR}/insecure-url.env" >/dev/null 2>&1; then
  echo "ERROR: Validator accepted an insecure frontend URL." >&2
  exit 1
fi

for invalid_port in 0 65536 99999; do
  sed "s|SMTP_PORT=587|SMTP_PORT=${invalid_port}|" "${TEST_DIR}/ready.env" > "${TEST_DIR}/invalid-port.env"
  if "${VALIDATOR}" "${TEST_DIR}/invalid-port.env" >/dev/null 2>&1; then
    echo "ERROR: Validator accepted an invalid SMTP port." >&2
    exit 1
  fi
done
echo "School-email environment validator smoke test passed."
