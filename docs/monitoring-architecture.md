# BoardBuddy monitoring architecture

Proposed rollout for the existing hosts. Merge, cloud apply and production activation are separate operations.

## Failure boundaries

```mermaid
flowchart LR
    Seoul[External Seoul probe] --> API[Public API health]
    Seoul --> Grafana[Grafana Cloud rules]
    subgraph Each host
        Node[Node exporter and container timer] --> Alloy
        Spring[Authenticated loopback metrics] --> Alloy
        Logs[Sanitized application events] --> Alloy
        Caddy[Edge access logs] --> Local[Restricted local retention]
    end
    Alloy --> Grafana
    Alloy --> Loki[Loki]
    Grafana -->|HMAC| Worker[Cloudflare Worker]
    Worker -->|Monitoring forum| Discord
    Worker -. Optional and disabled .-> Investigations[GitHub investigations]
    Actions[GitHub Actions] -->|CI and deploy forums| Discord
    Clients[Backend, Web and Mobile] -->|Filtered errors| GlitchTip
```

The external check remains useful if a host disappears. CI messages and the
monitoring forum have independent credentials and delivery paths. Operators
should also configure a separate email contact for monitoring delivery failures
and subscribe to failed notifier workflows. A Discord outage can affect all
three forums. The Worker health endpoint proves process reachability only.

## Verification order

1. Restore access to Grafana and Cloudflare. Verify existing contact routes,
   current rule evaluations and the last real probe sample. Run the [forum
   procedure](discord-alerts.md#grafana-monitoring-delivery). Keep test messages
   out of production. The public probe checks API health only. Add independent
   homepage and sign-in journey checks in a later change.
2. Check the container timer, exporter textfile error gauge and freshness
   timestamp. Keep the backend scrape endpoint on loopback. Configure the same
   random token in the backend environment and Alloy's protected token file.
   Deploy through the normal staging path. Confirm an authenticated 200
   and a rejected unauthenticated scrape. Supply separate scoped write credentials.
3. Measure available memory during a deployment and ordinary traffic. Require at
   least 256 MiB before installation. The existing unit limits memory to 256 MiB.
   Keep the staging gate closed if the host is under pressure. Additional swap
   cannot establish available physical memory. Assess a larger host only after
   measuring peak use and obtaining an approved cost and maintenance window.
4. Validate one Alloy instance on staging with both scrape targets up, fresh
   container timestamps, and a sanitized warning visible in Loki. Exercise a
   restart and verify there is no archive replay, secret leakage or memory
   exhaustion. Verify separate GlitchTip projects with synthetic exceptions.
   Check redaction and request correlation. Repeat for production only after
   staging is verified.
5. Keep raw Caddy traffic out of Loki. Check the access-log window separately.
   The observed ten 100 MiB archives and 720-hour age limit cannot deliver
   three months. For a 90-day operational target, plan 2160 hours and size
   the archive count from peak daily bytes × 90 / 100 MiB, rounded up with
   headroom. Verify space for MySQL, deploy backups and rollback images first.
   Test rotation and expiration on staging, then monitor oldest timestamps
   and disk use. A count limit can still evict data early and archived files
   cannot restore previously discarded history. Never extend raw-data retention
   merely by changing the application logger.

## Alert semantics

The binary gauges report 1 when healthy. Queries emit a positive failure value
for zero and an empty vector for healthy observations. Missing exporter, backend,
container presence or collector data has an explicit five-minute window.
The external probe runs every five minutes, so twelve minutes without samples
covers two missed checks plus scheduling jitter. Each rule's pending interval
also applies. Empty threshold results remain OK to avoid paging on healthy
samples. Confirm Grafana's live firing and recovery behavior after applying.

Run `python3 ops/monitoring/test/alert-expressions.py` with promtool 3.17.0 on PATH.
The test reads Terraform's actual selectors and evaluates them using synthetic
time series without contacting the hosted stack.
