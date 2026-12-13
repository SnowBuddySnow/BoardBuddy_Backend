# Crew captain transfer

`POST /api/crews/{crewId}/captain/transfer` accepts `{ "targetAccountId": 123 }`.
Only the current active captain of an active crew may transfer to another active account
with an active membership in the same crew. Platform/developer privileges alone do not
bypass this endpoint's captain requirement. Existing developer support tools remain separate.

The new captain receives manager access; the former captain becomes a crew manager.
Both changes and `CREW_CAPTAIN_TRANSFERRED` in the existing manager audit log commit together.
Account erasure and transfer share account row locks; transfers acquire accounts in sorted order
before the crew mutex. Crew-role writes share that crew mutex, and both memberships are
checked under row locks.
A repeated request from the former captain fails authorization; it cannot transfer again.
The operation does not change crew ownership of resources, reservations, passes or settlements.

Deploy the API before exposing the Web confirmation in the crew member detail sheet.
An older server rejects the dedicated route; the client does not fall back to manager promotion.
No schema changes or data migration are needed. Follow the existing develop staging verification
and separately approved develop-to-main promotion workflow.
