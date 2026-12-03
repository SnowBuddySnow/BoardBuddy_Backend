# Automated Recovery

Status: implementation for maintainer review; no live recovery enabled. Owner: maintainer to assign.

## Goal and operating boundaries

Recover a persistently unhealthy backend without deploying a new version or changing data.
Docker already handles process exits with `restart: unless-stopped`; the existing deployment
scripts already restore the previous application definition/image/revision after a failed release.
Docker restart policies respond to process exits, while a health check can mark a running process
unhealthy. This workflow covers that remaining runtime case.

| Failure | Recovery route | Completion evidence |
| --- | --- | --- |
| Backend process exits | Existing Docker restart policy | Healthy canonical backend and matching public revision |
| Backend stays running but persistently unhealthy | Fixed `restart-unhealthy-backend` action | Same container ID/image, health/readiness and exact revision locally, through Caddy, and over public HTTPS |
| Deployment fails | Existing single/bridge deployment rollback | Existing deployment tests and staging rollback drill; do not dispatch another deployment blindly |
| MySQL unhealthy, schema/app mismatch, candidate remains, proxy drift, stopped/paused container, host loss | Operator escalation | Reviewed repair or disaster recovery runbook |
| Data loss/corruption | Encrypted backup + isolated restore drill, separately approved recovery | Documented RPO/RTO and real restored-data/application checks |
| Vercel, provider outage, DNS/TLS failure with a healthy local app | Operator/provider route | Public service restored; no backend restart loop |

The action never pulls/recreates an image, switches traffic, restarts MySQL/Caddy/Docker, restores
data, executes Atlas, changes Terraform, or runs model-generated instructions. Incident diagnosis
keeps its read-only credentials and permissions. Recovery has no trigger from an incident payload
or model output. Its only action identifiers are `inspect` and `restart-unhealthy-backend`.

ADR 0001 still owns deployment: stable MySQL volume, verified backup → Atlas dry-run → apply →
convergence → Hibernate validation → health/revision verification. Schema changes stay view-free
and declarative, with `ddl-auto=validate`. An app/schema revision mismatch after a failed deploy
requires the existing deployment recovery runbook, even if the old app appears healthy.

## Guards and retry limit

`ops/recovery/recover.py` runs as root over the existing pinned SSH path. It acquires the exact
`/opt/boardbuddy/.deploy.lock` shared by deployment and backups, without waiting. A busy lock
produces `deployment_or_backup_busy` and no action. Existing backup/deployment lock ownership wins.

Before a restart it requires:

- The exact staging/production hostname and known Compose project/service ownership.
- Running, unpaused, non-restarting backend and MySQL containers, healthy MySQL and the stable
  configured data volume. Stopped containers remain an operator choice.
- No candidate container, including a stopped candidate; identical persisted/live Caddy config
  and exactly one canonical loopback upstream for the environment API host.
- Backend image/revision equal the deployed `.env`, and `schema-current/REVISION` equal that
  revision. The canonical `127.0.0.1:8080` mapping is required. An additional metrics mapping
  must exactly match Compose's configured `METRICS_BIND_IP`/`METRICS_PORT`
  (defaults `127.0.0.1:9091`) and bind to `127.0.0.1` or an RFC1918 IPv4 address. Extra or public
  mappings are refused. Legacy hosts with only the canonical mapping remain supported.
- An absent or empty `MYSQL_DATA_VOLUME` uses Compose's stable `boardbuddy_backend_db_data`
  default; an explicit volume must match the mounted data volume.
- Docker health `unhealthy`, at least three consecutive failed checks, and at least ten minutes
  since backend startup. Docker's existing health-check retry threshold also applies.
- A second preflight with the same container ID, image, start timestamp and revision.

The host's private `.recovery/state.json` persists intent **before** restarting by container ID.
The limit is two attempts in any rolling 24 hours, at least 30 minutes apart, across workflows
and host reboots. One failed or interrupted action blocks future restarts until an operator
investigates. An invalid/future-dated state refuses action; it is never silently reset.
`inspect` evaluates these same breaker, cooldown and rolling-budget checks before reporting
`eligible_no_action`; it reports the blocking reason without changing the state.

