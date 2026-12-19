# Group QR invites

Group admins can share one reusable QR invite per group. Students open it with
the camera or pick a saved screenshot/PNG, see the group name, and explicitly
confirm before joining as a regular member.

> Remote D1 migrations, Worker deployment, release signing configuration, and
> GitHub publishing are left for Earth to run when ready. The production App
> Links check requires the deployed Worker plus a release `app.noticesync` build.

## What the admin sees

- Each group card where the signed-in user is an admin has **Invite QR** beside
  **History** and **Send**.
- Opening **Invite QR** asks the Worker for the group's active invite. The first
  open generates one server-side; later opens return the same code until it is
  regenerated, even across devices and app restarts.
- The popup shows the group name and the current QR code.
  - **Download** writes a 1024×1024 black/white PNG (quiet zone included) to
    `Downloads/NoticeSync/noticesync-<group>-invite-qr.png` on Android 10+
    (app-specific Downloads on older releases).
  - **Share** writes the same PNG to the app cache and opens the Android share
    sheet with `image/png` and a read-only FileProvider URI.
  - **Regenerate QR** asks for confirmation, then replaces the active code
    immediately. The old QR/link stops resolving (410) for both preview and
    Join; existing memberships, roles, and audience labels are untouched.
- Plain members and non-members never see **Invite QR**, and the Worker rejects
  them with `403` on both admin routes.

## Invite link format and configuration

The QR encodes a canonical HTTPS link:

```
https://noticesync.animetoonsekai.workers.dev/join#<32-hex-code>
```

The code travels in the URL fragment, so it is not sent in HTTP requests or
written to Worker access logs. The Worker serves a small no-store landing page
at `/join` for cases where a scanner's embedded browser opens the link instead
of handing it to the app. The page has an **Open NoticeSync** button using the
custom-scheme fallback `noticesync://join/<code>` (the app also accepts
`noticesync://join#<code>`). Uppercase hex is normalized to lowercase; malformed
codes and non-HTTPS links are rejected by the app.

`INVITE_BASE_URL` controls the base URL used when generating QR codes. It
defaults to the production Worker domain above so QR codes stay HTTPS/shareable
even in local-API debug builds. Override it in `android/local.properties` or
per build with `-PINVITE_BASE_URL=https://your.domain`:

```properties
INVITE_BASE_URL=https://noticesync.animetoonsekai.workers.dev
```

The app refuses non-HTTPS base URLs and base URLs with a path, query, or
fragment. If you change the domain, update `INVITE_BASE_URL`, the HTTPS
`<data android:host=...>` host in `android/app/src/main/AndroidManifest.xml`,
and redeploy the Worker so the domain serves `/.well-known/assetlinks.json`.

## Worker routes and migration

Migration `api/migrations/0006_group_invites.sql` (additive) creates:

```sql
CREATE TABLE IF NOT EXISTS group_invites (
  group_id TEXT PRIMARY KEY NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
  code TEXT NOT NULL UNIQUE
);
```

Only one active invite row exists per group; rotation replaces the code in
place. Invite codes are generated server-side with 128 bits of hex entropy
(`crypto.randomUUID()` without dashes) and stored on the Worker.

| Route | Access | Behaviour |
| --- | --- | --- |
| `POST /groups/:id/invite` | Group admin | Returns the active `{ code }`, generating one on first open. Stable across repeated/ concurrent opens. |
| `POST /groups/:id/invite/regenerate` | Group admin | Replaces the active `{ code }`; old code is immediately invalid. |
| `POST /invites/preview` | Any signed-in user | Body `{ code }`. Returns `{ id, name, member, already_member }` or `410` with a clear message when the code was replaced/unknown. No-store. |
| `POST /invites/join` | Any signed-in user with a profile | Body `{ code }`. Rechecks the active code at write time, inserts membership with `role='member'` and `audience_label=NULL`, and returns `{ id, name, member, already_member }`; repeat joins are idempotent. No-store. |
| `GET /.well-known/assetlinks.json` | Public | Serves the Android App Links statement for the release package/fingerprint below. |
| `GET /join` | Public | Landing page with custom-scheme app handoff. |

Invite joins do not emit a `group_added` push event and do not replay old group
notices, so joining (or joining again) creates no duplicate alerts. Existing
add-by-`@username`/NID behavior and its `group_added` push event are unchanged.

### Apply locally / deploy remotely

Local development (the repository's integration test starts its own local
Worker and throwaway D1, so it needs no manual step):

```bash
cd api
npx wrangler d1 migrations apply noticesync --local
```

When Earth is ready to deploy:

```bash
cd api
npx wrangler d1 migrations apply noticesync --remote
npx wrangler deploy
```

Then confirm the public endpoints:

```bash
curl -sS https://noticesync.animetoonsekai.workers.dev/health
curl -sS https://noticesync.animetoonsekai.workers.dev/.well-known/assetlinks.json
```

The assetlinks response must list package `app.noticesync` and the release
signing certificate SHA-256 fingerprint below.

## Android App Links and signing setup

`android/app/src/main/AndroidManifest.xml` declares:

- An `autoVerify` HTTPS intent filter for
  `https://noticesync.animetoonsekai.workers.dev/join` (path `/join`).
- A custom-scheme filter for `noticesync://join` used by the `/join` landing
  page handoff and for debugging.
- The shared `${applicationId}.files` FileProvider for invite PNG sharing.

The Worker's `/.well-known/assetlinks.json` currently contains:

