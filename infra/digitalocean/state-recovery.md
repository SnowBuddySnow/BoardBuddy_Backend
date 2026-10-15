# Terraform state recovery

See the [operations ledger](operations-ledger.md#credential-and-sensitive-file-register--references-only)
for credential deadlines, exact sensitive-file references and the full action history. A 2026-10-08
read-only check confirmed three older plaintext staging-state snapshots still exist locally, with
file mode `0600` inside a `0700` directory. The newer encrypted helper did not retroactively remove
them. Verify encrypted recovery and obtain targeted cleanup approval; never broadly delete the
operator credential/backup directories. No cleanup was performed during this record-keeping review.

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

### Off-device private identity verification (pending)

The operator identity's permissions and public recipient were rechecked on 2026-10-08. The recipient is
`age1ku7q97spvrdha3nauu2j67e8j850r0crmvy8u6acrvjx5vvg55qqr9d0ar`. A second copy remains unverified;
choose an approved password-manager vault or encrypted removable device before copying the private
identity. Do not upload it to GitHub, either Droplet, the state/archive bucket, or a chat message.
Copy the existing identity; generating another identity does not recover archives encrypted to this one.

1. Store the existing private identity in the chosen off-device secret store using its secure file or
   secret facility. Confirm who can access it and how it can be recovered without this laptop.
2. Retrieve that stored copy into a fresh private temporary directory with restrictive permissions.
   Do not use the original laptop key for the verification or print either private identity.
3. Run `age-keygen -y /path/to/retrieved-identity` and compare the public recipient above.
4. Use the retrieved identity to decrypt a downloaded current production state recovery point as
   a stream. Check its recorded exact/canonical checksum, serial, lineage and Droplet ID as described
   below. Never push that state to the live backend as part of this drill.
5. Remove the temporary retrieved identity and any temporary plaintext after successful verification;
   retain the off-device copy and record the vault/item or device reference, date and recovery-test
   result without recording the private key itself.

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

### Post-apply production recovery point (current)

The approved tags-only apply on 2026-10-06 produced state serial `2`, retaining lineage
`7be52e3e-a532-bdc2-15f1-cdd433bb8e5c` and sole managed Droplet `596061416`. Its new encrypted
archive was uploaded without overwriting serial `1`, then downloaded and decrypted. Exact bytes,
identity and tags matched the snapshot. A stable full-state fingerprint matched three live reads;
the locked post-apply plan had no changes. No live-state restore was performed.

| Property | Value |
| --- | --- |
| Bucket | `boardbuddy-db-backup` |
| Object | `boardbuddy/infrastructure/production/terraform/boardbuddy-production-20261005T181721Z-609ba8760f710081.tfstate.age` |
| Encrypted bytes | `3959` |
| Encrypted SHA-256 | `609ba8760f710081562f7a6640a47860f7d07432bb41ba4ca4f080390909d8f6` |
| Decrypted archive SHA-256 (exact bytes) | `c59e836d5558947b05ff5f8f1695c226a39fb131f468897f1c97f24bf94070eb` |
| Canonical full-state SHA-256 | `688b65f71fde4102f92441feb708118761b0538ee2781783647766e9056349d1` |

Only ciphertext passed through the production host with its existing backup-bucket credential;
its temporary upload file and empty directory were removed after verification. Operator and R2
copies remain, including the earlier serial-1 recovery point.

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

## Stable live-state comparison

Exact ciphertext and decrypted archive checksums verify the downloaded artifact's bytes. Do not
assume a repeated `terraform state pull` has the same byte checksum: Terraform 1.12.2
[re-encodes address-keyed check-result maps without sorting their entries](https://github.com/hashicorp/terraform/blob/v1.12.2/internal/states/statefile/version4.go#L574).
That was observed after production apply; the only differences were validation-result ordering,
not serial, lineage, resource values, outputs, check membership, statuses or failure messages.

For live-content comparison, `scripts/state-canonical.jq` sorts only these check collections and
`jq -S` sorts JSON object keys. Every value and other array is preserved. Do not discard
`check_results` entirely; that would hide real validation changes. The snapshot helper retains
the original plaintext bytes only until encryption and prints both exact and canonical checksums.

From the intended initialized backend, with credentials loaded securely:

```bash
archive_sha="$(age --decrypt --identity /path/to/operator-backup-age-identity /path/to/downloaded.tfstate.age \
  | jq -S -f scripts/state-canonical.jq | shasum -a 256 | awk '{print $1}')"
live_sha="$(terraform state pull \
  | jq -S -f scripts/state-canonical.jq | shasum -a 256 | awk '{print $1}')"
test "$archive_sha" = "$live_sha"
```

Use a fail-closed shell (`set -Eeuo pipefail`) for these pipelines. Never print intermediate state
JSON or upload it to public logs/artifacts. A mismatch requires investigation, not state overwrite.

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
