# Staging event scenario tests — 2026-10-18

Owner: Jake. Timezone: Asia/Seoul. Status: **plan + live evidence in progress, not release sign-off**.

Current outcome: group **2** created; synthetic event **1 / EV-5W39RNZG** exists as DRAFT with
zero participants. **STG-03 failed with HTTP 500 and partial configuration**: refund notice persisted,
but the two consent items did not. Do not create a duplicate or open this event before repair.

Approved follow-up: owner authorized a regression-tested fix, staging deployment, and creation/merge
of staging fix PRs into develop. Candidate now serializes host writes, retains returned draft IDs,
blocks ambiguous-create retries, and maps optimistic conflicts to safe 409 responses. Local checks:
127 backend unit / 75 real-MySQL integration tests and 87 frontend tests passed (eight rendered-form
and seven save-transport regressions). Hosted checks, deployment and live repair are still pending.
No production promotion, new account/role, message or payment is authorized.

Related: [release gates and incident response](event-release-readiness.md),
[operations ledger](../infra/digitalocean/operations-ledger.md).

## Authority and boundaries

The owner signed into staging and approved a clearly labelled staging-only host group and test
events using that account: **“sure Also plan the scenario tests.”** Existing events/data, production,
real payments, email/SMS, new user provisioning, role/crew certification changes, broad invitations,
secret extraction and authentication bypass are outside this approval.

- Drive the normal browser controls using the owner's authenticated staging session. Do not mint
  tokens, impersonate roles, enable developer mocks, bypass backend permission checks or edit SQL.
- Use synthetic, non-personal answers. Test acknowledgements must explicitly say TEST ONLY / no
  legal effect; do not accept a real waiver or contract on someone else's behalf.
- Prefer LINK_ONLY and general/non-KUSBF draft fixtures to avoid announcing tests to other users.
  OPEN only the explicitly named test fixtures when their applicant test is ready. Do not send
  invitations/messages or configure real bank/chat destinations.
- Record every created resource ID and before/after state. If a save is ambiguous, inspect the list
  before retrying. If creation partially succeeds, retain and reconcile that exact resource.
- Never hard-delete finalized consent evidence. Close only this run's test events after acceptance;
  retain synthetic rows for review. Group/member removal or role changes need separate approval.
- Stop on privacy exposure, unexpected 5xx, capacity overflow, duplicate evidence, lost payment or
  consent metadata, or a request reaching production. No production promotion is implied.

## Frozen release and evidence labels

| Item | Baseline |
| --- | --- |
| Backend | `0dc68ef2887d8f88dac3fdd09f90695bfb45ea71`; staging health UP rechecked for this run |
| Frontend | `cb809df8cf1b3628159a708adbb77696480d1451`; owner-signed-in regular Chrome at `https://stg.boardbuddy.kr` |
| API | `https://api-stg.boardbuddy.kr/api`; never production |
| Plan/fix branch | Initially `test/staging-event-acceptance`, renamed `fix/event-configuration-save` preserving the plan; base develop `d4f3b19ea852a7beef0779947c70beac5417934c`. Web fix base `cb809df`. Neither branch name is a deployment claim. |
| LIVE-PASS | Observed through the deployed UI with the required real test roles; only the stated steps passed |
| LOCAL/CI-PASS | Automated synthetic/disposable tests passed on the release; not live acceptance |
| PENDING | Not executed; dependency or account missing |
| BLOCKED | Attempted but a stated prerequisite prevents the positive journey; not a silent skip |
| FAIL | Observed behavior violates the expected contract; capture a regression before promotion |

Existing release evidence: 125 unit + 69 real-MySQL integration + 72 frontend tests passed in the
isolated candidate. Integration includes 17 event families / 41 executions and six five-repeat race
families. Hosted Docker/MySQL, pinned Atlas and deployment gates passed. Local rendered fixtures
covered seven event states and LA/Seoul timing. These are historical release results, not a claim
that the live matrix below has run.

## Accounts and fixtures

| Alias | Required capability | Availability / limit |
| --- | --- | --- |
| H | Current owner-approved staging session, active crew captain or explicitly assigned event manager, certified host-group owner | Real backend group creation succeeded; new group's member page confirms owner. No role/crew grants were made. |
| A1 | Ordinary eligible applicant, distinct from H | Pending owner-designated login; no fabricated account or verification bypass |
| A2 | Second distinct eligible applicant | Pending; required for capacity/race tests |
| O | Outsider/non-host, optionally unverified or wrong-crew account for denial cases | Pending; do not change a real user's membership to manufacture a role |
| M/V | Host manager/viewer with the intended actual permissions | Pending separate role/account authorization; H/admin alone cannot certify negative-role behavior |

