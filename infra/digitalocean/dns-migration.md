# DNS migration: boardbuddy.kr

Status on 2026-10-08: **the owner saved the approved registrar cutover to Cloudflare**. The signed-in
Gabia registrar view and a direct `.kr` registry query now show exactly `conrad.ns.cloudflare.com`
and `rihana.ns.cloudflare.com`. Cloudflare Free has the eight preserved records, without proxying
and with their original values and TTLs. A later read-only check on the same review date confirmed
**Cloudflare dashboard activation** and all eight records still DNS-only. Recursive delegation
caches have not fully converged; do not report global propagation or live private SSH as complete.

The owner approved an immediate cutover and rollback to the original Gabia nameservers on
DNS-related failure. The agent prepared the change form, stopped for Gabia's owner verification,
then observed that the owner had already saved the change on resumption; it did not resubmit it.
Pre- and post-cutover comparisons each passed 24/24 direct record checks across both Cloudflare
authorities and the retained Gabia zone. No DNSSEC setting, firewall or SSH transport was changed.
DigitalOcean continues to host both API Droplets; frontend hosting is unchanged. No billing or
terms-acceptance prompt was submitted.

The selected published Cloudflare SSH route requires a Cloudflare-managed domain. Moving DNS is
separate from changing the registrar or application hosting. The approved DNS cutover does not
authorize publishing SSH routes, provisioning Access credentials or enrolling in Zero Trust.

## Verified provider inventory — not an import file

Authenticated Gabia DNS management displayed eight records with both filters set to all and no
additional pages. All eight records' type, host, exact value, TTL and priority matched its downloaded
export. Each also matched a direct authoritative query to `ns.gabia.co.kr`, including TTL. The initial
five-host public baseline missed three Resend records; preserve these to avoid breaking email.

| Name | Type | Existing/staged target | TTL (seconds) | Staged proxy status |
| --- | --- | --- | --- | --- |
| `boardbuddy.kr` | A | `216.198.79.1` | 600 | DNS only |
| `www.boardbuddy.kr` | CNAME | `096eb3e7207e50de.vercel-dns-017.com` | 600 | DNS only |
| `stg.boardbuddy.kr` | CNAME | `096eb3e7207e50de.vercel-dns-017.com` | 600 | DNS only |
| `api.boardbuddy.kr` | A | `206.189.93.103` | 600 | DNS only |
| `api-stg.boardbuddy.kr` | A | `152.42.195.70` | 1800 | DNS only |
| `resend._domainkey.boardbuddy.kr` | TXT | Exact DKIM value retained in verified private inventory | 600 | Not applicable |
| `rsend.boardbuddy.kr` | CNAME | `rsend-apne1.forge.rmta.net` | 600 | DNS only |
| `send.boardbuddy.kr` | CNAME | `send.forge.rmta.net` | 600 | DNS only |

The [durable public DNS snapshot](dns-records-2026-10-08.json) retains all eight exact values,
including the complete public DKIM key, and sanitized acceptance results. It is a historical inventory,
not an executable import manifest. See the [operations ledger](operations-ledger.md) for actor,
approval, credential and recovery records.

Preserve the actual Vercel targets above; do not replace them with generic provider examples.
The table's TXT description is a placeholder, not a value to import. Its unquoted logical value has SHA-256
`3459b7834e4c81fd126ec732d1e394230d5de1ce5288e539b6c1c59a921f06cd`; copy the exact public DKIM
value from the durable snapshot or verified private inventory and compare it directly before any reuse.
All priorities were blank; no other user-managed records were displayed in the provider zone.
All three original Gabia authoritative servers agreed on both API A records before cutover:

- `ns.gabia.co.kr`
- `ns1.gabia.co.kr`
- `ns.gabia.net`

The public `.kr` registry's registrar field identifies Gabia, Inc. The signed-in account displayed
`boardbuddy.kr` as active and exposed its nameserver and DNSSEC management controls. Before cutover,
the nameservers matched the Gabia list above; after the owner saved the change they matched the two
assigned Cloudflare servers. DNSSEC still displayed no configured data. The registrant's private
identity details were not inspected. The registrar displayed an expiration
date of **2026-12-10**; domain renewal is a separate owner action, not authorized by this review.

