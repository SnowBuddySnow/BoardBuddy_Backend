# Season guest self-service

With the `season-guest-self-booking` RELEASE flag ON, a crew member creates and shares a `SEASON` guest invitation that binds to one verified phone identity. The guest opens the link, consents to collection/use of their name and phone, verifies their own mobile by OTP, selects nights, accepts the existing stay-date policy, and submits. An account and crew membership are not required.

## HTTP contract

All routes below are POST and return `Cache-Control: no-store`. API envelopes use `data`. Public guest calls do not use account JWTs.

| Route under `/api` | Request | Result |
| --- | --- | --- |
| `/public/guest-invitations/preview` | `token` | `targetType`, `crewName`, `perNightFeeKrw`, `expiresAt`. EVENT returns only its type and expiry; the existing authenticated event redemption remains unchanged. |
| `/public/season-guests/phone` | `token`, `phoneNumber`, `privacyConsent: true` | `challengeId`, `expiresInSeconds`, `retryAfterSeconds` |
| `/public/season-guests/phone/confirm` | `token`, `challengeId`, `code`, `name`, `privacyConsent: true` | `bookingToken`, `name`, `expiresAt` |
| `/public/season-guests/availability` | `bookingToken`, `from`, `to` (range <62 days) | Date, bookability, opening time and reason only. No booking roster. |
| `/public/season-guests/admission` | `bookingToken`, `date`, `action: JOIN/STATUS/LEAVE` | Existing admission view/ticket for the shared house, principal `SEASON_GUEST:<verified guest ID>`. |
| `/public/season-guests/reservations` | `bookingToken`, `dates` (1–62), `stayPolicyVersion: 1` | Per-date result, reservation code, status, waitlist position, failure message and `verificationRequired`. Send the issued `X-Admission-Ticket` header. |
| `/public/season-guests/reservations/lookup` | `bookingToken` | Only receipts recorded against this invitation: date, reservation code, status, waitlist position. |

The guest booking proof is random, stored only as a SHA-256 hash, expires after at most 30 minutes and never outlives the invitation. It is not an account credential. Web keeps it in memory. Opening a link does not consume it; successful phone verification binds it permanently to that verified guest. A different phone cannot take over the link. The same phone can verify again to resume and rotate the proof while the link is valid. Old proofs then fail. After link expiry the guest contacts the sponsoring crew's managers using their reservation code.

OTP challenges must belong to the exact invitation. Invalid code attempts persist; confirmation and booking serialize against the invitation row. SMS quota is committed before provider delivery, so failed/ambiguous sends still consume quota. Existing phone cooldown and daily limits apply, plus 20 challenges per invitation per rolling day.

## Booking and existing APIs

While the RELEASE flag is ON, the regular `/crews/{id}/reservations` endpoint rejects `guestId`. Ordinary members also cannot supply a proxy guest through the shared-house endpoint; manager operations there remain available. The sender UI offers sharing/QR/history/revocation, with no proxy date picker. Legacy public crew-number `BB:SEASON:<id>` codes do not authorize a booking. Unused secure invitations continue to work. Previously account-redeemed links require a fresh invitation.

Every new booking validates the active approved crew, active sponsoring member, active house/link, enabled guest policy, booking proof and invitation expiry/revocation. The booking transaction locks the invitation and then uses the existing member/house/day locks, capacity, guaranteed seats, guest approval mode, fee creation and idempotent replay logic. `requestedByAccount` remains the sponsoring member; `guestInvitation` records guest self-service provenance. No membership is created. The shared-house waiting room uses the stable verified guest identity, so multiple invitations for the same phone cannot create extra queue places. Revoking an authenticated guest invitation invalidates its proof; it does not cancel existing reservations.

There is no cumulative night cap per invitation (maintainer decision, 2026-12-12); the 62-date request bound limits batch size only. Existing house/date/approval/fee policies still apply. Verification reuses the existing name for an already registered phone identity, rather than renaming historical stays across crews. If credentials expire between dates, committed successes remain in the response and remaining failures include `verificationRequired: true`; a credential already invalid before a request still returns an authentication error.

Existing 2-year guest retention and settlement rules are unchanged. Guest cancellation/changes continue through the crew managers; this release does not give guests a crew-management session.

## Release and verification

Follow [the rollout and rollback runbook](season-guest-self-booking-rollout.md). Apply the additive Atlas columns on `guest_invitations` with the Backend revision first, preserving backup/dry-run/apply/convergence and `ddl-auto=validate`. The RELEASE flag defaults OFF in production and ON in staging; stored rows override defaults. OFF preserves legacy member proxy booking/redemption and blocks anonymous season APIs. Deploy Backend dark, verify paired Web and real SMS on staging, then explicitly launch through existing operator controls. Event invitations and existing booking management remain available. No staging or production deployment is implied by these PRs.
