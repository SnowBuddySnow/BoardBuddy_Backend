#!/usr/bin/env bash
# Shared Atlas step for deploy-remote.sh and deploy-with-bridge.sh.
#
# Atlas computes the full declarative diff (allow_destructive defaults to true).
# atlas-plan-guard.py lets additive operations through and requires every
# destructive operation to match a reviewed file in db/destructive-approvals/.
# It checks the dry-run plan before apply, what apply actually executed, and
# that a fresh plan is empty afterwards. Plans are archived next to the backup.
#
# Requires: cwd is the incoming bundle, ATLAS_DB_URL exported, DEPLOY_DIR,
# APP_REVISION and DEPLOY_STAMP set.
apply_declarative_schema() {
  local guard=./ops/deploy/atlas-plan-guard.py
  local approvals=./db/destructive-approvals
  local prefix="${DEPLOY_DIR}/backups/atlas-${APP_REVISION}-${DEPLOY_STAMP}"
  export ATLAS_NO_UPGRADE_SUGGESTIONS=1

  ./atlas version
  ./atlas schema validate --env deploy
  python3 "${guard}" approvals --approvals "${approvals}"

  ./atlas schema apply --env deploy --dry-run --format '{{ json .Changes }}' > "${prefix}-plan.json"
  if ! python3 "${guard}" plan --changes "${prefix}-plan.json" --approvals "${approvals}" --sql-out "${prefix}-plan.sql"; then
    echo 'ERROR: Schema plan rejected before any change; the database and serving backend are untouched.' >&2
    return 1
  fi

  local apply_status=0
  ./atlas schema apply --env deploy --auto-approve --format '{{ json .Changes }}' > "${prefix}-applied.json" || apply_status=$?
  if ! python3 "${guard}" applied --changes "${prefix}-applied.json" --approvals "${approvals}" || (( apply_status != 0 )); then
    echo "ERROR: Atlas apply failed or executed unapproved operations (exit ${apply_status}); see ${prefix}-applied.json." >&2
    return 1
  fi

  ./atlas schema apply --env deploy --dry-run --format '{{ json .Changes }}' > "${prefix}-converged.json"
  python3 "${guard}" converged --changes "${prefix}-converged.json"
}
