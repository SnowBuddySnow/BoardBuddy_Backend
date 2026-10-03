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

## Create the next recovery point

From an initialized Terraform directory, with state credentials already loaded securely:

```bash
recipient="$(age-keygen -y /path/to/operator-backup-age-identity)"
bash scripts/backup-state.sh /path/to/private-backup-directory 580147022 "$recipient"
```

Upload the resulting `.age` archive with an operator's existing bucket-scoped R2 configuration to a
new key under `boardbuddy/infrastructure/staging/terraform/`. Never overwrite an earlier recovery
point. Verify remote ciphertext size and SHA-256, then download and decrypt it on the operator
machine to confirm its state identity and checksum. Record that object key and verification before
any apply, import, state move or other state-changing maintenance.

## Restore procedure

1. Stop other state-changing operations and preserve the current remote state if it is readable.
2. Download the selected encrypted recovery point and check its encrypted size and SHA-256.
3. Decrypt with the operator identity into a private temporary directory (`umask 077`). Verify the
   decrypted checksum, lineage, serial and imported Droplet ID before using it.
4. Initialize the intended staging backend and compare its state lineage and serial with the
   snapshot. A recovery point can be older than the live infrastructure. Do not force-push it over a
   newer state without a separately reviewed recovery decision.
5. Restore with `terraform state push` only after that review, then run a locked plan. Review any
   difference against the live Droplet inventory before considering an apply.

The drill above verified object recovery and decryption; it did not overwrite the active backend.

## Retention boundary

The live state and archive are in separate private buckets in the same Cloudflare account. The
archive protects against a lost laptop or accidental live-state overwrite, but is not an independent
provider/account recovery copy. On 2026-10-01 the approved enabled bucket-lock rule
`protect-infrastructure-state-14d` was verified with prefix `boardbuddy/infrastructure/` and
14-day retention. The separate `protect-production-backups-14d` rule remains scoped to
`boardbuddy/production/mysql/`. The infrastructure rule does not cover objects after its retention
window or protect against loss of this Cloudflare account.
Never lock the live Terraform state key or its `.tflock` key: Terraform must be able to update/delete
them. No archive expiration is configured by this change.
