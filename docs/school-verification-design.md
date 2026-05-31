# School Verification Design

`AccountProfile.school_id` is a claimed school, not proof of enrollment.

The verification model should stay separate:

- `account_id`: account requesting verification
- `school_id`: claimed school being verified
- `email`: school email address
- `status`: `PENDING`, `VERIFIED`, `EXPIRED`, `CANCELED`
- `code_hash` or `token_hash`: hashed proof token
- `expires_at`: verification expiry
- `verified_at`: successful verification timestamp

Recommended flow:

1. User selects a school in profile.
2. User opens school verification and enters a school email.
3. Backend checks the email domain when the school has a configured domain.
4. Backend sends a short code or magic link.
5. User submits the code.
6. Backend marks verification as `VERIFIED`.

This keeps school claim, school proof, crew affiliation, and account identity independent.
