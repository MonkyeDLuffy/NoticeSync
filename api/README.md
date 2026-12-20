# NoticeSync API

Cloudflare Worker providing authentication and profile endpoints for the
NoticeSync Android app.

## Endpoints

- `GET /health` — `{"status":"ok","service":"noticesync"}` (Phase 0, preserved)
- `GET /app-version` — public app update metadata (see below)
- `GET /me` — authenticated; returns the caller's profile or
  `{"profile":null,"onboardingRequired":true}` when no profile exists yet
- `PUT /me` — authenticated; create / update the caller's profile

## Phase 1 — Auth + D1 profiles

- Signup / login / logout happen against Supabase Auth directly from the app
  (public anon key). The Worker verifies the Supabase access JWT and maps its
  `sub` claim to a profile row in D1.
- New users are assigned the `student` role server-side. The `PUT /me` request
  cannot set/change `role` (400 if it tries).
- Username uniqueness is enforced case-insensitively (409 conflict when taken).

## Configuration

### wrangler.toml

Declares the D1 binding (`DB`) and non-secret Supabase vars. The D1 database
was provisioned with `wrangler d1 create noticesync`; its `database_id` is
recorded here.

### Secrets (never commit to Git)

Supabase access tokens are ES256 and are verified against Supabase's public
JWKS endpoint (`{SUPABASE_URL}/auth/v1/.well-known/jwks.json`). No shared JWT
secret is required on the Worker — remove any existing `SUPABASE_JWT_SECRET`
secret binding if one was previously set.

For local development, copy `api/.dev.vars.example` to `api/.dev.vars`
(git-ignored) and fill in `SUPABASE_URL` / `SUPABASE_JWT_ISSUER`.

## Local development

```bash
cd api
npm install          # already done
npx wrangler dev     # starts local Worker + simulated D1, applies migrations
```

The migration `api/migrations/0001_create_profiles.sql` is applied to the local
D1 database on first `wrangler dev`.

## Deployment (keep under your control)

```bash
cd api
npm install
npx wrangler login       # if not already authenticated
npx wrangler deploy
```

Use the deployed HTTPS Worker URL as `API_BASE_URL` in the Android app.

## Left for later phases

Notice publishing, WhatsApp import, PDF parsing, tasks, file sharing.

## Phase 2 — Notices + class-rep permissions

### Migrations

- `api/migrations/0002_create_notices.sql` — `notices` table (title, body, optional deadline, publisher, audience, class/section, timestamps).
- `api/migrations/0003_create_class_memberships.sql` — `class_memberships` table mapping a Supabase Auth user (sub) to a trusted class/section membership with a server-managed role (`rep` | `student`).

