# BoardBuddy infrastructure operations ledger

Owner: Jake. Infrastructure/provider baseline reviewed: **2026-10-08, America/Los_Angeles**.
Backend application deployment record updated: **2026-10-18, Asia/Seoul**; this did not refresh
the historical provider/DNS/credential snapshots below.
Staging-readiness follow-up: **2026-10-19, Asia/Seoul**, entries 17–18; local fixes, no new deployment.
Approved publication/staging-release follow-up: **2026-10-20, Asia/Seoul**, entry 19; frontend verified,
record publication through backend PR #15.
Session-recovery frontend release follow-up: **2026-10-20, Asia/Seoul**, entry 20; verified Preview
and unchanged backend. This does not refresh the historical provider/credential snapshots.
Staging acceptance evidence and initial save-fix record published **2026-10-18, Asia/Seoul** in
backend PR #13 (entries 13–14). Subsequent deployment/acceptance follow-up is recorded below.
Scope: material actions performed on the owner's behalf in the **Assess IaC readiness** chat,
from the initial assessment through DigitalOcean adoption, recovery, CI, DNS cutover and temporary
application-release preparation.

This is a reconstructed operational record, not a complete provider audit-log export. It separates
agent actions, owner actions, published code and unfinished work. It contains no credential values,
private keys, raw Terraform state or private account exports. Historical verification is not a
promise that an asset is still unchanged: recheck the relevant baseline before the next mutation.
The ledger/DNS/hardening notes were published to staging develop in backend PR #11. Entry 12 records
the subsequent verified deployment. Earlier entries retain their historical status and dates.

## Read this first

| Priority / deadline | What to be careful about | Required next action |
| --- | --- | --- |
| Before SSH/firewall changes | Public TCP 22 still serves both operator access and GitHub deployments. One shared firewall covers both Droplets, including IPv6. | Test DigitalOcean recovery-console login, then fresh operator and unattended CI SSH/SFTP through protected routes on both hosts before restricting public SSH. |
| Before more state-changing work | Recovery archives exist, but an off-device copy of the private decryption identity is **unverified**. | Choose a secure vault/device; retrieve that second copy and use it to verify a downloaded current archive. Do not paste the identity into chat. |
| Before **2026-12-07** | Corrected production DigitalOcean plan token expires earlier than the originally requested January date. | Rotate with the eight read scopes below, update the production Environment, verify a clean manual plan, then revoke the replaced token. |
| Before **2026-12-10** | Gabia displayed this domain-expiration date. DNS migration did not renew or transfer the domain. | Owner verifies renewal/auto-renew and payment status at Gabia. Renewal has not been performed here. |
| Before **2027-01-05** | Production R2 plan key expires. It can modify/delete objects in **both** state prefixes. | Rotate only the intended state-bucket key, update both production R2 secret fields together, test locking/plan, then revoke the old key. |
| Now: release-policy decision | `main` is unprotected; production has no required-reviewer gate. Normal application pushes to `main` still deploy automatically. | Separately approve and implement the desired branch/release protections. IaC-only path exclusions are not a general approval gate. |
| Before production promotion | Staging host save/recovery passed. Owner skipped live multi-account/applicant execution on October 19; those cases are unverified, not passed. Both synthetic events were left DRAFT with zero participants. | Do not request extra Kakao accounts or open drafts for the skipped run. Complete/review remaining gates and the explicit live-test limitation before any separately approved production release. Production remains NO-GO. |
| Before schema-changing releases | The preserved release script still invokes Atlas with `--auto-approve`, contrary to the shared-database approval guidance. | Resolve the schema-plan approval policy separately; a green Terraform plan does not approve database changes. |
| Now: sensitive local files | Three older plaintext staging-state snapshots remain locally with mode `0600`, inside a `0700` directory. | Verify encrypted recovery first, then approve targeted cleanup. No files were deleted during this record-keeping turn. |
| Now: DNS propagation/mail | Cloudflare now shows activation; eight records remain DNS-only. One resolver still returned cached Gabia NS. Email delivery has not been tested. | Keep the Gabia zone intact and aligned during propagation; verify Resend status and an owner-approved mail test. Do not repeat the registrar change. |

## What exists, and who manages it

| Asset | Verified identity / location | Management boundary |
| --- | --- | --- |
| Staging compute | `boardbuddy-stg`, Droplet `580147022`, `sgp1`, `s-1vcpu-2gb`, 25 GB (`resize_disk = false`, verified 2026-12-22); public `152.42.195.70`, private `10.104.0.2`, IPv6 disabled | Terraform manages this existing Droplet, not a replacement. |
| Production compute | `boardbuddy-prod`, Droplet `596061416`, `sgp1`, `s-2vcpu-4gb`, 80 GB; public `206.189.93.103`, private `10.104.0.3`, IPv6 enabled | Separate Terraform backend; do not copy staging sizing or IPv6 settings. |
| Shared network | VPC `48c16264-839e-466d-8321-6db37edb812c`; project `b84a8128-3281-4317-bc21-2cf71e2e28c3` | Inventoried, not managed as Terraform resources by this root. |
| Shared firewall | `Default-NoTailscale`, `7540b32e-4dc5-43de-b248-725900713ce9` | Still outside Terraform. Allows TCP 22/80/443 from all IPv4/IPv6; broad outbound TCP/UDP/ICMP. Not changed by adoption. |
| Database disk | Stable Docker volume `boardbuddy_backend_db_data` on the Droplet root disk | Not a separate DigitalOcean block volume. Terraform state is not a database backup. |
| Live Terraform state | Private Standard R2 bucket `boardbuddy-terraform-state`; `boardbuddy/staging/terraform.tfstate` and `boardbuddy/production/terraform.tfstate` | Bucket created through Cloudflare, not managed by this Terraform root. Each state has one managed `digitalocean_droplet.app`. Temporary S3 `.tflock` locking enabled. |
| Recovery archives | Existing private R2 bucket `boardbuddy-db-backup`, prefix `boardbuddy/infrastructure/<environment>/terraform/` | Encrypted state archives, separate from existing MySQL backup prefix. Same Cloudflare account, not independent-provider/account recovery. |
| Domain registration | `boardbuddy.kr`, Gabia | Ownership/registration remain Gabia; renewal remains the owner's responsibility. |
| Authoritative DNS | Cloudflare Free zone `490bdb8b7892eef483d41340c6101794`; account `941f906cc09e5c5dccf73bef885a83d1` | Eight manually preserved records; not yet managed by Terraform. DNS-only, not CDN/WAF/origin lockdown. |
| Frontends | Existing Vercel apex/`www`/`stg` records | Hosting was not moved. DigitalOcean continues to host both APIs. |
| Private SSH route | Cloudflare Access/Tunnel code prepared in PR #7 | Not installed or accepted live. Both environments still default to direct public SSH. |

Monitoring remains enabled and automated DigitalOcean Droplet backups remain disabled on both
hosts. No Reserved IP, attached block-storage volume or load balancer was adopted/created.
This is a narrow adoption baseline, **not a fully reproducible server/network/database stack**.

## Action history

Actions below are in work-phase order; they are not all separate cloud mutations. “Agent” means
automation using the owner's authorized account/session/CLI credentials, not an independent
service identity. An approval for one phase did not authorize later applies, secrets, DNS or access.

### 1. Assessment and the abandoned OCI direction

- Agent inspected the existing deployment, schema controls, backup scripts and infrastructure gaps.
- Agent initially followed the repository's OCI plan: local commits packaged Atlas for amd64/arm64
  (`99d3a46`), added OCI Terraform (`33c6a6c`), bootstrap (`592eac5`), TLS proxy (`387e380`), validation
  (`dbe0be2`) and protected planning (`c0cb6ab`). Earlier final responses described those changes as
  local only. They were **not an OCI deployment** and are not the current DigitalOcean baseline.
- Owner corrected the target: keep DigitalOcean and adopt the existing Droplet. Agent removed the
  OCI module in the subsequent local direction and retargeted the focused IaC work. Do not execute
  an old OCI bootstrap/volume-formatting recipe against an adopted host.
- DigitalOcean Spaces was proposed but **not purchased or created**. Owner chose R2. Earlier state-key
  examples without the `boardbuddy/` prefix are superseded by the exact keys in this ledger.
- Initial GitHub-auth failures were later identified as restricted-shell/network access, not proof
  that the saved login needed replacement. Terminal `gh` authentication was reused successfully.

### 2. R2 backend and staging adoption

- With owner authorization, agent created private `boardbuddy-terraform-state` and an Object Read &
  Write key scoped to that bucket; changed Terraform/CI from the proposed Spaces backend to R2.
- Owner supplied the existing DigitalOcean token location `/Users/jake/.do/doapitoken` and approved
  its use. No token value is recorded here. The original operator token was not created by this work.
- Agent inventoried staging and the shared dependencies, configured 16 staging Environment variables
  and Terraform secrets, explicitly imported existing Droplet `580147022` into its staging state,
  reviewed and applied only the management tags `boardbuddy`, `staging`, `terraform`, retaining `stg`.
  The runbook records adoption on **2026-09-29**; the follow-up local plan showed no changes.
- Agent retained pre-/post-apply local state snapshots. Older plaintext copies still exist; see the
  local-file register below. Later encryption helpers do not retroactively encrypt these files.
- Agent avoided pushing the original dirty checkout's unrelated commits/phone-email work. Focused
  IaC work was published separately as PR #6; the original checkout was left untouched.

### 3. Audit, safety fixes and staging rollout

- Owner requested an audit. Agent found the manual-plan/default-branch mismatch, deployment-on-merge
  side effect, open shared SSH, missing exact imported-ID guard, weak plan review and laptop-only
  state recovery. The audit itself was read-only.
- Owner requested fixes. Agent added imported-ID/backend-key checks, allowlisted field-level plan
  summaries, locked planning, encrypted validated state backup, regression/security tests and
  deployment path exclusions. CI validates/plans; **there is no Terraform auto-apply workflow**.
- Owner explicitly approved expanding staging's branch policy from `develop` to `develop` + `main`;
  agent saved it. This allows **any otherwise eligible workflow using that Environment on `main`**
  to request staging secrets; it is not permission restricted to the Terraform workflow alone.
- Agent encrypted staging serial-2 state with the existing backup recipient, passed only ciphertext
  through production's existing scoped backup uploader, uploaded a new infrastructure archive,
  downloaded/decrypted it and matched checksums. Temporary upload ciphertext was removed.
- With separate approval, agent saved `protect-infrastructure-state-14d` on
  `boardbuddy-db-backup`, prefix `boardbuddy/infrastructure/`, retention **14 days**. The existing
  `protect-production-backups-14d` / `boardbuddy/production/mysql/` rule was not changed.
- Owner approved merge/run. Agent merged PR #6 and dispatched the hosted staging plan; it passed
  with no infrastructure changes. Application deployment was not triggered by the IaC-only merge.

### 4. Cloudflare SSH preparation — code only

- Owner selected Cloudflare Access. Agent prepared native OpenSSH/SFTP transport, pinned host keys,
  checksum-verified `cloudflared`, environment-specific service-token handling, ephemeral private-key
  files and a checksum-verified release-body transfer with closed stdin before execution.
- Existing Atlas ordering, stable MySQL volume, rollback and health/revision checks were preserved.
  Unit/smoke/CI checks passed; the connectivity-only workflow was added to prove SSH **and** SFTP
  before a real transport switch. Passing these tests does not prove the live route works.
- With owner approval, agent opened and merged PR #7. Direct SSH remained the default; no server
  package, tunnel, Access policy, service token, firewall or live SSH transport was changed.
- Agent reached Zero Trust Free enrollment requiring terms and possible overage authorization and
  handed that step to the owner. It was not accepted by the agent; activation remains unverified.

### 5. Separate production adoption and safety corrections

- With approval, agent prepared/merged PR #8, preserving production's larger size, numeric image ID,
  IPv6 and original `prod` tag. Preparation alone did not import or apply.
- Owner approved a 24-hour R2 operator key scoped only to the shared state bucket and a state-only
  production import. Agent created the key and imported Droplet `596061416` into the separate
  production key, then encrypted/archived/downloaded/decrypted the serial-1 recovery point.
- The import exposed the provider's unrecorded deletion-only `graceful_shutdown` default. Agent
  preserved it instead of normalizing it, tested the guard and merged PR #9 with separate approval.
