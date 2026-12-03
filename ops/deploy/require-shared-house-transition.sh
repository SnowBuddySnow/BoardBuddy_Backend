#!/usr/bin/env bash
# Release-specific, read-only gate. Called after the verified backup and before Atlas.
# No bypass: an operator must complete the reviewed expand/backfill/verify/contract release.
require_shared_house_transition() {
  local transition_state
  transition_state=$(docker compose exec -T boardbuddy-mysql mysql \
    -uroot -p"${MYSQL_ROOT_PASSWORD_VALUE}" --database="${MYSQL_DATABASE_VALUE}" --batch --skip-column-names -e '
SELECT
  (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name="season_house_policies") +
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name="reservation_days" AND column_name="crew_id") +
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND
    ((table_name="reservation_days" AND column_name="season_house_id") OR (table_name="reservations" AND column_name="booking_crew_id")) AND is_nullable="YES") +
  (SELECT COUNT(*) FROM information_schema.tables t WHERE t.table_schema=DATABASE() AND t.table_name IN ("reservation_days","reservations") AND NOT EXISTS (
    SELECT 1 FROM information_schema.columns c WHERE c.table_schema=t.table_schema AND c.table_name=t.table_name AND
    c.column_name=IF(t.table_name="reservation_days","season_house_id","booking_crew_id")))
AS shared_house_transition_blockers;') || return 1
  if [[ ${transition_state} != 0 ]]; then
    echo 'ERROR: Shared season house data transition is incomplete. Atlas apply is blocked; follow docs/shared-season-house.md and the separately approved maintenance release.' >&2
    return 1
  fi
}
