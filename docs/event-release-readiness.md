# Event release readiness: staging, then limited production

Owner: Jake. Prepared **2026-10-09, America/Los_Angeles**.
Latest backend deployment/host-save verification: **2026-10-18, Asia/Seoul**.
Latest frontend deployment/read-only acceptance: **2026-10-20, Asia/Seoul**. Historical provider checks retain their original dates.
Read-only readiness follow-up: **2026-10-19, Asia/Seoul**; no new application deployment.
Initial authorization: prepare/test the event process; staging first, then prepare a limited production
launch immediately after validation. On October 15 the owner answered **“sure deploy now”** to the
focused-staging-PR proposal. This authorizes the staging release below, **not production or automatic promotion**.
On October 18 the owner separately approved the save-race fix, tests, staging deployment and checked
PR merges into develop. No main/production promotion is implied.
Material actions are recorded in the [operations ledger](../infra/digitalocean/operations-ledger.md).

## Current verdict

**Staging is deployed; host create/edit/recovery and smoke checks passed. Live multi-account/applicant
acceptance was skipped by the owner on October 19, not passed. Other pending gates and production
approval remain outstanding.**

The October 20 frontend readiness release is **deployed and verified for the scoped host/mobile
checks below**. This is not full applicant acceptance, recoverability/alert certification or production GO.

