# Crew invitations and onboarding

Crew invitations let applicants skip crew discovery and PIN entry. By default, accepting a link
creates a pending application. Crew managers can enable instant joining for valid invitation links
in Crew Settings → Danger Zone.

## Invitation lifecycle

- Active crew captains/managers create invitations for approved, active crews. The UI provides
  expiry/use limits, a locally generated QR and a copyable link. The raw credential is returned only
  at creation. Listing returns IDs, times and counts, never raw credentials or hashes.
- Tokens contain 32 cryptographically random bytes. Only SHA-256 hashes are stored. Defaults are
  72 hours / 50 uses; allowed bounds are 1–168 hours and 1–500 uses. Each crew has at most 20
  unrevoked, unexpired invitations. Operators can revoke links. Losing issuer manager access or
  an active account also disables their links.
- Public POST preview returns only crew name, affiliated school name, expiry and approval policy.
  It excludes member counts/rosters, PINs, inviter identity, contacts, bank/chat and operating settings.
  Unavailable/expired/revoked/fully used links share an unavailable response.
- Acceptance locks the active applicant, crew and invitation in that order. Scalar lookup avoids
  attaching a stale invitation before its pessimistic lock. It atomically enforces use limits and
  deduplicates invitation/account redemption and pending account/crew applications.
- With instant joining enabled, a new redemption immediately approves the application and creates
  an active `CREW_MEMBER` membership. An active account with a completed profile is required.
  School email verification is optional. Changes apply to existing links on their next new
  redemption. Enabling the setting alone leaves already submitted applications pending.
- When a link creates a pending application, `requires_operator_approval` keeps it in the existing
  manager review flow. PIN applications use the crew's separate PIN and school verification policy.
- Crew detail, member/manager lists and calendars require active membership (or explicit platform
  administration). A pending applicant cannot fetch a private roster by calling a legacy endpoint.
- Approval/rejection adds an account-targeted IN_APP notification in the same transaction. It does
  not send SMS/email. Previously submitted applications survive link expiration or revocation.
- The bounded in-memory limiter counts preview requests by direct peer (600/minute), acceptance by
  account (15/minute), and creation by account (10/hour). It ignores caller-provided forwarding headers.
  It is per application instance; proxy peers may share a bucket. Distributed/per-client edge quotas
  need explicit trusted-proxy configuration before a multi-instance rollout.

## HTTP and client boundaries

The public endpoint is only `POST /api/public/crew-invitations/preview`; acceptance and management
remain authenticated. Credentials travel in request bodies, not API paths/query strings. Responses
use `Cache-Control: no-store` and public preview uses `Referrer-Policy: no-referrer`.

Web links place proof in a fragment. The app captures it into tab-scoped continuation and removes
it from the address before initializing telemetry. SDK login attempts bind the captured invitation
both before and after the social-auth exchange; changing the invitation invalidates the attempt.
Only a positive internal event ID may be continued, never an arbitrary redirect URL. Server event
access checks remain authoritative. Receipts are account-bound and status is reloaded from the
server; explicit logout discards continuation. Client continuation expires after seven days.

`GET /api/accounts/onboarding` returns only the caller's verified phone identity, with no-store.
This allows interrupted signup to reuse the server's phone check. Profile completion still matches
that identity server-side. A failed recovery request leaves ordinary verification available.

## Rollout and review

Both repositories branch from develop and open PRs for maintainer review. Deploy this backend before
its matching web PR. Atlas applies the invitation tables and default-false policy flags using
ADR 0001's backup → dry-run → apply → convergence → Hibernate validation sequence. No numbered
migrations, database views, destructive transition or production promotion is introduced.

After the maintainer merges and staging deploys, verify revision/health, new and existing test-account
invitation journeys, interrupted signup, school selection, consent/read/close behavior, operator
approval and its notification, QR/revoke, and the first-event host-group handoff. Local synthetic
browser tests do not establish actual SMS/provider delivery or staging acceptance.

### Optional Kakao signup hints

Social login can return `signupPrefill` only for PENDING_PROFILE, using provider `kakao_account.name`
and `phone_number`, never a nickname as a real name. Hints do not update AccountProfile or
VerifiedPhoneIdentity, bypass SMS, link accounts by phone, or certify a legal identity. OAuth login
responses are no-store. Missing/declined/unapproved scopes remain compatible with manual signup;
Kakao console permission and consent setup for name/phone must be checked by the app operator.
No additional schema or provider permission request is introduced.
