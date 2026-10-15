# Infrastructure operations record

For work in this infrastructure directory, read `operations-ledger.md` before proposing or making
live infrastructure, credential, GitHub-policy, DNS, retention or recovery changes.

- Keep the ledger current for material actions performed on the owner's behalf. Record the actor,
  exact authorization, target/environment, before/after, verification, rollback, credential scopes
  and expiry references, and unresolved follow-up. Group read-only checks when appropriate.
- Distinguish prepared code, merged code, operator actions and verified live changes. Record failed
  or pending operations honestly; approval alone is not evidence of completion.
- Preserve history; append corrections and update current-state tables only with verified evidence.
- Never put credential values, private keys, OTPs, raw Terraform state/plan JSON or private account
  exports in the ledger or Git. Store only secret references and sanitized evidence.
- A ledger entry does not grant permission. Obtain separate approval for new access, applies,
  billing, DNS/firewall cutover and release-policy changes.
