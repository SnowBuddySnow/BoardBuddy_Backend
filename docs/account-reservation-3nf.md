# Account and Reservation 3NF Model

## Account Management

- `accounts` stores the account lifecycle only: status, optimistic version, and timestamps.
- `social_identities` stores provider-specific login identifiers. Provider user IDs and social profile data are separated from the core account so additional providers do not create repeating columns.
- `account_profiles` stores the one profile row for an account. School and student-number uniqueness lives here because it depends on the profile, not on authentication.
- `crews` stores crew configuration, including reservation opening rules and capacity policy.
- `crew_memberships` stores the account-to-crew relationship with role and membership state. A generated `active_key` enforces one active crew per account without blocking historical rows.
- `membership_applications` stores application history. A generated `pending_key` prevents duplicate pending applications while allowing previous approved, rejected, or canceled records to remain as history.

## Reservations

- `guests` stores reusable guest identity data by name and phone number.
- `reservation_days` stores one row per crew/date capacity snapshot. This is the optimistic-locking aggregate for reservation concurrency through its `version` column.
- `reservations` stores each reservation record. A reservation has exactly one participant: either an account or a guest. The requester is tracked separately so member-created guest reservations remain auditable.
- Canceled reservations are historical records. Generated active keys enforce duplicate prevention only for active `CONFIRMED` or `WAITING` reservations, so a canceled reservation does not block rebooking.
- `WAITING` reservations carry `waitlist_position`; this makes the waitlist an ordered queue rather than a passive status.

## Reservation Opening Policy

- If a crew has no `reservation_open_day` or no `reservation_open_time`, reservation remains compatible with the legacy always-open behavior.
- If both are configured, the current reservation window is based on the most recent occurrence of `reservation_open_day` at `reservation_open_time`.
- `reservation_open_offset_days` shifts the first eligible reservation date after the opening time.
- `reservation_period_limit_days` defines the final eligible reservation date for the current window.
- Reservation attempts outside the current window are rejected by the service, not left to UI timing.

## Reservation Lifecycle

- A reservation attempt requires an active account and active crew membership.
- If the reservation day does not exist, the service may create it with a capacity snapshot from the crew.
- If confirmed capacity remains, the booking becomes `CONFIRMED`.
- If capacity is full, the booking becomes `WAITING` with the next deterministic waitlist position.
- Canceling a `WAITING` reservation removes it from the active queue and does not affect confirmed count.
- Canceling a `CONFIRMED` reservation promotes the next active waiting reservation, ordered by `waitlist_position`, then creation time, then id.
- Account and guest participants are duplicate-checked independently. Guest reservations keep the requester audit field while the participant is the guest.

## Preserved, Changed, Removed

- Preserved:
  - active account and active crew membership are required
  - capacity-limited reservation days confirm until capacity and then waitlist
  - unlimited-capacity reservation days confirm directly
  - reservation day optimistic locking remains the concurrency boundary
  - duplicate active account/guest bookings are rejected
- Changed:
  - configured opening policies are now enforced by the backend
  - `WAITING` now has queue position and promotion behavior
  - batch reservation responses explicitly report per-date failure instead of hiding partial outcomes
  - canceled reservations no longer block rebooking
- Removed:
  - reliance on manually staggered opening times as correctness
  - passive waitlist status without deterministic ordering or promotion

## Reservation API Shape

- `POST /api/crews/{crewId}/reservations`
  - Accepts a list of dates and optional `guestId`.
  - Returns an explicit per-date result containing `success`, `status`, `reservationId`, `waitlistPosition`, `attempts`, and `message`.
  - This preserves batch date input while making partial success/failure visible.
- `DELETE /api/crews/{crewId}/reservations/{reservationId}`
  - Cancels an active reservation and promotes the next waiting entry when appropriate.
- `GET /api/crews/{crewId}/reservations/days?from=...&to=...`
  - Lists reservation day snapshots with confirmed/waiting counts and booking state.
- `GET /api/crews/{crewId}/reservations/days/{reservationDate}`
  - Inspects one reservation day.
- `POST /api/crews/{crewId}/reservations/days/prepare`
  - Pre-creates reservation days for a date range so opening-time requests do less setup work.

## Normalization Notes

- Account authentication, profile, crew membership, and application data are separated so non-key attributes depend only on their table key.
- Reservation capacity policy is snapshotted on `reservation_days`; reservation status and teaching request data live on the reservation record.
- Derived counts are intentionally not stored. Confirmed and waiting totals are calculated from `reservations` inside a transaction while `reservation_days.version` provides optimistic concurrency control.
