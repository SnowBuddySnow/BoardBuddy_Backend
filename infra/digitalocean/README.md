# BoardBuddy DigitalOcean adoption

Start with the [operations ledger](operations-ledger.md) for the action history, current ownership,
credential deadlines, recovery gaps and next approval gates. Keep it updated for material operations.

Application rollout is a separate gate: see [event release readiness](../../docs/event-release-readiness.md)
for staging scenarios, limited-production preparation and incident/rollback safeguards. A clean
Terraform plan does not validate application behavior or approve a release.

This Terraform root adopts the existing BoardBuddy Droplet without rebuilding it. Its initial
scope is intentionally narrow: record the existing Droplet in remote state, protect it from
destruction, and establish a reviewable baseline before managing additional resources.

Staging adoption completed on 2026-09-29: Droplet `580147022` is in the R2-backed state, the
reviewed tag-only in-place update was applied, and a follow-up plan showed no changes. Do not
repeat the import for staging; use the manual plan workflow to check for drift.

Production adoption completed on 2026-10-06 in its separate backend: the approved tags-only update
was applied, a locked follow-up plan showed no changes, and the encrypted serial-2 recovery point
was downloaded and decrypted successfully. Production's approved plan-only GitHub configuration
was verified on 2026-10-07; its manual plan from `main` passed with no infrastructure changes.
Production has a larger Droplet and enabled IPv6; do not reuse the staging examples or repeat its import. See
[Production adoption](production-adoption.md) for the evidence and remaining approval gates.

## Inventoried staging baseline

Read-only inventory on 2026-09-28 found:

| Property | Current value |
| --- | --- |
| Droplet | `boardbuddy-stg` (`580147022`) |
| Region and VPC | `sgp1`; `sgp1-boardbuddy-vpc` (`48c16264-839e-466d-8321-6db37edb812c`) |
| Compute | 1 vCPU, 1 GB RAM, 25 GB disk (`s-1vcpu-1gb`) |
| Image | Ubuntu 24.04 LTS x64 |
| Addresses | public `152.42.195.70`; private `10.104.0.2`; IPv6 disabled |
| Project | `BoardBuddy` (`b84a8128-3281-4317-bc21-2cf71e2e28c3`) |
| SSH key | `BoardBuddy SSH Key` (`a3:4f:49:53:2a:88:72:94:47:2d:5c:3b:59:53:25:56`) |
| Firewall | `Default-NoTailscale` (`7540b32e-4dc5-43de-b248-725900713ce9`) |
| Storage | no attached block-storage volume |
| Recovery | no Reserved IP; automated Droplet backups disabled |

