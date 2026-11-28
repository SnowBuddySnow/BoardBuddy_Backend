#!/usr/bin/env bash
# Sourced by both deployment modes after the target backup has been verified.
atlas_full_diff() {
  local desired_schema=$1
  ./atlas schema diff --config file://ops/deploy/atlas-audit.hcl --env audit \
    --from env://url --to "file://${desired_schema}" --format '{{ sql . }}'
}

atlas_sql_lines() {
  LC_ALL=C sed -e '/^[[:space:]]*--/d' -e '/^[[:space:]]*$/d' "$1" | LC_ALL=C sort -u
}

apply_and_verify_atlas_schema() {
  local plan_prefix="${DEPLOY_DIR}/backups/atlas-plan-${APP_REVISION}"
  local baseline="${plan_prefix}.baseline-drift.sql"
  local remaining="${plan_prefix}.remaining-drift.sql"
  local new_drift
  ./atlas version
  ./atlas schema validate --env deploy
  if [[ -d "${DEPLOY_DIR}/schema-current" ]]; then
    atlas_full_diff "${DEPLOY_DIR}/schema-current" > "${baseline}"
  else
    : > "${baseline}"
  fi
  ./atlas schema apply --env deploy --dry-run | tee "${plan_prefix}.sql"
  ./atlas schema apply --env deploy --auto-approve
  ./atlas schema apply --env deploy --dry-run | tee "${plan_prefix}.post-apply.txt"
  if ! grep -Fxq 'Schema is synced, no changes to be made' "${plan_prefix}.post-apply.txt"; then
    echo 'ERROR: Atlas did not confirm convergence for the allowed changes.' >&2
    return 1
  fi
  atlas_full_diff "${INCOMING_DIR}/src/main/resources/db/schema" > "${remaining}"
  new_drift=$(LC_ALL=C comm -13 <(atlas_sql_lines "${baseline}") <(atlas_sql_lines "${remaining}"))
  if [[ -n "${new_drift}" ]]; then
    echo "ERROR: Atlas reports new pending schema changes after the guarded apply. Review ${remaining} before deploying." >&2
    printf '%s\n' "${new_drift}" >&2
    return 1
  fi
  if [[ -n $(atlas_sql_lines "${remaining}") ]]; then
    echo "WARNING: Allowed changes converged, but pre-existing schema drift remains. Review ${remaining}." >&2
  else
    echo '==> Full Atlas schema comparison found no pending changes.'
  fi
}
