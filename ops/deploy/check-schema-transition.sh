#!/usr/bin/env bash
# Pull-request check: plan the base-to-head schema transition on a disposable
# MySQL and run it through the same guard the deployment uses, so a missing
# destructive approval fails in review instead of at deploy time.
#
# Usage: ops/deploy/check-schema-transition.sh <base-commit>
# Needs Docker and the pinned Atlas CLI (ATLAS_BIN, default: atlas).
set -euo pipefail

BASE=${1:-}
ATLAS_BIN=${ATLAS_BIN:-atlas}
MYSQL_IMAGE=${MYSQL_IMAGE:-mysql:8.4.10}
REPO_ROOT=$(git rev-parse --show-toplevel)
SCHEMA_DIR=src/main/resources/db/schema
APPROVALS=db/destructive-approvals
GUARD="${REPO_ROOT}/ops/deploy/atlas-plan-guard.py"
cd "${REPO_ROOT}"

python3 "${GUARD}" approvals --approvals "${APPROVALS}"

if [[ -z ${BASE} || ${BASE} =~ ^0+$ ]]; then
  echo '==> No base commit (new branch); the deployment guard still checks the real target.'
  exit 0
fi
if ! git cat-file -e "${BASE}^{commit}" 2>/dev/null; then
  git fetch --no-tags --quiet origin "${BASE}" 2>/dev/null || true
fi
if ! git cat-file -e "${BASE}^{commit}" 2>/dev/null; then
  echo "ERROR: Base commit ${BASE} is not available, so the schema transition cannot be checked." >&2
  exit 1
fi
if git diff --quiet "${BASE}" HEAD -- "${SCHEMA_DIR}" atlas.hcl; then
  echo "==> No desired-schema or atlas.hcl change since ${BASE:0:12}."
  exit 0
fi

WORK=$(mktemp -d)
CONTAINER="bb-schema-transition-$$"
cleanup() {
  docker rm -f "${CONTAINER}" >/dev/null 2>&1 || true
  rm -rf "${WORK}"
}
trap cleanup EXIT

mkdir -p "${WORK}/base"
if git cat-file -e "${BASE}:${SCHEMA_DIR}" 2>/dev/null; then
  git archive "${BASE}" "${SCHEMA_DIR}" | tar -x -C "${WORK}/base"
fi
mkdir -p "${WORK}/base/${SCHEMA_DIR}"

docker run -d --name "${CONTAINER}" -e MYSQL_ROOT_PASSWORD=transition -e MYSQL_DATABASE=boardbuddy \
  -p 127.0.0.1::3306 "${MYSQL_IMAGE}" >/dev/null
for _ in $(seq 1 90); do
  if docker exec "${CONTAINER}" mysql -h127.0.0.1 -uroot -ptransition -e 'SELECT 1' boardbuddy >/dev/null 2>&1; then
    break
  fi
  sleep 2
done
docker exec "${CONTAINER}" mysql -h127.0.0.1 -uroot -ptransition -e 'SELECT 1' boardbuddy >/dev/null 2>&1 || {
  echo 'ERROR: Disposable MySQL did not start.' >&2
  exit 1
}
PORT=$(docker port "${CONTAINER}" 3306/tcp | head -n 1 | awk -F: '{print $NF}')
export ATLAS_DB_URL="mysql://root:transition@127.0.0.1:${PORT}/boardbuddy"
export ATLAS_NO_UPGRADE_SUGGESTIONS=1

echo "==> Building the ${BASE:0:12} schema, then planning the transition to HEAD..."
"${ATLAS_BIN}" schema apply --env deploy --to "file://${WORK}/base/${SCHEMA_DIR}" --auto-approve >/dev/null
status=0
"${ATLAS_BIN}" schema apply --env deploy --dry-run --format '{{ json .Changes }}' > "${WORK}/plan.json" || status=$?
python3 "${GUARD}" plan --changes "${WORK}/plan.json" --approvals "${APPROVALS}"
if (( status != 0 )); then
  echo "ERROR: Atlas failed to plan the transition (exit ${status})." >&2
  exit 1
fi