- After a fresh reviewed tags-only plan and explicit apply approval, agent added `boardbuddy`,
  `production`, `terraform`, retaining `prod`: **0 added, 1 changed, 0 destroyed**. No rebuild, resize,
  rename, app deployment, network/storage/database mutation or staging change was part of this apply.
- Agent verified a locked clean follow-up plan and a downloaded/decrypted serial-2 archive. Terraform
  reordered unordered validation results between state reads; agent fixed only canonical comparison
  of those collections, with regression tests, rather than hiding checks or overwriting state.
- Agent opened and merged PR #10 after separate approvals. Production remains serial `2`, lineage
  `7be52e3e-a532-bdc2-15f1-cdd433bb8e5c`, with the sole managed Droplet `596061416` at last verification.

### 6. Production plan-only credentials

- Owner separately approved production Environment variables and scoped plan credentials, not applies.
  Agent saved/verified 16 variables without changing the existing SSH secrets or main-only branch rule.
- Agent created/installed the R2 state-bucket key, expiring **2027-01-05**; backup-object access returned
  HTTP 403. Bucket scope still includes both staging and production state prefixes.
- An initial six-read-scope DigitalOcean token omitted tags/VPC visibility and produced misleading
  inventory. Agent removed its new GitHub secret while setup was incomplete, stopped for revised
  scope/expiry approval, then installed the corrected eight-read-scope 60-day token.
- Agent revoked only the incomplete token (`599368253`); its requests returned HTTP 401. Corrected
  token `599372291` returned HTTP 200 and matched operator inventory. Its displayed expiry is
  **2026-12-07**, not January 5. Do not repeat the earlier statement that both keys expire in January.
- Agent dispatched the production manual plan from merged `main`; it passed with no changes.
  State identity/content/ETag/length/last-modified were unchanged afterward and the lock was gone.
  No apply or application deployment occurred.
- Agent encrypted credential recovery bundles and verified decryption; temporary plaintext captures
  from that setup were removed. This does not mean every historical plaintext state file was removed.

### 7. DNS inventory, staging, owner cutover and acceptance

- Owner signed in to Gabia and authorized read/export. Agent reconciled the full eight-row dashboard,
  downloaded XLS and authoritative DNS. This caught three Resend records absent from the initial
  five-host public baseline. The XLS had a container warning; independent UI/DNS matching was essential.
- After explicit approval, agent created the Cloudflare **Free** zone and saved all eight records with
  exact values/TTLs, DNS-only. Bot Preference Sync was disabled in setup. No guessed mail/security
  records, SSH records, paid plan, proxying or DNSSEC change was introduced.
- Agent checked both new authorities against the old zone (24/24 matches), recorded the complete
  original three-server NS set, checked DS and the 86400-second parent TTL, and requested separate
  approval for the exact delegation/window/rollback.
- Agent prepared the Gabia form but stopped at mandatory owner verification. **The owner completed
  verification and saved the nameserver switch.** Agent observed the saved result and did not submit
  another registrar change. Registrar and `.kr` parent showed the assigned Cloudflare pair.
- Agent submitted “I updated my nameservers” and requested “Check nameservers now” once. The first
  dashboard check was pending. On this record-keeping turn, a read-only reload showed activation;
  the eight-row DNS page still showed DNS-only with the original values/TTLs.
- Fresh acceptance at **2026-10-08T18:38:22Z**: all eight records matched through each of `1.1.1.1`,
  `8.8.8.8`, `9.9.9.9` (24/24); all three returned no DS. Google/Quad9 returned Cloudflare NS,
  while `1.1.1.1` returned cached Gabia NS. Apex HTTPS 307 to `www`; `www`/`stg` 200; both APIs 200/`UP`,
  all with TLS verification. No DNS-related failure/rollback criterion was observed.
- No end-to-end email test was performed. Cloudflare's generic “protected/proxying” overview text
  does **not** override the actual DNS-only record settings or prove WAF protection.

### 8. This record-keeping turn

- Agent read this chat's material final reports, local runbooks/code and GitHub metadata; no other
  chats were inventoried. Fresh GitHub reads confirmed both 16-variable inventories, six secret
  names per Environment, branch policies, no required reviewers, unprotected `main` and plan results.
  GitHub cannot read secret values back; a successful hosted plan is the functional evidence.
- Agent checked file names/permissions and JSON structure only to identify three legacy plaintext
  staging snapshots; no raw state or private-key values were printed. No cleanup was performed.
- Agent created this ledger, a public DNS snapshot and folder-level record-keeping instructions;
  updated related runbook status. A private read-only DNS checker gained a separate output filename
  so the new acceptance check did not overwrite the initial evidence.
- Exact eight-record comparison, DKIM hash, saved acceptance results, local Markdown links,
  whitespace and targeted credential-pattern checks passed. These documentation checks do not
  constitute an exhaustive credential-exposure audit or a new application/deployment test.
- No new credential, infrastructure apply, deployment, registrar edit, provider-setting change,
  commit, push or PR was performed during this documentation turn.

### 9. Temporary deployment/event preparation — local only, 2026-10-09

- **Actor/authorization:** agent via local Git, Gradle and pnpm, following the owner's request to
  test/fix the event process and prepare scenarios/bug prevention. Owner selected staging first,
  then readiness for limited production immediately after validation. No new deployment, provider,
  credential, policy or messaging authorization was inferred.
- **Target/before:** backend IaC worktree and existing frontend checkout. Agent read repository
  instructions and ADR 0001. Frontend already had unrelated owner changes; original backend and
  observability worktrees were not modified. Existing unpublished infrastructure notes were retained.
- **Branch:** following the branch-starter skill, agent fetched backend remote `main` and created
  `test/event-release-scenarios` from `23e70752a628bd77c8e8fb3d3c7ee34755689c98`. Local `main` was
  checked out in another dirty worktree, so agent did not switch/reset/pull that checkout. This is
  a local work branch, not a chosen deployment branch. Frontend remained on its existing checkout
  at `d8bafe6609865c710b0ce0113d18f23061ae51f5` with owner edits intact.
- **Changes/after:** agent added eight fast event regressions; five exposed failures before fixing
  active retry ordering and stale cancellation reason on reapplication. Existing JOINED/held
  CONSENT_PENDING/approval-PENDING retries no longer compete with their own capacity/crew slot,
  reset consent or require another invitation. Pending invite acceptance remains actionable.
  Agent added 14 real-HTTP/MySQL scenario families, including atomic consent, expiry, payment/access,
  privacy masking/audited reveal, evidence retention and three repeated concurrency families.
- **Frontend:** agent added 60 local validation/HTTP-contract/timestamp tests. Malformed non-decimal
  JS number forms and text over 5,000 characters are rejected before final submission. The previously
  clean participant event page now treats offset-free API timestamps as Asia/Seoul, displays Korean
  time and rechecks long signup-opening timers. Existing dirty admin/onboarding pages were preserved;
  their browser acceptance remains required.
- **Verification:** full backend `test bootJar` passed: 21 suites, 120 tests, no failures/errors/skips.
  New API scenarios compiled, **not executed**. Frontend `pnpm test` passed 64 tests across five files;
  `pnpm build` passed; `pnpm lint` exited successfully with eight existing hook warnings. The timestamp
  helper's 13 tests passed separately under Los Angeles and Seoul timezone settings. Existing SSH and
  R2 backup smoke tests passed using temporary fixtures/fakes, not live services. Whitespace checks
  passed. The frontend bundle-size warning remains a performance follow-up.
- **Blocker/evidence:** active Docker context is local `desktop-linux`, Unix socket
  `/Users/jake/.docker/run/docker.sock`; its engine failed two bounded 12-second response checks.
  Agent asked the owner to start/check Docker Desktop, did not restart it or stop existing containers.
  Only the agent's earlier stalled diagnostic CLI process was terminated. No H2 substitution or
  integration-test skip was used to claim database concurrency worked.
- **Prepared record:** [event release readiness](../../docs/event-release-readiness.md) contains
  the automated matrix, remaining browser cases, staging/production approval gates, release-record
  template, proposed alert thresholds and containment/rollback/post-incident procedure. The adoption
  README links it. Monitoring proposals are **not installed alerts**; no new schema, dependency,
  database volume, workflow policy or provider setting was changed.
- **Credential metadata:** none created/read/rotated for this phase; existing scopes/expiry references
  remain as previously recorded. No actual email/SMS, bank transfer, live event mutation, infrastructure
  apply, application deployment, commit, push or PR occurred.
- **Risk/rollback/follow-up:** local changes are uncommitted and unvalidated on real MySQL/live UI.
  Preserve owner edits and selectively review/remove only this phase's hunks if needed; do not reset
  the dirty checkouts. Owner checks Docker; agent then runs the full integration gate. Publication,
  staging deployment, acceptance evidence and production approval remain separate next actions.
  A mixed application merge into `main` can trigger production deployment; do not use it as staging.

### 10. Event validation, concurrency fixes and approved local Docker restart — 2026-10-15, Asia/Seoul

- **Actor/authorization:** agent continued the requested local test/fix preparation. Owner separately
  answered **“Yes—restart Docker Desktop”** after being warned that other local containers could be
  interrupted. This did not authorize deployment, cloud writes, credential changes or publication.
- **Before/targets:** same backend `test/event-release-scenarios` worktree at base `23e7075` and dirty
  frontend checkout at `d8bafe6`; owner edits retained. Agent re-read repository/ledger instructions
  and ADR 0001. Atlas-owned view-free desired SQL, Hibernate `validate`, stable shared volumes and
  deployment backup/dry-run/apply/convergence ordering were not changed.
- **Local browser work:** following the Playwright skill, agent added reusable CLI-driven fixtures,
  read-only assertions and LA/Seoul mobile-sized Chrome configurations under frontend `scripts/test/`.
  A loopback-only Vite server forced all API traffic to synthetic fixtures; external SDK/font/chat
  destinations were blocked. No real credential, provider login, participant or bank transfer was
  used. Generated screenshots/snapshots are ignored under `output/playwright/`.
- **Browser findings/fixes:** ordinary mobile signup clicks hit the bottom navigation instead of
  the join button (390×844 screenshot/hit-test evidence). Agent added only the event-detail exclusion
  to the already-dirty `App.tsx`; its back button/action bar remain usable. Approval consent no longer
  promises a held seat or confirmed participation when the returned state is PENDING. Submission
  errors that committed expiry cancellation now reconcile state/remove the held-seat form; ordinary
  validation errors retain answers. A payment badge now uses neutral wording because its API does
  not supply the participant's paid/unpaid state. Added ten copy regressions and a back-button label.
- **Browser verification:** all seven synthetic scenario IDs passed their CLI-driven assertions;
  instant registration also passed cancellation. Required/invalid-answer rejection, one final POST,
  draft restoration after refresh, approval/private-detail gating, expiry reconciliation, ordinary
  error answer preservation, full/closed blocking and actual normal clicks were exercised. Opening
  before/after checks passed independently in LA and Seoul virtual clocks. These are rendered-local
  checks, **not live backend security, scheduler or staging acceptance**. Frontend `scripts/test/README.md`
  records reproduction steps and boundaries.
- **Docker attempt/result:** active context was local `desktop-linux`. Before restart its engine
  timed out; `docker desktop restart --timeout 45` and a subsequent `start --timeout 45` returned
  “Starting Docker Desktop”, but status could not find a running Desktop and engine requests still
  could not connect. Native app inspection timed out without returning a usable screen. Only the
  privileged Docker network helper was subsequently observed, not a working app/backend. No factory
  reset, Docker disk/volume deletion, configuration change or repeated restart loop was attempted.
  **Other local containers are not assumed running**; owner still needs to inspect Desktop startup.
- **Safe alternative:** agent found preinstalled native MySQL **8.4.9** and added
  `ops/test/run-native-integration.sh` plus a shared test-only `IntegrationMySql` fixture. Default/CI
  remains Docker/Testcontainers. Explicit native mode initializes a new private temporary directory,
  socket, random loopback port/password and separate database per class, verifies the exact server
  data directory/version before DDL, rejects arbitrary URLs/non-disposable targets, and ignores saved
  MySQL login files/inherited passwords. Test JWT signing is synthetic; mail/SMS disabled. The normal
  local MySQL service and shared/deployed databases were not used or reconfigured.
