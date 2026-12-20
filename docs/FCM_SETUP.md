# Firebase Cloud Messaging (FCM) setup

NoticeSync uses data-only, high-priority FCM messages for two events:

| Event | Stable event id | Push data | Tap destination |
| --- | --- | --- | --- |
| **Added to a group** | `group-added:<groupId>:<userId>` | `event_id`, `type=group_added`, `group_id` | Groups screen, opening that group |
| **New group notice** | `notice:<noticeId>:<recipientId>` | `event_id`, `type=group_notice`, `group_id`, `notice_id` | The delivered notice detail |

The FCM payload carries identifiers only: no notice title, body, original text,
or group name is placed in it. The Android client fetches authenticated data
before showing any alert: for `group_notice` it loads `GET /group-notices/:id`
before saving the notice to the local inbox, scheduling deadline reminders, or
posting the phone alert; for `group_added` it verifies current membership and
the group name via `GET /groups/:id`. If the recipient has lost access or the
notice was deleted, the client stays silent.

Everything below is optional for local development: with the FCM values left
blank, the app builds and runs as before and group notices still sync on open,
on refresh, and through WorkManager background sync.

> Remote D1 migrations, Worker deployment, and GitHub publishing are left for
> Earth to run when ready.

## 1. Firebase project and Android apps

