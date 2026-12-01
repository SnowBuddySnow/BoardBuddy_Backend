# Discord failure alerts

This sends failures only: CI and deployment. It does not send start, success,
recovery or canceled messages. The existing Grafana alert contact point delivers
monitoring alerts separately. No AI investigation is required for Discord delivery.

## Configuration and rollout

Create CI and deployment incoming webhooks in the intended Discord channel and
store the URLs as **repository** Actions secrets `DISCORD_CI_WEBHOOK_URL` and
`DISCORD_DEPLOY_WEBHOOK_URL` in each repository. Environment-only secrets are not
available to the independent notification job. A shared webhook is supported by
setting both secrets to the same value. Never paste URLs into source, issues,
Project cards, PRs, or command logs. This workflow does not use GitHub repository
webhooks; Discord expects a different payload.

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
redirects. A timeout may occur after acceptance, so retries can duplicate a message.
A missing secret or failed delivery fails only the separate notification workflow;
it does not change the source CI/deployment result. Notification failures do not
recursively notify themselves.

## Grafana monitoring delivery

Add a Discord integration to the existing **BoardBuddy incident ingress** contact
point in Grafana, preserving its HMAC webhook. Every rule explicitly selects that
contact point: adding a separate notification policy alone will not fan out.
Keep resolved notifications enabled. Discord should receive firing/resolved even
while `PIPELINE_ENABLED=false` and `INCIDENT_AI_ENABLED=false`.

This requires renewed Grafana management access. Do not put a Discord URL in
Terraform variables/state. The companion Backend change uses `ignore_changes=[webhook, discord]` so
Terraform preserves the UI-managed HMAC webhook and Discord integration.
Use that change before adding the integration. Terraform still governs the
contact point name and rule routing, and no webhook secret is introduced into source.
Terraform refresh can record remote integration attributes; Discord URL secrecy
in state depends on the provider API redaction and must be checked before apply.

## Verification

Run `node --test .github/scripts/discord-failure.fixtures.cjs` for fixtures covering
failure classification, cancellation, forks, Vercel filtering/deduplication,
redaction, rate limits and bounded retry. After normal promotion and secret setup,
verify a controlled CI failure and an STG deployment-failure fixture, then Grafana
contact-point test and STG firing → resolved. A production deployment error fixture
must be followed by checking a real Vercel error status event when available.
No production failure or deployment is required for verification.

As of 2026-12-01, secrets and live end-to-end delivery are not configured/verified.
