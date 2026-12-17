# Season guest self-booking rollout

Paired implementation: Backend #128 / Web #193. Removal tracking: #130.
Cleaning draw (#126 / Web #190) is held for redesign and must not be included in this rollout.

The `season-guest-self-booking` RELEASE flag separates deployment from launch. It defaults OFF
in production/local/ci and ON in staging when no stored override exists. A stored row wins.
OFF preserves authenticated member proxy booking/redemption and blocks the anonymous season
verification/session APIs. EVENT invitations keep their existing flow. ON rejects ordinary
member proxy booking and enables the verified guest flow; operator management stays available.
Already-created bookings remain in the existing reservation/charge/approval system in both modes.

## Staging verification

1. Review and merge the active stack in order (Backend #124 → #125 → #128,
   Web #185 → #186 → #187 → #188 → #189 → #193), retargeting the next layer to develop.
2. Deploy Backend with its matching Atlas schema first. Preserve backup → dry-run → apply →
   empty convergence plan → Hibernate validate → revision/health verification. No views,
   manual migrations, or data transformation are introduced by the review fixes.
3. Explicitly rehearse flag OFF: old Web/member APIs can redeem an unused SEASON invitation
   and book a verified guest; new anonymous season APIs return 404. EVENT links still work.
4. Deploy the paired Web revision. Rehearse ON: a guest without an account uses real SMS OTP,
   selects dates, consents to the stay policy, and sees confirmed/waiting/approval receipts.
   Verify sponsor fees, capacity, duplicates, cross-invitation queue identity, reauthentication,
   and expiry between dates. No invitation-wide night cap is imposed (maintainer decision).
5. Rehearse OFF rollback and restore ON. Web #193 hides guest cards and gates both
   guest routes while OFF. To offer proxy booking again, restore the previous Web revision
   and confirm the legacy flow against the flag-OFF Backend. Switching OFF alone cannot
   restore the removed picker. Check operator effective values and audit logs.
   Existing browser state/public flags use availability-oriented caches; rollback propagation
   is not instantaneous. Follow docs/feature-flags.md for cache/failure semantics.

## Production

Only after staging acceptance, promote develop → main using the normal production workflow.
Deploy Backend dark with the flag OFF and verify the old client path. Follow the documented
RELEASE dark-deploy window in docs/feature-flags.md, then deploy paired Web and enable the flag
with a recorded operator reason. Verify the effective value and guest journey after propagation.
Do not enable while old Backend instances still serve traffic. Supported old Web clients lose
ordinary proxy booking while ON; communicate the new invitation flow and reload requirement.

For rollback, turn OFF through the existing operator controls, verify the effective value,
and restore the previous Web revision if proxy booking UI is needed. Keep the additive guest
schema and existing records; do not roll back schema or delete bookings. OFF only gates new
self-service requests; operators can still manage existing bookings. Never revert to a Backend
image whose ORM/schema contract is incompatible with the applied schema.

Local automated checks do not establish real SMS delivery, staging acceptance or production
verification. No merge, deployment, or flag activation is performed as part of PR review.
