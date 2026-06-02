# Party Domain Design

## Discipline

- `School` is a reference entity for real schools.
- `AccountProfile.school` is the account holder's own school association.
- `CoreCrew.affiliatedSchool` is the crew's optional school affiliation.
- `CrewMembership` is the only source of truth for account-to-crew membership and manager role.
- Party events are independent from reservations and may include accounts from any school or crew.
- `PartyMember` is the only source of truth for account-to-party-event membership.

## Independence Rules

- Account school and crew affiliated school both reference `schools.id`, but they are separate nullable foreign keys.
- An account joining a crew must not copy, infer, or overwrite either school field.
- An account may attend one school and belong to a crew affiliated with another school.
- Party eligibility uses explicit party policy, account school profile, manager authorization, and restriction state. It does not infer eligibility from reservation or crew enrollment.

## Event Model

- `PartyEvent` is created by an active crew/school manager and starts in `DRAFT`.
- Opening an event creates the first `PartyGroup`; the manager is not automatically a participant.
- `PartyGroup` is a small group inside an event. More groups are created as needed.
- `PartyMember` joins exactly one active group per event and records the member's account school at join time.
- `PartyContact` stores the Kakao/phone contact channel for an event. Contact value is hidden until the account has joined, while managers may view it.

## Policy

- `PartyGlobalPolicy` is a singleton default policy.
- Event creation snapshots policy values into the event so later policy changes do not mutate existing events.
- Default policy values are:
  - `defaultGroupCapacity`: 10
  - `maxGroupCapacity`: 15
  - `maxMembersPerSchoolPerGroup`: 4
  - `maxJoinsPerDay`: 1
  - `maxJoinsPerSeason`: 3
  - `noShowRestrictionDays`: 14
  - `lateCancelCutoffHours`: 24
- `groupCapacity` may be adjusted per event within the configured global maximum.

## Abuse Control

- Joining requires an active account, an account profile with school, no active `PARTY_JOIN` restriction, and remaining day/season join allowance.
- Attendance starts as `EXPECTED` when a user joins.
- Manager-marked `NO_SHOW` creates a `Strike` and an active `Restriction` for the configured no-show period.
- Late and in-time cancellations are recorded in `AttendanceRecord`.
