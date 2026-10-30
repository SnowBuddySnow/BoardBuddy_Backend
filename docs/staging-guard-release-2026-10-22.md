# Staging guard release and audit — 2026-10-22

Authority: Jake requested **“deploy to stg and audit.”** Scope: publish the two verified patches through checked develop PRs, release backend first then Vercel staging, audit the deployed safeguards and mobile viewports. No main merge, production release, recruitment, new accounts/roles, real message/payment, infrastructure/secret/policy change or revival of skipped applicant journeys.

## Preparation

- Isolated branches `fix/browser-audit-guards`, backend base `efa8ee5` and web base `16316fd`. Existing local comparisons show no file-content difference between each base and its cached staging develop ref; the additional history consists only of existing production merge commits. Fresh private backend fetch is still required before publication.
- Read ADR 0001 and the operations ledger. Desired SQL, Atlas, Compose, workflow and release scripts are unchanged. Preserve the stable MySQL volume and backup → dry-run → apply → convergence → image/revision/health ordering.
- Local validation: 130 backend test-task tests + 81 real MySQL integration tests; 180 frontend tests in each of UTC/Los Angeles; typecheck/lint/build/budget pass. No skips. See `readiness-guards-2026-10-22.md` for exact scope/limits and rollback caution.
- GitHub CLI authentication returned HTTP 401; the existing connected GitHub integration could read its profile but returned 404 for the private backend repository. No permission expansion, new credential or GitHub-policy change attempted. Owner asked to refresh the terminal login; the terminal-panel open request was queued. No assumption that authentication has completed.
- Original dirty repositories, production-release/audit notes in the older backend staging worktree, and untracked older frontend release screenshots are preserved and excluded from these application commits.
- Prepared local commits: backend `998896d` — `fix: enforce reservation hold and event admission guards`; web `982857d` — `fix: hold season reservations and harden mobile event flows`.
- Fresh read-only public baseline: staging backend `306c1c794a2de4fd3ffac35ce4f00e47f2be9989`, health UP; production backend `efa8ee536267524edc78db546b745b4bb73cb80d`, health UP. These are before-state observations, not new deployments.

## Publication, deployment and audit status

The initial CLI-only blocker was premature: the regular browser remained signed in as the existing owner and could access the private backend repository. Its live develop head was verified as `5cf0279076df1d06f599ec2647689d4f7a356535`. The existing CLI refresh flow showed only its broad existing account grant, but automated action review rejected completing that refresh; it was canceled without authorizing it. No token was extracted or replacement access granted. Browser file upload also lacked extension file access; that permission was not enabled. Native picker interaction was unsuccessful and its owned tab closed. The ordinary repository editor is being used to publish only the reviewed files on `fix/browser-audit-guards`, based on develop. Browser-created commit IDs differ from the prepared local commits; final source/tree verification and hosted checks are required before merge.

Pending: complete publication/PRs; hosted checks; checked develop merges; backend staging deployment; Vercel staging source/alias verification; deployed browser/API audit. Do not report local checks or owner approval as a completed deployment.

Audit plan after release: exact API revision/health and backup/empty schema-plan evidence; staging-only frontend API/version; season-house route/method denials and absent UI/calendar/guest entry; catalogue/detail start-time guards on available safe fixtures; historical document-lock contract; 320/390/768/1023/1024px layout and manager breakpoint; console/asset errors and reload persistence. Existing test drafts remain DRAFT, with no applicant/private-response/payment mutation. Authentication-dependent cases require the owner's existing session; unavailable/skipped cases must be labelled, not passed.

A rollback to an old backend can reopen reservation APIs. Preserve the hold during rollback; do not overwrite database/consent/payment data. No rollback or data restore authorized or performed by preparation alone.
