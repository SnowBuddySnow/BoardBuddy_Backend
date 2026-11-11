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

Copy `.env.example` to `.env` for Docker Compose based local runs, then replace placeholder OAuth/JWT values:

```bash
docker compose config
docker compose up -d boardbuddy-mysql
```

Atlas schema changes are intentionally not applied during application startup. Hibernate validates
the result and refuses to start when an Atlas apply was missed or incomplete. Reconcile the database
first, review the proposed SQL, and then start the backend:

```bash
export ATLAS_DB_URL='mysql://boardbuddy:<url-encoded-password>@localhost:3306/boardbuddy'
atlas schema validate --env local
atlas schema apply --env local --dry-run
atlas schema apply --env local
docker compose up -d --build boardbuddy-backend
```

## Database Schema Workflow

The SQL files in `src/main/resources/db/schema` are the complete desired MySQL state. Edit those
files directly and commit their Git diff; do not create versioned migration files. Atlas compares
the directory with the target database and applies the reviewed declarative plan. The default
policy omits destructive changes unless `--var allow_destructive=true` is supplied explicitly.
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
