# Refresh session lifecycle

Newly issued refresh credentials have unique JWT IDs and a server-side session. Only SHA-256
hashes are stored in `refresh_tokens`; raw tokens must never enter logs or database rows.
Rotation locks the session before consuming a token and issuing its replacement. Reusing a
consumed, unexpired token revokes that login family, including its replacement. The 401 response
must not roll back revocation. A different login/device has an independent family.

`POST /api/auth/logout` accepts the refresh Bearer token and idempotently revokes its family.
The web clears local credentials immediately, waits for a bounded revocation request before
navigating, and does not restore credentials after an offline failure. Access JWTs remain valid
until their normal expiry (default one hour); account suspension/deletion is still checked on
each protected request. Offline logout cannot promise server revocation.

The browser uses Web Locks where supported to serialize refresh across tabs. A tab whose stored
session changed while waiting cancels its stale request instead of replaying an old credential.
Existing same-tab single-flight and session-revision checks remain in place.

## Native app sessions

The iOS and Android apps send `X-BoardBuddy-Client: native` on every request. A session started
with that header is stored with `client_type = NATIVE`, and each of its refresh tokens lives
`boardbuddy.auth.jwt.native-refresh-token-expiration` (default 30 days,
`JWT_NATIVE_REFRESH_TOKEN_EXPIRATION_MS`). Browser sessions keep `refresh-token-expiration`
(default 7 days). Rotation stays in the same session, so the lifetime rolls forward from the last
refresh rather than from sign-in; an idle app signs in again after 30 days. Native apps keep tokens
in the platform keychain, not in web storage.

The header is deliberately absent from the CORS allow-list, so a browser page cannot request a
native-length session. Any other or missing value is treated as a browser session.

## Rollout

`refresh_sessions.client_type` is an additive column with default `WEB`; Atlas adds it in place and
existing sessions remain browser sessions.

Apply the two additive tables through Atlas before application startup; Hibernate remains
`ddl-auto=validate`. Never add numbered migrations or database views. Preserve the existing
verified backup/dry-run/apply/convergence sequence.

Legacy stateless refresh tokens have no trustworthy server registration and are rejected, requiring
one fresh login when their access token expires. Deploy to staging and verify this transition before
production promotion. Do not backfill unverified tokens or accept arbitrary signed refresh tokens.
Existing HTTP access/refresh response fields remain compatible after a fresh login.

Browser token storage remains JavaScript-accessible for compatibility with all current onboarding
clients. A future HttpOnly-cookie transition needs coordinated login/profile/phone flows, origin/CSRF
checks and cross-origin credential tests; rotation alone does not eliminate XSS token exposure.
Retain consumed hashes at least through their token expiration (up to 30 days for native
sessions) for replay detection. Operational
retention/cleanup must preserve that window and should be planned before high-volume rollout.