The child-zone NS TTL and SOA negative-cache value were both 86400 seconds. The initial parent NS
query timed out; a subsequent direct TCP query to `g.dns.kr` succeeded and returned all three Gabia
nameservers with a **86400-second parent delegation TTL**. A public recursive NS query still returned
the same three servers after staging. Allow at least the observed 24-hour cache horizon for old
delegation, without promising a propagation deadline. Cutover and rollback are not instantaneous.

The queried apex had no MX, TXT, CAA or DNSKEY answers. A direct authoritative `.kr` DS query returned
`NOERROR`, the authoritative flag and zero answers; the recursive DS check also returned no answer.
These observations do not enumerate mail, verification or security records at other names, and
are not a substitute for the authenticated inventory above. Recheck registrar-side DNSSEC and the
parent DS immediately before any approved cutover; do not disable DNSSEC or remove a DS by default.

HTTPS checks repeated after the saved cutover: apex returned HTTP 307 to `https://www.boardbuddy.kr/`, `www`
and `stg` returned HTTP 200, and both API health endpoints returned `UP`. TLS verification succeeded
for all checks. No deployment or mail send was performed; DNS equality is not an end-to-end email
delivery test.

The original legacy XLS export was left unchanged. Its SHA-256 is
`f5023478df5c7fa3a137e5a1f82d1161462499acddca087fc67aa580abce03e7`. A standard legacy reader
reported an OLE container-corruption warning; a documented read-through option extracted the eight
rows, which were independently reconciled with every visible UI field and live authoritative DNS.
Do not treat this as a clean workbook or rely on the export alone. The provider's export filename
and internal date say 2026-10-09; the client-local review date was 2026-10-08. Do not infer a timezone
conversion or newer DNS change from that difference.

A mode-0600 copy of the export, exact record JSON, query evidence and registrar screenshots are
retained in the private operator directory `/private/tmp/boardbuddy-dns-review.V9IlQ4` (mode 0700),
not committed as an executable zone file. This is temporary evidence, not durable off-device
recovery storage. Re-export and reconcile the current provider zone if it changes before staging.
Public queries and an automatic Cloudflare scan cannot prove completeness on their own.

## Cloudflare zone and current delegation

The dashboard showed the Free plan and eight saved records. Every saved value, TTL and DNS-only
setting was reconciled against the provider inventory. Direct queries to each assigned Cloudflare
server matched all eight records, including the complete DKIM TXT value and the 1800-second staging
API TTL. The original Gabia authority also still matched all eight: 24/24 record checks passed.
No additional user-managed NS/SOA, guessed verification or SSH records were created. Bot Preference
Sync was disabled in the setup form to avoid opting into robots.txt rewriting.

| Delegation | Nameservers |
| --- | --- |
| Original / approved rollback | `ns.gabia.co.kr`, `ns1.gabia.co.kr`, `ns.gabia.net` |
| Current registrar and `.kr` parent | `conrad.ns.cloudflare.com`, `rihana.ns.cloudflare.com` |

Cloudflare's instructions displayed only two old Gabia servers. Use the complete three-server
registrar and `.kr` parent evidence above as the original/rollback set, not that abbreviated list.
After verifying the saved change in Gabia and at the registry, the agent submitted `I updated my
nameservers` and requested `Check nameservers now` once. Cloudflare displayed `Waiting for your
registrar to propagate your new nameservers` and confirmed that a check was in progress. Do not
repeat registrar changes or nameserver-check requests merely because activation is pending.
Its generic recommendation to restrict origin traffic to Cloudflare IPs does **not** apply to this
DNS-only staging plan and must not be followed. Access, SSH and firewall gates remain unchanged.
The later overview reload showed activation, but its generic claim that traffic is proxying is not
evidence of a proxy switch: the actual eight-row DNS page still showed DNS-only for every record.

## Post-cutover acceptance and remaining gates

Post-cutover evidence on 2026-10-08:

- Gabia and a direct TCP query to `g.dns.kr` returned the exact two assigned Cloudflare nameservers.
- Each Cloudflare authority and the retained Gabia authority matched all eight record values and
  TTLs: 24/24 direct checks passed.
