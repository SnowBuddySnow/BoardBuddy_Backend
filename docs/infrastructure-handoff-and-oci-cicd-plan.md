# Infrastructure Handoff And OCI CI/CD Plan

> **Superseded:** BoardBuddy remains on DigitalOcean. Do not execute the OCI architecture or
> migration steps in this historical document. The active import-first infrastructure definition
> and current inventory are in `infra/digitalocean/README.md`.

Last reviewed: 2026-08-25 (Asia/Seoul)

This was the operational source of truth for the staging incident and the proposed move to Oracle Cloud
Infrastructure (OCI), and the CI/CD work that must happen before the next unattended deployment.
It is intentionally explicit so a future agent does not need to rediscover decisions from an SSH
session or chat history.

## Decisions Already Made

- Do not edit application source, Compose files, or schema files directly on a server. Make changes
  in the local repositories, commit them, and deploy a traceable artifact.
- Application startup does not modify the database. Hibernate remains `ddl-auto: validate`; Atlas owns
  the desired MySQL schema in `src/main/resources/db/schema`.
- Atlas is declarative in this project. The SQL directory is the complete desired state, not a set
  of numbered migrations. Data changes that Atlas cannot infer need a reviewed one-off runbook.
- The schema intentionally contains no database views. Atlas Open Source runs without Atlas Cloud
  authentication; future agents must follow ADR 0001 before changing this decision.
- A deployment must reconcile and verify the database before starting code that depends on the new
  schema. The application image and schema plan must come from the same commit.
- Existing accepted crew memberships are not revoked when a captain enables the school-verification
  requirement. The requirement is enforced for new applications and approvals.
- Signup defaults to the student (`KUSBF`) path for now. A future switch should be an explicit
  developer-controlled feature flag, not a production browser-local override.
- KUSBF crew school affiliation remains a developer operation. When choosing a school, the
  requesting captain's school is shown first, followed by the existing school list.
- The user has explicitly asked that future fixes not be made directly over SSH. CI/CD may use a
  restricted remote deployment mechanism, but it must only pull immutable artifacts, execute the
  reviewed release procedure, and report results.

## Current Staging State And Incident Record

The current staging host is reached through the local SSH alias `boardbuddy-stg-vm`. At the end of
the 2026-08-24 recovery it ran these Docker Compose services from `/root/BoardBuddy_Backend`:

- `boardbuddy-backend`
- `boardbuddy-mysql` (MySQL 8.4.10)
- persistent volume `boardbuddy_backend_db_data`

The deployed backend and `origin/main` were reconciled to commit `ee9fe03` (`fix: correct backend
health checks`). The school-verification feature is commit `1a4eec8`.

The failure was deployment ordering, not database loss:

1. Backend code requiring `crews.school_verification_required` was deployed.
2. Atlas was not installed/configured on the VM and `ATLAS_DB_URL` was absent.
3. Application startup correctly did not mutate the schema.
4. Requests failed with `Unknown column crews.school_verification_required`.

A backup was created at
`/root/boardbuddy-backups/boardbuddy-before-school-verification-20260824T1417Z.sql.gz`, then the
missing compatible column was added with a default of `0`. Data checks after recovery showed 3
accounts, 5 schools, and 3 crews; all existing crews retained `school_verification_required = 0`.
Both containers were healthy afterward.

The current VM is not the target architecture:

- approximately 1 GB RAM plus 2 GB swap; an on-host image build took roughly 3.5 minutes;
- backend port 8080 was publicly exposed because no reverse proxy was present;
- host firewall was inactive and the service was receiving ordinary internet exploit scans;
- the VM could not authenticate to GitHub using its configured SSH remote in a noninteractive
  session;
- Atlas and a repeatable database release step were missing.

Do not treat the emergency SQL as a normal deployment method. The committed declarative schema is
still authoritative.

## Target OCI Architecture

Use one OCI Ampere A1 VM initially, with the option to separate the database later. As of the review
date, Oracle's official Always Free documentation describes a total allowance of **2 Arm OCPUs and
12 GB RAM** for A1 instances, plus 200 GB combined boot/block storage and five volume backups. This
is lower than the older, commonly repeated 4 OCPU/24 GB figure. Always verify the tenancy's Limits,
Quotas and Usage page before provisioning.

