# Discord failure and finding alerts

This sends CI/deployment failures and actionable check findings for **both
`develop` (STG) and `main` (PROD)**. It also reports warning/error findings from
otherwise successful checks. It does not send routine success, start, recovery
or canceled messages. Grafana monitoring delivery is configured
separately on its alert contact point. No AI investigation is required for Discord delivery.

## Configuration and rollout

Create separate CI and deployment incoming webhooks in the intended Discord **forum** channels and
store the URLs as **repository** Actions secrets `DISCORD_CI_WEBHOOK_URL` and
`DISCORD_DEPLOY_WEBHOOK_URL` in each repository. Environment-only secrets are not
available to the independent notification job. A shared webhook is supported by
setting both secrets to the same value. Never paste URLs into source, issues,
Project cards, PRs, or command logs. This workflow does not use GitHub repository
webhooks; Discord expects a different payload.

Every failure or finding notification supplies `thread_name`, creating a **new forum post** with
its alert details as the initial message. No existing post or `thread_id` is needed.
A failed workflow attempt creates one post even when several jobs fail; a failed
rerun creates a new post with its attempt number. Deployment status deduplication
still applies. CI and deployment webhooks remain separate. Ordinary text channels
are not the configured destination for this forum payload.

The listener lives on the **default branch (`main`)**, but observes completed runs
from **both `develop` and `main`**. Listener location is not a branch-coverage filter.
The notification workflow must exist on `main` for
`workflow_run` events to trigger. Use the normal feature PR to `develop`, verify
there, then a separately reviewed `develop` → `main` promotion. Merging only to
`develop` does not activate these notifications. Unit tests run in the feature
PR without Discord credentials. Do not bypass promotion to activate alerts.

## Coverage

- One failed workflow attempt produces one message, including failed job names.
  Failed jobs also alert when the overall workflow succeeds (for example a
  non-blocking quality check); these remain FAIL posts, not routine successes.
  Backend monitoring validation, Terraform validation/plan, SSH checks and incident
  investigation failures are included. Web browser compatibility is included.
- A failed/timed-out `Build & Deploy` job is Backend DEPLOY; a failed/timed-out
  `Deploy and Verify Vercel Staging` job is Web STG DEPLOY. A CI failure that skips
  deployment produces only CI. The job names form an interface: update the script
  if those jobs are renamed.
- Successful/neutral runs alert when their exact run-attempt checks contain
  `warning` or `failure` annotations; clean success, canceled and skipped runs do
  not alert. Findings use `CI FINDING` or `DEPLOY FINDING` titles, failure events
  use `CI FAIL` or `DEPLOY FAIL`. Findings confined to the deployment job use the
  deployment webhook; other findings use CI. A failed run with findings still
  produces one failure post with finding counts.
- GitHub Node-runtime deprecation annotations and `notice` annotations are ignored.
  Only known runner-maintenance warning text is ignored; failing annotations and
  application dependency/API deprecations remain actionable. Checks read permission
  is required. Only severity counts and affected check names leave GitHub;
  annotation messages, raw details, source excerpts and logs
  are not forwarded. Log-only/SARIF-only findings must first be surfaced as
  warning/error annotations or a failed quality gate; this listener does not
  scrape logs or read security-scanning databases. Current Trivy HIGH/CRITICAL
  findings fail its Security Scan gate and are already covered as CI failures.
- Fork PR runs are excluded. Same-repository PR failures/findings are supported;
  non-PR feature-branch runs are excluded. No PR code, cache, outputs or artifacts
  are consumed; the notifier checks out only its trusted workflow revision and
  reads job metadata and check annotations through the API.
- Web production failures use GitHub `deployment_status` error/failure events
  from `vercel[bot]` for the exact `Production` environment. Live GitHub records
  confirm Vercel creates Production deployments (its `production_environment`
  flag is false, so that flag is deliberately not used). Preview/STG events are
  ignored to avoid duplicating Actions. The first failure state per deployment
  owns its notification. Failures before Vercel creates a GitHub deployment, or
  when Vercel does not publish an error status, are outside this channel's
  coverage; a signed Vercel webhook relay is needed to cover that gap.

