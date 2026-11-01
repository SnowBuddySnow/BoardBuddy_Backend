# Groupize

Implements backend issues #21 and #22; the companion web workflow implements BoardBuddy_Web#14.
Existing crew admission work (#20 and BoardBuddy_Web#13) is already merged into develop.

## Workflow and API

All host endpoints require the existing event-manager permission (or platform administration).
Groupize works with both MANAGER_PLANNED and MEMBER_PLANNED events. Normal event registration is
the parent applicant pool. PENDING, JOINED and unfinished-consent applicants count toward a configured
maximum; only active accounts with PENDING or JOINED applications can be allocated.

| Method | Path below `/api` | Purpose |
| --- | --- | --- |
| GET | `/dashboard/events/{id}/groupize` | Applicant pool, subevents, saved placements, revision token |
| PUT | `/dashboard/events/{id}/groupize/configuration` | Enable Groupize and set `maximumApplicants` (null means unlimited), with current `revisionToken` |
| POST | `/dashboard/events/{id}/groupize/children` | Create 1–50 children from `children: [{title?, capacity?, capacityLimited?}]`, with current revision token |
| POST | `/dashboard/events/{id}/groupize/preview` | Validate `placements: [{userId, childEventId, locked}]`; optionally `randomize: true` and a reproducible `seed` |
| PUT | `/dashboard/events/{id}/groupize/assignments` | Atomically apply the reviewed placements and revision token |
| GET | `/events/{id}/family` | Parent and viewable children with the caller's participation status; no other applicants' identities |

Preview never writes placements. Randomization retains locked placements, balances group sizes,
and respects child capacities, current crew eligibility, allowed crews, and per-crew limits.
Insufficient capacity produces an error instead of dropping applicants silently. A manual plan
can leave applicants unassigned. At most one assignment is stored per parent/account.

Randomization uses capacitated matching, so earlier unlocked choices can move when another
applicant has fewer eligible children. Locked placements and existing external participants reserve
their slots. Crew quotas apply within each child; an existing external slot is not counted twice.
The allocator grows the least-loaded reachable groups to balance allocations and retains seeded
reproducibility. It does not place members into children that have removed them.

## Inheritance and ordinary event behavior

Children are real `events` rows. They snapshot description, activity/planning mode, application and
event dates, location, visibility/join policy, capacity settings, crew restrictions, chat access,
contact details, consent definitions/window, payment policy and refund instructions. Title and
capacity may be overridden at creation; normal event editing handles other changes. Children get
fresh IDs/public codes, timestamps, versions and consent-document identities. Shared organizer and
crew references continue to identify the actual host and eligible crews.

Later parent edits do not rewrite child snapshots. Nested grouping and organizer transfer of a
family are rejected. Children of a CLOSED parent start as DRAFT; otherwise they inherit the current
parent status. Hosts use normal event management to publish/close each child. Closing a parent
stops new parent registrations and does not close its children. Grouping closes when the parent
starts. Grouped parents/children must be closed or cancelled instead of physically deleted.

Assigned members get normal child participation. Fresh child consent is required, and parent
consent evidence is never copied. Removing or moving an allocation cancels the old participation
and its drafts while retaining historical evidence. A stale application cancellation/removal
also cancels/removes active child participation. Historical child rows cannot be used to rejoin
after the corresponding assignment has been removed.

Ordinary event list/detail and dashboard responses include `groupizeAdmissionAllowed`: null for a
root event, otherwise true only when the caller still has that child assignment and an eligible
PENDING/JOINED parent application. Clients use this flag for inactive child participation rather
than treating a historical CANCELLED row as permission to rejoin. Self-cancelling a still-assigned
child preserves eligibility to rejoin; normal schedule, capacity, consent and admission rules apply.

When a parent participant has already paid an identical fee/currency, a child PAID state explicitly
references that parent participation through `payment_credit_participant_id`; it does not create a
new charge. Different child fees require reconciliation before assignment. An independently paid
child participation cannot be reassigned or removed through Groupize until its payment is reconciled.

Correcting a source parent's payment status atomically updates every child still funded by that
credit. Marking the parent UNPAID or clearing its status makes those paid-event children UNPAID;
marking it PAID again restores their credit. Explicitly changing a child's payment status detaches
its credit and records an independent correction; memo-only edits retain the source. Independent
child payments are not overwritten by later parent corrections. These mutations use the same
parent-first lock as allocation, and payment changes invalidate outstanding allocation previews.

## Concurrency and schema

Host mutations lock the parent, children and applicant/child-participation rows. Normal admission
and management use the same parent-first event locking order. A revision fingerprint covers event
versions, applicant status/payment, documents, crew eligibility and saved assignments. Changed
snapshots return HTTP 409; clients refresh and preview again. Retrying an already-applied placement
set returns the current state without creating duplicate participation or resetting consent.

`capacity_limited=false` explicitly represents unlimited capacity; no numeric sentinel is used.
All changes are additive tables/columns/foreign keys in Atlas's desired schema. Hibernate remains
`ddl-auto=validate`. Release through the existing backup/dry-run/apply/convergence workflow.

## Verification readiness (#23)

This branch also packages the selected Clean Blue HTML/plain-text verification email, preflight
validation of enabled SMTP configuration in deployment, a secret-safe TLS/authentication probe,
and tests for expiry/replay, school/email binding, cooldowns and optional-delivery failure. Web
verification is controlled by `VITE_SCHOOL_EMAIL_AUTH_AVAILABLE` and defaults on; server status
still controls whether the selected school and transport are ready.

Live readiness is separate from automated proof. School-domain mappings (especially campuses that
share a domain) require operator confirmation, followed by a staging delivery/code/link test to
an authorized recipient. These inputs were requested in the implementation thread. No domains,
credentials, live-mail success, or deployment are invented or assumed by this PR. Use
`docs/resend-school-email-setup.md` for the existing rollout checklist; #23 remains open until the
operational checks are recorded.
