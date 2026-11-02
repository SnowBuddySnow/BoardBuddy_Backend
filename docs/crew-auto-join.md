# Verified-school crew admission

Issue: https://github.com/SnowBuddySnow/BoardBuddy_Backend/issues/20

`verifiedSchoolAutoJoinEnabled` defaults to `false`. Captains and active crew managers can set it
through `PATCH /api/crews/{crewId}/info`. Existing PIN visibility/reset permissions are unchanged.
Crew detail and discovery responses include the setting.

`POST /api/crews/{crewId}/applications` still accepts `{ "crewPIN": "0123" }` and returns HTTP 201.
Its response `data` now contains `{ "crewId": 11, "status": "JOINED" }` or
`{ "crewId": 11, "status": "PENDING" }`. Existing clients may continue ignoring the body.

| Policy | Applicant | Correct PIN outcome |
| --- | --- | --- |
| Auto-join off | Any account allowed by the existing verification-required policy | Pending review |
| Auto-join on | Active student, VERIFIED, profile school matches the crew's affiliated school | Active crew member |
| Auto-join on | Unverified, verification pending, other school, or missing school/profile | Pending review |
| Auto-join on | Crew has no affiliated school | Pending review |

Auto-join takes precedence over `schoolVerificationRequired` so unverified applicants can still
apply and receive manual approval. Turning auto-join off restores the saved verification-required
policy. No existing memberships are changed when either setting changes.

The PIN must contain exactly four ASCII digits and match its BCrypt hash. Inactive or unapproved
crews reject admission. An existing active membership or duplicate pending application is rejected.
Automatic admission can resolve an existing pending application after the student becomes verified.
It records APPROVED with a processing timestamp and no manager identity; manual approvals retain
their actual manager. Automatic admission grants only CREW_MEMBER with manager access off.

Admission and manual approval lock the applicant account before creating membership, and check
active membership with a locking read. This serializes simultaneous join attempts across crews and
prevents a stale membership read from admitting the account twice. No policy change bulk-admits
existing applicants. Automatic admission is evaluated when the applicant submits the correct PIN,
and synchronously when school email verification succeeds (code or activation link). The latter
only approves an existing pending application for an active, approved crew with the option still
on and a matching school. A fresh PIN submission is unnecessary. Cancelled/rejected applications
are excluded, and accounts already in a crew are skipped. If multiple crews qualify, the earliest
pending application wins; other crews remain pending. Verification and admission share one
transaction and the account lock used by PIN joins/manual approvals.

The schema change is an additive default-off column in Atlas's desired organization schema.
Release it through the existing backup, dry-run, apply, convergence, and Hibernate-validation flow.
This branch does not activate email delivery or deploy either application. School-verification
activation is tracked in https://github.com/SnowBuddySnow/BoardBuddy_Backend/issues/23.