- `1.1.1.1`, `8.8.8.8` and `9.9.9.9` each returned all eight expected record values: 24/24 recursive
  checks passed. Recursive TTLs are cached/decreasing and were not required to equal origin TTLs.
- Recursive NS responses were mixed: Google and Quad9 returned Cloudflare; one Cloudflare-resolver
  check returned Gabia, consistent with cached old delegation. This is not evidence of a failed
  registry update when the parent has the approved new set and both zones still agree.
- All three recursive DS checks returned no DS; Gabia still displayed no DNSSEC data. No security
  setting was disabled or DS removed. If that changes, review the chain rather than disabling it.
- Frontend HTTPS, the apex redirect and both API health checks passed with certificate validation.
  Both APIs returned `UP`. No DNS-related rollback criterion was observed.

Later record-keeping verification at `2026-10-08T18:38:22Z` repeated the 24 recursive record checks
and five HTTPS checks successfully. Cloudflare's dashboard now shows activation; the saved eight
records still have their original values/TTLs and DNS-only status. Recursive NS answers were still
mixed (`1.1.1.1`: cached Gabia; Google/Quad9: Cloudflare); all three DS checks remained empty.

Remaining: confirm recursive delegation convergence after propagation. Keep the old Gabia zone
intact while caches may still use it, and keep both copies
aligned if a record must change. Check Resend/vendor domain status or perform an owner-approved
mail test; identical DNS is not end-to-end mail-delivery evidence. Do not add SSH routes or alter
the shared firewall during this DNS propagation window.

Approved rollback criteria remain an unexpected record, authoritative NXDOMAIN/SERVFAIL, broken
DNSSEC validation, or frontend/API/mail failure attributable to the new DNS configuration. If one
is observed, stop further changes, compare old/new direct answers and restore the original three
Gabia nameservers under the owner's approved rollback plan. Confirm parent delegation and service
health again. Preserve Cloudflare's records while cached delegation expires; neither rollback nor
deletion is an instant recovery mechanism. Do not roll back merely for expected mixed cache answers.

## Migration checklist

1. Completed: authenticate to Gabia, capture the full displayed zone, reconcile its eight-record
   count with the export and live DNS, and inspect registrar nameservers and DNSSEC without edits.
2. Confirm with the owner whether any external services require records not currently present.
   The displayed zone includes Resend DKIM and two mail CNAMEs despite having no apex MX. Do not
   invent SPF, DMARC, wildcard, CAA, SRV or verification values. Preserve the verified set exactly.
3. Review the eight-record inventory above. Keep all A/CNAME records DNS-only initially, including
   mail-related CNAMEs, preserving hosting, certificates and routing. Do not publish SSH records yet.
4. Completed after owner approval: stage the complete eight-record set in Cloudflare Free without
   changing registrar delegation, and record the two actual assigned nameservers above.
5. Completed: compare all eight records directly on both new authorities and the old authority,
   recheck public DS and parent delegation TTL, and record the original nameservers for rollback.
   Recheck immediately before the actual cutover if configuration or timing changes.
6. Completed: obtain approval of the exact old/new nameservers, immediate maintenance window and
   rollback plan; hand off Gabia owner verification; verify the owner-saved change in the registrar
   and registry. No DNSSEC change is authorized. Preserve the old zone during cache propagation.
7. Initial acceptance passed for parent delegation, direct/recursive record answers and public
   frontend/API HTTPS. Cloudflare dashboard activation subsequently confirmed; recursive NS
   convergence and end-to-end mail/vendor verification remain outstanding. DNS rollback is not instantaneous.

Cloudflare Zero Trust enrollment and the exact operator/CI Access policies remain separate gates.
Only after protected routes pass fresh operator and unattended CI tests on both hosts may the
shared public-SSH firewall be restricted. See [SSH firewall cutover](ssh-cutover.md).

References: [Cloudflare full-zone setup and record review](https://developers.cloudflare.com/dns/zone-setups/full-setup/setup/),
[published tunnel prerequisites](https://developers.cloudflare.com/tunnel/get-started/).
