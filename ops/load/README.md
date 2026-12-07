# Season-house waitlist load tests

Test **reservation registration and the actual reservation-day read API**, rather than the generic
`/api/tickets/purchase` example. Run from the backend repository with k6 (validated with v2.4.0).
No schema, authentication bypass, Redis, expiry/acceptance deadline or new delivery channel is added.

## Correctness comes first

These tests isolate capacity-waitlist behavior. Application admission is a separate queue:
direct `POST /reservations` calls receive HTTP 429 while another applicant has an active
admission turn or is waiting for that house/date. Use a dedicated fixture with no admission
traffic for this k6 script. To exercise admission contention, use the runner documented in
[`docs/application-admission.md`](../../docs/application-admission.md) instead. Do not treat
admission 429 responses as successful reservation or replay results.

```sh
./gradlew integrationTest --tests '*WaitlistConcurrencyIntegrationTest'
```

Follow `TEST_GUIDE.md` for JDK 25 and Docker/MySQL 8.4 requirements. The existing native alternative is:

```sh
SCENARIO_MYSQLD=/path/to/mysql-8.4/bin/mysqld \
  bash ops/test/run-native-integration.sh integrationTest --tests '*WaitlistConcurrencyIntegrationTest'
```

The shared fixture creates private disposable databases from the Atlas schema with Hibernate validation.
The test queues **1,000 overlapping calls for 250 distinct participants** (four calls each) behind one
already-confirmed participant. Virtual threads avoid 1,000 platform threads; a 16-connection pool and
real MySQL locks provide backpressure. Persisted rows must contain one active reservation per participant
and 250 unique ordered positions. A second case cancels 50 of 50 confirmed reservations concurrently
with eight promotion workers; exactly the first 50 of 75 eligible waiters must be confirmed, each with
one promotion job. Repeated cancellations retain the existing rejection behavior and cannot release
another slot. Fixtures use separate crews/dates within the class database, with background jobs disabled.

FIFO is defined by acquisition of the house/day row lock, **not HTTP start or completion order**.
`nextWaitlistPosition()` computes the maximum waiting position under that lock; it is atomic in this
transactional path, so replacing it with Redis `INCR` or a sequence would not improve correctness.
`READ_COMMITTED` lets each lock holder see its predecessor's commits. The DB's generated active keys
also prevent duplicate active member/guest rows while permitting canceled/rejected history.

Positions are queue ordering keys, not a promise of contiguous current rank: promoted/canceled rows
lose their number; remaining waiters keep theirs, and the tail can be reused after removal.
Use reservation IDs to identify bookings. Promotion is FIFO **among eligible candidates**: crew guarantees,
guest quotas and season-pass availability can skip an ineligible earlier candidate. Existing manager
capacity overrides remain supported. Automatic promotion is immediate confirmation; there is no
new offer/acceptance timeout. Existing `SeasonStayIntegrationTest` and `SharedSeasonHouseTest` cover
pass and multi-crew eligibility. This script does not invent a separate rank endpoint or cache.

## Prove the script and run a real local smoke

```sh
BOARD_BUDDY_K6_BIN=/absolute/path/to/k6 python3 ops/load/verify-script.py

BOARD_BUDDY_K6_BIN=/absolute/path/to/k6 \
  ./gradlew integrationTest --tests '*WaitlistConcurrencyIntegrationTest'
```

The Python checks use a loopback HTTP **contract stub**: they exercise target/load guards, token-pool
exhaustion, successful WAITING/replay responses, HTTP 401 and HTTP 201 with `success=false`. They do not
measure the server. The optional JUnit smoke uses a random-port real Spring server, normal test-signed
JWTs and disposable MySQL; runs both new-user and replay traffic, then checks final persisted uniqueness.
Logs are written to `build/reports/k6/`. Without `BOARD_BUDDY_K6_BIN` that one optional test is skipped;
the concurrency tests always run. The native runner accepts the same environment variable.

## Prepare an isolated staging fixture

1. Obtain the staging operator's approval and agree on the target, time window and stop conditions.
   Use a **dedicated synthetic crew/house/date**, small known capacity (for example 100), enough eligible
   members, and a date inside the KST booking window and before its cancellation cutoff. Set crew/guest
   guarantees and pass policy intentionally. Fill capacity first to exercise WAITING, rather than only
   immediate confirmation. For a cold empty waitlist, the integration suite already covers creation races.