October 19 pre-fix follow-up: 13 anonymous event/dashboard GET routes returned 401; staging health,
revision, bundle/API target and positive/negative CORS remained correct. All 87 frontend tests,
typecheck and 13 timestamp tests in each of LA/Seoul passed again using bundled Node 24.19.0
(hosted CI uses Node 22). Deployment/backup smoke tests passed with local fakes, not a live restore.
Desktop draft detail/editor and authenticated reload checks passed without saves. At 390×844,
mobile Home has no horizontal overflow, but its Operations Center button returns to Home without
a lasting desktop-only explanation (F03), subsequently fixed and verified on October 20 below.
Management remains desktop-only, not a passed mobile host-editor journey. See the
[dated follow-up and limits](staging-event-scenario-tests-2026-10-18.md#read-only-follow-up--october-19).

Next release gates remain: live Safari/two-zone/editor/session-interruption
checks, provider availability/delivery scope, approved isolated database restore and alert-delivery
verification, staffed support/cohort definition, and an explicit review of the skipped live journeys.
Do not promote to production or add paid services/security-policy changes to close these implicitly.

### Latest staging release: session recovery — October 20, Asia/Seoul

Owner approved the focused commit/checked-develop-PR/staging-release proposal with **“is it ready
for deployment? if yes, deploy”**. [Web PR #7](https://github.com/SnowBuddySnow/BoardBuddy_Web/pull/7)
published `f01f1ee` and merged into develop at `2026-10-19T23:07:28Z`, revision
`c1fa9afe9eaaa9eedf751bb41945711fc9fa5500`. Hosted Node 22
[PR CI](https://github.com/SnowBuddySnow/BoardBuddy_Web/actions/runs/39339443557) and
[post-merge CI](https://github.com/SnowBuddySnow/BoardBuddy_Web/actions/runs/39339581333) passed
**155 tests / 13 files**, typecheck, zero-warning lint and build/budget. Local full LA/Seoul runs
also passed; 27 new synthetic adapter scenarios cover transient refresh failures, retry limits,
logout/new-login races, provider credentials and malformed responses. This is not genuine live
expiry/offline/background acceptance. [Candidate evidence and limits](https://github.com/SnowBuddySnow/BoardBuddy_Web/blob/develop/docs/session-recovery-scenarios-2026-10-20.md).

- One manually created develop **Preview**, [2VbSPNomE21Bn844aL9PApLCvLR8](https://vercel.com/ijake-16s-projects/board-buddy/2VbSPNomE21Bn844aL9PApLCvLR8),
  Ready, displayed creation October 20 **08:08:39 KST**, duration 14s. Exact source `c1fa9af`;
  existing staging/develop/generated aliases verified. GitHub deployment `7187163582`, success.
- `stg.boardbuddy.kr` serves `index-CCo-iViE.js`, **403,249 bytes**, `1.0.0+c1fa9af`, staging API
  only; five checked lazy chunks return 200/JavaScript. Backend still `306c1c7`, health UP;
  13 anonymous protected GETs 401 and positive/negative API CORS preflights pass.
- Existing H session survives reload; normal management, A01 detail and both response columns load.
  Two unchanged DRAFTs, 0/2 each; captured browser errors 0. No saves, OPEN/join/approval, private
  reveal/export, new account or copied session credentials. No forced live outage/expiry.
- No backend/application/schema/volume/provider/credential/infrastructure or production change.
  Prior frontend Preview `CNgDqBYb8fhvcMJaFvNPSiM7kZNV` / `9f684d9` is the rollback reference;
  no rollback or database restore performed. Missing automatic Vercel triggering remains open.

Full action/authorization/rollback record: [ledger entry 20](../infra/digitalocean/operations-ledger.md#20-session-recovery-fix-and-verified-frontend-staging-release--2026-10-20-asiaseoul).
The remaining live, recovery, alert/provider, support and SKIPPED-OWNER gates above are not closed
by these local tests or read-only smoke checks. Production remains **NO-GO**.

### Earlier readiness fixes — October 19 preparation; October 20 verified staging release

Owner requested **“fix all issues.”** Web branch `fix/staging-readiness-issues`, based on develop
`720d6af`, now removes F02's invented role badge, preserves F03's desktop-only explanation and
aligns event lists/opening counts/editors/manager timestamps with Korean time (F04). It corrects
all eight hook warnings, duplicate/stale reservation fetches and obsolete editor loads; splits
screens with safe loading/failure recovery; and enforces zero lint warnings plus a 500,000-byte
per-JS-chunk budget. No API/schema/dependency/access-policy change.

**Local verification:** 128 tests pass in each complete LA/Seoul run, typecheck/lint/build/budget
pass, largest JS chunk 402,648 bytes (previous roughly 794 KB). Bundled Node 24.19.0, not new hosted
Node 22 CI. Chrome synthetic localhost QA verifies mobile guidance and neutral group cards with
the live API disconnected; temporary simulation/viewport restored and server stopped. Screenshots
and full evidence are in the web checkout's `docs/staging-readiness-fixes-2026-10-19.md`.

Owner answered **“continue”** to commit/checked develop PRs/frontend staging release. Web commit
`5c917f8298a509b005f78ce9cc0fccf0d01becaf` (`fix: resolve staging readiness regressions`) was published
in [PR #6](https://github.com/SnowBuddySnow/BoardBuddy_Web/pull/6); hosted Node 22
[CI 39273596421](https://github.com/SnowBuddySnow/BoardBuddy_Web/actions/runs/39273596421) passed.
PR merged into develop at `2026-10-19T15:07:40Z` (**October 20, Asia/Seoul**), merge
`9f684d9de96f6a15fba1906e8473a48c9d7a503d`. Post-merge Node 22
[CI 39275210202](https://github.com/SnowBuddySnow/BoardBuddy_Web/actions/runs/39275210202) also passed,
128 tests and a 402,498-byte CI bundle. The CI log still reports an Actions runtime deprecation
warning for checkout/setup-node v4; separate from the now-zero application lint warnings.

| Release check | Observed result / boundary |
| --- | --- |
| Vercel | One manual develop **Preview**, [CNgDqBYb8fhvcMJaFvNPSiM7kZNV](https://vercel.com/ijake-16s-projects/board-buddy/CNgDqBYb8fhvcMJaFvNPSiM7kZNV), Ready, displayed creation **2026-10-20 02:52:40 KST**, duration 22s. GitHub deployment `7180863321`, source `9f684d9`; existing stg/develop/generated aliases verified. No production promotion or settings change. |
| Served build | `https://stg.boardbuddy.kr`, entry `index-BzvLoz5g.js`, **402,613 bytes**, version `1.0.0+9f684d9`, staging API target present/production API absent. Five checked split-route assets return 200. Byte differences from local/CI include build configuration. |
| Live host/browser | Existing H session survives reload; neutral real group-2 card. Chrome 390×844 Operations Center click stays on desktop-required guidance; Home return works, width/scroll width 390. Viewport reset. A01 detail/response columns and editor load, all three time labels say 한국 시간; saved 18:00–20:00 October 25 values and synthetic notice. Cancel without save. Exactly two DRAFTs, 0/2 each; captured browser errors 0. |
| API boundary | Unchanged backend `306c1c7`, health UP. All 13 anonymous event/dashboard GETs return 401; actual API CORS accepts staging with exact origin/credentials and rejects unrelated origin 403. Not authenticated cross-role evidence. |
| Record/rollback | Results appended to backend [PR #15](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/15), docs only. Previous frontend Preview `As1KCaoKe4ddPXqrS9G37LcpLVbY` / `720d6af` retained as rollback reference. No rollback or database restore. |

No backend application, schema, volume, fixture, account/role, message/payment, provider, credential,
DNS or integration-policy change. Missing Vercel auto-trigger remains open. No live LA/Safari,
forced outage/concurrency, restore/alerts/provider certification or skipped-account execution implied.

October 18 acceptance found and subsequently fixed a **creation-flow blocker**: concurrent consent/
refund writes caused 500 and partial DRAFT configuration. Exact event 1 was repaired without
recreation; a fresh approval-required event 2 saved successfully. Both remain DRAFT, 0 participants,
with two response items, 10-minute windows and saved synthetic notices. See the
[scenario plan, exact fixture IDs and regression requirements](staging-event-scenario-tests-2026-10-18.md).
Login/reload and host-group creation also passed; this does not approve the participant journey or production.

### Earlier staged save-race patch — October 18, Asia/Seoul (backend unchanged; frontend superseded)

| Field | Verified result |
| --- | --- |
| Backend | [PR #13](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/13), live `306c1c794a2de4fd3ffac35ce4f00e47f2be9989`; [run 39110449634](https://github.com/SnowBuddySnow/BoardBuddy_Backend/actions/runs/39110449634) successful, completed `2026-10-18T08:22:43Z` |
| Image | `ghcr.io/snowbuddysnow/boardbuddy-backend:stg-306c1c794a2de4fd3ffac35ce4f00e47f2be9989`; observed RepoDigest `sha256:65e9d3c47e5c6c462f3852e90b161995aff5782e868030ca258fab11d6f95469`; healthy |
| Frontend | [PR #4](https://github.com/SnowBuddySnow/BoardBuddy_Web/pull/4) + spacing-only [#5](https://github.com/SnowBuddySnow/BoardBuddy_Web/pull/5); live `720d6af0c7506c8e666e42d4b5289b1142e2d660`; hosted PR/post-merge CI passed |
| Vercel / routing | [As1KCaoKe4ddPXqrS9G37LcpLVbY](https://vercel.com/ijake-16s-projects/board-buddy/As1KCaoKe4ddPXqrS9G37LcpLVbY), Ready Preview/develop, existing staging aliases; asset `index-JJgbleg3.js`, `1.0.0+720d6af`, staging API only. Manual deployment; auto-trigger remains unresolved. |
| Tests | 127 backend unit + 75 real-MySQL integration, 87 web tests; build/typecheck/lint pass. Eight existing lint warnings and main-bundle-size warning remain. Hosted Docker/MySQL/Atlas and web gates passed. |
| Schema / backup | Fresh/saved Atlas plans empty, all five SQL hashes unchanged, stable `boardbuddy_backend_db_data`. Pre-deploy gzip integrity verified, 12,996 bytes, mode 0600, `/opt/boardbuddy/backups/pre-deploy-306c1c794a2de4fd3ffac35ce4f00e47f2be9989.sql.gz`. Backup precedes test-fixture repair/creation; no restore drill. |
| Live smoke / host acceptance | API UP and exact revision; actual API preflight staging-origin 200 with exact allow-origin/credentials, unrelated origin 403. Owner login survives full reload; exact A01 edit/repair and A02 create persist; exactly two unopened DRAFTs, no participants. 0 captured browser errors after final reload. |

Writes are sequential, **not one atomic server transaction**. Known draft identity is retained in
the current create page; after reload/leaving inspect the list and edit the saved draft. An ambiguous
initial POST blocks blind recreation. Independent editing sessions can receive safe 409; optimistic
locking remains. No server idempotency-key or cross-reload auto-resume guarantee is introduced.

Current rollback references: prior backend `stg-0dc68ef2887d8f88dac3fdd09f90695bfb45ea71`,
RepoDigest `sha256:b3968348177bdae0615e3e340fe09eded6c6dac4c1dc1f15e42c85df14464b2c` (registry
availability must be checked); prior Vercel Preview `3Xhet9fFSHg4SjNwh2oGznFfkhcf` / `cb809df`.
Intermediate Preview `YPZiypNN584BdQQry91U9EXZudvR` / `120f70a` has the save fix but not the final
fieldset-spacing correction. Do not restore an old database to roll back application code. No
rollback, production action, real payment/message, new account or role grant occurred.

### Earlier deployed staging record — October 16, Asia/Seoul (historical)

| Field | Verified result |
| --- | --- |
| Backend | [PR #11](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/11), merge `0dc68ef2887d8f88dac3fdd09f90695bfb45ea71`; merged `2026-10-15T16:53:55Z` |
| Backend hosted CI / deployment | [Run 38772811402](https://github.com/SnowBuddySnow/BoardBuddy_Backend/actions/runs/38772811402): Docker/Testcontainers tests, Atlas 1.3.0, Compose, smoke, image build, pinned SSH, internal/public checks all passed; deploy finished `2026-10-15T17:07:46Z` |
| Backend immutable image | `ghcr.io/snowbuddysnow/boardbuddy-backend:stg-0dc68ef2887d8f88dac3fdd09f90695bfb45ea71`; observed RepoDigest `sha256:b3968348177bdae0615e3e340fe09eded6c6dac4c1dc1f15e42c85df14464b2c` |
| Frontend | [PR #3](https://github.com/SnowBuddySnow/BoardBuddy_Web/pull/3), merge `cb809df8cf1b3628159a708adbb77696480d1451`; [post-merge CI](https://github.com/SnowBuddySnow/BoardBuddy_Web/actions/runs/38749985611) passed |
| Vercel | [Deployment 3Xhet9fFSHg4SjNwh2oGznFfkhcf](https://vercel.com/ijake-16s-projects/board-buddy/3Xhet9fFSHg4SjNwh2oGznFfkhcf), Preview/develop, Ready; GitHub deployment `7099510926`; created `2026-10-15T17:21:56Z` |
| Routing / browser | `https://stg.boardbuddy.kr` serves `v1.0.0+cb809df`; bundle `index-BX-Ko-ob.js` contains the fixes and `https://api-stg.boardbuddy.kr/api`. Mobile-sized Chrome landing reload succeeds, no console errors; Kakao SDK loaded/initialized (no login performed). |
| API / CORS | Staging public revision `0dc68ef`, health `UP`; staging-origin preflight 200 with exact allow-origin + credentials, unrelated origin 403 |
| Database | `backups/pre-deploy-0dc68ef2887d8f88dac3fdd09f90695bfb45ea71.sql.gz`: gzip integrity passed, 12,534 bytes, mode 0600. Saved Atlas plan says schema synced/no changes. Same stable volume; all five SQL hashes unchanged. No restore was performed. |

Automatic Vercel deployment was not observed after merge; the site still served `b2c5a36`. Agent
used the existing regular Chrome Vercel session to create **one Preview deployment from develop**,
confirmed source `cb809df`, and verified its existing staging/branch/generated aliases. No promotion,
domain/DNS edit, environment variable edit, integration-policy change or production redeployment.
The missing automatic trigger's cause remains a follow-up.

Rollback references: previous backend tag `stg-2b7788906166b876934f53816f5f793ced65a657`, RepoDigest
`sha256:1d90fdda7b9e57019526728917b3d790c8fb3680dba74f038565278d79fad661`; it is no longer available
locally after normal deployment pruning, so recovery requires registry pull. Previous Vercel Preview
`Bcmq1hxiFRAWrKDeF2jA522kiUMw` / `b2c5a36`. Confirm compatibility and routing before an authorized
application rollback; do not restore old participant/payment/consent data.

Clarification of the redirect finding below: current Kakao UI uses `Kakao.Auth.login` and sends the
provider access token to `/auth/social/kakao`; backend retrieves provider user info. The configured
redirect URI is not consumed in that code path, so its production-host value **does not prove login
is broken**. SDK initialization also does not prove provider authorization/session/onboarding works.
Owner-designated test accounts, real login and scoped synthetic event journeys B01–B09 remain needed.
No account was provisioned, message sent, live event modified, real payment made or production changed.

### Earlier preparation evidence (historical snapshots)

### Isolated staging candidate — October 15

- Backend `fix/event-staging-release` starts at remote `develop` `2b77889`, retains its account-deletion
  fixes, and merges already-published `main` `23e7075` deployment safeguards in `8b296f9`. Event code/test
  commit: `b918611ef66b9df1e965fb824253af747bfed54f`.
- Frontend branch of the same name starts at remote `develop` `d8bafe6`. Event-only commit: `7987ac0`.
  Original dirty checkouts are untouched. Fresh remote checks establish that the two account-guidance
  commits were already on remote `develop`; they are not newly published by this release.
- Exact clean-checkout validation: backend **125 unit + 69 integration tests**, no failures/errors/skips,
  `bootJar`; frontend **72 tests**, build/lint (eight existing warnings), 13 timezone tests in LA and Seoul.
  Counts differ from the earlier dirty-checkout results below because develop retains account tests
  and unrelated uncommitted frontend tests were excluded. Local pnpm was 10.23.0; hosted CI must use
  the pinned 11.9.0. No lockfile/dependency changes were made.
- Live baseline: staging API `UP`, revision `2b77889`, previous image
  `ghcr.io/snowbuddysnow/boardbuddy-backend:stg-2b7788906166b876934f53816f5f793ced65a657`,
  image ID `sha256:1d90fdda7b9e57019526728917b3d790c8fb3680dba74f038565278d79fad661`.
  All five deployed desired-SQL checksums match this candidate. Atlas read-only preflight is pending.
- Staging configuration finding: both existing OAuth redirect URI flags point at production hosts;
  school-email SMTP is disabled and SOLAPI is enabled. **Do not run a real OAuth/message test or claim
  onboarding acceptance** without reconciling provider registration and owner-approved test accounts.
  This release does not silently change provider credentials/redirect registrations.
- Publication, hosted Docker/Atlas CI, actual deployment and B01–B09 acceptance remain pending at this
  snapshot. Neither branch targets production `main`.

| Gate | Observed result | What it does not prove |
| --- | --- | --- |
| Backend unit tests / packaging | Native-runner full build: 123 unit tests, 0 failures/errors/skips; executable JAR built | Deployed environment or real-browser/API journeys |
| Real-MySQL integration | 69 passing tests: 41 event-scenario executions (17 families), 20 event-role tests, 8 foundation API tests; none skipped | Used disposable native MySQL **8.4.9**, not the deployed patch/image or CI Docker runtime |
| Frontend tests | `pnpm test`: 74 passing tests across six files | HTTP contracts use mocked transport; not real browser/API acceptance |
| Frontend build / lint | `pnpm build` and `pnpm lint` succeed; eight existing hook warnings; ~798 KB main JS chunk | Actual mobile performance still needs staging checks |
| Rendered local browser | Seven synthetic scenarios pass, including cancellation; opening-before/after checks pass in LA and Seoul Chrome contexts | Browser HTTP responses are fixtures, not a real backend, authentication or scheduler |
| Event timestamps | 13 helper tests pass under both `TZ=America/Los_Angeles` and `TZ=Asia/Seoul` | Host/admin editors and background-tab behavior still need browser acceptance |
| Deployment / backup helpers | Both existing smoke scripts pass with local fakes | Live SSH, successful live backups, recovery, or working alert delivery |
| Compose / Atlas | Compose configuration parses (`--quiet`); local credential variables deliberately unset. Atlas not installed; Docker still unavailable after approved restart | No live configuration validation or pinned Atlas/Docker CI pass was performed |
| Staging browser / production launch | Not performed in this preparation | No new deployment, real payment, email/SMS send or infrastructure change occurred |

Prepared backend branch: `test/event-release-scenarios`, based on freshly fetched remote `main`
`23e70752a628bd77c8e8fb3d3c7ee34755689c98`. Changes are **uncommitted/unpublished**.
Frontend checks ran in the existing dirty checkout based on `d8bafe6`; unrelated owner edits were
preserved. Freeze/review the intended frontend scope before selecting its release commit.
Neither base revision alone identifies these uncommitted candidates.

Local fixes: active join retries no longer compete with their own event/crew slot or require a
second invitation; reapplication clears stale cancellation metadata. Consent validation rejects
non-decimal JS numeric forms and oversized text before submission. Participant-page timestamps
interpret offset-free API times in Asia/Seoul, display Korean time explicitly, and avoid overflowing
very long signup-opening timers. No schema, dependency, CI policy or provider setting changed.

October 15 additions: fixed mobile bottom navigation covering the join button, approval-required
copy falsely promising a held seat/confirmed participation, stale consent UI after expiry-on-submit,
and a payment badge that claimed confirmation was pending without receiving a payment-status field.
Ordinary validation failures preserve the user's answers. `App.tsx` already contained owner edits;
only its event-detail bottom-navigation exclusion was added in this phase.

Real MySQL exposed three admission races: two applicants taking one seat, concurrent approvals
overbooking, and same-account retries hitting a duplicate-key error. Event/participant locks are
retained; only the relevant join, approval and final-submission transactions use READ_COMMITTED.
Cancellation/status writes now lock the participant to preserve committed consent metadata.
Parallel final submissions return complete evidence rather than an old empty snapshot. These are
application transaction changes, **not a global database-isolation or schema change**. The observed
snapshot behavior matches [MySQL's isolation documentation](https://dev.mysql.com/doc/refman/8.4/en/innodb-transaction-isolation-levels.html).

## Automated event scenarios

The current domain uses organizer groups and event participants. Older event-design proposals are
not acceptance evidence for features that are not implemented. The paid-event flow is **manual
bank transfer plus manager reconciliation**, not an automated payment processor.

`EventApiIntegrationTest` exercises Spring HTTP/security/services/repositories with disposable
MySQL 8.4, the desired SQL schema, Hibernate `validate`, synthetic accounts and a controllable clock.
It is deliberately not wrapped in a test transaction: expiry's HTTP 400 must still commit cancellation.
No external payment, mail, SMS or live database is called.

| ID | Scenario / required invariant |
| --- | --- |
| EV-A01 | Instant registration → temporary consent hold → saved/resumed draft → atomic final sheet → JOINED/UNPAID → manager PAID. Repeated join/final submission creates no extra participant/evidence and preserves PAID. Bank/chat data stay hidden before eligibility. |
| EV-A02 | One malformed answer rejects the entire final sheet; no partial evidence, draft survives. |
| EV-A03 | Stale document hash, duplicate/foreign item and refused mandatory consent reject without creating evidence. |
| EV-A04 | At the exact consent deadline, submission fails but cancellation and capacity release commit; another account can apply. |
| EV-A05 | Abandoned consent expires through the scanning service, without a new client request. |
| EV-A06 | Approval-required consent ends in PENDING, not JOINED; approval cannot bypass consent; payment access waits for approval. |
| EV-A07 | Cancellation releases capacity and hides bank details; reapplication reuses the same row and clears cancellation reason. |
| EV-A08 | After any participant exists, payment and consent documents cannot be replaced underneath them. |
| EV-A09 | Sequential approvals cannot oversell the last seat; losing application stays PENDING. |
| EV-A10 | Two simultaneous applicants for the final seat: one succeeds, one is rejected, occupied capacity = 1. Repeated five times. |
| EV-A11 | Two simultaneous joins from one account: both return success, only one participant/occupied slot. Repeated five times. |
| EV-A12 | Private phone answers masked by default; unauthorized read/reveal/export denied; successful authorized reveal requires a reason and creates an audit entry. |
| EV-A13 | Event deletion cannot erase finalized consent evidence; closing preserves participant/evidence rows. |
| EV-A14 | Two simultaneous manager approvals for the final seat: one succeeds, one is rejected; one application stays PENDING. Repeated five times. |
| EV-A15 | Simultaneous final submissions both return complete evidence with no duplicate rows. Repeated five times. |
| EV-A16 | Applicant cancellation racing final submission retains any committed evidence and its completion timestamp, and releases capacity. Repeated five times. |
| EV-A17 | Manager cancellation racing final submission retains committed consent metadata and releases capacity. Repeated five times. |

`EventServiceTest` adds eight fast retry/removal/capacity regressions (EV-R01–R08). These use mocks,
not database locks. Run the existing `EventPermissionIntegrationTest` and all other integration
classes too: the new suite uses a certified crew captain/group-owner fixture and does not replace
the broader role tests. The original admin-only fixture was correctly rejected and was repaired,
not accommodated by weakening production permissions.
Five repetitions increase race exposure; they are not a proof under arbitrary load.

Frontend scenarios cover mandatory/optional answers, malformed formats, text limits, numeric/date
boundaries, server-returned JOINED/PENDING/CONSENT_PENDING states, version/hash submission,
saved drafts, authenticated keepalive **draft** writes, expiry/payment-denial errors, cancellation,
and offset-free/offset-bearing event timestamps. They do not test rendered components end to end.

## Gate 1: finish local validation

From the backend candidate checkout (Java toolchain 25 is configured by Gradle), CI/default mode
uses disposable Testcontainers MySQL. Do not restart Docker or unrelated containers without approval:

```bash
./gradlew clean test integrationTest bootJar
bash ops/deploy/test/smoke-test.sh
bash ops/backup/test/smoke-test.sh
```

When Docker is unavailable, an **already installed MySQL 8.4** can run the same integration classes:

```bash
bash ops/test/run-native-integration.sh test integrationTest bootJar --rerun-tasks
```

This command passed locally on October 15: 123 unit + 69 integration tests. The runner initializes
a new `/tmp/boardbuddy-native-mysql.*` data directory, private socket, random loopback port/password,
and separate synthetic database per class; checks server version and exact data-directory identity
before DDL; stops/removes only its own disposable server/data afterward. It never sources credential
files or connects to the normal local MySQL service. Three unit guards reject partial configuration,
the normal 3306 port and a non-disposable directory. Test JWT signing is synthetic and mail/SMS are
disabled in both modes. Runtime failure logs may remain privately under `build/native-mysql/`.

Owner explicitly approved a Docker Desktop restart on October 15. CLI restart/start returned, but
Desktop status/engine stayed unavailable and desktop inspection timed out. No factory reset,
Docker-data deletion, service reconfiguration or further repeated restarts were attempted. Other
local containers are **not assumed running**; owner should inspect Docker Desktop's startup problem.

For a focused iteration before the full suite:

```bash
./gradlew integrationTest --tests 'com.boardbuddy.boardbuddyserver.event.ui.EventApiIntegrationTest'
```

From the selected frontend candidate checkout:

```bash
pnpm test
pnpm lint
pnpm build
TZ=America/Los_Angeles pnpm exec vitest run src/lib/eventDateTime.test.ts
TZ=Asia/Seoul pnpm exec vitest run src/lib/eventDateTime.test.ts
```

Do not skip integration tests or substitute H2 to claim concurrency passed. Native mode runs the
same real-MySQL scenarios but does not certify the container image/Atlas path. Any capacity,
duplicate-record, transaction or authorization failure blocks promotion and needs a regression fix.
Run the existing CI Atlas 1.3.0 validation and Compose checks on the actual reviewed release commits.
No schema edits were made here; still compare the selected release against the **deployed** schema,
not merely this branch's base. A live desired-state plan must be reviewed separately.

## Gate 2: staging acceptance

The [October 18 staging scenario plan and live evidence](staging-event-scenario-tests-2026-10-18.md)
tracks the owner's approved synthetic fixtures, role requirements, ordered cases and actual results.
Planned or CI-only cases are not live acceptance.

**October 19 owner decision:** after clarification that different browser profiles need genuinely
different Kakao accounts, the owner said **“so just skip this part”**. Mark live multi-account/
applicant scenarios STG-04–12 and dependent portions of STG-13/15 as **SKIPPED-OWNER**. This defers
the corresponding applicant/cross-role portions of B01–B07, not host-only/device/routing/provider/
recovery checks. Automated results stand, but are not deployed multi-user evidence. No additional
accounts, identity impersonation, authentication bypass or fixture opening is authorized. Retain
the existing DRAFTs. This decision does not approve production or sign off its remaining risks.

Before publishing, approve the exact change set and staging release action. Backend `develop`
pushes deploy staging; normal application pushes/merges to `main` deploy **production** automatically.
Frontend `develop` is Vercel staging, `main` is Vercel production. A PR that only adds tests does not
make a subsequent mixed application merge to `main` safe. Do not merge into `main` first as a test.
Preparing a branch from `main` does not choose its eventual deployment target.

Freeze two candidate commits and record backend image digest, CI run, Vercel deployment ID,
configuration differences and previous known-good versions. Confirm the intended API base URL,
CORS origins (including apex-to-www behavior), OAuth redirect URLs, JWT/session handling and
verification-provider availability. Never print environment files or secret values in evidence.

Use owner-approved staging accounts: ordinary eligible applicant, second applicant, outsider,
organizer owner/editor/member, and representative crew captain/manager/member. Use synthetic
answers and a clearly labeled test event. Never ask real participants for medical/private data just
to validate software. Provisioning accounts or sending actual email/SMS needs explicit approval.

| Browser acceptance | Pass criteria |
| --- | --- |
| B01: login/onboarding | Fresh sign-in, callback, refresh and expired session work. School/phone verification UI agrees with actual backend availability; no silent bypass. An approved test message arrives if that feature is part of launch. |
| B02: host setup | Eligible owner creates organizer/event, configures consent/payment/chat while DRAFT, publishes OPEN; refresh preserves fields. Unauthorized roles cannot edit/publish through the API either. |
| B03: applicant journey | Correct states and button labels for instant and approval registration; mandatory refusal/invalid text blocked; valid answers submit once; status and counts agree with server after refresh. |
| B04: interruption/retry | Throttled network, double click, page refresh, page hide, new tab and failed request preserve drafts or show an honest retry state. No extra participant, renewed consent deadline or lost PAID status. Verify 400/401/403/404 handling. |
| B05: boundaries | Consent timeout, full capacity, crew limit, restricted visibility, invite-only acceptance, removal and closed event are enforced. Confirm timeout release through the real scheduler (normally a 60-second scan), not only a service call. |
| B06: payments/privacy | No bank/chat/other-user answers before eligibility. Authorized manager view masks private answers; reveal/export requires role and reason. Manual PAID/refund bookkeeping reconciles with synthetic records; **no real bank transfer**. |
| B07: cancel/reapply | Cancellation, capacity and payment/chat access update together. Reapplication reuses identity. Closing retains finalized evidence; do not hard-delete events with consent evidence as cleanup. |
| B08: time/devices | Chrome and Safari/mobile, Korean and Los Angeles device zones: identical opening instant and clear Korean event times. Check host editors, background-tab resume, future opening >25 days and daylight-saving boundaries. |
| B09: routing/performance | HTTPS, actual revision, API UP, real origin CORS and both frontend/API routing verified. Check ordinary mobile latency, loading/error screens and refresh routes. Bundle warning has a follow-up; no warning suppression as a fix. |

Record each B01–B09 with time, browser, candidate IDs, test-event ID, expected/observed result,
sanitized evidence and owner. Use scoped synthetic staging scenarios, not live production load tests.
If the candidate changes after acceptance, rerun the affected scenarios and critical journey.
Passing local tests is not a substitute for these browser checks.

## Gate 3: immediately prepare limited production, then obtain launch approval

After staging passes, fill the release record below immediately. Do not automatically deploy.
Production needs its own environment check: staging credentials/mail/capacity/configuration cannot
prove production works. Record the exact commit being promoted; if merge changes the artifact,
reverify the new artifact/CI result and critical path.

- Owner approves cohort, event capacity, opening window, support contact, incident decision-maker
  and staffed observation window (suggestion: first 30 minutes, then scheduled human reviews).
- Resolve or explicitly review production release-policy controls before launching: last verified
  `main` was unprotected and production had no required reviewer. No gate was added here.
- Verify a recent **database** backup and recoverability using the approved private identity;
  Terraform-state recovery is different. Off-device recovery-identity verification remains open.
- Preserve ADR 0001: view-free Atlas-owned schema, Hibernate `validate`, stable MySQL volume,
  backup → reviewed dry-run → approved apply → convergence → application/revision/health checks.
  The current release script's `--auto-approve` conflicts with database approval guidance; resolve
  that approval policy before a schema-changing release. Never assume a database is empty based on
  an old document, and never run `docker compose down -v` to repair a deployment.
- Record previous immutable backend image and Vercel production deployment; verify access to the
  approved rollback route. An application rollback does not undo schema or participant/payment data.
- Verify alert delivery and owner support route. Current main exposes health/info and application
  logs; a separate observability worktree is not proof of live metrics or alerts. No new alerting
  service, monitor automation or notification channel was installed during this preparation.
- Launch a small approved cohort, repeat one synthetic critical production journey with consent,
  then observe business outcomes and errors before expanding. Real mail/SMS/payments remain
  separately authorized actions. Pause expansion on any unexplained failure.

Do not combine this release with DNS proxying, nameserver changes, private-SSH cutover, firewall
restriction, Terraform apply, credential rotation or database-volume migration. Those have their
own gates in the operations ledger. Cloudflare DNS-only does not provide a proxied WAF boundary.

## Prevention and detection

These are release requirements/proposals, **not a claim that instrumentation is installed**.

1. Keep unit, real-MySQL, negative-role and browser scenarios as release gates. Every incident gets
   a reproducible regression before its fix is promoted. Treat browser-mocked contracts as one layer.
2. Reconcile invariants on scoped test events: one participant per account/event; occupied slots =
   JOINED plus held CONSENT_PENDING targeted at JOINED, never above capacity; pending approvals are
   not seats; final evidence/version/hash remains stable; expiry clears abandoned drafts; no payment
   status loss on retries. Do not change production rows with ad-hoc SQL to make counts look green.
3. Distinguish expected business rejections (full, expired, permission denial) from unexpected 5xx,
   failed transactions or stuck states. Log safe event/participant IDs, revision, route, status and
   timestamp; do not log JWTs, phone/email/medical answers, bank details or entire request bodies.
4. Test configured alerts end to end. Suggested starting triggers: unhealthy/wrong-revision after
   two checks a minute apart; three unexpected registration/submission failures in five minutes for
   a small cohort; above 1% unexpected 5xx over five minutes only with at least 50 requests. Tune
   from observed traffic; these thresholds are not currently configured.
5. Any oversold seat, duplicate finalized evidence, unauthorized private-data exposure or payment
   corruption is an immediate stop-expansion signal regardless of percentages. A consent hold
   persisting more than two expected scan intervals after its deadline requires investigation.
6. Review throttling/timeouts for registration, verification and export endpoints; configure and
   test bounded retries rather than telling users to repeatedly pay or submit. Verify dependency
   failures and feature availability explicitly. Avoid unrelated refactors during the launch window.

## Reacting to a bug

| Window | Action |
| --- | --- |
| First 5 minutes | Capture environment, candidate revisions, time/zone, route, safe IDs, expected/observed state and sanitized error. Identify affected users and whether consent/payment/privacy is involved. Owner pauses expansion; use an approved event CLOSED/containment action if necessary, not deletion or verification bypass. |
| By 15 minutes | Preserve logs/audit/evidence and current state. Compare frontend/API versions and configuration; reproduce with a synthetic staging account. For privacy, stop affected access and involve the owner promptly. For payments, pause reconciliation and tell users not to resend money. Owner chooses containment, known-good application rollback, or forward fix. |
| Recovery | Roll back backend immutable image and/or Vercel deployment only through the approved route; confirm schema compatibility first. Never restore an old database over new registrations/consents/payments without a reviewed data-recovery plan. Preserve current data/backup before any authorized repair. |
| Before reopening | Add regression, validate locally and on staging, deploy approved candidate, verify revision/health and actual journey, reconcile affected rows with authorized access, notify affected users, then resume the cohort deliberately. |
| Afterward | Record timeline, impact, cause, exact change/approvals, verification and follow-up owner. Separate proposed safeguards from installed/tested ones. Append material operations to the ledger. |

For severe incidents, the owner decides appropriate user notification and specialist involvement;
this document does not prescribe legal retention or reporting requirements.

## Release record (fill before launch)

```text
Environment / window / owner / support route:
Approved scope and deployment authorization:
Backend commit / immutable image digest / CI run:
Frontend commit / Vercel deployment ID / API base URL:
Configuration differences reviewed (references only, never values):
Full unit + integration + schema/Compose CI evidence:
B01–B09 acceptance evidence / browsers / test event IDs:
Production backup + recoverability evidence:
Atlas plan + approval / convergence evidence (or reviewed no-change plan):
Known-good backend + frontend versions / schema-compatible rollback route:
Alert delivery test / incident owner / approved cohort and capacity:
Deployment revision + health + CORS + critical journey result:
Decision: GO / NO-GO / deferred; unresolved risks and owner:
Operations-ledger entry / publication references:
```
