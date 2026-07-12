# Auth And DevOps Hardening

## Audit

- The DDD runtime is rooted at `com.boardbuddy.boardbuddyserver` and scans bounded contexts such as `account`, `crew`, `event`, `reservation`, and `common`.
- Legacy CSR-style root `api`, `service`, `repository`, `domain`, and `config` classes have been removed from the active source tree.
- Before auth hardening, security permitted every request and Event/Reservation APIs trusted client-supplied account IDs.
- OAuth configuration existed as loose `social.*` settings. The active runtime now uses typed `boardbuddy.auth.*` settings.

## Identity Discipline

- Kakao and Naver OAuth identify a provider user only.
- Provider identity maps to `social_identities(provider, provider_user_id)`.
- `SocialIdentity` maps to exactly one `Account`.
- OAuth does not imply school, crew, reservation, or event membership.
- School remains profile state. Crew affiliation remains crew state. Event membership remains event state.

## Configuration Discipline

- OAuth and JWT settings live under `boardbuddy.auth`.
- Local/test can use safe placeholders.
- The `prod` profile fails startup if required JWT/OAuth values are missing or still look like placeholders.
- `.env.example` documents the required environment variables without committing real secrets.

## Authenticated Ownership Discipline

- JWT access tokens carry the account ID as the subject.
- The JWT filter validates the token, confirms the account exists, and exposes the account ID through `@CurrentAccount`.
- Event create/join/leave/cancel use the authenticated account.
- Reservation requests use the authenticated account.
- Account profile completion rejects attempts to update a different account profile.