2. Use normal account/membership setup and authentication to provision synthetic users. Do not call login,
   SMS, email or OAuth on each iteration. Pre-generate short-lived access tokens and keep them in a private
   JSON file (mode 0600), outside source control; `users*.json` under this directory is ignored. Never use
   real-user credentials, print bearer tokens or publish a `k6 archive` containing this file. The local
   JUnit smoke generates its own temporary tokens and deletes the file afterward.
3. File shape (replace all values with synthetic fixture values):

   ```json
   [{"accountId": 10001, "token": "synthetic-access-token"}]
   ```

   Accounts must be distinct, active crew members; enough pass nights must remain if passes exist.
   `WRITE_MODE=unique` consumes one distinct user per POST and refuses an undersized file before traffic.
   The default 90-second load curve needs at least **6,820** users at ten reads per write. Registration
   retries are a separate `WRITE_MODE=replay` run that cycles the token pool; report that distinction.
4. Run with external SMS, SMTP, payment and push providers disabled/mocked in the isolated test environment.
   Local `IntegrationMySql` disables SMS/SMTP and the class disables jobs. This booking path uses the
   internal fee ledger and notification outbox, not a real payment charge. Confirm the environment's other
   schedulers/provider settings before staging; do not change production settings. There is no test-only
   production auth bypass.
5. Run k6 on a different machine from the measured server. First run smoke; save fixture IDs, app revision,
   capacity, hardware/resource limits, time window and baseline counts. STG capacity is not PROD capacity.
   Claims about memory usage or sustainable requests/sec require measurement.

## Run smoke, then explicitly opt into load

For an existing local fixture:

```sh
BASE_URL=http://127.0.0.1:8080 CONFIRM_TARGET=http://127.0.0.1:8080 TARGET_ENV=local \
CREW_ID=123 RESERVATION_DATE=2026-12-03 USERS_FILE=/private/path/users.json \
k6 run ops/load/waitlist.js
```

The date and crew above are examples. The default `MODE=smoke` ramps from zero to 2 total requests/sec
for six seconds, with at most ten VUs. `READS_PER_WRITE=10` sends one POST and ten GETs per eleven arrivals.
Use `READS_PER_WRITE=2` for a short smoke with multiple POSTs. Use the JUnit fixture for an automatically
provisioned local smoke. The script supports loopback local targets and HTTPS hosts with a `stg`/`staging`
label; `CONFIRM_TARGET` must equal the exact origin. Redirects are disabled to avoid forwarding tokens.
These guards reduce target mistakes; the staging operator must still verify that the host is isolated.

Example **approved** staging load (substitute the actual staging origin/fixture):

```sh
BASE_URL=https://stg.example.com CONFIRM_TARGET=https://stg.example.com TARGET_ENV=staging \
MODE=load ALLOW_HIGH_LOAD=yes CREW_ID=123 RESERVATION_DATE=2026-12-03 \
USERS_FILE=/private/path/users.json WRITE_MODE=unique READS_PER_WRITE=10 \
RATES=500,1000,2000 STAGE_SECONDS=30 PREALLOCATED_VUS=500 MAX_VUS=3000 \
k6 run --summary-export=build/waitlist.summary.json ops/load/waitlist.js
```

