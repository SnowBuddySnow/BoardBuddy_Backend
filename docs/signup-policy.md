# Member signup availability

Developers control new signup by member type from **기능·운영 설정 → 가입 정책**.
The user administration board remains dedicated to member types and permissions.
The default is regular signup paused and student signup open. An absent policy row
uses these same defaults. Saving a change persists singleton row 1 in `signup_policy`;
settings survive restarts and apply to the next profile completion request.

`GET /api/signup-policy` is public and sends `Cache-Control: no-store`. It returns
`regularEnabled`, `studentEnabled`, `phone070Enabled` and nullable `version`. Developers change one type
with `PATCH /api/admin/signup-policy/REGULAR` or `/KUSBF`, supplying `enabled` and the
version last read. An outdated version returns 409 and must be reloaded, without
automatically replaying the write. `GENERAL` is a legacy unconfirmed profile state,
not a selectable signup policy type.

The account service checks the normalized type before saving a new profile. Missing
or legacy GENERAL values normalize to REGULAR, so older clients cannot bypass the
pause. Denied signup returns 403 with a user-facing message and leaves the account
pending. Social authentication can still establish a pending identity before the
user chooses a type; it does not complete registration.

Existing accounts keep login, profile-type confirmation, crew membership and roles.
Developer conversion of an existing account to a student remains independent of
new-signup availability. School-email verification does not grant crew membership.

## School email proof before profile completion

The authenticated pending account may start, confirm and read a signup school-email challenge under
`/api/accounts/onboarding/school-email-verifications`. Starting requires an active school and an
exact enabled domain, mail readiness and existing request throttles. Confirmation applies the
existing expiry and code-attempt controls. Neither code confirmation nor email-link confirmation
activates a pending account or grants school verification rights before signup finishes.

Profile completion may include `schoolEmailChallengeId`. Under account/challenge locks the service
checks the same account, student profile, selected school and normalized email, verified proof,
expiry and one-time consumption. Profile activation, proof consumption and university verification
commit together; a mismatched or invalid proof rolls back completion. The proof uses the existing
challenge table and requires no schema changes. An omitted proof keeps existing clients compatible.
Deploy these routes before the web's two-step signup. Sender readiness and live delivery must still
be checked in the target environment.

The declarative schema in `10_identity.sql` adds the policy table through Atlas.
Deploy the backend before the web client. The web client requires a successful
policy read before showing the signup form and disables paused choices. If the
policy is changed while a form is open, the server still denies a paused completion.

Release through the existing backup, Atlas dry-run/apply/convergence, image startup
and public revision checks. Reverting to a backend version predating this feature
also removes signup enforcement; retain a policy-aware backend when pausing signup.

Validation includes real MySQL tests for public read access, developer-only writes,
missing/legacy type bypass attempts, student signup, per-type pause/resume, existing
member access, stale policy versions and request validation.

## Temporary 070 phone allowance

The developer console's **070 번호** control uses the same persisted policy row and optimistic
version as member-type signup settings. `phone070Enabled` is returned by `GET /api/signup-policy`.
It defaults to false, including when no policy row exists. Developers update it with
`PATCH /api/admin/signup-policy/PHONE_070`, sending `{ "enabled": true, "version": <last read> }`.
A stale version returns 409; missing `enabled` returns 400. Ordinary users cannot change it.

When enabled, 11-digit domestic 070 numbers and their canonical +8270 equivalents are accepted
alongside 010. SMS verification, rate limits and number uniqueness remain required. When disabled,
new 070 verification, profile completion, guest registration and event applications are rejected.
Admission is checked again at completion, so a previously issued OTP or an open signup form
cannot bypass a later disable. Existing active 070 members can still log in and verify their
number to link another social login; existing event receipt lookup/cancellation remains available.
Normalization and SMS provider conversion continue recognizing 070 so stored identities remain usable.

Atlas adds `phone_070_enabled TINYINT(1) NOT NULL DEFAULT 0` to `signup_policy` from the desired SQL;
no manual migration is needed. Keep the existing backup, dry-run, apply, convergence and Hibernate
validation release sequence. Deploy this backend before the matching web client, then turn the
setting on in the developer console when temporary 070 admissions are desired. The setting has
no automatic expiry. Verify real 070 SMS delivery separately in staging.
