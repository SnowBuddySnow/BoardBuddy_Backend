# Serverless infrastructure monitoring

## Design and current state

BoardBuddy's existing DigitalOcean production and staging hosts send bounded,
low-cardinality metrics and filtered logs to Grafana Cloud. Grafana Cloud owns
storage, dashboards, public HTTP checks, and alert evaluation. A Cloudflare Worker
authenticates and budgets incident dispatches; a Durable Object stores dedupe and
workflow-claim state. GitHub Actions gathers fixed, sanitized evidence and can
optionally ask Codex for a read-only diagnosis before publishing one updatable
GitHub issue per incident.

```mermaid
flowchart LR
  subgraph DO[Existing DigitalOcean hosts]
    N[Node exporter and textfile metrics]
    B[Spring Actuator metrics]
    L[Backend log volume and selected journal units]
    A[Alloy agent]
    N --> A
    B --> A
    L --> A
  end
  A -->|remote write and filtered logs| G[Grafana Cloud]
  G -->|HMAC signed alert| W[Cloudflare Worker]
  W -->|dedupe, cooldown, budgets| D[Durable Object]
  D -->|fixed workflow dispatch| H[GitHub Actions]
  H -->|bounded evidence| C[Optional read-only Codex]
  H -->|redacted, deduplicated report| I[GitHub incident issue]
```

The repository contains the agent, Worker, Terraform, workflows, and tests.
The initial cloud resources have been provisioned; the rollout status below
records what is running. Keep incident dispatch disabled until staging
verification and the configuration steps below are complete. Atlas remains the
sole MySQL schema owner; this work adds no database objects and does not change
deployment or backup ordering.

## Rollout status — November 1, 2026

