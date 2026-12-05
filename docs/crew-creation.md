# Crew creation after beta

An active account without an active crew can create a crew through
`POST /api/admin/crews`. Developer access is not required. The response is
`201 Created` with the crew in `ACTIVE` / `APPROVED` state.

Creation and the creator's active `CREW_CAPTAIN` membership commit in one transaction.
The account lock is shared with membership joining to serialize concurrent attempts.
The generated PIN is hashed, management access is enabled, and the crew starts
without a school affiliation or an active season house. The creator can immediately
use crew settings, member invitations, and captain tools with their existing session.

School affiliation still requires a separate developer action. Member joining and
invitation approval policies are unchanged.

This phase retains the approval columns, constraints, and legacy review endpoints.
Existing beta-era pending requests still appear in the legacy review journey and
prevent a second request by the same account. No historical rows are automatically
approved or transformed. After functional and staging verification, prepare a
separate PR to assess and remove obsolete database fields and related application
code. Apply the repository's Atlas and release rules to that follow-up.

Backend issue: https://github.com/SnowBuddySnow/BoardBuddy_Backend/issues/92

Web issue: https://github.com/SnowBuddySnow/BoardBuddy_Web/issues/105
