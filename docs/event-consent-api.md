# Event consent API

Event consent is a two-phase registration flow:

1. `POST /api/events/{eventId}/join` reserves a capacity slot and returns
   `CONSENT_PENDING` when the event has consent items.
2. The participant reads `GET /api/events/{eventId}/consents` and submits one
   atomic response sheet to `POST /api/events/{eventId}/consents/responses`.
3. Each item has an independent response type. Required checkboxes must be
   accepted, required text fields must be completed, optional fields may be
   empty, and information items need no answer.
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
      "responseType": "CHECKBOX",
      "required": true,
      "displayOrder": 0
    },
    {
      "category": "PHOTO_VIDEO_USE",
      "title": "Photo and video use",
      "content": "Purpose, scope, retention period, and refusal notice.",
      "responseType": "CHECKBOX",
      "required": false,
      "displayOrder": 1
    },
    {
      "category": "EMERGENCY_CONTACT",
      "title": "Emergency contact",
      "content": "Enter an emergency phone number.",
      "responseType": "PHONE",
      "required": true,
      "displayOrder": 2
    },
    {
      "category": "MEDICATION_INFORMATION",
      "title": "Medication and health notes",
      "content": "Tell organizers what they need to know for your safety.",
      "responseType": "TEXTAREA",
      "required": false,
      "displayOrder": 3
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
- `EMERGENCY_CONTACT`
- `MEDICATION_INFORMATION`
- `DIETARY_ACCESSIBILITY`
- `MARKETING`
- `PHOTO_VIDEO_USE`
- `OTHER`

Supported response types:

- `CHECKBOX`: stores an independent boolean choice. A required checkbox must
  be `true`; an optional checkbox may be `false`.
- `TEXT`: stores a short participant entry.
- `TEXTAREA`: stores a longer participant entry, up to 5,000 characters.
- `EMAIL`: stores a validated email address, up to 254 characters.
- `PHONE`: stores a validated international or local phone number containing
  7–15 digits and common formatting characters.
- `NUMBER`: stores a validated decimal number as text so the original entered
  value is preserved in the evidence record.
- `DATE`: stores an ISO date (`YYYY-MM-DD`).
- `TIME`: stores an ISO local time (`HH:mm` or `HH:mm:ss`).
- `URL`: stores a validated HTTP or HTTPS URL.
- `INFORMATION`: displays organizer-authored information and stores no answer.

The schema remains normalized: item definitions live once in
`event_consent_items`, while each participant answer lives once in
`event_participant_consents` under the unique `(event_participant_id,
consent_item_id)` key. Boolean and text answer columns are nullable because the
item's `response_type` determines which value is valid. The service validates
that exactly one value shape is used for every item and saves the entire sheet
in one transaction.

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
      "agreed": true,
      "responseText": null
    },
    {
      "consentItemId": 102,
      "documentVersion": 1,
      "contentHash": "64-character SHA-256 value",
      "agreed": false,
      "responseText": null
    },
    {
      "consentItemId": 103,
      "documentVersion": 1,
      "contentHash": "64-character SHA-256 value",
      "agreed": null,
      "responseText": "Kim Parent · mother · 010-0000-0000"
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
