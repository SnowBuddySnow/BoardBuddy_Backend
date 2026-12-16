# Feature flags

Separate deployment from launch with a code-owned registry, two Atlas-managed MySQL tables,
and a five-second in-memory snapshot per backend instance. This implementation does not add a
flag server or change the existing event/season rollout settings.

## Registry and defaults

`src/main/resources/feature-flags.json` is the only editable registry. It is application source,
not operator configuration. Keep active and retired keys unique, lowercase kebab-case and at
most 64 ASCII characters. Never reuse a key or change its kind.

```json
{
  "active": [
    {
      "key": "example-release",
      "kind": "RELEASE",
      "owner": "github-handle",
      "ticket": 1234,
      "removeBy": "2027-02-01",
      "clientVisible": true
    }
  ],
  "retired": []
}
```

The example is not registered in the application. Add a RELEASE only with a concrete feature
and a removal ticket. The `season-guest-self-booking` RELEASE flag controls the guest booking transition (removal #130). The `cleaning-draw` RELEASE flag keeps the crew cleaning draw dark in
production while its redesign is pending (removal #135). The `season-late-application` RELEASE flag
gates post-deadline applications for remaining season-house seats (removal #142). The initial OPS
keys are `sms-verification` and `event-consent-expiration`.

| Kind | Missing DB row | Required metadata | Public |
| --- | --- | --- | --- |
| RELEASE | OFF, except staging ON | owner, ticket, removeBy | opt-in |
| OPS | ON | key and kind | never |

The deploy scripts write `FEATURE_FLAGS_ENVIRONMENT` into the host `.env` on every deployment
(`stg` → `staging`, `prod` → `production`), so a host never depends on the fallback below. After a
deployment, `GET /api/operator/developer-controls` must report that environment.

`FEATURE_FLAGS_ENVIRONMENT` falls back to `OBSERVABILITY_ENVIRONMENT`, then `local`. Only the
literal `staging` makes RELEASE defaults ON. Local, test, ci, production and prod default OFF;
unknown environments fail startup. Both Gradle test tasks explicitly select `ci`.

These defaults apply only after a successful database snapshot confirms which rows exist.
No seeds or startup writes occur. Once an operator changes a value, its row continues to
override the default even when the value happens to match the default again.

Evaluation order is RETIRED final value, stored ROW, then DEFAULT. Unknown keys fail rather
than returning an arbitrary boolean. Startup validates registry metadata and route guard keys.

## Database and release order

The desired schema is `src/main/resources/db/schema/80_feature_flags.sql`. It contains only
the flag and audit tables, indexes and constraints. There are no database views, manual
migrations or data backfills. Hibernate stays at `ddl-auto=validate`.

Review the schema as a DDL-only PR targeting `develop`; review application changes separately
against `develop`. Application verification includes the same desired schema so every backend
image and its deployment bundle remain self-contained. Merge the schema PR before the service
PR. Follow the existing staging backup, Atlas plan/apply/convergence and readiness workflow.
Production still requires a separate verified `develop` → `main` promotion.

Do not delete flag rows or audit logs when retiring a key. `changed_by` stores the authenticated
account ID without a foreign key so historical changes survive account removal. Timestamps use
MySQL TIMESTAMP(6); API audit timestamps are instants.

## Cache and failure behavior

- Each instance loads all stored values into one snapshot with a five-second TTL.
- At most one refresh is in progress per instance. The initiating request waits at most 500 ms;
  other requests use the last successful snapshot immediately.
- Database reads use a separate pool connection, outside the caller's business transaction.
  Statements have a two-second query timeout. Pool acquisition uses the existing pool timeout.
- A successful local write expires freshness after commit. A read started before invalidation
  cannot mark its old result fresh afterward.
- After a warm read failure, retain the snapshot and retry after five seconds. A disabled OPS
  flag therefore does not revert to ON just because the DB is unavailable.
- Before any successful read, return `503 FEATURE_FLAGS_UNAVAILABLE`. Concurrent callers share
  the loader and wait at most 500 ms. After failure, retry no more than once per second.
- The featureFlags health contributor preloads and retries cold starts. Readiness includes it.
  A previously loaded snapshot stays usable during DB failures; its age is visible in health
  details and refresh failures produce warnings. The Prometheus gauge
  `boardbuddy_feature_flags_snapshot_age_seconds` reports age, or -1 before the first snapshot;
  use it to alert when an instance is serving stale values for an extended period.

These are availability-oriented controls, not a guaranteed global emergency stop. Healthy
backend and browser caches normally add about ten seconds plus request/refresh time. DB or
network failures and background-tab throttling can extend that delay indefinitely.

## HTTP contract and operator access

All feature flag endpoint responses, including authentication and validation errors, have
`Cache-Control: no-store`. Internal application caches remain explicit and separate.

| Method | Path | Access | Result |
| --- | --- | --- | --- |
| GET | `/api/feature-flags` | public | `{ "flags": { "key": true } }` |
| GET | `/api/operator/feature-flags` | developer operator | effective values, source, metadata, last change |
| GET | `/api/operator/developer-controls` | developer operator | read-only environment and deployment controls |
| GET | `/api/operator/feature-flags/{key}/audit-logs?limit=200` | developer operator | recent audit logs, newest first |
| PUT | `/api/operator/feature-flags/{key}` | developer operator | `{ "enabled": true, "changed": true }` |

Use a normal access token for an active account in the existing
`SCHOOL_MANAGEMENT_DEVELOPER_ACCOUNT_IDS` allowlist. Platform-admin or crew-management status
alone does not grant flag access. Caller-supplied actor IDs are not accepted.

```json
{
  "enabled": true,
  "expectedEnabled": false,
  "reason": "Launch checkout"
}
```

The server trims the reason and accepts 1–500 Unicode code points. A connection-scoped MySQL
advisory lock serializes the key even when no row exists. The same connection reads the
current effective value, writes the row and audit, commits, and finally releases the lock.
Failures roll back both writes. Session locks are never intentionally returned to the pool.

The expected value is checked before the no-op check. A mismatch returns 409. A matching
no-op creates neither a row nor an audit. Boolean compare-and-set detects a different current
value; it does not detect an intermediate OFF→ON→OFF cycle. Use a revision design if that
stronger condition becomes necessary.

Unknown and retired keys cannot be changed (404). Invalid input is 400; operator database or
lock failure is 503. Audit reads also support retired keys. Operator lists read the database
directly; they do not trust an instance's cached value. Reload after 409. Do not automatically
retry an ambiguous failed write: first inspect the current value and audit history.

The public response never includes OPS keys. Generate its OpenAPI contract and TypeScript keys:

```sh
python3 ops/feature-flags/registry.py
python3 ops/feature-flags/registry.py --check --base origin/develop
python3 ops/contracts/export-http-routes.py
```

Copy `docs/contracts/feature-flags.generated.ts` to the Web repository's
`src/types/featureFlags.generated.ts` and update its backend route snapshot. The client treats
missing keys as OFF during rolling deployments. A public retired key deliberately remains a
valid generated type until its public visibility is removed.

## CLI

Inject `OPERATOR_TOKEN` from your secret store or a hidden prompt. Never paste the token into
a command or enable shell tracing. The Python CLI does not use token-bearing child-process
arguments, print credentials, follow redirects or retry writes.

```sh
./flags.sh --env staging list
./flags.sh --env staging set sms-verification off --reason "Investigate delivery errors"
./flags.sh --env staging set sms-verification on --reason "Delivery verified"
./flags.sh --env prod list
```

`--env` accepts prod, staging and local. `--base-url` can override the API base, including `/api`.
HTTPS is required except on loopback/localhost. URL credentials, query strings and fragments
are rejected. Exit codes: 0 success, 1 input/configuration error, 2 API/communication error.

`set` first reads the operator list and passes the current value as `expectedEnabled`.
On success it prints a propagation reminder and verification command. The audit endpoint
provides more reliable transition evidence than a public or cached boolean alone.

## Server gates and OPS integrations

Annotate a new controller or handler with `@RequiresFeature("key")`. The MVC interceptor runs
after Spring Security and before argument/body binding. OFF returns 404 with message
`FEATURE_NOT_AVAILABLE`. Keep authentication and permissions in place.

Use `FeatureFlags.isEnabled` in the service for new inputs or alternative behavior. Omit new
fields or values according to the API contract. Separate creation routes from existing-data
management when old records must remain accessible. A global guard is not appropriate for both.
Check preloaded data against every already-public query; hidden writes can otherwise leak.

`sms-verification` is checked immediately before SOLAPI verification delivery. OFF or a cold
snapshot returns the existing verification-unavailable error without contacting SOLAPI.
`event-consent-expiration` is checked at each scheduled cancellation scan. OFF or a cold
snapshot leaves pending work unchanged. No running operation is automatically interrupted.
Skip logs are limited to one per key per instance per minute. Infrastructure settings such as
SOLAPI credentials and `BOARD_BUDDY_BACKGROUND_JOBS_ENABLED` retain their existing roles.

For tests, use an isolated registry fixture and the shared IntegrationMySql database. Reset
rows/audits and expire the cache around each case. Never add a production override endpoint.
`FlagApiIntegrationTest` demonstrates the reset and automatically exercises the registered
guarded fixture's methods with RELEASE OFF, including malformed request bodies.

## Web integration

BoardBuddy Web is a React/Vite SPA hosted on Vercel; it has no web-server rendering cache.
Its services fetch the public endpoint without user credentials, with `no-store` and a three-second
timeout. One memory store deduplicates reads and polls every five seconds while subscribed.
With no public keys, the client makes no requests. Unchanged refreshes do not notify consumers.
Flagged views show loading until the first response. Cold failures evaluate OFF; after the first
success, failed refreshes retain the last successful values to preserve the current screen and
input. A successful response with OFF or a missing key still closes the feature. There is no
persistent browser storage of flag values; server guards remain authoritative during outages.

Add a generated key to `src/navigation/featureFlags.ts` for a new view. App's shared boundary
prevents its screen component from mounting while OFF; desktop and bottom navigation apply
the same key through a `flag` field. Gate additional links and parent-level data loading with
the same public value. Existing operating-season and event build settings are preserved.
A SPA can show a not-found screen but cannot change the document's HTTP status after loading;
the backend still returns a real 404 for protected API requests.

## Cleanup and lifecycle

CI checks generated contracts and compares the registry with the base revision. It rejects
removed tombstones, changed final values, kind changes, missing retirement records and new
RELEASE additions above five active registrations. OPS does not count. Existing over-limit
registries do not block unrelated hotfixes. Dates never fail a PR merely because time passed.

The daily workflow reads `develop` and reports overdue entries to the workflow summary and
the existing `DISCORD_CI_WEBHOOK_URL`, when configured. GitHub scheduled workflows must be
present on the repository's default branch before automatic execution begins. Do not manually
dispatch a channel notification as part of local verification.

1. Create specification and removal tickets; define hidden entry points and data visibility.
2. Register and implement one RELEASE with OFF and explicit ON tests.
3. Rehearse OFF on staging, then restore ON.
4. Deploy dark to production 3–5 business days before launch; verify OFF and preloading.
5. Turn ON with a recorded reason; verify after normal propagation.
6. After 14 consecutive days ON, remove OFF branches and register the final value in retired.
   Recheck the value before deploying removal and pause changes during mixed-version rollout.
   If the feature was turned OFF after the removal PR merged, cancel/revert removal before release.
7. Remove legacy DDL only after old instances, workers and supported rollback versions no longer
   use it. ORM validation alone cannot prove this.
8. Remove public visibility only when supported clients no longer reference the key; keep its
   final value forever. A cancelled launch removes the ON path and retires to false without
   waiting 14 days, with an explicit plan for any existing data.

Keep ON and OFF schema paths compatible while the flag exists. Use additive schema changes,
review DDL separately, and treat destructive changes as separately approved release operations.
Move to a dedicated evaluation system if targeting, experiments, shared service evaluation or
strict real-time shutdown becomes necessary.

## Unified developer controls

Web's **기능·운영 설정** center groups RELEASE/OPS values, the existing signup/070 policies,
read-only deployment settings and links to management tools. Signup policies keep their existing
API, singleton storage and version compare-and-set. Crew-specific guest, auto-join and teaching
policies stay in crew management.

`GET /api/operator/developer-controls` uses the same authenticated developer allowlist as the
flag operator APIs and sends `Cache-Control: no-store`, including authorization errors. It
returns a raw `{ environment, settings }` object. `settings` contains exactly these booleans:
`seasonHouseReservations`, `crewSchoolVerification`, `eventGuestVerification`, `schoolImport`,
`phoneVerificationRequired`, `smsTransport`, `schoolEmailTransport`, `backgroundJobs`.
This is an explicit allowlist of current configuration, not a dump of application properties.
There is no write endpoint, schema change or secret field.

Existing event/season visibility, verification and transport settings are inventoried without
changing their rollout behavior. An event RELEASE migration still needs a specific release and
removal ticket, compatible-client rollout and appropriate server gates. SOLAPI configuration
remains separate from its live `sms-verification` OPS stop switch.
