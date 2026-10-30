# Observability rollout — issue 2

Status: configuration in development. Node exporter 1.11.1 and the container
metrics timer were installed on both application hosts on 2026-09-13 and verified
loopback-only; the central stack and application integrations are not deployed.

Hosting decision: use a separate, self-hosted micro monitoring server (reconfirmed
2026-09-14). This avoids resizing the mostly idle staging application host and
keeps production visibility independent from staging deployments and failures.

The existing DigitalOcean private VPC is the service network. Staging is
`10.104.0.2` and production is `10.104.0.3`; neither host currently has Tailscale.

## Topology

Run Prometheus, Loki, Grafana, GlitchTip, and the monitoring host's node exporter
in the isolated `boardbuddy-monitoring` Compose project. Keep ports 3000, 8000,
and 9090 on loopback. Bind the log-ingest proxy's port 3100 only to the monitoring
server's private VPC address and permit it only from the two application hosts
(`10.104.0.2` and `10.104.0.3`). Loki itself is not published: the
proxy accepts only `/loki/api/v1/push`, requires Basic authentication, and
returns 404 for query and administration paths.

A practical low-volume starting size is 1 vCPU, 2 GB RAM, 25 GB disk, and 2 GB
swap. The Compose limits are tuned for this budget, but 2 GB is intentionally
tight: record real usage after rollout and resize to 4 GB if sustained available
memory falls below 15% or swap churn appears. Prometheus is bounded to 15 days or
1 GB; Loki retains production logs for 7 days and staging logs for 3 days; and
GlitchTip retains events/files for 14 days. Disk-pressure alerts remain necessary
because Loki's filesystem store cannot enforce a disk-size quota.

## Host and backup metrics

Run node_exporter as an unprivileged native Linux service on both application hosts.
The committed unit defaults to loopback. To allow the separate Prometheus host,
set `NODE_EXPORTER_LISTEN` to each application's private VPC address and port 9100
in `/etc/boardbuddy/node-exporter.env`. Permit it only from the monitoring server's
private address. Never use 0.0.0.0 or open public port 9100. The monitoring host
uses the read-only containerized node exporter and publishes no exporter port.

`ops/monitoring/install-node-exporter.sh` installs node_exporter 1.11.1 for
Linux amd64 or arm64, verifies the release archive against its committed SHA-256,
creates its unprivileged account and textfile directory, and enables the hardened
service. Review the version and checksums against the upstream release before an
upgrade; do not change one without the other.

The same installer enables a root oneshot timer that reads only the two expected
container names through the local Docker socket and atomically publishes their
present/running/healthy/restart values to node_exporter's textfile collector. No
Docker API or socket is exposed to the network or mounted into the long-running
Alloy agent.

Enable
`BACKUP_METRICS_FILE=/var/lib/node_exporter/textfile_collector/boardbuddy_backup.prom`
in the existing root-only backup environment file. Run a supervised backup and
confirm node_exporter returns the three boardbuddy_backup metrics. Do not seed
fake success metrics. Staging backups are optional until their schedule is enabled;
set `backup_expected=true` in its target file when they are expected.

The monitoring Compose project provides a bounded Prometheus store, exposed only
on loopback. Replace the target addresses with private addresses reachable from
that container. Staging and production targets are `10.104.0.2` and `10.104.0.3`.
Verify both from the Prometheus container before acceptance. Use an SSH tunnel
for the local Grafana UI.

Host-down, low-memory, disk-pressure, failed/stale backup, missing expected backup
metrics, backend health/error/latency, public health, TLS expiry, and central
component availability have separate alerts. Missing metrics detection is
essential: threshold comparisons alone cannot alert on a series that never existed.
Alerts currently appear in Prometheus only; notification delivery requires
Alertmanager routing and a selected destination.

## Monitoring server installation

Copy `monitoring.env.example` to the documented root-owned configuration location,
create the required secret files, and run `install-monitoring.sh`. Add
`--with-glitchtip` after its two additional secret files are present. The installer
rejects a shared staging/production scrape token, installs reviewed runtime files
under `/opt/boardbuddy-monitoring`, validates Compose, and starts the selected stack.

Grafana is provisioned on loopback port 3000 with sign-up and anonymous access
disabled. Put its random administrator password in
`/etc/boardbuddy/monitoring/secrets/grafana-admin-password`; set
`GRAFANA_ROOT_URL` only after choosing its HTTPS domain. The initial dashboard
shows host/backend availability, backup freshness, memory, disk, HTTP rate and
p95 latency. Reach the loopback UI through an SSH tunnel until HTTPS is ready.

The central stack probes both public API health URLs from outside the application
hosts. It alerts independently on an unhealthy edge/API route and on TLS
certificates with fewer than 14 days remaining. Comparing these probes with the
private backend scrape distinguishes Caddy/DNS/TLS failures from an application
process failure.

