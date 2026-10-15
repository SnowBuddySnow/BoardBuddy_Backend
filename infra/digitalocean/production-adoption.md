# Production adoption

The [operations ledger](operations-ledger.md) consolidates the owner/agent action history, current
credential deadlines, unresolved recovery/access gaps and historical date-source caveats.

Status on 2026-10-06: production adoption completed in its separate backend. The approved tags-only
apply added `boardbuddy`, `production`, and `terraform`, retaining `prod`. A locked follow-up plan
returned exit `0` with no resource or output changes, and the encrypted serial-2 recovery point was
uploaded, downloaded, and decrypted successfully. No server rebuild, resize, application release,
schema operation, DNS change, firewall change, or paid-backup activation was performed.
Production's separately approved GitHub plan-only configuration was completed on 2026-10-07.
The manual production plan passed from `main` without infrastructure changes; see
[Verified production GitHub plan](#verified-production-github-plan).

## Inventoried pre-adoption baseline

Read-only DigitalOcean API and host checks found:

| Property | Production value |
| --- | --- |
| Droplet | `boardbuddy-prod` (`596061416`), active |
| Region / VPC | `sgp1` / `48c16264-839e-466d-8321-6db37edb812c` |
| Compute / root disk | `s-2vcpu-4gb`: 2 vCPU, 4 GB RAM, 80 GB disk |
| Image | Ubuntu 24.04 LTS x64; API image ID `235153036`, no slug reported |
| Public / private IPv4 | `206.189.93.103` / `10.104.0.3` |
| IPv6 | enabled; `2400:6180:0:d2:0:3:1e1c:d000` |
| Monitoring / automated Droplet backups | enabled / disabled |
| Pre-adoption tags | `["prod"]` |
| Attached block-storage volumes / Reserved IP | none / none |
| Project | `b84a8128-3281-4317-bc21-2cf71e2e28c3`; association verified |
| Shared firewall | `7540b32e-4dc5-43de-b248-725900713ce9`, attached to both environments |
| Registered BoardBuddy SSH key | `a3:4f:49:53:2a:88:72:94:47:2d:5c:3b:59:53:25:56`; also present in root's authorized keys |

The shared firewall still allows TCP 22/80/443 from all IPv4 and IPv6 addresses. This preparation
does not manage it. Production's IPv6 setting is deliberately different from staging's.
[DigitalOcean's provider documentation](https://docs.digitalocean.com/reference/terraform/reference/resources/droplet/)
states that IPv6 cannot be disabled once enabled, and SSH-key changes can require replacement.
Keep the creation-time `ignore_changes` entries and `prevent_destroy` in place during adoption.
`prevent_destroy` is not a recovery backup and does not protect a resource whose configuration is
removed entirely; see [Terraform lifecycle](https://developer.hashicorp.com/terraform/language/meta-arguments/lifecycle).

Host checks confirmed both containers healthy, MySQL mounted on the stable named Docker volume
`boardbuddy_backend_db_data`, and the R2 backup timer active with its last service result successful.
This Docker volume is on the Droplet's root disk, not a DigitalOcean block-storage volume. Internal
and public health returned `UP`; both revision endpoints reported
`2f8c2e19e7f378a22007fd012af3878dc00431be`. A successful backup service result is not a new restore
drill. The historical SSH-key set supplied at Droplet creation cannot be reconstructed from this
inventory; existing host keys remain untouched.

## Separate-state boundary

Use `production.tfvars.example` and `production.backend.hcl.example`, not the staging examples.
The production backend must use:

- bucket `boardbuddy-terraform-state`;
- key `boardbuddy/production/terraform.tfstate`;
- the default Terraform workspace, a fresh production-only `TF_DATA_DIR`, and no local state files;
- the existing R2 account endpoint and S3 lockfile support.

Use a clean dedicated checkout. Never use `init -migrate-state`, copy staging state, import the
staging Droplet again, or reuse staging's `.terraform` backend metadata. A different object key
separates state, but does not itself restrict a bucket-wide credential to that environment.
Keep credentials in operator/GitHub secret storage, not HCL, shell history, logs, or Git.

## Completed import evidence

- Authenticated R2 checks established that the production state key returned HTTP 404 and its
  prefix contained no objects or lock files. The default workspace in a fresh production-only
  data directory also had no state. There was no prior production state to back up.
- The import recorded exactly one managed resource, `digitalocean_droplet.app`, with ID
  `596061416`, state serial `1`, and lineage `7be52e3e-a532-bdc2-15f1-cdd433bb8e5c`.
- State access used an approved 24-hour Object Read & Write operator key scoped only to
  `boardbuddy-terraform-state`. It expires on 2026-10-07 and was not installed in GitHub.
  Bucket-wide scope still allows access to both environment prefixes; it is not prefix isolation.
- Staging state remained unchanged: length `3722`, ETag `a5f1743669b5d74f617970fb2d7f95eb`, and
  last-modified `2026-09-29T12:25:47Z`. Production state is present and its temporary lock was released.
- The initial live plan also proposed `graceful_shutdown: null -> false`. The
  [pinned provider source](https://github.com/digitalocean/terraform-provider-digitalocean/blob/v2.102.0/digitalocean/droplet/resource_droplet.go)
  defaults this deletion-only option to false; the update implementation does not act on it.
  The adoption lifecycle now preserves it with `ignore_changes`. The plan summary explicitly
  includes that field and reports other changed field names without printing their values.
- A locked live plan with the preservation guard passed an exact comparison of every resource
  attribute except tags: one in-place update, no create/delete/replacement, and no unknown fields.
  Its only proposed resource change is `["prod"]` to
  `["boardbuddy", "prod", "production", "terraform"]`. The saved plan remains private;
  SHA-256 is `5e8e872b953e714bcbc8c18330d6090fb9efd8c5ee98f61cf0e8a1d76ec7f576`.
- The DigitalOcean inventory still matches the pre-import baseline; both containers are healthy,
  the stable MySQL volume is unchanged, and the backup timer and last successful result are intact.
  Internal and public health remain `UP` at the same application revision. A separate locked
  staging compatibility plan with the shared guard returned exit `0` with no infrastructure changes.
  See [state recovery](state-recovery.md) for the verified archive and its limitations.

The preservation guard was merged in PR #9 at `b82cdcb4fe3680274bd2631181ed6a78d540a824`.
Do not repeat the import or apply the historical adoption plans. Future drift still requires an
exact plan review and separate apply approval. Import/apply approval does not authorize GitHub secrets.

## Completed tags-only apply

- Separate approval covered only the three management tags on existing Droplet `596061416`.
  The exact saved plan's SHA-256 was
  `67cb29ed602cec484f65faf6a4f0733a25c59445c390da182afe3aa9df3e2dd8`.
- Immediately before apply, the state matched the freshly downloaded and decrypted serial-1
  recovery point. The production backend/default workspace, unchanged inventory, and empty lock
  were rechecked. No firewall matched the new tags and there were no load balancers.
- Apply succeeded: `0 added, 1 changed, 0 destroyed`. State is now serial `2` with the same lineage
  and exactly one managed `digitalocean_droplet.app`, ID `596061416`. Current tags are
  `["boardbuddy", "prod", "production", "terraform"]`.
- The locked follow-up plan had no resource or output changes. DigitalOcean inventory comparison
  found no differences except tags; shared firewall rules and attachments remained identical.
- Public/internal health stayed `UP`, both containers stayed healthy, the application revision
  remained `2f8c2e19e7f378a22007fd012af3878dc00431be`, the stable MySQL volume was unchanged, and
  the active backup schedule retained its successful last result.
- The new off-device recovery point passed exact ciphertext size/hash and decrypted checksum,
  serial/lineage/Droplet/tag checks. A stable full-state fingerprint matched three live reads;
  only Terraform's unordered validation-result collections are sorted for that comparison.
  See [state recovery](state-recovery.md) for the object key and checksum distinction.

## Operator gates

1. Obtain approval specifically for importing existing production Droplet `596061416` into the
   production state. Import approval is not approval to apply metadata or infrastructure changes.
2. Recheck the baseline immediately before import, including the image, IPv6, size, and tag-based
   resource associations. Confirm there is no concurrent Terraform/state maintenance.
3. With authorized state credentials, inspect the exact production object key. Distinguish a
   confirmed missing object from an authentication/network error. If state exists, stop and verify
   its lineage, serial, resource addresses and Droplet identity; do not overwrite or re-import.
   Preserve an encrypted, downloaded-and-verified recovery point before any existing-state write.
   For a genuinely empty first-adoption backend, record that there was no prior state to back up.
4. Initialize only the verified production backend in the fresh data directory using
   `terraform init -reconfigure -backend-config=production.backend.hcl.example`; verify the default
   workspace and empty state before a first import. Do not migrate a previous backend.
5. After those gates, the explicit first-import command is
   `terraform import -var-file=production.tfvars.example digitalocean_droplet.app 596061416`.
   [CLI import](https://developer.hashicorp.com/terraform/cli/import) records an existing resource
   in state; it is not a server rebuild or a Terraform apply.
6. Verify exactly one managed `digitalocean_droplet.app` with ID `596061416`, then create a locked
   saved plan with `-var-file=production.tfvars.example`. Keep the plan private and review its
   allowlisted field summary using `scripts/plan-summary.jq`, not public raw state/plan JSON.
7. Stop for any create, delete, replacement, resize, rename, region/VPC, IPv6, monitoring, backup,
   or unexpected resource change. The guarded post-import live plan verified a tags-only resource
   update: `["prod"]` to `["boardbuddy", "prod", "production", "terraform"]`.
   Computed outputs may also be recorded in state. Review all changed attribute names in private
   plan JSON; an allowlisted summary alone is not proof that every other attribute is unchanged.
8. Immediately after import, use `scripts/backup-state.sh` with expected ID `596061416` and the
   existing public `age` recipient. Upload to a new object under
   `boardbuddy/infrastructure/production/terraform/` in the private archive bucket; verify a
   downloaded ciphertext and decrypted state identity/checksum. Never overwrite a recovery point.
   See [state recovery](state-recovery.md) for retention and off-device key-copy limitations.
9. Request separate review/approval of the exact saved plan before any tag-only apply. After an
   approved apply, require a clean follow-up plan, another verified state archive, and unchanged
   host/public health. No backend application release or schema operation is part of this sequence.

Do not lock the live state or `.tflock` key with R2 retention. Do not create a replacement server,
enable paid backups, attach storage, change SSH transport, close port 22, or move DNS as part of
adoption. Firewall hardening remains gated by proven operator and headless CI access on both hosts.

## Production GitHub configuration

After the import and reviewed baseline, the following were configured in the existing `production`
Environment with separate approval. It permits only branch `main`; preserve that policy and its
existing SSH secrets. Adding Terraform secrets allows workflows on `main` using this Environment to request
them, so secret setup is a separate authorization step.

| Variable | Production value |
| --- | --- |
| `TF_STATE_BUCKET` | `boardbuddy-terraform-state` |
| `TF_STATE_KEY` | `boardbuddy/production/terraform.tfstate` |
| `R2_ACCOUNT_ID` | `941f906cc09e5c5dccf73bef885a83d1` |
| `DO_DROPLET_ID` | `596061416` |
| `DO_DROPLET_NAME` | `boardbuddy-prod` |
| `DO_REGION` | `sgp1` |
| `DO_DROPLET_SIZE` | `s-2vcpu-4gb` |
| `DO_DROPLET_IMAGE` | `235153036` |
| `DO_VPC_UUID` | `48c16264-839e-466d-8321-6db37edb812c` |
| `DO_IPV6_ENABLED` | `true` |
| `DO_MONITORING_ENABLED` | `true` |
| `DO_BACKUPS_ENABLED` | `false` |
| `DO_TAGS` | `["prod"]` |
| `DO_SSH_KEY_FINGERPRINTS` | `["a3:4f:49:53:2a:88:72:94:47:2d:5c:3b:59:53:25:56"]` |
| `DO_FIREWALL_ID` | `7540b32e-4dc5-43de-b248-725900713ce9` |
| `DO_PROJECT_ID` | `b84a8128-3281-4317-bc21-2cf71e2e28c3` |

Required Environment secrets are `DO_API_TOKEN`, `R2_ACCESS_KEY_ID`, and `R2_SECRET_ACCESS_KEY`.
The existing manual workflow verifies the selected state key and imported ID and never applies.
Only dispatch it on `main`; a drift result requires review, not an automatic fix.

### Verified production GitHub plan

On 2026-10-07 (America/Los_Angeles; 2026-10-08 UTC), all 16 Environment variables matched the adopted
production baseline and the three Terraform secrets were installed without changing the existing
SSH secrets or `main`-only branch policy.

- [Manual production plan run 37724963954](https://github.com/SnowBuddySnow/BoardBuddy_Backend/actions/runs/37724963954)
  passed on `main` commit `23e70752a628bd77c8e8fb3d3c7ee34755689c98`, including the imported-Droplet
  identity check. Its summary was `No infrastructure changes.` No apply or application deployment ran.
- The DigitalOcean token has exactly eight read-only scopes: `droplet:read`, `tag:read`, `vpc:read`,
  `regions:read`, `sizes:read`, `actions:read`, `image:read`, and `snapshot:read`. Tags and VPC reads are
  necessary: an earlier six-scope token omitted those fields and would have produced misleading drift.
  The corrected inventory matched the operator inventory; the incomplete token was revoked and
  returned HTTP 401, while the corrected token returned HTTP 200.
- The corrected DigitalOcean token has a 60-day lifetime. Its details page displayed **2026-12-07**;
  rotate it before that date rather than relying on the January deadline originally requested.
- The R2 key has Object Read & Write access only to `boardbuddy-terraform-state`, expiring
  **2027-01-05**. It can access both environment prefixes in this shared bucket; it is not
  production-prefix isolation. Backup-object access returned HTTP 403. Write permission is needed
  for the temporary S3 state lock; the workflow never applies infrastructure changes.
- After the run, production state remained serial `2` with the same lineage, sole managed Droplet
  `596061416`, and canonical full-state SHA-256
  `688b65f71fde4102f92441feb708118761b0538ee2781783647766e9056349d1`.
  Its ETag, length and last-modified time were unchanged; the lock returned HTTP 404.
  Staging state metadata was unchanged too.
- The current credential recovery archive was encrypted and decrypted successfully with the existing
  backup identity. Temporary plaintext credential captures were removed. This does not establish
  that the private identity has a verified off-device copy.

This verifies plan-only CI, not firewall hardening or unattended private SSH. Those separate gates
remain in [SSH firewall cutover](ssh-cutover.md) and [State recovery](state-recovery.md).

## Offline validation

These commands need no cloud credentials and do not read or change the live backend:

```bash
terraform init -backend=false
terraform fmt -check -recursive
terraform validate
terraform test
terraform test -var-file=production.tfvars.example -test-directory=tests/production
bash tests/plan-summary-test.sh
bash tests/state-canonical-test.sh
bash tests/backup-state-test.sh
```

Run them in an offline-only checkout/data directory, not an initialized remote-state session.
Mock-provider tests check configuration contracts; they are not evidence of a successful live
import, a tag-only live plan, or production recovery.
