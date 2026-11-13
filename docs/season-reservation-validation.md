# Season reservation reopening and contention verification

The release default enables reservation routes again. SEASON_HOUSE_RESERVATIONS_ENABLED=false remains an emergency hold. Account, membership, crew opening, reservation-window and management-permission checks remain in place.

Monthly calendars now aggregate confirmed counts in MySQL inside [month start, next month start). Optional personal bookings are restricted to that crew, account and month. Lifetime usage uses COUNT. No Atlas schema, database views, migrations or deployment-order changes.

A real MySQL 8.4 test initially reproduced CannotAcquireLockException during ten simultaneous applications to a two-person day. Reservation and cancellation retries now handle pessimistic lock failures as well as existing optimistic/integrity failures, outside the failed transaction. Bounded 3–25ms staggered pauses reduce immediate collision; interruption stops retrying. The existing 200-attempt ceiling is preserved.

Validated locally on 2026-11-14:

- Full unit suite passed using an isolated temporary build directory, avoiding unrelated duplicate generated classes in the workspace build folder.
- FoundationApiIntegrationTest, SeasonHouseAvailabilityIntegrationTest and SeasonCalendarIntegrationTest passed against disposable MySQL 8.4.
- 120 historical days plus a selected-month confirmed/waiting/canceled fixture: monthly aggregate reads loaded zero ReservationBooking entities without personal overlays.
- 100 calendar reads across eight workers returned the expected selected-month result.
- Ten concurrent applications with capacity two: two confirmed, eight waiting with positions 1–8; duplicate application rejected; canceling a confirmed booking promoted the first waiting member without exceeding capacity.
- Reading an uninitialized day returned an empty status without creating a database row.

Commands used (JDK 25): `./gradlew -I /tmp/boardbuddy-clean-build.init.gradle test`, then `./gradlew -I /tmp/boardbuddy-clean-build.init.gradle integrationTest --tests '*SeasonCalendarIntegrationTest' --tests '*FoundationApiIntegrationTest' --tests '*SeasonHouseAvailabilityIntegrationTest'`. The temporary init script redirects layout.buildDirectory to a fresh /tmp location only. CI runs the complete unit/integration suite from a clean checkout.

These are correctness/concurrency regression checks, not a production traffic capacity or latency SLA. Before increasing traffic, measure staging tail latency, connection-pool waits, retry counts and error rates against an agreed load profile. A distributed admission queue with real tokens/positions is separate work; never present invented queue ranks to clients.
