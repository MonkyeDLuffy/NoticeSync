# NoticeSync — agent instructions

## Standing instruction (required on every coding task)

Before ending each future coding task, update `progress.md` with:
1. **Changes made** — files touched and what changed.
2. **Checks run** — builds, device verification, API smoke tests, or anything else you ran (and the result).
3. **The next step** — the exact task to resume next.

Mark anything you cannot verify as `unverified`. Do not delete or rewrite existing sections of `progress.md`; append or update in place.

## Repository layout

- `api/` — Cloudflare Worker (`src/index.ts`) + D1 migrations (`migrations/`). Auth: Supabase ES256 JWT verified against public JWKS. Routes: `/health`, `GET/PUT /me`, `GET/GET/:id/POST/PUT /notices`.
- `android/` — native Kotlin + Jetpack Compose app. Default screen is the personal inbox (`PersonalInboxScreen`); shared class-rep feed/rep publishing/PDF import exist in code but are not routed from the default flow. Local Room DB `noticesync-inbox.db` (`personal_notices`), scoped by Supabase Auth `sub`.

## Current product direction (Phase 4)

Private personal inbox for students: import PDF / paste text / create notice; title/audience/deadline extracted on device; `For you` / `Not yours` / `Needs review` badges vs. the saved class profile; manual create/edit/delete with Undo; everything local-only (Room), nothing sent to `POST /notices`.

See `progress.md` for completed work, pending tasks, blockers, and the exact next step.
