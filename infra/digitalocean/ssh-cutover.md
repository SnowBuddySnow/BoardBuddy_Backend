# SSH firewall cutover

Read-only, pinned-host SSH checks on 2026-10-08 confirmed both hosts are reachable with the existing
operator deployment key and that neither has cloudflared installed. Neither host has an active Tailscale
service. The live deployment workflow still connects to their public IPs from GitHub-hosted runners.
Both GitHub Environments still have no `SSH_TRANSPORT` or `CF_ACCESS_SSH_HOSTNAME` variable and no
Cloudflare Access service-token secrets, so the deployment helper defaults to direct SSH.

| Environment | Public SSH target | Private VPC address |
| --- | --- | --- |
| Staging | `152.42.195.70:22` | `10.104.0.2` |
| Production | `206.189.93.103:22` | `10.104.0.3` |

The shared DigitalOcean firewall `7540b32e-4dc5-43de-b248-725900713ce9` currently allows public SSH.
Restricting it to an operator IP alone would block the current CI deployment. A replacement access
route is required for both the operator and CI.

## Selected route: Cloudflare Access

Use an outbound tunnel and SSH Access application per environment, with separate approved operator
and CI policies. Follow the
[official SSH guide](https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/use-cases/ssh/ssh-cloudflared-authentication/).
R2 alone does not provide this access route. On 2026-10-03 the account required Zero Trust enrollment:
its Free checkout displayed a saved card, terms acceptance and authorization for overage billing.
Enrollment must be completed by the account owner; it was not activated by this implementation.
On 2026-10-08 the Cloudflare One overview still presented `Get started` linking to onboarding,
not an activated account overview. No plan, payment authorization or terms were submitted.

### Domain prerequisite — Cloudflare active; recursive propagation/mail checks pending

