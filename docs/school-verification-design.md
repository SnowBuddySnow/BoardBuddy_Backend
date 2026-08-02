# School Verification Design

`AccountProfile.school_id` is a claimed school, not proof of enrollment.

## School catalog data

The canonical school record intentionally stays small:

- `schools`: generated `SC-XXXXXXXX` code, canonical name, and active flag
- `school_aliases`: searchable abbreviations, former names, English/localized names
- `school_email_domains`: one or more normalized email domains used for verification
- `school_external_identifiers`: optional identifiers from external datasets, keyed by authority

Aliases are unique within a school, but may be shared by different schools. Email domains are
globally unique because a domain must resolve to only one school.

School metadata is operator-managed through a disabled-by-default import endpoint. Enable it only
for an explicit developer account:

```dotenv
SCHOOL_IMPORT_ENABLED=true
SCHOOL_MANAGEMENT_DEVELOPER_ACCOUNT_IDS=42
```

Preview an import first (the endpoint defaults to `dryRun=true`):

```bash
curl -X POST 'https://api.example.com/api/admin/schools/import?dryRun=true' \
  -H 'Authorization: Bearer YOUR_ACCESS_TOKEN' \
  -H 'Content-Type: application/json' \
  --data '{
    "schools": [
      {
        "name": "Korea Advanced Institute of Science and Technology",
        "active": true,
        "aliases": ["KAIST", "한국과학기술원"],
        "emailDomains": ["kaist.ac.kr"],
        "externalIdentifiers": {
          "OPERATOR": "kaist"
        }
      }
    ]
  }'
```

Apply the same payload with `dryRun=false`. Do not provide `schoolCode` when creating a school; the
backend generates it. For an update, include the returned `SC-XXXXXXXX` value so renaming a school
does not accidentally create a second record.

The authenticated catalog endpoint supports canonical names, aliases, and stable codes:

```bash
curl 'https://api.example.com/api/schools?query=KAIST' \
  -H 'Authorization: Bearer YOUR_ACCESS_TOKEN'
```

After importing production data, turn `SCHOOL_IMPORT_ENABLED` back off and restart the backend.

## Enrollment verification

The verification model should stay separate:

- `account_id`: account requesting verification
- `school_id`: claimed school being verified
- `status`: `PENDING`, `VERIFIED`, `EXPIRED`, `CANCELED`
- `code_hash` or `token_hash`: hashed proof token
- `expires_at`: verification expiry
- `verified_at`: successful verification timestamp

Recommended flow:

1. User selects a school in profile.
2. Backend uses the account email stored in `AccountProfile.email` as the verification address.
3. Backend checks that email's domain when the school has a configured domain.
4. Backend sends a short code or magic link to the account email.
5. User submits the code.
6. Backend marks verification as `VERIFIED`.

The verification request must not introduce a second email field. This keeps the account's email as the single source of truth while school claim, school proof, and crew affiliation remain independent.