After restart, verification polls for up to six minutes, subject to bounded host commands and the
host-side 480-second deadline (then at most 15 seconds before forced termination), inside the
workflow's nine-minute SSH limit. The host deadline also applies if the SSH connection is lost;
an interrupted attempt retains its pending marker. Each verification checks the same
ID/image/revision, database and proxy prerequisites, Docker health, actuator health/readiness and exact revision directly
and through Caddy's local TLS listener. The runner then checks public HTTPS health/readiness and
that same revision. A failed public check fails the workflow; host-local success alone is not
public recovery evidence. Do not replay failed application writes automatically.

Output contains only fixed outcomes/reasons, environment and validated revision. Raw inspect
responses, container env, health-check output, logs, HTTP bodies, and command stderr stay out of
reports. SSH credentials are scoped to the recovery job and removed in its final cleanup step.

## Configuration and approval

No new secret is required. Reuse each existing GitHub Environment's deployment SSH credentials
and direct/Cloudflare transport configuration. Keep the production branch policy restricted to
`main`, staging to the already allowed `develop`/`main` branches. The recovery workflow checks
out `develop` for staging and `main` for production, with checkout credentials disabled.

| Scope | Variable | Initial value / effect |
| --- | --- | --- |
| Repository | `AUTOMATED_RECOVERY_ENABLED` | Absent/`false`: all scheduled jobs skipped |
| Repository | `AUTOMATED_RECOVERY_STAGING_ENABLED` | Absent/`false`: staging omitted from schedule |
| Repository | `AUTOMATED_RECOVERY_PRODUCTION_ENABLED` | Absent/`false`: production omitted from schedule |
| Each GitHub Environment | `AUTOMATED_RECOVERY_APPLY_ENABLED` | Absent/`false`: scheduled runs inspect only; explicit restart requests fail before SSH |

Every SSH job uses the relevant GitHub Environment, including its protection rules. Production
restart additionally requires a nonempty `required_reviewers` protection rule; a missing rule or
inability to read it fails closed. The read-only environment audit on 2026-12-02 found branch
restrictions in both environments but **no required reviewers**. Configure the production
reviewers before production recovery activation; do not infer that branch restrictions provide
human approval. GitHub's plan must support required reviewers for this private repository; if it
does not, leave production apply off pending a reviewed compatible approval mechanism. Keep
production scheduling off during initial rollout. With production reviewers
configured, every scheduled production job still waits for that approval; this design does not
bypass approvals for unattended production mutations.

Manual dispatch must use `develop` for staging and `main` for production. A mismatched selection
fails the planner visibly before any SSH job. `inspect` is the default and does not create
recovery state or restart containers.
GitHub requires a dispatch/scheduled workflow on the default branch (`main`). Make it available
through a reviewed feature PR to `develop`, staging verification, then a separate normal
`develop` → `main` promotion. Do not bypass that route with a feature PR to `main`.

The opt-in schedule runs at minutes 7, 22, 37, and 52 UTC (96 schedule events/day); GitHub can
delay or drop scheduled executions. It is not an availability SLA. Each selected environment
adds an SSH job and consumes Actions minutes, including healthy inspections. Review account
usage before enabling and after the first day. The Discord listener's finding inspection also
adds up to 96 notification jobs/day when successful-run findings are enabled, plus metadata API
calls, even when no message is sent. Keep this coverage and review the schedule cadence against
the account budget. When the global flag is absent/false, recovery jobs allocate no scheduled
runner; a listener that inspects skipped runs may still allocate a notification runner.
Detection may take a schedule interval plus health/startup guards and startup verification.
Use external synthetic alerts for immediate operator visibility.

## Staging-first rollout and acceptance

1. Review/merge the PR to `develop`. Recovery-only paths are excluded from application push
   deployment; the merge runs validation, not a backend deployment or runtime activation.
   Run the committed script with `--environment staging --action inspect` over the existing
   pinned operator SSH route while the new workflow awaits normal default-branch promotion.
   This inspection does not require enabling the recovery or incident pipeline.