Fixture names start `STG-TEST-20261018`. Proposed group: `STG-TEST-20261018 Event Acceptance`.
All event descriptions/location labels say **TEST ONLY — no meeting, no payment, no messages**.
Use future Korean event times (initial target 2026-10-25 18:00–20:00 KST), general audience,
LINK_ONLY, capacity 2, no real payment/chat data. Save DRAFT first. Use separate fixtures for:

1. A01 Instant: required synthetic acknowledgement + optional synthetic text, no payment.
2. A02 Approval: same consent configuration, approval required; PENDING is not a held seat.
3. A03 Last seat: capacity 1, two independent applicants; start only when A1/A2 are available.
4. A04 Expiry: shortest supported consent window; record actual deadline and scheduler interval.
5. A05 Synthetic paid/privacy: only synthetic payment-policy/answer data; internal PAID state is
   bookkeeping, not a real transfer. Defer if the UI requires actual bank/contact data.
6. A06 Time/visibility: future opening, closed/full, invite/crew boundaries. No invite distribution
   or existing crew/member changes; accounts/roles must be approved first.

Create only fixtures needed for the next executable case, not a batch of unused OPEN events.

## Execution order and pass criteria

| ID / priority | Scenario and actions | Required result / evidence | Dependency / initial status |
| --- | --- | --- | --- |
| STG-01 P0 | Real sign-in; reload; open management pages | Stays authenticated after reload; server-backed pages load. Do not equate reload with token-expiry/refresh testing. | H; LIVE-PASS for sign-in/reload/navigation only |
| STG-02 P0 | Create labelled host group once; reload and inspect | Group persists, correct crew-backed owner; no duplicate group or privilege bypass | H; LIVE-PASS for creation, owner, re-fetch and full page reload |
| STG-03 P0 | Create A01 DRAFT with synthetic consent; reopen editor/reload | Fields, Korean times, capacity, policy and consent persist; failure after event creation does not cause duplicate retry | LIVE-FAIL: HTTP 500, partial DRAFT remains. Required-field rejection and non-binding preview passed; end-to-end configuration did not. |
| STG-04 P0 | Open A01; A1 joins, retries/double-clicks, saves draft, reloads, submits | One participant, stable hold/deadline, atomic evidence, JOINED only after complete consent; correct occupancy | A1; CI-PASS / live PENDING |
| STG-05 P0 | Missing/refused mandatory answer, malformed number/phone/date, >5000 chars, stale document/hash or foreign/duplicate item | Client/server reject appropriately; no partial evidence; ordinary validation retains draft | A1; CI-PASS / live PENDING; raw contract tampering remains automated unless separately approved |
| STG-06 P0 | A02 consent then host approval/rejection | Final consent returns PENDING; no seat/bank/chat promise before approval; only authorized host approves | A1/H; CI-PASS / live PENDING |
| STG-07 P0 | A1/A2 compete for A03's last seat; repeat joins; separate approval race | Exactly one seat; loser gets business rejection, no 5xx/duplicate row. CI races repeat five times; browser sequential clicks are not concurrency proof. | A1/A2/H; CI-PASS / live PENDING |
| STG-08 P0 | Abandon A04 hold, wait past actual deadline, observe real scanner; retry final at boundary | Occupancy releases by deadline + two expected scan intervals; expiry error reconciles UI; new applicant can join | A1/A2; service CI-PASS / real scheduler PENDING |
| STG-09 P0 | Two final submissions; applicant/host cancellation racing final | Complete immutable evidence returned once, completed timestamp retained, no lost metadata or over-capacity | CI-PASS repeated races; live PENDING, scoped browser retries only |
| STG-10 P0 | Eligible A1 cancels/reapplies; repeat after synthetic PAID bookkeeping | Capacity/access update; row identity preserved, stale cancellation reason cleared; retry never resets PAID | A1/H; CI-PASS / live PENDING |
| STG-11 P0 | Outsider/early applicant attempts bank/chat access; host viewer vs owner private answers | Default masking and actual 403/404 boundaries; authorized synthetic reveal needs reason + audit. Never reveal existing participant answers. | O/M/V + A05; CI-PASS / live PENDING |
| STG-12 P0 | After a test participant exists, try replacing test consent/payment config; close event | Unsafe replacement rejected; closing preserves finalized evidence. Do not delete an event to prove retention. | A1/H; CI-PASS / live PENDING |
| STG-13 P1 | Session expiry/refresh, failed requests, offline/throttled browser, page hide/new tab | Honest loading/retry, no duplicate writes or loss of draft/consent/payment state. Do not edit session tokens or send them to tooling. | A1/H; PENDING; use documented browser emulation only |
| STG-14 P1 | Chrome/Safari mobile; Korean/LA device zones; opening >25 days, DST boundary, resume background tab | Same absolute opening, explicit Korean event times, normal clicks unobstructed; host editor time also correct | Local browser/unit evidence partial; live two-zone/Safari PENDING |
| STG-15 P1 | Full, CLOSED, restricted crew, invite-only, removed applicant, payment cutoff | UI and API both enforce state; no invitation/verification bypass or unapproved crew modification | Relevant approved accounts; CI coverage partial / live PENDING |
| STG-16 P1 | Actual frontend/API revisions, HTTPS, staging API, positive/negative CORS, browser exceptions | Correct release; no production requests, unexpected console errors or wrong-origin acceptance | Release smoke passed; recheck current run |
| STG-17 P1 | Verification availability, new onboarding, email/SMS delivery | UI agrees with actual provider configuration; no false enabled/success state | Read-only availability only; real delivery/account creation NOT authorized |
| STG-18 P2 | Backup/rollback access, staffed support, alert delivery, mobile performance | Known-good artifacts + recoverable DB reference; alert reaches owner; measured latency/bundle follow-up | Prior gzip integrity only; restore/alerts/production/paid services NOT authorized |

