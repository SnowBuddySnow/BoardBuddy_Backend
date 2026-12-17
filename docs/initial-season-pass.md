# Initial season pass on crew admission

Newly activated crew memberships receive `풀상주권`, an ALLOWANCE pass with unlimited nights
and zero per-night charge. The existing season rule applies: October 1 through March 31;
January–March use the previous October, and April–September target the upcoming season.
An allowance does not bypass reservation capacity, opening windows or approval rules.

Initialization runs within the membership creation transaction for crew search auto-join,
auto-joining crew invitations, school-verification completion, operator approval (including
bulk approval through join settings), developer admission, and crew creation/legacy approval.
Pending/rejected applications and anonymous guest reservations do not receive a member pass.
If assigning the pass fails, the membership transaction also rolls back.

This initializes newly created memberships only. Reading a legacy member with no pass does
not silently backfill one, and existing memberships are not rewritten on deployment. Replaying
an accepted invitation preserves the original membership and its pass. The initializer leaves
any explicit pass, including PAYG and finite allowances, untouched and does not create or
recalculate charges. Leaving and subsequently joining creates a distinct membership with its
own initial pass; historical passes remain tied to their original membership.

No new endpoint, Web fallback, schema change, manual migration or shared database operation
is needed. Existing pass summaries and editors display the saved pass. Deploy the complete
parent stack, verify the actual join-to-pass journey on staging, and use a separately approved
develop-to-main promotion. Rolling back this initializer leaves existing saved passes intact;
older admission code would again create members without an initial pass.
