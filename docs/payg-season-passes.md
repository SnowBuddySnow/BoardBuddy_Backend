# Crew-priced PAYG passes

A 방문형 이용권 is a crew-member pass with no prepaid night allowance. It remains subject to
its pass dates, house booking windows and capacity. A `PAYG` pass has `totalNights: null` and
is distinct from an `ALLOWANCE` pass with unlimited nights. Existing passes default to
`ALLOWANCE`; no memberships or existing pass allocations are converted.

## Crew price and assignment

Own-crew managers set `paygPerNightFeeKrw` through the existing version-checked
`PUT /api/season-houses/{houseId}/crews/{crewId}` settings route. It is independent of the guest
rate and legacy allowance-pass usage fees. Partner managers cannot edit or read the private
rate. Negative prices are rejected. Zero is supported and displayed explicitly as 0원.

Use `PUT /api/crews/{crewId}/season-stays/passes/{memberId}/payg` for one member, or
`PUT /api/crews/{crewId}/season-stays/passes/payg` with `memberIds` for up to 50 members.
The request contains `name`, `totalNights: null` and optional paired dates. A normal assignment
may explicitly set `passType: ALLOWANCE` to convert back; omitted types preserve an existing
type, so older name-only edits cannot silently turn PAYG into an unlimited prepaid pass.
The PAYG-specific paths make an older backend reject the write before mutating a pass.

## Settlement

At booking, record the current own-crew rate in the existing unique stay-charge row, including
zero-priced PAYG bookings. Duplicate active booking requests return the original booking/charge.
Changing the crew rate affects new bookings and does not recalculate stored charges. Existing
confirmation/waitlist, billable-charge, cancellation, waiver/refund and manager settlement rules
continue to apply. Changing pass type does not refund or delete previous bookings or charges.

Member summaries, management directories and own-crew matrix rows expose the pass type and
current rate. Shared-house partner rows continue to omit passes and private settlements.

## Rollout and rollback

Paired Web and Backend PRs follow the active guest stack (Web #193 / Backend #128); cleaning
and QR work remain held. Atlas owns the additional pass-type and crew-price columns and checks.
Keep backup → dry-run → apply → empty convergence plan → Hibernate validate. No views,
manual migrations, data transformations, default-price changes or shared database writes are
introduced by local verification.

Deploy the Backend/schema first and verify every serving Backend instance is updated before
exposing PAYG assignment in Web. An old Backend does not understand PAYG booking charges even
though its ORM tolerates additive columns; do not roll back to an older Backend once PAYG
passes exist. Keep the additive schema and the PAYG-aware Backend when rolling back Web;
retain read/settlement support for existing PAYG records if assignment needs to be disabled.
Production promotion remains a separately authorized develop → main PR after staging checks.
