# Member signup availability

Developers control new signup by member type from the user administration board.
The default is regular signup paused and student signup open. An absent policy row
uses these same defaults. Saving a change persists singleton row 1 in `signup_policy`;
settings survive restarts and apply to the next profile completion request.

`GET /api/signup-policy` is public and sends `Cache-Control: no-store`. It returns
`regularEnabled`, `studentEnabled` and nullable `version`. Developers change one type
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