- **Database findings/fixes:** the first fixture was correctly denied event creation because platform
  admin alone does not grant certified organizer membership; agent fixed the fixture to an active
  crew captain/group owner, not production authorization. Real MySQL then reproduced last-seat
  overbooking for joins/approvals and same-account duplicate-key failures in all five repetitions
  each. Method-scoped READ_COMMITTED plus retained event locks fixed admission snapshots. Additional
  tests reproduced empty response evidence on concurrent final submission and lost consent-completion
  metadata when cancellation raced submission. Final submission now uses a fresh committed snapshot;
  applicant/manager cancellation/status writes lock the participant. No global isolation or schema
  setting was changed. A 404 expectation was corrected for an outsider without a participant row.
- **Verification:** full native command `test integrationTest bootJar --rerun-tasks` passed: **123 unit
  tests**, **69 MySQL integration tests** (41 event executions / 17 scenario families, 20 event-role,
  8 foundation), no failures/errors/skips. Six concurrency families repeat five times. Three new
  fixture guard unit tests reject partial native settings, default service port and foreign data
  directories. Frontend: **74 unit tests**, successful build/lint (eight existing hook warnings),
  ~798 KB main JS chunk warning retained. Existing SSH/backup smoke tests pass with fakes. Compose
  `config --quiet` parses but reports intentionally unset local credential names; no resolved values
  were printed. Pinned Atlas and hosted container-image CI are **not yet verified** locally.
- **Cleanup/credentials:** each native run stopped only its own child MySQL and removed only its
  generated disposable data directory; failure-only MySQL startup logs may remain privately under
  `build/native-mysql/`. Synthetic root credentials were per-run, never provider secrets or printed
  values. Test Chrome sessions and loopback Vite process are shut down at handoff. No user data,
  existing database, cloud credential or Docker volume was deleted. No DO/R2/GitHub secrets were
  read, created or rotated for this phase.
- **Record/follow-up:** updated [release readiness](../../docs/event-release-readiness.md) with exact
  evidence, native-runner limits and remaining gates. All changes remain local/uncommitted: no push,
  PR, merge, workflow dispatch, actual email/SMS, live event mutation, cloud apply or deployment.
  A publishable release must isolate/review the owner's dirty frontend work, rerun CI on exact commits,
  pass actual staging browser/provider/scheduler acceptance, then obtain limited-production approval.
  Application rollback is separate from database recovery; do not overwrite newer consent/payment data.

### 11. Authorized staging release packaging — 2026-10-15, Asia/Seoul

- **Actor/approval:** agent using the owner's existing GitHub CLI and pinned staging SSH key. Owner
  said **“sure deploy now”** after the proposal to package focused staging PRs, leaving unrelated edits
  out. Agent explicitly scoped this to **staging only**; no production launch, Terraform apply,
  DNS/firewall/credential/release-policy change or real message is authorized by this action.
- **Before:** fetched both remotes. Backend develop/deployed revision `2b77889`, published main
  `23e7075`; frontend develop `d8bafe6`, main `7d1fd37`. Both develop branches remain unprotected;
  backend staging has its branch-policy rule, not a required reviewer. No policy was changed.
- **Isolation:** created separate ordinary Git worktrees `BoardBuddy_Backend_Staging_Release` and
  `BoardBuddy_Web_Staging_Release`, each on `fix/event-staging-release` from remote develop. No stash,
  reset or change to existing dirty checkouts. Backend merge `8b296f9` brings already-published
  deployment safeguards into develop without removing develop's account fixes or changing desired
  SQL/Compose/Atlas. It does not apply Terraform or activate Cloudflare SSH. Event commit `b918611`
  and frontend commit `7987ac0` contain only intended fixes/tests. Original frontend App changes were
  excluded except the one-line event-detail navigation fix.
- **Correction:** fresh remote evidence shows frontend account-guidance commits `1f05fcc`/`d8bafe6`
  already belong to remote develop. They were not unpublished work newly sent by this release.
- **Verification:** isolated backend full native MySQL build passed **125 unit + 69 integration tests**,
  no failures/errors/skips; frontend **72 tests**, build/lint (eight existing warnings), both timezone
  runs passed. SSH/backup smoke tests passed with fakes. Hosted Docker/Atlas CI is still pending.
- **Live read-only baseline:** pinned SSH verified staging's healthy immutable tag
  `stg-2b7788906166b876934f53816f5f793ced65a657` and image ID
  `sha256:1d90fdda7b9e57019526728917b3d790c8fb3680dba74f038565278d79fad661`;
  public health `UP`, revision matched. All five deployed SQL checksums equal candidate SQL.
  A read-only Atlas v1.3.0 plan was started against staging; completion remains pending. It may create
  Atlas's disposable dev container, not mutate shared schema. The live disk has ~16 GB free; the 1 GB
  host has limited memory and uses swap. No resize or volume operation was performed.
- **Configuration finding:** sanitized runtime flags show production-host OAuth redirect URIs on
  staging, school SMTP disabled, SOLAPI enabled, correct staging CORS/frontend URL and Hibernate
  `validate`. No secret values were printed. Do not claim real login/provider acceptance or send
  messages until intended registrations/accounts are confirmed. Production public revision remains
  `2f8c2e1`; it was read, not changed.
- **Credentials/rollback:** reused existing GitHub auth and SSH key; none created/rotated. Before
  deployment, preserve previous image reference and verify the routine backup/empty Atlas plan.
  Application rollback must not restore old participant/payment/consent data. Automated image pruning
  can remove old local images after success, so record the registry digest as well as local image ID.
- **Status/follow-up:** local commits exist; PR publication, hosted checks, staging merge/deployment,
  live revision/health/routing and browser acceptance are **not yet completed** at this snapshot.
  Record their exact PR/run/revision links before calling the release deployed. Production stays gated
  on separate acceptance and owner approval.

### 12. Verified staging deployment — 2026-10-16, Asia/Seoul

- **Actor/authority:** agent continued the owner's staging-only “sure deploy now” authorization,
  using existing gh authentication, staging pinned SSH and an already-authenticated regular Chrome
  Vercel session. The owner did not need another login. No new credential, provider registration,
  billing, DNS, firewall, Terraform apply, production release or release-policy change was performed.
