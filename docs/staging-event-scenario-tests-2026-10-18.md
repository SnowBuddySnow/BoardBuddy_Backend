# Staging event scenario tests — 2026-10-18

Owner: Jake. Timezone: Asia/Seoul. Status: **host save/recovery passed; live multi-account acceptance skipped by owner, not release sign-off**.

## Owner decision — October 19

After clarification that separate browser profiles still require different Kakao identities, the
owner said **“so just skip this part”**. Skip the live applicant/multi-account portion of this run:
STG-04–12 and the extra-account-dependent portions of STG-13/15. Do not request additional Kakao
accounts, provision users, bypass authentication, impersonate users or substitute the host as proof
of an ordinary applicant. This is **SKIPPED-OWNER, not LIVE-PASS**; existing automated test results
remain valid within their stated boundaries. Real deployed applicant/approval, capacity, expiry,
privacy/role, cancellation and retention behavior remains unverified by these live scenarios.

Host-only session/device/time checks, provider/recovery/alert work and other pending gates are not
silently waived. Retain group 2 and both unopened DRAFTs; do not create/open further fixtures for the
skipped cases. Skipping execution is not approval to promote production or a production risk sign-off.

Current outcome: group **2** retained. Initial **STG-03 failed with HTTP 500 and partial configuration**;
after the approved fix, exact event **1 / EV-5W39RNZG** was repaired through its normal editor and
fresh event **2 / EV-9FXAXQ5X** was created successfully. Both remain **DRAFT**, LINK_ONLY, capacity 2,
with **two response items, a 10-minute window, a saved synthetic refund notice, and zero participants**.
Full-page reload and management re-fetch confirm exactly these two drafts. Do not open them until
the designated applicant scenario is ready. No duplicate A01, real message/payment or production action.

Approved follow-up: owner authorized a regression-tested fix, staging deployment, and creation/merge
of staging fix PRs into develop. Released code now serializes host writes, retains returned draft IDs,
blocks ambiguous-create retries, and maps optimistic conflicts to safe 409 responses. Local checks:
127 backend unit / 75 real-MySQL integration tests and 87 frontend tests passed (eight rendered-form
and seven save-transport regressions). Hosted checks/deployment, live repair and fresh creation passed.
No production promotion, new account/role, message or payment is authorized.

Related: [release gates and incident response](event-release-readiness.md),
[operations ledger](../infra/digitalocean/operations-ledger.md).

### October 20 release follow-up

