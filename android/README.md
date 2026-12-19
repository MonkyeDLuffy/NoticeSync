# NoticeSync Android

Native Kotlin + Jetpack Compose app.

## Current flow (Phase 4): private personal inbox

After sign-in and onboarding, NoticeSync opens **My notices** — a private,
on-device inbox for an ordinary student. It is not the shared notice feed and
does not require rep membership.

- Import PDF (the picker also accepts `.txt`), Paste text, and Create notice.
- Shared PDFs and plain text from other apps (for example WhatsApp) use the
  same import path. `ACTION_SEND`, `ACTION_SEND_MULTIPLE`, and `ACTION_VIEW` are
  accepted; PDF/text drag-and-drop is implemented with Compose.
- Title, intended audience, and deadline are extracted on the device. Audience
  is compared with the saved class profile (`courseBranch`, `batchYear`,
  `section`): **For you** for a clear match, **Not yours** for an explicit
  conflict, and **Needs review** when the audience is missing or unclear.
- Every successful import is saved locally, whatever its badge. Uncertain
  deadlines are left unset and can be edited later.
- Records live in Room (`noticesync-inbox.db`), scoped by the signed-in user
  id, and survive app restarts. Tap a card to edit its title, body, audience,
  or deadline; delete with Undo.
- Relevance is recalculated after an audience edit and when the class profile
  changes.
- Personal imports are never sent to `POST /notices`; shared notices, Worker
  routes, and D1 data are untouched.
- Image-only/scanned PDFs still show the existing **OCR needed** state. OCR is
  not included yet.

The Phase 2/3 shared-notice feed and rep publishing screens remain in the
codebase but are no longer routed from the default app flow.

## Phase 1 — Accounts, class profile, authenticated /me API

- Email/password signup, login, logout, session restore via Supabase Auth
- Signup with email confirmation shows a confirmation screen
- Authenticated users without a profile → onboarding; returning users → profile
- Class profile: full name, @username, college, course/branch, batch year,
  semester, section; optional lab group, roll number, ERP number (roll/ERP private)
- View and edit your own profile
- Authenticated GET /me and PUT /me on the Cloudflare Worker (D1 backend)
- Server-assigned `student` role; role changes via the profile request are rejected
- Case-insensitive username uniqueness enforced server-side (409 conflict)

Phase 0 (health check screen, internet permission, debug `.debug` application ID
suffix) is preserved.

## Phase 2 — Notices + rep publishing

- Authenticated notice feed and read view, backed by `GET /notices` /
  `GET /notices/:id`
- Class reps get a **Publish notice** action; the compose dialog uses the
  Worker-returned permitted targets from `GET /me` (`publishTargets`). The rep
  never types a class or section ID.
- Audience (`class` / `section`) is derived from the selected permitted target;
  section-only reps see only their section target.
