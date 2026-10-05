# Production adoption

Status on 2026-10-06: the approved state-only import of existing Droplet `596061416` completed in
the separate production backend. The first encrypted recovery point was uploaded, downloaded,
and decrypted with matching checksums. No Terraform apply, server rebuild, application release,
schema operation, DNS change, or firewall change was performed. Existing tags remain `["prod"]`.
Production's GitHub Environment currently has no Terraform variables or R2/DO API secrets;
the manual production plan therefore remains disabled by its existing fail-closed checks.

## Verified baseline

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
| Existing tags | `["prod"]` |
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

Do not repeat the import. Review and merge the preservation guard before considering a tag-only
apply. Refresh and re-review the exact saved plan after any configuration or live inventory change.
Import approval does not authorize applying the proposed tags or configuring GitHub secrets.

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

## Production GitHub configuration (not applied)

After the import and reviewed baseline, configure the following in the existing `production`
Environment. It currently permits only branch `main`; preserve that policy and its existing SSH
secrets. Adding Terraform secrets allows workflows on `main` using this Environment to request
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
Only dispatch it on `main` once configuration is complete; a drift result requires review, not an
automatic fix.

## Offline validation

These commands need no cloud credentials and do not read or change the live backend:

```bash
terraform init -backend=false
terraform fmt -check -recursive
terraform validate
terraform test
terraform test -var-file=production.tfvars.example -test-directory=tests/production
bash tests/plan-summary-test.sh
```

Run them in an offline-only checkout/data directory, not an initialized remote-state session.
Mock-provider tests check configuration contracts; they are not evidence of a successful live
import, a tag-only live plan, or production recovery.
