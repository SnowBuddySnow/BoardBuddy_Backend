#!/usr/bin/env bash
set -euo pipefail

ENV_FILE="${1:-.env}"

if [ ! -f "${ENV_FILE}" ]; then
  echo "ERROR: School-email configuration file does not exist: ${ENV_FILE}" >&2
  exit 1
fi

env_value() {
  local key="$1"
  local line
  line=$(grep "^${key}=" "${ENV_FILE}" | tail -n 1 || true)
  printf '%s' "${line#*=}"
}

fail() {
  echo "ERROR: $1" >&2
  exit 1
}

enabled=$(env_value SCHOOL_EMAIL_SMTP_ENABLED | tr '[:upper:]' '[:lower:]')
case "${enabled}" in
  false|"")
    echo "School-email SMTP is disabled; readiness validation skipped."
    exit 0
    ;;
  true) ;;
  *) fail "SCHOOL_EMAIL_SMTP_ENABLED must be true or false." ;;
esac

required_keys=(
  SCHOOL_EMAIL_FROM_ADDRESS
  SCHOOL_EMAIL_VERIFICATION_PROOF_PEPPER
  FRONTEND_BASE_URL
  SMTP_HOST
  SMTP_PORT
  SMTP_USERNAME
  SMTP_PASSWORD
  SMTP_AUTH
  SMTP_STARTTLS
)

for key in "${required_keys[@]}"; do
  value=$(env_value "${key}")
  if [ -z "${value}" ]; then
    fail "${key} must be set when school-email SMTP is enabled."
  fi
  case "${value}" in
    *replace-with*|*example.com*|*boardbuddy.example*)
      fail "${key} still contains a placeholder value."
      ;;
  esac
done

smtp_host=$(env_value SMTP_HOST | tr '[:upper:]' '[:lower:]')
smtp_port=$(env_value SMTP_PORT)
smtp_auth=$(env_value SMTP_AUTH | tr '[:upper:]' '[:lower:]')
smtp_starttls=$(env_value SMTP_STARTTLS | tr '[:upper:]' '[:lower:]')
from_address=$(env_value SCHOOL_EMAIL_FROM_ADDRESS)
frontend_base_url=$(env_value FRONTEND_BASE_URL)
proof_pepper=$(env_value SCHOOL_EMAIL_VERIFICATION_PROOF_PEPPER)

[ "${smtp_host}" != "localhost" ] || fail "SMTP_HOST cannot be localhost when delivery is enabled."
printf '%s' "${smtp_port}" | grep -Eq '^[0-9]{1,5}$' || fail "SMTP_PORT must be numeric."
[ "${smtp_port}" -gt 0 ] && [ "${smtp_port}" -le 65535 ] || fail "SMTP_PORT must be between 1 and 65535."
[ "${smtp_auth}" = "true" ] || fail "SMTP_AUTH must be true for the supported authenticated SMTP setup."
[ "${smtp_starttls}" = "true" ] || fail "SMTP_STARTTLS must be true for the supported SMTP setup."
printf '%s' "${from_address}" | grep -Eq '^[^[:space:]@]+@[^[:space:]@]+\.[^[:space:]@]+$' \
  || fail "SCHOOL_EMAIL_FROM_ADDRESS must be a valid email address."
printf '%s' "${frontend_base_url}" | grep -Eq '^https://[^[:space:]]+$' \
  || fail "FRONTEND_BASE_URL must be an HTTPS URL when delivery is enabled."
[ "${#proof_pepper}" -ge 32 ] \
  || fail "SCHOOL_EMAIL_VERIFICATION_PROOF_PEPPER must be at least 32 characters."
[ "${proof_pepper}" != "$(env_value SMTP_PASSWORD)" ] \
  || fail "The proof pepper must differ from the SMTP password."
[ "${proof_pepper}" != "$(env_value JWT_SECRET)" ] \
  || fail "The proof pepper must differ from the JWT secret."

case "${proof_pepper}" in
  *development-only*|boardbuddy-school-email-verification-*)
    fail "SCHOOL_EMAIL_VERIFICATION_PROOF_PEPPER must be an independent production secret."
    ;;
esac

echo "School-email SMTP configuration is ready."
