# Event consent API

Event consent is a two-phase registration flow:

1. `POST /api/events/{eventId}/join` reserves a capacity slot and returns
   `CONSENT_PENDING` when the event has consent items.
2. The participant reads `GET /api/events/{eventId}/consents` and submits one
   answer for every item to `POST /api/events/{eventId}/consents/responses`.
3. Required items must be accepted. Optional items may be declined.
4. A successful submission moves the participant to the event's original
   target status (`JOINED` or `PENDING`).
5. The application is changed to `CANCELLED` after the deadline, releasing the
   held slot.

## Organizer configuration

`PUT /api/dashboard/events/{eventId}/consents`

```json
{
  "consentWindowMinutes": 10,
  "items": [
    {
      "category": "RISK_ACKNOWLEDGEMENT",
      "title": "Activity risk acknowledgement",
      "content": "Full document text shown to the participant.",
      "required": true,
      "displayOrder": 0
    },
    {
      "category": "PHOTO_VIDEO_USE",
      "title": "Photo and video use",
      "content": "Purpose, scope, retention period, and refusal notice.",
      "required": false,
      "displayOrder": 1
    }
  ]
}
```

Send an empty `items` array to disable event consent. Configuration becomes
immutable as soon as the event has any participant so that accepted document
versions cannot be replaced.

Supported categories:

- `RISK_ACKNOWLEDGEMENT`
- `PERSONAL_INFORMATION_COLLECTION_USE`
- `PERSONAL_INFORMATION_THIRD_PARTY_PROVISION`
- `SENSITIVE_INFORMATION`
- `MARKETING`
- `PHOTO_VIDEO_USE`
- `OTHER`

## Participant submission

The item response includes both `documentVersion` and `contentHash` returned by
the read API. The server rejects stale documents.

```json
{
  "responses": [
    {
      "consentItemId": 101,
      "documentVersion": 1,
      "contentHash": "64-character SHA-256 value",
      "agreed": true
    },
    {
      "consentItemId": 102,
      "documentVersion": 1,
      "contentHash": "64-character SHA-256 value",
      "agreed": false
    }
  ]
}
```

The evidence record preserves the authenticated participant, answer, response
time, document title/body/version/hash, remote address, and user agent. Events
with consent evidence cannot be hard-deleted.

## Required payment and bank transfer

The public event response exposes only the up-front payment summary:
`paymentRequired`, `participationFee`, `paymentCurrency`, and
`paymentDeadlineAt`. Bank account details are intentionally excluded.

Organizers configure or read the full policy through:

- `PUT /api/dashboard/events/{eventId}/payment-policy`
- `GET /api/dashboard/events/{eventId}/payment-policy`

```json
{
  "paymentRequired": true,
  "participationFee": 15000,
  "paymentCurrency": "KRW",
  "bankName": "신한은행",
  "bankAccountNumber": "110-123-456789",
  "bankAccountHolder": "보드버디",
  "paymentDeadlineAt": "2026-07-31T18:00:00",
  "paymentInstructions": "신청자 이름으로 입금해 주세요.",
  "refundPolicy": "행사 3일 전까지 전액 환불"
}
```

Only a `JOINED` participant or an organizer-group member can read the full
policy from `GET /api/events/{eventId}/payment-info`. This keeps the account
number out of public event listings and out of the consent/approval steps.

Payment policy cannot be changed after the first participant is created. This
prevents a free registration from being retroactively converted to paid, or a
bank account/price from changing silently after somebody registered. A joined
participant starts with `paymentStatus=UNPAID`; an organizer uses the existing
participant management API to mark it `PAID`.
