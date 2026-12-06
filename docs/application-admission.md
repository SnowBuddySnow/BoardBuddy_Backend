# Application admission and anonymous events

Related: [Web issue #141](https://github.com/SnowBuddySnow/BoardBuddy_Web/issues/141).

## Queue policy

Admission controls processing turns. Existing event capacity checks and season-house capacity
waitlists still decide the outcome. Enqueueing allocates no seat.

- Each event has one queue shared by accounts, public non-members and legacy guest links.
- Each season-house/date has one queue shared by all partner crews. A requesting account has one
  position per house/date, including when applying for a guest. Different dates are independent.
- Order is the sequence allocated under the database scope lock at the first eligible enqueue.
  There is no pre-opening queue or client-clock priority. Identity preparation and phone
  verification allocate neither a position nor capacity.
- One applicant at a time is admitted for 30 seconds. Polling does not renew this lease.
  Waiting applicants must heartbeat within 120 seconds. Rejoining after expiry, completion
  or leaving allocates a new sequence at the tail.
- JOIN and STATUS are idempotent while an entry is live. Reconnects within the heartbeat/lease
  window preserve position. Poll every two seconds.
- Completion commits with the application transaction. Validation failures roll completion
  back. The client releases a failed turn using LEAVE; expiry also frees abandoned turns.
  LEAVE never cancels a completed booking/application.
- Direct older application endpoints can enter an idle queue automatically, but receive 429
  when someone is ahead. Existing applications remain idempotent without allocating another
  seat or stranding a processing lease.
- Queue rows contain account IDs or the existing phone fingerprint, not raw identity or proofs.
  Terminal rows older than 24 hours are pruned on subsequent resource access. Scope counters
  remain so sequence numbers are never reused.

The single-lease policy is conservative. Measure latency in a dedicated environment before
increasing concurrency or changing lease sizes.

## HTTP contract

Admission uses POST because heartbeats mutate state. Responses use Cache-Control: no-store.
The body action is JOIN (default), STATUS or LEAVE.

| Endpoint | Identity and additional body |
| --- | --- |
| /api/events/{eventId}/admission | Account JWT |
| /api/crews/{crewId}/reservations/admission | JWT, date, optional guestId; server resolves the shared house |
| /api/public/events/{eventCode}/non-member/admission | Event-scoped verified proofToken |
| /api/public/event-guest-applications/admission | Legacy linkToken and verified proofToken |

Response data contains status, monotonic sequence, one-based position including the admitted
applicant, expiresAt (epoch milliseconds), and pollAfterMs. Status is NONE, WAITING, ADMITTED,
COMPLETED, LEFT or EXPIRED. Eligibility/opening is checked at enqueue and final mutation.
Signed-out callers cannot select an arbitrary identity.

GET /api/public/events?page=0&size=12 returns a summary slice (maximum size 30), ordered by
start time and ID. Only published, non-cancelled PUBLIC root events that have not ended are
discoverable. DRAFT and CANCELLED events are excluded before pagination; ordinary CLOSED
events remain visible until they end.
LINK_ONLY, crew/invite-only, unpublished drafts and child events are excluded before paging.
OPEN, UPCOMING, FULL and CLOSED are computed server-side. Summaries contain no attendee,
contact, chat, bank or consent details. Existing share links retain their access rules.

Public guests can verify their phone before opening. Proofs remain event-scoped and expire
after the existing 15 minutes; early applications remain rejected. Consent responses can carry
documentVersion and contentHash. Stale supplied versions/hashes produce 409 for renewed review.

## Verification

Use the shared MySQL fixture and disposable runner from TEST_GUIDE.md:

    bash ops/test/run-native-integration.sh check
    bash ops/test/run-native-integration.sh integrationTest --tests '*ApplicationAdmissionIntegrationTest'
    bash ops/test/run-native-integration.sh integrationTest --tests '*SeasonHouseAdmissionIntegrationTest'

The queue suite enqueues 1,000 operations across 100 repeated identities, checks unique
sequences, drains in order, covers expiry/leave/rollback, rejects bypass and overbooking,
and sends a 40-request authenticated burst through a real loopback Spring HTTP server.
Guest tests cover preparation, no early application, shared member/guest ordering,
stale consent, idempotency and proof expiry.

For an independently running disposable loopback app, create a PUBLIC open test event with
KUSBF association disabled and distinct active test accounts. Place one JWT per account in
a private JSON array file. This standalone burst never submits applications:

    python3 ops/load/application_admission.py --base-url http://127.0.0.1:8080 --event-id 123 --tokens-file /tmp/disposable-admission-jwts.json --requests 1000 --workers 24

It checks deduplication, rank/sequence uniqueness and one processing lease, then leaves
every entry. Use a fresh idle event and a burst completing within the 30-second lease.
The script permits loopback targets only; never use shared accounts/data.

## Rollout

Apply the additive Atlas desired schema and deploy Backend before the paired Web change.
Keep Hibernate at ddl-auto=validate; preserve backup, dry-run/apply and convergence checks.
Web labels the list Draft. Guest identity saving is an explicit browser-local opt-in with
seven-day expiry and a clear control. Proofs and consent are never saved with identity.
PRs target develop. Staging journeys and real SMS checks precede a separate develop-to-main
promotion. This change does not reopen disabled season-house features.
