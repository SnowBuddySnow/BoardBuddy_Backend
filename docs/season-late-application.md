# Season house late applications

A season house can keep accepting applications for remaining seats after its booking deadline.
The setting is per house, off by default, and gated by the `season-late-application` RELEASE flag
(staging ON, production OFF, removal #142). Product decisions were accepted on 2026-12-16 and are
recorded in the BoardBuddy Context Project.

## When a date is in the late phase

`ReservationSchedule.booking` decides the phase; seats are checked later under the day lock.

- The house is active, the date is today or later, and the date is not regularly bookable.
- Its regular booking period has ended: the `BOOKING_PERIOD` deadline has passed, or a weekly
  opening window has moved on to a later stay week.
- The date was offered by a cycle that already opened. `NOT_OPEN_YET` dates and dates in gaps
  between short windows never open.
- With **same-day block** on, the stay date itself is refused from 00:00 KST
  (`SAME_DAY_BOOKING_CLOSED`).

Always-open houses without a booking deadline (`STAY_DATE` or `PREVIOUS_WEEK`) are unaffected.

Cancellation never uses the late phase. `cancellationAllowed` and the matrix `pastCutoff` keep the
regular rules, so confirmed stays stay non-cancellable for members after the deadline.

## Seats and approval

- Seats are house-wide: per-crew `guaranteed_capacity` does not reserve seats after the deadline.
  The guest daily capacity still applies. `capacityLimited = false` always has a seat.
- Eligible waiters are promoted first (also without guarantees). If no seat remains, the
  application is refused with `LATE_CAPACITY_FULL` (409 on single-date paths; batch booking endpoints
  report it per date as `success: false` with the message); no `WAITING` row is created. If waiters
  are promoted into the last seats during that attempt, the promotions are committed before the
  refusal is returned.
- **First come** (`AUTO_APPROVE`) confirms immediately.
- **Manager review** (`MANAGER_APPROVAL`) creates `PENDING_APPROVAL`, which holds no seat and
  creates no usage charge. A guest whose crew uses `INVITE_WITH_MANAGER_APPROVAL` is always
  reviewed.
- Review uses `POST /api/crews/{crewId}/season-house/reservations/{id}/approval` with
  `{ "approve": true|false, "allowCapacityOverride": false }`, now for members as well as guests,
  own crew only (platform admins excepted). Approval rechecks the member's season pass and, for a
  full house, returns 409 `CAPACITY_OVERRIDE_REQUIRED` until the manager confirms an override.
  Rejection deletes an unpaid usage charge.
- Members may withdraw their own pending late application at any time.
- Managers of the booking crew get an in-app notice for each new review request; the applicant
  gets one when it is approved or rejected.

## API

- Policy reads and writes (`/season-house/policy`, `/api/season-houses/{id}/policy`, house detail)
  carry `lateApplicationEnabled`, `lateApplicationApprovalMode` and
  `lateApplicationSameDayBlocked`. Omitted fields keep stored values. Enabling while the flag is
  off returns 404 `FEATURE_NOT_AVAILABLE`.
- Availability and day views add `bookingMode` (`REGULAR`, `LATE_AUTO`, `LATE_REVIEW`) and the
  reasons `SAME_DAY_BOOKING_CLOSED` and `LATE_CAPACITY_FULL`. Reservation rows add
  `lateApplication`. The public guest availability shows only bookability, never head counts.

## Flag off

New late applications stop and availability falls back to the regular reasons. Existing pending
requests can still be approved, rejected and withdrawn.

## Release

Deploy the backend before the Web UI. Atlas declaratively adds `late_application_enabled`,
`late_application_approval_mode` and `late_application_same_day_blocked` to `season_houses` and
`late_application` to `reservations`, all defaulting off; no data transformation is needed. Keep
the backup, dry-run, apply, convergence and Hibernate `validate` checks. Rehearse flag OFF and ON
on staging before any production promotion.
