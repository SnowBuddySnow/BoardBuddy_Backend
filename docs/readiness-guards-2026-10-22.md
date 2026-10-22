# Readiness safeguards and verification — 2026-10-22

Status: local verification snapshot; owner subsequently authorized **“deploy to stg and audit.”** Staging publication/release is now in progress and must be verified separately. Production deployment is not authorized by this request; recruitment remains on hold. This document is not evidence that production reservations are already blocked.

## Scope and change record

- Backend work is isolated in `BoardBuddy_Backend_Readiness_Guards`, branch `fix/browser-audit-guards`, based on `efa8ee5`.
- Frontend work is isolated on `fix/browser-audit-guards` in `BoardBuddy_Web_Staging_Release`, based on `16316fd`.
- Existing dirty checkouts, production audit notes, release records and screenshots were preserved. No live event, account, role, reservation, provider, GitHub environment, DNS, secret or infrastructure setting was changed.
- No schema/Atlas SQL, migration, deployment workflow or database volume change. Historical reservation and consent data is retained.

## Implemented safeguards

| Area | Safeguard | Regression evidence |
| --- | --- | --- |
| Season-house APIs | `boardbuddy.features.season-house-reservations-enabled` defaults to false in both properties and application configuration. Security denies reservation, reservation-day preparation, teaching/management, calendar, usage-statistics and season-guest endpoints for every HTTP method and role. | `SeasonHouseAvailabilityIntegrationTest`: 14 paths × 5 methods × 2 account types = 140 authenticated denials; anonymous requests remain 401; trusted preflight works, untrusted origins fail. Event/profile reads still work. |
| Season-house UI | Explicit release hold takes precedence over winter dates, development settings and both environment mode overrides. Member/guest booking, statistics, personal calendar, navigation and reservation management are unavailable. Booking settings are hidden and omitted from ordinary crew-setting saves. | Frontend season/App/guest tests; all four deep-link views blocked in the browser at 320, 390, 768, 1023 and 1024px. |
| Past-event admission | New applications close at the exact Korean event start. List count, list action and detail action agree; invalid frontend timestamps fail closed. Existing applications retain their status/idempotent retry and participant controls. | Backend clock boundary and real MySQL HTTP tests; frontend live clock-transition tests in two device timezones. |
| Ordinary edits after participation | API advertises `configurationLocked` for any historical participant/evidence. Editor disables document/policy changes and skips those writes for locked or unknown capabilities, while allowing ordinary fields to save. | Rendered real editor + synthetic HTTP tests; real MySQL title edit and exact consent resubmission. |
| Immutable consent | Identical consent resubmission is a no-op that preserves item IDs, hashes, versions and responses. Changed documents remain rejected after participation, including cancellation history. Consent configuration locks the event row under READ_COMMITTED to serialize with admission. | Real HTTP/security/service/MySQL lifecycle, response identity/evidence comparison, cancellation does not unlock. |
| Mobile/accessibility | Event join/filter/help/back targets enlarged to at least 44px in tested mobile layouts; variable-height hero prevents long-title/back-control overlap. Response preview now receives/traps/restores keyboard focus. Manager date inputs have accessible names. | Browser viewport measurements/screenshots, keyboard preview regression, type/lint/build checks. |

## Verification results

- Backend: `test` task **130 passed**, `integrationTest` **81 passed**, zero failures/skips; `bootJar` successful. Integration tests used the isolated native MySQL 8.4 runner, not a live database or an H2 substitute. The existing `test` task also contains its pre-existing isolated component tests.
- Frontend: **180 passed in UTC**, **180 passed in America/Los_Angeles**; typecheck and lint passed; production build passed; largest JS chunk **396,722 / 500,000 bytes**; both diffs pass whitespace checks.
- Browser: real built frontend bundle, synthetic HTTP fixture only, loopback-bound. Five-width catalogue and future-detail matrix had no horizontal page overflow. Mobile navigation targets were 50px high; tested primary list/filter/help controls were at least 44px; detail action was 48px and unobscured. Narrow catalogue scrolling made its final action reachable above navigation.
- Four reservation deep-link views × five widths = **20 visible blocked states**. Season guest code rejected; personal calendar absent; desktop operations centre contained no reservation module even with the legacy reservation permission.
- Manager gate: explanation at 390 and 1023px; operations centre at 1024px. The historical editor showed locked consent/refund controls and labelled date inputs.
- Local fixture recorded **209 API GETs, zero writes, zero reservation/calendar/statistics/season-guest requests** during browser verification. No real Kakao login, invitation, message, payment or production write was attempted.
- Disposable synthetic MySQL data was removed by the runner. Test-browser viewport was reset and the test tab closed. Screenshots are synthetic and contain no production rows or credentials.

One early new integration test supplied only a title to a full-edit endpoint; its fixture request was corrected. One frontend assertion expected the wrong existing cancel-button wording; it was corrected. Final suites are green. The local Vitest fork worker stalled; verification used the supported threads pool, without skipping tests. No application change was made to mask that runner issue.

## Local reproduction

Backend (JDK 25; installed native MySQL 8.4; disposable loopback database only):

```sh
bash ops/test/run-native-integration.sh test integrationTest bootJar --rerun-tasks
```

Frontend instructions and reusable fixture: sibling web repository `docs/readiness-guards-2026-10-22.md` and `scripts/readiness-fixture.mjs`. Browser evidence: `BoardBuddy_Web_Staging_Release/output/playwright/readiness-guards-20261022/`, including `viewport-measurements.json`. Evidence is Git-ignored.

## Release precautions and remaining validation

1. Review and run CI for **both** patches, then validate staging before an explicitly approved production rollout. Deploy backend guard before frontend hiding; a hidden link alone does not protect old clients or direct API calls. Neither deployment was performed here.
2. Keep the backend feature flag false and the frontend `SEASON_HOUSE_RESERVATIONS_ENABLED` constant false. Reopening is a separate reviewed decision; December/calendar rollover must not reopen it.
3. Rolling back to a backend image without the guard can reopen direct booking APIs even if the new frontend remains deployed. Preserve the restriction during rollback (reviewed forward fix or separately approved request blocking); do not assume UI hiding is sufficient.
4. Normal event editing still uses separate transactions/endpoints. A genuinely changed configuration racing a new participant may be rejected after ordinary fields have saved. The UI preserves input and warns about partial saves; do not describe this workflow as atomic.
5. Viewport emulation is not a physical iPhone/Android, Safari, Kakao in-app browser, virtual keyboard, camera or real OAuth validation. Perform a small physical-device acceptance pass before recruitment. Manager workflows intentionally remain desktop-only below 1024px.
6. Multi-account live applicant/provider scenarios previously skipped at the owner's request remain **SKIPPED-OWNER**. No claim of complete real-user acceptance, 500-user launch readiness, or current production blocking follows from these local tests. Recruitment stays held until its separate gates pass.