Install Caddy on the monitoring host as the only public listener on ports 80 and
443. Add an HTTPS virtual host such as `errors.boardbuddy.kr` that proxies to
`127.0.0.1:8000`; do not publish GlitchTip's container port publicly. Keep Grafana
loopback-only initially.

GlitchTip 6.2.6 and PostgreSQL 17.6 are behind the explicit `glitchtip` Compose
profile. The low-volume setup uses PostgreSQL for task queue, cache, and sessions,
keeps user/organization creation closed, retains events for 14 days, and exposes
the UI only on loopback port 8000. Create root-owned `glitchtip-secret-key` and
`glitchtip-postgres-password` files in the secrets directory; the database password
must be random and alphanumeric because it is placed in the constructed database
URL. Start it with `install-monitoring.sh --with-glitchtip`. Create the initial
administrator interactively, configure HTTPS and SMTP, then create four projects:
backend-staging, backend-production, web-staging, and web-production. Back up the
GlitchTip PostgreSQL volume before relying on it for incident history.

## Protected application metrics

Each backend publishes `/actuator/prometheus`. The endpoint requires a dedicated
bearer token; ordinary account JWTs do not grant access. Configure a different
random token in each application host's `/opt/boardbuddy/.env` as
`METRICS_SCRAPE_TOKEN`, and write the corresponding values to the central
server's root-owned `staging-metrics-token` and `production-metrics-token` files.
Set `METRICS_BIND_IP` to the application host's private VPC address and permit
port 9091 only from the monitoring server's private address. The normal API port
binds to loopback for Caddy.

## Restricted log collection

The application writes rolling logs to the stable `boardbuddy_backend_logs`
Docker volume. Rotation is capped at 200 MB and seven days on each host. The
Alloy agent mounts that volume and `/var/log/caddy` read-only; it neither mounts
the Docker socket nor discovers unrelated containers. Before shipping, it replaces
bearer credentials, common OAuth/password query values, email addresses, and
Korean mobile numbers. This is defense in depth: application code must still avoid
logging secrets and identity data.

Generate one random ingest password locally. Put the raw value in
`/etc/boardbuddy/monitoring-agent/secrets/loki-ingest-password` on each application
host. Put only its Caddy hash in
`/etc/boardbuddy/monitoring/secrets/loki-ingest-password-hash` on the monitoring server.
Do not paste either value into an issue or chat:

```sh
openssl rand -base64 36
docker run --rm -it caddy:2.10.2-alpine caddy hash-password
```

Set `MONITORING_BIND_IP` in the central `monitoring.env` to the monitoring
server's private VPC IPv4 address.
On each application host, copy `agent.env.example` to
`/etc/boardbuddy/monitoring-agent/agent.env`, set its environment and private Loki
push URL, and run `ops/monitoring/agent/install-agent.sh` as root. The backend must
have been deployed once so the external log volume exists. The agent's position
database is persistent, so restarts resume instead of resending the whole file.

Grafana provisions Loki as a server-side datasource. Query production errors with
`{service="boardbuddy-backend", environment="production"} |= "ERROR"`; no Loki
port is needed from an operator laptop.

## Error reporting and deployment settings

The Spring Boot 4 SDK removes request and user objects before sending exceptions,
discards log-derived duplicate events, does not send request bodies/default PII,
and keeps tracing disabled. Configure these values separately on each backend:

```dotenv
OBSERVABILITY_ENVIRONMENT=staging # production on the production host
METRICS_SCRAPE_TOKEN=<different-random-value-per-environment>
METRICS_BIND_IP=<this-host-private-vpc-ip>
GLITCHTIP_DSN=<matching-backend-project-dsn>
```

In Vercel, scope `VITE_GLITCHTIP_DSN` and
`VITE_OBSERVABILITY_ENVIRONMENT=staging` to Preview deployments from `develop`.
Scope the production project's DSN and `production` value to Production deployments
from `main`. DSNs are ingestion identifiers rather than administrator credentials,
but they still belong in deployment configuration, not source control.

## Remaining work before closing issue 2

- Provision a 1 vCPU, 2 GB RAM, 25 GB monitoring host in the existing DigitalOcean
  VPC with 2 GB swap, then provide its SSH user, public IP, and private IP.
- Bind both node exporters and both backend metrics listeners to their private
  VPC addresses, allowing ports 9100 and 9091 only from the monitoring host.
- Select the real alert destination. Add Alertmanager routing only after its
  receiver type is known; no notification credential belongs in this repository.
- Create the GlitchTip projects, configure their four DSNs, SMTP, HTTPS, and
  source-map upload credentials, then verify a controlled staging exception.
- Deploy the monitoring stack and log agents, test an alert and recovery in
  staging, and record resource use before production rollout.

Run `docker compose -f ops/monitoring/compose.yml config --quiet` and the monitoring
validation workflow before deployment. Atlas remains the sole schema owner. This
stack creates no MySQL schema objects and does not alter backup or application
deployment ordering.
