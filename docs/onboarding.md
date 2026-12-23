# BoardBuddy service onboarding

This guide describes the checked-in application, not a claim about a live deployment.

## Service and ownership

BoardBuddy supports board-sports crews and their events. `BoardBuddy_Web` is a React 19/TypeScript
SPA hosted on Vercel. `BoardBuddy_Backend` is one Kotlin/Spring Boot application backed by MySQL
8.4. The repositories communicate only through HTTP under `/api`.

Backend packages use `ui` for controllers/DTOs, `application` for transactional workflows and
authorization, `domain` for entities/state, and `infrastructure` for persistence/provider adapters.
The web places screens in `src/pages`, reusable UI in `src/components`, HTTP clients in
`src/services`, and session/date/error helpers in `src/lib`.

| Domain | Responsibility | Important distinction |
| --- | --- | --- |
| account | OAuth, phone/school verification, profiles, account lifecycle | `KUSBF` is a legacy student-profile value, not an authorization grant |
| crew | Discovery, PIN applications, membership and manager assignments | Account school and crew affiliated school are independent |
| event | Host groups, visibility/admission, consent, payment tracking and Groupize | Host membership and event participation are separate |
| reservation | Date capacity, bookings, waitlist and cancellation | Implemented but blocked by the current release gate |
| notification | Global/crew/account audiences and read receipts | In-app feed and optional [Expo mobile push](mobile-push.md), off by default |

## Follow one request

1. Web `src/services/event.ts` calls `/api/events/{id}/join` through the shared Axios client.
2. Spring's JWT filter resolves the current account and rejects deleted/suspended accounts.
3. `event/ui/EventsController.kt` validates the request and creates the response DTO.
4. `event/application/EventService.kt` checks admission and locks the event before changing capacity.
5. Repositories persist the participation inside the transaction.
6. Required consent leads to `CONSENT_PENDING`; completion leads to `JOINED` or approval `PENDING`.
   A scheduled job expires unfinished applications. Payment is tracked by hosts; there is no PG
   charge or automatic refund integration in this workflow.

The current user API is `/api/events`; hosts use `/api/dashboard/events` and
`/api/dashboard/organizer-groups`. `EventController` is a legacy placeholder; `EventsController`
is the active controller. See the web's `docs/endpoint-migration.md` for other API areas.

## Current feature availability

- Season-house bookings are disabled in both server security and web operating-mode settings.
  They do not reopen automatically in winter.
- Mandatory crew school verification defaults off. Saved crew preferences are distinct from the
  effective setting. Phone verification is still required by the production profile.
- School-email verification additionally requires SMTP readiness and reviewed school-domain mappings.
- Attendance/no-show/strike entities are foundations, not a completed active HTTP workflow.
- Event dates are Korean wall-clock values (`Asia/Seoul`); use the shared web date helpers.
- Developer mocks are development-only and are not acceptance proof for real authorization or DB locks.

## Local environment and checks

Use JDK 25, Docker for disposable MySQL tests, Node.js 22.13+ and pinned pnpm 11.9.0.
Run `./gradlew test integrationTest` in the backend and `pnpm test`, `pnpm typecheck`, `pnpm lint`,
`pnpm build` in the web. See `TEST_GUIDE.md` for DB isolation and native MySQL alternatives.
Do not point automated tests at a shared database or source live environment secrets into fixtures.

For a local containerized backend, copy `.env.example` only if `.env` does not already exist,
then configure local-only credentials. Use `docker compose -f docker-compose.yml -f docker-compose.dev.yml`
for both configuration validation and startup. The development override initializes the schema only
on a new volume and disables external verification providers. Existing volumes still require Atlas.
Never remove a volume to resolve a schema mismatch on a shared environment.

## Release rules

Feature/fix work starts from `develop`. `develop` deploys to staging; `main` is production.
The web uses Vercel and selects its API explicitly. The backend uses immutable container images,
stable MySQL volumes and health/revision verification. Single-JVM replacement has startup downtime.

Atlas OSS exclusively owns `src/main/resources/db/schema`; Hibernate stays `ddl-auto=validate`.
Do not add DB views or numbered structural migrations. Preserve backup → reviewed dry-run → apply
→ convergence check → app validation. Destructive/data-transforming operations need a separate
reviewed release. See [ADR 0001](architecture-decisions/0001-atlas-without-database-views.md).

Monitoring and backup code being present does not prove activation. Check the dated rollout status
in [observability.md](observability.md) and the restore drill in [r2-backups.md](r2-backups.md).
