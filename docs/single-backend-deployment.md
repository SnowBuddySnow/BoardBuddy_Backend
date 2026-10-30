# Container hardening on the existing staging host

The owner chose to retain staging's current 1 GiB host on 2026-10-30. This release uses one backend
JVM and retains a startup interruption during replacement. The separate overlapping-JVM deployment
in PR #26 remains capacity dependent and is not deployed by this change.

## Runtime and release fixes

- Java runs as PID 1. Spring gracefully shuts down with a 30-second phase limit; Docker gives the
  backend 45 seconds before forced termination.
- New backend and MySQL containers use bounded json-file logs: three files of at most 10 MiB each.
- Before changing the deployment, verify a healthy previous backend, record its image and revision,
  and reject changes to the running MySQL image reference or stable data volume.
- Preserve MySQL with `--no-recreate` during ordinary releases. Retain backup → Atlas dry-run →
  apply → convergence → application validation ordering and Hibernate `ddl-auto=validate`.
- Check Docker health, HTTP health/readiness and the exact application revision after replacement.
  On failure or interruption, restore the saved definition/environment and explicitly provide both
  the previous image and previous revision, then require those health checks again. Fail the release
  if automatic recovery cannot be confirmed. Never overwrite database contents as application rollback.
- Prune only dangling images; retain the tagged previous image for recovery.

## One-time staging MySQL log maintenance

Docker log options apply when a container is created. Ordinary application deployment deliberately
preserves the existing MySQL container, so its log rotation requires a separate planned maintenance
operation on staging under `/opt/boardbuddy/.deploy.lock`:

1. Record the running MySQL image ID/reference, database volume, backend revision and current health.
   Confirm the locally cached MySQL tag still resolves to that exact running image ID. Do not pull
   a replacement database image or change the volume.
2. Create and verify a fresh compressed database backup. Stop the backend gracefully and record
   critical-table row counts while application writes are stopped.
3. Recreate only the MySQL service from the reviewed Compose definition, with builds/pulls disabled.
   Verify its exact image ID and `boardbuddy_backend_db_data` mount, wait for healthy status, compare
   row counts and inspect the bounded log options.
4. Start the backend without recreating dependencies. Require healthy/readiness status, the same
   intended revision and the effective school-verification pause. Inspect PID 1, graceful-stop
   evidence, container restart/OOM state and public API health.

Keep this operation separate from normal release automation. If database health or data checks fail,
retain the data volume and verified backup for operator recovery; do not automatically restore or
replace database contents. Production maintenance is not authorized by the staging operation.

## Verification

Stateful tests execute the actual release script and cover backup/schema ordering, healthy rollback
after startup or revision failure, process interruption, failed recovery and preservation of the
serving backend when schema work fails. Database identity guards reject image/volume changes before
any container or deployment-definition mutation. Compose tests verify log limits, stop grace period
and stable volume. Live staging acceptance must confirm actual PID 1, graceful JVM shutdown and
container log policies; end-to-end feature acceptance is recorded separately.
