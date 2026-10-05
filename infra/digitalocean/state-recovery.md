# Terraform state recovery

## Verified staging recovery point

On 2026-10-01, state serial `2` for imported Droplet `580147022` was validated, encrypted using the
existing BoardBuddy backup public recipient, uploaded to the private R2 database-backup bucket,
downloaded and decrypted as a stream. The decrypted SHA-256 matched the original snapshot.

| Property | Value |
| --- | --- |
| Bucket | `boardbuddy-db-backup` |
| Object | `boardbuddy/infrastructure/staging/terraform/boardbuddy-staging-20261001T124653Z-a1f26e5bacef9a01.tfstate.age` |
| Encrypted bytes | `3923` |
| Encrypted SHA-256 | `a1f26e5bacef9a01eaf2b24f3f8bdfbaa1d139e6fdf8f39fa51f42c5125ed341` |
| Decrypted state SHA-256 | `1fa8aae135815d12f0dd7b042e2014b29ee33d8e7dd6affe6d46e0b30bfa2b0c` |

The upload used the production host's existing bucket-scoped credential. Only encrypted bytes were
sent to that host, and its temporary ciphertext file was removed after upload verification. The
matching private `age` identity stays on the operator machine at
`~/.config/boardbuddy/prod-backup-age-key.txt`; ensure a second recovery copy is stored off-device in
the approved secret store. That second copy has not been verified. Neither the private identity nor
backup-bucket credentials belong on staging or in this repo.

## Verified production recovery point

On 2026-10-06 (operator date; the object timestamp is UTC), the first imported production state was
encrypted to the same public recipient and archived to a new object without overwriting another
recovery point. Remote size and SHA-256 matched. An operator-side download was decrypted as a
stream; its checksum, serial `1`, lineage `7be52e3e-a532-bdc2-15f1-cdd433bb8e5c`, and sole managed
Droplet `596061416` matched the imported state. No live-state restore was performed.

| Property | Value |
| --- | --- |
| Bucket | `boardbuddy-db-backup` |
| Object | `boardbuddy/infrastructure/production/terraform/boardbuddy-production-20261005T163439Z-7728ec2abe8793ec.tfstate.age` |
| Encrypted bytes | `2730` |
| Encrypted SHA-256 | `7728ec2abe8793ec4f43b319ff11d44bdfc3590baba2086a85083bfa184bf322` |
| Decrypted state SHA-256 | `edce0baeffeda2be9ec62a42ed7b45cdf66a3d17d168ed138053abed974598be` |

Only ciphertext was sent through the production host, using its existing backup-bucket credential.
Its temporary ciphertext and empty working directory were removed after successful verification;
the local and R2 recovery copies remain. No private identity or new Terraform state credential was
copied to the host. The limitations of the same-account archive and unverified second private-key
recovery copy still apply.

## Create the next recovery point

From an initialized Terraform directory, with state credentials already loaded securely:

```bash
recipient="$(age-keygen -y /path/to/operator-backup-age-identity)"
# Use 580147022 for staging or 596061416 for production, matching the initialized backend.
bash scripts/backup-state.sh /path/to/private-backup-directory 596061416 "$recipient"
```

Upload the resulting `.age` archive with an operator's existing bucket-scoped R2 configuration to a
new key under `boardbuddy/infrastructure/<environment>/terraform/`. Never overwrite an earlier
recovery point. Verify remote ciphertext size and SHA-256, then download and decrypt it on the operator
machine to confirm its state identity and checksum. Record that object key and verification before
any apply, import, state move or other state-changing maintenance.

## Restore procedure

1. Stop other state-changing operations and preserve the current remote state if it is readable.
2. Download the selected encrypted recovery point and check its encrypted size and SHA-256.
3. Decrypt with the operator identity into a private temporary directory (`umask 077`). Verify the
   decrypted checksum, lineage, serial and imported Droplet ID before using it.
4. Initialize the intended environment's backend and compare its state lineage and serial with the
   snapshot. A recovery point can be older than the live infrastructure. Do not force-push it over a
   newer state without a separately reviewed recovery decision.
5. Restore with `terraform state push` only after that review, then run a locked plan. Review any
   difference against the live Droplet inventory before considering an apply.

The drill above verified object recovery and decryption; it did not overwrite the active backend.

## Retention boundary

The live state and archive are in separate private buckets in the same Cloudflare account. The
archive protects against a lost laptop or accidental live-state overwrite, but is not an independent
provider/account recovery copy. On 2026-10-06 the approved enabled bucket-lock rule
`protect-infrastructure-state-14d` was reverified with prefix `boardbuddy/infrastructure/` and
14-day retention. The separate `protect-production-backups-14d` rule remains scoped to
`boardbuddy/production/mysql/`. The infrastructure rule does not cover objects after its retention
window or protect against loss of this Cloudflare account.
Never lock the live Terraform state key or its `.tflock` key: Terraform must be able to update/delete
them. No archive expiration is configured by this change.
