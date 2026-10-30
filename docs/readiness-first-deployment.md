# Readiness-first backend deployment

The default release uses the tested single-backend replacement and rollback flow, including on
the existing 1 GiB staging host. Set the GitHub Environment variable
`BACKEND_DEPLOYMENT_MODE=bridge` only after meeting the prerequisites below. Unset or `single`
keeps the current rollout; any other value is rejected before host changes. No resize or
monitoring host is provisioned by this change.

The optional bridge release keeps a healthy HTTP backend serving while the next JVM starts. It uses Caddy's
local admin API to reload the existing API route, without restarting Caddy. The final state
keeps the existing `boardbuddy-backend` name and application port, so backup and operator
commands continue to address the canonical container.

## Capacity and rollout prerequisites

- The host must have at least **1536 MiB available memory** before schema work and again before
  starting the candidate: the candidate's 1280 MiB memory limit plus a 256 MiB reserve. The
  deployment refuses to continue if this is unavailable. It does not stop the existing app
  to make space. Account for MySQL, Atlas's temporary dev database and peak application use
  when sizing the host; passing the check is not a load or OOM guarantee.
- The read-only audit on 2026-10-30 found STG has about **1 GiB total RAM and 148 MiB available**.
  Keep `BACKEND_DEPLOYMENT_MODE` unset (or `single`) at this capacity. Enabling `bridge`
  requires adequate available memory and a separately authorized capacity change. The bridge
  fails safely at preflight when memory is insufficient; the default rollout does not overlap JVMs.
- Caddy must expose its existing HTTP admin API on loopback, with one literal
  `reverse_proxy 127.0.0.1:<port>` (or `localhost:<port>`) directive for the exact environment
  API hostname. Directive blocks are supported. Existing headers, TLS, logs and transport
  settings remain in the Caddyfile. The persisted and live JSON configurations must agree;
  edited files or an outstanding candidate require recovery first.
- The canonical backend and MySQL must already be healthy. This is an upgrade path, not an
  initial host provisioner. The incoming MySQL image reference and stable data volume must
  match the running database; database upgrades are separate maintenance operations.
- Schema changes retain ADR 0001's backup → dry-run → apply → convergence → application
  validation order. The previous app must remain compatible with the applied schema during
  overlap and rollback. No schema or data rollback is attempted by this script.

## Release sequence

1. Take the existing deployment/backup lock. Check proxy configuration, canonical health and
   revision, database identity, absence of an old candidate and memory headroom. Preserve
   the previous image under `boardbuddy-backend-rollback:<stg|prod>`.
2. Pull the immutable target image. Preserve the existing MySQL container with `--no-recreate`,
   verify a compressed pre-deploy backup, archive the Atlas plan, apply and confirm convergence.
3. Start `boardbuddy-backend-candidate` on `127.0.0.1:8081` (override with
   `CANDIDATE_APP_PORT`). Require Docker health, actuator health/readiness and exact revision.
   The existing backend continues to receive traffic throughout warm-up.
4. Reload the API route to the candidate and verify the revision through the local HTTPS
   listener with the real API hostname. Wait a five-second drain interval.
5. Replace `boardbuddy-backend` at its original port. Require the same checks, reload the
   route back and verify the revision again. This is the traffic commit point.
6. After another drain interval, gracefully stop and remove the candidate. Prune only dangling
   images; retain the tagged previous image. The pipeline's existing public revision, health
   and CORS verification still runs.

Only the canonical app runs the event consent expiration scheduler. The HTTP candidate keeps
the transactional service available but disables the periodic wrapper. Scheduled cleanup can
pause while the canonical JVM starts; do not use the candidate as a permanent failover worker.

The new image runs Java as PID 1. Spring allows 30 seconds per graceful shutdown phase and
Docker allows 45 seconds before forced termination. Draining and graceful shutdown are bounded:
arbitrarily long requests/streams and hard host failures are not covered. The first rollout's
old image predates the PID 1 fix; allow a suitably long `DRAIN_SECONDS` if it has long requests.
No application POST retries or traffic mirroring are introduced.

## Failure and recovery

Failures before handoff leave the canonical route intact and remove the candidate only after
confirming canonical health. Failures while the candidate serves restore the saved Compose and
environment, explicitly use the previous image **and revision**, wait for canonical readiness,
then return traffic. SIGINT/SIGTERM/SIGHUP follow this recovery path. If automatic recovery cannot
prove a safe route, the candidate remains running and the release fails for operator attention.