- Eight Terraform resources exist in the existing Cloudflare account and the
  new Grafana Cloud Free stack at
  [happydandelion1555.grafana.net](https://happydandelion1555.grafana.net).
  Both public health checks pass from the Seoul probe. The dashboard is
  accessible and all 36 configured alert rules evaluate without query errors.
- The Worker at
  [boardbuddy-incident-ingress.jaybin7.workers.dev](https://boardbuddy-incident-ingress.jaybin7.workers.dev/_health)
  responds to health checks. Grafana HMAC signing and the Worker webhook and
  workflow-claim secrets are configured outside Terraform. Live verification
  rejects unsigned and expired requests; a fresh signed staging event returns
  `accepted: 0, status: disabled` without creating an investigation.
- Incident dispatch and staging simulation remain disabled. No GitHub dispatch
  token or OpenAI key has been installed, and no hosted investigation has run.
  Six GitHub repository variables and the workflow-claim and two read-only
  Grafana evidence secrets are configured; `INCIDENT_AI_ENABLED=false`.
  Feature code is promoted through develop for staging validation. Default-branch
  workflow availability is still required before hosted simulation, as described below.
- No host Alloy agent has been installed. Staging preflight found about 136 MiB
  available RAM, below the installer's 256 MiB minimum, no `acl` package, and no
  `METRICS_SCRAPE_TOKEN` in the existing application environment. Its container
  collector also predates the freshness timestamp metric. Node exporter and
  the collector timer are active, and port 9091 is correctly bound to loopback.
  Resolve memory capacity, configure the scrape token through the normal backend
  deployment, install ACL support, and update the collector before retrying
  staging installation. Do not lower the memory gate or restart the application
  outside the normal deployment procedure. Production host installation follows
  successful staging verification.
- Setup API credentials expire November 30, 2026 where the service offered an
  expiration control. Renew the telemetry credentials before expiry; the
  Synthetic Monitoring API token has a separate revoke lifecycle. Credential
  values are kept out of Git and must be retained in protected operator storage.
  A final Terraform refresh after external secret configuration reports no
  changes; its saved plan contains none of the webhook, claim, or telemetry
  credential values.

## Verified follow-up — December 1, 2026

See [the live audit](observability-audit-2026-12-01.md) for credential failures,
current host installation gaps, Cloudflare pricing impact and remaining verification.
The November 1 rollout section above is historical.

## Data collected

- Alloy scrapes loopback node_exporter, the existing container-state textfile
  collector, the protected Spring Actuator Prometheus endpoint, and its own
  health metrics once per minute. Only named metric families and bounded labels are retained. Route-template, JVM
  pool, and GC dimension labels are preserved so distinct series cannot collide.
- Alloy tails the stable `boardbuddy_backend_logs` Docker volume and reads only
  the Caddy, container-metrics, and R2-backup systemd units. It keeps warning and
  error lines, drops lines over 768 bytes, and applies credential, email, phone,
  identity-field, and IP redaction before forwarding. This is a safeguard, not a
  substitute for keeping secrets and personal information out of application
  logs.
- Grafana's public HTTPS checks call the existing staging and production
  `/actuator/health` URLs every five minutes from one selected public probe.
- Incident evidence uses code-owned PromQL and Loki selectors, a 30-minute
  window, response and output byte limits, allowlisted labels, and sanitized log
  lines. It also includes a small number of recent GitHub deployment statuses
  and local commits. Alert text and annotations are never passed to Codex.

The backend endpoint is authenticated by `METRICS_SCRAPE_TOKEN` and published on
loopback port 9091 by Compose. The scrape token is not an application JWT. Alloy
does not mount the Docker socket, open a listening network port, or discover
arbitrary containers. Its service is memory- and CPU-limited.

## Application logging and request correlation

### Structured Logback format

Application logging is configured in `src/main/resources/logback-spring.xml`
using Spring Boot 4's native `StructuredLogFormatter` / `JsonWriter` API (zero
external logging dependencies) via `BoardBuddyLogEncoder`,
`BoardBuddyStructuredLogFormatter`, and `OptionalRollingFileAppender`:

- **`local`, `test`, and `ci`** (any `OBSERVABILITY_ENVIRONMENT` other than
  `staging` or `production`): emits human-readable console output that explicitly
  prints `[%X{requestId:-}]`. File logging stays inactive unless
  `logging.file.name` (`LOGGING_FILE_NAME`) is set, so tests and local runs never
  create stray log files.
- **`staging` and `production`** (`OBSERVABILITY_ENVIRONMENT=staging|production`):
  emits single-line JSON to both stdout and the bounded rolling file configured
  by `LOGGING_FILE_NAME` (`/var/log/boardbuddy/application.log` on the canonical
  backend container and `/var/log/boardbuddy/application-candidate.log` on the
  temporary bridged deployment candidate so concurrent containers never contend
  on active or rotated files). Each JSON line is enforced to at most **720 UTF-8
  bytes** (including the trailing newline, leaving 48 bytes of headroom below
  Alloy's 768-byte drop limit) so multi-byte Korean messages and exceptions
  never exceed Alloy's 768-byte drop limit or produce invalid JSON:
  - `timestamp` (ISO-8601 UTC)
  - `level` (`INFO`, `WARN`, `ERROR`, etc.)
  - `logger` (abbreviated to stay concise)
  - `message` (single-line sanitized, shrunk at Unicode code-point boundaries only
    after `exception` if needed to satisfy the 720-byte UTF-8 budget)
  - `requestId` (canonical lowercase UUID from `MDC["requestId"]`, omitted when
    outside a request)
  - `environment` (`OBSERVABILITY_ENVIRONMENT`)
  - `revision` (`APP_REVISION`)
  - `exception` (optional concise single-line class, message, top frames, and
    root cause, shrunk first at Unicode code-point boundaries to fit the
    720-byte UTF-8 budget)
- **Rolling-file bounds**: `application.yaml` preserves the bounded
  `SizeAndTimeBasedRollingPolicy` (`10MB` max file size, `7` daily archives,
  `200MB` total cap, `clean-history-on-start: true`), writing `application.log`
  (canonical) and `application-candidate.log` (bridged candidate) into the
  `boardbuddy_backend_logs` Docker volume. `ops/monitoring/agent/config.alloy`
  discovers `application*.log`, parses JSON `level` via `stage.json`, and keeps
  only `WARN`/`ERROR`/`FATAL` JSON entries (with raw-line severity fallback for
  non-JSON JVM startup output) without corrupting JSON during redaction.

### Request ID correlation and PII-safe HTTP access summary

- `RequestIdFilter` (`Ordered.HIGHEST_PRECEDENCE + 10`) runs before Spring
  Security so even 401/403 responses carry a correlation ID. It accepts an
  incoming `X-Request-Id` header **only** when it strictly matches a canonical
  UUID (normalized to 36-character lowercase); missing, arbitrary, PII-like, or
  malformed values are replaced with a fresh `UUID.randomUUID()`. It stores the
  ID in `MDC["requestId"]`, echoes `X-Request-Id` on the response, and clears
  the MDC key in `finally`.
- `HttpAccessLogFilter` (`RequestIdFilter.FILTER_ORDER + 1`) logs one compact
  summary line after every request completes:
  `http_access method=<METHOD> path=<ROUTE_PATTERN_OR_TOKEN> status=<CODE> durationMs=<MS> requestId=<UUID>`.
  - **Matched route templates only**: `path` is resolved strictly from Spring
    MVC's `HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE` (for example
    `/api/season-house-invitations/{token}/preview`). When no controller pattern
    matches (unmatched 404 or Spring Security 401/403 before MVC dispatch), it
    logs a fixed placeholder (`<unmatched>`, `<rejected>`, or `<unresolved>`)
    and **never** logs the raw `requestURI`.
  - **Log levels**: `INFO` for `< 400`, `WARN` for `400..499`, `ERROR` for
    `>= 500` (including uncaught exceptions). This lets Alloy's parsed `level`
    filter ship request failures to Grafana Cloud Loki without flooding the Free
    tier with routine `2xx` traffic.
  - **Health/scrape noise suppression**: healthy (`< 400`) requests to
    `/actuator/health`, `/actuator/health/**`, and `/actuator/prometheus` are
    logged at `DEBUG` only (skipped at `INFO`). Failing (`>= 400`) probes or
    unauthorized scrapes are still logged at `WARN`/`ERROR`.
  - **Zero-PII guarantee**: `HttpAccessLogFilter` logs only the HTTP method,
    matched MVC route template (or fixed placeholder), status code, duration,
    and canonical UUID `requestId`. It **never** logs raw URI paths, invitation
    tokens, query strings, request/response headers, cookies, bearer/OAuth
    tokens, phone numbers, email addresses, client IPs, or request/response
    bodies.

### Live-host Alloy rollout and retention checklist

Before enabling live log shipping on DigitalOcean hosts (tracking the gaps
recorded in [the live audit](observability-audit-2026-12-01.md)):

1. **Rotate expired telemetry and management tokens**: replace the expired
   Grafana Cloud management, Prometheus/Loki read, and Prometheus/Loki write
   tokens plus the Cloudflare management token in protected operator storage and
   update GitHub secrets (`GRAFANA_METRICS_READ_TOKEN`,
   `GRAFANA_LOGS_READ_TOKEN`) and host secret files under
   `/etc/boardbuddy/monitoring-agent/secrets/`.
2. **Satisfy staging host prerequisites**: restore at least 256 MiB available RAM
   on `boardbuddy-stg` without lowering `install-agent.sh`'s memory gate, install
   the Debian `acl` package (`setfacl`), provision `METRICS_SCRAPE_TOKEN` through
   the normal backend deployment flow (never restarting the app outside the
   standard deploy), and update the host container-metrics collector.
3. **Install and verify Alloy on staging first, then production**: run
   `ops/monitoring/agent/install-agent.sh` on staging, confirm JSON `WARN`/`ERROR`
   lines from `/var/lib/docker/volumes/boardbuddy_backend_logs/_data/application*.log`
   and Prometheus scrapes arrive in Grafana Cloud with `requestId`, `environment`,
   and `revision` intact, and only then repeat on production.
4. **Verify 3-month access-log retention separately from Grafana Cloud Free**:
   Grafana Cloud Free retains shipped Loki logs for **14 days**, and the backend
   container rolling-file policy keeps up to **7 days / 200 MB** of local
   application logs. If operational or privacy/compliance policy requires
   **3-month access-log retention**, verify and maintain that 90-day retention on
   the edge/host access-log store (for example Caddy/reverse-proxy access logs or
   archived host storage with bounded rotation and PII redaction) rather than
   relying on Loki's 14-day Free-tier window or the 7-day backend rolling volume.

### Preparing an access-log retention change

`python3 ops/monitoring/access_retention.py ENV SOURCE CANDIDATE --peak-mib-per-day PEAK --log-budget-mib BUDGET`
writes a private review file for the observed 100 MiB Caddy configuration.
Use the rounded-up peak daily uncompressed volume with growth headroom. Reserve
space for backups, database growth, image rollback and temporary compression
before assigning a log budget. The command refuses to overwrite an existing
file and changes only the selected site's archive count and age.

Compare the candidate privately, validate it with the installed Caddy version
and preserve ownership, permissions and a rollback copy. For the same output
filename, schedule the restart required by [Caddy file logging](https://caddyserver.com/docs/caddyfile/directives/log#file)
or separately plan a filename cutover and expiration of old files. A reload
alone cannot verify this change. Check real rotation, available space, oldest
retained timestamps and expiry of low-volume files in staging before production.
The 90-day sizing estimate cannot recover missing historical logs or guarantee
per-record deletion times. Do not forward raw Caddy files to Loki.

## Cost and safety limits

The configuration is designed for Grafana Cloud Free and Cloudflare Workers Free
at the expected low event volume. Grafana currently lists 10,000 Prometheus
active series, 50 GB of logs, 100,000 Synthetic Monitoring executions, and
14-day retention in its [Free offering](https://grafana.com/pricing/). Two one-probe checks at five-minute
intervals use about 17,280 executions in a 30-day month when each run rounds up
to one minute; telemetry, series, and the account's existing usage still count
toward the account allowance. Check the account's usage before enabling it.

Cloudflare Workers Free currently includes 100,000 requests per day and 10 ms CPU
per invocation. SQLite Durable Objects include 5 million row reads and 100,000
row writes per day, plus 5 GB total stored data. The Worker accepts at most ten
alerts in a 64 KiB signed request and bounds active investigations and retries.
Durable Object storage-operation counts and all other Workers in the account
share platform allowances; see [Cloudflare's current limits](https://developers.cloudflare.com/workers/platform/pricing/)
and check account usage after rollout.

From December 1, 2026, Workers Logs use the shared account-level
[Cloudflare Observability allowance](https://developers.cloudflare.com/observability/pricing/):
Free includes 0.5 GB ingestion per day and seven-day retention; further ingestion
stops until 00:00 UTC after the daily allowance is exhausted. Paid includes 50 GB
ingestion and 10 GB-month storage per billing cycle, with overages of $0.25/GB
and $0.10/GB-month respectively. This covers persisted logs/traces, separately
from Worker execution and Durable Object storage. This Worker's persisted request
logs are sampled at 10%, traces are disabled, and Logpush is disabled. Other
account datasets share the allowance, so its investigation budget does not cap
logging usage or the account's bill. The live account plan and usage must be
checked with renewed management access before estimating charges.

Worker limits are deliberately lower than platform limits: 2 normal investigations
per environment per day, 4 total per day and 30 per month; per-environment and
per-alert cooldowns; and separate staging simulation limits of 1 per day and 4
per month. The AI workflow is disabled by default. Enabling it requires an
OpenAI API key and can incur API charges; select a model and set an operator-owned
spending limit before setting `INCIDENT_AI_ENABLED=true`. No paid service is
created by Terraform, and this repository does not contain credentials. The
Worker caps qualified normal incidents at 30 per month, but this code does not
enforce a fixed-dollar OpenAI API cap. Including the separate four-per-month
simulation budget, enabling AI can produce up to 34 model calls per month. Keep AI
disabled until billing alerts or an account spending limit are configured.

The Worker accepts only known alert names and fixed environment/host labels. It
never accepts a command, URL, query, branch, or arbitrary workflow input from an
alert. GitHub Actions has read-only repository access for evidence collection;
the separate report job has issue-write access. Codex has read-only sandbox
access, no deployment credentials, and no shell or cloud credentials. The only
GitHub write performed by the workflow is creating or updating its deduplicated
incident issue; a signed callback records completion in the Durable Object. Set
`INCIDENT_OPERATOR` to a GitHub login to assign the issue and use GitHub's issue
notification. Each job has a 2–5 minute timeout and dispatch attempts are capped;
the monthly incident cap bounds the number of runs. GitHub Actions included
minutes depend on the repository's account plan, so check [Actions billing](https://docs.github.com/en/actions/concepts/billing-and-usage)
and set an account spending budget. No Slack or Teams channel is configured in
this repository.

## One-time setup

1. Create or select the Grafana Cloud stack and its existing Prometheus and Loki
   data sources. Record the Grafana base URL, Prometheus data source UID, metrics
   and logs instance IDs, remote-write endpoints, and read/write access tokens.
   Create a Synthetic Monitoring access token and select one enabled public
   probe ID. Terraform needs `GRAFANA_URL`, `GRAFANA_AUTH`,
   `GRAFANA_SM_ACCESS_TOKEN`, and the region-specific `GRAFANA_SM_URL`.
2. Create a Cloudflare API token restricted to Workers Scripts read/write and
   record the account ID and `workers.dev` subdomain. Create an R2 access key
   scoped to the existing `boardbuddy-terraform-state` bucket and provide it to
   Terraform with `AWS_ACCESS_KEY_ID` and `AWS_SECRET_ACCESS_KEY`. The backend
   example uses that existing state bucket and the
   `boardbuddy/observability/terraform.tfstate` key.
3. Build and validate the Worker, then initialize Terraform from this directory:

   ```sh
   cd ops/incidents/worker
   npm ci
   npm run check
   npm test
   npm run build
   cd ../../../infra/observability
   terraform init -backend-config=backend.hcl
   terraform plan -var-file=terraform.tfvars
   ```

   Start with `worker_pipeline_enabled=false`,
   `allow_staging_simulation=false`, and `backup_metrics_enabled=false`. Copy
   `backend.hcl.example` and `terraform.tfvars.example` to local files ignored by
   Git and replace every placeholder. Use the locked provider versions in
   `versions.tf`. Review the plan before applying. The Worker resource has
   `prevent_destroy`; its HMAC, claim, and GitHub tokens are intentionally set
   outside Terraform so they do not enter state.
4. Create three random secrets of at least 32 characters and set them as Cloudflare
   Worker secrets: `GRAFANA_WEBHOOK_SECRET`, `WORKFLOW_CLAIM_TOKEN`, and
   `GITHUB_DISPATCH_TOKEN`. Add them under Workers & Pages →
   `boardbuddy-incident-ingress` → Settings → Variables and Secrets, or use
   `wrangler secret put <NAME>` without placing values in shell history. Keep
   their values in an approved secret manager.
   Configure the Grafana contact point's webhook URL from Terraform at
   `<incident_worker_url>/v1/grafana`; enable HMAC-SHA256 with the first secret,
   signature header `X-Grafana-Alerting-Signature`, and timestamp header
   `X-Grafana-Alerting-Timestamp`. The contact-point webhook block is ignored by
   Terraform after creation so the UI-managed HMAC secret is not removed or saved
   in Terraform state.
5. Add GitHub repository variables:

   | Variable | Value |
   | --- | --- |
   | `INCIDENT_WORKER_URL` | Terraform's Worker URL |
   | `GRAFANA_PROMETHEUS_URL` | Existing Prometheus query API base URL |
   | `GRAFANA_METRICS_USER` | Prometheus instance ID |
   | `GRAFANA_LOKI_URL` | Existing Loki query API base URL |
   | `GRAFANA_LOGS_USER` | Loki instance ID |
   | `INCIDENT_AI_ENABLED` | `false` |
   | `INCIDENT_OPERATOR` | Optional GitHub login to assign incident issues to |

   Add secrets `WORKFLOW_CLAIM_TOKEN`, `GRAFANA_METRICS_READ_TOKEN`, and
   `GRAFANA_LOGS_READ_TOKEN`. The claim token must match the Worker secret. Set
   `INCIDENT_OPERATOR` to a GitHub login if GitHub issue assignment should notify
   the operator. Leave `OPENAI_API_KEY` unset while AI is disabled. If AI is later
   approved, also set `INCIDENT_CODEX_MODEL` and `INCIDENT_CODEX_CLI_VERSION`,
   add `OPENAI_API_KEY`, then explicitly change `INCIDENT_AI_ENABLED` to `true`.
   The GitHub dispatch token should be a fine-grained token limited to this
   repository's Actions workflow dispatch permission.
   Merge the feature workflow into `develop` through the normal feature PR. The
   production run ref is `main`; it becomes available after the normal staged
   `develop`-to-`main` promotion includes the workflow. This repository's default
   branch is `main`, and GitHub requires a `workflow_dispatch` workflow to exist
   on that branch before dispatching it, including dispatches targeting
   `develop`. Verify staging telemetry and local simulation before the normal
   promotion; run the hosted incident simulation after the workflow is present
   on `main`. Do not bypass the release workflow with a feature PR to `main`.
   See [GitHub's dispatch requirements](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/manually-run-a-workflow).
6. Apply the initial Terraform plan and verify dashboards, alert rules, the
   synthetic checks, and the Worker `/_health` endpoint. On each host, set the
   per-environment `METRICS_SCRAPE_TOKEN` in `/opt/boardbuddy/.env`; put the same
   token in `/etc/boardbuddy/monitoring-agent/secrets/backend-metrics-scrape-token`.
   Create `/etc/boardbuddy/monitoring-agent/secrets/grafana-metrics-write-token`
   and `grafana-logs-write-token` for Grafana's separate write tokens. Populate
   the non-secret `/etc/boardbuddy/monitoring-agent/agent.env` from
   `agent.env.example`. Install the agent on staging after node_exporter, the
   metrics timer, the first backend deployment, and its stable log volume are
   present. The installer validates the local backend scrape and Alloy config
   before enabling its systemd service. Install Debian's `acl` package if
   `setfacl` is unavailable. Repeat for production after staging checks pass.
7. Verify metrics, logs, dashboards, synthetic checks, alert firing, and alert
   recovery in staging. Before the hosted simulation, confirm the workflow is
   present on the default branch, its `develop` copy is available, and all
   Worker/GitHub secrets and variables above are configured. Explicitly set
   `worker_pipeline_enabled=true` only when ready to accept incident dispatches
   for both environments. Keep `INCIDENT_AI_ENABLED=false` for the first test.
   For the end-to-end simulation, temporarily set
   `allow_staging_simulation=true` (or the equivalent plain-text Worker binding
   `ALLOW_STAGING_SIMULATION=true` if managing that binding manually), then use
   `ops/incidents/simulate_staging.py` with
   `CONFIRM_STAGING_SIMULATION=RUN`. It targets only the Worker URL, staging
   label, and the dedicated `BoardBuddySimulation` alert; it dispatches the
   repository workflow and creates or updates an issue. Turn simulation back
   off after verification. The local Worker test already exercises the complete
   signed webhook, dispatch, claim, callback, and report path without a cloud
   request.
8. Once the production backup timer emits real success metrics, set
   `backup_metrics_enabled=true` and apply to enable backup alerts. Never seed
   test success values on production.

## Future approved remediation

The first bounded recovery implementation is documented in
[Automated Recovery](automated-recovery.md). Its separate workflow uses fixed reviewed actions,
the existing environment/SSH boundary, deployment locking, durable retry limits and post-action
verification. It starts disabled and does not grant remediation permissions to investigation.

Investigation remains diagnosis-only. Future remediation should be a separate
job keyed only by a finite `action_id` allowlist implemented in reviewed code,
never a command or script emitted by Codex. Each action should declare its
preconditions, require GitHub Environment approval, run outside the read-only
Codex job, and verify the expected post-action health signal before completion
is reported. Production deployment, SSH, Terraform, and database credentials
must stay out of the investigation job.

## Optional DigitalOcean Insights for staging

DigitalOcean Monitoring is a free, opt-in secondary diagnostic view. It is not
part of Grafana's alert pipeline, and no production alert depends on it. In the
DigitalOcean control panel, open the existing STG Droplet and select **Insights**
to compare its built-in bandwidth and disk I/O graphs with Grafana. If CPU,
memory, load-average, or disk-usage graphs are missing, follow DigitalOcean's
current [metrics-agent installation guide](https://docs.digitalocean.com/products/monitoring/how-to/install-metrics-agent/)
for that existing STG Droplet, then confirm `do-agent` is active and reload
**Insights**. Review the official installer before running it with `sudo`; this
is an optional host package change, not a Terraform Droplet change. On Debian or
Ubuntu, the official installation command is:

```sh
curl --fail --location --proto '=https' --tlsv1.2 \
  --output /tmp/do-agent-install.sh \
  https://repos.insights.digitalocean.com/install.sh
less /tmp/do-agent-install.sh
sudo bash /tmp/do-agent-install.sh
systemctl is-active do-agent
```

The metrics agent sends system metrics outbound to DigitalOcean and does not export them to
Grafana, so use the two control panels for comparison only. Do not create
DigitalOcean resource alerts unless a separate secondary notification policy is
intentionally chosen.

## Local validation

Run the same validation steps used by `.github/workflows/monitoring.yml`:

```sh
cd ops/incidents/worker
npm ci
npm run check
npm test
npm run build
cd ../../..
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s ops/incidents/test -p 'test_*.py' -v
bash -n ops/monitoring/agent/install-agent.sh
bash -n ops/monitoring/collect-container-metrics.sh
ops/monitoring/test/container-metrics-test.sh
```

CI additionally checks Alloy with the pinned Alloy image and runs Terraform
format, initialization without a backend, and validation. Atlas remains the
schema authority; this feature changes no schema files and does not alter the
existing deployment or backup order.


## Merge and activation behavior

Merging these monitoring files into `develop` or `main` runs validation only.
The backend deployment workflow excludes all monitoring, incident, Terraform,
and Codex instruction paths. A merge which also changes application files still
runs the existing staging/production deployment workflow.

Activation is a separate operation: deploy the Terraform resources, configure
secrets and GitHub variables, install Alloy on the hosts, and explicitly set
`worker_pipeline_enabled=true`. `INCIDENT_AI_ENABLED=true` separately enables
Codex diagnosis. The incident workflow accepts only dispatches with an
existing authenticated Worker incident claim. It can write an incident issue;
it contains no remediation or deployment job.

Durable Object expiration is implemented in application code because the
storage API has no native TTL option. Values expire immediately on reads, and
an hourly alarm sweeps a bounded page of unused expired keys. Cleanup may lag
logical expiration; budgets and cooldowns are enforced independently of cleanup.

## Application error tracking (GlitchTip)

GlitchTip complements Grafana metrics and logs with exception grouping, stack
traces, and release correlation across backend, web, and mobile using the
Sentry protocol. Leaving the DSN unset disables error reporting locally and in
CI without affecting runtime behavior.

### Environment configuration

Provision separate GlitchTip projects (one per surface, or environment-tagged
DSNs with strict environment variables) and configure only HTTPS DSNs in hosted
environments:

| Surface | DSN variable | Environment variable | Release format | Where configured |
| --- | --- | --- | --- | --- |
| Backend (`BoardBuddy_Backend`) | `GLITCHTIP_DSN` | `OBSERVABILITY_ENVIRONMENT` (`staging` \| `production`) | `boardbuddy-backend@<APP_REVISION>` | Host `/opt/boardbuddy/.env` |
| Web (`apps/web`) | `VITE_GLITCHTIP_DSN` | `VITE_OBSERVABILITY_ENVIRONMENT` (`staging` \| `production`) | `boardbuddy-web@<version>+<sha7>` | Vercel Preview (`staging`) & Production (`production`) |
| Mobile (`apps/mobile`) | `EXPO_PUBLIC_GLITCHTIP_DSN` | `EXPO_PUBLIC_OBSERVABILITY_ENVIRONMENT` (`staging` \| `production`) | `boardbuddy-mobile@<version>` | EAS `staging` & `production` environment variables |

### Privacy and zero-PII posture

- **Backend (`GlitchTipConfiguration`)**: `sentry.send-default-pii=false`,
  `sentry.max-request-body-size=NONE`, `sentry.traces-sample-rate=0`. The
  `BeforeSendCallback` drops log-derived events (`event.logger != null`),
  clears `event.user` and `event.request`, and attaches only the trimmed,
  bounded non-PII `requestId` tag from SLF4J MDC (`RequestIdFilter`) so an
  exception can be correlated with filtered backend logs.
- **Web (`apps/web/src/lib/observability.ts`, `PageBoundary.tsx`)**:
  `sendDefaultPii: false`, `tracesSampleRate: 0`, strips `user`, cookies,
  headers, bodies, and URL query/fragment strings in `beforeSend` and
  `beforeBreadcrumb`. `PageBoundary` reports view-level render crashes via
  `captureException` with only non-PII `boundary` and `view` tags.
- **Mobile (`apps/mobile/src/lib/observability.ts`, `_layout.tsx`)**:
  Zero-extra-native-dependency Sentry Envelope reporter over HTTPS `fetch`.
  Enforces HTTPS DSN and `staging`/`production` environment, scrubs tokens,
  emails, phone numbers, and query/fragment strings from messages/frames,
  never sends `user` or `request` objects, applies per-fingerprint dedupe and
  rate limits, and reports crashes from the root Expo Router `ErrorBoundary`
  and global JS error handler.

### Staging verification

1. Create the GlitchTip project(s) and copy the HTTPS client DSNs. Keep DSNs in
   host/Vercel/EAS secret configuration — never commit them to Git.
2. **Backend staging**: Set `OBSERVABILITY_ENVIRONMENT=staging` and
   `GLITCHTIP_DSN=https://...` in `/opt/boardbuddy/.env` on the staging host
   and deploy through the normal `develop` pipeline. Confirm the application
   starts cleanly (`/actuator/health` is `UP`) and verify in GlitchTip that a
   controlled server-side test error arrives with:
   - `environment: staging`
   - `release: boardbuddy-backend@<APP_REVISION>`
   - `requestId` tag matching the `X-Request-Id` response header / backend log line
   - no `user`, `request`, headers, cookies, or body fields
3. **Web staging**: Set `VITE_GLITCHTIP_DSN` and
   `VITE_OBSERVABILITY_ENVIRONMENT=staging` on Vercel Preview (`develop`).
   Trigger a controlled error in staging preview and confirm it arrives with
   `environment: staging`, `release: boardbuddy-web@...`, `boundary`/`view`
   tags (for `PageBoundary` crashes), and no `user`, cookies, tokens, or query
   strings.
4. **Mobile staging**: Set `EXPO_PUBLIC_GLITCHTIP_DSN` and
   `EXPO_PUBLIC_OBSERVABILITY_ENVIRONMENT=staging` in the EAS `staging`
   environment, build a staging client, and confirm a controlled error arrives
   with `environment: staging`, `release: boardbuddy-mobile@<version>`,
   `platform` / `boundary` tags, and zero PII.
5. Configure GlitchTip alert rules / notification routing after staging
   verification passes, then apply the corresponding `production` DSNs and
   `*_OBSERVABILITY_ENVIRONMENT=production` values.
