# Role and permission audit — 2026-09-07

Scope: static review of backend `c335d87` and sibling BoardBuddy_Web `b2c5a36`, including role transitions, operations context, organizer groups/invitations, event authorization, reservations, crew administration, notifications, and web navigation. No production database inspection or runtime reproduction was performed. No application, schema, or production data changes were made.

## Resolution status

The captain-inheritance defects and the related operations-context mismatch were fixed after this audit. Active captains now inherit crew-manager and event-manager access from their role without requiring legacy flags or assignment rows. Group creation, event creation through an owned group, invitation eligibility, direct-add candidate search, access DTOs, and web creation controls use the effective permissions. A regression integration test covers a captain with neither stored flag nor assignment. The platform-admin creation-policy question remains a product decision because an admin-created group still needs a representative crew.

## Findings

### P1 — Captains do not inherit event-manager access, contrary to the UI contract

`CrewPermissionService.permissionsFor` (lines 127–139) gives captains crew-management permissions but requires a separate `crew_event_manager_assignments` row for group/event creation. `OrganizerGroupService.requireActiveEventManagerCrew` (lines 438–449) independently requires that row. Crew approval creates a captain with general manager access but no event-manager assignment (`CrewAdminService.review`). Developer captain promotion also creates no assignment (`UserAdminService.updateCrewRole`). This affects newly created/promoted captains as well as any migrated captain missing the assignment.

The web explicitly says captains hold both roles by default (`RoleGuide.tsx:119`, `CrewPermissions.tsx:118`), but disables their event-manager toggle (`CrewPermissions.tsx:48,137`). A captain can therefore neither create a group nor repair their missing assignment through this screen. Backend self-assignment is possible, but that does not satisfy the advertised inheritance rule.

Related affected paths: direct group invitations and acceptance, developer direct-add, candidate search, and default strict invitation links all require explicit assignments. Candidate search embeds this policy directly in `CrewMembershipRepository.searchEligibleOrganizerCandidates`; fixing only group creation would leave these paths inconsistent. Event creation still requires an eligible owner/manager membership in the specific organizer group; captain status should not grant control over unrelated groups.

### P1 — Captain promotion can remove general management access

`CrewMembership.hasManagerAccess` (line 74) recognizes `managerAccess` or `CREW_MANAGER`, but omits `CREW_CAPTAIN`. `UserAdminService.updateCrewRole` changes the role to captain without setting the flag. Promoting an ordinary member with `managerAccess=false` therefore creates a captain without general manager access. `CrewService.demote` (lines 259–261) can also clear a captain's flag while retaining the captain role.

Affected consumers include reservation management, managed-crew discovery, crew application management and usage statistics, manager notifications, and organizer-group certification. Operations context still advertises captain-specific controls while omitting reservation management. This is not solely a missing historical-data backfill: current application paths can recreate it. The captain-demotion inconsistency was already documented in `docs/api-audit-2026-08-25.md` as L-4 and remains present.

### P2 — Operations context reports powers that group enforcement rejects

`CrewPermissionService.permissionsFor` (lines 142–151) grants group-management/event permissions based solely on stored organizer-group membership. `OrganizerGroupService.hasCertifiedRole` (lines 415–435) additionally requires an active matching crew and eligibility as a representative. An ordinary member whose event-manager assignment is revoked can retain advertised write permissions while all corresponding writes fail. Inactive or mismatched crews cause the same mismatch.

Conversely, assignment alone advertises event creation even before the account has a qualifying organizer-group membership. Distinguish permission to start the group/event setup flow from permission to create an event in a specific group.

### P2 — Web management controls use broad or simulated roles

`App.tsx:382` defines management access as any operations permission and passes that as event-creation access (`App.tsx:682`). Reservation-only managers and group viewers can therefore see creation controls. `DashboardGroups.tsx:132` exposes group creation without checking `EVENT_GROUPS_CREATE`.

`DashboardGroupDetail.tsx:56–57` determines read-only behavior from `localStorage.dev_role_override`, not authenticated group membership. Normal server-mode viewers therefore see member-management controls. `DashboardGroups.tsx:81–88` defaults displayed group roles to manager. `Home.tsx:92–94` treats membership in any group as creation permission, including viewer membership. Backend checks still apply; these are misleading controls and rejected actions, not evidence of a backend write bypass.

### P2 — Platform-admin creation behavior contradicts advertised permissions

Operations context returns every permission for platform admins. However, organizer-group creation still requires active crew membership plus assignment, and `EventService.canCreateEvent` delegates to certified group membership without an admin bypass. Event edit/delete helpers do have the bypass. An admin without those memberships sees creation permission but receives a denial. Define the intended admin creation policy, including which crew represents an admin-created group, and align context/UI with it.

### P2 — Role changes leave operations navigation stale

The operations-context effect in `App.tsx:371–398` refreshes on authentication/readiness or `managementRefreshKey`. The only increment is invite-link acceptance (`App.tsx:634`). Crew permission mutations update the local member list without invalidating the operations context. An already signed-in user may retain stale menus after access changes until context reloads. Backend enforcement limits revoked access, but newly granted access may remain hidden.

## Why this escaped coverage

`EventPermissionIntegrationTest.inviteLinkAppliesItsOwnCrewLeaderEligibilityPolicy` creates a captain without an assignment and then explicitly inserts the assignment before asserting captain creation permissions (lines 1074–1082). This tests an assigned captain, not the default captain role. The existing captain-grant test checks delegation to another member rather than inheritance.

## Recommended remediation and validation

1. Make active captain inheritance explicit in a shared policy: general crew management and event-manager eligibility. Preserve explicit assignments for ordinary members and the distinction between general managers and event managers. Require a qualifying group role for group-specific writes.
2. Apply the same policy to context, role DTOs, creation, candidate search, invitations, certification, and role transitions. Preserve intentional invitation-policy differences for non-captain crew managers.
3. Return effective per-group capabilities and use them in web controls. Remove development overrides from real permission decisions; invalidate cached context after role changes.
4. Test captains with no assignment and a false manager flag; crew approval; member-to-captain transfer; captain demotion/revocation behavior; ordinary manager vs assigned member; group owner/manager/viewer; revoked assignment; inactive/left/mismatched crew; and platform admins without group memberships. Exercise actual API outcomes together with context/DTO assertions, including denials for unrelated groups.
5. Before any data repair, inspect deployed revisions and read-only counts of active captains missing assignments or manager flags. Historical migration causality and affected-account counts are not established by this code review. A shared effective-role fix should not require bulk assignment backfills; any semantic production-data transformation needs separate release approval under AGENTS.md.

The reported symptom is explained by current code, independently of Atlas schema deployment. An attribution to a particular migration requires deployed revision and data evidence.
