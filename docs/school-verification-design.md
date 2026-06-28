# School Verification Design

`AccountProfile.school_id` is a claimed school, not proof of enrollment.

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
