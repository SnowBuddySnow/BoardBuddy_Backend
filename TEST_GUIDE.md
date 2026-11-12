# Backend testing

## Prerequisites

- JDK 25, selected with `JAVA_HOME`; Gradle's wrapper is committed.
- Docker running locally for Testcontainers' disposable MySQL 8.4 instances.
- Network access for the first dependency/image download.

The application uses MySQL and Atlas, not the old H2 console or legacy `server/` project.
Run commands from this repository. Do not copy production `.env` values into tests.

## Run checks

```sh
./gradlew test
./gradlew integrationTest
./gradlew check
```

`test` excludes `*IntegrationTest`; `integrationTest` runs those classes and `check` includes both.
Unit tests isolate business rules; HTTP integration tests exercise Spring Security, controllers,
transactions and the actual schema on real MySQL. They are not substitutes for each other.

Focused examples:

```sh
./gradlew test --tests '*EventServiceTest'
./gradlew integrationTest --tests '*EventApiIntegrationTest'
```

Reports are in `build/reports/tests/test/index.html` and
`build/reports/tests/integrationTest/index.html`.

## Docker-free alternative

With MySQL **8.4** installed, `ops/test/run-native-integration.sh` starts a temporary server on a
random loopback port, generates disposable credentials, and removes only its own data directory.
MariaDB and a pre-existing local database are not compatible substitutes.

```sh
SCENARIO_MYSQLD=/path/to/mysql-8.4/bin/mysqld ops/test/run-native-integration.sh
```

The integration support verifies the server version, temporary directory and port before creating
a database. Never supply a shared DB URL or disable these checks.

## Release acceptance

Automated checks do not demonstrate SMTP/SMS delivery, deployed credentials, public health,
backup restoration or real-device behavior. Record those checks separately in staging before
production promotion. Keep release gates in their intended state. See `docs/onboarding.md`,
`docs/event-release-readiness.md` and `docs/r2-backups.md`.