- **Publication/hosted gates:** created/assigned/attached backend [PR #11](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/11)
  and web [PR #3](https://github.com/SnowBuddySnow/BoardBuddy_Web/pull/3), both targeting develop.
  Backend [PR CI](https://github.com/SnowBuddySnow/BoardBuddy_Backend/actions/runs/38711408674)
  passed real Docker/MySQL tests and pinned Atlas, with separate Terraform format/test/security CI
  green (no apply). Web [PR CI](https://github.com/SnowBuddySnow/BoardBuddy_Web/actions/runs/38711414176)
  passed. No required review/check was bypassed or policy altered.
- **Merge timing / ambiguous network outcomes:** web merged `2026-10-15T14:16:51Z` to `cb809df`.
  Initial backend GraphQL merge timed out; fresh REST reads confirmed it still open before one
  SHA-pinned REST merge retry. That retry's connection reset, but a follow-up read established it
  **had merged** at `2026-10-15T16:53:55Z` to `0dc68ef`. Agent did not issue another blind merge.
- **Backend before/after:** healthy previous revision `2b77889` → healthy `0dc68ef2887d8f88dac3fdd09f90695bfb45ea71`.
  [Staging run 38772811402](https://github.com/SnowBuddySnow/BoardBuddy_Backend/actions/runs/38772811402)
  passed all post-merge verification/build/deploy steps; finished `2026-10-15T17:07:46Z`.
  New tag `ghcr.io/snowbuddysnow/boardbuddy-backend:stg-0dc68ef2887d8f88dac3fdd09f90695bfb45ea71`,
  observed RepoDigest `sha256:b3968348177bdae0615e3e340fe09eded6c6dac4c1dc1f15e42c85df14464b2c`.
- **Database evidence:** read-only preflight and saved deployment plan both report schema synced/no
  changes; desired SQL hashes match before/after. Verified new pre-deploy gzip backup integrity,
  12,534 bytes, mode 0600, exact path
  `/opt/boardbuddy/backups/pre-deploy-0dc68ef2887d8f88dac3fdd09f90695bfb45ea71.sql.gz`.
  Stable MySQL volume and Hibernate validate preserved. Routine release executed backup/dry-run/
  no-change apply/convergence; no structural/data transformation or database restore was performed.
  This proves gzip integrity, **not a restore drill or independent/off-device recovery**.
- **Frontend before/after:** merge/post-merge CI succeeded, but automatic Vercel deployment was not
  observed; live staging remained `b2c5a36`. In regular Chrome agent selected project `board-buddy`,
  Create Deployment, develop; UI resolved exact `cb809df` and **Preview**, then agent created one
  Preview deployment. [Vercel 3Xhet9fFSHg4SjNwh2oGznFfkhcf](https://vercel.com/ijake-16s-projects/board-buddy/3Xhet9fFSHg4SjNwh2oGznFfkhcf)
  is Ready, source develop/cb809df, created `2026-10-15T17:21:56Z`; GitHub deployment `7099510926`
  reports success. Existing aliases include `stg.boardbuddy.kr`, branch alias and generated
  `board-buddy-rekipd2pn-ijake-16s-projects.vercel.app`. No production promotion/domain edit occurred.
  Missing automatic deployment trigger remains unresolved; integration settings were not modified.
- **Live smoke:** public API UP and exact revision, correct-origin CORS 200 with allow-credentials,
  unrelated-origin CORS 403. New public frontend bundle `index-BX-Ko-ob.js` contains the event fixes,
  `v1.0.0+cb809df` and staging API URL, not production API. An isolated 390×844 Chrome session
  loaded/reloaded landing, displayed matching revision, had no console errors and initialized Kakao
  SDK. Screenshot retained locally under web `output/playwright/staging-release/`; dashboard proof
  captured in chat. No authenticated journey, event mutation, provider message or payment was run.
- **Correction/limits:** source inspection confirms current Kakao SDK token login does not consume
  the runtime redirect-URI field. Production-host redirect flags remain a configuration follow-up,
  **not proven login failure**. Real login/domain authorization, onboarding/refresh, real scheduler,
  organizer/applicant/private-answer/payment-state journeys and Safari acceptance still need
  designated owner-approved staging accounts. SDK initialization is not a successful login.
- **Rollback:** previous backend tag `stg-2b7788906166b876934f53816f5f793ced65a657`, RepoDigest
  `sha256:1d90fdda7b9e57019526728917b3d790c8fb3680dba74f038565278d79fad661`.
  Normal deployment pruning removed the old local image; pull from registry is required. Prior
  Vercel Preview `Bcmq1hxiFRAWrKDeF2jA522kiUMw` / `b2c5a36`. No rollback or database overwrite
  was performed. Preserve new consent/payment data during any separately approved recovery.
- **Unchanged production:** backend main ref `23e7075`, public production revision `2f8c2e1`;
  web main `7d1fd37`, Vercel production deployment `2PYH7MdecCbg3E4X8T2TVFfpKca6` retained.
  Original owner-dirty checkouts remain unchanged; only new release worktrees were committed/pushed.
  Retain them for follow-up; do not reset originals or reuse their leftover copies as a new release.
- **Decision/follow-up:** staging deployment complete; production promotion **NO-GO pending
  acceptance and separate approval**. Complete B01–B09 with designated accounts; no real SMS/email
  or payment without specific approval. Record this follow-up on docs-only branch
  `docs/staging-release-record` from deployed `0dc68ef`; docs-only develop merge is excluded from
  application deployment. Current record does not approve future mutations or unattended monitoring.

### 13. Approved synthetic staging fixtures and creation-flow failure — 2026-10-18, Asia/Seoul

- **Actor/authorization:** owner signed into regular Chrome staging; agent verified authenticated
  management navigation and page-reload persistence. Owner approved a labelled staging-only test
  group/events using that account, with no messages, real payments or existing-data changes:
  **“sure Also plan the scenario tests.”** No account provisioning, role grants, production action,
  provider/credential/policy change, database write outside the application, or redeployment inferred.
- **Local plan:** using the branch-starter skill, agent fetched/fast-forwarded clean local develop
  to `d4f3b19`, then created `test/staging-event-acceptance`. Added the
  [18-group scenario plan/evidence](../../docs/staging-event-scenario-tests-2026-10-18.md), with ordered
  P0/P1/P2 cases, roles, fixtures, pass criteria, stop/reaction rules and historical CI vs LIVE labels.
  Original dirty checkouts retained. No commit/push/PR was performed in this acceptance phase.
- **Baseline:** staging backend info still `0dc68ef`, health UP; frontend serving `cb809df` assets.
  Current account initially listed no host groups/managed events. No developer override or token
  impersonation was enabled. Owner-selected H was used only through normal application controls.
- **Live create 1:** group `STG-TEST-20261018 Event Acceptance`, ID **2**, created once. The group
  member page confirms H is owner with a crew-backed membership. The list badge incorrectly says
  manager; recorded as a minor display defect, not an authorization change. No other member invited.
- **Live create 2:** prepared `STG-TEST-20261018 A01 Instant`: general audience, LINK_ONLY, INSTANT,
  capacity 2, October 25 18:00–20:00 Korean time, no real meeting/payment/chat. Synthetic response
  preview contains one required acknowledgement explicitly not a legal agreement and one optional
  synthetic text item, 10-minute window; refund notice explicitly says no payment/legal obligation.
  Blank required fields were rejected client-side. No real waiver was accepted.
- **Failure/after:** one save workflow returned HTTP **500** with “이벤트 등록에 실패했습니다.”.
  Agent did not resubmit. List/detail inspection found a DRAFT, not no event. A narrowly scoped
  READ ONLY database query for group 2/exact synthetic title confirmed event **1 / EV-5W39RNZG**,
  version 1, DRAFT, 0 participants, NULL consent window / 0 items, refund policy configured. No new
  event was opened, duplicate created, test application submitted or existing event edited.
- **Diagnosis:** bounded staging application-log review emitted only sanitized exception metadata:
  Hibernate StaleStateException, expected update row count 1 but 0, `events ... id=? and version=?`.
  The frontend create/edit flows concurrently call consent and refund configuration with Promise.all;
  both backend transactions update the same versioned event. This explains the partial save/race.
  Added planned real-backend UI, deferred-promise, partial-failure/resume and concurrent-config
  regression requirements. No application fix, lock removal, live SQL repair or deployment performed.
- **Credential/data handling:** reused existing pinned SSH key for bounded diagnostics; on-host
  MySQL application credentials stayed inside the container for the read-only query and were never
  printed. No JWT/key/OTP copied or new credential created/rotated. Query returned only this synthetic
  event's IDs/status/counts/flags; no private answers or personal contact data. Native Chrome capture
  failed once; extension screenshots worked. No app restart or security/permission change attempted.
- **Evidence/retention:** generated sanitized screenshots and synthetic form JSON remain under web
  `output/playwright/staging-acceptance-20261018/` (ignored). The text plan/ledger are local/uncommitted
  until publication is authorized. Browser remains on staging for handoff. Keep group 2/event 1 as
  exact regression fixtures; do not hard-delete or overwrite consent/payment evidence as cleanup.
- **Decision/follow-up:** positive host configuration **FAILED**, downstream applicant/capacity/
  expiry/privacy acceptance blocked. Fix and regress coordinated configuration saves plus partial
  DRAFT recovery; verify event 1 before continuing with separate approved A1/A2/outsider accounts.
  No fresh fix/redeployment or production launch approval is granted by this evidence entry.

### 14. Approved configuration-save fix — 2026-10-18, Asia/Seoul (PR #13 preparation snapshot)

- **Actor/authority:** following entry 13, agent asked to fix the save race, add regression tests,
  and deploy the verified patch to staging; owner answered **“sure continue”**. Owner separately
  approved **“Yes—create and merge staging fix PRs”** into develop after checks pass. No main merge,
  production deployment, provider/policy/credential/schema change, real message/payment, or account
  provisioning was authorized. Existing approved synthetic fixture scope is retained.
- **Isolation/before:** backend plan branch renamed to `fix/event-configuration-save`, preserving
  local notes from develop `d4f3b19`; frontend clean develop fast-forwarded to `cb809df` and a new
  `fix/event-configuration-save` created. Owner-dirty original checkouts untouched. No issue number
  invented. Application/schema/deployment instructions and full ledger read before live operations.
- **Prepared change:** frontend create/edit share sequential event → consent → refund saves, keep
  the returned draft identity before later requests, suppress overlapping submits, retain inputs on
  failure and block blind new-event retries when a POST result is unknown. The three endpoints are
  still separate transactions, not falsely described as all-or-nothing. After reload/leaving, use
  the saved draft's editor. Backend retains `@Version` and returns sanitized HTTP 409 for optimistic
  conflicts; SQL/entity values are not exposed. No data repair through SQL or automatic create retry.
- **Local verification:** backend `test` passed **127 unit tests**; isolated native MySQL 8.4
  `integrationTest bootJar` passed **75 integration tests**, no failures/errors/skips. Added exact
  partial-DRAFT reconciliation plus five repeated concurrent configuration runs; statuses must be
  200/409, never 500. MVC tests deterministically assert both JPA/Spring conflict mappings and
  unchanged validation/authorization behavior. Frontend **87 tests** passed, including eight actual
  rendered create/edit-form cases and seven deferred-transport tests. jsdom is development-only.
  Initial test-fixture selector/type errors were corrected, not waived. Build/lint/hosted gates
  remain to be recorded before release. Native runner removed only its own disposable MySQL data.
- **Deployment constraints:** desired SQL/Atlas/Compose/release script unchanged; stable volume,
  Hibernate validate and backup/dry-run/convergence/health ordering remain mandatory. Existing gh
  auth and pinned staging SSH will be reused; no new secret value/scope/expiry. Live before-state
  remains backend `0dc68ef` / web `cb809df`, event 1 partial DRAFT, group 2, zero participants.
- **Pending:** commits/PRs, hosted checks, staging merge/deployment, exact revision/health/backup
  evidence, normal-UI repair of event 1 and fresh DRAFT creation check. Approval/prepared code is
  not deployed success. Production remains NO-GO pending all separate acceptance/approval gates.

### 15. Configuration-save staging rollout and host acceptance — 2026-10-18, Asia/Seoul

- **Authority:** same explicit staging-only fix/deploy and checked-PR merge approval from entry 14;
  no production release, new account/role, real message/payment, schema/provider/policy change.
- **Published commits:** backend `f9ac684` safe conflict contract and `a79722f` scenario/operations
  record; frontend `1fa9a7a` ordered saves/recovery/tests. Backend
  [PR #13](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/13) passed
  [hosted Docker/MySQL/Atlas CI](https://github.com/SnowBuddySnow/BoardBuddy_Backend/actions/runs/39110080760)
  and Terraform format/security checks, then merged `2026-10-18T08:10:46Z` into develop
  `306c1c794a2de4fd3ffac35ce4f00e47f2be9989`. No protections/checks bypassed. Staging
  [deployment run](https://github.com/SnowBuddySnow/BoardBuddy_Backend/actions/runs/39110449634) succeeded,
  completed `2026-10-18T08:22:43Z` (17:22:43 Korean time).
- **Frontend publication:** [PR #4](https://github.com/SnowBuddySnow/BoardBuddy_Web/pull/4) passed
  [PR CI](https://github.com/SnowBuddySnow/BoardBuddy_Web/actions/runs/39110107685), merged at
  `2026-10-18T08:07:06Z` to `120f70a9fd08e09c2c30f5ea77753127141ac6ea`; post-merge CI passed.
  Vercel automatic triggering again was not observed. Agent created Preview from verified develop
  reference; deployment `YPZiypNN584BdQQry91U9EXZudvR` Ready, GitHub deployment `7151852602`.
  Before live fixture writes, review caught missing spacing around the new disabled fieldset.
  Corrected only the two wrapper classes in `cc9a718`; [PR #5](https://github.com/SnowBuddySnow/BoardBuddy_Web/pull/5)
  passed PR CI, merged `2026-10-18T08:11:45Z` to `720d6af0c7506c8e666e42d4b5289b1142e2d660`;
  [post-merge CI](https://github.com/SnowBuddySnow/BoardBuddy_Web/actions/runs/39110510124) passed.
  Created one further explicitly Preview/develop deployment from that exact SHA:
  [As1KCaoKe4ddPXqrS9G37LcpLVbY](https://vercel.com/ijake-16s-projects/board-buddy/As1KCaoKe4ddPXqrS9G37LcpLVbY)
  Ready at `2026-10-18T08:13:25Z`, 25-second build; GitHub deployment `7151897202`.
  UI confirms existing stg/develop/generated aliases. Public asset `index-JJgbleg3.js` contains
  `1.0.0+720d6af`, the staging API URL and ambiguous-create recovery text, not the production API URL.
  Production Vercel deployment/domain settings not changed. Original dirty checkouts untouched.
- **Preflight:** existing pinned staging SSH verified old backend immutable tag `stg-0dc68ef` healthy.
  Initial schema path lookup used a non-existent source-tree path and failed read-only; corrected to
  `/opt/boardbuddy/schema-current`, the release script's actual immutable-schema pointer. All five
  live SHA-256 values match candidate SQL. Fresh Atlas apply **--dry-run only** reported schema synced,
  no migration. Existing on-host app credentials stayed remote/in-memory, never printed or copied.
  Atlas may use its disposable dev database; no shared schema/data apply, user grant or restore in
  this preflight. Schema/Compose/Atlas/release script and stable volume remain unchanged.
- **Validation:** local 127 backend unit / 75 real-MySQL integration / 87 web tests; no failures or
  skips. Web build/typecheck/lint passed, eight existing hook warnings and bundle-size warning
  remain. Full web tests and typecheck rerun after wrapper correction passed. Host session still
  survives a frontend reload, existing fixture remains the only DRAFT with 0/2 participants.
- **Backend verified after:** public revision `306c1c794a2de4fd3ffac35ce4f00e47f2be9989`, health UP,
  Docker healthy, immutable tag `ghcr.io/snowbuddysnow/boardbuddy-backend:stg-306c1c794a2de4fd3ffac35ce4f00e47f2be9989`,
  observed RepoDigest `sha256:65e9d3c47e5c6c462f3852e90b161995aff5782e868030ca258fab11d6f95469`.
  First read-only postcheck stopped while Docker still said starting although public health had
  become UP; agent waited, did not redeploy, then verified healthy. MySQL remained healthy without
  restarting; stable `boardbuddy_backend_db_data` mount unchanged. Gzip integrity verified for
  `/opt/boardbuddy/backups/pre-deploy-306c1c794a2de4fd3ffac35ce4f00e47f2be9989.sql.gz`, 12,996 bytes,
  0600, preceding the fixture writes below. Saved Atlas plan empty; schema-current points to this
  revision and all five hashes remain identical. No schema transformation or database restore.
- **Smoke distinction:** exact staging API preflight `/api/auth/social/kakao`, OPTIONS/POST headers,
  returns 200 + exact allow-origin + allow-credentials; unrelated origin returns 403. An initial
  GET probe to public actuator health returned 200 without allow-origin for either Origin; that is
  not the API CORS preflight contract and was not counted as API-origin enforcement evidence.
- **Live repair:** after deployment success/health, agent saved exact synthetic event 1 once through
  its normal editor, retaining title/Korean dates/general/LINK_ONLY/INSTANT/capacity 2/DRAFT and
  synthetic refund notice. Added the originally intended two OTHER items: required test-only
  non-binding CHECKBOX acknowledgement and optional TEXT with no personal/medical/payment/contact
  data. Success feedback and re-fetched dashboard response columns confirmed persistence. No
  deletion/recreation, SQL repair, role bypass, OPEN transition or participant action.
- **Fresh create:** agent created `STG-TEST-20261018 A02 Approval` once through the normal form,
  group 2, same October 25 18:00–20:00 Korean times/general/LINK_ONLY/capacity 2, APPROVAL_REQUIRED,
  same explicit TEST ONLY items/notice/window. Success feedback, then dashboard showed both response
  columns. New event **2 / EV-9FXAXQ5X**. This tests creation, not applicant consent/host approval.
- **Persistence/evidence:** scoped READ ONLY metadata for these two titles/group confirms both
  DRAFT/version 2, two items, 10-minute window, configured notice, zero participants. Full browser
  reload/reopened management lists exactly A01 and A02 at 0/2. Captured browser error count after
  final reload: 0. Screenshots retained locally under web
  `output/playwright/event-save-fix-20261018/`; no private tokens/answers exported. Neither draft
  opened and no real payment/email/SMS/chat, new account/member/role, credential/policy/provider
  change or production mutation occurred.
- **Rollback/follow-up:** prior backend tag `stg-0dc68ef2887d8f88dac3fdd09f90695bfb45ea71`, RepoDigest
  `sha256:b3968348177bdae0615e3e340fe09eded6c6dac4c1dc1f15e42c85df14464b2c`; prior Vercel Preview
  `3Xhet9fFSHg4SjNwh2oGznFfkhcf` / `cb809df`. Registry availability/compatibility must be checked
  for an authorized rollback; preserve newer participant/consent/payment data, never restore old
  DB as an application rollback. No rollback/restore performed. Applicant A1/A2 and other-role
  sessions, Safari/two-zone host editing, real scheduler/privacy/provider/restore/alert gates remain
  pending. Minor group-role badge defect F02 and missing Vercel auto-trigger remain unresolved.
  Owner asked about existing distinct test accounts; no answer/access scope inferred. Production
  remains NO-GO. Post-release documentation on `docs/event-save-release-record` awaits publication.

### 16. Owner defers live multi-account acceptance — 2026-10-19, Asia/Seoul

- **Actor/authority:** following an explanation that browser profiles do not create new Kakao or
  BoardBuddy identities, owner said **“so just skip this part”**. Agent scopes this to the live
  extra-account/applicant portion of the staging scenario run, not all tests or production approval.
- **Record change:** local scenario matrix STG-04–12 and account-dependent portions of STG-13/15
  now say **SKIPPED-OWNER**, not LIVE-PASS; corresponding B01–B07 applicant/cross-role portions are
  explicitly deferred. Host/device/routing/provider/recovery checks not covered by this request
  remain pending. Existing 127 unit / 75 MySQL integration / 87 web results are historical automated
  evidence; no tests were rerun or converted into live passes during this documentation change.
- **Risk/boundary:** live applicant consent/approval, last-seat races, real scheduler expiry,
  privacy/role separation, cancellation/reapply and evidence-retention journeys remain unverified.
  No new account, role grant, test-login bypass, token impersonation, fixture OPEN/delete, provider
  message/payment, deployment, schema/infrastructure change or production action. Retain group 2
  and both existing test DRAFTs; do not ask for extra Kakao logins for this skipped phase.
- **Publication context:** prior verified release record [PR #14](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/14)
  merged into develop at `2026-10-19T13:42:07Z`, revision `b22029522c25576bad24dfbd84a817580d595565`,
  after all checks passed. It was documentation-only and did not start an application deployment;
  staging remained backend `306c1c7` / web `720d6af` at the preceding read-only smoke check.
  This new skip-decision update is **local/uncommitted**, not yet a published PR or release change.
- **Next gate:** continue only other authorized checks or preparation; explicit production approval
  and review of remaining risks are still required. Skipping execution is not a production risk sign-off.

### 17. Remaining single-account readiness checks — 2026-10-19, Asia/Seoul

- **Actor/authority:** owner said **“continue”** after the skip decision. Agent performs existing
  H-session navigation, signed-out public HTTPS checks and local validation. No production,
  additional applicant identity, message/payment, security-policy or recovery mutation inferred.
- **Code/record:** freshly fetched develop `b220295`; created `docs/remaining-staging-readiness`
  while preserving the three existing documentation edits. Backend application remains `306c1c7`,
  frontend `720d6af`. Original dirty worktrees and app code unchanged.
- **Live read-only evidence:** health/info UP/200 and exact revision; expected frontend asset and
  staging-only API target; API preflight allows staging and rejects unrelated origin 403. Thirteen
  unauthenticated event/dashboard GETs all return 401, including consents, participants, payment
  policies and chat access. No cookies/tokens supplied, response bodies discarded. This does not
  certify authenticated cross-account/role isolation.
- **UI:** A01 detail/editor loads saved synthetic items/window/notice/times without any save.
  Authenticated full reload/management navigation works after permissions finish loading. Mobile
  Home at 390×844 has no horizontal overflow; F03 records its Operations Center button returning
  to Home without a lasting desktop-only explanation. Viewport override reset. Desktop-only
  management is intentional, not a bypass; mobile editor/Safari/two-zone acceptance is not passed.
- **Local validation:** all 87 frontend tests, typecheck, 13 timestamp tests in each LA/Seoul zone,
  Node 24.19.0 (not a new Node 22 CI run). Both existing deployment/backup smoke scripts pass with
  local fakes. No backend unit/MySQL rerun, fresh Atlas plan or live backup/restore performed.
- **Recovery review:** existing application rollback references retained; actual registry access,
  isolated database restore, off-device recovery identity and alert delivery remain unverified.
  No private backup copied/decrypted, R2 service installed/started, paid service or monitor created.
  `docs/r2-backups.md` still limits R2 database backups to production; do not install its timer or
  production credentials on staging. Terraform-state recovery is not database recovery.
- **Publication/status:** documentation-only commit/PR/merge approval requested; pending. These
  edits remain local and uncommitted. No push/deployment in this follow-up. Docs/infra-only paths
  are excluded from application push deployment; PR checks still apply. Continue to require exact
  publication authority and separate production/remaining-risk review, not a blanket “ready”.

### 18. Local readiness defect fixes — 2026-10-19, Asia/Seoul

- **Actor/authority:** owner said **“fix all issues.”** Agent implements confirmed frontend
  defects on isolated `fix/staging-readiness-issues`, fresh develop base `720d6af`. Backend evidence
  stays on `docs/remaining-staging-readiness` (`b220295` base). Original dirty worktrees preserved.
- **Fixes:** F02 neutral group badge rather than invented role; F03 persistent desktop-required
  guidance; F04 Korean-time opening/list/editor/manager consistency. Correct eight hook warnings,
  obsolete editor loads, duplicate initial calendar reads and day-cache refresh after reservation
  writes. Lazy-load heavier screens with safe loading/failure recovery. Enforce warning-free lint
  and 500,000-byte JS chunk budget. No API, backend code, desired SQL, dependency/lockfile or
  deployment/security-policy modification.
- **Verification:** 128 tests in each full LA/Seoul run; typecheck, zero-warning lint, build/budget
  pass using Node 24.19.0. Largest JS 402,648 bytes (roughly 794 KB before); no measured mobile
  latency claim. New Node 22 CI not yet run. Local real-Chrome synthetic simulation at
  `127.0.0.1:4173`, API target `127.0.0.1:9`: persistent mobile guidance/return and neutral group
  card verified. Local simulation reset, viewport override reset, tab closed and owned server
  stopped; existing staging login retained for an approved later check. Local ignored screenshots
  under web `output/playwright/staging-readiness-fixes-20261019/`. No real Kakao login or account.
- **Record:** web `docs/staging-readiness-fixes-2026-10-19.md`, backend scenario/release gates
  updated. Preserve initial observations and SKIPPED-OWNER decisions; local fixes are not LIVE-PASS.
  Prior staged backend/web and both unopened synthetic DRAFTs were not mutated by this work.
- **Publication/next gate:** commit, checked PRs into develop and frontend staging release approval
  requested; pending. All new code/evidence remains local/uncommitted. No push/merge/deployment,
  new access, secret extraction, provider message/payment, private-backup download/decryption,
  restore, alert installation/delivery, infrastructure or production action. Missing Vercel trigger,
  recoverability/rollback access, provider scope, Safari/live two-zone/session-interruption checks,
  staffed support and explicit skipped-journey risk review remain open. Do not represent the broad
  fix request as production approval or authority to change credentials, access, billing or DNS.

### 19. Approved readiness publication and frontend staging release — 2026-10-20, Asia/Seoul

- **Actor/authority:** after the focused request to commit fixes/evidence, create and merge checked
  PRs into develop and release the frontend to staging, owner answered **“continue.”** This scope
  does not approve production, infrastructure/settings/credential changes, messages/payments,
  private-data recovery or revival of the skipped multi-account tests. Entries 16–18 retain their
  earlier pre-publication snapshots; their pending/local statements are not the latest status.
- **Frontend publication:** clean release checkout, explicit 28-file commit
  `5c917f8298a509b005f78ce9cc0fccf0d01becaf`, **`fix: resolve staging readiness regressions`**.
  Repeated full local 128-test LA/Seoul runs, typecheck, zero-warning lint, build/budget/whitespace
  pass. No unrelated user edits staged. Published and assigned
  [web PR #6](https://github.com/SnowBuddySnow/BoardBuddy_Web/pull/6) to `ijake-16`, target develop.
- **Hosted verification/merge:** Node 22 [Web CI 39273596421](https://github.com/SnowBuddySnow/BoardBuddy_Web/actions/runs/39273596421)
  passed on exact head `5c917f8`. Rechecked all PR checks; merged with exact-head guard, no admin
  override, at `2026-10-19T15:07:40Z` (**00:07:40 October 20 KST**). Merge revision
  `9f684d9de96f6a15fba1906e8473a48c9d7a503d`. No main merge or production promotion.
- **Release status:** merged code is not yet verified as deployed. Latest GitHub deployment metadata
  at the initial post-merge check remains staging Preview `720d6af` / object `7151897202`; no
  automatic new Vercel deployment observed then. Existing regular-Chrome Vercel session reused
  for staging-only release preparation; no login credential extracted or integration policy edited.
  Verify any new Preview source/revision, existing staging aliases and affected routes before
  marking release complete. Preserve previous Preview `As1KCaoKe4ddPXqrS9G37LcpLVbY` as rollback reference.
- **Verified frontend release:** after successful post-merge [CI 39275210202](https://github.com/SnowBuddySnow/BoardBuddy_Web/actions/runs/39275210202)
  (128 tests, lint/typecheck/build/budget), created exactly one manual develop Preview through the
  existing Chrome Vercel session. [CNgDqBYb8fhvcMJaFvNPSiM7kZNV](https://vercel.com/ijake-16s-projects/board-buddy/CNgDqBYb8fhvcMJaFvNPSiM7kZNV)
  is Ready, displayed creation **2026-10-20 02:52:40 KST**, duration **22s**. Source `9f684d9`,
  environment Preview, existing `stg.boardbuddy.kr`, develop and generated aliases verified.
  GitHub deployment **7180863321**, success, UTC metadata `2026-10-19T17:52:41Z`. No production,
  domains/settings, integrations, environment values or project-access changes.
- **Served-artifact/API acceptance:** `index-BzvLoz5g.js`, **402,613 bytes**, `1.0.0+9f684d9`,
  staging API target present/production target absent; five selected lazy route assets 200.
  Backend health UP/revision `306c1c7` unchanged; 13 anonymous event/dashboard GETs 401, actual API
  preflight staging-origin 200/exact origin+credentials and unrelated-origin 403. Initial diagnostic
  regex overmatched EventDetail inside DashboardEventDetail; corrected extraction confirmed all
  five real chunks. No missing-asset application failure was established.
- **Real H browser acceptance:** reload/session works; actual group 2 card uses neutral wording
  (F02). At 390×844 the Operations Center entry stays on desktop-only guidance; Home return and
  entry again work (F03), document/scroll width 390. Override reset. Existing A01 detail and two
  response columns load; editor has three 한국 시간 labels, saved October 25 18:00–20:00 inputs and
  synthetic notice; Cancel without save. Final list exactly A01/A02 DRAFT, 0/2 each; captured browser
  errors 0. No applicant actions, config/status saves, private reveal/export or full session trace.
- **Documentation publication:** explicit three-file commit `187fcf4a85b6cc48901c5d62d4f96516682c33f9`,
  **`docs: record staging readiness checks and approved fixes`**, published/assigned
  [backend PR #15](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/15), target develop.
  Initial [backend CI 39294697923](https://github.com/SnowBuddySnow/BoardBuddy_Backend/actions/runs/39294697923)
  and [Terraform/security CI 39294697716](https://github.com/SnowBuddySnow/BoardBuddy_Backend/actions/runs/39294697716)
  passed; Build & Deploy deliberately skipped for the PR. This verified-release follow-up is
  appended before final checked merge; final commit/check/merge identities are auditable in the PR
  timeline rather than inventing the document's own future merge hash/time. Application push trigger
  excludes these three docs/infra-ledger paths. No backend application/schema/deploy operation.
- **Evidence/remaining boundary:** local ignored screenshots under web
  `output/playwright/readiness-release-20261020/`: Vercel Ready/source/aliases, neutral group,
  mobile guidance and two unchanged DRAFTs. Backend application, desired SQL/Atlas, MySQL volume,
  backup, fixtures, accounts/roles, messages/payments, providers, credentials, DNS/firewalls and
  production unchanged. No restore or paid/monitor service installed. Missing Vercel auto-trigger,
  recovery/alerts/provider/Safari/live two-zone/session-interruption and skipped journeys remain
  open. Hosted web CI also warns that checkout/setup-node v4 use a deprecated Actions runtime
  forced to Node 24; separate maintenance follow-up, not an application lint failure. Production NO-GO.

### 20. Session-recovery fix and verified frontend staging release — 2026-10-20, Asia/Seoul

- **Actor/authority:** agent continued local readiness fixes after owner said **“continue”**. After
  a focused request to commit, create/merge a checked develop PR and release to staging, owner said
  **“is it ready for deployment? if yes, deploy”**. Agent explicitly scoped this to frontend staging,
  not main/production, infrastructure/access/credential changes or skipped live applicant tests.
- **Isolation/code:** clean web release checkout, branch `fix/session-recovery-scenarios` from
  develop `9f684d9`. Explicit four-file commit `f01f1ee435a307fd9d7ef015cd31d5f7458f84c5`,
  **`fix: harden session recovery and stale request handling`**. Shared per-session refresh with
  one auth replay per caller; retain recovery credentials on transient interruptions; prevent stale
  completion from reviving logout or overwriting/clearing a newer login. Preserve explicit Kakao
  credentials, validate complete token pairs, configure a 15-second refresh timeout. No automatic
  replay of transport-failed writes. No dependency/lockfile, backend/API/schema or policy change.
- **Local evidence:** first 18 synthetic adapter cases reproduced 11 failures sharing several
  causes, not 11 independent defects. Final 27 new scenarios; complete **155 tests / 13 files**
  pass in both LA/Seoul using Node 24.19.0. Typecheck, zero-warning lint, production build, every-JS
  budget and whitespace checks pass; local largest chunk 403,284 bytes. All credentials/data in
  those tests synthetic; no network or real account. Timeout configuration/error path is tested,
  not actual browser timeout timing. Candidate snapshot in web `docs/session-recovery-scenarios-2026-10-20.md`.
- **Publication/merge:** created/assigned/attached [web PR #7](https://github.com/SnowBuddySnow/BoardBuddy_Web/pull/7)
  to `ijake-16`, develop target. Hosted Node 22 [PR CI 39339443557](https://github.com/SnowBuddySnow/BoardBuddy_Web/actions/runs/39339443557)
  passed all 155 tests/typecheck/lint/build/budget. Exact-head guarded merge, no admin override,
  at `2026-10-19T23:07:28Z` (**08:07:28 October 20 KST**), revision
  `c1fa9afe9eaaa9eedf751bb41945711fc9fa5500`. [Post-merge CI 39339581333](https://github.com/SnowBuddySnow/BoardBuddy_Web/actions/runs/39339581333)
  also passed 155 tests; largest CI chunk 403,134 bytes. Node's punycode deprecation is tooling
  follow-up, not an application lint failure. No check/policy bypass or main merge.
- **Deployment:** no new automatic Vercel deployment appeared after merge; existing regular Chrome
  session reused. Selected develop and verified exact `c1fa9af` plus Preview in the create form,
  submitted once. [2VbSPNomE21Bn844aL9PApLCvLR8](https://vercel.com/ijake-16s-projects/board-buddy/2VbSPNomE21Bn844aL9PApLCvLR8)
  Ready, displayed creation **2026-10-20 08:08:39 KST**, duration **14s**. Existing aliases
  `stg.boardbuddy.kr`, develop alias and `board-buddy-bxgwpib24-ijake-16s-projects.vercel.app`
  verified. GitHub deployment **7187163582**, Preview/success, UTC metadata `2026-10-19T23:08:40Z`.
  No production promotion, integration/environment/domain setting or new credential.
- **Public acceptance:** staging entry `index-CCo-iViE.js`, **403,249 bytes**, version
  `1.0.0+c1fa9af`, staging API URL present/production API URL absent. Five selected lazy route
  assets return 200 with JavaScript content types. Backend still `306c1c794a2de4fd3ffac35ce4f00e47f2be9989`,
  health UP. Thirteen anonymous event/dashboard GETs return 401 with no cookie/token and discarded
  bodies. Actual Kakao API CORS preflight accepts staging with exact origin/credentials and rejects
  unrelated origin 403/no allow-origin. No OAuth POST or real message/payment.
- **Authenticated read-only smoke:** existing H session survived full reload; normal management
  navigation, exact A01 detail and both synthetic response columns load. Final list still exactly
  A01/A02 DRAFT, zero of two participants each, October 25 18:00 GMT+9. No config/status save,
  OPEN/join/approval, privacy reveal/export, new account/role or fixture deletion. Captured browser
  error count 0. No authentication storage/headers copied or simulated live expiry/network change.
  Screenshots are ignored under web `output/playwright/session-recovery-release-20261020/`.
- **Record/unchanged boundaries:** prepared this ledger/readiness update on separate
  `docs/session-recovery-release` from backend develop `7adf2d2`. Earlier backend record PR #15
  is confirmed merged at `2026-10-19T18:24:00Z`; no backend application redeployed. This follow-up
  requires checked docs-only publication; final commit/CI/merge identities belong to its PR timeline.
  Docs/infra-only push paths exclude application deployment. Original dirty worktrees preserved.
  Reused existing gh/browser sessions only; no secrets read/created/rotated or scope/expiry change.
- **Rollback/decision:** prior staging frontend Preview `CNgDqBYb8fhvcMJaFvNPSiM7kZNV` / `9f684d9`
  retained; no rollback performed. No database recovery is needed for a frontend-only rollback;
  never overwrite participant/consent/payment data. Backend image/volume/backup/Atlas unchanged.
  Verified main refs remain web `7d1fd37` and backend `23e7075`; no production operation. Genuine
  browser expiry/interruption/background recovery, Safari/two-zone/performance, approved isolated
  restore/off-device key, registry access, alerts/provider delivery and staffed support remain open.
  Owner-skipped live journeys remain SKIPPED-OWNER; missing Vercel trigger remains undiagnosed.
  **Staging release complete; production NO-GO.**

### Staging safeguard release requested — 2026-10-22, Asia/Seoul (publication pending)

- **Actor/authority:** owner requested **“deploy to stg and audit”** after local reservation-hold,
  event and mobile regressions passed. Scope is checked develop publication, backend-first staging
  release, Vercel staging and deployed audit. No main merge/production release, recruitment,
  infrastructure/secret/policy change, new identity/role, real message/payment or skipped applicant
  execution is inferred. Earlier production-day/audit records remain preserved in the older local
  staging-release checkout; this entry does not overwrite or claim to republish those records.
- **Prepared:** backend application commit `998896d`, `fix: enforce reservation hold and event
  admission guards`; web commit `982857d`, `fix: hold season reservations and harden mobile event
  flows`. Isolated `fix/browser-audit-guards` branches; original dirty worktrees and untracked older
  frontend screenshots preserved. Local evidence: 130 backend test-task + 81 real-MySQL integration
  tests, 180 frontend tests in UTC/LA, typecheck/lint/build/budget and five-width synthetic browser
  checks. Desired SQL/Atlas/Compose/workflow/release scripts unchanged; stable volume and normal
  backup/dry-run/apply/convergence/image/health ordering remain mandatory.
- **Fresh read-only baseline:** staging API healthy at
  `306c1c794a2de4fd3ffac35ce4f00e47f2be9989`; production API healthy at
  `efa8ee536267524edc78db546b745b4bb73cb80d`. Neither application was redeployed in preparation.
- **Blocker:** GitHub CLI login returns HTTP 401; private backend fetch did not complete. Connected
  GitHub integration can read its profile but returns 404 for this private repository. No token
  extraction, new access, permission expansion or authentication-policy bypass attempted. Owner
  asked to reauthenticate the existing CLI; terminal-panel open request queued, not assumed open.
- **Status/follow-up:** local release documentation is being packaged; no push, PR, merge, hosted
  deployment, live fixture mutation or deployed-patch audit completed. Restore existing GitHub auth,
  refetch/review both remote branches, run hosted gates and release only staging. Backend guard
  must precede UI hiding. Rolling back to an unguarded backend can reopen reservations; preserve
  the hold and newer consent/payment data. See [release/audit record](../../docs/staging-guard-release-2026-10-22.md).
- **Correction/continuation:** after owner pointed out that existing resources should be reused,
  regular-browser access to the private repository was verified. Develop head is `5cf0279`; an
  isolated feature branch was created from it. CLI refresh of its existing broad grant was blocked
  by automated action review and canceled; no replacement token or additional access authorized.
  Extension upload required file access that was not enabled; native picker interaction failed and
  its owned tab was closed. Publication proceeds through the normal repository editor, not credential
  extraction or an authentication-policy bypass. Browser commit IDs differ from local prepared IDs;
  exact file-content verification and hosted checks remain required before any develop merge.

### 21. Staging 2 GB compute-only resize preparation (`resize_disk = false`) — code/docs only, 2026-12-21 / 2026-12-22, Asia/Seoul (apply pending)

- **Entry ID / date:** 2026-12-21 19:45 Asia/Seoul (audit & `resize_disk = false` update: 2026-12-22 02:00 Asia/Seoul).
- **Actor:** agent via local Git (`chore/stg-droplet-2gb` branched from `origin/develop` `b84405f`, PR #176).
- **Approval:** owner approved the v1.2 infrastructure target on 2026-12-21 (BoardBuddy Context `#1`
  `PVTI_lADODtAIjs4Btl4OzhTc5GU`) and confirmed **compute-only resizing without 50 GB disk expansion
  (`resize_disk = false`, keeping 25 GB reversible)** on 2026-12-22 (`"50g 빼고 진행해"`).
- **Target and before:** DigitalOcean `staging` Droplet `boardbuddy-stg` (`580147022`, `sgp1`),
  last verified at `s-1vcpu-1gb` (1 vCPU, 1 GB RAM, 25 GB disk, imported `resize_disk = true`) in
  state `boardbuddy/staging/terraform.tfstate`. The live-state table above is intentionally
  unchanged until live resize verification succeeds.
- **Action and after:** prepared Terraform configuration, tests, CI, and runbook updates on branch
  `chore/stg-droplet-2gb` (PR #176):
  - `infra/digitalocean/variables.tf` and `infra/digitalocean/droplet.tf`: added `resize_disk`
    variable (default `true` to keep production zero-drift) wired to `digitalocean_droplet.app.resize_disk`.
  - `.github/workflows/terraform-plan.yml`: passed optional `DO_RESIZE_DISK` (default `'true'`) to
    `TF_VAR_resize_disk`.
  - `infra/digitalocean/terraform.tfvars.example`: set `droplet_size = "s-1vcpu-2gb"` and
    `resize_disk = false`.
  - `infra/digitalocean/tests/adoption.tftest.hcl`, `infra/digitalocean/tests/staging/staging.tftest.hcl`,
    `infra/digitalocean/tests/production/production.tftest.hcl`, and `.github/workflows/terraform.yml`:
    asserted staging `s-1vcpu-2gb` + `resize_disk = false` (directly exercising `terraform.tfvars.example`
    and `backend.hcl.example`) and production `resize_disk = true`.
  - `infra/digitalocean/scripts/plan-summary.jq` and `infra/digitalocean/tests/plan-summary-test.sh`:
    allowlisted `resize_disk` in plan summaries and added regression for
    `size: "s-1vcpu-1gb" -> "s-1vcpu-2gb"` + `resize_disk: true -> false`.
  - `infra/digitalocean/README.md`: documented the approved `s-1vcpu-2gb` + `resize_disk = false`
    cutover sequence, hard `PowerOff` / MySQL backup / graceful-stop / recovery runbook, and
    red-then-green hosted plan expectation while preserving the 2026-09-28 baseline.
  - **Unchanged / not executed yet in this PR commit:** `production.tfvars.example`, live
    DigitalOcean resources, live R2 Terraform state, GitHub `staging` Environment variables,
    credentials, and Grafana Alloy installation.
- **Credential metadata:** none read, created, or rotated. As of 2026-12-22:
  - Production `DO_API_TOKEN` (`599372291`) is **past its recorded 2026-12-07 expiry** (rotation
    status unverified in this turn).
  - Production R2 state key expires **2027-01-05** (upcoming).
  - Staging `DO_API_TOKEN` / `R2` key expiries and exact DO scopes remain unverified until checked
    during cutover.
- **Verification:**
  - Executed locally (PASS): `bash -n scripts/*.sh tests/*.sh`, `tests/plan-summary-test.sh`
    (size + `resize_disk` fixture), `tests/state-canonical-test.sh`, `tests/backup-state-test.sh`,
    and `git diff --check`.
  - Hosted CI (`.github/workflows/terraform.yml` on PR #176): runs `terraform fmt -check -recursive`,
    `terraform init -backend=false`, `terraform validate`, `terraform test`, staging/production
    example tests, provider lock check, and Trivy scan.
- **Risk and rollback:**
  - Pinned `digitalocean` provider `v2.102.0` (`resource_droplet.go:639-690`) calls **`PowerOff`
    (hard power-off)** during resize (`graceful_shutdown` only governs deletion), and MySQL's
    persistent Docker volume (`boardbuddy_backend_db_data`) lives on the root disk. Terraform state
    backups do **not** protect MySQL data.
  - Because `resize_disk = false` preserves the 25 GB root disk, future downsizing back to
    `s-1vcpu-1gb` remains possible via compute-only resize; verify `/opt >= 2 GiB` free space
    remains satisfied on 25 GB before installing Grafana Alloy.
  - Recovery route: take a verified off-device encrypted Terraform state backup
    (`scripts/backup-state.sh`) **and** a separate restorable off-host MySQL backup, then
    gracefully stop the application and MySQL containers before apply. If the host fails to boot
    or MySQL fails to recover, use DigitalOcean's recovery console and restore from the pre-resize
    MySQL backup (and encrypted state archive if state mutation was interrupted).
- **Follow-up (live cutover steps after PR #176 green CI & merge):**
  1. Verify PR #176 hosted CI passes and merge to `develop`.
  2. Pause concurrent staging deploys, verify off-device Terraform state backup + restorable
     off-host MySQL backup, and gracefully stop app/MySQL containers on `boardbuddy-stg`.
  3. Update GitHub `staging` Environment `DO_DROPLET_SIZE=s-1vcpu-2gb` and `DO_RESIZE_DISK=false`,
     then run manual `terraform-plan.yml` (`environment=staging`). Expect a **red run (exit code 2)**
     whose summary shows **in-place `update` only** (`size: "s-1vcpu-1gb" -> "s-1vcpu-2gb"` and
     `resize_disk: true -> false`, 0 create/replace/destroy).
  4. Run manual `terraform apply` from the reviewed revision with a fresh staging `TF_DATA_DIR`,
     exact backend key, verified Droplet ID (`580147022`), and an explicitly updated local staging
     `.tfvars` (`droplet_size = "s-1vcpu-2gb"`, `resize_disk = false`) using a locally saved
     `.tfplan` — **never repeat `terraform import`**.
  5. Verify Droplet identity/IP/size, 25 GB filesystem capacity (`df -h`, `/opt >= 2 GiB`),
     available RAM (`>= 256 MiB`, both Grafana Alloy installer gates), MySQL integrity, container
     startup, API `/actuator/health`, representative staging journeys, and a **final green
     (exit code 0) hosted manual plan**, then append a verified completion entry updating the
     live-state table.

### 22. Verified staging 2 GB compute-only resize (`resize_disk = false`) — 2026-12-22, Asia/Seoul

- **Entry ID / date:** 2026-12-22 02:04–02:09 Asia/Seoul (provider/GitHub UTC: `2026-12-21T17:04:33Z`–`2026-12-21T17:08:47Z`).
- **Actor:** agent via authorized owner CLI (`gh`, `ssh`, local verified `terraform v1.12.2`, `age`).
- **Approval:** owner explicitly authorized compute-only staging resize without 50 GB disk expansion (`"50g 빼고 진행해"`) on 2026-12-22 following Context `#1` decision `PVTI_lADODtAIjs4Btl4OzhTc5GU`.
- **Target and before:** `boardbuddy-stg` (`580147022`, `sgp1`), `s-1vcpu-1gb` (961 MiB total RAM, 116 MiB available, 1,169 MiB swap used, 24G/25G disk with 14G free), `boardbuddy-backend` and `boardbuddy-mysql` healthy.
- **Action and after:**
  1. Merged [PR #176](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/176) into `develop` at `2026-12-21T17:04:33Z` (merge SHA `b65e95e0cfe2d5d550f37c1e16d97118039eee98`, 12/12 PR CI checks green including `DigitalOcean Terraform CI`).
  2. Took and verified pre-cutover backups:
     - Off-host MySQL dump (`0600`): `/Users/jake/.do/stg-db-backups/boardbuddy-stg-20261221T170124Z.sql.gz` (`68,525` bytes, `80` tables, `gzip -t` + `Dump completed` marker verified).
     - Pre-apply encrypted Terraform state (`0600`): `/Users/jake/.do/terraform-state-backups/boardbuddy-droplet-580147022-20261221T170135Z.tfstate.1p8EWRRd.age` (decrypted exact SHA-256 `7b977257d8db8f14f118a619a3a2330be475f4da88b38d5cdcf06237fb46a4d3` verified).
  3. Updated GitHub `staging` Environment variables: `DO_DROPLET_SIZE=s-1vcpu-2gb`, `DO_RESIZE_DISK=false`.
  4. Gracefully stopped `boardbuddy-backend` and `boardbuddy-mysql` (`docker compose stop && sync`, 0 running containers) prior to provider `PowerOff`.
  5. Verified local saved plan summary (`update digitalocean_droplet.app`: `size: "s-1vcpu-1gb" -> "s-1vcpu-2gb"`, `resize_disk: true -> false`, 0 create/replace/destroy) and applied in place (`1m28s`, `Apply complete! Resources: 0 added, 1 changed, 0 destroyed.`).
  6. Started containers (`docker compose up -d`), verified post-apply encrypted state snapshot `/Users/jake/.do/terraform-state-backups/boardbuddy-droplet-580147022-20261221T170719Z.tfstate.da83USud.age` (decrypted exact SHA-256 `9e03e8d14a67de0023aa473731d2fc6fbdb7f0fdd5eb5c7732c444ad44bf969b` verified), local zero-drift plan (`exit 0`), and hosted zero-drift plan ([Run #50854036597](https://github.com/SnowBuddySnow/BoardBuddy_Backend/actions/runs/50854036597), `success` in 12s).
  - **Unchanged boundaries:** `boardbuddy-prod`, production Terraform state/variables, public/private IPs (`152.42.195.70` / `10.104.0.2`), 25 GB root disk size, firewall, VPC, SSH keys, and application image/schema.
- **Credential metadata:** reused existing operator DO token and encrypted R2 state bundle in memory only; no credentials created, rotated, printed, or committed.
- **Verification:**
  - DigitalOcean API: `boardbuddy-stg` `size=s-1vcpu-2gb`, `memory=2048MB`, `vcpus=1`, `disk=25GB`, `status=active`.
  - Host `free -m`: `1967 MiB` total, **`506 MiB` available**, **`0 MiB` swap used** (clears Grafana Alloy `>= 256 MiB` gate).
  - Host `df -h / /opt`: `24G` total, `10G` used, **`14G` available (44%)** (clears Grafana Alloy `/opt >= 2 GiB` gate).
  - Docker & MySQL: `boardbuddy-mysql (healthy)`, `boardbuddy-backend (healthy)`, `80` tables intact.
  - Public API: `GET https://api-stg.boardbuddy.kr/actuator/health` -> `200 {"groups":["liveness","readiness"],"status":"UP"}`; `GET https://api-stg.boardbuddy.kr/api/feature-flags` -> `200`.
  - Drift checks: local follow-up plan `exit 0`; hosted `DigitalOcean Terraform Plan` [Run #50854036597](https://github.com/SnowBuddySnow/BoardBuddy_Backend/actions/runs/50854036597) `success`.
- **Risk and rollback:** compute-only resize (`resize_disk = false`) kept the 25 GB root disk intact, so downsizing back to `s-1vcpu-1gb` remains reversible via compute-only resize; pre-resize MySQL dump and encrypted state archives are retained locally (`0600`) and should also be copied off-device.
- **Follow-up:** upload the post-apply encrypted state snapshot off-device; Grafana Alloy installation on staging is now unblocked (`506 MiB` RAM / `14G` disk available) when authorized.

## Published change and verification index

Merge timestamps below are GitHub UTC, not inferred from commit dates or chat clocks.

| PR / merged UTC | Published result | Merge revision |
| --- | --- | --- |
| [#6](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/6), 2026-10-01 14:19:57Z | DigitalOcean adoption, R2 state, CI guards and encrypted recovery | `f76c26d799534ac5d72a85c875c69645a40d03ec` |
| [#7](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/7), 2026-10-03 01:38:29Z | Prepared Cloudflare SSH transport; no live cutover | `18065a66a327c370c204b33498c5eeaaf6a0c874` |
| [#8](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/8), 2026-10-05 15:46:23Z | Production adoption baseline | `5f7c19340e9d1d8d52a33cc520c2a6de289e9111` |
| [#9](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/9), 2026-10-05 18:01:24Z | Preserve imported deletion default and adoption/recovery record | `b82cdcb4fe3680274bd2631181ed6a78d540a824` |
| [#10](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/10), 2026-10-07 20:44:13Z | Stable recovery fingerprints/tests and production completion record | `23e70752a628bd77c8e8fb3d3c7ee34755689c98` |
| [Backend #11](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/11), 2026-10-15 16:53:55Z | Event fixes, published safeguards synced to develop, operations history; staging deployed | `0dc68ef2887d8f88dac3fdd09f90695bfb45ea71` |
| [Web #3](https://github.com/SnowBuddySnow/BoardBuddy_Web/pull/3), 2026-10-15 14:16:51Z | Event-only fixes to develop; manually created Vercel Preview, not production | `cb809df8cf1b3628159a708adbb77696480d1451` |
| [Backend #13](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/13), 2026-10-18 08:10:46Z | Safe optimistic-conflict contract, partial-DRAFT regressions and scenario/operations record to develop | `306c1c794a2de4fd3ffac35ce4f00e47f2be9989` |
| [Web #4](https://github.com/SnowBuddySnow/BoardBuddy_Web/pull/4), 2026-10-18 08:07:06Z | Serialized host saves, same-DRAFT recovery, ambiguous-create guard and 15 regressions to develop | `120f70a9fd08e09c2c30f5ea77753127141ac6ea` |
| [Web #5](https://github.com/SnowBuddySnow/BoardBuddy_Web/pull/5), 2026-10-18 08:11:45Z | Preserve host-form spacing with save-disabled wrapper; final staged web revision | `720d6af0c7506c8e666e42d4b5289b1142e2d660` |
| [Backend #14](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/14), 2026-10-19 13:42:07Z | Verified save-race deployment/host evidence, documentation only; no backend redeploy | `b22029522c25576bad24dfbd84a817580d595565` |
| [Web #6](https://github.com/SnowBuddySnow/BoardBuddy_Web/pull/6), 2026-10-19 15:07:40Z | Readiness F02/F03/F04, fetch/bundle/loading fixes and 41 regressions; Preview verified October 20 KST | `9f684d9de96f6a15fba1906e8473a48c9d7a503d` |
| [Backend #15](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/15), 2026-10-19 18:24:00Z | Verified readiness deployment/acceptance and remaining gates, docs only; no backend redeploy | `7adf2d2b320a971bf75fe487ae261225395808ab` |
| [Web #7](https://github.com/SnowBuddySnow/BoardBuddy_Web/pull/7), 2026-10-19 23:07:28Z | Session recovery/race protections and 27 scenarios; exact Preview verified October 20 KST | `c1fa9afe9eaaa9eedf751bb41945711fc9fa5500` |
| [Backend #176](https://github.com/SnowBuddySnow/BoardBuddy_Backend/pull/176), 2026-12-21 17:04:33Z | Staging compute-only resize (`s-1vcpu-2gb`, `resize_disk=false`), tests, CI, and cutover runbook to develop | `b65e95e0cfe2d5d550f37c1e16d97118039eee98` |

- [Hosted staging plan 36875600425](https://github.com/SnowBuddySnow/BoardBuddy_Backend/actions/runs/36875600425):
  successful dispatch, `2026-10-01T14:20:45Z`, PR #6 merge revision, no infrastructure changes.
- [Hosted production plan 37724963954](https://github.com/SnowBuddySnow/BoardBuddy_Backend/actions/runs/37724963954):
  successful dispatch, `2026-10-08T03:54:47Z` (**October 7 Los Angeles**), PR #10 merge revision,
  no infrastructure changes. These are the latest two hosted plan runs returned on this review.
- [Production adoption evidence](production-adoption.md) and [state recovery](state-recovery.md)
  retain exact archive object keys, sizes, ciphertext/plaintext hashes and stable content checks.
- [DNS snapshot](dns-records-2026-10-08.json) preserves all eight public records, including exact DKIM,
  plus delegation and sanitized acceptance results. [DNS migration](dns-migration.md) explains rollback.

Date caveat: production runbooks label import/apply **2026-10-06**, while archive object names and
last-modified metadata are **2026-10-05 UTC**. That discrepancy is not established as a timezone
conversion; exact import/apply wall-clock times are not independently reconciled. The Gabia export
filename/internal date is October 9 versus the client-local October 8 review. Preserve these source
labels; do not invent chronology from them. PR #7's UTC merge is October 2 in Los Angeles.

## Credential and sensitive-file register — references only

| Credential / destination | Scope / state | Expiry / caution |
| --- | --- | --- |
| Production GitHub `DO_API_TOKEN` | Corrected token `599372291`, name `BoardBuddy production Terraform plan 2026-10-07 corrected`; eight read-only scopes listed below | **2026-12-07** displayed. Incomplete token `599368253` revoked and tested 401. |
| Production GitHub `R2_ACCESS_KEY_ID` + `R2_SECRET_ACCESS_KEY` | Key name `BoardBuddy production Terraform plan 2026-10-07`; Object Read & Write on `boardbuddy-terraform-state` only | **2027-01-05**. Both environment prefixes accessible; not backup bucket. |
| Staging GitHub Terraform secrets with the same three names | Installed during staging setup; hosted staging plan passed | **Current token expiries and exact DO scopes not independently verified in this review.** Inventory them before assuming read-only access or a rotation deadline. |
| Temporary production-import R2 operator key | State bucket only, 24-hour lifetime, not installed in GitHub | Recorded expiry **2026-10-07**; no fresh provider expiry/revocation check in this review. Encrypted recovery copy remains locally. |
| Existing operator DO token | Owner-provided `/Users/jake/.do/doapitoken` | Original scope/expiry not established here. Never commit its contents; avoid using a broad operator credential in CI. |
| Existing SSH credentials | Both Environments still contain `SERVER_HOST`, `SERVER_USER`, `SERVER_SSH_KEY`; not replaced by this work | `SERVER_PORT` is an optional helper input, **not** a currently listed Environment secret. Both environments have six secret names total including Terraform. |
| Operator SSH private key | `/Users/jake/.ssh/boardbuddy_deploy_key`, existing key | Public fingerprint `SHA256:iKzcYu9gFHIU7u4qCBu4VUUr+abzXACs8GTtsUFqH/I`; origin keys pinned in `ops/deploy/known_hosts`. Never silently replace a host pin. |
| Existing database-backup credential | Remained scoped on the production host for its existing backup bucket | Not copied to staging/GitHub; expiry/rotation not re-audited here. |
| Existing GitHub/browser logins | Owner's authenticated `gh` and provider sessions reused | No new independent automation identity or account MFA/recovery audit was completed. |

Corrected production DO scopes: `droplet:read`, `tag:read`, `vpc:read`, `regions:read`, `sizes:read`,
`actions:read`, `image:read`, `snapshot:read`. Missing tag/VPC visibility can masquerade as drift;
investigate authorization before approving a plan to “fix” a missing field.

Private recovery identity: `/Users/jake/.config/boardbuddy/prod-backup-age-key.txt` (mode `0600`
rechecked). Its **public** recipient is
`age1ku7q97spvrdha3nauu2j67e8j850r0crmvy8u6acrvjx5vvg55qqr9d0ar`.
Losing that identity can make existing state/credential archives unrecoverable. A newly generated
identity cannot decrypt archives encrypted to this one. Store a verified second copy in an approved
secret store, not GitHub, a Droplet, R2, this ledger or chat.

Known encrypted credential bundles (mode `0600` rechecked):

- Current: `/Users/jake/.do/production-terraform-plan-20261007-v2.json.age`.
- Superseded: `/Users/jake/.do/production-terraform-plan-20261007.json.age`. It contains the revoked DO
  token **but also the still-active R2 key**; it is still sensitive, not harmless trash.
- Import operator: `/Users/jake/.do/r2-production-operator-20261006.json.age`.

Known legacy **plaintext** state copies (all confirmed as state JSON, mode `0600`, directory `0700`):

- `/Users/jake/.do/terraform-state-backups/boardbuddy-staging-preapply.YXntv9`.
- `/Users/jake/.do/terraform-state-backups/boardbuddy-staging-postapply.gcKjfK`.
- `/Users/jake/.do/terraform-state-backups/boardbuddy-staging-20261001T124653Z.tfstate.Ymt97ylC`.

Keep these out of Git, chat and ordinary shared storage. File permissions are not encryption.
No whole-machine search or guarantee of secure erasure was performed; other historical temporary
captures are not exhaustively inventoried. Verify encrypted recovery before specifically approving
disposal; do not broadly delete `/Users/jake/.do` or its backup directory.

Private DNS source/evidence remains in `/private/tmp/boardbuddy-dns-review.V9IlQ4` (directory `0700`,
evidence files `0600`) and the original Gabia XLS in Downloads. Temporary directories are not durable
recovery storage. The committed-ready DNS snapshot contains only public records/sanitized results,
not account screenshots, registrant information or the raw XLS. Original XLS SHA-256:
`f5023478df5c7fa3a137e5a1f82d1161462499acddca087fc67aa580abce03e7`.

## Operating rules and rollback boundaries

- **Plan is not apply.** Hosted plans do not mutate DigitalOcean, but create/delete an R2 lock,
  requiring object write permission. Do not describe the R2 key as read-only. A failed drift run
  requests review, not permission to apply. Do not upload full plan JSON/state as CI artifacts.
- **Never repeat an adoption import blindly.** Use a fresh environment-specific `TF_DATA_DIR`, the
  default workspace and exact state key/ID. Stop on create/replace/delete, resize, rename, IPv6,
  network, storage or unexplained tag changes. Never “repair” state by overwriting it from an old file.
- **`prevent_destroy` is not a backup.** It does not make configuration removal, console deletion
  or root-disk loss safe. Ignored creation-time fields do not prove rebuild reproducibility.
- **State recovery:** preserve the current backend, stop other state writers, verify the downloaded
  archive's identity/serial/lineage/hashes, then obtain explicit recovery approval. Follow
  [the restore procedure](state-recovery.md#restore-procedure); no live-state restore has been tested.
  Exact-byte and canonical-content hashes have different purposes; do not discard `check_results`.
- **Retention:** the 14-day archive lock covers only its prefix/window. It is not S3 versioning,
  indefinite immutability, automatic backup scheduling or independent-account recovery. No new
  archive expiration was configured. Never put retention on live state or `.tflock` objects.
- **DNS rollback:** current NS are `conrad.ns.cloudflare.com`, `rihana.ns.cloudflare.com`; approved
  original/rollback set is **all three** `ns.gabia.co.kr`, `ns1.gabia.co.kr`, `ns.gabia.net`.
  Rollback was approved for DNS-attributable record errors, NXDOMAIN/SERVFAIL, DNSSEC validation or
  frontend/API/mail failures, not ordinary mixed caches. The observed parent TTL is 86400 seconds;
  cutover and rollback are not instant. Preserve both zones while caches may use either.
- **DNS-only means direct origins.** Do not click “Proxy DNS records,” apply Cloudflare-only origin
  allowlists, add guessed MX/SPF/DMARC values, remove Resend records or enable DNSSEC in this change.
  Review DS/signing as a separate operation; no DS was removed/disabled during this work.
- **SSH cutover:** keep current access open until staging then production pass fresh operator and
  unattended GitHub SSH/SFTP acceptance. Test console recovery first. Use exact operator identities
  and per-environment Service Auth tokens; never Everyone/Bypass/Any Service Token. Review both
  IPv4 and IPv6 and ensure the old permissive firewall is no longer attached after a future rebind.
  Follow [SSH cutover and rollback](ssh-cutover.md); no live private-route acceptance has passed yet.
- **Database/release:** preserve the stable MySQL volume and Atlas backup → dry-run → apply →
  convergence → health ordering. State snapshots do not restore database contents. No full
  server/database disaster-recovery drill, paid Droplet backup enablement or database-volume move
  was performed during this IaC work. Ordinary application deployments remain a separate risk.
  The preserved [remote release script](../../ops/deploy/deploy-remote.sh) still uses Atlas
  `--auto-approve`, whereas [database approval guidance](../../docs/database-schema.md) says not to
  use it for shared/staging/production databases. This earlier assessment finding is not closed
  by the IaC adoption or SSH transport preparation. No separately reviewed schema-plan gate or
  complete application-journey acceptance suite was established by this work.
- **Audit visibility:** the initial audit observed disabled state-bucket access logging. No
  enablement was recorded, and its current setting was not freshly checked in this review.
  This ledger is not a substitute for independent provider audit logs.
- **Costs:** no Spaces purchase, paid Cloudflare upgrade or paid Droplet-backup enablement was made.
  Free DNS/R2 usage at one observation does not guarantee a zero future bill. Zero Trust terms and
  possible overage authorization are a separate owner decision, not already accepted consent.

## Next steps — in order, with separate gates

1. Review and preserve this documentation in a focused commit/PR when authorized. Until then this
   is laptop-local, not a shared/off-device record. Future infra-only changes under this directory
   are excluded from the current application push trigger; mixed application changes are not.
2. Finish DNS acceptance: check recursive NS convergence and Resend/vendor status; obtain approval
   before any real email send. Keep both DNS zones intact during propagation. Cloudflare dashboard
   activation and all eight DNS-only record settings are now confirmed; do not redo cutover.
3. Owner chooses a password-manager vault or encrypted removable device for the recovery identity;
   verify a retrieved copy against a downloaded current archive. Then review targeted cleanup of
   the three old plaintext snapshots and inventory staging/operator credential expiries/scopes.
4. Owner completes Zero Trust enrollment if accepting the displayed terms/billing authorization.
   Then approve exact staging operator/CI identities, hostname, token scope and expiry before creation.
5. Establish staging protected SSH/Tunnel; pass fresh laptop access plus the connectivity-only GitHub
   SSH/SFTP check without interactive login. Repeat independently for production. Do not use a real
   application deployment as the first connectivity test.
6. Only after recovery and both routes pass, approve per-environment firewall replacement, test
   public-SSH restriction without breaking HTTP/S/outbound access, and subsequently adopt the
   reviewed firewall resources into Terraform. Maintain a tested rollback/console path.
7. Separately decide branch protection/manual production and schema-plan release approvals, scheduled encrypted
   state backups, independent-account recovery, server rebuild/storage design and paid backups.
   None is implied by a clean Droplet-only plan.

## How to keep this record current

Append one entry for each material infrastructure, access, credential, GitHub policy, DNS, retention
or recovery action. Update current-state/deadline tables only after verification; retain historical
entries and mark corrections explicitly. Read-only checks may be grouped into an evidence entry.
Do not turn a proposed action or an approval into a “completed” record without observed success.

```text
Entry ID / date: YYYY-MM-DD, time + timezone (and provider UTC timestamp if available)
Actor: agent via <authorized account/tool> / owner / other operator
Approval: exact action, target, scope, duration and reference; or read-only/no approval needed
Target and before: provider, environment, resource ID, revision/state identity
Action and after: exact material change; unchanged boundaries; pending/failed/rolled back if so
Credential metadata: name/reference only, recipients, scopes, expiry, revocation status
Verification: command/check description, result, PR/run/object/hash or sanitized evidence link
Risk and rollback: preconditions, exact recovery route, known limitations
Follow-up: owner, due date, unresolved unknowns; documentation commit/PR when published
```

Never record passwords, API/access-key values, private identities, OTPs, credential-bearing URLs,
raw state/plan JSON, registrant details or unredacted provider logs. This ledger does not authorize
new actions; ask separately when permissions, billing, live resources or release behavior change.
