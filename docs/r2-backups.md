# Encrypted MySQL Backups To Cloudflare R2

## Security model

BoardBuddy uploads encrypted, data-only MySQL backups to a private Cloudflare R2 bucket. Atlas and
the SQL files in `src/main/resources/db/schema` remain the sole source of schema truth. Backups omit
database views and `flyway_schema_history`; a restore starts with the schema from the recorded
schema revision and then loads the data.

The backup host receives only:

- a bucket-scoped R2 S3 access-key ID and secret access key with object read/write permission;
- an `age` **public recipient** used for encryption; and
- the non-secret R2 endpoint, bucket, and object prefix.

Never paste R2 credentials into chat, an issue, a pull request, CI output, or a shell command saved in
history. Enter them directly into `/etc/boardbuddy/r2-backup.env` on the target host and keep that
file owned by root with mode `0600`. Keep the matching `age` private identity offline, outside both
application servers, and in a second recoverable secret store. The servers do not need decryption
authority to make backups.

Only the production database is backed up to R2. Staging remains disposable and must not receive R2
credentials or have this timer installed. The production bucket must have public access disabled.
Configure retention outside the backup host with R2 lifecycle rules, and protect production objects
against premature deletion or overwrite with an R2 bucket-lock rule. The host credential must not
have bucket-administration permission. A grandfather-father-son policy such as 14 daily, 8 weekly,
and 12 monthly recovery points requires separate daily/weekly/monthly prefixes or a promotion job;
it must not be approximated by a single age-based lifecycle rule.

The existing `boardbuddy-db-backup` bucket has a minimum 14-day bucket-lock rule named
`protect-production-backups-14d`, scoped to `boardbuddy/production/mysql/`. No expiration lifecycle
rule is enabled yet; Cloudflare's default seven-day incomplete multipart-upload cleanup remains. Add
expiration rules only after weekly/monthly promotion exists and has passed a restore drill.

## Host prerequisites

- Docker with access to the running `boardbuddy-mysql` and `boardbuddy-backend` containers
- `age`
- `jq`
- `rclone`
- standard Linux tools used by the script (`flock`, `gzip`, `sha256sum`, and `stat`)

Pin packages through the future Terraform/bootstrap work instead of downloading an unverified binary
inside the backup script.

## Installation

1. Use the existing private production bucket `boardbuddy-db-backup`. Confirm public access is
   disabled and review its existing lifecycle and bucket-lock rules before enabling uploads.
2. Generate an `age` identity on an offline operator machine. Store the identity securely and copy
   only its public recipient into the server configuration.
3. Copy `ops/backup/r2-backup.env.example` to `/etc/boardbuddy/r2-backup.env` on the target host.
4. Replace placeholders directly on the host and run `chmod 0600 /etc/boardbuddy/r2-backup.env`.
5. After CI deploys the reviewed revision, run
   `sudo /opt/boardbuddy/.incoming/.deploy-bundle/ops/backup/install-r2-backup.sh`.
6. Run one supervised backup with `sudo systemctl start boardbuddy-r2-backup.service`.
7. Inspect `sudo journalctl -u boardbuddy-r2-backup.service` and verify the encrypted object plus its
   manifest in R2. Logs contain object metadata but never credential values or database rows.

Use Cloudflare's **Object Read & Write** permission scoped to the specific backup bucket. Do not use
an Admin token on an application host. Configure lifecycle and bucket-lock rules separately through
an operator or future Terraform credential that is never installed on the application server.

The timer runs daily at 03:15 Asia/Seoul with up to 30 minutes of jitter and catches up after host
downtime. The backup uses the same host lock as CI deployment, preventing a dump from overlapping an
Atlas apply or container replacement. CI publishes each converged Atlas schema as an immutable
revision directory and atomically points `/opt/boardbuddy/schema-current` at it; the backup hashes
that stable snapshot rather than the mutable incoming deployment bundle.

## Backup format and completion contract

The script discovers actual MySQL base tables, excludes `flyway_schema_history`, streams a
single-transaction data dump through gzip and `age`, and never writes a plaintext dump to disk. It
uploads the encrypted object first and its JSON manifest last. A backup is complete only when both
objects exist and their recorded byte count/checksum agree. The encrypted artifact and local manifest
are retained before upload, so a network or integrity failure leaves retryable recovery material on
the host; the same bounded local-retention policy applies to successful and failed attempts.

The manifest records the environment, UTC creation time, host, database name, deployed application
revision, Atlas schema revision and digest, table count, encrypted-object size, and SHA-256 checksum.
The application and schema revisions are recorded separately because a non-transactional MySQL DDL
change can converge even if the new application container later rolls back. The manifest contains no
credentials or row data.

## Automated isolated restore drill

`ops/backup/restore-drill.py` validates a local archive's size/checksum and the exact schema digest
before starting MySQL 8.4.10. It accepts no existing database target, publishes no host ports,
streams age decryption and gzip decompression into the disposable database, checks base-table
counts, prohibits views/legacy migration tables, and checks every foreign key for orphaned data.
It removes only its own labeled container and temporary volume. No plaintext dump is written to disk.

On an isolated operator machine with Docker and age installed, download the archive/manifest
through the existing controlled recovery process, check out the recorded schema revision, and run:

```sh
python3 ops/backup/restore-drill.py \
  --manifest /recovery/backup.sql.gz.age.manifest.json \
  --archive /recovery/backup.sql.gz.age \
  --schema-dir /recovery/exact-revision/src/main/resources/db/schema \
  --identity /offline/age-identity.txt
```

CI runs `ops/backup/test/restore-drill-integration.py` with newly generated keys and synthetic rows
against all declared tables. This proves the restore mechanism without cloud credentials or a live
backup. It does not prove a production recovery point or application health; an operator must still
record a real recovery drill and run the application against its isolated restored data.

## Real recovery drill (required before production acceptance)

Do not restore directly into a running production database. Use an isolated restore environment.

1. Download an encrypted object and its manifest to an isolated operator/restore host.
2. Verify the encrypted SHA-256 and byte count against the manifest.
3. Check out the exact `schemaRevision` and verify the committed schema digest. Use `appRevision`
   separately when reproducing the application that was serving at backup time.
4. Create an isolated MySQL 8.4 container/database and apply the checked-out Atlas schema.
5. Decrypt and decompress the data stream with the offline `age` identity, then import it into the
   isolated database.
6. Confirm table counts and domain invariants, zero views, no `flyway_schema_history`, Atlas
   convergence, and backend health against the isolated database.
7. Record the tested recovery point, duration, operator, and result without recording personal data.

The isolated mechanism is automated; exercising a real recovery point and enforcing the final
R2 lifecycle policy remain required before closing issue #1.