## Result record and stop/reaction rules

For each execution record: ID, timestamp/timezone, browser/viewport, release IDs, account alias
(not credentials), exact synthetic group/event IDs, initial state, steps, expected/actual result,
sanitized UI evidence, final state and cleanup decision. No tokens, OTPs, private answers or user
contact details in source, screenshots, terminal output or chat.

- A LIVE-PASS applies only to its observed steps/accounts. Missing roles or provider approval stay
  explicitly pending/blocked. A green unit test cannot fill a live-result cell.
- On failure: stop the affected scenario; preserve the current synthetic state and safe error
  metadata. Do not repeatedly submit, change permissions, patch rows or redeploy as an experiment.
- Reproduce locally, add a regression, propose a focused fix and revalidate the affected critical
  journey before considering production. Escalate any privacy/payment/evidence/capacity anomaly
  immediately; never repair it by overwriting newer data with an old database backup.
- Production remains NO-GO until all applicable P0 cases pass live (or an explicit owner-reviewed
  limitation), critical P1 checks and provider availability are resolved, recovery/incident ownership
  is reviewed, and the owner separately approves the exact limited-production release/cohort.

## Defects and new regression cases

### F01 — release blocker: partial draft after concurrent configuration writes

Normal UI reproduction, one attempt:

1. H selects group 2, future Korean times 2026-10-25 18:00–20:00, general audience, LINK_ONLY,
   INSTANT, capacity 2, a non-empty synthetic refund notice, and a 10-minute response sheet containing
   a required non-binding acknowledgement plus optional SHORT_TEXT.
2. Click DRAFT save once. Expected: one complete DRAFT with both response items and policy, success
   feedback, then its detail page. Observed: generic “이벤트 등록에 실패했습니다.” and browser error
   status 500. Do not infer that no event exists from this alert.
3. Navigate back without resubmitting. The list/detail show one matching DRAFT, 0/2 participants,
   and “응답을 받는 항목이 없습니다.” A strict read-only, exact-title/group-scoped database check
   confirms event 1 / EV-5W39RNZG, version 1, consent window NULL, 0 consent items, refund policy
   configured, and 0 participants. No SQL writes, participant reads or schema operations occurred.

Sanitized server evidence: `org.hibernate.StaleStateException: Unexpected row count (expected row
count 1 but was 0)` on an `events ... where id=? and version=?` update. No row values/tokens recorded.
Source inspection finds `Promise.all([configureEventConsents(...), configureEventRefundPolicy(...)])`
in both `DashboardEventNew.tsx` and `DashboardEventEdit.tsx`. Both backend configuration transactions
load/update the same `@Version` event. This explains the observed optimistic-write collision;
the separate configuration requests are not one atomic event-creation transaction.

Required regression additions before a fix is accepted (planned, not implemented/run here):