On 2026-10-08 initial public DNS returned `ns.gabia.co.kr`, `ns1.gabia.co.kr` and `ns.gabia.net` as the
authoritative nameservers for `boardbuddy.kr`. The Cloudflare account initially had no configured
domains; following explicit owner approval, a Free zone was created and all eight existing records
were staged DNS-only with their original TTLs. Both assigned authorities matched the Gabia inventory
exactly. After separate cutover approval and Gabia's owner-verification handoff, the owner saved
the registrar change. Both Gabia and the `.kr` parent now return `conrad.ns.cloudflare.com` and
`rihana.ns.cloudflare.com`; existing API A records still point directly to the two Droplets.
Cloudflare's dashboard initially checked activation; a later read-only check on 2026-10-08 confirmed
activation and all eight records still DNS-only. Recursive NS caches have not fully converged.
All eight record values match through three public resolvers and both API health checks
return `UP`. No SSH route was provisioned.
The [published-tunnel prerequisites](https://developers.cloudflare.com/tunnel/get-started/) require
a domain on Cloudflare. Zero Trust activation alone will not make the planned SSH hostnames usable.

For the selected Free-plan published SSH route, a full DNS-hosting migration of `boardbuddy.kr`
from Gabia was approved and its registrar change is saved, including an approved original-nameserver
rollback plan for DNS-related failure. This does not move the registrar or change web/API hosting.
Keep the old Gabia zone intact during cache propagation, and confirm convergence and vendor/mail
checks before treating migration acceptance as complete. No DNSSEC change is authorized. Do not enable proxying as part
of this migration or rely on an automatic DNS scan as a complete inventory.

The [DNS migration preparation](dns-migration.md) records the authenticated eight-record Gabia
inventory, independently reconciled against its export and live authoritative DNS. It includes three
Resend records missing from the initial public baseline, current application checks, and the DNSSEC,
approval and rollback gates. Gabia's registrar view now shows the two Cloudflare nameservers and no
DNSSEC entries. The assigned servers are `conrad.ns.cloudflare.com` and `rihana.ns.cloudflare.com`; the
observed parent delegation TTL is 86400 seconds. The document is not an import file or permission
to change delegation, DNSSEC, Access policies or firewall rules.

[Partial CNAME setup](https://developers.cloudflare.com/dns/zone-setups/partial-setup/) keeps the
existing authoritative DNS provider but requires a Business or Enterprise plan. Do not purchase a
plan or substitute an unreviewed access architecture. The approved Free zone staging was a separate
operator action, not a Terraform apply or a deployment. The subsequent registrar cutover was
saved by the owner and independently verified; no firewall or SSH-transport change was included.

### Access policies

Protect each hostname with Access **before** publishing a tunnel route to `ssh://localhost:22`.
Use an Allow policy for the exact approved operator identity and a Service Auth policy including
only that environment's named CI service token. Never use Everyone, Bypass, or Any Service Token.
Approve the exact identities, names, permissions and expiration before provisioning credentials.
Store connector credentials only on their matching Droplet, not in GitHub or the repository.

## Prepared deployment transport

The `ci/cloudflare-ssh` change prepares native OpenSSH and SFTP in place of the container-based SSH
actions. `ops/deploy/known_hosts` pins both existing Droplets' ed25519 host keys, read over the
authenticated existing SSH route. An unexpected key fails closed; do not automatically regenerate
pins with `ssh-keyscan`. Confirm a legitimate host replacement through the recovery console first.

These settings belong to the matching GitHub **Environment**, not repository-wide credentials:

| Setting | Type | Purpose |
| --- | --- | --- |
| `SSH_TRANSPORT` | variable | `direct` initially; change to `cloudflare` only after acceptance |
| `CF_ACCESS_SSH_HOSTNAME` | variable | exact protected staging or production hostname |
| `CF_ACCESS_CLIENT_ID` | secret | environment-specific Access service-token ID |
| `CF_ACCESS_CLIENT_SECRET` | secret | corresponding service-token secret |
| `SERVER_USER`, `SERVER_SSH_KEY`, `SERVER_PORT` | existing secrets | origin SSH authentication; Cloudflare route uses port 22 |

Unset `SSH_TRANSPORT` defaults to direct SSH; an invalid or incomplete Cloudflare configuration
does not fall back. Access tokens are passed only to the client through environment variables.
They are not stored in SSH config or passed in command arguments. Private SSH keys are ephemeral,
mode `0600`, and removed by an always-run cleanup step. The remote release body is extracted without
changing Atlas, stable-volume, rollback, health or revision ordering; registry credentials travel
over encrypted stdin rather than appearing in remote command arguments. The non-secret release
body is fully received into a private temporary file and checksum-verified before execution with
closed stdin; a truncated transfer cannot start a release. That body file is removed on exit.

The client is pinned to official `cloudflared` 2026.9.3 Linux amd64 with SHA-256 verification. An
[open upstream report](https://github.com/cloudflare/cloudflared/issues/1674) describes service-token
authentication opening an interactive browser on 2026.6.0. This does not establish that 2026.9.3 is
affected, but makes a real unattended test mandatory; smoke tests alone are not cutover evidence.

After merging the workflow to the default branch, dispatch **Verify Cloudflare SSH** from `main`
with `environment=staging`. It forces Cloudflare transport even while deployments remain direct,
checks the pinned host and expected hostname, transfers a temporary probe via SFTP, verifies its
checksum and removes it. It does not touch the application, database or Compose definitions. Run
the same check for production only after its independent route and token are approved and set up.
The current staging branch policy allows `main`/`develop`, not arbitrary feature branches; do not
broaden it merely to test a draft workflow. No Access token is needed for a pull-request unit test.

Workflow/helper-only changes are ignored by push deployment triggers, but still verified on pull
requests. Merging this transport preparation alone must not trigger an application deployment.

## Cutover and acceptance

1. Preserve the current firewall configuration and confirm the DigitalOcean recovery console works
   for both hosts. Keep a current SSH session open during the cutover.
2. Establish the replacement route on staging while public SSH still works. Verify a fresh operator
   session and a GitHub-hosted connectivity job using the same file-transfer and SSH mechanisms as
   deployment. The connectivity job must not apply a schema or replace the application.
3. Set staging `SSH_TRANSPORT=cloudflare` only after both tests pass. Establish the corresponding
   production route and isolated runner permissions; verify access using the same connectivity-only
   checks.
4. Create and attach distinct reviewed firewalls for each environment. Preserve HTTP/HTTPS and
   necessary egress; remove each host from the old shared firewall only after confirming its new
   attachment and private SSH route. A permissive rule in any attached firewall defeats the cutover.
5. Verify that new private SSH sessions and CI connectivity still work and that new public TCP/22
   connections are denied. Confirm public API health separately.
6. Record the firewall IDs, operator access and recovery procedure, then adopt those reviewed rules
   into Terraform. Preserve the Atlas backup, dry-run, apply and convergence order in deployment.

If a Cloudflare connectivity check fails before firewall cutover, leave or reset `SSH_TRANSPORT` to
`direct` and keep public SSH. After cutover, direct mode alone cannot restore access: use the tested
DigitalOcean console to restore the reviewed firewall attachment or repair the tunnel.

If a private connectivity check fails, retain or restore the original reviewed firewall attachment
before ending the operator session. This runbook prepares the cutover; no live firewall change has
been made.
