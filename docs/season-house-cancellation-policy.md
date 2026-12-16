# Season house cancellation deadlines

A season house can use a deadline relative to each overnight (`STAY_DATE`, the default),
one cancellation deadline for a Monday–Sunday stay week (`PREVIOUS_WEEK`), or matching booking
and cancellation periods (`BOOKING_PERIOD`). The original modes retain their behavior.
All deadlines use Korea Standard Time. Cancellation is allowed strictly before the configured
instant; at that instant, ordinary cancellation is blocked. Manager cancellation with an audit
reason remains available through the existing override endpoint.

For example, open booking on Sunday December 6, 2026 for December 14–20 and close cancellation
and new applications together on Friday December 11 at 23:59 KST:

```json
{
  "openDayOfWeek": "SUNDAY",
  "openTimeKst": "20:00",
  "openOffsetDays": 8,
  "bookingWindowDays": 7,
  "windowCountVersion": 2,
  "cancelCutoffMode": "BOOKING_PERIOD",
  "cancelCutoffDayOfWeek": "FRIDAY",
  "cancelCutoffTimeKst": "23:59"
}
```

The opening time above is an example; managers choose their own opening and deadline times.
December 14 through 20 share December 11 as their cancellation date. December 21–27 use
December 18. The rule follows each overnight's calendar week, including month/year boundaries,
regardless of the opening schedule or the number of dates accepted at once. A booking window
spanning several weeks therefore has a separate deadline for each week. In `BOOKING_PERIOD`, both actions close at this instant. Both are also blocked before the
opening, when the house is inactive, or outside the current booking date range. `PREVIOUS_WEEK`
only restricts cancellation and does not change booking availability. Neither mode changes capacity,
waitlist, membership or manager override rules.

Both `PUT /api/crews/{crewId}/season-house/policy` and
`PUT /api/season-houses/{seasonHouseId}/policy` accept the two new fields. The policy GET,
season house detail, matrix policy, and preview expose the same calculation. Reservation day
responses include `cancellable` alongside `bookable`; `BOOKING_CLOSED` identifies the common
deadline in availability responses. These describe date-policy availability, not individual
booking ownership or capacity. Omitted fields
preserve stored values. `cancelCutoffDayOffset` remains stored while weekly mode is active and
is used again when `cancelCutoffMode` is changed back to `STAY_DATE`.

The Web settings path is **시즌방 설정 → 취소 마감 → 신청 기간과 동일**.
Select **전주 금요일** and the desired time. The opening policy for this example is Sunday,
eight days before the first overnight, with seven overnight dates.

Post-deadline applications for remaining seats do not reopen cancellation; see
[season-late-application.md](season-late-application.md).

## Release

Deploy the backend before the Web UI. Atlas declaratively adds `cancel_cutoff_mode` (default
`STAY_DATE`) and `cancel_cutoff_day_of_week` (default `FRIDAY`) to `season_houses`, preserving
existing houses' daily deadlines. Keep the existing backup, dry-run, apply, convergence, and
Hibernate `ddl-auto=validate` release checks. No manual data transformation is needed.
Staging verification must cover saving/reloading the setting and cancelling before/at the cutoff
before any separate production promotion.
