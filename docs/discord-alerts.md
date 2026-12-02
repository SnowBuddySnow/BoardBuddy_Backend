# Discord failure alerts

This sends failures only: CI and deployment. It does not send start, success,
recovery or canceled messages. Grafana monitoring delivery is configured
separately on its alert contact point. No AI investigation is required for Discord delivery.

## Configuration and rollout

Create separate CI and deployment incoming webhooks in the intended Discord **forum** channels and
store the URLs as **repository** Actions secrets `DISCORD_CI_WEBHOOK_URL` and
`DISCORD_DEPLOY_WEBHOOK_URL` in each repository. Environment-only secrets are not
available to the independent notification job. A shared webhook is supported by
setting both secrets to the same value. Never paste URLs into source, issues,
Project cards, PRs, or command logs. This workflow does not use GitHub repository
webhooks; Discord expects a different payload.

Every failure notification supplies `thread_name`, creating a **new forum post** with
its alert details as the initial message. No existing post or `thread_id` is needed.
A failed workflow attempt creates one post even when several jobs fail; a failed
rerun creates a new post with its attempt number. Deployment status deduplication
still applies. CI and deployment webhooks remain separate. Ordinary text channels
are not the configured destination for this forum payload.

The notification workflow must exist on the **default branch (`main`)** for
`workflow_run` events to trigger. Use the normal feature PR to `develop`, verify
there, then a separately reviewed `develop` → `main` promotion. Merging only to
`develop` does not activate these notifications. Unit tests run in the feature
PR without Discord credentials. Do not bypass promotion to activate alerts.

## Coverage

- One failed workflow attempt produces one message, including failed job names.
  Backend monitoring validation, Terraform validation/plan, SSH checks and incident
  investigation failures are included. Web browser compatibility is included.
- A failed/timed-out `Build & Deploy` job is Backend DEPLOY; a failed/timed-out
  `Deploy and Verify Vercel Staging` job is Web STG DEPLOY. A CI failure that skips
  deployment produces only CI. The job names form an interface: update the script
  if those jobs are renamed.
- Successful, canceled, skipped and neutral runs do not alert. Fork PR runs are
  excluded. Same-repository PR failures are supported. No PR code, logs, cache,
  outputs or artifacts are consumed by the notification job; it checks out the
  trusted notification workflow revision and reads GitHub job metadata only.
- Web production failures use GitHub `deployment_status` error/failure events
  from `vercel[bot]` for the exact `Production` environment. Live GitHub records
  confirm Vercel creates Production deployments (its `production_environment`
  flag is false, so that flag is deliberately not used). Preview/STG events are
  ignored to avoid duplicating Actions. The first failure state per deployment
  owns its notification. Failures before Vercel creates a GitHub deployment, or
  when Vercel does not publish an error status, are outside this channel's
  coverage; a signed Vercel webhook relay is needed to cover that gap.

Messages include service, PR/STG/PROD scope, commit, KST time and a GitHub link.
They omit commit messages and logs, disable all mentions and bound metadata.
Delivery uses a 10-second request timeout and at most three attempts, honors
Discord 429 retry_after up to 30 seconds, retries network/5xx failures, and rejects
redirects. A timeout or an ambiguous server response can occur after acceptance,
so retries may create duplicate forum posts. Webhook execution has no exactly-once
guarantee. A missing secret or failed delivery fails only the separate notification workflow;
it does not change the source CI/deployment result. Notification failures do not
recursively notify themselves.

## Grafana monitoring delivery

Monitoring must also create a **new forum post per notification**, rather than
appending comments to one shared post. The native Grafana Discord integration does
not send `thread_name`: a forum webhook rejects it with Discord code 220001.
Use a Webhook integration with a custom Discord payload containing `thread_name`,
`embeds`/`content`, and `allowed_mentions: {"parse": []}` if Custom Payload is enabled
on the stack. Custom Payload is not generally available on Grafana Cloud, so verify
the UI before relying on it. Otherwise, a separately reviewed notification relay
that adds `thread_name` is required; the disabled incident investigation pipeline
is not a working Discord relay. Never work around this by pinning a `thread_id`.

Preserve the existing **BoardBuddy incident ingress** HMAC webhook and rule routing.
Every rule explicitly selects that contact point: adding a separate notification
policy alone does not fan out. Keep resolved notifications enabled; each resolved
notification also creates its own post. Grafana grouping determines which alerts
are included in each notification. No management credential renewal, relay
deployment, rule regrouping or incident/AI activation is implied by this code change.

The companion Backend change preserves UI-managed webhook/discord configuration
with `ignore_changes=[webhook, discord]`. Do not put a Discord URL in Terraform
variables or source. A generic Webhook URL is not a secure Grafana field; inspect
provider API/state redaction before any refresh/apply, and avoid persisting tokens
in state.

## Verification

Run `node --test .github/scripts/discord-failure.fixtures.cjs` for fixtures covering
failure classification, cancellation, forks, Vercel filtering/deduplication,
redaction, rate limits and bounded retry. After normal promotion and secret setup,
verify a controlled CI failure and an STG deployment-failure fixture, then Grafana
contact-point test and STG firing → resolved. A production deployment error fixture
must be followed by checking a real Vercel error status event when available.
No production failure or deployment is required for verification.

Live delivery and rollout status are tracked in the organization GitHub Project.
A direct webhook test proves transport only; it does not activate GitHub workflows
or demonstrate a real failed CI/deployment event.