Each iteration makes **one** HTTP request, so `RATES` means total HTTP req/s, including GETs. These are
linear 30-second ramps from 0→500→1,000→2,000, not sustained plateaus or a capacity guarantee.
The script uses k6's [ramping-arrival-rate executor](https://grafana.com/docs/k6/latest/using-k6/scenarios/executors/ramping-arrival-rate/)
and [test-wide iteration IDs](https://grafana.com/docs/k6/latest/javascript-api/k6-execution/) to select users.
Keep one generator for the supplied fixture sizing; distributed iteration IDs may have gaps and need
additional fixture sizing. Tune VUs against generator resources and record `dropped_iterations`.
The default threshold requires zero dropped iterations, transport failures <1%, application failures <1%,
and p95 <1,000ms globally and separately for registration and reads (`P95_MS` overrides the latency budget).
Treat these as initial acceptance budgets, not a claimed production SLO. Stop on resource exhaustion,
growing lock/pool waits or unexpected mutations; do not keep increasing load against an unhealthy STG.

The actual API contract matters:

- POST `/api/crews/{crewId}/reservations`, body `{"dates":["YYYY-MM-DD"],"stayPolicyVersion":1}`.
  HTTP **201 alone is insufficient**: require exactly one result with `success=true`, a reservation ID,
  CONFIRMED/WAITING and a positive position when waiting. Same-user retries return the current booking.
  A full house produces WAITING as a normal success. This is not an API that returns 409 for sold-out.
- GET `/api/crews/{crewId}/reservations/days/{date}` retrieves the real day/position view (potentially the
  whole visible list, not a cheap per-user rank). HTTP 200 and the date/list shape must match.
- 401/403, malformed replies, embedded application errors and unexpected statuses fail the run.
  No message-based exemption hides contention, policy errors or authentication failures. Invalid fixture
  data must be fixed and rerun; `application_failed` catches HTTP-success envelopes carrying failures.

## Observe and reconcile

Use the existing `ops/monitoring/grafana/dashboards/boardbuddy-overview.json` and agent. Record k6's
per-operation latency/failures, server HTTP rates, CPU/RSS, JVM heap and GC pause changes. Inspect the
protected Actuator Prometheus endpoint through the existing operator access for `hikaricp_connections_active`,
`hikaricp_connections_pending`, `hikaricp_connections_timeout_total` and `tomcat_threads_busy_threads`
**if exported by the current app**. The current Alloy metric allowlist forwards HTTP/JVM/process/node
metrics but **does not forward Hikari/Tomcat series**; do not assume those are in Grafana or expose a new
public metrics endpoint. On the isolated MySQL server use existing DBA access to inspect
`performance_schema.data_lock_waits`, `information_schema.innodb_trx` and the configured slow query log.
Do not grant those operational privileges to the application account.

After stopping traffic/workers, check only the dedicated fixture day using a read-only DB session:

```sql
SET @day_id = 123; -- the synthetic reservation_day ID, NOT crew or house ID
SELECT participant_account_id, COUNT(*) FROM reservations
WHERE reservation_day_id = @day_id AND active_participant_key = 1
GROUP BY participant_account_id HAVING COUNT(*) > 1; -- zero rows
SELECT waitlist_position, COUNT(*) FROM reservations
WHERE reservation_day_id = @day_id AND status = 'WAITING'
GROUP BY waitlist_position HAVING waitlist_position IS NULL OR COUNT(*) > 1; -- zero rows
SELECT status, COUNT(*) FROM reservations WHERE reservation_day_id = @day_id GROUP BY status;
SELECT r.id, r.participant_account_id, r.waitlist_position, r.promoted_at
FROM reservations r WHERE r.reservation_day_id = @day_id ORDER BY r.id;
SELECT j.reservation_id, j.type, COUNT(*) FROM stay_notification_jobs j
JOIN reservations r ON r.id = j.reservation_id WHERE r.reservation_day_id = @day_id
GROUP BY j.reservation_id, j.type HAVING COUNT(*) > 1; -- zero rows
```

Compare IDs and positions with the saved pre-cancellation queue if running a promotion rehearsal.
With capacity 100 and 50 cancellations plus at least 50 eligible waiters, expect 100 confirmed, 50 canceled
and exactly the first 50 eligible original waiters promoted. Adjust for intentional manager overrides,
crew guarantees and guest/pass restrictions. Do not compare response completion order to FIFO.
A good latency result never substitutes for these data checks.

Clean up through normal cancellation/fixture management only after reconciliation. Stop fixture background
jobs if cancellation would otherwise promote or notify synthetic users. Prefer discarding the entire
**disposable local** database via the existing runner; it removes only its own temporary server. For STG,
remove only the recorded synthetic fixture through approved tooling, revoke/expire its tokens and delete
local token files. Do not truncate shared tables or change a real crew's capacity for cleanup. Keep only
sanitized summaries and revision/fixture references in the Issue/PR; mark STG high-load runs not performed
when there is no approved target/window.
