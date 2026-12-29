# Developer operations API

Routine support no longer needs SSH or database credentials. Human developers use their existing
access JWT. A dispatched agent uses a short-lived grant issued by an active developer. The developer
allowlist remains `boardbuddy.school-management.developer-account-ids`; platform administrator,
crew captain and crew manager roles do not confer this access.

## Authorization and dispatch

1. Sign in as an ACTIVE, allowlisted developer. Use that session for
   `POST /api/developer/agent-grants` with an agent name, explicit scopes, lifetime and reason.
2. Deliver the returned `data.token` to the dispatched agent through its secret store. Never put it
   in a task description, Project card, issue, log or checked-in environment. This credential is a
   bearer capability: possession represents delegation; the API does not attest which AI vendor or
   process is holding it. Keep it private and issue one grant per task.
3. The agent sends `Authorization: Bearer bbops_…` only to `/api/developer/operations/…`. It cannot
   sign in, refresh, issue another grant, act as a normal user, or use legacy admin APIs.
4. Inspect `GET /api/developer/operations/audits` and revoke with
   `POST /api/developer/agent-grants/{grantId}/revoke` when the task ends. Only the issuing developer
   can list or revoke that developer's grants. Any developer can inspect the operations audit.

Grants default to 60 minutes and allow 1–1440 minutes. A grant whose only scope is `MONITOR_READ` may
last up to 129600 minutes (90 days) so an unattended daily check can run; adding any other scope
restores the 1440-minute limit. Each developer may hold 20 unrevoked,
unexpired grants. Only a SHA-256 digest of the random 256-bit bearer secret is stored. Issuance returns
the secret once; listing never recovers it. Each request rechecks expiry, revocation, issuer ACTIVE
status and the current developer allowlist. Revocation takes a grant lock; it waits for an operation
already in progress, then subsequent operations fail. Removing an issuer from the configured
allowlist requires the normal configuration rollout and disables that issuer's grants afterward.

The scopes are explicit; read scopes do not imply write scopes, and write scopes do not imply reads:

| Scope | Operations |
| --- | --- |
| `USER_READ` | Bounded account search, membership and application status |
| `USER_WRITE` | Student conversion, application approval, platform-admin and crew role changes |
| `CREW_READ` | Bounded crew search, crew settings and active memberships |
| `CREW_WRITE` | Create a crew for a requester, rename/change join settings, review, affiliate school |
| `INVITATION_READ` | List up to 50 recent crew invitations without raw tokens |
| `INVITATION_WRITE` | Issue and revoke crew invitations |
| `AUDIT_READ` | Read operation evidence with cursor pagination |
| `MONITOR_READ` | Read the aggregate daily summary, without personal data |

Scopes cover all resources of that type, just as the issuing developer can access them. For example,
`USER_WRITE` includes platform-admin changes and captain transfers. Grant only the scopes required
for the dispatched task. A platform-admin change never changes the developer allowlist.

## Routes

All paths in this table start with `/api/developer/operations`. Successful responses use the normal
`ApiResponse` envelope and `Cache-Control: no-store`. Reads and changes append durable audit rows.
Unknown/missing authentication is 401; an authenticated nondeveloper or insufficient agent scope is
403. Invalid targets, reasons or domain state return 400; absent resources return 404. Existing
optimistic conflicts continue to return 409.

