# Event Event Refactor Goal

## Goal

Refactor Event into a manager-organized cross-school event/group system with global policy, no-show/abuse controls, and privacy-safe contact disclosure.

## Context

- Current Event feature is user-hosted, but product direction changed.
- Event should mean a manager-organized cross-school event where users are assigned into small groups.
- Managers organize, open, and cancel events but do not necessarily join.
- Users join groups as participants.
- Events are intended to mix users from different schools.
- In-app chat is not ready, so contact disclosure should prefer Kakao Open Chat and protect privacy.
- Preserve Account, Crew, School independence.
- `AccountProfile.school_id` is the user's claimed school.
- Event must remain independent from Reservation, but trust/no-show policy may later apply to both.

## Core Model

- `Event`: manager-created event/session.
- `EventGroup`: small group inside an event.
- `EventMember`: user participation in a group/event.
- `EventGlobalPolicy`: global/default policy for event events.
- `EventContact`: privacy-protected contact info for joined members.
- `Attendance`, `Strike`, `Restriction`: trust and enforcement foundation.

## Policy Rules

- Keep one global/default Event policy.
- Managers should only configure a few event settings.
- Per-event configurable setting for MVP: group capacity.
- Do not add configurable max joins per event.
- Enforce one active membership per event as an invariant.
- Enforce max members from same school per group, for example `4`.
- Enforce max joins per day and max joins per season from global policy.
- Require `AccountProfile.school_id` before joining cross-school events.
- User cannot join event participation if actively restricted.

## Global Policy Fields

- `default_group_capacity`
- `max_group_capacity`
- `max_members_per_school_per_group`
- `max_joins_per_day`
- `max_joins_per_season`
- `no_show_restriction_days`
- `late_cancel_cutoff_hours`

## Event Snapshot Fields

- `group_capacity`
- `max_members_per_school_per_group`
- `max_joins_per_day`
- `max_joins_per_season`
- `no_show_restriction_days`
- `late_cancel_cutoff_hours`

## Tasks

1. Audit current DDD Event, Account, Crew, School, Reservation structure and tests.
2. Write or update design docs for the new `Event` / `EventGroup` model and policy discipline.
3. Update the declarative event schema for:
   - `event_global_policy`
   - `event_events`
   - `event_groups`
   - adjusted `event_members` event/group membership
   - `event_contacts` if contact data is stored separately
   - `attendance_records`
   - `strikes`
   - `restrictions`
   - `manager_action_logs` if needed now
4. Update JPA/domain model:
   - remove user-host semantics from Event
   - introduce `Event` and `EventGroup`
   - organizer/manager is not automatically a member
   - `EventMember` belongs to event and group
   - enforce one active membership per event/account
5. Add global event policy service:
   - create default policy if missing
   - read current global policy
   - validate event group capacity against `max_group_capacity`
   - snapshot policy values into events when opened/created
6. Add manager authorization:
   - only school/crew managers or allowed managers can create/open/cancel events
   - keep authorization simple but explicit
   - audit manager actions where appropriate
7. Implement event lifecycle:
   - create event
   - open event
   - list open events
   - get event detail
   - cancel event
   - complete event
8. Implement user join/leave:
   - authenticated account only
   - account must have profile `school_id`
   - account must not be restricted
   - account cannot have another active membership in same event
   - enforce max joins per day
   - enforce max joins per season
   - assign user to an open group with capacity
   - enforce max members per school per group
   - auto-create group if allowed for MVP, or use manager-created groups if easier
9. Implement contact disclosure:
   - prefer Kakao Open Chat
   - store contact securely, encrypted if project has a suitable encryption/config pattern
   - actual contact value visible only to joined active members and managers
   - public event/detail responses expose only contact type/availability, not value
10. Implement no-show/abuse foundation:
    - attendance records for event/group participation
    - manager can mark attended/no-show/excused
    - system creates strikes for no-show
    - restrictions created from strike thresholds using global policy
    - managers can revoke/excuse restrictions/strikes if included in MVP
11. Add REST APIs:
    - manager event create/open/cancel/complete
    - user event list/detail/join/leave
    - joined-member contact lookup
    - attendance/no-show marking
    - policy read/update if appropriate
12. Add tests:
    - manager creates event but is not auto-member
    - non-manager cannot create/open/cancel
    - user with no school profile cannot join
    - one active membership per event
    - group capacity enforced
    - max same-school members per group enforced
    - max joins per day/season enforced
    - contact hidden before join and visible after join
    - no-show creates strike/restriction
    - restricted user cannot join
    - concurrent joins do not oversell group capacity or same-school cap
13. Preserve existing Account and Reservation behavior.
14. Verify:
    - full `./gradlew clean test`
    - `./gradlew bootJar`
    - `docker compose config`
    - Docker build if runtime files change
    - search for stale host/user-host semantics
    - search for accidental Event/Reservation coupling
15. Commit in clean logical commits and finish with clean git status.