- **STG-03a:** Render the actual new-event form against a disposable real backend with both non-empty
  response and refund configuration. Assert one event and complete final configuration; repeat the
  write-overlap exposure at least five times. Cover edit as well as create.
- **STG-03b:** Deferred-promise transport test for coordinated saves: ensure the chosen client flow
  does not overlap writes to the same event, or a transactional server operation handles them safely.
  A simple HTTP mock that returns 200 for both requests cannot reveal this race.
- **STG-03c:** Inject failure into event creation, first configuration, second configuration and
  response delivery. Preserve any known created event ID; offer repair/retry of that DRAFT rather
  than creating another event. Keep the user's form contents and explicit incomplete-state feedback.
- **STG-03d:** Concurrent configuration API calls must either serialize safely or return a deliberate
  conflict contract with an honest retry path—not unexpected 500 or silent lost settings. Retain
  optimistic locking; do not remove `@Version` to hide the symptom.
- **STG-03e:** After the fix, reconcile **this exact event 1** through the approved application route,
  verify two response items / 10-minute window / synthetic policy, refresh, then run A1 acceptance.
  Do not delete/recreate the fixture or change participant evidence to make the test pass.

No code fix or redeployment was authorized/performed as part of this observation. Positive applicant,
approval, expiry and capacity journeys are blocked by this creation-flow failure plus missing A1/A2.

### F02 — minor role-label inconsistency

Group list labels H as “호스트 그룹 매니저”; the new group's actual member page labels H as
“호스트 그룹 오너”. `DashboardGroups.tsx` uses a simulated-role fallback for that badge. Record
as a display defect; backend membership/creation checks were not bypassed. Add a component/contract
test using actual role data (or neutral wording), separate from the permission boundary tests.

### Automation boundary, not an established application defect

The browser automation's direct datetime `fill` changed the DOM but did not survive another React
form edit. Ordinary arrow-key changes committed the intended October 25 values, which persisted
through another edit and into the saved DRAFT summary. Native Chrome screen capture failed once;
no restart or security/permission change was attempted. Do not classify that tool limitation as a
production timestamp bug. The separate host-editor LA/Seoul and Safari scenarios remain pending.

## Live action log

| Date (Asia/Seoul) | Action / evidence | Result and state |
| --- | --- | --- |
| 2026-10-18 | Owner signed in through regular Chrome; agent opened event/group management and reloaded the page | Authenticated session and management navigation persist. No managed events or host groups listed. No records changed in that read-only check. |
| 2026-10-18 | Owner approved labelled test group/events; fresh develop fetched/fast-forwarded in the clean release checkout; new test branch created | Plan/evidence work only. Original dirty checkouts untouched; no commit/push/deployment or permission change in this phase. |
| 2026-10-18 | Public staging info/health read | Backend `0dc68ef`, UP. No schema/infrastructure operation. |
| 2026-10-18 | Created `STG-TEST-20261018 Event Acceptance` once through normal UI | Group ID 2; member page confirms H is owner. Returned to/refetched group list. No invitation or existing membership change. |
| 2026-10-18 | Blank DRAFT submit, synthetic response preview, date field checks | Browser rejected missing title/start before creation. Required non-binding acknowledgement + optional text preview correct. Keyboard entry committed the intended future times. |
| 2026-10-18 | One DRAFT creation flow with both configurations | HTTP 500. Event 1 exists; refund notice saved, consent write did not persist. No create retry, second fixture, OPEN transition or participant registration. |
| 2026-10-18 | Bounded sanitized application log review and exact synthetic-event SELECT in a READ ONLY transaction | Optimistic-write error; event 1 / EV-5W39RNZG, DRAFT, version 1, capacity 2, LINK_ONLY/INSTANT, NULL response window, 0 items, configured refund notice, 0 participants. No credential values or real participant data printed. |
| 2026-10-18 | Full browser reload, wait for account permissions, reopen host groups | Session survives; group 2 still present. No repeated group creation. |

## Created-resource register

| Kind | Label / ID | State / cleanup |
| --- | --- | --- |
| Host group | `STG-TEST-20261018 Event Acceptance`, ID **2** | Created; H owner; retain for acceptance. No other managers added. |
| A01 event | `STG-TEST-20261018 A01 Instant`, ID **1**, public code **EV-5W39RNZG** | **DRAFT, incomplete configuration, 0 participants. Do not OPEN or duplicate.** Retain for regression/repair. |
| Other events | None | Not created after the failure. |

This plan/evidence file is local until explicitly committed/published. Update results as actions
complete; do not describe the proposed fixtures above as already created or accepted.