| Method | Path | Scope | Inputs |
| --- | --- | --- | --- |
| GET | `/users` | USER_READ | `query` (ID, code, name), `limit` 1–50, default 25 |
| GET | `/crews` | CREW_READ | `query` (name or exact code), zero-based `page`, `limit` 1–100 |
| GET | `/crews/{crewId}` | CREW_READ | Numeric ID |
| GET | `/crews/{crewId}/members` | CREW_READ | Active members, zero-based `page`, `limit` 1–100 |
| POST | `/crews` | CREW_WRITE | `requesterAccountId`, `expectedUserCode`, `name`, `reason` |
| PATCH | `/crews/{crewId}` | CREW_WRITE | `expectedCrewCode`, `reason`, one or more settings below |
| POST | `/crews/{crewId}/approval` | CREW_WRITE | `expectedCrewCode`, `decision` APPROVE/REJECT, `reason` |
| PUT | `/crews/{crewId}/school-affiliation` | CREW_WRITE | `expectedCrewCode`, `schoolId`, `reason` |
| PATCH | `/users/{accountId}/platform-admin` | USER_WRITE | `expectedUserCode`, `platformAdmin`, `reason` |
| PATCH | `/users/{accountId}/crews/{crewId}/role` | USER_WRITE | `expectedUserCode`, `role`, `reason` |
| PATCH | `/users/{accountId}/crews/{crewId}/crew-manager` | USER_WRITE | `expectedUserCode`, `crewManager`, `reason` |
| PATCH | `/users/{accountId}/student-profile` | USER_WRITE | `expectedUserCode`, `displayName`, `schoolId`, `studentNumber`, `reason` |
| PATCH | `/users/{accountId}/crew-applications/{applicationId}/approve` | USER_WRITE | `expectedUserCode`, `reason` |
| GET | `/crews/{crewId}/invitations` | INVITATION_READ | Up to 50 newest links |
| POST | `/crews/{crewId}/invitations` | INVITATION_WRITE | `expectedCrewCode`, `managerAccountId`, `hours` 1–168, `maxUses` 1–500, `reason` |
| POST | `/crews/{crewId}/invitations/{invitationId}/revoke` | INVITATION_WRITE | `expectedCrewCode`, `reason` |
| GET | `/audits` | AUDIT_READ | `beforeId` (exclusive), `limit` 1–100 |
| GET | `/daily-summary` | MONITOR_READ | `hours` 1–168, default 24 |

Every change requires a reason of 3–500 trimmed characters. User/crew changes also require a public
code matching the numeric target. Fetch the target first and inspect it. The code guards identity;
it is not a row-version precondition, so re-read settings before replacing them.

Crew settings support `name`, `inviteLinkAutoJoinEnabled`, `verifiedSchoolAutoJoinEnabled` and
`joinRequestsClosed`. Omitted settings are preserved. `inviteLinkAutoJoinEnabled` enables automatic
joining from both invitations and crew search. Existing pending applications are not bulk approved;
`joinRequestsClosed` blocks search applications while invitations remain usable.

Creating for a requester uses existing crew creation rules: active requester, no active crew,
no duplicate pending creation/name, and the requester becomes captain. Reviewing pending requests,
affiliation, student conversion and member changes reuse existing services. Direct captain demotion
is rejected; assigning another captain performs the existing transfer. Student conversion does not
fabricate verification. Application approval keeps the shared account lock and one-active-crew rule.

Invitations require an explicit active crew manager of record. Creation invokes the existing invitation
service with that manager ID, preserving crew approval, role, lifetime/use limits and the limit of 20
active links. Audit records attribute the action to the actual developer and agent grant as well as
recording the manager. A link becomes unavailable when its recorded manager loses active manager
access. A developer can revoke an old link even after that manager leaves. Listing does not recover
a raw token. After a network timeout on a create request, inspect the list/audit before retrying:
creation is not an idempotent replay endpoint and a lost bearer token cannot be recovered.

Audits contain developer ID, optional agent grant ID, operation, target, reason, timestamp and selected
before/after state. Successful reads are recorded without search text or result bodies. Student
numbers, personal display names, PINs, bearer secrets and their digests are omitted from automatic
snapshots. Do not enter secrets or personal data into the free-text reason. Changes and their audit
row commit in the same transaction; an audit failure rolls back the change. Failed/unauthorized HTTP
requests are not stored as successful operation audits. Audit/grant records have no deletion API;
retention/export should be an explicit follow-up before long-term high-volume use.