Apply them locally:
```bash
cd api
npx wrangler d1 migrations apply noticesync --local
```
Apply them remotely (under Earth's control):
```bash
cd api
npx wrangler d1 migrations apply noticesync --remote
```

### Pilot seed (documented; run against your D1)

Stable identifiers for the VGU pilot: class `CSE-2024`, sections `A` and `B`.

```sql
-- Pilot: one Section B rep, one Section B student, one Section A student,
-- all in the same class CSE-2024.
INSERT INTO profiles (id, full_name, username, college, course_branch, batch_year, semester, section, role)
VALUES
  ('rep1', 'Rep User', 'repuser', 'VGU', 'CSE', 2024, 3, 'B', 'student'),
  ('studentB1', 'Student B1', 'studentb1', 'VGU', 'CSE', 2024, 3, 'B', 'student'),
  ('studentA1', 'Student A1', 'studenta1', 'VGU', 'CSE', 2024, 3, 'A', 'student');

INSERT INTO class_memberships (id, user_id, class_id, section_id, role)
VALUES
  ('m1', 'rep1', 'CSE-2024', 'B', 'rep'),
  ('m2', 'studentB1', 'CSE-2024', 'B', 'student'),
  ('m3', 'studentA1', 'CSE-2024', 'A', 'student');
```

Editing a profile's `section` never grants access to another section's notices or publishing rights — notice access is governed solely by `class_memberships`, which is separate from the editable profile fields (`profiles.role` is always `student`).

### Routes (all authenticated with `Authorization: Bearer <access_token>`)

- `GET /notices` — list notices the caller is eligible to read (audience-filtered by membership).
- `GET /notices/:id` — read a single notice (404 if not eligible).
- `POST /notices` — publish a notice (class rep only; rejects outside assigned class/target, 403). A class-wide target (`audience: "class"`) requires a class-wide rep membership (`section_id IS NULL`); a section-scoped rep may only publish to their own section.
- `PUT /notices/:id` — edit a notice (class rep only; deadline correction updates the existing notice ID). Caller must be a rep for both the existing notice target and the new target.

Body for `POST`/`PUT /notices`:
```json
{
  "title": "...",
  "body": "...",
  "class_id": "CSE-2024",
  "audience": "class",          // "class" | "section"
  "section_id": "B",            // required when audience = "section"
  "deadline": "2026-12-15T10:00:00Z"  // optional ISO-8601 UTC
}
```

Phase 1 routes (`/health`, `GET /me`, `PUT /me`) are preserved.

## Phase 3 — PDF import (client-side, no API changes)

The Android app's PDF import flow does not add or change Worker routes:

- PDF selection, text extraction, and draft prefill all happen on the device.
- The rep reviews and edits the draft, then publishes with the existing
  authenticated `POST /notices` request described in Phase 2.
- `GET /me` continues to be the only source of permitted publish targets
  (`publishTargets`); the client never asks the rep to type a class/section ID.
- The Worker remains authoritative for authentication, rep membership, and
  class/section audience checks. A crafted client request outside the caller's
  assigned target is still rejected with `403`.
- The import flow never auto-publishes; a notice row is created only after the
  rep explicitly confirms publish.

Image-only / scanned PDFs need OCR before they can produce a draft. That is a
future client-side checkpoint and requires no API change.

## Phase 4 — Personal inbox (client-side, no API changes)

The app's default screen is now a private personal inbox for ordinary students.
It does not change the Worker, D1 schema, or shared-notice behavior:

- Personal imports, manual notices, edits, and deletes are stored only in
  on-device Room (`noticesync-inbox.db`), scoped by the signed-in Supabase user
  id. They never call `POST /notices` or any other Worker route.
- Relevance (`For you`, `Not yours`, `Needs review`) is computed on the device
  from the profile returned by `GET /me` (`course_branch`, `batch_year`,
  `section`). No relevance data is written to D1.
- Shared PDFs and plain text enter through the Android share/file-picker path;
  text extraction remains on device. Scanned/image-only PDFs still show the
  client-side **OCR needed** state.
- All Phase 1–3 routes (`/health`, `GET/PUT /me`, `GET/POST/PUT /notices`) and
  the existing D1 data are preserved unchanged. Class-rep publishing continues
  to work exactly as before for clients that route to it.

## Phase 6 — Admin sent history + FCM push events

Migration `api/migrations/0005_admin_history_push.sql` (additive):

- `group_notices.recipient_count` — recorded at send time, backfilled from
  `notice_deliveries` for existing sends.
- `device_tokens` — FCM registration tokens (one row per install token,
  reassigned on account switch, deleted on sign-out or an invalid-token FCM
  response).
- `push_events` — durable event rows (`group_added` / `group_notice`) with
  stable event ids and delivery status (`pending`, `sent`, `failed`,
  `no_token`, `not_configured`).

Routes (all authenticated with the caller's Supabase bearer token):

- `GET /groups/:id/history` — group admin only; returns notices sent by the
  **current admin** in that group, newest first, with title, audience,
  send-to-all flag, send time, and stored recipient count. Omits body text.
- `GET /groups/:id/history/:noticeId` — group admin and sender only; returns
  full notice detail.
- `POST /device-tokens` — upserts `{ token, platform? }` for the signed-in
  account (a token reassigns to the newest account on the same device).
- `DELETE /device-tokens?token=...` — removes the token only when owned by the
  caller.

Push behavior:

- Adding a new member inserts `group-added:<groupId>:<userId>`; duplicate
  membership requests return 409 and emit nothing.
- Sending a new notice inserts `notice:<noticeId>:<recipientId>` for every
  Worker-resolved recipient except the sender (Send-to-all delivery rows and
  history's recorded count still include all resolved members).
- Events are persisted before any FCM call and only newly inserted ids are
  dispatched. Delivery uses FCM HTTP v1 data-only high-priority messages sent
  with a service account; the payload carries identifiers only (`event_id`,
  `type`, `group_id`, optional `notice_id`) — notice text/title and group
  names are never included.
- If `FCM_SERVICE_ACCOUNT_JSON` is not configured, events are marked
  `not_configured` and API requests still succeed. `FCM_ENDPOINT` is an
  optional test-only override for the local mock FCM server in
  `api/test/groups-integration.test.mjs`.

Firebase/FCM setup for Earth, including the Worker secret and device
verification checklist, is in [`docs/FCM_SETUP.md`](../docs/FCM_SETUP.md).

## Phase 7 — Group QR invites

Migration `api/migrations/0006_group_invites.sql` (additive) adds
`group_invites` with one active `code` per `group_id` (primary key), plus a
`UNIQUE` index on `code`. Migration is applied locally and tested; remote
application is pending Earth.

Routes:

- `POST /groups/:id/invite` — group admin only; returns the active `{ code }`,
  generating one on first open (stable for subsequent opens).
- `POST /groups/:id/invite/regenerate` — group admin only; replaces the active
  code so the previous QR immediately returns `410` on preview/join.
- `POST /invites/preview` — signed-in users; body `{ code }`; returns
  `{ id, name, member, already_member }` or `410`; no-store.
- `POST /invites/join` — signed-in users with a profile; body `{ code }`;
  rechecks the active code at write time and inserts `role='member'` with
  `audience_label=NULL`; repeat joins are idempotent; no `group_added` push
  event is emitted; existing memberships/labels are untouched; no-store.
- `GET /.well-known/assetlinks.json` — public Android App Links statement for
  release package `app.noticesync` and the release signing certificate.
- `GET /join` — public invite landing page with the custom-scheme handoff.

Setup, signing/domain configuration, debug caveat, and verification checklist
are in [`docs/QR_INVITES.md`](../docs/QR_INVITES.md).

## App update check (`GET /app-version`, public)

`GET /app-version` requires no authentication and serves the explicit,
source-controlled release metadata in `api/src/release-metadata.json`:

```json
{
  "latestVersionCode": 9,
  "versionName": "0.5.0-beta.4",
  "releaseNotes": [
    "Improved notice parsing extracts deadlines and venues from the source and flags uncertain details for review.",
    "Section and Group now accept letters or numbers independently, such as Section E and Group 2.",
    "Group admins can set countdown reminders when sending a notice. Students can keep their personal reminders too."
  ],
  "releaseUrl": "https://github.com/MonkyeDLuffy/NoticeSync/releases/tag/v0.5.0-beta.4",
  "assetUrl": "https://github.com/MonkyeDLuffy/NoticeSync/releases/download/v0.5.0-beta.4/NoticeSync-0.5.0-beta.4.apk"
}
```

- `latestVersionCode` — integer `versionCode` of the newest publicly released
  signed APK.
- `versionName` — matching public `versionName`.
- `releaseNotes` — non-empty array of short "What's new" bullets.
- `releaseUrl` — official GitHub release page for that version.
- `assetUrl` — official GitHub APK asset for that version.

The Android app checks this endpoint asynchronously on app open/resume (at most
once every 6 hours) and from **Settings → Check for updates** (always runs).
It compares the installed `versionCode` with `latestVersionCode` and only offers
an update when the published metadata is newer; equal or newer installed builds
are treated as up to date (no downgrade). The update dialog's **Download update**
opens the official `assetUrl` (falling back to `releaseUrl`) so the browser
downloads the APK and Android handles the install confirmation. Checks never
block the app; offline or server failures are silent for automatic checks and
show a friendly message for manual checks.

The initial metadata points at the already public `0.5.0-beta.4` release
(versionCode 9). Unreleased builds (for example the `0.5.0-beta.5` /
versionCode 10 development build) must stay out of this file until they are
publicly released.

### Updating live metadata after a future signed APK is publicly available

1. Publish the signed APK as a regular GitHub release in
   `MonkyeDLuffy/NoticeSync` with tag `v<versionName>` and asset
   `NoticeSync-<versionName>.apk` (for example
   `NoticeSync-0.5.0-beta.5.apk`). Confirm the release and asset are publicly
   downloadable before touching the Worker metadata.
2. Edit `api/src/release-metadata.json`:
   - `latestVersionCode`: the released APK's `versionCode` (must be greater
     than the previous `latestVersionCode` to trigger update prompts).
   - `versionName`: the released `versionName`.
   - `releaseNotes`: non-empty array of user-facing "What's new" bullets.
   - `releaseUrl`: `https://github.com/MonkyeDLuffy/NoticeSync/releases/tag/v<versionName>`
   - `assetUrl`: `https://github.com/MonkyeDLuffy/NoticeSync/releases/download/v<versionName>/NoticeSync-<versionName>.apk`
3. Run the Worker integration test:
   `cd api && node test/groups-integration.test.mjs`. It asserts the endpoint
   is public, has the exact keys, matches `release-metadata.json`, and derives
   official GitHub URLs from `versionName`.
4. Deploy the updated Worker (`cd api && npx wrangler deploy`) and verify:
   `curl -sS https://noticesync.animetoonsekai.workers.dev/app-version`.
5. Never point the metadata at a draft, an unuploaded or unsigned APK, or an
   unreleased version code. Keep both URLs under
   `https://github.com/MonkyeDLuffy/NoticeSync/releases/`; the Android client
   rejects any other URL.
