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

## Normalization Notes

- Account authentication, profile, crew membership, and application data are separated so non-key attributes depend only on their table key.
- Reservation capacity policy is snapshotted on `reservation_days`; reservation status and teaching request data live on the reservation record.
- Derived counts are intentionally not stored. Confirmed and waiting totals are calculated from `reservations` inside a transaction while `reservation_days.version` provides optimistic concurrency control.
