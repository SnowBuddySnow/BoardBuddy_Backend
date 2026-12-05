# Observability audit — 2026-12-01

Read-only API requests and SSH inspection were performed on December 1, 2026.
Credentials were read from protected operator files and never printed or committed.
One isolated, randomly fingerprinted STG resolved webhook verified HMAC handling
and disabled dispatch without creating an incident or sending a channel message.

## Findings

| Area | Live evidence | Impact |
| --- | --- | --- |
| Public service | PROD/STG `/actuator/health` return 200 / UP; both web home pages return 200 | No outage at these sampled endpoints. This does not verify authenticated journeys or all dependencies. |
| Grafana management | `/api/user` returns 401, `api-key.expired`, `Expired API key` | Stored management credential cannot manage dashboards, contact points or rules through API/Terraform. |
| Grafana evidence | Metrics `vector(1)` and Loki read return 401 / invalid token | Stored read credential cannot gather incident metrics/log evidence; GitHub read secrets were last updated November 1 but their encrypted values cannot be compared/read. |
| Grafana STG write credential | Authentication attempt returns 401 / invalid token | Existing stored write credential is unusable. No synthetic telemetry was written. |
| Synthetic Monitoring | Separate API token returns 200; STG and PROD health checks enabled, every 300 seconds, Seoul probe 13 | Check configuration survives the other token expirations. This does not prove recent probe results, rule evaluation or alert delivery. |
| Cloudflare management | Token verify reports expired at `2026-11-30T14:59:59Z`; Worker settings request returns 401 | Local management credential cannot inspect/change Worker settings, account plan or usage. Existing Worker deployment still runs. |
| Worker runtime/HMAC | `/_health` returns 200; isolated signed resolved request returns 200 / accepted 0 / disabled | HMAC secret still works; automated GitHub incident dispatch remains disabled. Zero incident workflow runs were found in GitHub. |
| STG host | Alloy units not found; agent directory absent; node-exporter and container metrics timer active; scrape token absent in app env; setfacl unavailable; available RAM about 130 MiB | No configured Alloy pipeline to forward host/backend metrics and logs. Installer's 256 MiB memory gate is unmet. |
| PROD host | Alloy units not found; agent directory absent; node-exporter and container metrics timer active; scrape token absent in app env; setfacl unavailable; available RAM about 1534 MiB | No configured Alloy pipeline. Memory gate is met at sampling time; remaining installer prerequisites still apply. |
| Discord | Neither repository has CI/deploy Discord secrets; repository webhook lists empty; existing workflows contain no Discord sender | Failure notification delivery is not configured. Grafana live contact-point configuration cannot be read with the expired management key. |

Initial Python-default-user-agent probes of workers.dev returned Cloudflare 1010;
a curl User-Agent returned 200 and the authenticated check succeeded. That initial
403 is not evidence of a Worker outage. Early Grafana probes transiently returned
503/404; retry established the management token's explicit expiration error.

## Cloudflare change and service boundaries

This is the December 1 **Observability pricing** change, not proof that the account
changed its Workers execution subscription. Live subscription and account usage
remain unverified because management credentials expired.

The incident ingress Worker persists sampled invocation/custom logs (10% sampling),
while traces and Logpush are disabled in source. Those persisted logs move to the
shared account Observability allowance. Free: 0.5 GB/day, seven-day retention,
ingestion pauses at the limit until 00:00 UTC (09:00 KST). Paid: 50 GB ingestion
and 10 GB-month storage per billing cycle; $0.25/GB ingestion and $0.10/GB-month
storage overages. Other datasets, including enabled R2 Data Access Logs, share
the same allowance. Merely using R2 for backups/state does not demonstrate that
R2 access logs are enabled.

BoardBuddy web is hosted on Vercel; backend traffic is served by DigitalOcean.
The Worker is only incident ingress, outside the user request path. This pricing
change therefore affects its diagnostic log availability and possible observability
charges, not application routing, Atlas/MySQL, R2 object storage billing, Worker
execution quotas, Durable Object persistence quotas or Cloudflare Tunnel operation.
At the log allowance limit, the documented behavior is loss of new stored logs;
that does not by itself disable the Worker webhook. No live account bill or quota
headroom is claimed here. Worker incident dispatch budgets limit investigations,
not requests, log bytes or account-wide use.

## Discord implementation and activation gaps

Feature PRs target develop. The independent workflow consumes trusted code and
GitHub metadata only. It classifies CI failures separately from actual Backend
or Web STG deployment job failures, including timeout. Vercel Production errors
use GitHub deployment statuses created by vercel[bot]. Observed Production records
have `production_environment=false`; matching the actual `Production` environment
avoids missing them. Previews are excluded. Coverage depends on Vercel publishing
a failure status: errors before a GitHub deployment exists still need a signed
Vercel webhook relay.

Both repositories need repository-level `DISCORD_CI_WEBHOOK_URL` and
`DISCORD_DEPLOY_WEBHOOK_URL`. GitHub workflow_run notification activation requires
normal promotion to the default branch main; develop merge alone is insufficient.
No notification was sent and no production deployment was performed in this audit.

Monitoring delivery should fan out from the existing Grafana **BoardBuddy incident
ingress** contact point to Discord, preserving the HMAC integration. Rules select
that contact point explicitly, so a separate notification policy does not reroute
them. Companion Terraform code ignores UI-managed webhook/Discord changes. No
Discord URL is supplied to Terraform configuration. Check provider redaction in
refreshed state before any cloud apply. Delivery must be tested with the Worker
pipeline and AI still disabled, then STG firing/resolved verified. Backend health
synthetics are not web-page synthetic checks; browser errors use separate GlitchTip
instrumentation in Web source.

## Next actions

1. Renew Grafana management/read/write and Cloudflare management credentials in
   protected storage. Replace the two GitHub evidence read secrets with renewed
   least-privilege credentials. Keep Synthetic Monitoring and HMAC credentials
   unless a separate rotation is intended; their current probes succeeded.
2. Resolve STG memory capacity without lowering the install gate. Configure
   METRICS_SCRAPE_TOKEN through normal deployment, install ACL support, then use
   the existing Alloy installer on STG and verify fresh telemetry. Follow with
   PROD only after staging succeeds. Preserve Atlas ownership, stable volumes,
   backup/dry-run/apply/convergence ordering and deployment review gates.
3. Read live alert states and probe freshness after authentication is restored;
   confirm contact points, account plan and billable Observability usage.
4. Register Discord secrets, review/merge feature PRs to develop, verify there,
   then perform the separate develop-to-main promotion before claiming the
   GitHub notification listeners are active. Complete real delivery checks.
5. Add direct Grafana Discord integration after renewed management access, then
   verify contact-point test and STG firing/resolved. No AI activation is needed.

## Evidence and official references

- [Latest sampled Backend STG deployment](https://github.com/SnowBuddySnow/BoardBuddy_Backend/actions/runs/46407212244)
- [Latest sampled Web STG deployment](https://github.com/SnowBuddySnow/BoardBuddy_Web/actions/runs/46601959858)
- [Grafana Cloud token behavior](https://grafana.com/docs/grafana-cloud/platform/security-and-account-management/security-and-access/authentication-and-permissions/access-policies/)
- [Cloudflare Observability pricing](https://developers.cloudflare.com/observability/pricing/)
- [Cloudflare Workers pricing](https://developers.cloudflare.com/workers/platform/pricing/)
- [GitHub event requirements](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows)
- [Discord webhook API](https://docs.discord.com/developers/resources/webhook)

Local notification fixtures do not replace staging, production or live Discord
verification. All cloud and host settings remain as observed.
