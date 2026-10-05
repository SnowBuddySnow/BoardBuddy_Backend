# Production adoption preparation

Status on 2026-10-06: inventory and offline configuration only. This change does not import a
Droplet, write remote state, configure GitHub secrets, apply a plan, or change DNS/firewalls.
Production's GitHub Environment currently has no Terraform variables or R2/DO API secrets;
the manual production plan therefore remains disabled by its existing fail-closed checks.
The presence or absence of a production R2 state object has not yet been verified.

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

## Reviewed operator sequence (not executed)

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
   or unexpected resource change. The anticipated **unverified** resource update is tags only:
   `["prod"]` to `["boardbuddy", "prod", "production", "terraform"]`. No live plan has established
   that result yet. Computed outputs may also be recorded in state.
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