| Field | Value |
| --- | --- |
| Package | `app.noticesync` (release) |
| Release cert SHA-256 | `12:45:2E:C9:46:8D:8F:4D:D1:EB:C2:90:AE:E4:09:DD:37:AD:21:5F:69:4E:93:A8:D8:73:26:F3:39:AB:C4:C0` |
| Relation | `delegate_permission/common.handle_all_urls` |

This fingerprint is the existing NoticeSync release keystore
(`~/.noticesync-signing/noticesync.p12`, configured with the ignored
`NOTICESYNC_RELEASE_STORE_*` / `_KEY_ALIAS` / `_KEY_PASSWORD` Gradle properties).
Release builds must keep using that certificate; if the release certificate or
domain changes, update both the Worker `assetlinks.json` response and the
manifest host, then redeploy. `assetlinks.json` is served by the Worker at the
same domain as `/join`.

### Debug builds

The debug package is `app.noticesync.debug`, signed with the debug keystore
(cert SHA-256
`A9:B4:47:D5:14:5E:6C:D7:D1:9A:16:A7:AD:1D:0E:EE:8E:EA:66:37:D9:01:99:4F:52:4D:60:7D:1C:EB:A7:04`).
It is intentionally **not** listed in the production `assetlinks.json`, so on a
debug install Android domain verification stays failed and implicit HTTPS link
taps fall back to the browser/chooser (the landing page's custom-scheme button
still reaches the debug app because both packages declare `noticesync://join`,
so Android may show a chooser if release and debug are both installed).

For local debug testing:

- Use **Groups → Join via QR → Choose image** or **Scan QR code**.
- Open links explicitly for the debug package:

  ```bash
  adb shell am start -a android.intent.action.VIEW \
    -d "https://noticesync.animetoonsekai.workers.dev/join#<code>" \
    -p app.noticesync.debug
  # or the fallback scheme
  adb shell am start -a android.intent.action.VIEW \
    -d "noticesync://join/<code>" -p app.noticesync.debug
  ```

On a release `app.noticesync` install, after the Worker is deployed and the
release APK is installed, Android can verify the App Link:

```bash
adb shell pm get-app-links app.noticesync
# expect noticesync.animetoonsekai.workers.dev: verified
```

Then a camera scan of the invite QR opens NoticeSync directly. If the release
app is not installed or verification is unavailable, the scan opens the `/join`
landing page where **Open NoticeSync** hands off via `noticesync://join/<code>`,
and students can also save the screenshot and use **Choose image**.

## Student join flow

- **Groups → Join via QR** offers **Scan QR code** (Google Play Services code
  scanner, QR-only with auto-zoom; no separate camera permission request) and
  **Choose image** (saved screenshot or exported PNG). The image decoder
  downsamples large screenshots and honors EXIF rotation.
- After a code is decoded or a link is opened, the app previews it on the
  Worker and shows `Join <group name>?` with explicit **Join** and **Cancel**.
  Nothing is joined until **Join** is tapped.
- If the user is signed out when a link/QR is opened, the pending code is
  persisted locally (`noticesync_pending_invite`) and carried through sign-in
  and profile onboarding (including process death). Once authenticated with a
  loaded profile, the app opens Groups and shows the confirmation.
- States: loading preview, expired/replaced QR (`410`: "QR code expired or
  replaced"), already joined (explicit **Join** still available; result shows
  **Already joined** and does not change role/label), and retryable network/5xx
  failures with **Retry** for either preview or Join. `400`/`401` are not
  retryable.
- On success the app refreshes the Groups list and shows that the user joined as
  a regular member. Joining does not grant admin or an audience label and emits
  no push alert.

## Verification checklist

Automated checks:

```bash
cd api && node test/groups-integration.test.mjs
cd android && ./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The Worker integration test covers assetlinks content, admin-only fetch/rotate,
stable repeated fetch, single active row, old-code 410 after rotation, repeat
join idempotency, and membership preservation. Android unit tests cover link
parsing/building and QR encode/decode round trips including downscaled
screenshot-like images.

Device/manual checklist (debug against a local or deployed Worker):

1. Admin opens **Invite QR**, confirms group name and QR; closes and reopens to
   confirm the same QR/code; tests **Download** and **Share** by decoding the
   exported PNG itself (share cache file and Downloads file).
2. **Regenerate QR** → Cancel keeps the old QR; confirm replaces it, old QR and
   old screenshots show expired, new QR works, existing members/labels remain.
3. Student **Choose image** with a saved screenshot and with the downloaded PNG;
   verify `Join <group>?`, **Cancel**, then **Join** (regular member, no label),
   repeat Join (**Already joined**, unchanged membership).
4. Student **Scan QR code** with the QR displayed on another screen (or verify
   the scanner opens and the Choose-image path works if a second screen is
   unavailable).
5. Cold and warm link opens (HTTPS with explicit debug package, and
   `noticesync://join/<code>`); signed-out link open → login → confirmation;
   fresh account signup → onboarding → confirmation; persisting across process
   death.
6. Preview a valid QR, rotate it server-side, then tap **Join** → expired state.
   Remove connectivity for preview and Join separately → Retry recovers both.
7. Verify no new push event/notification is posted by join/repeat join; plain
   member gets `403` on admin invite routes and no **Invite QR** button.
8. Release build only: confirm `pm get-app-links app.noticesync` shows verified
   after remote deploy, then test an external camera scan opening the app.
