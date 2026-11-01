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

Verification matches the full email domain exactly. Register legitimate student subdomains
separately; registering a university's root domain must not also admit guest, alumni, or retired
staff subdomains. Email verification proves control of a permitted mailbox, not current enrollment
or a campus when multiple campuses share the same domain.

School email verification is available only to student (`KUSBF`) profiles. Developer/admin access
does not bypass this requirement or change a general profile into a student. A public activation
link updates the student account that requested the proof, regardless of another account signed
in to the browser. Completion screens must describe that email confirmation rather than a profile
type change or proof of current enrollment.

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

The implemented verification model stays separate:

- `account_id`: account requesting verification
- `school_id`: claimed school being verified
- `code_hash` and `token_hash`: independently hashed proofs delivered in the same email
- `expires_at`: verification expiry
- `verified_at`: successful verification timestamp

Flow:

1. User selects a school in profile.
2. Backend uses the account email stored in `AccountProfile.email` as the verification address.
3. Backend checks that email's domain when the school has a configured domain.
4. Backend sends both a six-digit code and an activation link to the account email.
5. User submits the code or opens the activation link.
6. Backend marks verification as `VERIFIED`.

The verification request must not introduce a second email field. This keeps the account's email as the single source of truth while school claim, school proof, and crew affiliation remain independent.

The explicit start endpoint accepts an optional `email` value for an existing student who needs to
change or add their school address. The service validates it against the selected school's domain
and writes it back to `AccountProfile.email` before creating the proof, so it does not become a
second stored email field.

The profile-completion and profile-type endpoints automatically create the challenge when the
selected school has at least one enabled `school_email_domains` row. Schools without a configured
domain remain `NOT_VERIFIED`; they are not blocked from onboarding. A user can request another
challenge later with `POST /api/accounts/school-email-verifications`.

Verification endpoints:

- `GET /api/accounts/school-email-verifications/status`
- `POST /api/accounts/school-email-verifications`
- `POST /api/accounts/school-email-verifications/{challengeId}/confirm`
- `POST /api/accounts/school-email-verifications/activate` (public; possession of the random link token is the proof)

Code and link proofs expire together, are single use, and are bound to the account, selected school,
and normalized profile email. Only hashes are stored. Changing any part of the claim makes an old
proof unusable.

The public activation POST authenticates only its link proof. It ignores a browser's unrelated
Authorization header, including an expired or malformed JWT, so opening an email does not require
recovering a previous login session. Requesting mail and confirming a code remain authenticated.

## Email delivery configuration

Set these values before enabling delivery:

```dotenv
SCHOOL_EMAIL_SMTP_ENABLED=true
SCHOOL_EMAIL_FROM_ADDRESS=no-reply@your-domain.example
SCHOOL_EMAIL_VERIFICATION_PROOF_PEPPER=<independent-random-secret>
FRONTEND_BASE_URL=https://your-boardbuddy-web.example
SMTP_HOST=smtp.example.com
SMTP_PORT=587
SMTP_USERNAME=...
SMTP_PASSWORD=...
SMTP_AUTH=true
SMTP_STARTTLS=true
```

Request cooldown, daily limit, proof lifetime, and failed-code attempt limit are configurable with
the `SCHOOL_EMAIL_VERIFICATION_*` settings documented in `.env.example`.