After the verified final handoff, a cleanup failure fails the job but retains the new environment
and healthy canonical backend. It must not restart that backend just to clean up the candidate.
Abrupt kills or machine loss can leave persisted/runtime proxy settings different; subsequent
releases stop at preflight instead of guessing or stopping either backend.

For manual recovery, acquire `/opt/boardbuddy/.deploy.lock` (the same lock used by backups), then:

1. Inspect Caddy's loopback `/config/`, `/etc/caddy/Caddyfile`, both backend containers, the
   saved `.env.rollback`/`.docker-compose.yml.rollback`, and each backend's actuator health,
   readiness and revision. Do not print full Compose or environment configuration into logs.
2. If the route/configuration is uncertain, retain both backends. Reconcile only the API
   upstream against a reviewed healthy container, preserve the rest of the Caddy configuration,
   and validate/reload it with Caddy. Avoid a Caddy restart. The helper intentionally refuses
   a source/runtime mismatch; repair that mismatch before using it.
3. If the candidate is serving, restore or repair the canonical backend **while the candidate
   remains running**. Verify the intended image, revision and health. Use the reviewed helper
   at `.incoming/.deploy-bundle/ops/deploy/caddy-upstream.py` to `switch` with the exact API
   hostname, both reviewed ports and the expected current port; then verify HTTPS revision.
4. Only after Caddy is confirmed on a healthy canonical backend and requests have drained,
   stop/remove `boardbuddy-backend-candidate`. Check its Compose project/service ownership
   labels first. Keep the app environment aligned with the canonical image/revision. Verify
   public health, revision, CORS and that periodic expiration processing resumes.

Do not rerun an entire deployment blindly or stop a serving candidate. Schema convergence may
already have succeeded even if application rollout failed; `schema-current` records the actual
applied desired schema, which can be newer than the rolled-back application.

## Docker log rotation

New backend, candidate and MySQL containers use the `json-file` driver with `max-size: 10m`
and `max-file: 3`. Docker applies these immutable options when a container is created.
The backend receives them at its next deployment. **An existing MySQL container retains its
current log policy** because routine releases use `--no-recreate`; applying rotation there
requires separately scheduled database maintenance with a verified backup and unchanged volume.
This change does not truncate existing logs or restart MySQL to apply logging settings.

## Verification

The existing **Verify Deployment SSH** workflow accepts `inspect_host=true`. It honors the same
configured SSH transport as application deployments and collects a read-only container/capacity
report through the pinned connection. Credentials stay in the GitHub environment; the report
omits environment values, raw container health output and raw application/proxy logs. A successful
diagnostic job means collection succeeded; inspect the reported memory and container state before
approving a rollout. Swap does not satisfy the physical-memory preflight. This workflow does not
resize a host, restart containers, change routes or deploy the application.

CI runs the actual release shell script against a stateful isolated host double. It asserts
backup/schema ordering, no backend replacement before handoff, candidate health/revision failure,
proxy reload failure, canonical failure, process interruption, rollback failure, cleanup failure,
memory shortage and database identity guards. These model orchestration; they do not run Docker.

A checksum-verified Caddy 2.6.2 (the version audited on STG) runs on disposable loopback ports.
Tests send continuous GET/POST traffic through both route changes, include an in-flight write,
assert exactly one processing of each write, and verify file preservation and refusal of ambiguous
configuration. Spring tests verify periodic work is disabled only on the candidate. Compose
contract checks render the actual deployment profile and verify logging, private candidate port
and stable volume.

Before production promotion, perform a real STG deployment after provisioning capacity. Monitor
public health/revision and authenticated GET/POST flows through both switches, inspect Caddy
5xx/reset/EOF logs, confirm no remaining candidate and inspect the backend's log options. The
local machine's Docker daemon was unavailable during implementation, so container lifecycle and
JVM shutdown still require this STG acceptance check. Production promotion remains separately
gated by the existing GitHub environment.

References: [Caddy graceful configuration API](https://caddyserver.com/docs/api),
[Spring graceful shutdown](https://docs.spring.io/spring-boot/reference/web/graceful-shutdown.html),
[Docker logging configuration](https://docs.docker.com/engine/logging/configure/),
[ADR 0001](architecture-decisions/0001-atlas-without-database-views.md).
