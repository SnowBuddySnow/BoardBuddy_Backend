---
name: backend-integration-tests
description: Add or review BoardBuddy backend tests and their GitHub Actions jobs while preserving MySQL reuse, test isolation, and coverage as the suite grows.
---

# Maintain backend integration tests

Read [TEST_GUIDE.md](../../TEST_GUIDE.md) for commands and runner requirements.

## Use the shared MySQL fixture

- Put isolated logic in `src/test`. Use the MySQL-backed suite in `src/integrationTest` when the scenario needs real SQL, transactions, constraints, concurrency, or persistence through an API.
- In a MySQL-backed Spring test, keep one `IntegrationMySql` fixture in the class's companion object and call its `register` method from `@DynamicPropertySource`. The fixture initializes Atlas SQL once per class in a private database and registers a database-scoped application account.
- Keep the disposable MySQL container for the life of the Gradle worker. Avoid class- or method-level container startup, teardown, and database drops. Spring may still have a cached context using that database. Reset only the scenario's data between methods and reserve forced Spring context restarts for tests that genuinely need a new context.
- Preserve the native runner's temporary-directory, version, and loopback-port checks. Use disposable databases and credentials for both execution modes.

## Keep CI fast and complete

- CI runs the `account`, `event`, `reservation`, and `other` groups in parallel on separate runners, with one Gradle worker per group. Assign each integration test to exactly one group. Keep the browser suite separate and single-worker because its preview uses a fixed port.
- Run a focused check while editing, for example `./gradlew integrationTest --tests '*EventApiIntegrationTest'`. When changing test grouping or infrastructure, check that the shard reports cover the suite once and that the combined JaCoCo gate still uses the existing thresholds and tested application classes.
- If the suite approaches five minutes, measure from the first test group starting through the combined coverage job finishing. Check container starts and Spring context initialization before changing parallelism. Rebalance the slowest group across runners when useful and keep one MySQL start per Docker worker that needs it.
- Keep `Backend Validation` as the combined gate. Reuse results only from a successful `develop` or `main` push whose GitHub-recorded tree matches the checkout. Feature PRs and runs without eligible evidence execute the full checks. Coverage aggregation consumes the group results without rerunning the tests.
