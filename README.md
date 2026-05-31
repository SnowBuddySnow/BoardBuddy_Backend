# BoardBuddy Backend

Spring Boot backend migrated from the legacy `BoardBuddies/server` project.

## Migration Plan

- Phase 0: repository bootstrap and top-level project files.
- Phase 1: normalized MySQL schema, Flyway migrations, and JPA entity foundation for account management and reservations.
- Phase 2: account and reservation services with optimistic locking for reservation concurrency.
- Phase 3: API controllers and full lifecycle integration tests.
- Phase 4: production-oriented Docker and Compose infrastructure.

## Tech Stack

- Java 17
- Spring Boot 3.4
- Spring Data JPA
- Flyway
- MySQL
- Gradle

## Local Development

```bash
./gradlew test
```

Copy `.env.example` to `.env` for Docker Compose based local runs, then replace placeholder OAuth/JWT values:

```bash
docker compose config
docker compose up --build
```

Required runtime configuration is documented in `.env.example`. Production startup rejects missing or placeholder JWT/OAuth settings.

The legacy server used H2/PostgreSQL and Redis/Redisson. The migrated backend targets MySQL with Flyway-managed schema and database-level optimistic locking instead of Redis-based reservation locks.