1. Create (or choose) a Firebase project in the
   [Firebase console](https://console.firebase.google.com/).
2. Add two Android apps to that project:
   - Release: package name `app.noticesync`
   - Debug: package name `app.noticesync.debug`
3. Ensure **Cloud Messaging API (V1)** (`fcm.googleapis.com`) is enabled for the
   project in Google Cloud Console. The Worker sends through the FCM HTTP v1 API
   with a service account; legacy server keys are not used.
4. Downloading `google-services.json` is optional: this repository does not use
   the Google Services Gradle plugin and does not check in
   `google-services.json`. Read these values from it (or from **Project
   settings → General → Your apps**):
   - `project_info.project_id` → `FCM_PROJECT_ID`
   - `project_info.project_number` → `FCM_SENDER_ID`
   - For each Android app, `client[].mobilesdk_app_id` →
     `FCM_APPLICATION_ID` (release) / `FCM_APPLICATION_ID_DEBUG` (debug)
   - An API key from `client[].api_key[].current_key` → `FCM_API_KEY`
     (if the two apps use different API keys, use the release key for release
     builds and rebuild with the debug key for debug builds)

These are client identifiers, not server secrets, but they stay in
`android/local.properties` (git-ignored) rather than in Git.

## 2. Android build configuration

Add these keys to `android/local.properties` (keep existing keys):

```properties
FCM_PROJECT_ID=your-firebase-project-id
FCM_APPLICATION_ID=1:123456789012:android:abcdef1234567890abcdef
FCM_APPLICATION_ID_DEBUG=1:123456789012:android:1234567890abcdef123456
FCM_API_KEY=AIzaSy...
FCM_SENDER_ID=123456789012
```

`FCM_APPLICATION_ID_DEBUG` is optional; when blank, debug builds fall back to
`FCM_APPLICATION_ID`. Because each package is a separate Firebase Android app,
use the matching app id for the build you are testing.

Rebuild and reinstall:

```bash
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug
# install app.noticesync.debug on a device, or build a signed release
```

The app initializes `FirebaseApp` at runtime from these `BuildConfig` fields
(`NoticeSyncApplication` / `PushTokenManager`). After sign-in (and on account
restore or FCM token rotation), it calls `POST /device-tokens` with the current
FCM token. Signing out calls `DELETE /device-tokens?token=...` before the local
session is cleared. Registering the same install token under another account
reassigns it on the Worker, so a device does not keep receiving alerts for the
previous account.

## 3. Worker secret and deployment

1. In Firebase console → **Project settings → Service accounts**, choose
   **Generate new private key** and download the JSON file. Treat it as a
   secret; never commit it or put it in the app.
2. Store the entire JSON as a Worker secret (from `api/`):

   ```bash
   npx wrangler secret put FCM_SERVICE_ACCOUNT_JSON
   # paste the service-account JSON, then submit with Ctrl-D / Enter as prompted
   ```

   `FCM_SERVICE_ACCOUNT_JSON` is read only by the Worker. The Worker uses its
   `client_email` and `private_key` to request a short-lived OAuth token for
   `https://www.googleapis.com/auth/firebase.messaging` and sends through FCM
   HTTP v1 using `project_id`. It caches the OAuth token in memory per isolate.

   `FCM_ENDPOINT` exists only for the local mock-FCM integration test; do not
   set it in production.
3. When Earth is ready to deploy, apply migration `0005` and deploy the Worker:

   ```bash
   cd api
   npx wrangler d1 migrations apply noticesync --remote
   npx wrangler deploy
   ```

   Migration `0005_admin_history_push.sql` adds `group_notices.recipient_count`
   (backfilled from existing delivery rows), `device_tokens`, and
   `push_events`. If the Worker is deployed without the secret, the routes
   still work and push events are recorded with status `not_configured`.

## 4. How delivery and dedupe work

- Before any FCM attempt, the Worker inserts one `push_events` row per
  resolved recipient using a stable event id. Replayed send requests
  (`client_key` idempotency) and re-adding an existing group member do not
  create new events.
- Notice recipients are the Worker-resolved deliveries **excluding the sender**
  (Send to all still records the sender in `notice_deliveries` and in admin
  history's send-time recipient count). Adding a member emits `group_added`
  only when the membership row is newly inserted.
- Event statuses: `pending`, `sent`, `failed`, `no_token`, `not_configured`.
  A recipient with no registered device gets `no_token`; the event is still
  persisted. FCM `404`/`UNREGISTERED`/`INVALID_ARGUMENT` responses delete the
  invalid device token. Push delivery failures never fail the membership or
  send API request.
- On Android, `NoticeSyncMessagingService` hands the data payload to a
  WorkManager `PushEventWorker`. It records the stable `event_id` in Room
  `push_event_state` and saves the fetched notice with the same
  `group_inbox_state` idempotency used by WorkManager sync, in one transaction.
  Whichever arrives first (push or sync) posts the single phone alert and
  inbox entry; the other becomes a no-op. The in-app notification inbox entry
  is still recorded when phone notification permission is denied.
- After a notice is saved, the app schedules the user's existing local
  deadline reminders (same offsets/preferences as personal notices).
  Notification channels stay separate: `app.noticesync.deadline_reminders`
  for reminders and `app.noticesync.group_notices` for new notices/group
  additions.
- Foreground sync, pull-to-refresh, and the 15-minute WorkManager periodic sync
  remain as fallback and for offline catch-up. Reminder reconciliation after
  reboot still runs through `BootReceiver`.

## 5. Security and privacy notes

- FCM sender credentials live only in the Worker secret
  `FCM_SERVICE_ACCOUNT_JSON`; the Android app contains no server secret.
- Push payloads carry identifiers only (`event_id`, `type`, `group_id`, and
  optional `notice_id`). Notice content and group names are loaded over the
  authenticated API when the device processes the event, and stale events are
  dropped when the signed-in account no longer has access.
- Android logs do not print push payload contents.
- The production package remains `app.noticesync`; the debug package remains
  `app.noticesync.debug`.

## 6. Verification checklist (two devices recommended)

Without two devices, run the Worker integration test (`cd api && node
test/groups-integration.test.mjs`) and the Android unit tests/build, and mark
the live device items below as pending.

1. **Token registration**: sign in on device A and device B; check D1
   `device_tokens` has one row per install/account. Sign out and confirm the
   token row is removed; sign in with another account on the same device and
   confirm it is reassigned.
2. **Separate admin histories**: with admin accounts in two different groups,
   open each group's **History** beside **Send**; confirm each shows only that
   admin's sends in that group, newest first, with audience/`Send to all` and
   the send-time recipient count. Tap an item for detail. Confirm a plain
   member does not see History and gets 403 from the Worker history routes.
3. **Added to a group**: admin adds device B's member; measure send-to-alert
   time with device B locked and app not in foreground (test killed/swiped and
   force-stopped separately). Confirm one alert and tapping it opens the right
   group, including cold launch. Remove the member and tap an old alert: the
   app should fall back safely without exposing the group.
4. **New group notice**: send a targeted notice and a Send-to-all notice;
   confirm only resolved recipients (not the sender) receive one alert each,
   tapping opens the correct notice detail (including cold launch), and no
   notice title/body appears in FCM logs/payload (check Worker `push_events`
   and mock test).
5. **No duplicates**: trigger a send retry/replay, have WorkManager sync and
   push arrive for the same notice, and confirm one phone alert and one inbox
   entry. Toggle notification permission off: confirm the in-app notification
   inbox still records the notice and phone alerts are skipped.
6. **Offline and reboot**: put device B offline, send a notice, then restore
   connectivity — confirm catch-up via WorkManager sync and/or FCM without
   duplicates. Set a deadline, test a reminder while offline, then reboot and
   confirm pending reminders are reconciled. Force-stop the app and verify
   whether FCM is delivered or caught up on next open (force-stopped apps do
   not receive FCM until launched; label this accurately in reports).
7. **Deleted/missing access**: delete or lose access to a notice after a push
   event is queued; confirm the client stays silent and does not show details.
