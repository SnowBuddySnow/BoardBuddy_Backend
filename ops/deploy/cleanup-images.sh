#!/usr/bin/env bash
# Sourced by both release modes while holding the host deployment lock.

cleanup_deployment_storage() {
  local previous_id=$1 rollback_id='' target_id='' images repo tag image_id container_ids id
  local registry_repo=ghcr.io/snowbuddysnow/boardbuddy-backend
  local rollback_ref="boardbuddy-backend-rollback:${ENV_NAME}"
  local api_versions client_api server_api

  # Use one snapshot so other tags for a protected image ID are kept too.
  images=$(docker image ls --no-trunc --format '{{.Repository}} {{.Tag}} {{.ID}}') || return 1
  while read -r repo tag image_id; do
    case "${repo}:${tag}" in
      "${rollback_ref}") rollback_id=${image_id} ;;
      "${TARGET_IMAGE}") target_id=${image_id} ;;
    esac
  done <<< "${images}"

  while read -r repo tag image_id; do
    [[ ${repo} == "${registry_repo}" && ${tag} =~ ^${ENV_NAME}-[0-9a-f]{40}$ ]] || continue
    [[ ${image_id} != "${previous_id}" && ${image_id} != "${rollback_id}" && ${image_id} != "${target_id}" ]] || continue
    [[ ${repo}:${tag} != "${TARGET_IMAGE}" ]] || continue
    docker image rm "${repo}:${tag}" || echo "WARNING: Could not remove unused release tag ${repo}:${tag}." >&2
  done <<< "${images}"

  # Atlas MySQL containers can be left behind by an interrupted schema check.
  # Non-forced removal cannot stop a running container. --volumes only removes
  # anonymous volumes attached to the selected containers.
  container_ids=$(docker container ls --all --quiet --filter ancestor=arigaio/mysql:8.4 \
    --filter status=created --filter status=exited --filter status=dead) || return 1
  while read -r id; do
    [[ -n ${id} ]] || continue
    docker container rm --volumes "${id}" || echo "WARNING: Could not remove stopped Atlas container ${id}." >&2
  done <<< "${container_ids}"

  # API 1.42 changed the default prune scope to anonymous volumes only.
  api_versions=$(docker version --format '{{.Client.APIVersion}} {{.Server.APIVersion}}' 2>/dev/null || true)
  read -r client_api server_api <<< "${api_versions}"
  if docker_supports_anonymous_prune "${client_api}" && docker_supports_anonymous_prune "${server_api}"; then
    docker volume prune --force || echo 'WARNING: Could not prune unused anonymous volumes.' >&2
  else
    echo 'WARNING: Skipping volume prune because Docker API 1.42+ could not be confirmed.' >&2
  fi

  docker image prune --force || echo 'WARNING: Could not prune dangling images.' >&2
}

docker_supports_anonymous_prune() {
  [[ $1 =~ ^([0-9]{1,3})\.([0-9]{1,3})$ ]] &&
    (( 10#${BASH_REMATCH[1]} > 1 || (10#${BASH_REMATCH[1]} == 1 && 10#${BASH_REMATCH[2]} >= 42) ))
}

check_deployment_disk_space() {
  local path available output
  local enough=0
  for path in "${DEPLOY_DOCKER_ROOT}" "${DEPLOY_DIR}"; do
    output=$(df -Pk -- "${path}") || return 2
    available=$(awk 'NR == 2 {print $4}' <<< "${output}")
    if ! [[ ${available} =~ ^[0-9]{1,15}$ ]]; then
      echo "ERROR: Could not determine free space for ${path}." >&2
      return 2
    fi
    printf '==> Disk space at %s: %s KiB available, %s KiB required.\n' "${path}" "${available}" "${DEPLOY_MIN_FREE_KIB}"
    if (( 10#${available} < 10#${DEPLOY_MIN_FREE_KIB} )); then enough=1; fi
  done
  return "${enough}"
}

require_deployment_disk_space() {
  if ! check_deployment_disk_space; then
    echo 'ERROR: Insufficient or unknown deployment disk space. Free space before retrying.' >&2
    return 1
  fi
}

prepare_deployment_disk() {
  local result
  DEPLOY_MIN_FREE_KIB=${DEPLOY_MIN_FREE_KIB:-2097152}
  [[ ${DEPLOY_MIN_FREE_KIB} =~ ^[1-9][0-9]{0,11}$ ]] || {
    echo 'ERROR: DEPLOY_MIN_FREE_KIB must be a positive integer.' >&2; return 1;
  }
  case "${ENV_NAME}" in stg|prod) ;; *) echo 'ERROR: Unsupported deployment environment.' >&2; return 1;; esac
  DEPLOY_DOCKER_ROOT=$(docker info --format '{{.DockerRootDir}}') || return 1
  [[ ${DEPLOY_DOCKER_ROOT} == /* ]] || {
    echo 'ERROR: Could not determine Docker storage path.' >&2; return 1;
  }
  if check_deployment_disk_space; then return 0; else result=$?; fi
  [[ ${result} == 1 ]] || return 1

  # Free space before health probes and rollback tagging, which can fail on a
  # full filesystem. This pass also retains the already-tagged rollback image.
  echo '==> Reclaiming disk space before deployment...'
  cleanup_deployment_storage "$1"
  require_deployment_disk_space
}