2. Record healthy container ID, image/revision, schema revision, volume and public health;
   check that inspection makes no state/container/config changes. Resolve any refused
   preconditions through the existing runbooks. Never weaken checks to fit an unknown host.
3. After normal promotion makes dispatch available, dispatch staging `inspect` from `develop`:

   ```sh
   gh workflow run automated-recovery.yml --ref develop \
     -f environment=staging -f action=inspect
   ```

4. Schedule a staging fault drill with the maintainer; use disposable staging test data and
   retain evidence. Set staging `AUTOMATED_RECOVERY_APPLY_ENABLED=true`. In an agreed maintenance
   window, simulate a sustained backend failure (not MySQL or a real user write), then dispatch
   the fixed restart action. The action never offers a force-restart of a healthy container.
   Record the real trigger method, detection/startup duration, before/after same container
   ID/image/revision, public health/readiness/revision, and affected authenticated GET/POST flows.
5. Verify a second immediate attempt is blocked, failed/interrupted verification trips the
   breaker, and a held deploy/backup lock, unhealthy DB, remaining candidate and proxy drift all
   prevent mutation. Fault injection belongs only in the agreed staging drill. Verify normal
   deployment rollback separately using `docs/single-backend-deployment.md` and, if enabled,
   `docs/readiness-first-deployment.md`.
6. Confirm failure visibility in Actions and operator notification. Recovery failures are
   included in the existing metadata-only Discord listener and helper allowlist; actual delivery
   still depends on that listener reaching `main` and a valid configured CI webhook. No messages
   are sent as part of local validation. Alerts derive `STG`/`PROD` from failed target jobs rather
   than the schedule's `main` ref; an unassigned planner failure is labeled `RECOVERY`.
   Assign an incident/recovery human owner before activation.
7. Enable staging schedules by setting the two repository staging/global flags. Begin with
   staging apply disabled for scheduled inspection, then enable apply after the fault drill.
   Record at least one real successful recovery and a retry-limit refusal. Never seed production
   success state or stop production to demonstrate a drill.
8. Production: review staging evidence, confirm compatible deployed/schema revision and real
   backup/restore acceptance, configure required reviewers, then separately enable production
   apply for an approved manual recovery when needed. Production schedules remain a separate
   maintainer activation decision and continue to require environment approval.

The implementation's local host doubles do not prove Docker, Caddy, SSH, provider or deployed
application behavior. Real staging recovery and notifications remain acceptance gates.

## Stop, inspect and reset

Set repository `AUTOMATED_RECOVERY_ENABLED=false` to stop scheduled work; unset the per-environment
apply flag to prevent future restarts. Cancel queued approval runs separately. Cancellation or
SSH loss during an action can leave a pending marker; it does not prove that no restart occurred.
The script uses bounded commands; an already started Docker restart is not undone by flag changes.

For `failed`/`pending`, inspect the existing deployment recovery runbook and sanitized workflow
result, verify no candidate/proxy mismatch and healthy app/database, then explicitly review the
private state on the host under `.deploy.lock`. Preserve the attempt timestamps (the rolling
budget still applies), and atomically change only `outcome` to `recovered` after investigation.
Use the committed `save_state` helper in an operator session; do not remove state or reset the
attempt list as a routine retry mechanism. Clock skew/corrupt state requires operator repair.
There is no remote reset endpoint, healthy-container restart, or automatic database restore.

## Validation

```sh
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s ops/recovery/test -p 'test_*.py' -v
node --test .github/scripts/discord-*.fixtures.cjs
actionlint .github/workflows/automated-recovery.yml .github/workflows/ci-cd.yml .github/workflows/discord-alerts.yml
git diff --check
```

References: [Docker restart policies](https://docs.docker.com/engine/containers/start-containers-automatically/),
[GitHub manual dispatch](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/manually-run-a-workflow),
[GitHub schedule behavior](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#schedule),
[GitHub deployment protection](https://docs.github.com/en/actions/reference/workflows-and-actions/deployments-and-environments),
[deployment recovery](single-backend-deployment.md), [backup/restore](r2-backups.md).