> **Approved staging resize target (2026-12-21 / 2026-12-22, compute-only `resize_disk = false`):**
> To add staging memory headroom (including Grafana Alloy's `>= 256 MiB` available RAM and
> `/opt >= 2 GiB` free disk preflight gates) without running a separate ops instance, the approved
> staging target is **`s-1vcpu-2gb` with `resize_disk = false`** (1 vCPU, 2 GB RAM, **keeping the
> existing 25 GB root disk reversible** at `$12/mo`). Production preserves `resize_disk = true`
> (variable default) so production state has zero drift.
>
> **Important provider & data-safety warnings (`digitalocean` provider `v2.102.0`):**
> - Resizing calls DigitalOcean `PowerOff` (**hard power-off**), waits for resize completion,
>   and powers the host back on. `graceful_shutdown` only applies to deletion and does **not**
>   make resizing graceful.
> - Because MySQL's persistent Docker volume (`boardbuddy_backend_db_data`) lives on the Droplet
>   root disk, a Terraform state backup does **not** back up database contents.
> - Because the imported state stores `resize_disk = true`, switching staging to `resize_disk = false`
>   produces **two** reviewed in-place field changes on `digitalocean_droplet.app`:
>   `size: "s-1vcpu-1gb" -> "s-1vcpu-2gb"` and `resize_disk: true -> false`.
>
> **Required staging resize cutover sequence (do not skip):**
> 1. Confirm owner authorization for live mutation, billing (`$6 -> $12/mo`), and compute-only
>    resizing (`resize_disk = false`, keeping 25 GB disk).
> 2. Pause concurrent staging deployments during the maintenance window.
> 3. Verify an off-device encrypted Terraform state backup (`scripts/backup-state.sh`) **and** take
>    a separate, verified off-host MySQL backup before touching the Droplet.
> 4. **Gracefully stop the BoardBuddy application and MySQL containers** on `boardbuddy-stg` before
>    Terraform triggers `PowerOff`.
> 5. Update the `staging` GitHub Environment variables `DO_DROPLET_SIZE=s-1vcpu-2gb` and
>    `DO_RESIZE_DISK=false`, then run the manual `DigitalOcean Terraform Plan` workflow
>    (`environment=staging`). Because the workflow fails closed on exit code `2`, an expected
>    pre-apply resize produces a **red run** whose summary shows **in-place `update` only**
>    (`size: "s-1vcpu-1gb" -> "s-1vcpu-2gb"` and `resize_disk: true -> false`, zero
>    create/replace/destroy).
> 6. Because the hosted plan is not transferred to local `apply`, run manual apply from the
>    reviewed Git revision with a fresh staging `TF_DATA_DIR`, exact backend key, verified Droplet
>    ID (`580147022`), and an explicitly updated local staging `.tfvars` (`droplet_size = "s-1vcpu-2gb"`,
>    `resize_disk = false`) — **never repeat `terraform import`**. Generate a local saved `.tfplan`,
>    inspect it, and apply that exact plan file.
> 7. After boot, verify Droplet identity/IP/size, 25 GB filesystem capacity (`df -h`, `/opt >= 2 GiB`),
>    available RAM (`>= 256 MiB`), MySQL integrity, container startup, `/actuator/health`,
>    representative staging flows, and a **final green (zero-drift) hosted manual plan**.
>    If the host fails to boot or MySQL fails to recover, use the DigitalOcean recovery console
>    and restore from the pre-resize MySQL backup (and encrypted state archive if state was
>    interrupted).

The firewall is shared with `boardbuddy-prod`. It currently permits SSH, HTTP, and HTTPS from all
IPv4 and IPv6 addresses. This stack deliberately does not manage that shared firewall during the
first import. Restricting SSH requires a separate firewall migration covering both Droplets so one
environment is not accidentally disconnected.

## Safety boundary

- `prevent_destroy` protects the imported Droplet.
- Creation-time image, SSH-key, user-data, and volume fields are ignored during initial adoption.
- The imported deletion-only `graceful_shutdown` option is also preserved rather than normalized.
- No firewall, Reserved IP, volume, backup, DNS, or project resource is created by this root yet.
- Import is an explicit operator command. CI only validates and plans.
- Never approve a plan that creates or replaces `digitalocean_droplet.app`.

## Prerequisites

1. The private Cloudflare R2 bucket `boardbuddy-terraform-state` and its bucket-scoped access key.
2. A DigitalOcean API token with the access required to read and later manage the adopted resources.
3. Terraform 1.12 or later.

Keep API tokens, R2 keys, `terraform.tfvars`, `backend.hcl`, plans, and state files out of Git.

The R2 bucket is private, uses Standard storage, and is separate from the production database
backup bucket. R2 does not support S3 object versioning. Before any future apply or state-changing
maintenance operation, run `bash scripts/backup-state.sh BACKUP_DIRECTORY 580147022 AGE_RECIPIENT`
from this Terraform directory (`age` and `jq` are required). The helper encrypts the validated state
to the public recipient, removes its temporary plaintext, and retains only a `0600` `.age` archive.
Upload that archive off-device and verify a downloaded copy before proceeding. Do not
rely on the live R2 state object or a laptop-only copy as the sole recovery source.

Encrypted staging and production snapshots were archived and downloaded successfully to the existing
private `boardbuddy-db-backup` bucket under separate infrastructure prefixes. Exact decrypted archive
checksums matched, and production's current full-state comparison also matched after sorting only
unordered validation-result collections. These prefixes are separate from production MySQL backups;
no backup credentials were copied to staging. See [State recovery](state-recovery.md) for the exact
recovery points, stable comparison procedure and retention limitations.

## GitHub Environment configuration

