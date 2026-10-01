# SSH firewall cutover

Read-only SSH checks on 2026-10-01 confirmed both hosts are reachable with the existing operator
deployment key. Neither host has an active Tailscale service. The deployment workflow connects to
their public IPs from GitHub-hosted runners for file transfer and remote commands.

| Environment | Public SSH target | Private VPC address |
| --- | --- | --- |
| Staging | `152.42.195.70:22` | `10.104.0.2` |
| Production | `206.189.93.103:22` | `10.104.0.3` |

The shared DigitalOcean firewall `7540b32e-4dc5-43de-b248-725900713ce9` currently allows public SSH.
Restricting it to an operator IP alone would block the current CI deployment. A replacement access
route is required for both the operator and CI.

## Access choices to implement

- Tailscale: join the hosts and operator to the chosen tailnet, grant distinct staging/production
  runner identities only the corresponding host's TCP port 22, and connect GitHub runners with the
  [official action](https://tailscale.com/docs/integrations/github/github-action). Use ordinary
  OpenSSH keys over the private route, and change both file-transfer and command steps to the host's
  tailnet address. Select federated identity/OAuth and tailnet policy before provisioning access.
- Cloudflare Access: create an outbound tunnel and SSH Access application per environment, configure
  the approved operator identity and CI service identity, and adapt the file-transfer and SSH steps
  to use the client-side connector. Follow the
  [official SSH guide](https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/use-cases/ssh/ssh-cloudflared-authentication/).
  An existing R2 account alone does not provide this SSH access route.

The account, operator identity and CI authorization for the chosen service have not been selected.
Do not create network credentials, register hosts, or remove public SSH until those values are
reviewed and the replacement route is verified.

## Cutover and acceptance

1. Preserve the current firewall configuration and confirm the DigitalOcean recovery console works
   for both hosts. Keep a current SSH session open during the cutover.
2. Establish the replacement route on staging while public SSH still works. Verify a fresh operator
   session and a GitHub-hosted connectivity job using the same file-transfer and SSH mechanisms as
   deployment. The connectivity job must not apply a schema or replace the application.
3. Establish the corresponding production route and isolated runner permissions; verify access using
   the same connectivity-only checks.
4. Create and attach distinct reviewed firewalls for each environment. Preserve HTTP/HTTPS and
   necessary egress; remove each host from the old shared firewall only after confirming its new
   attachment and private SSH route. A permissive rule in any attached firewall defeats the cutover.
5. Verify that new private SSH sessions and CI connectivity still work and that new public TCP/22
   connections are denied. Confirm public API health separately.
6. Record the firewall IDs, operator access and recovery procedure, then adopt those reviewed rules
   into Terraform. Preserve the Atlas backup, dry-run, apply and convergence order in deployment.

If a private connectivity check fails, retain or restore the original reviewed firewall attachment
before ending the operator session. This runbook prepares the cutover; no live firewall change has
been made.
