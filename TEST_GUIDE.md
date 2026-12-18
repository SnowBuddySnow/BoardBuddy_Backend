# Backend testing

## Prerequisites

- Temurin JDK 25.0.5.1+2 or a newer Java 25 security update, selected with `JAVA_HOME`.
- Docker running locally for Testcontainers' disposable MySQL 8.4 server.
- Network access for the first dependency/image download.

The application uses MySQL and Atlas, not the old H2 console or legacy `server/` project.
Run commands from this repository. Do not copy production `.env` values into tests.

## Run checks

```sh
./gradlew test
./gradlew integrationTest
./gradlew check
```

`test` runs isolated tests from `src/test`. `integrationTest` runs Spring-based tests from
`src/integrationTest`, and `check` includes both. Use the MySQL harness for HTTP authorization,
transaction, database constraint and concurrency tests. Existing H2 slices also run in the
integration task.

Each Gradle test worker starts one disposable MySQL server and creates a separate database for
each test class. CI runs the `account`, `event`, `reservation`, and `other` integration test shards
concurrently on separate runners and checks JaCoCo coverage across their combined results. Run
all integration tests locally with `./gradlew jacocoIntegrationTestCoverageVerification`, or run
one shard with `./gradlew integrationTest -PintegrationShard=reservation`.

Focused examples:

```sh
./gradlew test --tests '*EventServiceTest'
./gradlew integrationTest --tests '*EventApiIntegrationTest'
```

Find HTML test reports under `build/reports/tests/`, JUnit XML under `build/test-results/`, and
JaCoCo line and branch coverage under `build/reports/jacoco/`. CI uploads those reports per suite.
Run `./gradlew check` to enforce the unit and integration coverage floors in `build.gradle`.
Pushes to `develop` and `main`, and promotion PRs from the repository's `develop` to `main`, can
reuse all four checks from a successful push run on `develop` or `main`. GitHub's run metadata
must identify the same Git tree as the checkout. Feature PRs, changed trees, and missing or
expired evidence run every check. The validation summary links to the original run.
If required checks are configured, require `Backend Validation`. It collects all test results or
the qualifying push evidence. Build and deployment still run on qualifying pushes.

## Full-stack browser test

Backend CI checks out the pinned compatible Web revision and builds it against a loopback Spring
server with disposable MySQL. Chromium covers event creation, publication, registration and
cancellation, crew joining with session recovery, and reservation waitlist promotion across
two isolated user sessions.
The tests seed local accounts and verify the persisted outcomes. Failure traces are in
`build/browser-e2e/`.

For a local run, install the Web dependencies and run `pnpm exec playwright install chromium`
in the Web checkout. From the backend repository, use Node 22 and run:

```sh
BOARD_BUDDY_E2E_WEB_DIR="$(cd ../BoardBuddy_Web && pwd)" ./gradlew integrationTest -PbrowserE2e
```

`BOARD_BUDDY_E2E_WEB_DIR` may point at the Web repository root or at its `apps/web` directory;
the harness uses `apps/web` when the checkout is the pnpm workspace layout. In that layout, run
`pnpm --filter @boardbuddy/web exec playwright install chromium` instead.

The Web preview uses port 5186. Update the Web revision in `.github/workflows/ci-cd.yml` when
the frontend and backend compatibility baseline changes.

## Docker-free alternative

With MySQL **8.4** installed, `ops/test/run-native-integration.sh` starts a temporary server on a
random loopback port, generates disposable credentials, and removes only its own data directory.
MariaDB and a pre-existing local database are not compatible substitutes.

```sh
SCENARIO_MYSQLD=/path/to/mysql-8.4/bin/mysqld ops/test/run-native-integration.sh
```

The integration support verifies the server version, temporary directory and port before creating
a database. Never supply a shared DB URL or disable these checks.

## Waitlist concurrency and load tests

`WaitlistConcurrencyIntegrationTest` checks 1,000 overlapping registration calls and 50 concurrent
cancellations with promotion workers against disposable MySQL. Set `BOARD_BUDDY_K6_BIN` to an absolute
k6 executable path to include its optional real-HTTP smoke test. See [the waitlist load guide](ops/load/README.md)
for script contract checks, synthetic accounts, mixed POST/GET scenarios, thresholds and staging reconciliation.

## Release acceptance

Automated checks do not demonstrate SMTP/SMS delivery, deployed credentials, public health,
backup restoration or real-device behavior. Record those checks separately in staging before
production promotion. Keep release gates in their intended state. See `docs/onboarding.md`,
`docs/event-release-readiness.md` and `docs/r2-backups.md`.
