# Expo mobile push

## Before activation

Delivery is off by default. The in-app feed continues to work. `GET /api/app-config` reports
`pushEnabled: true` only when both settings below are present; until then the app neither asks for
notification permission nor obtains or registers an Expo push token.
Production must stay off until the Expo, FCM and APNs processor disclosures in
[Web #238](https://github.com/SnowBuddySnow/BoardBuddy_Web/issues/238) are complete.

1. Configure the EAS project for the environment, its APNs and FCM credentials, and Expo push
   security. Install the corresponding signed mobile build on a real device.
2. Store the Expo access token in the backend environment as `EXPO_PUSH_ACCESS_TOKEN`. Never
   place it in a client build, log or ticket. Set `EXPO_PUSH_ENABLED=true` only for an approved
   environment, starting with staging. Both settings are required. Use the normal deployment path.
   The candidate container has background jobs disabled and cannot send.
3. Use a staging test member and grant notification permission. The app registers an Expo token
   via `PUT /api/notifications/devices/{installationId}`. Opt-in is per installation.
   Sign-out or permission withdrawal should unregister the installation with `DELETE`.
4. Resolve a test crew application or publish a targeted crew notification with
   `message.channels` containing `MOBILE_PUSH`. Verify a single generic alert on each opted-in
   installation, no alert for an outsider and a tap into the signed-in notification feed.
   Check registration changes, sign-out, expired messages and disabled push separately.
   Never use a global broadcast for a smoke test.
5. To pause, turn off `EXPO_PUSH_ENABLED` and redeploy. Apps stop registering on their next start
   and existing registrations stay until sign-out. Existing queued work pauses, new messages
   are not enqueued, and in-flight requests may still arrive. On reactivation the sender drops
   unread notices older than an hour from its queue. Their in-app records remain unchanged.

## Delivery contract

- A new crew application result, stay reminder, waitlist promotion or late application result
  queues a push when enabled. Other administrator and manager messages require an explicit
  `MOBILE_PUSH` channel. The worker never scans the historic feed for notifications to send.
- A transactional outbox entry commits with each eligible message. The worker expands one due
  message per sweep, after publication, into one delivery per registered Expo installation.
  Before each send it rechecks the active account, audience, registration, channel, expiry,
  publication window and read/dismissal status. Removing a registration also removes its work.
- Expo receives the routing token, a fixed Korean title and body, Android channel `default`,
  a five-minute TTL and only `{"route":"notifications"}` as custom data. The client fetches
  content from the authenticated feed. No title, body, link or ID from the feed goes to Expo.
- A dedicated thread polls every five seconds, processing up to 25 deliveries per sweep.
  Each phase has three attempts with one- and five-minute retry delays. Leases expire after
  one minute. A network timeout or crash before a ticket is stored may produce a duplicate.
  A stored ticket switches the job to receipt polling and prevents further sends.
- Following [Expo's delivery guidance](https://docs.expo.dev/push-notifications/sending-notifications/),
  check the receipt after 15 minutes. A provider success records acceptance by FCM or APNs.
  The member's in-app read status changes only through the feed API. `DeviceNotRegistered`
  removes only the same installation registration, preserving a newer login or token.
- Terminal jobs are deleted. For operational checks, compare aggregate counts of due rows in
  `notification_push_outbox` and `notification_push_deliveries` and check for generic warning
  logs. Keep request/response body tracing and JDBC bind logging disabled.

## Offline validation

Run `./gradlew test --tests '*ExpoPushTransportTest'` and
`./gradlew integrationTest --tests '*PushDeliveryIntegrationTest'`.
The transport tests use an in-process HTTP mock. The integration tests use disposable MySQL,
a mocked provider and manual polling. Neither suite sends to Expo.
