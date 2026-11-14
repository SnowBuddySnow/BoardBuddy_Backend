# Crew teaching opt-in and reservation labels

Add `crews.teaching_enabled`, default false, through the existing Atlas declarative schema. Hibernate remains validate; no views, manual migrations or row rewrites. Existing release backup/dry-run/apply/convergence ordering remains mandatory.

Managed crew settings may opt in to teaching. Enabling a teaching request requires an active account/membership and crew, an open season house, the participant's own confirmed reservation and the crew opt-in. Turning the setting off does not delete historical requests; an active booking owner can withdraw an existing request.

Day responses include `memberRole` and `teachingRequested`. Roles are loaded in one membership query restricted to the crew and participants of the selected day. Guests remain identified by guestId. Private payment/memo details still require management permission.

Validation: full unit suite; disposable MySQL FoundationApiIntegrationTest and SeasonCalendarIntegrationTest, including default-off denial, member setting denial, captain opt-in, owner-only teaching updates and role/status responses. Existing reservation/concurrency regressions remain covered. Backend must be deployed before the companion frontend.

## Opening policy extension

A second additive nullable column, reservation_window_days, opts a crew into exact day counts (1 means one date, 0 means unbounded). Null preserves the legacy inclusive period behavior. reservationAlwaysOpen clears weekly day/time; frontend explicitly supplies 0 days when selecting unrestricted always-open mode.

Day responses also expose authoritative bookable/opensAt/unavailableReason. Past dates cannot be reserved. The same current-window calculation is used by display availability and actual reservation validation; future weekly windows report the next eligible opening time. API consumers must refresh and cannot rely on client time to authorize a write. Fixed-clock tests cover a one-day window, next week's opening, an unopened-date write rejection and unlimited dates.
