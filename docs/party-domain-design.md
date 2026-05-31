# Party Domain Design

## Discipline

- `School` is a reference entity for real schools.
- `AccountProfile.school` is the account holder's own school association.
- `CoreCrew.affiliatedSchool` is the crew's optional school affiliation.
- `CrewMembership` is the only source of truth for account-to-crew membership.
- `Party` is independent from reservations and may include accounts from any school or crew.
- `PartyMember` is the only source of truth for account-to-party membership.

## Independence Rules

- Account school and crew affiliated school both reference `schools.id`, but they are separate nullable foreign keys.
- An account joining a crew must not copy, infer, or overwrite either school field.
- An account may attend one school and belong to a crew affiliated with another school.
- A party may show member school and crew context, but party eligibility must be based on explicit party rules, not inferred school or crew assumptions.

## MVP Party Policy

- Parties use direct open join for the first implementation.
- Party capacity defaults to 10 but is configurable per party.
- `Party.version` is the optimistic locking aggregate for concurrent joins.
