# NoticeSync API

Cloudflare Worker providing authentication and profile endpoints for the
NoticeSync Android app.

## Endpoints

- `GET /health` — `{"status":"ok","service":"noticesync"}` (Phase 0, preserved)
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
- `POST /notices` — publish a notice (class rep only; rejects outside assigned class, 403).
- `PUT /notices/:id` — edit a notice (class rep only; deadline correction updates the existing notice ID).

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