Messages include service, PR/STG/PROD scope, commit, KST time and a GitHub link.
They omit commit messages, raw annotation text and logs, disable all mentions
and bound metadata. Finding inspection is limited to 50 check runs, three pages
of 100 annotations per check and a 20-second API budget. Partial counts are marked
"At least". An inspection error cannot suppress a known workflow failure; it is
marked in the failure post. For a successful run an inspection error fails the
notification workflow visibly instead of claiming there were no findings.
Delivery uses a 10-second request timeout and at most three attempts, honors
Discord 429 retry_after up to 30 seconds, retries network/5xx failures, and rejects
redirects. A timeout or an ambiguous server response can occur after acceptance,
so retries may create duplicate forum posts. Webhook execution has no exactly-once
guarantee. A missing secret or failed delivery fails only the separate notification workflow;
it does not change the source CI/deployment result. Notification failures do not
recursively notify themselves.

## Actions usage

Inspecting findings on successful/neutral runs intentionally starts a notification
runner even when the run has no actionable annotations. Keep this coverage for
both protected branches and same-repository PRs; workflow-run metadata does not
contain annotation counts that could reliably skip a clean run beforehand.
Annotation inspection remains bounded by the API/time limits above.

If automated recovery is enabled every 15 minutes, its 96 scheduled events per day
can also produce up to 96 extra notification jobs, in addition to recovery jobs
and ordinary CI. Review Actions billed minutes/API usage before enabling the
schedule and again after the first day. Keep recovery scheduling opt-in; adjust
its cadence only through the recovery rollout decision, without silently dropping
successful-run warning/error coverage.

## Grafana monitoring delivery

Keep the **BoardBuddy incident ingress** contact point, its HMAC authentication
and resolved notifications. The Worker validates the signature, timestamp,
alert name, environment and labels before it sends any post. The monitoring
forum uses a separate Worker secret named `DISCORD_MONITORING_WEBHOOK_URL`.
Use the bare HTTPS Discord forum webhook URL, without a query or a thread ID.
Keep the URL out of Git, Terraform, Grafana contact fields and command history.

Set `discord_monitoring_scope` to `off` (default), `staging` or `all` through
the reviewed observability Terraform plan. First deploy with routing off,
install the secret using Cloudflare's secret store, then enable staging only.
Keep `worker_pipeline_enabled`, staging simulation and AI disabled. Review the
plan for unintended changes to existing rules, HMAC settings and bindings.
Avoid enabling a second native Discord contact for the same notifications.

Grafana controls grouping. The Worker creates a fresh thread per batch and
suppresses mentions. It sends only normalized status, severity, environment,
alert name and start time. Firing and resolved batches have distinct identities.
A ten-minute receipt cache suppresses retries of an identical set of incidents
and statuses. The four-hour reminder interval exceeds this window. A lost
response after delivery can still produce a duplicate. A rejected or missing
receipt returns 503 to Grafana. The investigation response field
`status: "disabled"` describes dispatch alone.

Verify one controlled, recognized staging alert through Grafana. Record
separate firing and resolved thread IDs, verify no investigation ran and check
for unexpected data in the posts. A generic contact-point test may have an
unknown alert name and be rejected. Enable `all` only after staging succeeds.
To stop posts return the scope to `off`, leaving HMAC signing intact.
See [monitoring architecture](monitoring-architecture.md) for the other checks.

## Verification

Run `node --test .github/scripts/discord-failure.fixtures.cjs` for fixtures covering
develop/main failure and finding coverage, cancellation, forks, Vercel filtering/deduplication,
redaction, rate limits and bounded retry. After normal promotion and secret setup,
verify a controlled CI failure and an STG deployment-failure fixture, then Grafana
contact-point test and STG firing → resolved. A production deployment error fixture
must be followed by checking a real Vercel error status event when available.
No production failure or deployment is required for verification.

Live delivery and rollout status are tracked in the organization GitHub Project.
A direct webhook test proves transport only; it does not activate GitHub workflows
or demonstrate a real failed CI/deployment event.
