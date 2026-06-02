# Reservation Core Remake Goal

Audit and remake `BoardBuddy_Backend` reservation core logic end to end while preserving current supported behavior where reasonable. Focus on reservation opening policy, reservation day lifecycle, waitlist correctness, cancellation and rebooking, duplicate prevention, concurrency safety, and API shape. Endpoint structure may change if needed.

## Context

- Reservation is for school/crew seasonal accommodation, higher stakes than party.
- Each crew/school can have different reservation opening policy:
  - `reservation_open_day`
  - `reservation_open_time`
  - `reservation_open_offset_days`
  - `reservation_period_limit_days`
  - `daily_capacity`
  - `capacity_limited`
- Keep the current model usable, but it is acceptable to add fields, tables, migrations, and reshape endpoints.
- Existing behavior to preserve where still valid:
  - only active accounts can reserve
  - requester must be active crew member
  - capacity-limited days confirm until capacity, then waitlist
  - unlimited-capacity days confirm directly
  - concurrent requests must not oversell
  - duplicate active reservations for same account/guest/date must be rejected

## Required Work

1. Read current account, crew, reservation, migration, and test code.
2. Identify current reservation behavior and document which behavior is preserved, changed, or removed.
3. Redesign reservation lifecycle:
   - enforce crew reservation opening policy
   - reject too-early or too-late reservation attempts
   - validate allowed reservation date range
   - make reservation day creation deterministic, preferably pre-creatable or safe under contention
   - define cancellation behavior
   - define active duplicate behavior after cancellation
4. Remake waitlist logic:
   - `WAITING` must be an actual queue, not just a status
   - preserve ordering deterministically
   - promote next eligible waiting reservation when a confirmed reservation is canceled
   - avoid promoting canceled or ineligible entries
   - expose enough data to inspect confirmed vs waiting state
5. Fix database constraints:
   - allow canceled reservations to stop blocking rebooking
   - keep duplicate active reservation prevention for account and guest
   - add generated active keys or equivalent constraints
   - add indexes needed for date, status, and waitlist lookups
6. Review guest reservation behavior:
   - make requester, participant account, and guest rules explicit
   - prevent duplicate guest bookings correctly
   - preserve or improve current guest model without mixing it with account membership
7. Improve service/API design:
   - endpoints may change if needed
   - support create reservation, cancel reservation, list reservation days/status, and inspect waitlist state
   - return clear statuses and errors
   - avoid partial-success surprises for multi-date requests, or explicitly model batch results
8. Add or update tests:
   - opening policy accepts/rejects at correct times
   - reservation period limit works
   - confirmed until capacity then waiting
   - concurrent booking does not oversell
   - duplicate active reservation rejected
   - canceled reservation can be rebooked
   - canceling confirmed reservation promotes next waiting entry
   - canceling waiting reservation does not affect confirmed count
   - guest duplicate behavior
   - API integration coverage with MySQL/Testcontainers if existing pattern supports it
9. Verify:
   - `./gradlew clean test`
   - `./gradlew bootJar`
   - `docker compose config`
   - `docker build` if runtime or migration behavior changed
   - search for stale assumptions around `WAITING`, cancellation, opening policy, and active duplicate constraints
10. Update docs:
    - document reservation lifecycle
    - document opening policy semantics
    - document waitlist/promotion rules
    - document any endpoint changes

## Constraints

- Do not couple reservation waitlist to party waitlist.
- Do not weaken concurrency guarantees.
- Do not rely on manually staggered opening times as correctness.
- Keep changes scoped to reservation/account/crew boundaries unless shared infrastructure is clearly needed.
- Preserve unrelated user changes.
- Commit cleanly when complete.