Configure these variables in `staging` before using the manual plan workflow:

The `staging` Environment allows branches `develop` and `main` (verified 2026-10-01). After the
workflow is merged to the default `main` branch, dispatch it from `main` with `environment=staging`.
This policy permits other workflows on `main` to request staging Environment secrets too. Production
is imported in its own state, and its separately approved plan-only configuration is now verified.
Production still allows only `main`; see [Production adoption](production-adoption.md#verified-production-github-plan)
for the successful run, credential scope and rotation deadlines.

| Variable | Staging value |
| --- | --- |
| `TF_STATE_BUCKET` | `boardbuddy-terraform-state` |
| `TF_STATE_KEY` | `boardbuddy/staging/terraform.tfstate` |
| `R2_ACCOUNT_ID` | `941f906cc09e5c5dccf73bef885a83d1` |
| `DO_DROPLET_ID` | `580147022` |
| `DO_DROPLET_NAME` | `boardbuddy-stg` |
| `DO_REGION` | `sgp1` |
| `DO_DROPLET_SIZE` | `s-1vcpu-1gb` *(last verified live value; approved cutover target: `s-1vcpu-2gb` — update only during authorized cutover)* |
| `DO_RESIZE_DISK` | *(optional; defaults to `true`; set `false` on `staging` for compute-only 25 GB resize)* |
| `DO_DROPLET_IMAGE` | `ubuntu-24-04-x64` |
| `DO_VPC_UUID` | `48c16264-839e-466d-8321-6db37edb812c` |
| `DO_IPV6_ENABLED` | `false` |
| `DO_MONITORING_ENABLED` | `true` |
| `DO_BACKUPS_ENABLED` | `false` |
| `DO_TAGS` | `["stg"]` |
| `DO_SSH_KEY_FINGERPRINTS` | `["a3:4f:49:53:2a:88:72:94:47:2d:5c:3b:59:53:25:56"]` |
| `DO_FIREWALL_ID` | `7540b32e-4dc5-43de-b248-725900713ce9` |
| `DO_PROJECT_ID` | `b84a8128-3281-4317-bc21-2cf71e2e28c3` |

Store `DO_API_TOKEN`, `R2_ACCESS_KEY_ID`, and `R2_SECRET_ACCESS_KEY` as GitHub Environment
secrets. The plan workflow fails closed unless the imported Droplet ID and state key match the
selected environment. It prints only allowlisted, non-secret Droplet field changes and reports
drift as a failed run; it never applies a plan. Review the exact change before any manual apply.

See [SSH firewall cutover](ssh-cutover.md) for the verified access dependency that must be resolved
before restricting the current shared firewall.

## Initialize and import staging

```bash
cd infra/digitalocean
cp backend.hcl.example backend.hcl
cp terraform.tfvars.example terraform.tfvars
export DIGITALOCEAN_TOKEN='set-outside-shell-history'
export AWS_ACCESS_KEY_ID='set-outside-shell-history'
export AWS_SECRET_ACCESS_KEY='set-outside-shell-history'
terraform init -backend-config=backend.hcl
terraform import -var-file=terraform.tfvars digitalocean_droplet.app 580147022
terraform plan -var-file=terraform.tfvars -out=boardbuddy.tfplan
terraform show boardbuddy.tfplan
```

The import command records the existing Droplet in Terraform state; it does not change the Droplet.
The following plan is the safety gate. Stop if it proposes creating, destroying, replacing, resizing,
renaming, or moving the Droplet. Small in-place metadata changes such as adding the required
`boardbuddy`, `staging`, and `terraform` tags still require review before any apply.

## Next reviewed stages

Both existing Droplets are now adopted with clean baseline plans. Remaining reviewed stages:

1. verify an off-device copy of the existing recovery identity in an approved secret store;
2. establish tested operator and unattended CI access, then replace the shared open-SSH firewall
   with restricted per-environment policy;
3. consider Reserved IPs and update DNS deliberately;
4. design persistent database storage and migration before attaching a volume;
5. decide whether to enable paid automated Droplet backups in addition to database backups; and
6. adapt the existing hardened cloud-init configuration only for future Droplet replacement, never
   as an in-place adoption mechanism.
