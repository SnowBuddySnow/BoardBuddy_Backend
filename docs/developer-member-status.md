# Developer member status and crew approval

`GET /api/admin/users` keeps its existing developer allowlist authorization and adds
`crewApplications` to each user summary. The list contains submitted applications ordered by
creation time descending, then ID descending. Each entry provides `applicationId`, `crewId`,
`crewCode`, `crewName`, `status` (`PENDING`, `APPROVED`, `REJECTED`, `CANCELED`), nullable
`createdAt` / `processedAt`, and `crewJoinable` (crew active and crew creation approved).
`crewMemberships` continues to represent active memberships. An approved application is historical
and does not guarantee that the applicant still belongs to the crew. Other pending applications
remain pending when one is approved; they cannot be approved while the user has an active crew.

`PATCH /api/admin/users/{targetAccountId}/crew-applications/{applicationId}/approve`
accepts no request body and returns the updated user summary in the standard API envelope.
Only configured developer accounts can call it; platform admin or crew manager access alone is
insufficient. It approves an existing pending application belonging to the selected user, bypassing
crew-manager approval and school-verification conditions. It does not change university verification,
create an application, grant manager permissions, or approve creation of the crew itself.

The target must be active, the crew must be active and approved, and the target must have no active
crew membership. Account and application write locks serialize developer approvals with other
crew-join paths. A resolved application cannot be approved again. Successful approval creates an
ordinary active crew membership and records application status and processing time. No crew
membership is fabricated for the developer; `processedByMembership` is null, and the application
log records the developer, applicant, application, and crew IDs. This log is operational evidence,
not a durable transactional audit record.

The web displays pending requests, resolved history, account state and university-verification
state on desktop and mobile. An explicit confirmation explains the override before submitting.
The backend contract is additive; deploy it before or alongside the web change. No schema or
deployment configuration changes are required.

Validation: all 236 backend unit tests passed. On a disposable native MySQL 8.4 database,
the 4 developer member API/concurrency scenarios and 5 existing crew-auto-join scenarios passed.
Web: 334 tests passed under Node 22, production build and lint passed. Local Chrome with a
synthetic HTTP boundary verified the 390px mobile confirmation/approval flow and 1440px desktop
membership controls and application history. Default local Node 26 fails existing localStorage
tests; Node 22 avoids that runtime compatibility issue. This is local verification, not deployed
staging acceptance.