- Publishing uses the existing `POST /notices` endpoint. The Worker remains
  authoritative for rep membership and class/section checks (403 when outside
  the caller's assigned target).

## Phase 3 — PDF import on device

- **Import PDF** is the primary rep action on the Notices screen; **New notice**
  remains available for a blank publish dialog.
- The Android document picker (`ActivityResultContracts.OpenDocument`) selects a
  PDF. `ACTION_SEND` / `ACTION_SEND_MULTIPLE` (for example Share → NoticeSync
  from WhatsApp) and `ACTION_VIEW` PDF content URIs use the same import flow.
  The activity is `singleTop`, so a share received while the app is open is
  handled through `onNewIntent`.
- The selected `content://` URI is streamed directly into PdfBox-Android
  (`com.tom-roush:pdfbox-android`) and selectable text is extracted on the
  device. The app does not create a temporary PDF copy, so there is no temp file
  to delete.
- A deterministic parser prefills the review screen:
  - title from `Subject:` / `NOTICE:` headings, the first heading-like line, or
    the file name
  - body from the remaining extracted text
  - deadline from deadline keywords and common date/time formats, normalized to
    ISO-8601 UTC and shown in local time
  - audience/target only when it matches a permitted `publishTargets` entry
- Missing or ambiguous fields are listed under **Review needed** (for example
  an inferred deadline, an assumed year, an unclear audience). Every prefilled
  field stays editable.
- Nothing is published automatically. The rep reviews the draft and presses
  **Publish notice**, which calls the same Phase 2 `POST /notices` endpoint.
  Worker authorization and audience enforcement are unchanged.
- Image-only PDFs (scans and screenshots) show an **OCR needed** message and no
  draft is created. OCR is the next Phase 3 checkpoint and is not included
  here.

### Debug share harness

The debug manifest registers a non-exported `FileProvider`
(`${applicationId}.debugfiles`) so the real `ACTION_SEND` content-URI path can
be exercised on a device without an external app such as WhatsApp being signed
in. It is debug-only and is not part of the release manifest.

## Phase 4 — Personal inbox (local only)

### Storage

- Room 2.6.1 with kapt. Database: `noticesync-inbox.db`; entity:
  `personal_notices` (`PersonalNoticeEntity`).
- Every DAO query is scoped by `userId` (the Supabase Auth `sub` stored by
  `SessionStore`), so switching accounts does not mix inboxes.
- Each row stores title, body, intended audience, optional deadline, relevance,
  source (`PDF`, `TEXT`, `MANUAL`), source name, and timestamps.
- No personal row is written to D1 or sent to the Worker.

### Extraction and relevance

- `NoticePdfParser.parsePersonal` reuses the on-device text extraction and
  title/body heuristics. `AudienceMatcher` extracts the audience label and
  compares it with `AudienceProfile` built from the saved profile.
- Explicit conflicts (section, batch/year, or course code) produce **Not
  yours**. A clear match (section, year, course, “all students”, or a course
  mention) produces **For you**. Otherwise the result is **Needs review**.
- Deadline parsing is deliberately strict: a keyword alone is not enough. The
  date must have an explicit year and time and must not be day/month
  ambiguous; otherwise the deadline stays empty and the import card explains
  why. Month names are never treated as class codes.
- Imported notices are saved immediately; there is no “review before save”
  screen. The import status card reports saved, OCR-needed, and error states.

### Editing and deletion

- Tapping a card opens an in-screen detail editor. Saving recalculates
  relevance from the edited audience.
- Delete removes the row and shows a snackbar with **Undo**, which restores the
  same record.
- Editing the profile section/course/batch triggers
  `PersonalNoticeRepository.recalculateForProfile`, so badges update in place.

### Device verification notes

Verified on a CMF (Android 16) with a fresh ordinary-student account and no rep
membership:

- Shared PDF for Section B → **For you**, with title, audience
  `CSE-2024 / Section B`, and deadline `2026-12-18T10:30:00Z`.
- Pasted Section A paragraph → **Not yours**; after correcting the audience to
  `Section A` it recalculated correctly.
- Changing the profile from Section B to A flipped the PDF to **Not yours** and
  the Section A paste to **For you**; restoring Section B flipped them back.
- Shared `text/plain` (`ACTION_SEND`) → **For you**, with `Section B` audience
  and a parsed deadline.
- File-picker `.txt` selection → **For you**, with title, audience, and
  deadline extracted on device.
- Manual “Library extension” → **For you** (`All students`); delete/Undo
  verified; all records and badges persisted after force-stop and relaunch.
- An image-only PDF (screenshot converted to PDF) showed **OCR needed** and did
  not create a record.

Not yet verified end-to-end:

- Cross-app drag-and-drop: implemented, but `adb` does not provide a practical
  drag gesture between apps.
- A real WhatsApp share: the identical `ACTION_SEND` PDF/text contract was
  exercised with `am start` and the debug `FileProvider`.
- OCR itself is not implemented; scanned PDFs intentionally remain unsupported.

## Groups, admin history, and optional FCM push

- Group admins see **History** beside **Send** on each admin group card. The
  sheet is scoped to that group and the current admin, lists sends newest
  first with title, local sent time, audience or **Send to all**, and the
  recipient count recorded by the Worker at send time, and opens full detail
  on tap. Counts are labeled as recorded at send; delivery/read status is not
  tracked. Members do not get History.
- New notices and newly added group membership produce data-only FCM events
  from the Worker when Firebase is configured. Tapping **Added to a group**
  opens that group; tapping **New group notice** fetches the notice through the
  authenticated API and opens its detail (cold or warm launch). Missing access
  or deleted content is handled silently/with a safe fallback.
- Room v9 adds `push_event_state` (`MIGRATION_8_9`) to dedupe repeated push
  events; `group_inbox_state` keeps push and WorkManager sync from duplicating
  notices, phone alerts, or inbox entries. Saved group notices use the existing
  deadline-reminder settings and scheduling; the in-app notification inbox
  still records notices when phone notification permission is denied.
- `PushTokenManager` registers/refreshes/unregisters the FCM token on sign-in,
  account switch, rotation, and sign-out. If the optional FCM values are blank
  in `local.properties`, Firebase is not initialized and WorkManager sync
  remains the fallback. Setup (including `FCM_PROJECT_ID`,
  `FCM_APPLICATION_ID`, `FCM_APPLICATION_ID_DEBUG`, `FCM_API_KEY`,
  `FCM_SENDER_ID`, and the Worker service-account secret) is documented in
  [`docs/FCM_SETUP.md`](../docs/FCM_SETUP.md).

## Group QR invites

- Admin group cards have **Invite QR**: the popup loads the group's active invite
  on demand and keeps it stable until **Regenerate QR** is confirmed. **Download**
  saves a 1024×1024 PNG to `Downloads/NoticeSync`; **Share** opens the Android
  share sheet with that PNG through the app FileProvider. Regenerating replaces
  the server code immediately, invalidating the old QR while keeping existing
  memberships.
- **Groups → Join via QR** offers **Scan QR code** (Google Play Services code
  scanner, QR only) and **Choose image** (screenshot/PNG). After previewing the
  group name, the student must tap **Join** explicitly; **Cancel** does nothing.
  Expired/replaced QR, already-joined, and network retry states are shown in the
  dialog, and the Groups list refreshes after joining.
- Invite links are `https://noticesync.animetoonsekai.workers.dev/join#<code>`
  (the base URL is configurable via `INVITE_BASE_URL` / `-PINVITE_BASE_URL` and
  defaults to the production Worker so QR codes stay HTTPS even for local-API
  debug builds). The manifest declares an `autoVerify` App Link for the
  production host plus the `noticesync://join` fallback. Links opened while
  signed out are persisted and carried through login/onboarding before the
  confirmation appears.
- Debug builds are not listed in the production `assetlinks.json`; use
  **Choose image**, the custom scheme, or explicit `am start ... -p
  app.noticesync.debug` for local tests. Domain/signing/assetlinks and remote
  migration steps are documented in [`docs/QR_INVITES.md`](../docs/QR_INVITES.md).

## Requirements

- Android Studio (or Android SDK + Gradle), JDK 17+
- Android SDK: `build-tools 34.0.0`, `platforms android-34`

## Configure the API base URL and Supabase

Copy `local.properties.example` to `local.properties` and fill in the values.
`local.properties` is git-ignored — machine-specific paths / credentials stay out
of Git.

```bash
cp android/local.properties.example android/local.properties
```

Edit `android/local.properties`:

```
API_BASE_URL=https://noticesync.<your-account>.workers.dev
SUPABASE_URL=https://<your-project>.supabase.co
SUPABASE_ANON_KEY=<supabase anon / publishable key>
```

Supabase access tokens are verified by the Worker against Supabase's public
JWKS endpoint, so no shared JWT secret is configured in the app or the Worker.
Never commit Supabase keys or tokens to Git.

## Build

```bash
cd android
./gradlew assembleDebug
```

The debug APK is produced at:

```
android/app/build/outputs/apk/debug/app-debug.apk
```

The debug build uses application ID suffix `.debug` so it can be installed
alongside the GitHub release build.

## Run on a physical phone

1. Enable Developer options and USB debugging on the phone.
2. `./gradlew installDebug` (or install the APK manually).
3. On launch the app restores any saved Supabase session, then shows:
   - sign in / sign up (unauthenticated)
   - onboarding profile form (authenticated, no profile yet)
   - personal **My notices** inbox (authenticated, profile exists or is still
     loading); Profile opens the view/edit screen
4. Use **Import PDF**, **Paste text**, or **Create notice** to add local
   records. Sharing a PDF/text into NoticeSync imports it the same way.

## Out of scope for Phase 1

Notice publishing, WhatsApp import, PDF parsing, tasks, file sharing, release
signing (later phases; shared notices/PDF import and the personal inbox are
covered by Phases 2–4 above). OCR for scanned PDFs remains future work.

## Build environment note

This project was verified to compile on the development machine in Phase 0. If
`./gradlew` fails to resolve androidx / kotlinx symbols here, ensure a JDK 17+
and Gradle 8.10.2 are available and that `NOTICESYNC_GRADLE_HOME` (or Gradle on
PATH) points to a working Gradle distribution.
