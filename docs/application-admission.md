# Application waiting room and anonymous events

Related: [Web issue #141](https://github.com/SnowBuddySnow/BoardBuddy_Web/issues/141).

## Waiting room policy

The waiting room meters throughput only. Existing event capacity checks and season-house
reservation-day serialization still decide every outcome. Entering the room allocates no seat.

- Each event has one room shared by accounts, public non-members and legacy guest links.
- Each season house has one room shared by all partner crews. An admitted member can book every
  date of one request (the booking screen sends several dates at once) and can submit again
  while the admission lasts. Guest bookings queue under the booking member.
- Up to `concurrent` applicants (default 50) are inside at once. While there is room and nobody
  waits, JOIN admits immediately; the queue only forms when the room is full.
- An admission lasts `lease` (default 10 minutes). Polling does not extend it. LEAVE frees the
  place early; the client sends it after a successful submission or when the screen closes.
- Waiting applicants must poll within `waiting-idle` (default 2 minutes) or lose their place.
  Rejoining after expiry or leaving goes to the tail with a new sequence.
- Applicants can wait from `pre-open` (default 30 minutes) before opening. Their order is a
  secret-keyed random draw per opening, so arriving earlier or rejoining before opening gains
  nothing. They are admitted at the opening instant, ahead of anyone who arrives afterwards.
  Legacy guest links verify phones only after opening, so they never wait before opening.
- All four values are environment variables: `APPLICATION_ADMISSION_CONCURRENT`,
  `APPLICATION_ADMISSION_LEASE`, `APPLICATION_ADMISSION_WAITING_IDLE`, `APPLICATION_ADMISSION_PRE_OPEN`.

### Tickets

Admission returns a ticket: `v1.<payload>.<HMAC-SHA256>` over the room, the principal and the
expiry, keyed from `JWT_SECRET` with domain separation. Application endpoints read it from the
`X-Admission-Ticket` header and verify it without touching the database. A ticket for another
room or principal, a tampered or expired ticket returns 429 and the client rejoins.

Without a ticket, a request passes only when nobody waits and the room has space, so older
clients keep working outside bursts but cannot overtake anyone waiting. Replays of an existing
event application return it before the ticket is checked. Season-house requests check the ticket
once per request before any date is written.

LEAVE does not revoke an issued ticket; it stays valid until its expiry. That is acceptable
because the room meters throughput and capacity is decided elsewhere.

### Locking

- Polls by admitted applicants only read. Waiting applicants write a heartbeat to their own row
  at most every 15 seconds.
- First joins and rejoins take the room's enqueue row lock briefly to create their place.
- Batch admission locks a separate admit row with `FOR UPDATE SKIP LOCKED`: whoever gets it
  expires ended leases and idle waiters, then admits the next applicants into every free place in
  queue order. Everyone else skips it, so no poll waits for another poll.
- Queue rows contain account IDs or the existing phone fingerprint, not raw identity or proofs.
  Ended rows older than 24 hours are pruned during batch admission.

## HTTP contract

Admission uses POST because heartbeats mutate state. Responses use Cache-Control: no-store.
The body action is JOIN (default), STATUS or LEAVE.

| Endpoint | Identity and additional body |
| --- | --- |
| /api/events/{eventId}/admission | Account JWT |
| /api/crews/{crewId}/reservations/admission | JWT, date, optional guestId; server resolves the shared house |
| /api/public/events/{eventCode}/non-member/admission | Event-scoped verified proofToken |
| /api/public/event-guest-applications/admission | Legacy linkToken and verified proofToken |

For season houses, `date` is the first date the member is booking; it decides whether the member
waits before an opening. The ticket covers the whole house.

Response data contains status, sequence, position, expiresAt, pollAfterMs, ticket and opensAt.
Status is NONE, WAITING, ADMITTED, LEFT or EXPIRED. Position is the one-based place among waiting
applicants; it is null before opening and once admitted. expiresAt and ticket are set while
ADMITTED. opensAt (epoch milliseconds) is set while waiting before opening. pollAfterMs is
1, 3 or 5 seconds by position (0.5 seconds when a place is about to open), 15 seconds before
opening with jitter at the opening instant, and 30 seconds once admitted. Eligibility and opening
are checked at JOIN and again by the application itself. Signed-out callers cannot select an
arbitrary identity.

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

The waiting-room suite runs with three places. It sends 1,000 joins across 100 repeated
identities, checks one place per identity and exactly three admitted, then drains in queue
order with tickets. It covers immediate admission while the room has space, ten-minute leases
that polling does not extend, idle waiters, rejoining at the tail, ticket binding and tampering,
the pre-opening shuffle and its no-reroll rule, ticketless bypass, overbooking, and a 40-request
authenticated burst through a real loopback Spring HTTP server. The season-house suite checks
one room shared by partner crews and one admission booking several dates. Guest tests cover
waiting before opening, shared member/guest ordering, stale consent, idempotency and proof expiry.

For an independently running disposable loopback app, create a PUBLIC open test event with
KUSBF association disabled and distinct active test accounts. Place one JWT per account in
a private JSON array file. This standalone burst never submits applications:

    python3 ops/load/application_admission.py --base-url http://127.0.0.1:8080 --event-id 123 --tokens-file /tmp/disposable-admission-jwts.json --requests 1000 --workers 24 --concurrent 50

It checks deduplication, sequence uniqueness, the admitted count, tickets and waiting ranks,
then leaves every entry. Use a fresh idle event. The script permits loopback targets only;
never use shared accounts/data.

## Rollout

Apply the additive Atlas desired schema and deploy Backend before the paired Web change.
Keep Hibernate at ddl-auto=validate; preserve backup, dry-run/apply and convergence checks.
Web labels the list Draft. Guest identity saving is an explicit browser-local opt-in with
seven-day expiry and a clear control. Proofs and consent are never saved with identity.
PRs target develop. Staging journeys and real SMS checks precede a separate develop-to-main
promotion. This change does not reopen disabled season-house features.