Recommended initial layout:

```text
Internet
   |
   v
OCI security list / NSG (80, 443 only; restricted administrative access)
   |
   v
Caddy or nginx (TLS, host routing, request limits)
   |--------------------> static BoardBuddy web
   `---- /api, /actuator/health ----> backend container :8080 (not public)
                                         |
                                         v
                                  MySQL container :3306
                                  (Compose network/loopback only)
```

Prefer a single origin for web and `/api`; it avoids introducing a broad CORS policy. Allocate a
dedicated data volume or clearly separated data path for MySQL. Keep database backups outside that
filesystem and outside the VM.

OCI Always Free is suitable for staging and an early low-traffic service, but it is not a production
availability guarantee. Oracle documents temporary “out of host capacity” failures and may reclaim
instances it deems idle over a seven-day window. Retain tested backups and a documented alternative
host/cutover path.

Official references (checked 2026-08-25):

- [OCI Always Free resources](https://docs.oracle.com/en-us/iaas/Content/FreeTier/freetier_topic-Always_Free_Resources.htm)
- [OCI Free Tier overview](https://docs.oracle.com/iaas/Content/FreeTier/freetier.htm)
- [Creating an OCI compute instance and capacity availability](https://docs.oracle.com/en-us/iaas/Content/Compute/Tasks/launchinginstance.htm)

## Artifact And Deployment Model

Recommended model: GitHub-hosted Actions builds an Arm64 or multi-architecture image, publishes it
to GHCR using the commit SHA as an immutable tag, and invokes a tightly scoped deploy script on the
OCI host. Do not build the application on the VM and do not `git pull` production source there.

For example, publish:

```text
ghcr.io/<owner>/boardbuddy-backend:<full-commit-sha>
ghcr.io/<owner>/boardbuddy-web:<full-commit-sha>   # if web is containerized
```

The VM needs only Docker/Compose, Atlas, the reviewed deploy script, a read-only registry credential,
and runtime secrets. A self-hosted GitHub runner on the application VM is not recommended: workflow
code would execute inside the production trust boundary and consume the same resources as the app.

Automation may connect through OCI Bastion or restricted SSH, but its account should be able to run
only the deployment entry point. It must not have a general-purpose workflow for editing files.

## Required CI Pipeline

Pull requests and every candidate commit:

1. Backend: `./gradlew test`.
2. Web: `pnpm run typecheck`, `pnpm run lint`, and `pnpm run build`.
3. Validate Compose configuration with production-like required-variable placeholders.
4. Install Atlas and run `atlas schema validate` against the declarative source.
5. Build the target architecture image; run an image/container health smoke test.
6. Run contract/integration tests for the critical endpoint matrix in
   `docs/api-audit-2026-08-25.md`.
7. Scan dependencies and images, then retain results with the commit.

Release from a protected branch/tag only:

1. Build once and push images tagged by full commit SHA. Never deploy mutable `latest`.
2. Acquire an environment deployment lock so two releases cannot race.
3. Record the currently deployed image SHA and capture a compressed, restorable MySQL backup.
4. Generate and archive the Atlas diff/dry-run output from the candidate commit against the target
   database. Stop on destructive or unexpected SQL.
5. Require environment approval for the database apply until the process has a proven history.
6. Apply Atlas. If it fails, do not restart the application.
7. Pull the exact image SHA and run `docker compose up -d --no-build boardbuddy-backend` (or the
   equivalent release Compose project).
8. Wait for `/actuator/health` and run signup, crew, reservation, event, and notification smoke tests.
9. Record commit, image digest, schema plan, backup identifier, deploy time, and operator/workflow.
10. Notify on success or failure.

Do not use `docker compose down -v`. Routine rebuilding/replacement should preserve the database
volume; `docker compose up -d --build` is sufficient locally, while production should pull a
prebuilt image and use `up -d --no-build`.

## Schema Release Rules

- The Atlas diff is a release artifact and a gate, not an informational log.
- Additive changes should be deployed in an expand/contract sequence when old and new application
  versions may overlap.
- Semantic renames, backfills, populated `NOT NULL` additions, conversions, and table splits need a
  versioned release runbook even though the final schema remains declarative.
- Never pass `allow_destructive=true` or auto-approval from a routine pipeline.
- A code rollback is safe only if the new schema remains backward compatible. A database restore is
  a separate, destructive recovery decision and must be tested before it is needed.
- Add a post-Atlas check that inspects the resulting schema, not just Atlas's exit code.

## OCI Migration And Cutover Runbook

1. Create the OCI tenancy/home region after checking A1 availability. Prefer Pay As You Go account
   status with compartment budgets/quotas if it improves capacity access, while remaining inside
   Always Free limits.
2. Provision the VCN, NSG/security rules, reserved public IP, Arm VM, and storage through Terraform
   or another committed infrastructure definition.
3. Harden the host: patch it, create a non-root deploy user, restrict SSH/Bastion, enable a host
   firewall, disable password/root login, and expose only 80/443 publicly.
4. Install pinned Docker/Compose and Atlas versions. Configure log rotation and disk alerts.
5. Install the reverse proxy and TLS. Keep backend 8080 and MySQL 3306 private.
6. Store production secrets outside Git. Use environment protection and masked CI secrets; keep
   `.env` readable only by the deploy account. Rotate secrets exposed during any earlier manual work.
7. Deploy the same application image to OCI against an empty/test database and run the full smoke
   suite before moving real data.
8. Schedule a write freeze, make and verify a fresh source-VM dump, transfer it through an encrypted
   path, restore it on OCI, and validate row counts plus important invariants.
9. Run the Atlas diff against restored data, review/apply it, and validate again.
10. Lower DNS TTL in advance, cut traffic to OCI, and monitor errors, health, resource pressure,
    notification delivery, SMS, and SMTP.
11. Keep the old VM read-only and intact for a defined rollback window. Do not delete its volume or
    final backup until OCI recovery has been exercised and accepted.

## Secrets And External Dependencies Checklist

The pipeline must verify presence without printing values:

- MySQL user/root passwords and `ATLAS_DB_URL` assembled safely from the same secret source;
- JWT secret and independent phone/school-email peppers;
- Kakao/Naver client settings and provider callback/origin configuration;
- SOLAPI key, secret, and approved sender number;
- SMTP host, credentials, TLS policy, sender address, and frontend activation base URL;
- developer account IDs and school-import enablement;
- registry read credential and restricted deployment credential;
- backup encryption/storage credentials.

Provider dashboards must be updated for the final HTTPS domain before DNS cutover. A successful
container health check does not prove OAuth, SMS, SMTP, or browser-origin configuration works.

## Monitoring, Backup, And Recovery Minimums

- External HTTPS health check plus application and MySQL container health.
- Alerts for disk, memory/swap, CPU, restart loops, HTTP 5xx, and expiring TLS certificates.
- Structured application logs with retention/rotation; never log tokens, OTPs, or full phone values.
- Automated encrypted daily database backups outside the VM, with retention tiers.
- Scheduled restore test into an isolated database and recorded recovery time/data point objectives.
- OCI volume backups are useful but are not the only database backup mechanism.

## Open Decisions For The Next Agent/Owner

- Final domain and whether the web app is served by the OCI proxy or a static hosting/CDN service.
- GHCR versus OCI Container Registry. GHCR is simpler with GitHub Actions; OCIR may be preferred if
  the organization standardizes on OCI identity and OIDC.
- OCI home region and actual A1 capacity. Oracle currently excludes A1 placement in South Korea
  North (Chuncheon) when a region has multiple availability domains; verify this in the chosen
  tenancy before committing to a region.
- Exact approval boundary for non-destructive Atlas applies after the initial supervised releases.
- Backup destination, retention, encryption owner, RPO, and RTO.
- Whether the early production service accepts Always Free reclamation/capacity risk or needs a paid
  fallback.
- Whether signup's student default becomes a server-side feature flag and who may change it.

## First Follow-Up Work

The public legacy token-mint route and signup SMTP failure mode were fixed locally immediately after
the audit; they still need review, commit, CI, and deployment. Before automating an OCI release,
resolve the remaining critical/high findings in `docs/api-audit-2026-08-25.md`, then extend CI with
Atlas validation and end-to-end controller tests. Automating the current deployment without those
gates would make the incident reproducible at higher speed.