## Daily monitoring

`GET /daily-summary` returns the state an unattended check needs: upcoming bookings per season house, day
and crew, waiting counts, booking settings with who last changed them, crew sizes, pending
applications, crews awaiting approval, and developer and manager actions within `hours`. Times are
Korean time.

- `overCapacity` marks a day above the house limit. `unexplainedOverCapacity` ignores bookings a manager
  confirmed over the limit on purpose, so alert on that one.
- `waitingHouseFull` with `confirmed` below `dailyCapacity` can be legitimate in a shared house, because
  seats are guaranteed per crew.
- `changedInWindow` follows `updatedAt`, which a bulk schema or data operation also moves.
- `grantExpiresAt` lets the check warn before its own credential expires.

The response holds crew names and numeric account IDs, but no personal names, contact details, student
numbers or free-text reasons. Keep it that way: these grants live for months. Store the token in the
operating system's secret store, and revoke it when the check moves or stops. Host health, disk and backups
are outside this API, which cannot report on a server that is down.

## Examples

Use the `Developer Operations` Bruno folder. Set `accessToken` to the human developer session for
grant management. Set the secret `developerOperationsToken` to either that session or the dispatched
agent's scoped token for operations. Replace all example IDs and codes before sending.

```sh
# Human dispatch. Read DEVELOPER_ACCESS_TOKEN from your secret store.
curl --fail-with-body "$API_BASE/api/developer/agent-grants" \
  -H "Authorization: Bearer $DEVELOPER_ACCESS_TOKEN" -H 'Content-Type: application/json' \
  --data '{"agentName":"Crew support agent","scopes":["CREW_READ","INVITATION_READ","INVITATION_WRITE"],"expiresInMinutes":60,"reason":"Issue owner-requested crew links"}'

# Agent inspection. Read DEVELOPER_OPERATIONS_TOKEN from its secret store.
curl --fail-with-body "$API_BASE/api/developer/operations/crews?query=Example&limit=25" \
  -H "Authorization: Bearer $DEVELOPER_OPERATIONS_TOKEN"

# Explicit manager and target code, with the same 72-hour / 10-use limits as recent support work.
curl --fail-with-body "$API_BASE/api/developer/operations/crews/19/invitations" \
  -H "Authorization: Bearer $DEVELOPER_OPERATIONS_TOKEN" -H 'Content-Type: application/json' \
  --data '{"expectedCrewCode":"CR-REPLACE","managerAccountId":123,"hours":72,"maxUses":10,"reason":"Owner requested a three-day crew link"}'
```

## Inventory and release

The first set covers the direct-DB operations evidenced by the shared Project's KUSBF presidium
crew activation/rename/captain assignment/automatic joining, pending crew application approval,
and the Aerial/Semyung season invitation issuance. Existing member/crew admin services are reused.
Public school lookup (`GET /api/schools`), signup policy and the existing event/reservation APIs
remain their documented APIs. Agent grants do not implicitly unlock those routes. Infrastructure
backups, schema transitions and deployment operations remain governed by their existing runbooks;
there is no arbitrary SQL, token-minting/impersonation or shell-execution endpoint.

Atlas declaratively adds only `developer_agent_grants` and `developer_operation_audits` through
`src/main/resources/db/schema/90_developer_operations.sql`. No runtime schema mutation, database
views, numbered migrations, existing-data rewrite or deployment-order change is required. Preserve
ADR 0001's backup, dry run, apply and convergence checks and Hibernate `ddl-auto=validate`.

Feature PR targets `develop`. After maintainer merge, verify staging revision, issue a minimal
read-only grant with a real developer, test a bounded read, revoke it and confirm denial. Exercise
writes only against approved staging fixtures and confirm audit attribution. Production promotion
is a separate reviewed `develop` to `main` PR. Do not reuse staging credentials in production.
