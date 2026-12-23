# Season stay benefits

Work starts from develop (080dba3), on `feat/season-stay-benefits`. Deployment is handled separately after review and merge.

## Pass accounting

Managers register a member's 5-night, 10-night, custom or unlimited pass with a date range. Pass periods cannot overlap; previous seasons remain stored. An unregistered member keeps the existing booking behavior, so rollout does not lock out an existing crew. Registered passes must cover the requested night.

- **Used**: confirmed reservations explicitly marked completed by an operator after the stay date.
- **Reserved**: confirmed reservations not yet marked completed, including historical stays awaiting operator confirmation.
- **Available**: allowance minus all confirmed reservations in the pass period. Waitlisted and canceled reservations do not consume nights.
- Unlimited passes still obey the house's daily capacity.
- Pass edits cannot reduce the allowance below committed nights. Operator pass/completion edits are recorded in the existing manager action log.
- Past stays cannot be canceled by a member to recover quota. No automatic late-cancellation or no-show penalty was introduced.

Bookings for different dates serialize on the active membership row, at READ COMMITTED isolation, before checking quota. Waitlist promotion rechecks membership, pass period and quota. The first eligible waiter is promoted; an ineligible waiter retains their place until eligible again. New applications respect eligible existing waiters. A bounded background sweep rechecks vacant days when quota is restored or capacity increases.

Pre-service Kakao poll history is not imported or inferred. Operators must verify any historical usage separately; this release counts recorded service reservations only.

## Notifications

A booking transaction records durable jobs. A separate worker delivers the promotion notice and the stay-day reminder to the existing **IN_APP** notification feed. Reminders become due at **10:00 Asia/Seoul** on the stay date; a booking confirmed later that day gets its reminder on the next worker scan. Canceled/waiting bookings are suppressed at delivery. Guest notices go to the requesting member.

Delivery and job acknowledgement commit together under a job row lock, preventing duplicate notifications across workers. Failed jobs retry with a delay up to 15 minutes. Jobs survive restarts; messages are not sent through Kakao, SMS, email or Web Push in this release. When [Expo push](mobile-push.md) is enabled, registered members also get a generic prompt to open the feed. The worker scans every 15 seconds by default (`boardbuddy.stay-notification.scan-ms`) and observes the existing background-jobs switch.

## Stay date consent

All reservation entry points show the overnight explanation and require a checkbox. The night is identified by its evening date: entry after midnight still requires the preceding evening's reservation. Reservation POST requests must include `stayPolicyVersion: 1`. The backend rejects absent/incorrect versions and records version plus acceptance time on each booking, including guest bookings. Batches are limited to 62 dates.

## Announcements

Only active crew managers can send or inspect a selected day's announcement. Recipients are snapshotted from confirmed bookings at send time, deduplicated by account; guest bookings target their requesting member. No member phone numbers or manager memos are included. Waiters are not recipients. Notifications are private account targets, not a crew-wide broadcast.

Managers see the latest 10 announcements for a day, their recipient names, and read receipts. Later cancellations/promotions do not rewrite previous recipient snapshots. Retrying the same request key returns the existing announcement; concurrent retries serialize before checking that key. Read receipt means the member opened the notification, not external push delivery.

## API and rollout

### Member directory follow-up (November 17, 2026)

Crew captains and active crew managers can search the paginated `/passes` directory by name or
student number and inspect current/next pass balances. Profile, pass and usage data are fetched in
batches for a maximum of 50 rows, without an individual HTTP/SQL lookup per member. `completedNights`
is the member's recorded lifetime completed stays in this crew; the pass's used/reserved/remaining
values apply only to that pass period. No pre-service history is inferred.

`GET /passes/{memberId}/history` returns paginated date/status/completion records, excluding phone,
payment and manager notes. Members may read their own history; only managers can read another
active member's history. Neither event-host permissions nor membership in another crew grants access.

`PUT /passes` assigns one pass to 1–50 selected active members. Membership quota locks are acquired
in sorted account order. The whole transaction rolls back if any target, overlap or committed-night
check fails. Existing per-member quota/period checks and audit records are retained. Guests alone
can have their payment status changed through reservation management; ordinary member notes remain
editable by managers without changing legacy payment values.

This follow-up introduces no schema change. Deploy this backend first, then the directory frontend.
The original consent-contract rollout below describes the already introduced booking contract.

See `docs/contracts/http-routes.json` for the six new `/api/crews/{crewId}/season-stays` routes. The existing reservation POST adds the required policy version. Schema changes are additive, Atlas-owned, view-free, and keep Hibernate validation enabled. Do not apply ad hoc migrations.

After local review and permission to publish PRs, coordinate rollout: deploy the frontend consent UI before enabling the backend's required version contract. The old backend ignores the extra JSON field, so consent can ship first. Then deploy the backend with its matching schema through the established backup/dry-run/apply/convergence/readiness pipeline. Verify staging revision, register a test pass, and exercise two accounts through capacity, cancellation/promotion, reminder delivery and announcement read receipts. No live accounts or staging records were changed in local tests.

## Date-free pass management (2026-11-17)

The individual and bulk pass request periods are optional as a pair. Existing clients may continue sending both dates; supplying only one date is rejected. Date-free requests preserve each member's active or next pass period, so changing an allowance retains completed and committed nights. When no active/upcoming pass exists, the server selects the reservation season (October 1–March 31, the coming season for April–September). For a legacy pass that expired mid-season, renewal begins after its previous end date to avoid an overlap. Historical passes remain unchanged. Bulk assignments resolve periods per member under the existing ordered membership locks and roll back all writes on a quota or authorization failure.

The frontend no longer asks for or displays start/end dates. Deploy this backward-compatible backend before the date-free frontend. No schema or production deployment changes are included.

## Season ends March 31 (2026-11-28)

The automatic pass period now ends on March 31 instead of May 31, matching the web reservation calendar
(October 1–March 31). From April a date-free assignment targets the coming October–March season. Passes that
already exist keep their stored period: date-free edits preserve it, so passes assigned earlier with a May 31
end are unchanged unless a manager re-registers them with explicit dates. Converting stored periods would be a
separate, explicitly approved data operation. No schema change.