Web [PR #6](https://github.com/SnowBuddySnow/BoardBuddy_Web/pull/6), head `5c917f8`, merged develop
`9f684d9`; PR/post-merge Node 22 CI passed (128 tests, typecheck, zero-warning lint, build/budget).
One approved manual Vercel Preview
[CNgDqBYb8fhvcMJaFvNPSiM7kZNV](https://vercel.com/ijake-16s-projects/board-buddy/CNgDqBYb8fhvcMJaFvNPSiM7kZNV)
is Ready, source develop/`9f684d9`, existing staging aliases, displayed creation **02:52:40 KST**,
22s duration. GitHub deployment **7180863321**, success. Staging serves `index-BzvLoz5g.js`,
**402,613 bytes**, `1.0.0+9f684d9`, staging API only; five checked lazy route assets return 200.

H's deployed UI, read-only: reload/session and actual group-2 neutral badge pass (F02). At 390×844,
Operations Center → persistent desktop-only guidance → Home → Operations Center passes (F03),
document width/scroll width 390; override reset. A01 detail/response columns and editor load with
three 한국 시간 labels, saved October 25 18:00–20:00 inputs and synthetic notice. Cancel without
save; final list exactly two DRAFTs, 0 participants each, 0 captured browser errors. This verifies
observed Korean-device display/loading, not live LA/Safari, new saves or forced network failures.

Backend remains `306c1c7`, UP. All 13 anonymous GETs denied 401; actual staging-origin API preflight
200 with exact allow-origin/credentials, unrelated-origin 403. No OAuth POST, membership read,
private reveal/export, fixture status/configuration write, real message/payment or production action.
The initial asset-check script overmatched EventDetail inside DashboardEventDetail; its extractor
was corrected and the five distinct referenced assets all passed. This was a diagnostic-script
failure, not a missing application chunk or a silently ignored release failure.

Backend evidence [PR #15](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/15) is documentation
only. Local ignored screenshots: web `output/playwright/readiness-release-20261020/`. Missing Vercel
auto-trigger and the hosted Actions runtime deprecation warning remain follow-ups. SKIPPED-OWNER
and all remaining operational/Safari/session/provider gates are unchanged; production still NO-GO.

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

## Initial frozen release and evidence labels (before F01)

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
| SKIPPED-OWNER | Owner explicitly declined execution; unverified live behavior, never a pass or production sign-off |
| FAIL | Observed behavior violates the expected contract; capture a regression before promotion |

Existing release evidence: 125 unit + 69 real-MySQL integration + 72 frontend tests passed in the
isolated candidate. Integration includes 17 event families / 41 executions and six five-repeat race
families. Hosted Docker/MySQL, pinned Atlas and deployment gates passed. Local rendered fixtures
covered seven event states and LA/Seoul timing. These are historical release results, not a claim
that the live matrix below has run.

### Verified patch release — October 18

| Item | Verified patch / limit |
| --- | --- |
| Backend | [PR #13](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/13), live `306c1c794a2de4fd3ffac35ce4f00e47f2be9989`; health UP; [deployment 39110449634](https://github.com/SnowBuddySnow/BoardBuddy_Backend/actions/runs/39110449634) succeeded |
| Frontend | [PR #4](https://github.com/SnowBuddySnow/BoardBuddy_Web/pull/4) + spacing-only [#5](https://github.com/SnowBuddySnow/BoardBuddy_Web/pull/5); live `720d6af0c7506c8e666e42d4b5289b1142e2d660`, asset `index-JJgbleg3.js`, staging API only |
| Vercel | [As1KCaoKe4ddPXqrS9G37LcpLVbY](https://vercel.com/ijake-16s-projects/board-buddy/As1KCaoKe4ddPXqrS9G37LcpLVbY), Ready, Preview/develop, existing staging aliases. Manually created; missing auto-trigger unresolved. No production promotion. |
| Database / recovery | All five desired/deployed SQL hashes unchanged; fresh/saved Atlas plans empty; volume `boardbuddy_backend_db_data` preserved. Pre-deploy backup gzip verified, 12,996 bytes, 0600. No restore drill. |
| Tests | 127 unit + 75 disposable MySQL integration; 87 frontend tests, build/typecheck/lint. Eight existing lint warnings and bundle-size warning remain. Hosted Docker/MySQL/Atlas and web checks passed. |
| Live | Real owner session, normal UI: repair exact A01, create A02 once, re-fetch response columns, full reload/list persistence. Browser error capture after final reload: 0. API preflight allows exact staging origin + credentials and rejects unrelated origin 403. |
| Not certified | New-POST idempotency across reloads, live forced-failure/concurrent editing, applicants/other roles, true scheduler expiry, Safari/two-zone host editing, providers, payments, restore/alerts and production. |

### Read-only follow-up — October 19

Backend remains `306c1c7`; frontend remains `720d6af`, asset `index-JJgbleg3.js`.
No application, deployment, schema, credential, permission or fixture mutation in this follow-up.

- Unauthenticated HTTPS **GET**, without cookies or Authorization: all 13 routes returned **401**:
  `/api/events`, `/api/events/1`, `/api/events/1/consents`, `/api/events/1/payment-info`,
  `/api/events/1/refund-policy`, `/api/events/1/chat-access`, `/api/dashboard/events`,
  `/api/dashboard/events/1`, and that dashboard event's `/consents`, `/payment-policy`,
  `/refund-policy`, `/participants`, `/consent-responses`. Response bodies were discarded.
  This verifies the signed-out boundary only, not isolation between authenticated accounts/roles.
- Public health/info: 200, UP, exact backend revision. Frontend HTML/bundle: 200, expected revision,
  staging API target present, production API target absent. Actual API preflight: staging origin
  200 with exact allow-origin/credentials; unrelated origin 403 with neither header. No OAuth POST.
- H's normal desktop UI loads A01 detail and editor: two synthetic response items, 10-minute window,
  saved notice, capacity 2, DRAFT, 18:00–20:00 on October 25. No fields changed or save/open/delete
  controls used. After a full reload and permission loading, management access returns normally.
- Chrome viewport override **390×844**: Home is 390px wide with 390px document/body scroll width;
  no horizontal overflow observed. Management is deliberately desktop-only at 1024px+, so this
  does not certify mobile host editing. F03 below records the misleading mobile navigation.
  Temporary viewport override reset after inspection; no timezone/offline emulation was performed.
- Local frontend rerun: **87/87 tests**, typecheck; **13/13 timestamp tests in each**
  `TZ=America/Los_Angeles` and `TZ=Asia/Seoul`, bundled Node **24.19.0**. CI's pinned Node 22 was
  not rerun here. These are helper/jsdom/transport tests, not live Safari or two-zone host editing.
- `ops/deploy/test/smoke-test.sh` and `ops/backup/test/smoke-test.sh` passed using local fakes.
  Review of `docs/r2-backups.md` confirms an isolated schema-revision-aware restore drill is still
  required; no private backup downloaded/decrypted/restored, backup service started or alert sent.

Unexecuted work remains explicit: genuine token expiry/refresh, offline/throttle/background recovery,
Safari and two-device-zone host/browser acceptance, provider availability/delivery, real restore,
alert delivery and measured mobile performance. No extra Kakao accounts requested for skipped tests.

## Accounts and fixtures

| Alias | Required capability | Availability / limit |
| --- | --- | --- |
| H | Current owner-approved staging session, active crew captain or explicitly assigned event manager, certified host-group owner | Real backend group creation succeeded; new group's member page confirms owner. No role/crew grants were made. |
| A1 | Ordinary eligible applicant, distinct from H | SKIPPED-OWNER for this run; no further login request, fabricated account or verification bypass |
| A2 | Second distinct eligible applicant | SKIPPED-OWNER; live capacity/race checks not certified |
| O | Outsider/non-host, optionally unverified or wrong-crew account for denial cases | Extra-account live checks SKIPPED-OWNER; never change a real membership to manufacture a role |
| M/V | Host manager/viewer with the intended actual permissions | Extra-account live checks SKIPPED-OWNER; H/admin alone cannot certify negative-role behavior |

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

| ID / priority | Scenario and actions | Required result / evidence | Dependency / current status |
| --- | --- | --- | --- |
| STG-01 P0 | Real sign-in; reload; open management pages | Stays authenticated after reload; server-backed pages load. Do not equate reload with token-expiry/refresh testing. | H; LIVE-PASS for sign-in/reload/navigation only |
| STG-02 P0 | Create labelled host group once; reload and inspect | Group persists, correct crew-backed owner; no duplicate group or privilege bypass | H; LIVE-PASS for creation, owner, re-fetch and full page reload |
| STG-03 P0 | Create synthetic DRAFT with consent; repair/re-fetch/reload | Fields, Korean times, capacity, policy and consent persist; known partial save repairs the same draft | Initial LIVE-FAIL retained below. Post-fix LIVE-PASS: exact A01 repaired; fresh A02 created once; response columns persist and reload lists exactly two DRAFTs. Local failure-injection/retry tests passed; no live forced-outage test. |
| STG-04 P0 | Open A01; A1 joins, retries/double-clicks, saves draft, reloads, submits | One participant, stable hold/deadline, atomic evidence, JOINED only after complete consent; correct occupancy | A1; CI-PASS / live SKIPPED-OWNER |
| STG-05 P0 | Missing/refused mandatory answer, malformed number/phone/date, >5000 chars, stale document/hash or foreign/duplicate item | Client/server reject appropriately; no partial evidence; ordinary validation retains draft | A1; CI-PASS / live SKIPPED-OWNER; raw tampering not authorized |
| STG-06 P0 | A02 consent then host approval/rejection | Final consent returns PENDING; no seat/bank/chat promise before approval; only authorized host approves | A1/H; CI-PASS / live SKIPPED-OWNER |
| STG-07 P0 | A1/A2 compete for A03's last seat; repeat joins; separate approval race | Exactly one seat; loser gets business rejection, no 5xx/duplicate row. CI races repeat five times; browser sequential clicks are not concurrency proof. | A1/A2/H; CI-PASS / live SKIPPED-OWNER |
| STG-08 P0 | Abandon A04 hold, wait past actual deadline, observe real scanner; retry final at boundary | Occupancy releases by deadline + two expected scan intervals; expiry error reconciles UI; new applicant can join | A1/A2; service CI-PASS / real scheduler SKIPPED-OWNER |
| STG-09 P0 | Two final submissions; applicant/host cancellation racing final | Complete immutable evidence returned once, completed timestamp retained, no lost metadata or over-capacity | CI-PASS repeated races; live SKIPPED-OWNER |
| STG-10 P0 | Eligible A1 cancels/reapplies; repeat after synthetic PAID bookkeeping | Capacity/access update; row identity preserved, stale cancellation reason cleared; retry never resets PAID | A1/H; CI-PASS / live SKIPPED-OWNER |
| STG-11 P0 | Outsider/early applicant attempts bank/chat access; host viewer vs owner private answers | Default masking and actual 403/404 boundaries; authorized synthetic reveal needs reason + audit. Never reveal existing participant answers. | O/M/V + A05; CI-PASS / live SKIPPED-OWNER |
| STG-12 P0 | After a test participant exists, try replacing test consent/payment config; close event | Unsafe replacement rejected; closing preserves finalized evidence. Do not delete an event to prove retention. | A1/H; CI-PASS / live SKIPPED-OWNER |
| STG-13 P1 | Session expiry/refresh, failed requests, offline/throttled browser, page hide/new tab | Honest loading/retry, no duplicate writes or loss of draft/consent/payment state. Do not edit session tokens or send them to tooling. | H reload/navigation passed again October 19; genuine expiry/refresh/interruption PENDING. Applicant portion SKIPPED-OWNER; use documented emulation only |
| STG-14 P1 | Chrome/Safari mobile; Korean/LA device zones; opening >25 days, DST boundary, resume background tab | Same absolute opening, explicit Korean event times, normal clicks unobstructed; host editor time also correct | October 20 live mobile guidance/return/no-overflow pass, F03 fixed; management remains desktop-only. Korean-device editor fields load correctly; 128-test suite passes in both zones. Live two-zone/Safari/background PENDING |
| STG-15 P1 | Full, CLOSED, restricted crew, invite-only, removed applicant, payment cutoff | UI and API both enforce state; no invitation/verification bypass or unapproved crew modification | Extra-account portions SKIPPED-OWNER; other host-only checks PENDING; CI coverage partial |
| STG-16 P1 | Actual frontend/API revisions, HTTPS, staging API, positive/negative CORS, browser exceptions | Correct release; no production API target, unexpected console errors or wrong-origin acceptance | LIVE-PASS rechecked October 20: web 9f684d9/backend 306c1c7, HTTPS/asset/five route chunks/API preflight; 13 anonymous GETs denied 401, captured browser errors 0. Not a whole-session network trace or authenticated cross-role test. |
| STG-17 P1 | Verification availability, new onboarding, email/SMS delivery | UI agrees with actual provider configuration; no false enabled/success state | Read-only availability only; real delivery/account creation NOT authorized |
| STG-18 P2 | Backup/rollback access, staffed support, alert delivery, mobile performance | Known-good artifacts + recoverable DB reference; alert reaches owner; measured latency/bundle follow-up | Current pre-deploy gzip integrity verified; restore/alerts/performance still pending, production/paid services NOT authorized |

## Result record and stop/reaction rules

For each execution record: ID, timestamp/timezone, browser/viewport, release IDs, account alias
(not credentials), exact synthetic group/event IDs, initial state, steps, expected/actual result,
sanitized UI evidence, final state and cleanup decision. No tokens, OTPs, private answers or user
contact details in source, screenshots, terminal output or chat.

- A LIVE-PASS applies only to its observed steps/accounts. Missing roles or provider approval stay
  explicitly pending/blocked; owner-declined execution is SKIPPED-OWNER. A green unit test cannot
  fill a live-result cell.
- On failure: stop the affected scenario; preserve the current synthetic state and safe error
  metadata. Do not repeatedly submit, change permissions, patch rows or redeploy as an experiment.
- Reproduce locally, add a regression, propose a focused fix and revalidate the affected critical
  journey before considering production. Escalate any privacy/payment/evidence/capacity anomaly
  immediately; never repair it by overwriting newer data with an old database backup.
- Production remains NO-GO until all applicable P0 cases pass live (or an explicit owner-reviewed
  limitation), critical P1 checks and provider availability are resolved, recovery/incident ownership
  is reviewed, and the owner separately approves the exact limited-production release/cohort.

## Defects and new regression cases

### F01 — initial release blocker, host save/recovery fixed and verified

Normal UI reproduction, one attempt:

1. H selects group 2, future Korean times 2026-10-25 18:00–20:00, general audience, LINK_ONLY,
   INSTANT, capacity 2, a non-empty synthetic refund notice, and a 10-minute response sheet containing
   a required non-binding acknowledgement plus optional short text (`TEXT` in the API).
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

Original regression requirements (retain as the initial plan; execution follows below):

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

At the initial observation no fix/redeployment had been authorized. The later owner approval and
verified patch are distinct actions, not a retroactive claim that the failed workflow passed.

Post-fix regression results:

- STG-03a: actual React create/edit components + editors + orchestration tested in jsdom with synthetic
  HTTP; real MySQL API configuration/recovery/concurrency tested separately; deployed UI create and
  edit passed. These are split-boundary tests plus staging acceptance, **not one disposable full-stack
  browser harness**. Five independent concurrent-config runs passed the 200/409 contract.
- STG-03b/c: seven deferred transport and eight rendered-form tests passed. Failures injected into
  creation/consent/refund and ambiguous create response; no false success, known ID retained before
  configuration, same draft updated on retry, ambiguous POST not automatically recreated. Identity
  retention is page-local; after reload/leaving inspect the list and edit the saved draft. No server
  idempotency-key contract or cross-reload auto-resume is claimed.
- STG-03d: MVC regressions deterministically map JPA/Spring optimistic conflicts to a safe 409 without
  SQL/entity details; validation/authorization remain 400/403. Version locking unchanged. MySQL races
  permit 200/409 and explicit reconciliation, never unexpected 500. No forced live edit race.
- STG-03e: one successful edit repairs **exact event 1**, not a replacement. One successful creation
  produces **event 2**, the planned approval fixture. Scoped READ ONLY metadata confirms both version 2,
  10-minute windows, two OTHER items (required CHECKBOX, optional TEXT), saved notices and zero participants.
  Normal UI re-fetches show both response columns; full reload lists exactly the two DRAFTs. Neither opened.

The creation-flow blocker is resolved for the observed host journey. Positive applicant, approval,
expiry, capacity and privacy acceptance still need designated A1/A2/other-role accounts and the
remaining explicit scopes. This patch does not constitute production sign-off.

### F02 — minor role-label inconsistency

Group list labels H as “호스트 그룹 매니저”; the new group's actual member page labels H as
“호스트 그룹 오너”. `DashboardGroups.tsx` uses a simulated-role fallback for that badge. Record
as a display defect; backend membership/creation checks were not bypassed. Add a component/contract
test using actual role data (or neutral wording), separate from the permission boundary tests.

**Local correction after “fix all issues,” October 19:** neutral group badge and member-list role
guidance replace the simulated role and unconditional management claim. Five rendered regressions
and local Chrome synthetic-data inspection pass. No API role field, extra membership-data read or
permission grant added. Subsequently deployed and verified with H on October 20; see follow-up above.

### F03 — mobile Operations Center button has no lasting explanation

Observed October 19, H, deployed `720d6af`, Chrome 390×844. Home displays **운영 센터**;
one normal click ends back on Home, with no lasting message explaining desktop-only management.
`Home.tsx` renders the organizer button regardless of viewport; `App.tsx` resets dashboard and
Operations Center views to Home below the 1024px desktop breakpoint, superseding the existing
`DesktopRequired` view. Desktop-only management itself is intentional; the misleading entry is
the usability defect. No permissions were changed or bypassed.

Proposed scoped regression/fix: at 390px, an authorized host clicking this entry should reach a
persistent desktop-required explanation or see an explicitly desktop-only/disabled entry; at 1024px+
the same host should still reach management. Negative-role/API authorization must remain unchanged.
The initial documentation-only follow-up did not fix this. The later owner request produced a
local fix: preserve the route and let `DesktopRequired` explain the restriction. Actual App tests
cover click/direct entry/breakpoints/non-host denial; local Chrome 390×844 confirms persistent
guidance and a working return action, no horizontal overflow. Subsequently deployed and verified
with the existing real H session on October 20; see follow-up above.
Management remains desktop-only. Initial ignored evidence: web
`output/playwright/staging-readiness-20261019/mobile-operation-center-stays-home.jpg`.

### F04 and additional local readiness corrections — October 19

Source review found device-local parsing still used in Home/list opening checks and displays,
host editor offset conversions and manager timestamps, although participant detail already used
Korean time. A UTC/offset editor value renders 02:00 instead of the equivalent Korean 18:00 under
LA in the pre-fix rendered regression. The local patch shares Korean-time parsing, opening checks,
formatting and input conversion; labels host fields 한국 시간. DST-offset/midnight, actual Home/list
opening boundaries and editor save tests now pass in both complete timezone runs.

The same branch fixes eight hook warnings without suppressions, preserves unsaved editor input
across callback rerenders, ignores obsolete draft-load replies, removes duplicate initial personal
calendar requests and forces day-cache refresh after reservation writes (null days do not loop).
Heavier screens load on demand with loading/failure/Home recovery. Build's largest JS chunk falls
from roughly 794 KB to **402,648 bytes**; all chunks must stay within a 500,000-byte build budget.

**Local result:** 128/128 tests in each full LA/Seoul run, typecheck, zero-warning lint, build/budget;
Node 24.19.0, not a new hosted Node 22 run. Chrome visual QA uses synthetic localhost simulation,
API `127.0.0.1:9`, never the staged session or live API. Local override reset, viewport restored,
tab closed/server stopped. Ignored proof: web
`output/playwright/staging-readiness-fixes-20261019/`. Detailed web evidence:
`docs/staging-readiness-fixes-2026-10-19.md`. Later approved publication: web commit `5c917f8`,
[PR #6](https://github.com/SnowBuddySnow/BoardBuddy_Web/pull/6), hosted Node 22 CI passed; merged
develop `9f684d9` at `2026-10-19T15:07:40Z` (October 20 KST). This was a pre-deployment snapshot;
the scoped verified release is recorded in the October 20 follow-up above. Existing staged DRAFTs
and SKIPPED-OWNER cases retained. Restore/alerts/providers/Safari/live two-zone/session interruption
and production gates remain open, not made green by local tests.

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
| 2026-10-18 | Owner approved tested fix/deploy and checked staging PR merges; focused backend/web releases published and deployed | Backend 306c1c7, web 720d6af; hosted/local gates and revision/health/schema/backup checks passed. No main/production or schema change. |
| 2026-10-18 | One normal edit/save to existing A01 | Success feedback; both response columns re-fetched. Same event 1, version 2, DRAFT; never deleted/recreated/opened. |
| 2026-10-18 | One fresh A02 create with nonempty response + refund configurations | Success feedback and detail page; event 2 / EV-9FXAXQ5X, APPROVAL_REQUIRED, DRAFT, 0/2. No approval or applicant action tested. |
| 2026-10-18 | Scoped READ ONLY metadata for these two synthetic titles/group; full page reload and management list re-fetch | Both: 10-minute window, two OTHER items (required CHECKBOX + optional TEXT), configured refund notice, zero participants. List contains exactly the two DRAFTs. No SQL repair, private answers, new account/role, messages or payments. |
| 2026-10-19 | Owner said “so just skip this part” after Kakao account/profile clarification | Live multi-account/applicant execution SKIPPED-OWNER, not PASS. No further accounts requested/provisioned, fixtures opened/deleted, auth bypass, deployment or production approval. Other checks remain pending. |
| 2026-10-19 | Read-only follow-up after “continue”: signed-out GETs, health/revision/bundle/CORS, desktop draft/editor/reload, mobile Home, local tests and recovery-document review | 13 GETs denied 401; release/routing correct; 87 frontend + 13 timestamp tests per timezone and typecheck passed; fake-backed deployment/backup smoke passed. F03 recorded. No save/open/delete, new fixture/account, token extraction, message/payment, restore, deployment or production action. |
| 2026-10-19 | Owner requested “fix all issues”; isolated web fixes and regression/visual QA | F02/F03/F04, eight hook warnings, stale/duplicate fetches and bundle issue fixed locally. 128 tests per full timezone run; typecheck/lint/build/budget pass. Local simulation only, restored afterward. Uncommitted/unpublished; release approval requested. No live fixture/account/permission change, message/payment, restore, deployment or production action. |
| 2026-10-20 | Owner approved publication/staging release with “continue”; checked web #6 merged, one Preview deployed; read-only host/mobile/API verification | Live web 9f684d9, backend 306c1c7 unchanged. F02/F03 observed fixed, Korean editor values load, 13 anonymous GETs/CORS/route assets pass, 0 browser errors. Two unopened DRAFTs retained. Backend evidence #15 updates the shared record; no production, account/role, message/payment, restore or policy action. |

## Created-resource register

| Kind | Label / ID | State / cleanup |
| --- | --- | --- |
| Host group | `STG-TEST-20261018 Event Acceptance`, ID **2** | Created; H owner; retain for acceptance. No other managers added. |
| A01 event | `STG-TEST-20261018 A01 Instant`, ID **1**, public code **EV-5W39RNZG** | **DRAFT, repaired configuration, 0 participants**; version 2, two items/10-minute window/notice. Retain; open only for designated A1 acceptance. |
| A02 event | `STG-TEST-20261018 A02 Approval`, ID **2**, public code **EV-9FXAXQ5X** | **DRAFT, complete synthetic configuration, 0 participants**; version 2, same two items/window/notice, approval required. Retain unopened until applicant scenario. |
| A03–A06 | Not created | Do not create unused open events or manufacture account roles. |

Initial plan/failure evidence published in backend PR #13. Post-fix deployment evidence was published
in backend PR #14, merged into develop as `b220295`. The owner skip decision and October 19 follow-up
are prepared on `docs/remaining-staging-readiness` from that develop revision; owner approved
publication and a checked frontend staging release with “continue”. Web #6 is merged after green
CI; staged read-only verification passed, recorded in this documentation PR #15. Generated screenshots are local
ignored artifacts under web `output/playwright/`;
never commit tokens or private account captures.
Update results as actions complete; proposed fixtures/applicant cases are not already accepted.
