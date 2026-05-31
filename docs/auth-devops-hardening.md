# Auth And DevOps Hardening

## Audit

- The foundation runtime intentionally scans the `api.foundation`, `service.foundation`, `domain.foundation`, `repository.foundation`, and `config.foundation` slices.
- Legacy auth classes under the root `api`, `service`, and `config` packages are compiled but are not part of the active foundation runtime.
- Before this hardening pass, foundation security permitted every request and Party/Reservation APIs trusted client-supplied account IDs.
- OAuth configuration existed as loose `social.*` settings. The active runtime now uses typed `boardbuddy.auth.*` settings.

## Identity Discipline

- Kakao and Naver OAuth identify a provider user only.
- Provider identity maps to `social_identities(provider, provider_user_id)`.
- `SocialIdentity` maps to exactly one foundation `Account`.
- OAuth does not imply school, crew, reservation, or party membership.
- School remains profile state. Crew affiliation remains crew state. Party membership remains party state.

## Configuration Discipline

- OAuth and JWT settings live under `boardbuddy.auth`.
- Local/test can use safe placeholders.
- The `prod` profile fails startup if required JWT/OAuth values are missing or still look like placeholders.
- `.env.example` documents the required environment variables without committing real secrets.

## Authenticated Ownership Discipline

- JWT access tokens carry the foundation account ID as the subject.
- The foundation JWT filter validates the token, confirms the account exists, and exposes the account ID through `@CurrentAccount`.
- Party create/join/leave/cancel use the authenticated account.
- Reservation requests in the foundation API use the authenticated account.
- Account profile completion rejects attempts to update a different account profile.
