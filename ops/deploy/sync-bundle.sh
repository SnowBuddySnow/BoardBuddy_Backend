#!/usr/bin/env bash
# Upload .deploy-bundle to the deployment host.
#
# scp only adds and overwrites, so a file deleted from the repository would stay
# on the host: a removed destructive approval would keep approving, and a removed
# schema file would stay part of the desired schema. Clear both directories first.
# The deploy lock keeps a running release from losing its bundle midway. If the
# upload then fails, no approval or schema is left and the next step stops.
set -euo pipefail
: "${SSH_CONFIG_PATH:?SSH config is required}"
test -d .deploy-bundle/db/destructive-approvals
test -d .deploy-bundle/src/main/resources/db/schema
timeout 660s ssh -F "${SSH_CONFIG_PATH}" boardbuddy-deploy \
  'install -d /opt/boardbuddy/.incoming/ && flock -w 600 /opt/boardbuddy/.deploy.lock rm -rf -- /opt/boardbuddy/.incoming/.deploy-bundle/db /opt/boardbuddy/.incoming/.deploy-bundle/src'
timeout 300s scp -F "${SSH_CONFIG_PATH}" -r .deploy-bundle boardbuddy-deploy:/opt/boardbuddy/.incoming/
