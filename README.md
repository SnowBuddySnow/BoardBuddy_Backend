# BoardBuddy Backend

Kotlin/Spring Boot API for accounts, crews, event hosts, participation/consent, Groupize and in-app
notifications. Season-house reservations are implemented but disabled by the release gate.

Start with [the onboarding guide](docs/onboarding.md) and [the test guide](TEST_GUIDE.md).
Historical migration/design notes are not runtime contracts.

## Historical Migration Plan (completed foundation)

- Phase 0: repository bootstrap and top-level project files.
- Phase 1: normalized MySQL schema, Atlas declarative management, and JPA entity foundation for account management and reservations.
- Phase 2: account and reservation services with optimistic locking for reservation concurrency.
- Phase 3: API controllers and full lifecycle integration tests.
- Phase 4: production-oriented Docker and Compose infrastructure.

## Tech Stack

- JDK 25 toolchain, Kotlin 2.1 (JVM target 23)
- Spring Boot 4
- Spring Data JPA
- Atlas
- MySQL
- Gradle

## Local Development

```bash
./gradlew clean test integrationTest
```

For a fresh local container environment, create `.env` only if it does not already exist, configure
local-only values, and use the development override. This disables external verification providers
and initializes the desired SQL only when MySQL creates a new local volume:

```bash
test -e .env || cp .env.example .env
docker compose -f docker-compose.yml -f docker-compose.dev.yml config --quiet
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d --build
```

Atlas schema changes are intentionally not applied during application startup. Hibernate validates
the result and refuses to start when an Atlas apply was missed or incomplete. Reconcile the database
first, review the proposed SQL, and then start the backend. Existing local volumes must use Atlas;
never delete a shared volume to repair a mismatch. The Compose database is intentionally not
published on host port 3306, so do not assume `localhost:3306` reaches this container. Configure a
deliberately reachable local target and follow [the schema workflow](docs/database-schema.md).

## API documentation with Bruno

Open [BoardBuddyAPI](BoardBuddyAPI) as a collection in [Bruno](https://www.usebruno.com/).
Select **Local** and send **Health Check** from the **Health** folder. The default base URL is
`http://localhost:8080`. Edit `baseUrl` if your local backend uses a different port.

For protected requests, set the `accessToken` secret in Bruno. If you need a session, use
the **Authentication** folder with your configured OAuth provider. Save the returned
`data.accessToken` and `data.refreshToken` in the corresponding Bruno secrets. **Refresh
session** and **Log out** use the refresh token.

Each request's **Docs** tab describes its inputs, authentication and expected success status.
Replace the example IDs and payload values with local test data before sending. Send requests
individually because some create, update or delete records or send notifications. When a route
changes, update its Bruno request alongside the [HTTP route contract](docs/contracts/http-routes.json).

Developer-only support and dispatched agent access are documented in
[Developer operations API](docs/developer-operations-api.md), with runnable requests in the
Bruno **Developer Operations** folder.

## Database Schema Workflow

The SQL files in `src/main/resources/db/schema` are the complete desired MySQL state. Edit those
files directly and commit their Git diff; do not create versioned migration files. Atlas compares
the directory with the target database and applies the declarative plan. `allow_destructive`
defaults to `true`, and a deploy guard lets additive changes through while every drop, modification
or rename must be listed in a reviewed file in [db/destructive-approvals](db/destructive-approvals/README.md).
The desired state intentionally contains no database views, so the workflow uses Atlas Open Source
without an Atlas Cloud login or token.

See [docs/database-schema.md](docs/database-schema.md) for domain ownership, STG/PROD commands,
destructive-change handling, and manual data-migration rules.
The no-views ownership decision is recorded in
[ADR 0001](docs/architecture-decisions/0001-atlas-without-database-views.md).

Operational handoff and release readiness:

- [DigitalOcean Terraform adoption](infra/digitalocean/README.md)
- [Historical OCI handoff and CI/CD plan](docs/infrastructure-handoff-and-oci-cicd-plan.md)
- [API and critical-journey audit (2026-08-25)](docs/api-audit-2026-08-25.md)

## Hosted web origins

When Vercel calls the API directly, configure the backend with the exact frontend origins as a
comma-separated value. Do not use `*` with credentialed requests.

```dotenv
# staging
CORS_ALLOWED_ORIGINS=https://stg.boardbuddy.kr
FRONTEND_BASE_URL=https://stg.boardbuddy.kr

# production
CORS_ALLOWED_ORIGINS=https://boardbuddy.kr,https://www.boardbuddy.kr
FRONTEND_BASE_URL=https://boardbuddy.kr
```

Feature-preview origins should be added deliberately or tested through the persistent staging
domain; the API does not trust every `*.vercel.app` deployment by default.

Required runtime configuration is documented in `.env.example`. Production startup rejects missing or placeholder JWT/OAuth settings.

The legacy server used H2/PostgreSQL and Redis/Redisson. The migrated backend targets MySQL with an Atlas-managed declarative SQL schema and database-level optimistic locking instead of Redis-based reservation locks.
