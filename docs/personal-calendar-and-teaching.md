# Crew teaching opt-in and reservation labels

Add `crews.teaching_enabled`, default false, through the existing Atlas declarative schema. Hibernate remains validate; no views, manual migrations or row rewrites. Existing release backup/dry-run/apply/convergence ordering remains mandatory.

Managed crew settings may opt in to teaching. Enabling a teaching request requires an active account/membership and crew, an open season house, the participant's own confirmed reservation and the crew opt-in. Turning the setting off does not delete historical requests; an active booking owner can withdraw an existing request.

Day responses include `memberRole` and `teachingRequested`. Roles are loaded in one membership query restricted to the crew and participants of the selected day. Guests remain identified by guestId. Private payment/memo details still require management permission.

Validation: full unit suite; disposable MySQL FoundationApiIntegrationTest and SeasonCalendarIntegrationTest, including default-off denial, member setting denial, captain opt-in, owner-only teaching updates and role/status responses. Existing reservation/concurrency regressions remain covered. Backend must be deployed before the companion frontend.
