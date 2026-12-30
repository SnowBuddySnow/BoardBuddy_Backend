# Resend Setup For School Email Verification

BoardBuddy already sends school-verification mail through authenticated SMTP. Resend can provide
that transport without an application code change.

## 1. Verify the sending domain

1. Create a Resend account and add `boardbuddy.kr` as a sending domain.
2. Add the DNS records shown by Resend at the DNS provider for `boardbuddy.kr`.
3. Wait until Resend reports the domain as verified. The exact DNS values come from the Resend
   dashboard; do not copy values from another account or environment.
4. Create a sending-only API key for BoardBuddy. Treat the key as a production secret.

The initial sender address is `no-reply@boardbuddy.kr`. A mailbox is not required for sending, but
the domain must be verified. Configure a monitored reply address later if users should be able to
reply.

## 2. Prepare production variables

Place these values in `/opt/boardbuddy/.env` on the production backend host. Do not commit the API
key or proof pepper.

```dotenv
SCHOOL_EMAIL_SMTP_ENABLED=true
SCHOOL_EMAIL_FROM_ADDRESS=no-reply@boardbuddy.kr
SCHOOL_EMAIL_VERIFICATION_PROOF_PEPPER=<independent-random-secret-at-least-32-characters>
FRONTEND_BASE_URL=https://boardbuddy.kr

SMTP_HOST=smtp.resend.com
SMTP_PORT=2587
SMTP_USERNAME=resend
SMTP_PASSWORD=<resend-api-key>
SMTP_AUTH=true
SMTP_STARTTLS=true
```

Generate the proof pepper independently from the Resend API key and the JWT secret:

```bash
openssl rand -hex 32
```

Do not rotate the proof pepper while unexpired verification messages are outstanding. Rotation
invalidates their codes and links.

Before deployment, validate the file without printing any secret values:

```bash
ops/validate-school-email-env.sh /opt/boardbuddy/.env
```

The normal deployment runs this check before database backup or schema reconciliation. When SMTP
is disabled, the check remains a no-op so existing environments continue to deploy normally.

The application requires STARTTLS when `SMTP_STARTTLS=true`, verifies the SMTP server identity,
and bounds connect/read/write waits to 5/10/10 seconds so a stalled mail server does not hold a
request indefinitely.

`/actuator/health` skips SMTP so a mail outage cannot fail a deployment or trigger a backend
restart through that probe. A failed send logs a warning with the fully qualified exception
class (for example, `org.springframework.mail.MailSendException`) so the daily check can detect
it. The warning omits the recipient, exception message and stack trace. Use the probe below to
check connectivity without sending mail.

Use STARTTLS port `2587` for the current production host: authentication from that host passed on
this port, while `587` timed out. Both are supported by
[Resend's SMTP documentation](https://resend.com/docs/send-with-smtp).

Check TLS and credentials from the actual backend host without sending an email:

```bash
python3 ops/check-school-email-smtp.py .env.resend.local \
  --ssh-target root@206.189.93.103 \
  --identity-file /path/to/deployment-key
```

The check sends credentials over encrypted SSH stdin, never command arguments, and prints only a
success message or a sanitized failure. Keep the environment file ignored and owner-readable only.
A pending configuration file is not loaded by Compose; it must be reviewed and merged into the
deployment environment as part of the staged rollout below.

## 3. Confirm school domain data

Verification is offered only for schools that have at least one enabled `school_email_domains`
record. Use the school-management import described in `docs/school-verification-design.md`; preview
with `dryRun=true`, apply the reviewed payload, and disable imports again afterward.

Read the current catalog before importing an update and retain its school code, aliases, active
flag, and external identifiers. The import replaces helper rows; a domain-only payload can erase
existing catalog metadata. Domains match exactly, so any legitimate student subdomain needs its
own explicit entry. Do not assign a shared campus domain to one campus arbitrarily.

## 4. Staging smoke test

1. Configure and deploy staging first with a verified sender domain or subdomain.
2. Create a student profile using an address in a configured school domain.
3. Confirm receipt of the message and verify the six-digit code.
4. Request a second message and open the activation link in a signed-out/private browser.
5. Confirm both paths produce `VERIFIED`, expired/reused proofs fail, and resend limits are shown.
6. Check the Resend activity log for delivery, bounce, and suppression status.

After the staging test passes, apply the production variables and deploy the backend before the
enabled web build.

Use a separate verification pepper for staging. Save the existing environment file with mode
0600 before merging the mail-only pending settings, preserve the staging frontend URL, and
apply through the normal serialized deployment so backup, Atlas convergence, rollback, and public
health/revision checks still run. Validate both code and link paths using disposable signup-audit
accounts and a recipient who has agreed to receive the test messages. Delete the audit accounts
after their challenges are consumed.

SMTP activation does not re-enable mandatory crew school verification. Keep
`CREW_SCHOOL_VERIFICATION_ENFORCED=false` until a separate reactivation is approved.

## Rollout checkpoint (2026-10-02)

- Resend has verified `boardbuddy.kr`; the BoardBuddy key has sending-only access restricted to it.
- Sender: `no-reply@boardbuddy.kr`. The independent proof pepper and API key are stored in ignored,
  mode-0600 `.env.resend.local`, not in source control.
- Production-host TLS/authentication passed against `smtp.resend.com:2587` without sending mail.
- The same settings are staged as `/opt/boardbuddy/.env.school-email.pending`, mode 0600, owned by
  root. This file is deliberately **not** loaded by Compose. Live SMTP remains disabled.
- All five active production schools currently have no email-domain records: Yonsei University,
  Yonsei University (Mirae Campus), Ewha Womans University, Chungnam National University, and KAIST.
- Remaining: review school-to-domain mappings, preserve existing catalog metadata in the import,
  complete the staging code/link delivery test with an authorized recipient, and release through
  the normal backend GitHub production gate and web Vercel deployment.

Do not treat an SMTP authentication pass as a delivered-email or application-flow test. Domain
uniqueness must also be considered for campuses that share one email domain.

## Rollout audit (2026-10-31)

- Production and staging both passed a fresh STARTTLS/authentication probe against
  `smtp.resend.com:2587` without sending email.
- Production delivery is still disabled; its pending Resend settings remain separate from live
  configuration. The production catalog now contains several enabled school domains, so the
  October 2 list is historical and must not be replayed as the current catalog.
- Staging mail settings were prepared with owner-only permissions and an independent pepper.
  KAIST's `kaist.ac.kr` domain was previewed and imported while preserving its existing metadata.
- The normal staging deployment passed. The application sent a real verification email, the
  recipient confirmed inbox receipt and completed its activation link, and the server reported
  `VERIFIED`. The disposable signup-audit account was then deleted through its cleanup API.
- Before production activation, complete the staging inbox/code/link checks and release these
  exact-domain and bounded-SMTP changes through `develop`, then promote verified staging to `main`.
