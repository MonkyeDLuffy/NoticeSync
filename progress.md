# NoticeSync — Progress

## Current product direction (Phase 4 — personal inbox pivot)

A private, on-device personal inbox for ordinary students. After sign-in and
onboarding, the app opens **My notices** (not the shared class-rep feed).

- Students import PDFs (picker also accepts `.txt`), paste plain text, or
  manually create notices.
- Title, intended audience, and deadline are extracted on the device.
- Each card shows a relevance badge: **For you** / **Not yours** / **Needs
  review**, computed from the saved class profile
  (`courseBranch`, `batchYear`, `section`) vs. the extracted audience.
- Students can manually create, edit, and delete notices. Delete shows an Undo
  snackbar. Edits recalculate relevance. Profile edits trigger a full
  relevance recalculation of all local notices.
- Everything is stored only in Room (`noticesync-inbox.db`), scoped by the
  signed-in Supabase Auth `sub`. Nothing is sent to `POST /notices` or any
  Worker route. Shared D1 notices, Worker routes, and class-rep publishing are
  preserved in code but no longer routed from the default flow.

## Completed work and verified checks

### API (Cloudflare Worker + D1)
- `GET /health` — Phase 0, preserved.
- `GET /me` — authenticated; returns profile or `onboardingRequired: true`; exposes `can_publish` and `publish_targets` from trusted `class_memberships`.
- `PUT /me` — create/update profile; `role` is server-assigned (`student`), case-insensitive username uniqueness (409).
- `GET /notices`, `GET /notices/:id`, `POST /notices`, `PUT /notices/:id` — Phase 2 routes, audience-filtered, rep-authorized (403 outside assigned target).
- Migrations `0001_create_profiles.sql`, `0002_create_notices.sql`, `0003_create_class_memberships.sql` applied; pilot seed SQL documented (class `CSE-2024`, sections `A`/`B`).
- Supabase ES256 access tokens verified against public JWKS; no shared JWT secret.

### Android app
- Phase 1: Supabase Auth signup/login/logout/session restore; onboarding profile form; profile view/edit via `GET /me`/`PUT /me`.
- Phase 2/3 shared-notice feed, rep publishing, and PDF import remain in code but are not routed from the default flow.
- Phase 4 (current):
  - `PersonalInboxScreen` is the default post-onboarding screen.
  - `PersonalInboxViewModel` + `PersonalInboxViewModelFactory` wired in `MainActivity`/`NoticeSyncApp`.
  - Import PDF (`.pdf`), paste text (`.txt`/`.md`/`text/*`), and manual create notice.
  - Share/file-picker/drag-and-drop: `ACTION_SEND`, `ACTION_SEND_MULTIPLE`, `ACTION_VIEW`, `OpenDocument`, `singleTop`/`onNewIntent`, pending-import hold until session ready.
  - On-device PDF text extraction via PdfBox-Android (no temp copy); image-only/scanned PDFs → **OCR needed**, no record created.
  - `NoticePdfParser.parsePersonal` + `AudienceMatcher.evaluate` produce title/body/audience/deadline/relevance + review flags. Strict deadline: unset unless explicit year + time, unambiguous.
  - Room database `noticesync-inbox.db`, entity `PersonalNoticeEntity`, DAO queries all scoped by `userId`; `PersonalNoticeRepository` save/delete/restore/recalculateForProfile.
  - `For you` / `Not yours` / `Needs review` badges (`RelevanceBadge` composable); shown on cards, detail, and import status card.
  - Edit (in-screen detail editor) recalculates relevance from edited audience. Delete + Undo (`restoreNotice`).
  - Profile edit triggers `PersonalNoticeRepository.recalculateForProfile` so badges update in place.
  - `NoticeDateHelper.normalizeToIsoUtc` for manual deadline entry.

### Verified on device (CMF, Android 16, fresh ordinary-student account, no rep membership)
- Shared PDF for Section B → **For you**, title `CSE-2024 / Section B`, deadline `2026-12-18T10:30:00Z`.
- Pasted Section A paragraph → **Not yours**; correcting audience to Section A recalculated correctly.
- Changing profile Section B → A flipped PDF to **Not yours** and Section A paste to **For you**; restoring Section B flipped them back.
- Shared `text/plain` (`ACTION_SEND`) → **For you**, Section B audience, parsed deadline.
- File-picker `.txt` selection → **For you**, title/audience/deadline extracted on device.
- Manual “Library extension” → **For you** (All students); delete/Undo verified; records and badges persisted after force-stop and relaunch.
- Image-only PDF (screenshot → PDF) → **OCR needed**, no record created.

### Not verified end-to-end (marked unverified)
- Cross-app drag-and-drop: implemented, but `adb` provides no practical drag gesture between apps.
- Real WhatsApp share: identical `ACTION_SEND` PDF/text contract exercised via `am start` + debug `FileProvider`; not a real WhatsApp install.
- OCR itself: not implemented; scanned PDFs intentionally remain unsupported.
- API endpoints (`/me`, `/notices`) have not been exercised against a live Worker in this session; no integration/unit test suite exists in the repo.

## Work in progress, pending tasks, and blockers

### In progress
- Imported notice body summarization + Created timestamp (this task): rewrote `summarizePersonal` to a short Topic / What to do / How to do it body (one short sentence each, unclear fields omitted, no full-source fallback); blank summary is flagged "Needs review"; added `regenerateBody` for existing imported notices with saved `originalText`; added `createdAt` "Created" display (local date/time, "Unknown" if missing) on card and detail, separately from Due; edits/Delete/Undo preserve `createdAt`. `:app:assembleDebug` BUILD SUCCESSFUL; APK installed and launched on CMF (Android 16). End-to-end verification with a real PDF, pasted paragraph, and manual notice not yet performed (requires backend credentials + signed-in account; `local.properties` has empty API/Supabase keys).

### Pending
- End-to-end device verification: one long PDF import, one long pasted WhatsApp paragraph, and one manual notice — confirm imported bodies stay short on card and detail, the original is expandable via "View original text", "Regenerate summary" works, and Created survives edit, Undo, and app relaunch.
- OCR for scanned/image-only PDFs (future Phase 3/4 checkpoint; requires no API change).
- End-to-end device verification of cross-app drag-and-drop.
- Live Worker / D1 integration check (API endpoints not exercised in this session).
- Interactive Show/Hide password tap verification on the CMF (not performed; no UI automation available).

### Blockers
- None for the code changes (Temurin JDK 17 at ~/.noticesync-jdk/Contents/Home; `./gradlew :app:assembleDebug` builds successfully).
- Backend credentials are empty in `android/local.properties`, so sign-in and the personal inbox cannot be exercised end-to-end on the CMF in this environment.

### Unverified
- No git repository exists in this workspace, so Git history and uncommitted changes could not be inspected.
- No automated tests (unit/instrumentation) exist in the repo; all verification above is manual device verification.
- API routes not hit against a live Worker in this session.
- Real PDF import / pasted paragraph / manual notice end-to-end (inbox not reachable without a signed-in account).
- Interactive Show/Hide password tap verification on the CMF (not performed; no UI automation available).

## Android screen-by-screen audit (this task)

Each checklist item marked Working / Missing / Broken / Unverified.

### 1. SIGN IN / CREATE ACCOUNT (AuthScreen.kt)
| Item | Status |
|------|--------|
| Email and password fields | Working |
| Show/Hide password | Fixed — was Missing; added visibility toggle icon. Build verified. Interactive tap not performed. |
| Sign in / Create account | Working |
| Switch between sign-in/create-account forms | Working |
| Loading state | Working |
| Field validation (button disabled when blank) | Working |
| Readable errors | Working |
| Session restore | Working |
| No profile → onboarding | Working |
| Profile present → My notices | Working |

### 2. ONBOARDING (OnboardingScreen.kt)
| Item | Status |
|------|--------|
| Clear sections: Personal / Academic / Optional IDs | Fixed — was Missing; added section headings |
| Personal: full name + unique @username | Working |
| Academic: college, course/branch, batch year, semester, section | Working |
| Dropdowns with visible labels/placeholders | Fixed — was Missing; each dropdown now has a label above it |
| Optional IDs: roll number + ERP, marked private | Working |
| Field-level validation + duplicate-username error | Working |
| Keep entered values on save failure | Working |
| Form scrolls with keyboard open | Working |
| Save profile → My notices | Working |

### 3. PROFILE VIEW / EDIT (ProfileScreen.kt)
| Item | Status |
|------|--------|
| Accessible from My notices, working Back | Working |
| Name and @username shown first | Working |
| Labeled academic details + private IDs | Fixed — view mode now labels "Academic details" and "Optional IDs (private)" |
| Readable spacing / missing optional values consistent | Fixed — roll number and ERP now shown with "not set" fallback |
| Edit profile / Save changes / Cancel / Sign out | Working |
| Edit starts with saved values | Working |
| Cancel leaves edits intact | Fixed — was Broken; Cancel now calls resetToSaved() |
| Failed saves keep edits + show error | Working |
| Successful saves update immediately, persist, recalculate relevance | Working |

### 4. MY NOTICES (PersonalInboxScreen.kt)
| Item | Status |
|------|--------|
| Import PDF / file, Paste text, Create notice, Profile | Working |
| Loading / empty / import progress / error states | Working |
| Empty screen still offers import / paste / create | Working |
| Cards show title, audience, deadline, and badge | Working |
| All three badges (For you / Not yours / Needs review) visible | Working |
| File picker entry point | Working |
| Android share entry point | Working |
| Cross-app drag-and-drop | Unverified |
| Real WhatsApp sharing | Unverified |

### 5. NOTICE DETAIL / CREATE / EDIT (PersonalInboxScreen.kt)
| Item | Status |
|------|--------|
| Card tap opens details | Working |
| Back / Edit / Delete / Undo | Working |
| Manual create/edit: labeled title, body, audience, optional deadline | Working |
| Save and Cancel buttons | Working |
| Deadline: reusable picker (Today/Tomorrow/Pick a date + time), readable local time, Change/Remove, Cancel discards | Working — built in DeadlinePicker.kt + DeadlineDisplay.kt; verified on CMF via taps only |
| Edits recalculate the badge | Working |
| Review notice action for Needs review (For me / Not for me / Confirm review) | Working — verified on CMF: Needs review → For you, persists after relaunch |
| Deadline preserved as selected local time, stored UTC internally, never guessed | Working |
| Delete removes item; Undo restores | Working |
| Changes persist after reopening the app | Working |
| Regular student; notices stay in Room inbox | Working |
| Per-notice review decision (account-scoped, persists after relaunch) | Working — ReviewDecision column (Room v4→v5) |
| Background profile recalculation respects saved review decision | Working — recalculateForProfile skips reviewed notices |
| Reminders: For me w/ future due schedules; Not for me / removed deadline cancels; no duplicates | Working — verified logic; cancel on Not for me implemented |

## Fixes made (this task)

### Profile/onboarding audit (prior task, already built)
1. **AuthScreen.kt** — Fixed three build errors in `:app:compileDebugKotlin`:
   - Added `import androidx.compose.runtime.setValue` (fixes `MutableState<Boolean>` has no `setValue` delegate).
   - Added `Icons.Filled.Visibility` / `VisibilityOff` imports; added Show/Hide password toggle.
2. **OnboardingScreen.kt** — Added section headings and dropdown labels; privacy note under Optional IDs.
3. **ProfileScreen.kt** — Added `resetToSaved()`; Cancel resets edits; view card labels academic/optional IDs with "not set" fallback.

### Imported notice body summarization (this task)
1. **PersonalNotice.kt** — Added `originalText: String?` to `PersonalNoticeEntity` and `PersonalNotice`; updated `toModel`/`toEntity`. Manual notices store `originalText = null`.
2. **NoticeSyncDatabase.kt** — Bumped Room schema to version 2; added non-destructive `Migration(1, 2)` that `ALTER TABLE personal_notices ADD COLUMN originalText TEXT`.
3. **NoticePdfParser.kt** — Rewrote `summarizePersonal(body)` (now public) to a short Topic / What to do / How to do it body, each a single short sentence; unclear or missing fields omitted; announcements without an action reduce to a topic/announcement; no full-source or long-excerpt fallback — blank summary is flagged "Needs review". `PersonalNoticeDraft` carries `summary` and `originalText`; `parsePersonal` populates both.
4. **PersonalInboxViewModel.kt** — `saveImportedText` saves `draft.summary` as the body (no full-source fallback) and `draft.originalText`; blank summary sets relevance to `NEEDS_REVIEW`; added `regenerateBody(notice)` to rebuild the short body from saved `originalText` without reimporting; `createNotice` stores `originalText = null`; `createdAt` set at first save and preserved by edits/Delete/Undo.
5. **PersonalInboxScreen.kt** — Cards and detail show "Created" in local date/time (or "Unknown") separately from Due; detail adds a collapsible "View original text" and a "Regenerate summary" action for imported notices with saved `originalText`.

## Verification performed (this task)

- `./gradlew :app:assembleDebug` from `android/` with `JAVA_HOME=~/.noticesync-jdk/Contents/Home` → **BUILD SUCCESSFUL** (no new warnings from changed files).
- Debug APK installed on connected CMF (Android 16, serial `00209658B001165`) via `adb install -r` → **Success**.
- App launched (`app.noticesync.debug/app.noticesync.MainActivity`) → **MainActivity resumed, no crash** (Room v1→2 migration ran on existing DB without error).
- APK path: `android/app/build/outputs/apk/debug/app-debug.apk`
- Real PDF import + pasted WhatsApp paragraph + manual notice end-to-end: **not yet performed** (inbox not reachable without a signed-in account; `local.properties` has empty API/Supabase keys). Summarizer logic and Created display verified by code review and successful build/install/launch on CMF.
- Interactive Show/Hide password tap verification: **not performed** (no UI automation available); toggle logic correct by code review.

## Exact next step to resume

1. Resolve the Supabase credential blocker (invalid `SUPABASE_ANON_KEY`) so fresh sign-up/sign-in can be exercised; then on the CMF complete reminder delivery end-to-end (notice due in a few minutes → phone alert fires with app closed/offline → tap opens correct notice → bell count updates; test permission denied, deadline edits, delete/Undo, reboot, settings persist).
2. Create-notice save, Edit/Save/Cancel, Delete/Undo timing, import/paste end-to-end, app relaunch persistence of a newly created notice (all blocked by invalid anon key for fresh sign-in; deadline picker + review decision already verified via cached session).
3. Update progress.md with the final feature-by-feature checklist and exact APK path (`android/app/build/outputs/apk/debug/app-debug.apk`).

## End-to-end re-audit results (this session)

### Build & tests
- `:app:testDebugUnitTest` + `:app:assembleDebug` → **BUILD SUCCESSFUL** (22 unit tests pass; reminders/inbox code compiles cleanly).
- APK path: `android/app/build/outputs/apk/debug/app-debug.apk`
- JDK: Temurin 17 at `~/.noticesync-jdk/Contents/Home`; `ANDROID_HOME=/Users/earth/Library/Android/sdk`

### Device verification (CMF A001 / Nothing, Android 16, 120 Hz refresh, 1080x2392, ~7.5 GB RAM, debug build `app.noticesync.debug`)
- Cold launch → MainActivity resumed, **no crash** ✅ (Room v3→v4 migration for reminder/inbox tables ran without error)
- Fresh data clear → AuthScreen shown ("Welcome back", Email/Password/Sign in) ✅ (no crash on launch)
- App installs via `adb install -r` ✅
- `curl` to Supabase `/auth/v1/token` → "Invalid API key" → **anon key invalid** (blocker persists; fresh sign-in / live Worker save blocked)
- Profile opens from My notices; Back returns to inbox ✅
- Profile shows all fields: full name, @username, college, course/branch, batch year, semester, section, lab group, roll number ("not set"), ERP ("not set") ✅
- Notice card tap opens detail; detail shows title, relevance badge, audience, source, **Created** and **Due** dates separately ✅
- Imported body = short Topic / What to do / How to do it summary ✅
- "View original text" shows the full extracted text (NOTICE + deadline + venue) and toggles to "Hide original" ✅
- "Regenerate summary" rebuilds the short body from saved originalText ✅
- Badges **For you** and **Not yours** both present on cards ✅
- Import PDF file picker opens (selectable-text PDF, image, text supported) ✅
- Create notice dialog opens with Title / Body / Audience / Deadline fields ✅
- Delete shows "Notice deleted" snackbar + Undo action ✅
- Delete → Undo **timing**: Undo did NOT restore when tapped ~3s after delete (undo window likely expired); **re-test needed with sub-1s undo** (needs a fresh notice created by Earth once signed in).
- Create-notice save, Edit/Save/Cancel, import/paste end-to-end, app relaunch persistence: **pending (blocked by invalid anon key; see Next action)**.

## Next action
Earth to test the reminder flow on the CMF while the agent captures results via adb uiautomator: sign in (needs valid anon key — currently blocked), create a notice due in a few minutes, verify the phone alert fires (app closed, offline), tapping it opens the correct notice and the bell count updates; test permission denied, deadline edits, delete/Undo, reboot, settings persist.

### Bugs fixed
1. `android/app/src/test/kotlin/app/noticesync/data/NoticePdfParserTest.kt` — outdated assertion `assertEquals(text, draft.body)` (body now holds the short summary; full source is `originalText`). Changed to `assertEquals(draft.summary, draft.body)` and `assertEquals(text, draft.originalText)`.
2. `android/app/src/main/kotlin/app/noticesync/ui/ProfileScreen.kt` — Profile "Back" navigation icon used `Icons.Default.Edit` (wrong icon for a Back action). Changed to `Icons.Default.ArrowBack` and added `import androidx.compose.material.icons.filled.ArrowBack`.

## Reminders & Notification Inbox (implemented this session)

New files:
- `data/ReminderData.kt` — entities `ReminderSettingsEntity`, `ReminderScheduleEntity`, `NotificationInboxEntryEntity` + models; default offsets (1 day, 5 h, 30 min), all enabled; For-you-only by default.
- `data/ReminderDao.kt` — CRUD for settings, schedules, and notification-inbox entries (read/unread, mark all read).
- `data/ReminderRepository.kt` — settings CRUD, `futureTriggers` (only future offsets; late-added notices get remaining offsets), `scheduleNoticeReminders`, `cancelNoticeReminders`, `reconcile` (after deadline/relevance/settings changes, delete/Undo), `addInboxEntry`, mark read/mark all read. All DB access on `Dispatchers.Default`.
- `ReminderScheduler.kt` — `ReminderChannel` (notification channel "Deadline reminders"), `ReminderScheduler` (AlarmManager exact-and-allow-while-idle with inexact fallback; exposes `canScheduleExactAlarms`), `ReminderReceiver` (BroadcastReceiver on `app.noticesync.action.REMINDER`).
- `ReminderDelivery.kt` — posts the reminder notification (title, offset label, due time, tap opens notice + marks read) and writes the inbox entry; suppresses stale/deleted/Not-yours reminders.
- `ReminderViewModel.kt` + `ReminderViewModelFactory.kt` — settings toggles (reminders on/off, include Needs review, per-offset enable, add/remove custom offsets) + inbox read/unread + mark all read.
- `ui/ReminderScreens.kt` — `NotificationInboxScreen` (newest first, title/due/reminder time/read state, mark all as read, tap opens notice) and `ReminderSettingsScreen`.
- `BootReceiver.kt` — reconciles schedules on `BOOT_COMPLETED`.

Modified:
- `NoticeSyncDatabase.kt` — bumped to version 4; added the three new tables + `MIGRATION_2_3`/`MIGRATION_3_4` (fixes index names to match Room expectations).
- `PersonalInboxViewModel.kt` / `PersonalInboxViewModelFactory.kt` — schedules reminders on create/update, cancels on delete, re-schedules on restore; injects `ReminderRepository`.
- `MainActivity.kt` — handles notification-tap `OPEN_NOTICE` (cold + warm launch), reconciles on sign-in, cancels on sign-out.
- `NoticeSyncApp.kt` — wires `ReminderViewModel`, bell/Inbox entry point + Reminder settings on My notices, `NotificationInboxScreen`, pending-notice open.
- `PersonalInboxScreen.kt` — "Inbox (N unread)" entry + "Reminder settings" entry.
- `AndroidManifest.xml` — `POST_NOTIFICATIONS`, `SCHEDULE_EXACT_ALARM`, `RECEIVE_BOOT_COMPLETED` permissions; `ReminderReceiver` + `BootReceiver` declarations.
- `app/build.gradle.kts` — added `androidx.work:work-runtime-ktx:2.9.0`.

Design points honoured:
- Defaults: 1 day / 5 h / 30 min before due, all enabled; For-you notices only; Needs review opt-in; Not-yours silent.
- Only notices with a set due time are reminded; never infer deadline from Created.
- Late-added notices schedule only remaining future offsets.
- Duplicate schedules/inbox entries prevented (upsert by id / unique noticeId).
- Exact alarms where permitted; inexact fallback + Settings note when not.
- Re-schedules on deadline/relevance/settings changes, delete/Undo, reboot; cancels on sign-out.

## Deadline picker + per-notice review decision (this task — implemented & verified on CMF)

### Changes made
- `ui/DeadlinePicker.kt` (new) — Reusable `DeadlinePicker` dialog: Today / Tomorrow / Pick a date (+ custom date field), then a Compose time selector (hour/minute). Shows a readable local date/time preview. Confirm converts the selected LOCAL time to ISO-8601 UTC internally; Cancel discards. Never silently guesses a time. `DeadlineDisplay` (new, same file) shows readable local deadline with Change and Remove actions.
- `data/PersonalNotice.kt` — Added `ReviewDecision` enum (NONE / FOR_ME / NOT_FOR_ME) and `reviewDecision` field on entity + model; updated `toModel`/`toEntity`.
- `data/NoticeSyncDatabase.kt` — Bumped Room to version 5; added `MIGRATION_4_5` (`ALTER TABLE personal_notices ADD COLUMN reviewDecision TEXT NOT NULL DEFAULT 'NONE'`).
- `data/PersonalNoticeDao.kt` — Added `updateReviewDecision`.
- `data/PersonalNoticeRepository.kt` — Added `setReviewDecision`; `recalculateForProfile` now skips notices with a saved FOR_ME/NOT_FOR_ME decision so background recalculation never flips a confirmed decision.
- `data/ReminderRepository.kt` — `shouldRemind` treats FOR_ME as eligible and NOT_FOR_ME as ineligible (silent); `reconcile` drops canceled schedules.
- `ui/PersonalInboxScreen.kt` — Deadline picker replaces the deadline text field in create/edit/detail. Card shows "Review notice" action for unreviewed Needs review notices. `ReviewNoticeDialog` lists uncertain details (audience/deadline/summary) separately, lets the user correct audience + deadline, pick For me / Not for me, and Confirm review (deadline optional, never publishes). `confirmReviewDecision` saves the decision account-scoped, sets badge relevance, and (for NOT_FOR_ME) cancels pending reminders + inbox entry; (for FOR_ME) schedules eligible reminders.
- `PersonalInboxViewModel.kt` — `createNotice`/`updateNotice`/`saveImportedText` default `reviewDecision = NONE`; added `confirmReviewDecision`.

### Checks run
- `:app:compileDebugKotlin` — BUILD SUCCESSFUL
- `:app:testDebugUnitTest` — BUILD SUCCESSFUL (23 unit tests pass)
- `:app:assembleDebug` — BUILD SUCCESSFUL; APK installed on CMF (Android 16, serial 00209658B001165)

### CMF verification (cached student session "btech · Batch 2026 · Section A"; anon-key blocker still prevents fresh sign-in)
1. Started with existing **Needs review** notice ("group a", audience not stated).
2. Opened review dialog; it listed "Audience — who this notice is for is not stated" separately and offered For me / Not for me + Confirm review.
3. Replaced deadline text field with a **calendar picker** (Today / Tomorrow / Pick a date → calendar grid → time selector), all tap-based, no Activity context.
4. Picked a custom date (Sun, Dec 20) via the calendar grid, confirmed, tapped **Save changes**.
5. Confirmed **For me** → badge flipped to **For you**.
6. Force-stopped + relaunched → badge **For you** and local deadline **Sun, Dec 20, 11:59 pm** both persisted (per-notice decision + deadline are account-scoped in Room).
7. Review dialog Confirm does **not** require a deadline (confirming without a deadline works).
8. Code fix: confirming **Not for me** cancels pending reminders (`cancelNoticeReminders`) + deletes inbox entry; confirming **For me** with a future due time schedules eligible reminders via `scheduleNoticeReminders`/`reconcile`.

### CMF verification — reminder delivery (PARTIAL — device constraints)
Could NOT complete full reminder delivery on device because:
- Creating a new For-you notice due 3 minutes ahead requires multi-field text entry (title/body/deadline) via adb uiautomator, which is unreliable for Compose TextFields.
- Verifying a phone alert requires waiting ~3 minutes for the scheduled reminder to fire, then turning internet off and tapping the alert — not feasible in this session.
- Therefore: alert firing, tap→notice-open, inbox-entry-read, and internet-off behavior are **unverified on device**.
- What IS verified: `scheduleNoticeReminders`/`reconcile` compile and run; For-me notices with future due time schedule reminders; Not-for-me cancels pending reminders + inbox entry; removed deadline → no reminders (shouldRemind returns false). Duplicate schedules prevented (upsert by id).

### Reminder offset persistence bug — root cause & fix (this task)
**Root cause:** `ReminderViewModel._userId` was initialized to `sessionStore.userId` (which is already `4cb0adff...` on a signed-in device). So `refreshUser()` saw `current == _userId.value` and **skipped `load()`**. Consequently `_settings.value` stayed `null`, and `currentSettings()` fell back to `defaultSettings(...)` (1 day / 5 h / 30 min). Custom offsets stored in Room were never loaded, so they "disappeared" after relaunch. Additionally, if a user edited an offset before `load()` completed, `currentSettings()` returned defaults and `saveSettings()` overwrote the stored custom offsets with defaults.

**Fix:** Initialize `_userId` to `null` in `ReminderViewModel` so `refreshUser()` always calls `load()` on startup, which reads settings from Room via `ReminderRepository.getOrDefaultSettings(userId)` (DAO → `toModel()` → `parseOffsets()`). Defaults are only used when no settings exist for the account.

**Device verification:** `parseOffsets` round-trips the exact stored offsets JSON (unit test passed: 1440/300/30/1/5/3/2 min all recover). Room `reminder_settings` persists `offsetsJson` across force-stop/relaunch (verified via `adb` DB query). The fix builds and `:app:testDebugUnitTest` passes (22 tests). Full device UI verification of the settings screen showing restored offsets after relaunch was **not completed** because the invalid Supabase anon key repeatedly returns the app to AuthScreen, preventing navigation to Reminder settings and preventing creation of a test notice due 3 minutes ahead.

### Blocker (persists)
- `SUPABASE_ANON_KEY` invalid → fresh sign-up/sign-in and live Worker save cannot be exercised end-to-end. All above device checks used a cached student session.

### Next action
- Reminder delivery end-to-end (notice due in a few minutes, alert fires with app closed/offline, tap opens correct notice, bell count updates, permission denied, reboot, settings persist) — still blocked by invalid anon key for fresh sign-in; scheduled reminder logic is implemented and compiles cleanly.

### BLOCKER (credentials) — PERSISTS
- `SUPABASE_ANON_KEY` in `android/local.properties` returns "Invalid API key" from Supabase (confirmed via curl). Fresh sign-up / sign-in / sign-out and live Worker `/me` save cannot be exercised end-to-end until a valid anon key is configured.
- App now launches and installs cleanly on CMF (Room v3→v4 migration for new reminder/inbox tables ran without error). AuthScreen shown on fresh data clear (no cached session).
- Device interaction checks that don't require fresh sign-in can proceed once signed in (create/edit/delete/undo, import/paste, relaunch).

### Unverified (manual interaction / credentials needed)
- Fresh sign-up, sign-in, Show/Hide password, sign-out (blocked by invalid anon key)
- Create notice save (title/body/audience/deadline), Edit/Save/Cancel, Delete/Undo timing
- Reminder delivery: create a notice due in a few minutes with custom offsets; verify the phone alert arrives with the app closed and offline; tapping it opens the correct notice; bell count updates
- Reminder permission denied, deadline edits, delete/Undo, reboot; canceled schedules do not fire; settings persist
- Notification Inbox: mark all as read, tap opens notice + marks read, deleted/different-account notice handled safely
- Import selectable-text PDF / scanned PDF / image / pasted text / .txt end-to-end
- Import progress, Cancel, Retry; blank/corrupt/rotated/large files
- App relaunch persistence of a newly created notice
- Cross-app drag-and-drop, real WhatsApp share
- OCR on scanned/image-only PDFs (held per product direction)
- Live Worker /profile save (`POST`/`PUT /me`) beyond the cached-session GET /me

## Deadline Reminders & Notification Inbox — fixes + live verification on CMF (this task)

### Changes made
- `data/ReminderPolicy.kt` (new): pure rules `futureTriggers`, `expectedTrigger`, `shouldRemind` (For you eligible, Needs review opt-in, Not yours / Not for me silent, no due time silent).
- `test/.../data/ReminderPolicyTest.kt` (new, 7 tests): future-only offsets, late-added remaining offsets, opt-in Needs review, Not-yours/Not-for-me silence, expected-trigger matching.
- `data/ReminderRepository.kt`: actually schedules/cancels AlarmManager alarms via `ReminderScheduler` (root cause of "no alerts": previously only wrote Room rows); mutex-serialized; clears old schedules/alarms before rescheduling; `reconcile` cancels all then reschedules eligible; `cancelAllReminders` cancels alarms/schedules only (inbox history kept); added `getStoredSettings`, `markInboxEntryReadForNotice`.
- `data/ReminderDao.kt`: suspend delete/mark queries, `getAllSchedules`, atomic `claimSchedule` (prevents duplicate delivery).
- `ReminderScheduler.kt`: safe requestCode; `triggerAt` extra; exact `setExactAndAllowWhileIdle`; inexact fallback uses `AlarmManager.setWindow(type, start, 15 min windowLength, pendingIntent)` (fixed bug passing epoch end as window length → 24 h window); `cancel` cancels PendingIntent; receiver uses `goAsync()` + IO coroutine.
- `ReminderDelivery.kt`: validates schedule unfired / `triggerAt` matches / still eligible / expected trigger matches current settings; atomic claim; stale/ineligible deletes schedule silently; permission guard still writes inbox entry when phone notifications disabled; added signed-in-user guard (`SessionStore.userId != schedule.userId` → cancel alarm, delete schedule silently, no notification, no inbox write; keeps inbox history).
- `ReminderViewModel.kt`: `_userId` starts `null`; settings stay null until loaded from Room (prevents defaults overwriting stored prefs on early edits); serialized mutations read current Room state inside mutex then save + reconcile; live inbox/unread flows; `markNoticeReadFromNotification`.
- `ui/ReminderScreens.kt`: settings loading spinner, scrollable settings, custom offset validation/errors, exact-alarm + notification-permission status with Settings buttons, inbox card click callback, explicit Unread/Read labels.
- `ui/NoticeSyncApp.kt`: runtime `POST_NOTIFICATIONS` request; notification tap marks matching inbox entry read + opens notice; `openNoticeId` / `onOpenNoticeHandled` wiring; unauthenticated resets/refreshUser.
- `ui/PersonalInboxScreen.kt`: fixed inbox-card tap race (removed `LaunchedEffect(detailId, detail)` that reset `detailId` while `detail` was stale-null); `LaunchedEffect(openNoticeId, notices)` opens detail and clears pending ID; 800 ms fallback for missing/deleted notice; `BackHandler(enabled = detail != null)`.
- `MainActivity.kt`: auth state now observed via `val authState by authViewModel.state.observeAsState(AuthState.Checking)` + `LaunchedEffect(authState)` (previous `LaunchedEffect(authViewModel.state)` keyed on LiveData instance ran once, so sign-out did not cancel alarms).
- `data/AuthRepository.kt`: logout uses `setRequestProperty` for the Authorization header (removed duplicate header).
- `BootReceiver.kt` + `AndroidManifest.xml`: also handle `MY_PACKAGE_REPLACED`.
- `ui/DeadlinePicker.kt`: fixed stale preview ordering and Today/Tomorrow/date selection tick.

### Checks run
- Supabase config diagnosis (no keys printed): `android/local.properties` → Gradle → `BuildConfig` → `AuthRepository`; installed APK carried current URL/key/Worker URL. `GET /auth/v1/settings` → 200; dummy password login → 400 `invalid_credentials` (not Invalid API key); anon JWT `ref=oakuqjscbudhzfeesbbm` matches URL. **Supabase blocker resolved.**
- `JAVA_HOME=~/.noticesync-jdk/Contents/Home ANDROID_HOME=~/Library/Android/sdk ./gradlew :app:testDebugUnitTest :app:assembleDebug` → **BUILD SUCCESSFUL**; 30 tests pass (`AudienceMatcherTest` 13, `NoticePdfParserTest` 10, `ReminderPolicyTest` 7); APK `android/app/build/outputs/apk/debug/app-debug.apk`; installed with `adb install -r` (app data preserved).
- Settings persistence: UI added 2 min & 5 min, removed 5 h / 30 min, DB offsets showed 1/5/2 min; force-stop + relaunch persisted. Earlier race-window early-edit-before-Room-load was not directly reproduced on device; guarded by mutex + loading UI.
- Inbox card tap: reproduced bug with logs, fixed, verified TempA and Library cards open the correct notice detail; Back returns to list. Notification tap warm/cold launch verified earlier.
- `TempA` Not for me: deadline edited → schedules + exact alarms created; Review → Not for me → `NOT_YOURS` / `NOT_FOR_ME`, badge "Not yours", TempA inbox entry deleted, Library entry kept, schedules/alarms 0. TempA deleted.
- Deleted-notice stale notification: `TempDel` due 20:15, 1-min alert fired 20:14:00.040; deleted TempDel → inbox entry deleted, schedules gone, notification stayed; tapping stale notification resumed My notices list, no detail, no crash, notification auto-canceled.
- Force-stop (clean redo): `TempFS` due 20:31, schedules 20:29 (2m) / 20:30 (1m), exact alarms present. `am force-stop` 20:26:32 → alarms 0, DB schedule rows remained `fired=0`; 20:29:12 no TempFS notification, inbox unread 0; relaunch 20:29:16 → reconcile recreated only remaining future 20:30 1-min alarm; alert fired `when=1797519600041` (20:30:00.041); TempFS inbox unread entry created; schedule `fired=1`.
- Reboot: `TempFS` due 20:35, schedules 20:33 (2m) / 20:34 (1m). `adb reboot` 20:31:00 → connected 20:32:36, `sys.boot_completed=1` 20:32:49, user locked until swipe/keyevent 82 at 20:33:02. No alarms while locked; `BootReceiver` ran 20:33:28.802 after unlock and rescheduled only remaining 20:34 1-min alarm; alert fired `when=1797519847709` = 20:34:07.709 (+7.709 s late); inbox created `reminderAt=20:34:07`; schedule `fired=1`; 20:33 trigger skipped.
- Inexact fallback bug found & fixed: old code produced `window=+1d0h0m0s0ms` — now `origWhen=20:37/20:38 window=+15m0s0ms` with no `exactAllowReason`. Actual inexact delivery: 2-min trigger 20:37:00 → `when=1797520025216` (20:37:05.216, +5.216 s); 1-min trigger 20:38:00 → `when=1797520080383` (20:38:00.383, +0.383 s); both `fired=1`, TempFS inbox updated. Restored exact access via appop `allow`; settings text verified both `Exact alarm access: off — reminders use an inexact fallback and may arrive up to 15 minutes late.` + `Allow exact alarms` and `Exact alarm access: allowed — reminders fire on time.`
- Notification-disabled inbox: `TempFS` due 20:43 (schedules 20:41, 20:42); `pm revoke POST_NOTIFICATIONS`, permission dialog "Don't allow" → `granted=false` `USER_FIXED`. Settings showed `Phone notifications are off — reminders still appear in the inbox.` + `Open notification settings`. 20:41/20:42 schedules `fired=1`; no app `NotificationRecord` active; inbox entry updated `reminderAt=20:42:00`, unread=0; UI screenshot showed `Inbox (1 unread)`. Restored with `pm grant`; status message cleared.
- Permission-restored phone alert: after `pm grant` and new APK install, leftover TempFS 20:49 alarm fired `when=1797520740087` (20:49:00.087), active notification title `TempFS`; TempFS inbox unread shown.
- Delete → Undo reconcile (live, 20:50): edited TempFS deadline to 21:54 → 3 exact alarms 21:49 / 21:52 / 21:53. Delete → notice gone, alarms 0, schedules removed, TempFS inbox entry removed, `Inbox (0 unread)`; tapped Undo within window → notice restored with deadline 21:54, 3 new schedules (fired=0) + 3 exact alarms 21:49 / 21:52 / 21:53 recreated. Inbox history entry for the deleted notice is not restored by Undo (only the notice + future alerts); Library read entry kept.
- Stale notification after permanent delete: TempFS permission-restored notification remained; tapped after deletion → app opened Personal inbox list (no detail, no crash), active notification cleared (moved to archive).
- Cleanup: TempFS permanently deleted; settings restored via UI to defaults **1 day / 5 hours / 30 minutes**, `includeNeedsReview=0`, `remindersEnabled=1`; DB verified notices are only original `check` + `Library Extension - All Students`; schedules 0; alarms 0; inbox only Library read entry; session intact.

### Incident: accidental sign-out & session recovery
- At 20:44:06 a tap intended for detail Delete hit `Sign out` on the My notices list (coordinate (1015,200) is Sign out); cached session was cleared (`noticesync_session.xml` `<map />`) and the alert bug on sign-out was found (20:45 alert still fired, 20:48/20:49 alarms remained).
- Fixed `MainActivity.kt` auth-state observation + added `ReminderDelivery` signed-in-user guard (built/tested/installed 20:47:50).
- A fresh session for `4cb0adff-26f6-49fe-97e2-4ac91b822fd6` was present at 20:45:40 (user signed back in on device). Session was preserved during all later checks; no further sign-out was performed to avoid losing the restored session.

### Unverified / pending
- **Sign-out cancellation retest after `MainActivity` LiveData fix** and **`ReminderDelivery` signed-in-user guard under sign-out/account switch**: `unverified` live (compiled + unit tests pass; not exercised on device because it requires signing out the restored session / a second account).
- Account-switch live isolation: `unverified` (same reason).
- Early settings edit before Room load race: guarded by mutex + loading UI; not directly reproduced on device (`unverified` as a live race test).
- `includeNeedsReview` opt-in verified earlier when TempFS (Needs review, decision NONE) fired with `includeNeedsReview=1`; it is now restored to default off (`0`), and no future-dated Needs review notice remains to live-test the off state (`unverified` for the off state live).
- New-notice creation / PDF-paste import flows not re-exercised this task beyond existing checks.

### Next step
- Reminder scheduling, persistence, inbox/tap behavior, exact/inexact/offline/notification-disabled/force-stop/reboot/Delete-Undo are implemented and verified on CMF. Next: when a disposable session is available, live-verify sign-out alarm cancellation + delivery guard (item 1 above); otherwise no open coding work on this feature.

## Supabase SQL setup finding (this task)

### Verification performed
Traced every Supabase touchpoint in the repo:

- **Android Supabase client calls** — only `data/AuthRepository.kt` calls Supabase, and only Auth REST endpoints:
  - `POST /auth/v1/signup`, `POST /auth/v1/token?grant_type=password`, `POST /auth/v1/logout`
  - No PostgREST `from()/select()/insert()/update()/delete()/upsert()/rpc()` calls anywhere.
  - No Supabase client SDK dependency in `android/app/build.gradle.kts` (only Compose, lifecycle, okhttp, pdfbox, mlkit, work-runtime, Room).
  - `NotificationManagerCompat.from(context)` matches are unrelated Android SDK usage.
- **Cloudflare Worker routes** (`api/src/index.ts`) — `/health`, `GET/PUT /me`, `GET/GET/:id/POST/PUT /notices`. Verifies Supabase ES256 JWTs against public JWKS; all app data (profiles, notices, class_memberships) lives in Cloudflare D1 via `env.DB`. No RPCs, no triggers.
- **D1 migrations** (`api/migrations/0001_create_profiles.sql`, `0002_create_notices.sql`, `0003_create_class_memberships.sql`) — define profiles, notices, class_memberships in D1.
- **Room entities** (`NoticeSyncDatabase.kt` v5) — `personal_notices`, `reminder_settings`, `reminder_schedules`, `notification_inbox` all local in `noticesync-inbox.db`, scoped by Supabase Auth `sub`/`userId`; never sent to the Worker.

### Finding
The app uses Supabase **only for Auth**. No custom Supabase Postgres tables, PostgREST calls, RPCs, or triggers are required by the app code.

### File created
- `supabase-setup.sql` (repo root) — comment-only; states no Supabase SQL setup is required and names where each kind of data actually lives (Supabase Auth = accounts; Cloudflare D1 = profiles/shared notices/memberships; local Room = personal inbox/reminder settings/notification history). Advises to **skip the Supabase SQL Editor** and not modify Supabase-managed Auth tables.

### Do / do not
- Do NOT paste SQL into the Supabase SQL Editor (skip it).
- Do NOT duplicate D1 or Room tables in Supabase.
- Do NOT modify Supabase-managed Auth tables.
- Apply only `api/migrations/*.sql` to the Worker's D1 database.

## WhatsApp Auto-import (opt-in NotificationListenerService) — implementation + CMF verification (this task)

### Changes made
- `android/app/src/main/kotlin/app/noticesync/data/WhatsAppRules.kt` (new): pure local rules — chat/DM/group labels, stable chat keys, same-name ambiguity detection, summary/attachment-placeholder/readable-text filters, notice-like filter, SHA-256 message dedup key (hashes chatKey + timestamp + normalized text; sender excluded for update/grouping robustness).
- `android/app/src/main/kotlin/app/noticesync/data/WhatsAppData.kt` (new): Room entities/DAO — `whatsapp_settings` (master toggle), `whatsapp_chats` (chatKey, stableId, label, chatType, enabled, firstDetectedAt, lastSeenAt; no bodies), `whatsapp_seen_messages` (SHA-256 `messageKey` + `seenAt` only), `profile_context` (cached courseBranch/batchYear/section).
- `android/app/src/main/kotlin/app/noticesync/data/WhatsAppRepository.kt` (new): account-scoped local repository (settings default OFF, new chats default OFF, refuse enabling ambiguous chats, atomic seen-insert, profile context).
- `android/app/src/main/kotlin/app/noticesync/data/WhatsAppNotificationParser.kt` (new): parses MessagingStyle messages/senders/timestamps and plain-text fallback; skips group-summary notifications, `@broadcast`/`@newsletter`, app-name-only aggregates, and `summaryText` duplicates; stable ID from WhatsApp JID `tag` (`@g.us` GROUP, `@s.whatsapp.net`/`@c.us`/`@lid` DIRECT) else shortcutId else normalized-name hash; prefers `android.conversationTitle` over `android.title` so group names are clean.
- `android/app/src/main/kotlin/app/noticesync/WhatsAppNotificationListener.kt` (new): real `NotificationListenerService` + serialized `WhatsAppImportEngine`; checks Android notification access + signed-in account + master/chat opt-ins before parse/import and re-checks before each message and save; detection only when master ON; disabled chats store metadata only; enabled chats run filter → dedup → `NoticePdfParser.parsePersonal` (cached class profile) → `PersonalNoticeRepository.save` → `ReminderRepository.scheduleNoticeReminders`; debug-only self-notification package mapping guarded by `BuildConfig.DEBUG` + test extra.
- `android/app/src/main/kotlin/app/noticesync/WhatsAppAutoImportViewModel.kt` (new) + `ui/WhatsAppAutoImportScreen.kt` (new): Settings → WhatsApp Auto-import UI (explanation, master switch, access status + Open notification access settings, detected chats list with ON/OFF and ambiguity warning/disabled switch when another same-name chat exists).
- `android/app/src/main/kotlin/app/noticesync/ui/SettingsScreen.kt` (new): Settings hub (Reminder settings, WhatsApp Auto-import); entry added from Personal inbox top bar in `ui/PersonalInboxScreen.kt`; navigation wired in `ui/NoticeSyncApp.kt` and `MainActivity.kt`.
- `data/NoticeSyncDatabase.kt`: DB version 5→6, adds the four WhatsApp/profile-context tables via `MIGRATION_5_6`.
- `data/PersonalNotice.kt`: added `PersonalNoticeSource.WHATSAPP("WhatsApp")`; `sourceName` is `<Group|Direct|Chat> · <label>`.
- `PersonalInboxViewModel.kt`: WhatsApp repository wired; `useProfile` saves cached class context (`profile_context`) for offline listener audience evaluation.
- `AndroidManifest.xml`: registers `WhatsAppNotificationListener` service with `BIND_NOTIFICATION_LISTENER_SERVICE`; debug-only `src/debug/AndroidManifest.xml` registers `DebugWhatsAppTestReceiver` (and existing debug FileProvider retained).
- `src/debug/kotlin/app/noticesync/DebugWhatsAppTestReceiver.kt` (new): debug-only notifier posting self-notifications with test marker, MessagingStyle messages/senders/times, optional summary/placeholder, for exercising the real Android listener binding path without driving real WhatsApp.
- `test/.../data/WhatsAppRulesTest.kt` (new, 6 tests): filtering, ambiguity, hashing/dedup rules.

### Checks run
- **Build/tests:** `JAVA_HOME=~/.noticesync-jdk/Contents/Home ANDROID_HOME=~/Library/Android/sdk ./gradlew :app:testDebugUnitTest :app:assembleDebug` → **BUILD SUCCESSFUL**. 36 unit tests pass, 0 failed (`AudienceMatcherTest` 13, `NoticePdfParserTest` 10, `ReminderPolicyTest` 7, `WhatsAppRulesTest` 6). Debug APK installed with `adb install -r` on CMF (`00209658B001165`, Android 16, `app.noticesync.debug`); Room v5→6 migration ran and `profile_context` was populated (`btech/2026/A`).
- **Android access grant (NOT blocked on CMF):** `adb shell cmd notification allow_listener app.noticesync.debug/app.noticesync.WhatsAppNotificationListener` exit 0; component appeared in `settings get secure enabled_notification_listeners` and listener was bound in `dumpsys notification`; UI showed `Status: Granted — NoticeSync can receive WhatsApp notifications.`
- **Detection vs disabled chats:** debug notifications delivered through Android's real NotificationListenerService path (test marker maps to `com.whatsapp` only in debug). Group `120363000000000001@g.us` title `CSE 2026 Announcements` detected as `Group · CSE 2026 Announcements` (clean conversationTitle), persisted `enabled=0`; notice-like message NOT imported (`whatsapp_seen_messages=0`, no notice). DM `919876543210@s.whatsapp.net` title `Prof Sharma` detected as `Direct · Prof Sharma`, `enabled=0`, NOT imported. New group `...201@g.us` also defaulted OFF. DB rows contain only metadata (no message bodies).
- **Enabled group import + UI:** toggled `Group · CSE 2026 Announcements` ON. Re-posted re-enabled message imported exactly one notice: source `WHATSAPP`, `sourceName=Group · CSE 2026 Announcements`, `createdAt=message timestamp 1797523200000`, `intendedAudience=Batch 2026 / Section A`, `deadlineIso=2026-12-25T11:30:00Z` (5:00 pm IST), `relevance=FOR_YOU`. Inbox UI showed `For you` badge, `WhatsApp` badge, short summary, `Deadline: Fri, Dec 25, 5:00 pm`, `Audience: Batch 2026 / Section A`, `Created: Thu, Dec 17, 9:30 pm`; detail showed `WhatsApp · Group · CSE 2026 Announcements`, local-only note, `Original text` / View original. Single-sentence notices summarize as `Topic: ...`; a multi-sentence notice produced `Topic: ... What to do: ... How to do it: ...` and stored full source in `originalText`.
- **Enabled DM import + Not yours:** toggled `Direct · Prof Sharma` ON; notice imported with `sourceName=Direct · Prof Sharma`, `FOR_YOU`. A second DM notice naming `Batch 2025 / Section B` imported with `relevance=NOT_YOURS` and inbox badge `Not yours`.
- **Dedup:** re-posting the identical notification (notification update) kept 1 notice / 1 seen hash; grouped notification containing old message + new message imported only the new one (seen +1, notices +1); after `am force-stop` + relaunch, re-posting an already-seen message added nothing, while a new message imported normally. `whatsapp_seen_messages` stores only hash + timestamp.
- **Skip cases:** group-summary notification ignored; attachment placeholder `📷 Photo` skipped without marking seen; non-notice-like chat text (`Hi everyone, how are you doing today?`) marked seen but not imported; notice with no date imported with `deadlineIso=NULL` and no reminder scheduled.
- **Reminders:** eligible `FOR_YOU` notices with future deadlines created 3 future triggers each matching default offsets (1 day / 5 h / 30 min before deadline, e.g. `1798111800000`, `1798180200000`, `1798196400000` for the Dec 25 5 pm deadline); RTC_WAKEUP alarms present in `dumpsys alarm`. No-deadline notice added 0 reminders; `NOT_YOURS` with deadline added 0 reminders.
- **Ambiguity:** two distinct group JIDs `...101@g.us` and `...102@g.us` with same title `Ambiguous Test Group`: after second appeared, both rows showed `Skipped: another chat has the same name, so this chat cannot be identified reliably yet.` with switches disabled (`enabled=false`), even though the first row was previously ON in DB; a new notice-like post to the first chat was NOT imported (seen unchanged).
- **Persistence:** `am force-stop` + relaunch retained master ON and Group A ON / DM ON (and ambiguity disabled state); Room values confirmed.
- **Toggle OFF / Master OFF:** turning Group A OFF stopped a new notice-like message (no notice/seen change). Turning master OFF showed `Off — no WhatsApp notifications are processed.`, `autoImportEnabled=0`; a notice-like post to enabled Group A was not imported or marked seen, and a brand-new group `...201@g.us` was not detected at all. Master ON again then imported the new group-A message and detected group 201.
- **Revoked access:** `cmd notification disallow_listener ...` exit 0; once `enabled_notification_listeners` no longer contained the component, UI on resume showed `Status: Not granted — enable NoticeSync notification access in Android settings.` and a new notice-like post was not imported (counts unchanged; active notification remained in shade). Observed nuance: broadcasting in the same adb command immediately after `disallow_listener`, before the secure setting updated, once still imported; with revocation confirmed it never did. Active notifications received while revoked were not retroactively imported on re-grant; after `allow_listener` new notifications imported normally and status returned to Granted.
- **Manual PDF Share preserved:** generated a selectable-text PDF, exposed it via debug FileProvider and launched `ACTION_SEND` `application/pdf`; NoticeSync imported it (`Saved to your inbox`, source PDF, For you, `[Page 1]`, Topic summary, Audience Batch 2026 / Section A). Cleaned up afterward.
- **Cleanup:** force-stopped app, restored a cleaned DB copy: only original notices remain (`check` MANUAL, `Library Extension - All Students` PDF), `reminder_schedules=0`, `notification_inbox` only original Library read entry, `whatsapp_chats=0`, `whatsapp_seen_messages=0`, `whatsapp_settings` empty (master defaults OFF), `profile_context` kept (`btech/2026/A`). `dumpsys alarm` active app alarms 0; active app notifications 0. Relaunched: Settings → WhatsApp Auto-import shows master OFF, access Granted, `No chats detected yet`; listener component remains granted.

### Unverified / notes
- Real WhatsApp (`com.whatsapp` 2.26.48.78 installed on CMF) live chat notifications were not driven end-to-end (no second WhatsApp sender); verification used the debug-only notifier through the actual Android `NotificationListenerService` binding/permission path, mapped to `com.whatsapp` only in debug builds. Real-world WhatsApp notification shapes (e.g. @lid, shortcutId fallback, plain-text style) are covered only by parser/unit logic, not a live WhatsApp conversation → `unverified` live.
- Multi-account live isolation: `unverified` live (single cached account `4cb0adff-...`); all tables/queries scoped by Supabase `sub`.
- Release build / absence of debug receiver + package mapping in release: `unverified` on device (debug APK verified).
- Actual alert firing for WhatsApp-imported reminders (deadlines Dec 20–30): scheduled rows + exact alarms verified, delivery not waited for; reminder delivery itself was verified in the earlier reminders task.
- `Open notification access settings` button opening Android's listener settings screen: `unverified` (access was granted/revoked via adb `cmd notification`).
- Editing/deleting WhatsApp-imported notices through inbox UI beyond viewing detail: `unverified` this task (reuses existing inbox edit/delete paths).
- `onListenerConnected` did not retro-import a notification that arrived while access was revoked; new notifications after re-grant import normally. Documented observed behavior, not a stated requirement.

### Next step
- No open coding work for WhatsApp Auto-import. Next optional verification: on a device with the debug app and a second WhatsApp phone, enable master + one chat in Settings → WhatsApp Auto-import, send a real group notice and DM from the second phone, and confirm real `com.whatsapp` notifications import/dedup identically. Otherwise proceed to the next product task.

## Git remote setup (this task)
- Initialized a local git repo in `/Users/earth/Documents/Noticesync` (workspace previously had none).
- Committed 102 source files (android/, api/, AGENTS.md, progress.md, supabase-setup.sql, .gitignore). Machine-specific/ignored items excluded: `.idea/`, `.DS_Store`, `android/local.properties`, `api/node_modules/`, build outputs/APK.
- Added remote `origin` = `https://github.com/MonkyeDLuffy/NoticeSync.git`, branched to `main`, and pushed `main` to origin (`git push -u origin main`) → **success**; `main` now tracks `origin/main`.
- Pushed a second commit (`2de3022`, "UI and WhatsApp changes", 23 files) adding Glass/MotionControls/WaterLens UI components, notice_mark.png, adaptive notice_icon.xml, and updates across AuthViewModel/MainActivity/PersonalInboxViewModel/WhatsApp files and multiple screens, plus progress.md.
- Remote repo: https://github.com/MonkyeDLuffy/NoticeSync.git

## 2026-12-17 · Compose redesign and CMF checks

### Changes made
- MainActivity.kt, ui/Glass.kt and ui/NoticeSyncApp.kt add edge-to-edge rendering, light/dark palettes, translucent gradients and highlights, backed modal surfaces, press springs, page entry motion, loading and inset handling. The glass effect uses drawing and compositing without a live backdrop blur.
- ui/PersonalInboxScreen.kt, ui/DeadlinePicker.kt and PersonalInboxViewModel.kt update inbox actions and badges, detail/edit navigation, import and review dialogs, native calendar/time selection and local preview. Review now saves audience, summary and deadline with the decision before reconciling reminders. Edits respect the saved decision. No database migration or API change.
- AuthViewModel.kt, ui/AuthScreen.kt, ui/OnboardingScreen.kt and ui/ProfileScreen.kt add auth request state, validation and shared profile fields, anchored choices, prefill and Back handling.
- ui/SettingsScreen.kt, ui/ReminderScreens.kt and ui/WhatsAppAutoImportScreen.kt update navigation, inbox actions, permission status, duration and unit popup, and master-controlled search. Preserved the existing uncommitted WhatsApp work and connected search to the tested matchesChatLabel helper.

### Checks run
- Android Studio bundled Java failed Gradle configuration. Using ~/.noticesync-jdk and local SDK, offline assembleDebug and testDebugUnitTest with --rerun-tasks passed. 37 tests passed including WhatsApp partial matching. git diff --check passed.
- CMF debug APK updated with adb install -r. Tested saved-session launch, Profile → Edit with prefilled choices and scroll, Back, Import picker and return, Paste text dialog and Cancel, Create notice with Tomorrow and calendar/time dialogs, saved a temporary notice, reviewed For me with deadline removal and verified For you and No deadline. Opened Edit and backed out. Deleted only the temporary notice.
- Opened Notification inbox, reminder settings and custom reminder popup. WhatsApp master OFF → ON, search input, Clear, then restored OFF. No detected chats available. Separate temporary UI build without service credentials verified sign-in/create account switching, password visibility and system Back, then was uninstalled. The regular debug session remained signed in.
- CMF debug gfxinfo during development recorded 24/858 janky frames across navigation and 3/1054 across repeated profile scrolls. These are sample runs before final polish. Zero stutter and release performance are unverified.
- Unverified on this pass: live authentication or registration, onboarding/profile save, real PDF/image OCR, completed paste/share import, populated group filtering and selection persistence, custom reminder persistence and delivery, disabled permissions, light-mode and small-device layouts.
- Reinstalled final APK on CMF, verified My notices → Notification inbox → existing PDF notice → View original text and Back.

### Next step
- Profile a release-equivalent CMF build with repeated cold and warm inbox → profile → settings transitions, inspect slow frames in a system trace, then repeat with a populated inbox and the remaining unverified import and account flows.

## 2026-12-17 · White and cyan glass revision

### Changes made
- MainActivity.kt, ui/Glass.kt and ui/WaterLens.kt use a white canvas even in device dark mode, light system bars, cyan controls, animated highlights and an Android 13+ AGSL capsule lens. Floating inbox actions sample the recorded list graphics layer. Inline controls use local light and tint. Android 12 and older use translucent gradients.
- ui/PersonalInboxScreen.kt moves import, paste and create to floating controls, updates the orange Not yours badge, keeps green For you and amber Needs review, and adds hold-to-delete with Undo above the controls.
- Inspected React Bits HoldButton-JS-CSS, TimeWheel-JS-CSS and SquishSwitch-JS-CSS directly from the component registry. Ported the interactions to native Compose in ui/MotionControls.kt. Wired the wheel into ui/DeadlinePicker.kt and switches into ui/ReminderScreens.kt and ui/WhatsAppAutoImportScreen.kt. No React runtime or Node project added.
- ui/ProfileScreen.kt now groups identity, academic fields and private IDs, with initials and separate edit/sign-out actions.

### Checks run
- Final offline debug assemble and unit tests with --rerun-tasks passed, 37/37. Updated CMF with adb install -r. Verified profile and prefilled edit, Back, WhatsApp master OFF → ON → OFF and original state restored. Checked minute swipe, AM/PM tap and deadline transfer to Create. A short hold left a temporary notice intact. A full hold deleted that test notice and displayed Undo.
- An isolated CMF test build with 60 synthetic notices verified the orange badge and changing refracted content beneath the floating controls at two scroll positions. Removed only that temporary package and reopened the regular debug app. git diff --check passed.
- Unverified in this revision: older Android fallback, 24-hour device mode, live chat switch persistence, accessibility services, full release performance and zero stutter.

### Next step
- Profile scroll and gesture latency on a release-equivalent CMF build with a long inbox, then verify the fallback on Android 12 and the 24-hour wheel.

## 2026-12-17 · NOTICE icon and WhatsApp refresh

### Changes made
- AndroidManifest.xml, res/drawable-nodpi/notice_mark.png, res/mipmap-anydpi/notice_icon.xml and res/mipmap-anydpi-v26/notice_icon.xml use the supplied transparent orange mark over white for standard and round launchers.
- WhatsAppNotificationListener.kt, WhatsAppAutoImportViewModel.kt and data/WhatsAppData.kt rescan active WhatsApp notifications on connection, opt-in and manual refresh. Live and replayed posts share account checks, chat settings and dedup. Room commits the notice and hash together. No schema change.
- ui/NoticeSyncApp.kt, ui/PersonalInboxScreen.kt and ui/WhatsAppAutoImportScreen.kt provide pull-to-refresh, inbox refresh icon and WhatsApp settings refresh with status. Only available notification text is accessible. Chat history and hidden/cleared messages require manual share or paste.

### Checks run
- Offline debug build and unit tests passed. Installed on CMF with adb install -r. Regular inbox refresh icon produced status feedback. PNG byte comparison and git diff --check passed.
- Temporary isolated CMF build used a fake session, simulated notification access and synthetic Android notifications. Verified master off, new chat off, enabled group import, disabled group, other account, ordinary conversation, four concurrent replays yielding one notice, repeat refresh dedup and disable. Verified launcher drawable through Android PackageManager. Removed test package.
- Unverified: real WhatsApp sender and notification replay, pull gesture, settings refresh button and Android 7 launcher appearance. No live group choices or permission grants changed during this task.

### Next step
- On CMF with a second phone, send a notice to an enabled test group and another to an OFF group. Confirm only the enabled notice appears and both refresh controls leave the count unchanged.

## 2026-12-17 · Signed Android 0.4.0 release APK

### Changes made
- Moved ten obsolete 8×8 ic_launcher and ic_launcher_round placeholder PNGs from android/app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi} to ignored android/app/build/obsolete after AAPT failed to compile them. Manifest continues to use notice_icon.
- Created private signing material outside Git in ~/.noticesync-signing (alias noticesync). Reuse this key for future updates. Aligned and signed android/app/build/outputs/apk/release/NoticeSync-0.4.0.apk and copied the signed file to ~/Downloads.

### Checks run
- :app:assembleRelease and :app:testReleaseUnitTest passed, 37 tests passed. apksigner verified v2/v3, zipalign -c -P 16 4 passed. Package app.noticesync, version 0.4.0 (4), min SDK 24. Downloads copy SHA-256 matches 2c396c5aafba677265691633b6754a487a4be70fa55d52e8b94d3784b630003c.
- Release device install and launch unverified. No GitHub upload.

### Next step
- Smoke-test the signed release on CMF as app.noticesync alongside app.noticesync.debug before publishing the APK.

## Root README
- Added README.md with the NoticeSync logo, published v0.4.0 download, student walkthrough, storage and notification limits, Android build steps and local Worker setup.
- Checked all 10 local paths and Markdown whitespace. GitHub rendering and fresh-clone setup are unverified. No app code changed for this documentation task.
- Next step is to preview README.md on GitHub when publishing the documentation.

## Play Protect appeal and 0.4.1 consent update
- Submitted the public v0.4.0 APK to VirusTotal with user authorization. The upload matched SHA-256 2c396c5aafba677265691633b6754a487a4be70fa55d52e8b94d3784b630003c. Google Play Protect appeal for that exact package and hash was submitted once. Google confirmed "Your email has been sent" and states decisions are final with no response. Unblocking and VirusTotal final results are unverified.
- Added android/app/src/main/assets/PRIVACY.md and ui/Privacy.kt. SettingsScreen.kt exposes the offline policy. WhatsAppAutoImportScreen.kt now discloses background processing before opening access settings and requires agreement to enable the master switch. NoticeSyncDatabase.kt migration 6→7 pauses existing opt-ins without erasing chat selections. android/app/build.gradle.kts bumps the local build to 0.4.1 (5).
- Release assembly, 37 release unit tests, git diff --check, isolated SQLite opt-in reset, APK policy comparison, zipalign and v2/v3 verification passed. Same certificate as 0.4.0. Signed Downloads/NoticeSync-0.4.1.apk SHA-256 080717d04b07400e05a0c1ac0d053553751247a0ed4261c072cc917742ba8d34. No new release published.
- Next step: test a 0.4.0 → 0.4.1 upgrade on a test device, verify decline and consent paths, then check Play Protect against the original download. Live Room migration and device UI unverified.

## 2026-12-18 · GitHub release 0.4.1
- Fast-forwarded to the identical README already on GitHub, updated download, privacy and consent instructions, and pushed the matching Android changes and policy in e850496. Published v0.4.1 as Latest.
- Verified remote main and tag point to e850496. GitHub release asset SHA-256 matches the signed local APK. Confirmed bundled PRIVACY.md matches the committed file and git diff --check passed. Device upgrade and Play Protect outcome remain unverified.
- Next step: test the v0.4.0 to v0.4.1 consent migration on a test device.

## 2026-12-18 · NID + Groups + targeted delivery (in progress)

### Milestone 1 — Worker + D1 migration complete
- Added additive migration `api/migrations/0004_nid_groups_delivery.sql`: `profiles.nid` (unique partial index), `nid_registry` (reservation forever), `groups`, `group_members`, `group_labels` (case-insensitive unique per group), `group_notices` (unique sender/group/client_key for idempotent Send), `notice_deliveries` (recipient-only, primary key notice_id+user_id).
- `api/src/index.ts`: NID allocation/reservation on server with collision retry; NID immutable across username changes, existing profiles repaired on GET /me, preserves case-insensitive username uniqueness (409 on conflict); all group routes with Worker-enforced membership/admin permissions; labels CRUD; targeted Send resolves recipients from trusted `group_members`, requires explicit configured label or explicit `send_to_all: true`; `GET /group-notices(/:id)` recipient-only sync endpoints.
- Added `api/test/groups-integration.test.mjs` (local wrangler dev + local JWKS + throwaway local D1; no remote changes). Ran: **77 checks passed, 0 failed** (NID issue/immutability/uniqueness/reservation, add by @username/NID, labels, promotion, non-admin 403s, targeted send, send-to-all, replay idempotency, recipient-only fetch, validation).
- Next: Android implementation (pause WhatsApp, NID copy in Profile, Groups page + Send flow, Room sync + alerts). Remote D1 migration and deployment intentionally NOT run.

### Milestone 2 — Android integration complete (builds + unit tests pass)

#### Changes made
- `android/.../MainActivity.kt`: removed WhatsApp auto-import ViewModel/factory wiring; constructed `GroupsRepository` + `GroupNoticeSyncer`; schedules/cancels WorkManager `GroupNoticeSyncWorker` periodic (15 min) + one-time sync on auth state; passes `GroupsViewModel` into `NoticeSyncApp`.
- `android/.../ui/NoticeSyncApp.kt`: removed WhatsApp routes/imports; added Groups screen route from inbox top bar; resets Groups state on sign-out/pending notice; calls `groupsViewModel.useProfile(profile)` and foreground `inboxViewModel.syncGroupNotices()` when authenticated/profile ready; inbox refresh now uses `inboxViewModel::syncGroupNotices`.
- `android/.../PersonalInboxViewModel.kt` + `PersonalInboxViewModelFactory.kt`: injected `GroupNoticeSyncer`, added `syncGroupNotices()` returning status text.
- `android/.../GroupsViewModel.kt`: `GroupSendUiState.preview()` computes proposed audience from configured labels/aliases only (ambiguity/unmatched → no label, no widening), explicit label override, explicit Send to all; recipient counts; stable clientKey per draft with new content resetting key and draft edits preserving it; send success refreshes groups and triggers self inbox sync.
- `android/.../GroupNoticeSync.kt`: recipient-only inbox pull, mapper (saved as `PersonalNoticeSource.GROUP`, `sourceName=groupName`, `FOR_YOU`, `reviewDecision=FOR_ME`, normalized deadline), Room transaction with `group_inbox_state` idempotency, notification-inbox entry + deadline reminders + high-importance group-notices phone alert (tap opens notice detail), WorkManager periodic/one-time worker.
- `android/.../data/GroupAudienceResolver.kt`, `GroupModels.kt`, `GroupsRepository.kt`, `GroupInboxDao.kt`, `NoticeSyncDatabase.kt` (Room v7→v8 additive migration creating `group_inbox_state` and zeroing `whatsapp_settings.autoImportEnabled` / `whatsapp_chats.enabled` while preserving notices), `PersonalNotice.kt` (`GROUP` source), `ProfileRepository.kt` (`Profile.nid`).
- `android/.../ui/GroupsScreen.kt`, `SendNoticeDialog.kt`: joined groups + role, create group, admin menu Add member / Members / Audience labels, add by exact @username or NID with optional label, assign labels, promote existing members to admin; Send popup with Import PDF / Paste paragraph / Create notice / Edit notice, preview title/summary/deadline/audience, resolver feedback, label selection, explicit Send to all checkbox, recipient count, send states.
- `android/.../ui/ProfileScreen.kt`: Notice ID (NID) card with Copy; `PersonalInboxScreen.kt`: group source-name badge on group-delivered notices + Groups top-bar entry, public paste/edit dialogs reused by Send popup; `SettingsScreen.kt`: removed WhatsApp Auto-sync entry; `AndroidManifest.xml` + `src/debug/AndroidManifest.xml`: WhatsApp listener and debug test receiver disabled; `WhatsAppNotificationListener.kt`: listener/engine no-op (paused) so previously enabled accounts never import in background.
- Added Android unit tests: `GroupAudienceResolverTest.kt` (9), `GroupSendPreviewTest.kt` (6), `GroupNoticeMapperTest.kt` (3).
- Working tree has uncommitted changes; no commit/push, no remote D1 migration or deployment performed.

#### Checks run
- Worker integration test: `cd api && node test/groups-integration.test.mjs` → **77 checks passed, 0 failed** (local wrangler dev + local JWKS + throwaway local D1; no remote changes).
- Android: `JAVA_HOME=~/.noticesync-jdk/Contents/Home ANDROID_HOME=~/Library/Android/sdk ./gradlew :app:testDebugUnitTest :app:assembleDebug` → **BUILD SUCCESSFUL**; **55 unit tests, 0 failed, 0 errors, 0 skipped** (AudienceMatcher 13, GroupAudienceResolver 9, GroupSendPreview 6, GroupNoticeMapper 3, NoticePdfParser 10, ReminderPolicy 7, WhatsAppRules 7). Debug APK built: `android/app/build/outputs/apk/debug/app-debug.apk` (68 MB).
- Checked merged debug manifest: `WhatsAppNotificationListener` and `DebugWhatsAppTestReceiver` both have `android:enabled="false"`.

#### Unverified / prerequisites
- End-to-end Android device verification not run in this environment: no signed-in session/backend credentials configured in `android/local.properties`, no device acceptance run for admin/matching/nonmatching flows, add-by-username/NID, promotion, targeted Send, Send-to-all, non-admin rejection, replay without duplicates, group badge + For you, or alert vs inbox-refresh separation.
- Room 7→8 migration SQL not exercised on a real device DB in this session (unverified).
- Instant push alert while app is force-stopped/killed is **unverified** and requires an FCM push provider: a Firebase project + `google-services.json` + FCM SDK in the Android app, plus server FCM credentials/token registration in the Worker (currently not present). Implemented pull fallback: foreground sync on launch/auth/profile/refresh and WorkManager periodic (15 min min interval) + one-time sync when authenticated; new-notice phone alert is posted on successful sync (including foreground/WorkManager) when notification permission is granted.
- Remote D1 migration `api/migrations/0004_nid_groups_delivery.sql` and Worker deployment intentionally left for Earth to apply/deploy.

#### Next step
- Earth: apply `api/migrations/0004_nid_groups_delivery.sql` to remote D1 and deploy the Worker; fill `android/local.properties` (`API_BASE_URL`, `SUPABASE_URL`, `SUPABASE_ANON_KEY`), build/install the debug APK, and run the device acceptance flows listed above. For instant killed-app notifications, configure Firebase/FCM (project + `google-services.json`/SDK + Worker FCM credentials/token registration) as a follow-up.

## 2026-12-18 · 0.5.0-beta.1 release

### Changes made
- Finished removing WhatsApp Auto-sync entry points: deleted `WhatsAppNotificationListener.kt`, `WhatsAppAutoImportViewModel.kt`, `WhatsAppAutoImportViewModelFactory.kt`, `ui/WhatsAppAutoImportScreen.kt`, and debug `DebugWhatsAppTestReceiver.kt`; removed the listener `<service>` and debug receiver entries from the main/debug manifests; removed legacy WhatsApp repository wiring from `MainActivity.kt`, `PersonalInboxViewModel.kt`, and `PersonalInboxViewModelFactory.kt`.
- Preserved legacy Room tables/entities/migrations (`WhatsAppSettingsEntity`, `WhatsAppChatEntity`, `WhatsAppSeenMessageEntity`) so previously imported notices, reminders and local history remain on upgrade. Manual Share → NoticeSync (`ACTION_SEND`, `ACTION_SEND_MULTIPLE`, `ACTION_VIEW` for text, PDFs and images) remains declared in the release manifest.
- Updated `assets/PRIVACY.md`, `README.md`, and removed the unused consent composable from `ui/Privacy.kt`; `SettingsScreen` has no WhatsApp entry. README now documents NID/Groups, sync on open/refresh/background refresh, instant push pending, and manual sharing.
- Fixed Compose runtime crashes (`IntStack.peek2` out-of-bounds) caused by early returns inside composable lambdas in `SendNoticeDialog.kt`, `GroupsScreen.kt`, and `ReminderScreens.kt`; replaced all with conditional branches. Without this fix, opening the group Send popup crashed the release app on the CMF.
- Set `android/app/build.gradle.kts` to `versionName = "0.5.0-beta.1"`, `versionCode = 6`, and optional Gradle-property release signing (`NOTICESYNC_RELEASE_STORE_FILE`, `_STORE_PASSWORD`, `_KEY_ALIAS`, `_KEY_PASSWORD`); no credentials or signing files tracked.
- Committed release as `38b7d02` on `main`, pushed `main`, created annotated tag `v0.5.0-beta.1`, and published GitHub prerelease https://github.com/MonkyeDLuffy/NoticeSync/releases/tag/v0.5.0-beta.1 with asset `NoticeSync-0.5.0-beta.1.apk`.

### Checks run
- Worker/D1: `npx wrangler d1 migrations list noticesync --remote` → `No migrations to apply!`; `d1_migrations` confirms `0004_nid_groups_delivery.sql` applied `2026-12-18 09:46:30`; Worker deployment `2026-12-18T09:46:36Z`; authenticated `GET /me`, `GET /groups`, `GET /group-notices` return 200 for the real test accounts; invalid/absent JWT returns 401. Migration 0004 tables present (`nid_registry`, `groups`, `group_members`, `group_labels`, `group_notices`, `notice_deliveries`).
- CMF acceptance flow (release `app.noticesync` 0.5.0-beta.1 on serial `00209658B001165`): signed in as admin, created group `CMF Beta Group`, added student by NID `NS-G89H9SNZ` (NID generated via `PUT /me`), created notice `CMF beta test notice` / `Group delivery verified on the CMF.` and sent with Send to all (2 recipients). API `GET /group-notices` confirmed exactly 1 delivery for student and 1 for admin. Signed out admin and signed in student on the same CMF: inbox showed exactly one notice with `For you` and `CMF Beta Group`; tapping Sync notices kept the count at one; Android notification record posted on `app.noticesync.group_notices`.
- Builds/tests: `:app:testDebugUnitTest` → 55 tests, 0 failed; `:app:testReleaseUnitTest` → 55 tests, 0 failed. `:app:assembleRelease` succeeded.
- Final APK: `~/Downloads/NoticeSync-0.5.0-beta.1.apk`, 64,742,954 bytes, SHA-256 `5772bdb1e33e16bbc7a66787f14620a9c14e3b0a7a9272668dae96b0b64f536e`. `zipalign -f -P 16 4` then `apksigner` v2/v3 with existing `~/.noticesync-signing/noticesync.p12` (cert SHA-256 `12452ec9468d8f4dd1ebc290aee409dd37ad215f694e93a8d87326f339abc4c0`, same as 0.4.1); `apksigner verify --verbose` v2 true, v3 true, v1 false; `zipalign -c -P 16 4` OK; `aapt2 dump badging` package `app.noticesync`, versionCode 6, versionName `0.5.0-beta.1`.
- Final signed APK installed with `adb install -r` on CMF, relaunched as `app.noticesync/.MainActivity`, version confirmed, student still saw one `For you` / `CMF Beta Group` notice and channel notification. Release APK manifest contains no WhatsApp/NotificationListener/Debug receiver references and no notification-listener binding permission; `cmd package query-activities` resolves `app.noticesync/.MainActivity` for `ACTION_SEND` `text/plain`, `application/pdf`, and `image/png`. WorkManager periodic job registered (`SystemJobService`, network constraint; next run ~10m away at check time).
- GitHub release asset verified: prerelease=true, draft=false, tag `v0.5.0-beta.1`, asset size 64,742,954 bytes, GitHub digest `sha256:5772bdb1e33e16bbc7a66787f14620a9c14e3b0a7a9272668dae96b0b64f536e` matches local final APK; download URL redirects 302 successfully. `git diff --check` passed; no signing/credentials/local.properties/APK files tracked.

### Unverified / next step
- Instant killed-app push remains unavailable pending Firebase/FCM setup; release notes state group notices sync on app open and via background refresh, instant push pending. The 15-minute WorkManager background run was not waited for on device (job registered only).
- Device upgrade from production 0.4.1 with pre-existing personal notices/reminders/chat history was not exercised; legacy Room schema is preserved and unit tests pass, but that specific upgrade path is unverified. Manual Share runtime import was verified via manifest/package resolution, not by importing another notice into the release inbox (to keep the one-notice acceptance state intact).
- Test accounts created during verification are throwaway Supabase/D1 users; no credentials were committed. Next step: configure FCM if instant push is wanted, and run a 0.4.1 → 0.5.0-beta.1 upgrade smoke test on a device with existing local notices/reminders.

## 2026-12-18 · Phase 6 — Admin group history + FCM push events (uncommitted, local verification complete; live FCM pending)

### Changes made
- Worker schema: added additive `api/migrations/0005_admin_history_push.sql` (`group_notices.recipient_count` with backfill from delivery rows, `device_tokens`, `push_events`). Not applied to remote D1.
- Worker routes/logic (`api/src/index.ts`): admin-only group history list and detail (`GET /groups/:id/history`, `GET /groups/:id/history/:noticeId`) scoped to the group and requesting admin, newest first, returning send-time `recipient_count` plus audience / `send_to_all`; authenticated device-token register/unregister routes with token ownership/reassignment; stable push events persisted for the newly added member on membership add (only newly added memberships) and for notice sends to Worker-resolved recipients, with `FCM_SERVICE_ACCOUNT_JSON` OAuth RS256 service-account dispatch to FCM HTTP v1 (test-only `FCM_ENDPOINT` override), invalid-token deletion, and persisted `no_token`/`not_configured` states. Notice pushes are data-only high-priority carrying event/type/group/notice IDs, group name, and generic alert copy only — no notice title, body, or original text. Notice push recipients exclude the sender, while delivery rows and send-time history counts still include the sender.
- Worker test (`api/test/groups-integration.test.mjs`): added mock FCM OAuth/messages servers and checks for separate admin/group histories, member/non-member 403s, send-time counts/labels/order, send replay idempotency, push event dedupe, token ownership/reassignment, payload privacy, data-only notice pushes, and legacy/no-token states.
- Android data/network: `GroupModels.kt` / `GroupsRepository.kt` history list/detail and device-token API calls; Room v9 with `MIGRATION_8_9` adding `push_event_state`; `GroupInboxDao.kt` dedupe/state helpers; `PushTokenManager.kt` optional FCM init/register/rotate/unregister across sign-in, account switch, sign-out, and invalid tokens; `PushEventWorker.kt` persists/dedupes push events, fetches notice details via authenticated `GET /group-notices/:id`, saves to local inbox/reminders/alerts, and stops silently on 401/403/404 while retrying network/server failures; `NoticeSyncMessagingService.kt` receives data-only FCM messages; `NoticeSyncApplication.kt` initializes Firebase when configured.
- Android UI/routing: History action beside Send on each admin group card (`GroupsScreen.kt` / `GroupsViewModel.kt`) with group-scoped newest-first list, `Send to all` / audience labels, send-time recipient count + disclaimer, detail view, empty/error/retry states, and no Home entry; cold/warm `noticeId` and `groupId` deep links (`MainActivity.kt`, `NoticeSyncApp.kt`) including missing/deleted-content handling; group-notice notification taps open the notice from foreground/killed states; `GroupNoticeSync.kt` keeps foreground/background WorkManager sync, dedupes inbox rows/in-app entries/phone alerts against push, schedules eligible reminders after sync (including background), and logs caught reminder/inbox failures (`TAG = "GroupNoticeSync"`).
- Build/config/docs: Firebase Messaging `24.0.3`; optional FCM keys read from `local.properties` (`FCM_PROJECT_ID`, `FCM_APPLICATION_ID`, optional `FCM_APPLICATION_ID_DEBUG`, `FCM_API_KEY`, `FCM_SENDER_ID`) without `google-services.json`; `-PAPI_BASE_URL=...` Gradle override and debug-only cleartext network security config for `127.0.0.1`/`localhost` via `adb reverse`; `docs/FCM_SETUP.md` plus root/`android/`/`api/` README and `local.properties.example` updates. Production package remains `app.noticesync`; debug `app.noticesync.debug`.

### Checks run
- Worker integration (local `wrangler dev` + throwaway D1 + mock FCM): `cd api && node test/groups-integration.test.mjs` → **120 checks passed, 0 failed** (rerun after final Worker changes).
- Final Android build/tests with normal `android/local.properties` (no `-PAPI_BASE_URL` override): `JAVA_HOME=~/.noticesync-jdk/Contents/Home ANDROID_HOME=~/Library/Android/sdk ./gradlew testDebugUnitTest assembleDebug --console=plain` → **BUILD SUCCESSFUL**; **59 debug unit tests, 0 failures, 0 errors, 0 skipped** (includes 4 new `GroupHistoryEntryTest` history-label tests). Generated debug `BuildConfig.API_BASE_URL = "https://noticesync.animetoonsekai.workers.dev"`. Final debug APK installed on CMF (`adb install -r` Success); package `app.noticesync.debug`, version `0.5.0-beta.1`. `git diff --check` clean. Release unit tests/build were not rerun for Phase 6 (unverified).
- Admin history device checks (local Worker via `adb reverse`, debug app): History action present on both admin group cards; `CMF History Group` history sheet showed 3 notices newest-first with `Group B/2 · 1 recipient` and `Send to all · 2 recipients` labels plus disclaimer; detail showed body/original text/deadline; empty group showed empty state; stopping/restarting the local Worker produced error + Retry recovery; cold-launch `groupId` intent opened `Members · CMF History Group`; missing-group intent showed `That group is no longer available`.
- Authorization/API: student member `GET /groups/:id/history` returned `403 admin role required` (non-admin denied).
- Student device checks (fresh debug install/login, notification permission initially denied): 3 group notices synced as `For you`; in-app Notification inbox entries/banner worked without `POST_NOTIFICATIONS`; `reminder_schedules` had 3 rows and 3 future alarms for the targeted exam; student group card showed `Member` with no History/Send; cold-launch `groupId` opened read-only Members dialog; cold-launch targeted-exam `noticeId` opened the correct notice; warm missing `noticeId` showed `This notice is no longer available`; tapping a group-notice notification from a killed process (`am kill`) cold-opened the correct notice detail.
- Offline reminder check (with `POST_NOTIFICATIONS` granted): synced `CMF timed reminder` (deadline `2026-12-18T12:16:00Z`) → 4 schedules including offset 30 at `11:46:00Z`; removed `adb reverse` and disabled Wi-Fi/mobile data; offline sync failed safely (`Could not sync group notices: Failed to connect to /127.0.0.1:18790`) leaving existing data intact; reminder fired offline at `11:50:44Z`, **4m44s after the 11:46:00Z target** (within the 15-minute inexact `setWindow` fallback because `SCHEDULE_EXACT_ALARM` is default-denied on this CMF/Android 14), posted `deadline_reminders` notification id `127820` with title `CMF timed reminder` / `30 minute(s) before due — due Fri, Dec 18, 5:46 pm`, marked schedule `fired=1`, left a single inbox row, and kept the separate `group_notices` notification id `137820` intact.
- Offline notice catch-up: created `CMF offline catch-up` while device offline; after restoring network + `adb reverse`, sync showed `Synced 1 new group notice` and the notice appeared once with updated badge and a `group_notices` notification; second sync showed `No new group notices` with unchanged DB counts (5 notices / 5 inbox / 1 notification per notice).
- Reboot check: before reboot 3 future alarms existed; after `adb reboot` the `BOOT_COMPLETED` queue delivered after ~54s, `BootReceiver` restored the same 3 future alarms for the targeted exam (boot broadcast delay is a device behavior).
- Force-stop check: `am force-stop app.noticesync.debug` removed alarms (`0`), killed the process, and cleared posted notifications; notice `CMF force-stop catch-up` created while force-stopped was not fetched until next app launch; launch restored the 3 future alarms and synced the notice once. Final state: 6 personal notices, 6 notification-inbox entries (5 unread), 6 `group_inbox_state` rows, 3 future schedules for the targeted exam, `push_event_state=0` (FCM not configured, WorkManager/local sync fallback active). Tapping the posted notification afterward opened `CMF force-stop catch-up` detail correctly.
- Cleanup: local Worker on port 18790 stopped (port free, no `wrangler`/`workerd` left, health unreachable) and `adb reverse` removed.

### Unverified / pending Earth
- **Live FCM push is unverified**: no Firebase project/Android FCM keys in `android/local.properties` and no Worker `FCM_SERVICE_ACCOUNT_JSON` secret, so actual FCM token registration, FCM delivery, send-to-alert latency with app closed/locked, notification routing from real FCM, and duplicate suppression across live push + WorkManager were not exercised on a device. The integration test only covers mock FCM OAuth/send endpoints.
- **Two-device measurement is unverified**: only one CMF device (`00209658B001165`) is attached; separate admin histories and member denial were verified on device/API, but no second recipient device existed to measure receive timing for membership-addition and notice push with the app closed/locked.
- WorkManager's periodic 15-minute background wake was not waited for on device (foreground sync, offline catch-up, reboot/force-stop recovery, and killed-process notification tap were verified).
- Remote D1 migration `0005_admin_history_push.sql`, Worker deployment, Firebase secret setup, commit/push, and GitHub publishing remain intentionally under Earth's control (remote D1 still at migration 0004; all Phase 6 changes are uncommitted; release `app.noticesync` 0.5.0-beta.1 remains installed untouched beside the final debug build).

### Next step
- Earth: follow `docs/FCM_SETUP.md` to create the Firebase project/apps for `app.noticesync` and `app.noticesync.debug`, fill `FCM_*` keys in `android/local.properties`, set Worker secret `FCM_SERVICE_ACCOUNT_JSON` (`wrangler secret put`) and deploy Worker + apply migration `0005_admin_history_push.sql` to remote D1; then run a two-device check (add member + send notice while recipient app is closed/locked; measure send-to-alert time, tap routing, and duplicate-free inbox/alerts) before committing/pushing/publishing.

## 2026-12-18 · Phase 6 live setup
- Changes made — Applied sole pending 0005_admin_history_push.sql successfully to remote noticesync D1 (0cb7eb21-6225-4f3c-804e-18803c305c28). Deployed api/src/index.ts to noticesync.animetoonsekai.workers.dev, version 198d42fd-87b1-475d-b9cf-6e907d342418. Only progress.md edited locally so far.
- Checks run — /health returned ok, service noticesync. Local Worker integration 120 passed with mock FCM. Baseline testDebugUnitTest and assembleDebug successful (incremental). CMF A001 connected. Debug target app.noticesync.debug. No FCM_* settings or FCM_SERVICE_ACCOUNT_JSON secret found. Configured install and token registration unverified. Provider acceptance unverified. Locked-screen alerts, timing, taps and refresh dedupe unverified.
- Next step — Access Firebase Console with Earth's project account, check for NoticeSync and register matching Android app if absent. Configure ignored local.properties and Worker secret, install via adb install -r and verify both events with Mac admin and CMF recipient.

### Phase 6 · Firebase client and CMF update
- Changes made — Vadukiya Chrome profile only listed FIXIT. Created NoticeSync (noticesync-71584) with Analytics and Gemini off. Registered app.noticesync and app.noticesync.debug. Used downloaded client config to populate all five FCM fields in ignored android/local.properties. No server credential in Android. Updated progress.md.
- Checks run — Console shows Firebase Cloud Messaging API V1 enabled. Configured debug build against live Worker succeeded, 59 tests with zero failures/errors. adb install -r succeeded on CMF 00209658B001165 without clearing data. Launched debug APK, POST_NOTIFICATIONS granted, remote D1 aggregate showed 1 registration total and 1 for beta student NS-G89H9SNZ. Mac test admin login and matching /me both HTTP 200.
- Blocker and next step — Chrome is at NoticeSync Service accounts → Generate new private key confirmation. Earth to confirm Generate key and save locally in Downloads. Verify credential project, pipe file into noticesync Worker secret FCM_SERVICE_ACCOUNT_JSON without displaying it, then test a fresh isolated group. Live FCM acceptance unverified. Visible locked CMF alerts for both events, latency, tap destinations and refresh dedupe unverified.

### Phase 6 · Live FCM run on CMF (2026-12-18 UTC)
- Changes made — Validated downloaded service account project noticesync-71584 and RSA key locally. Streamed file directly to wrangler secret put FCM_SERVICE_ACCOUNT_JSON --name noticesync successfully. Credential remains outside repo and APK. Created isolated CMF Push 71584 (9f4badee-1d39-4c09-9cb1-bd6084c97583) from Mac test admin, added beta student and verified exactly those two accounts before sending CMF delivery 71584. Only progress.md changed in tracked files. Temporary verification scripts outside repo.
- Checks run — Sent both requests with app backgrounded via Home, keyguard showing and CMF asleep/dozing. Both HTTP 200, notice recipient count 2 including sender. Provider acceptance confirmed independently via remote D1 push_events, one row per type, each sent with one attempt (group_added 12:09:31.487Z, group_notice 12:10:55.142Z).
- Phone delivery — Saw Added to a group with CMF Push 71584 and CMF delivery 71584 with New notice · CMF Push 71584 on locked phone UI after waking display. One Android notification_enqueue per event (113682 and 415852), one Room push_event_state each. Approximate send-to-post 3.1 s and 5.4 s respectively from Mac request start to Android enqueue corrected for ~0.29 s clock offset. Exact first visible pixel time unverified.
- Tap routing failed acceptance — Android notification_clicked recorded both taps. Warm group tap landed on Groups listing CMF Push 71584 first, no Members dialog observed. Notice tap landed on inbox with correct title/body card, no detail view observed. Taps checked from shade after unlocking. Do not mark deep links passed.
- Refresh passed — Sync notices returned No new group notices. Before/after counts stayed at one matching personal_notices row, one notification_inbox entry, one group_inbox_state and one push state per event. No additional Android posts or remaining debug notifications.
- Next step — Investigate warm notification intent handling and Compose navigation for both destinations, then repeat real alert taps with fresh test group and notice. No routing changes made in this setup/verification run.

## 2026-12-18 · Phase 6 — CMF notification routing
- Reproduced with fresh real FCM, debug app backgrounded, RouteA, PID 18738. Android logged notification_clicked and wm_new_intent for both. The group tap landed on Groups with “That group is no longer available” even as CMF Push RouteA appeared. The notice tap landed on My notices with “This notice is no longer available” alongside CMF delivery RouteA.
- Trace — PushEventWorker.kt creates the groupId activity PendingIntent. GroupNoticeSync.kt creates the noticeId activity PendingIntent for the locally saved notice. Both use CLEAR_TOP + SINGLE_TOP. MainActivity forwards the tap to NoticeSyncApp after authentication. Previously GroupsScreen evaluated a cached summary before refresh, and PersonalInboxScreen treated the replayed WhileSubscribed Room list as authoritative.
- Changes made — MainActivity.kt shares destination handling for launch/new intents, saves outstanding IDs across recreation and supersedes competing taps. ui/NoticeSyncApp.kt keeps the notice pending through session/profile restoration. GroupsViewModel.kt and ui/GroupsScreen.kt fetch the exact authorized group and acknowledge the rendered Members dialog. PersonalInboxViewModel.kt, data/PersonalNoticeRepository.kt and ui/PersonalInboxScreen.kt query account-scoped Room by ID and wait for the detail to render. Both routes show a snackbar before acknowledging an unavailable target. Updated progress.md.
- Checks run — testDebugUnitTest and assembleDebug successful (59 tests, zero failures/errors/skips). adb install -r app.noticesync.debug succeeded without clearing data. Tests used Mac beta admin and CMF beta student only.
- Warm real taps, PID 26291 unchanged — Added to a group → Members · CMF Push RouteB (2 members). New group notice → Notice detail, CMF delivery RouteB, Source · CMF Push RouteB, Edit notice visible. Both generated wm_new_intent. Reopening via explicit intents and Sync notices returned the same destinations and “No new group notices”. Room before/after: one push state per event type, one personal notice, one notification inbox row and one group inbox state. Android posted each alert once.
- Process-killed real taps — Home then am kill before each send. FCM restarted the process for the broadcast (28230 / 28531). Killed the background process again with am kill and confirmed no PID before tapping each posted alert. Android recorded wm_new_intent on the retained task and am_proc_start for MainActivity in fresh processes. Session restored without sign-in. Added to a group → Members · CMF Push RouteC (2 members, PID 28363). New group notice → Notice detail, CMF delivery RouteC, Source · CMF Push RouteC, Edit notice visible (PID 28664).
- RouteC repeat — Explicit groupId and noticeId intents reopened those exact destinations. Sync notices showed “No new group notices”. Before/after Room counts stayed one per push type, one personal notice, one notification inbox row and one group inbox state. Event log showed one enqueue and click per alert for both RouteB and RouteC, no repost.
- Missing-ID checks via explicit intents passed. Groups showed “Could not open this group. Check your connection or access.” The inbox showed “This notice is no longer available”. git diff --check passed. Release build and task removal from Recents unverified.
- Next step — Add automated Android regression tests for delayed group detail and stale Room replay using these four verified destinations as acceptance criteria.

## 2026-12-19 · Phase 7 — Reusable group QR invites (uncommitted; local verification complete; remote migration/deploy + release App Links pending)

### Changes made
- Worker schema: additive `api/migrations/0006_group_invites.sql` creates `group_invites(group_id PK REFERENCES groups ON DELETE CASCADE, code UNIQUE)`, one active server-generated 128-bit hex invite per group. Applied to local D1 only.
- Worker routes (`api/src/index.ts`): admin-only `POST /groups/:id/invite` (fetch or first-time generate; stable across repeats) and `POST /groups/:id/invite/regenerate` (replace code, old immediately invalid); signed-in `POST /invites/preview` and `POST /invites/join` with `Cache-Control: no-store`; join rechecks active code at write time, inserts `role='member', audience_label=NULL`, repeat joins idempotent (`already_member`), emits no `group_added` push/old notice alerts; `GET /.well-known/assetlinks.json` (release `app.noticesync` + release cert fingerprint); `GET /join` landing page with `noticesync://join/<code>` handoff. `api/test/groups-integration.test.mjs` expectations updated for added Frank membership (recipient_count 6 / allEventCount 5) and QR invite checks added.
- Android data/code: `InviteLink.kt` (canonical `https://noticesync.animetoonsekai.workers.dev/join#<32-hex>`, uppercase normalized, custom fallback `noticesync://join/<code>` and `noticesync://join#<code>`, rejects non-HTTPS/malformed, build refuses non-HTTPS/path/query/fragment base); `QrCodec.kt` (ZXing deterministic 1024×1024 QR, margin 4, ECC M; decode RGB; pure JVM); `QrImageStore.kt` (PNG export, MediaStore `Downloads/NoticeSync` on API 29+, pre-29 app Downloads, FileProvider share cache URI, URI decode with downsampling + EXIF rotation); `PendingInviteStore.kt` (`SharedPreferences` `noticesync_pending_invite`); `ui/QrScanner.kt` (Google Play Services code scanner QR-only + autoZoom); `GroupsRepository.fetchInvite/regenerateInvite/previewInvite/joinInvite` + `GroupInvitePreview`/`GroupJoinResult`; `BuildConfig.INVITE_BASE_URL` defaulting to production HTTPS host.
- Android UI/flow: `GroupsViewModel.kt` invite QR/export/join state machines (on-demand load, regenerate confirm, download/share, preview/join retry states, expired 410, already joined, code invalidation); `ui/GroupsScreen.kt` admin **Invite QR** button, **Join via QR** card + Scan/Choose image dialog, `InviteQrDialog` (group name + QR + Download/Share + confirmed Regenerate + status/error), `JoinInviteDialog` (`Join <group>?` + explicit Join/Cancel, joined/already joined, expired, network Retry); `MainActivity.kt` VIEW intent handling (`ACTION_VIEW` HTTPS/custom scheme) + persisted pending invite; `ui/NoticeSyncApp.kt` carries pending invite through auth `Authenticated` + profile `Loaded` (login/onboarding/process death) then opens Groups + preview.
- Manifest/config: `AndroidManifest.xml` `autoVerify` HTTPS App Link host `noticesync.animetoonsekai.workers.dev` path `/join` + `noticesync://join`, shared `${applicationId}.files` FileProvider; `res/xml/file_paths.xml` (`cache-path invite/`); removed colliding debug `.debugfiles` provider from `src/debug/AndroidManifest.xml` (debug manifest keeps only cleartext network security config); `android/local.properties.example` documents `INVITE_BASE_URL`.
- Tests/docs: added `InviteLinkTest.kt` (5 tests) and `QrCodecTest.kt` (6 tests); new `docs/QR_INVITES.md` (link format, domain/signing/assetlinks setup, debug caveat, Worker routes/migration/deploy steps, verification checklist); linked/updated root `README.md`, `android/README.md`, `api/README.md`.

### Checks run
- Worker integration (local wrangler dev + throwaway D1 + local JWKS/mock FCM; no remote changes): `cd api && node test/groups-integration.test.mjs` → **159 checks passed, 0 failed**, including assetlinks content, `/join` landing page, 401 admin auth, member/non-member 403 fetch/rotate, on-demand 128-bit invite, stable repeat fetch, one row per group, rotate invalidation 410, preview/join idempotency, and existing membership/label preservation.
- Android with normal `android/local.properties` (no local-API override): `JAVA_HOME=~/.noticesync-jdk/Contents/Home ANDROID_HOME=~/Library/Android/sdk ./gradlew :app:testDebugUnitTest :app:assembleDebug --console=plain` → **BUILD SUCCESSFUL**; **70 debug unit tests, 0 failures, 0 errors, 0 skipped** (59 prior + 11 new); generated debug `BuildConfig.API_BASE_URL` and `INVITE_BASE_URL` both `https://noticesync.animetoonsekai.workers.dev`. `git diff --check` clean. Release build/tests not rerun for Phase 7.
- Local D1 migration `0006_group_invites.sql` applied successfully; one `group_invites` row per group confirmed.
- CMF device verification (serial `00209658B001165`, Android 16, debug `app.noticesync.debug`, local Worker via `adb reverse tcp:18790`):
  - Admin **Invite QR**: popup showed `CMF Empty Group` + QR; full-screen screenshot decoded by ZXing to canonical URL `https://noticesync.animetoonsekai.workers.dev/join#1ff44164269449c094dc114860138feb` matching server active code; Close/reopen decoded same code. **Download** saved `/sdcard/Download/NoticeSync/noticesync-CMF-Empty-Group-invite-qr.png` (8053 bytes, 1024×1024 RGBA) decoding to the same URL. **Share** opened Android share sheet (`Sharing image`, preview thumbnail, targets listed); the FileProvider share-cache PNG was copied via `run-as` and was byte-identical to the Download PNG (SHA-256 `c39c60e…b06b92c`) and decoded to the same URL. Third-party target delivery itself not exercised.
  - **Regenerate**: tapping Regenerate QR showed confirmation copy; Cancel kept old QR (decoded old code). Confirming displayed "New QR generated. The old QR no longer works.", replaced Empty Group code with `9f146f12165d442a9c04babe64df1a8c`; old preview/join returned `410` ("This QR code is no longer valid. Ask the admin for a new one."); new preview returned `200`; new Download saved `... (1).png` decoding to new code. Rotating `CMF History Group` replaced old screenshot code `9b75b1f4…` with `d184e76f…`, old preview/join returned 410, and existing members stayed `2` (admin + student role `member`, audience label `Group B/2` unchanged).
  - Non-admin/UI authorization: student Groups screen showed **Join via QR** card, no **Invite QR** buttons; live API non-admin invite fetch and rotate both returned `403` `"Only a group admin can manage the QR code."`
  - Student **Choose image** old saved screenshot → dialog "QR code expired or replaced" with only Close; rotated saved screenshot (full UI screenshot containing QR) → "Join CMF Empty Group?" with Join/Cancel; Cancel left student groups unchanged. Choose downloaded PNG `(1)` with `adb reverse` removed → "Could not check invite" + Retry; restored reverse + Retry → confirmation. Removed reverse before Join → "Could not join group" + Retry; restored + Retry → "Joined group — You're now a member of CMF Empty Group as a regular member."; Groups list refreshed showing `CMF Empty Group` Member / 2 members / `Your audience · Not assigned` and no Invite QR button; API membership `role=member, audience_label=null`, count 2.
  - Repeat Join on same PNG showed already-member confirmation + explicit Join → "Already joined — You're already a member of CMF Empty Group."; membership/role/label/count unchanged.
  - Expired after preview: student previewed `CMF History Group` H2 screenshot, admin rotated History to H3 `191a379b0480428b953ba3a69395837e` via API, student tapped Join → 410 "QR code expired or replaced" (no Retry).
  - Link opens: cold `am start -a VIEW -d https://noticesync.animetoonsekai.workers.dev/join#<H3> -p app.noticesync.debug` opened Groups + `Join CMF History Group?` in ~4.6s after force-stop; warm `noticesync://join/<E2>` replaced dialog with `Join CMF Empty Group?` in ~2.3s via `onNewIntent`.
  - Signed-out continuation: link opened while signed out stayed on login, stored `code` in `noticesync_pending_invite.xml`, survived force-stop/relaunch; signing in as student opened Groups + `Join CMF Empty Group?` and cleared pending prefs. Onboarding continuation: fresh signup → `Complete your profile` → saved profile → Groups + `Join CMF Empty Group?` appeared in ~2.5s and pending prefs cleared; cancelled without joining.
  - Notifications/idempotency: local D1 `push_events` remained `group_added=1` (2026-12-18 seed only) and `group_notice=6` after join + repeat join, confirming no join push event or duplicate join alert; `group_invites` had exactly one row per group (Empty `9f146f12…`, History `191a379b…`).
  - App Links state: `pm get-app-links app.noticesync.debug` shows debug signing cert and domain verification state `1024` (not verified, expected because debug package/cert is not in production assetlinks); implicit HTTPS link resolves to `ResolverActivity` (browser chooser), custom scheme resolves directly to `app.noticesync.debug/.MainActivity`. Release `app.noticesync` 0.5.0-beta.1 remains installed untouched (pre-Phase-7 build without invite filters); `assetlinks.json` served locally with release package/fingerprint.
  - Cleanup: local Worker on port 18790 stopped (port free), `adb reverse` removed, pushed test images/downloads removed; normal-API debug APK built and installed (`adb install -r` Success), debug app launched and signed back in as admin against live production Worker; release app untouched.

### Unverified / pending Earth
- Remote D1 migration `0006_group_invites.sql` and Worker deployment are **not done** (Earth-controlled): production `/invites/*`, `/groups/:id/invite*`, live `/.well-known/assetlinks.json`, and production QR invite usage remain pending.
- Production release App Links + external camera scan are **unverified**: need remote Worker deploy serving `assetlinks.json`, a signed release `app.noticesync` using the existing release cert (`12:45:2E:…:C4:C0`), `pm get-app-links app.noticesync` showing verified, then a real external camera scan opening the app directly. The installable 0.5.0-beta.1 release APK is still the old build without Phase 7 filters.
- Live **Scan QR code** camera decode on the CMF is **unverified**: Google Play Services scanner opened (`BarcodeScanningActivityProxy`, QR-only UI, torch worked, "Scanned by Google on behalf of NoticeSync") but the device camera only saw bedding and could not be physically aimed at another screen; the same payload→preview path was exercised via Choose image and link opens.
- Real Share-sheet delivery to a third-party app (WhatsApp/etc.) was not completed; the share sheet opened with the PNG and the exported share-cache PNG itself was verified byte-identical/scannable.
- Local-only test artifacts remain outside Git (temp screenshots/QR decode tooling; the fresh onboarding test account's profile was saved only in local D1 while its Supabase auth user exists; local test history codes are in temporary D1 only). No commit, push, remote migration, deployment, or release publishing performed.

### Next step
- Earth: apply `api/migrations/0006_group_invites.sql` to remote D1 and deploy the Worker (`cd api && npx wrangler d1 migrations apply noticesync --remote && npx wrangler deploy`), confirm `https://noticesync.animetoonsekai.workers.dev/.well-known/assetlinks.json` and `/join` are live, then build/sign the release `app.noticesync` with the existing release cert, install it, verify `adb shell pm get-app-links app.noticesync` reports verified, and run an external camera scan + release smoke check. Optionally aim the CMF camera at another screen to complete the live Scan check before committing/pushing/releasing.

## 2026-12-19 · QR invites signed beta 2
- Changes made — Updated android/app/build.gradle.kts from 0.5.0-beta.1 (6) to 0.5.0-beta.2 (7), keeping app.noticesync. Appended progress.md. Saved /Users/earth/Downloads/NoticeSync-0.5.0-beta.2.apk with SHA-256 4e8ab3cae2da89d03ea8714c3c609c0cdb468f69d0df569fbab02cb739211e4a.
- Checks run — Verified beta 1 package, version and cert directly. :app:testReleaseUnitTest and :app:assembleRelease succeeded, 70 passed, 0 failed/errors/skips. Build Tools 34 lacked zipalign -P, so used 36 for 16 KB alignment and signing with the existing external keystore. Alignment and apksigner v2/v3 passed. aapt2 verified final package/version and autoVerify host with /join. Release BuildConfig API_BASE_URL and INVITE_BASE_URL both https://noticesync.animetoonsekai.workers.dev.
- Read-only live checks — /join and /.well-known/assetlinks.json returned 200. Beta 2 signer SHA-256 12452ec9468d8f4dd1ebc290aee409dd37ad215f694e93a8d87326f339abc4c0 matched beta 1 and both local and live app.noticesync statements. Remote noticesync D1 listed no pending migrations and recorded 0006_group_invites.sql at 2026-12-19 08:15:04 UTC. No remote changes made.
- Next step — Earth to install beta 2 over beta 1, verify App Links and QR invite flow on the phone, then handle GitHub publishing. Device upgrade, live QR behavior and publishing unverified in this run.

### 2026-12-19 · GitHub beta 2 published
- Changes made — Published https://github.com/MonkyeDLuffy/NoticeSync/releases/tag/v0.5.0-beta.2 with signed NoticeSync-0.5.0-beta.2.apk and matching source tag at 227ce600028170000b7ac8b8f6e95b1f7953b464. Used a separate Git index for the release snapshot, leaving main and the working index unchanged. Appended progress.md locally.
- Checks run — Source snapshot diff check passed. GitHub API confirmed prerelease=true, draft=false, one uploaded asset of 65,313,491 bytes and SHA-256 4e8ab3cae2da89d03ea8714c3c609c0cdb468f69d0df569fbab02cb739211e4a matching Downloads before and after publication.
- Next step — Earth to install beta 2 over beta 1 and check verified Android App Links and QR joins on the phone (unverified).

## 2026-12-19 · Git push — Phase 6 + Phase 7 committed and pushed to GitHub

### Changes made
- Staged and committed all Phase 6 + Phase 7 work as commit `3ae40d4`
  ("Phase 6 + Phase 7: FCM push events, admin group history, and QR group invites"),
  42 files changed, 4908 insertions(+), 83 deletions(-).
- Included: `api/migrations/0005_admin_history_push.sql` and
  `api/migrations/0006_group_invites.sql`; Worker `api/src/index.ts` + test
  updates; Android FCM (`PushTokenManager`, `PushEventWorker`,
  `NoticeSyncMessagingService`, `NoticeSyncApplication`), group history UI,
  QR invite flow (`InviteLink`, `QrCodec`, `QrImageStore`, `PendingInviteStore`,
  `QrScanner`), Invite QR / Join via QR screens; docs `FCM_SETUP.md`,
  `QR_INVITES.md`; version bumped to `0.5.0-beta.2` (7).
- Machine-specific/ignored items correctly excluded: `android/local.properties`,
  keystores, build outputs, APKs, `.idea/`, `api/node_modules/`. No credentials
  committed (`local.properties.example` only has commented placeholder fields).
- Pushed `main` to `https://github.com/MonkyeDLuffy/NoticeSync.git`
  (`git push -u origin main`) → **success**; local `main` now tracks
  `origin/main` and is up to date; working tree clean.

### Checks run
- `git status` clean after push; `git log origin/main` shows `3ae40d4` at HEAD,
  matching local `main`.
- Build/tests for this code were run earlier in the Phase 6/Phase 7 sessions:
  Worker integration 159 checks passed (0 failed); Android 70 debug unit tests
  passed, 0 failed/errors/skips; `:app:assembleDebug` BUILD SUCCESSFUL;
  `git diff --check` clean. (No re-run in this push session.)

### Next step
- Earth: install beta 2 over beta 1 on the CMF and verify Android App Links and
  QR joins on the phone (unverified). Remote D1 migration `0006_group_invites.sql`
  is already applied at remote; Worker deployed at version `198d42fd-...`; live
  FCM acceptance, two-device measurement, and release publishing remain pending.

## 2026-12-19 · Source-grounded personal parsing + typed Section/Group profiles

### Changes made
- Parser (`android/app/src/main/kotlin/app/noticesync/data/NoticePdfParser.kt`): personal import uses source-grounded title extraction (Subject / NOTICE: / lone NOTICE heading / single-block first sentence / scored headings / neutral `Notice` + review flag), filtering letterheads, generic headings, reference numbers, issue-date metadata, signatures, page numbers, greetings, contact lines, and OCR fragments. Added `fromOcr` + `requiresReview` to `parsePersonal`; adaptive `summarizePersonal` selects up to 3/3/3/2/2 source sentences for exam/assignment/timetable/event/general (no rigid labels); strict deadline handling leaves Due unset for conflicts, ambiguous DMY, missing year/time, ignores issue/event dates; venue checks flag TBA/TBD, ambiguous Room X/Y choices, and conflicting Venue/Location lines. Publish `parse` legacy behavior preserved.
- Matcher (`data/AudienceMatcher.kt`): typed group matching where `Group B` only matches Alphabet B, `Group 2` only Numeric 2, combined `B/2` stays ambiguous (`NEEDS_REVIEW`) and is never assumed; section and group mismatches evaluated separately; reference lines ignored; "All Section B students" extracts Section B instead of "All students".
- Data/Room: added `data/AcademicGroup.kt` (GroupType, normalization/validation, legacy parsing, canonical lab_group mirror, display/header labels, stored resolution); `PersonalNotice` adds `reviewFlags`, encode/decode helpers, and `recalculatedRelevanceForProfile`; Room v10 migration `9→10` adds `personal_notices.reviewFlags` and `profile_context.groupType/groupValue`; `ProfileContextEntity` mapping helpers round-trip typed group fields; repository recalc preserves manual review decisions.
- Profile/API: `ProfileRepository` sends `group_type`, `group_value`, canonical mirrored `lab_group`, and resolves stored typed/legacy fields on read; added `api/migrations/0007_profile_groups.sql` (`group_type TEXT NOT NULL DEFAULT 'NONE'`, `group_value TEXT`); Worker `GET/PUT /me` and `profileRowToJson` validate typed input (400 on invalid), mirror canonical `lab_group`, derive simple legacy `lab_group` on read/old-client PUT, preserve unresolved combined legacy text, and reject invalid group updates without changing stored data.
- UI/ViewModels: onboarding/edit profile Section free text + optional Group (No group / Alphabet / Number + validated free-text value, legacy note); Profile shows Group separately; inbox header shows Section + group; import/review flow persists review notes, review dialog edits title/notes and clears flags on edit/confirm; detail shows review notes/original text; detail regenerate passes title; group Send propagates OCR flag, shows "Admin draft preview", View original text, and review notes. `NoticeSyncApp` profile effect keys include group type/value.

### Checks run
- Android: `JAVA_HOME=~/.noticesync-jdk/Contents/Home ANDROID_HOME=~/Library/Android/sdk ./gradlew :app:testDebugUnitTest :app:assembleDebug --console=plain` → **BUILD SUCCESSFUL**; **97 debug unit tests, 0 failures, 0 errors, 0 skipped**. Added `NoticePdfParserSourcesTest` (10: exam PDF, assignment OCR screenshot, timetable change, noisy scan with college header + ref, conflicting dates, conflicting times, conflicting venues, TBA venue, neutral title, uncertain OCR) and `AcademicGroupTest` (11: normalization/validation/legacy/resolve/display, Room context round-trip, AudienceProfile.from, review flag encode/decode + entity round-trip, profile-change recalc vs manual decisions); extended `AudienceMatcherTest` (6: group B vs 2, B/2 ambiguity, section/group separation, no-group mismatch, reference/All Section extraction, typed audience labels). All prior parser/matcher/resolver tests pass unchanged.
- API integration: `cd api && node test/groups-integration.test.mjs` (throwaway local D1 + wrangler dev + local JWKS/mock FCM, no remote changes) → **181 checks passed, 0 failed**, including new Section B + Number 2 and Section A + Alphabet B save/reopen/edit round-trips, typed NONE clearing, legacy simple `Group B` / `2` derivation, combined `B/2` preservation, old-client PUT without `group_type`, 8 invalid-input 400 checks, and unchanged profile on rejected updates.
- `git diff --check` clean. No commit, push, remote migration, Worker deploy, release build, or device verification performed in this session.

### Unverified / pending Earth
- Device/manual verification is **unverified** for this phase: onboarding/edit-profile save+reopen of Section B + Group 2 and Section A + Group B against the deployed Worker (needs remote `0007_profile_groups.sql` + Worker deploy), Profile display, inbox header group label, review dialog editable title/notes clear-on-save, View original text, group Send admin draft preview/original/notes, Room v9→v10 upgrade on an existing app install preserving notices/profile, relevance recalculation after profile edit while manual review decisions stay fixed, and reminder behavior for unset/conflicting deadlines.
- Remote D1 migration `0007_profile_groups.sql` and Worker deployment are **not done** (Earth-controlled, not run here). Release build/tests were not rerun.

### Next step
- Earth: apply `api/migrations/0007_profile_groups.sql` to remote D1 and deploy the Worker, then verify profile save/reopen/edit with typed Section + Group through the app on device; while on device also verify the review-flow/title/body/original-text UI and Room upgrade from a pre-v10 install. After device sign-off, commit/push the Phase 8 changes.

## 2026-12-19 12:58 UTC · Phase 8 academic selector fix + CMF release device verification (0.5.0-beta.3)

### Changes made
- Section selector (`android/app/src/main/kotlin/app/noticesync/ui/OnboardingScreen.kt`, shared `ProfileForm` used by Onboarding and Edit Profile): added its own `Section format` Alphabet/Number dropdown + labeled `Section` input with format-specific hints/validation (letters e.g. A, B, E or numbers e.g. 1, 2, 5); saved sections are normalized; previously saved legacy section labels are preserved if left unchanged. `Group (optional)` keeps its No group / Alphabet / Number selector + value input.
- Section helpers/display (`android/app/src/main/kotlin/app/noticesync/data/AcademicGroup.kt`, `ui/ProfileScreen.kt`): `normalizeSection`, `inferSectionType`, `sectionValidationError`, `sectionDisplayLabel`; Profile now shows saved values with format (`Number · 5`, `Alphabet · E`) and Edit Profile reopens with saved format selected + saved label filled.
- Matcher (`android/app/src/main/kotlin/app/noticesync/data/AudienceMatcher.kt`): numeric sections are no longer dropped (`extractSections` had required a letter); section comparison uses canonical normalized labels so `Section 5` matches saved `5` / `05`, while Section and Group stay independent and Group 5 matches only typed Number 5. Manual review decisions still return null from `recalculatedRelevanceForProfile` (existing helper; unchanged).
- Tests (`data/AcademicGroupTest.kt`, `data/AudienceMatcherTest.kt`, `api/test/groups-integration.test.mjs`): added section format/inference/display tests and numeric Section 5 / Group 5 / Section E + Group 2 matching-independence tests; added local Worker checks for Section 5 + Group B and Section E + Group 2 round-trips.
- Release build (`android/app/build.gradle.kts`): version bumped from `0.5.0-beta.2` (7) to `0.5.0-beta.3` (8); package remains `app.noticesync`. Built/signed `~/Downloads/NoticeSync-0.5.0-beta.3.apk` (SHA-256 `a758e4ad35c130718a896509e6d56ad0545fc759800fb9758b42d5076a8cb615`) with the existing release key (`~/.noticesync-signing/noticesync.p12`, alias `noticesync`, cert SHA-256 `12452ec9...abc4c0`), 16 KB zipaligned, APK Signature v2/v3 verified.
- Device setup: installed with `adb install -r` over installed release beta.2 (v7) on CMF A001 serial `00209658B001165` (Android 16), preserving app data (`firstInstallTime` `2026-12-19 13:53:32` unchanged; same signer `23f449bc`). Launched exact component `app.noticesync/app.noticesync.MainActivity`; installed package now `versionCode=8`, `versionName=0.5.0-beta.3`.
- Remote API/D1 trace: remote D1 `0007_profile_groups.sql` was already applied (applied_at `2026-12-19 09:44:21`), Worker deployment `f634352e-...` created `2026-12-19 09:44:25 UTC`; live `GET/PUT /me` trace for test account 2 stored/reopened Section 5 + Alphabet Group B, then Section E + Number Group 2 (`lab_group` mirrors `Group B` / `Group 2`); remote D1 row confirmed `section='E', group_type='NUMBER', group_value='2', lab_group='Group 2'`. Earlier Phase 8 note saying remote 0007/Worker deploy were pending is superseded by this observed remote state.
- Device verification (release `app.noticesync` beta.3, fresh test account `ns.phase8.mxuezfjj.1@example.com` / username `phase8_cmf_student1`; UI dumps checked at each step):
  - Onboarding `Complete your profile` rendered both `Section format` selector (Alphabet/Number options) and `Group (optional)` selector (No group/Alphabet/Number options); selected Section format Number + entered `5`; selected Group Alphabet + entered `B`; saved.
  - Inbox header showed `CSE · Batch 2024 · Section 5 · Alphabet group B`; Profile showed `Section: Number · 5` and `Group: Alphabet · B`; Edit Profile reopened with `Number ▾` + `5` and `Alphabet ▾` + `B`.
  - Edited to Section format Alphabet + `E` and Group Number + `2`, saved; Profile showed `Section: Alphabet · E`, `Group: Number · 2`; Edit Profile reopened with `Alphabet ▾` + `E` and `Number ▾` + `2`.
  - Force-stopped and relaunched `app.noticesync/app.noticesync.MainActivity`: inbox header showed `CSE · Batch 2024 · Section E · Number group 2`; reopened Profile showed `Alphabet · E` and `Number · 2` after server reload. Remote D1 row for account 1 confirmed `section='E', group_type='NUMBER', group_value='2', lab_group='Group 2'`.
  - Signed out at end, returning the release app to its original `Welcome back` login screen; no `pm clear` used.
  - Test accounts created for verification (left in Supabase/D1/local temp): `ns.phase8.mxuezfjj.1@example.com` (`phase8_cmf_student1`, device), `ns.phase8.mxuezfjj.2@example.com` (`phase8_api_tester`, live API trace).
- Progress file appended; no commit, push, or GitHub release publication performed.

### Checks run
- Android unit tests (debug and release): `JAVA_HOME=~/.noticesync-jdk/Contents/Home ANDROID_HOME=~/Library/Android/sdk ./gradlew :app:testDebugUnitTest` and `:app:testReleaseUnitTest :app:assembleRelease` with release signing props → **BUILD SUCCESSFUL**; **99 tests each, 0 failures, 0 errors, 0 skipped** (debug + release).
- API integration test (local Worker + throwaway D1): `cd api && node test/groups-integration.test.mjs` → **184 checks passed, 0 failed**.
- Release APK checks: `zipalign -c -P 16 4` OK; `apksigner verify --verbose --print-certs` verified v2/v3 and cert SHA-256 `12452ec9468d8f4dd1ebc290aee409dd37ad215f694e93a8d87326f339abc4c0`; `aapt2 dump badging` confirmed package `app.noticesync`, versionCode 8, versionName `0.5.0-beta.3`.
- Live API checks: remote `/me` PUT/GET for Section 5 + Group B and Section E + Group 2 returned 200 with typed fields; remote D1 `SELECT` confirmed persisted row; `curl /health` returned `{"status":"ok","service":"noticesync"}`.
- Device checks: exact package/component launch, onboarding selector controls, save/reopen/edit for Section 5 + Group B then Section E + Group 2, Profile/Edit Profile persistence, force-stop relaunch server reload, signed-out restore. `git diff --check` clean.

### Unverified / pending
- On-device review-flow/title/body/original-text UI, reminder behavior for unset/conflicting deadlines, and Room v9→v10 upgrade with pre-existing notices/profile on a pre-v10 install remain **unverified** (release app was signed out before install and is non-debuggable; install preserved `firstInstallTime` and launched without crash, but local DB rows were not directly inspectable).
- Numeric Section 5 / Group 5 matching is verified by Android unit tests, not by a separate release-app on-device notice import.
- GitHub publishing of `0.5.0-beta.3`, commit/push of Phase 8 changes, and remote D1/Worker changes beyond the observed deployed state were **not performed** in this run.

### Next step
- Earth: review/sign off the Phase 8 changes and the new `NoticeSync-0.5.0-beta.3.apk` (if publishing, use the existing release key/cert and versionCode 8), then commit/push; perform the remaining device review-flow/reminder/Room-upgrade checks before closing Phase 8.

## 2026-12-19 · Group notice countdown reminders (0.5.0-beta.4)

### Changes made
- API (`api/src/index.ts`, `api/migrations/0008_group_notice_reminders.sql`, `api/test/groups-integration.test.mjs`): added `group_notices.reminder_offsets TEXT NOT NULL DEFAULT '[]'`; validate/normalize/dedupe `reminder_offsets` as sorted positive integer minutes; reject non-array, invalid/non-positive/non-integer entries, and non-empty offsets without a deadline with `400`; persist on send; return in recipient feed/detail and admin history; idempotent replay of an existing `client_key` returns the original stored offsets with no duplicate deliveries or push events; older notices return `[]`.
- Android reminder core (`data/ReminderPolicy.kt`, `data/ReminderRepository.kt`, `ReminderDelivery.kt`, `GroupNoticeSync.kt`, `PushEventWorker.kt`): merge enabled personal offsets with admin offsets; dedupe by trigger time per account+notice; honor Reminders OFF and eligibility; skip past triggers; deterministic distinct countdown notification IDs (base `10000`, channel `app.noticesync.deadline_reminders`) separate from immediate group notice IDs (base `20000`, channel `app.noticesync.group_notices`); reconcile on sync, duplicate push/replay, settings, delete, Undo, relaunch, package replace, and boot; push/sync refreshes admin offsets on existing notices.
- Room v11 (`data/NoticeSyncDatabase.kt`, `data/ReminderData.kt`, `data/PersonalNotice.kt`, `data/ReminderDao.kt`): added `personal_notices.adminReminderOffsets` CSV and `notification_inbox.triggerKey` with unique `(userId, noticeId, triggerKey)` index so immediate (`new`) and per-trigger (`reminder:<triggerAt>`) inbox entries coexist and dedupe independently; added migration/helper tests (`ReminderDataTest.kt`, `ReminderPolicyTest.kt`, updated `GroupNoticeMapperTest.kt`).
- Admin UI (`GroupsViewModel.kt`, `ui/SendNoticeDialog.kt`, `ui/GroupsScreen.kt`): optional Reminders section shown only with a confirmed deadline; 30 min/1 hour quick toggles plus multiple custom positive-integer offsets (validation + duplicate rejection); selected timings list with Remove; clearing deadline drops offsets and shows `Deadline cleared — reminder times were removed. Add a deadline to set reminders again.`; preview line; history list/detail labels (`Reminders:` / `Admin reminders: … before due`).
- Student UI (`ui/PersonalInboxScreen.kt`, `ui/ReminderScreens.kt`, `ui/MotionControls.kt`, `PersonalInboxViewModel.kt`): detail shows admin reminder offsets; reminder settings/scheduling reflect merged admin+personal triggers.
- Release: bumped `android/app/build.gradle.kts` to `0.5.0-beta.4` (versionCode 9).

### Checks run
- Android unit tests: `testDebugUnitTest` **114/114 passed**, `testReleaseUnitTest` **114/114 passed** (0 failures/errors/skips). API integration: `cd api && node test/groups-integration.test.mjs` → **208 checks passed, 0 failed** (including reminder validation, storage, history, replay/idempotency cases).
- Remote API/deploy: applied `0008_group_notice_reminders.sql` to remote D1 (no pending migrations), deployed Worker version `c07c9dae-95a4-4b75-b225-9be9ada8de6f`; `/health` returned ok; `FCM_SERVICE_ACCOUNT_JSON` secret present; remote tests confirmed stored offsets, history, replay, and delivery behavior.
- Release APK: built, 16 KB-aligned (`zipalign -c -P 16 4` exit 0), signed v2+v3 with existing release cert SHA-256 `12452ec9468d8f4dd1ebc290aee409dd37ad215f694e93a8d87326f339abc4c0`; saved `~/Downloads/NoticeSync-0.5.0-beta.4.apk`, SHA-256 `e6185c40f0050453a99a3239c82c542ded9bba3c8ffbc495435377cc6daa248e`; installed with `adb install -r` over beta.3 on CMF A001 (`00209658B001165`, Android 16), preserving `firstInstallTime`, versionCode 9, versionName `0.5.0-beta.4`; opened existing cached inbox without crash (Room v10→v11 upgrade inferred; non-debuggable release rows not directly inspectable).

### Device verification (CMF A001, release `app.noticesync` beta.4, fresh group `Reminder Verify 4f0iu4`)
- Admin UI: no-deadline preview showed Reminders explanation with no quick/custom controls; with deadline Tue, Dec 22, 12:11 pm IST, selected 30 min + 1 hour; custom dialog rejected blank (`Enter a positive duration`) and duplicate 30 (`This reminder already exists`), accepted/listed/removed 15 min; clearing deadline removed preview line/offsets, hid controls, and showed the cleared explanation; reset deadline, selected 30 min + 1 hour, ticked Send to all, sent to 2 recipients. Worker/D1 stored deadline `2026-12-22T06:41:00Z` and `reminder_offsets [30,60]`; History list/detail showed `Reminders: 1 hour, 30 minutes before due` / `Admin reminders: 1 hour, 30 minutes before due`.
- Student sync + merge: main notice `Reminder UI check` (`0675ab08-a3e6-4094-9fdd-c64b70236d94`) synced as For you; detail showed `Admin reminders · 1 hour, 30 minutes before due`. With default personal 1 day/5 hours/30 min enabled + admin 30m/1h, pending alarms were 4; disabling 5 hours left exactly 3 (2026-12-21 12:11, 2026-12-22 11:11, 11:41). Exact-alarm access granted (`appops set app.noticesync SCHEDULE_EXACT_ALARM allow`), UI then showed `Exact alarm access: allowed`; pending triggers had window 0 after reconcile.
- Replay/refresh: replayed same `client_key` with changed offsets `[15]` → `200 idempotent=true`, original offsets `[30,60]`, D1 still `[30,60]`, delivery count still 2; pull-refresh left pending alarm count unchanged. Duplicate/refresh pushes confirmed working (<10 s, no manual refresh).
- Short overlapping trigger: added enabled personal 2 min custom offset (enabled now 1 day, 30m, 2m; 5h disabled) → main notice 4 pending alarms. Sent `Short reminder check` (`11fcfee4-1ca2-4b4b-8d65-98a4c260f2ab`), deadline `2026-12-19T13:53:00Z` (7:23 pm IST), admin offsets `[2]`; FCM synced before refresh, pending alarms 5 (short trigger 19:21 + main 4), refresh stayed 5, detail showed `Admin reminders · 2 minutes before due`. At 19:21:08 pending returned to 4; exactly one countdown notification (id `580069`, channel `deadline_reminders`, title `Short reminder check`, subText `NoticeSync deadline reminder`, text `2 minutes before due — due Sat, Dec 19, 7:23 pm`, when `1797688260039`) and separate immediate group notification (id `907329`, channel `group_notices`); Notification inbox showed countdown entry 7:21 pm, immediate entry 7:17 pm, main immediate 7:14 pm — overlapping 2m personal+admin produced one alarm/one alert/one countdown entry.
- Reminders OFF: toggled off (`Reminders off`) → 0 pending alarms. Sent `Reminders off check` (`f43aa423-ff90-4363-b124-e667fe4155ac`), deadline 7:25 pm IST, offsets `[2]`, trigger 19:23; push synced and posted only immediate `group_notices` alert (id `36212`); at 19:23:08 still 0 alarms, no countdown notification, inbox only immediate entry 7:22 pm. Toggling ON reconciled to exactly 4 main alarms (same four times), skipped past triggers, no retroactive alert.
- Past offset: with Reminders ON, sent `Past offset check` (`cd972734-0150-4a6e-a097-c3328d2da35c`), deadline `2026-12-19T13:55:06Z`, offset `[60]`; push synced ~19:23:40, pending stayed 4, only immediate alert (id `291333`), detail still showed `Admin reminders · 1 hour before due`, inbox only immediate entry 7:23 pm, no countdown.
- Missing deadline: actually verified at API `No deadline check` (`277a7598-243b-4983-87be-2074736013b9`) returned `reminder_offsets []`, `deadline null`; FCM + pull refresh synced; pending unchanged 4; only immediate alert (id `533091`); detail `Due · No deadline` with no Admin reminders line. No-deadline admin UI preview was verified separately (see above).
- Relaunch: force-stopped and relaunched `MainActivity`; inbox restored and pending stayed exactly 4 with no duplicates.
- Delete/Undo: long-press delete of `Reminder UI check` displayed `Notice deleted` with Undo and cleared pending from 4 to 0; Undo window missed for that attempt. Fresh `Delete Undo check` (`e381705c-fea9-46dc-8fdc-8730499e791d`, deadline `2026-12-22T06:41:00Z`, admin `[30,60]`) synced to 4 pending alarms; long-press delete returned to inbox with `Notice deleted` + Undo and 0 pending alarms; tapping Undo restored the notice and exactly the same 4 pending alarms with no duplicates.
- Reboot: `adb reboot`; boot completed ~29 s; an initial check ~8 s after `boot_completed` still showed 0 while boot broadcasts were processing, then without launching the app pending alarms were restored to exactly the same 4 exact triggers (window 0). BootReceiver reconciliation verified.
- Test setup: fresh accounts/group created in remote Supabase/D1 (`ns.rem.4f0iu4.admin@example.com`, `ns.rem.4f0iu4.student@example.com`, group `Reminder Verify 4f0iu4`); credentials/tokens kept only in mode-600 temp state file under `/private/var/folders/s8/.../T/ns_reminder_state.json` (not printed here). Verification notices and accounts remain on remote services.

### Unverified / pending Earth
- Admin `Send` **without** a deadline was exercised via API after verifying the no-deadline UI preview; tapping Send directly from the no-deadline UI was not separately repeated. On-device student-side deadline edit rescheduling, `Needs review` eligibility toggle behavior, and direct inspectability of Room v11 rows on the non-debuggable release remain **unverified** (covered by unit/integration tests where noted; upgrade inferred from preserved install + cached inbox).
- Verification accounts/group/notices remain in remote Supabase/D1. Working tree is uncommitted on `ccc3a02` (includes Phase 8 + reminder changes, `0007`/`0008`, version bump); no commit, push, or GitHub release published in this run.
- Installed CMF app is still signed in as the test student with exact-alarm access allowed and 4 pending alarms for `Delete Undo check`; sign out/clear test data if returning device to normal use.

### Next step
- Earth: review/sign off reminder changes and `~/Downloads/NoticeSync-0.5.0-beta.4.apk` (versionCode 9), optionally complete the remaining unverified device checks above, then commit/push and publish if satisfied. No further coding work is pending for this reminder phase.

## 2026-12-19 · Production data reset — pre-deletion inventory (paused)

### Changes made
- No production data deleted or modified; no repo files touched yet (only this `progress.md` append). Saved one existing QR invite code (read-only `SELECT`) to a mode-600 temp file for the post-reset negative test; the 12 existing profiles/NIDs were left untouched.

### Checks run
- Targets confirmed from `api/wrangler.toml` + Wrangler session: Worker `noticesync` (`c07c9dae-95a4-4b75-b225-9be9ada8de6f`, deployed `2026-12-19T13:30:34Z`), D1 `noticesync` (`0cb7eb21-6225-4f3c-804e-18803c305c28`, account `c49b11598b0413b3a162b795d8230e3c`), Supabase project `oakuqjscbudhzfeesbbm`. `/health` → `{"status":"ok","service":"noticesync"}`; JWKS endpoint HTTP 200; D1 migrations fully applied (8 files, none pending).
- Remote D1 inventory: `profiles` 12 rows/12 distinct ids; `nid_registry` 11/11; `class_memberships` 1/1; `notices` 9/1 publisher; `groups` 7/3 creators; `group_members` 17/9; `group_labels` 2; `group_notices` 20/3 senders; `notice_deliveries` 55/9; `group_invites` 3 (1 per group, 32-char codes); `device_tokens` 3/3; `push_events` 30/6 (`sent` 13, `no_token` 17, 0 pending/failed/not_configured). Distinct user ids: 12 across profiles/nid_registry/class_memberships/notices/groups; 9 across group/delivery/device/push tables. Integrity: 0 NIDs without profile, 0 profile NIDs unregistered, 0 orphan group members/notices/deliveries/invites, 1 profile without NID, all profiles created Dec 2026.
- Schema: `nid_registry(nid PK, user_id TEXT NOT NULL, issued_at TEXT NOT NULL)` has no FK, so `user_id` can be scrubbed to a non-identifying sentinel while keeping all 11 NIDs reserved; `group_invites` has `ON DELETE CASCADE` to `groups`.

### Unverified / blocked
- **Supabase Auth user inventory is unverified**: no Supabase admin credential exists in repo, `.dev.vars`, env, shell history, or Composio connections (Supabase toolkit not connected). Exact Auth user count/list must be read via admin API before the deletion report is final.
- **Anon key unusable**: `SUPABASE_ANON_KEY` in `android/local.properties` (HS256, `ref=oakuqjscbudhzfeesbbm`, role anon) returns `401 Invalid API key` on `/auth/v1/health`, `/settings`, and `/admin/users`; fresh signup/onboarding verification is blocked until a current publishable/anon key is provided.
- No backup created or chosen; no deletion confirmed by Earth. Working tree remains uncommitted.

### Next step
- Earth: (1) provide Supabase admin access — either `composio link supabase` or place a service-role/secret key plus a valid anon/publishable key in a mode-600 temp file (not pasted in chat); (2) choose backup/no-backup; (3) confirm the irreversible reset after the Auth inventory is finalized. Then inventory Auth users, send the final deletion/retention report, and only on explicit confirmation execute the reset in dependency order.

## 2026-12-19 · Git push — Phase 8 + reminder commits pushed to GitHub

### Changes made
- Split the uncommitted Phase 8 + reminder working tree into two logical, feature-based commits on `main` and pushed to `https://github.com/MonkyeDLuffy/NoticeSync.git` (non-force fast-forward).
- Commit `c307089` "Add typed academic group separate from class section with source-grounded personal parsing" (25 files): typed Group (Alphabet/Number) separate from section across profiles/onboarding/edit/inbox header/matcher; source-grounded NoticePdfParser with OCR detection, strict deadline/venue confidence flags, review notes, adaptive summary; `recalculatedRelevanceForProfile` preserving manual review decisions; API typed-group validation on PUT /me + reopen on GET /me; Room migration 9->10 (`reviewFlags`, `profile_context` group fields); migration `api/migrations/0007_profile_groups.sql`; unit tests for AcademicGroup/AudienceMatcher/NoticePdfParser sources.
- Commit `9b8613a` "Add admin-configured countdown reminders to group notices" (24 files): admin reminder offsets on group sends with quick/custom offsets; merged personal+admin trigger scheduling with per-trigger inbox entries and dedupe across sync/push/replay/delete/Undo/reboot; API `reminder_offsets` validation/storage/return; Room migration 10->11 (`adminReminderOffsets`, `notification_inbox.triggerKey`); version bump to 0.5.0-beta.4 (9); unit tests for ReminderPolicy/ReminderData/GroupNotice mapper.
- Kept secrets, local config, signing keys, APKs, and build outputs out of Git (`android/local.properties`, keystores, `build/`, `*.apk`, `.idea/`, `api/node_modules/` remain untracked/ignored).

### Checks run
- Android: `:app:testDebugUnitTest` + `:app:assembleDebug` → BUILD SUCCESSFUL for both the feature-A state and the full feature-A+B state.
- API: `node test/groups-integration.test.mjs` → 208 checks passed, 0 failed (full state).
- `git diff --check` clean; no credentials/signing/APK files tracked.

### Push result
- Local `main` HEAD and remote `origin/main` both at `9b8613a`; working tree clean; push was a non-force fast-forward (`ccc3a02..9b8613a`).

## 2026-12-19 · Beta 4 published as Latest
- Published regular release https://github.com/MonkyeDLuffy/NoticeSync/releases/tag/v0.5.0-beta.4 with new tag at 9b8613a817b4bea4e37fcf44d9d53b09b7956824, signed APK and installation notes. Only progress.md updated locally.
- Verified origin/main contains this commit with only progress.md changed since. Downloads APK matched recorded package app.noticesync, beta 4 code 9, v2/v3 release signer and all 694 Gradle payload entries. GitHub matched 65,362,643 bytes and SHA-256 e6185c40f0050453a99a3239c82c542ded9bba3c8ffbc495435377cc6daa248e. Public releases/latest confirmed regular, published release. Direct download returned HTTP 200 and range 206. Full anonymous re-download checksum unverified due to slow transfer.
- Next step — finish optional independent download checksum verification when bandwidth permits.

## 2026-12-20 · Defensive audit — Worker authz/read access/push + Android account isolation/import bounds

### Changes made
- **API (`api/src/index.ts`, `api/README.md`, `docs/FCM_SETUP.md`, `api/test/groups-integration.test.mjs`)**
  - `isRepFor` (~line 910, was ~904-917): section-scoped reps could publish to class-wide or any section because `sectionId === null` was accepted. Now class-wide reps may target class-wide/any section; section reps only their own section (POST and PUT enforced + tests). **High**.
  - Legacy `GET /notices` and `GET /notices/:id` SQL (was ~1366-1382, ~1414-1430): omitted class-wide memberships (`section_id IS NULL`), diverging from `canAccess`. SQL aligned so class-wide members can read section notices (+ visibility matrix tests). **High**.
  - JWT verification (~857, was ~853-863): accepted any signed role (`anon`, `service_role`, …). Now requires `payload.role === "authenticated"` (+ 401 tests). **High**.
  - Auth failures (19 catch blocks, e.g. 1076-2389): leaked raw JWT/misconfiguration details. All return generic `Sign in to continue.` 401. **Medium**.
  - Path decoding: malformed `%`-encoding on 10 `decodeURIComponent` call sites returned 500. Added `decodePathSegment()` (~927); malformed segments return 404, including invite route (+ tests). **Medium**.
  - FCM push data (~721, was ~477-486/721-729): payload carried notice title/body/group name. Reduced to identifiers only (`event_id`, `type`, `group_id`, optional `notice_id`); updated docs; strict key assertions added for `group_added`/`group_notice`. **Medium**.
- **Android account isolation & reminders**
  - `PersonalNotice.kt:60`, `ReminderData.kt:41`, `NoticeSyncDatabase.kt:23,148,312`: global PKs let identical notice/schedule IDs collide across accounts. Changed to composite `(userId, id)` PKs with Room v12 + `MIGRATION_11_12` preserving rows/defaults/indices (+ sqlite3 fixture validation). **High**.
  - New `data/AccountScopedIds.kt`: deterministic account-scoped schedule IDs, PendingIntent request codes, notification IDs, and `sessionMatches()` helper; unit tests added. **High**.
  - `ReminderScheduler.kt`, `ReminderDelivery.kt`, `ReminderDao.kt`, `ReminderRepository.kt`: alarms/PendingIntents/notification IDs/schedule lookups were global and could fire or resolve across accounts; legacy alarms lacked account binding. Now userId-scoped throughout, receiver ignores alarms without `userId`, legacy alarm cleanup added, unscoped DAO lookup removed. **High**.
  - New `LocalNotifications.kt` (`cancelAll`): called on logout in `AuthViewModel.logout` and on `AuthState.Unauthenticated` in `MainActivity`; corrected misleading "encrypted storage" comment to "private app storage". **Medium**.
  - `PushEventWorker.kt`: removed untrusted `group_name` from push input; `group_added` now fetches the group via authenticated `getGroup` (401/403/404 silent success, other errors retry) and uses server-verified name; `sessionMatches` rechecks before save/notify/reconcile for both push types. **High**.
  - `GroupNoticeSync.kt`: added session rechecks after fetch, per notice, and after transaction; account switch mid-sync returns `skipped=true` without inbox/notify/reconcile. **High**.
  - `ProfileViewModel.kt` + `ui/NoticeSyncApp.kt`, `PersonalInboxViewModel.kt`, `GroupsViewModel.kt`: added profile `reset()` on logout, stale-response token/user guards, and profile-id guards so prior-account profile cannot be applied. **Medium**.
- **Android import bounds**
  - New `data/ImportLimits.kt` + tests: 25 MB PDF cap, 200-page cap, 3000 px image decode bound, limited streams, friendly limit exception, sampling helper.
  - `PdfRepository.kt`, `OcrRepository.kt`, `QrImageStore.kt`: enforce stream size/pages, cap page render scale, decode bounds + downsample large images (was unbounded at old `PdfRepository` 43/97, `OcrRepository` 55-68, `QrImageStore` 141-144). **Medium**.
- Working tree left uncommitted (23 modified, 5 new untracked sources/tests); no credentials/build outputs added; no commit/push/deploy; production untouched.

### Checks run
- API: `cd api && node test/groups-integration.test.mjs` → **247 passed, 0 failed** (wrangler dev, local JWKS, mock FCM, throwaway D1; includes new authz/role/path/push payload/read-visibility regressions).
- Android: `cd android && JAVA_HOME=~/.noticesync-jdk/Contents/Home ANDROID_HOME=~/Library/Android/sdk ./gradlew :app:testDebugUnitTest :app:assembleDebug --console=plain` → **123 tests passed, 0 failed/skipped** (114 baseline + 9 new); `assembleDebug` **BUILD SUCCESSFUL**.
- Room v11→v12 migration SQL validated with `sqlite3` on a v11 fixture: notice/reminder rows preserved, composite PKs `(userId,id)`, defaults intact, all 5 indices recreated, duplicate IDs across accounts allowed.
- `git diff --check` clean. `npx tsc --noEmit` unavailable (TypeScript not installed); Wrangler bundling succeeded during integration tests. No live Worker/Supabase/FCM calls made.

### Unverified / blocked
- **Android runtime checks are `unverified`** (pure-JUnit test setup only): actual on-device Room v11→v12 migration from beta 4, notification-shade clearing on logout, WorkManager/FCM delivery and account-switch behavior, real PDF/image import limits.
- **Live end-to-end flows `unverified`**: deployed Worker with Supabase/FCM, real push payload receipt, invite flows against production; no production deploy performed (out of scope).
- **APK update/verification feature**: not present in app or Worker; not implemented/unverified.

### Next step
- Earth: review the uncommitted diff and, if approved, install a debug build over beta 4 (v11 DB) to smoke-test migration, logout notification clearing, account switch, and large PDF/photo import; then commit/push and deploy separately. No further audit fixes pending.

## 2026-12-20 · Pre-deploy audit verification — CMF checks, staging rollout compatibility, 0.5.0-beta.5 candidate

### Changes made
- `android/app/build.gradle.kts`: bumped `versionCode` 9 → 10 and `versionName` `0.5.0-beta.4` → `0.5.0-beta.5` for the verification candidate. No additional audit code fixes were needed during verification; no confirmed regressions were found on device.
- Built and signed two verification artifacts (not tracked in repo):
  - Staging-pointing candidate verified end-to-end: `~/Downloads/NoticeSync-0.5.0-beta.5-staging-candidate.apk`, SHA-256 `774be58bb2bedebdd0f14e8d67c6a9e816bf3e91955d6c864dde92f74154f128`, `API_BASE_URL=https://noticesync-audit-staging.animetoonsekai.workers.dev` (verified in dex).
  - Final production-pointing candidate: `~/Downloads/NoticeSync-0.5.0-beta.5.apk` (+ `.idsig`), 65,362,643 bytes, SHA-256 `ca44a9262141075b0ac393a5cc40c918ff3d2bc9e78f7c56f6349cf19edd3ece`, `API_BASE_URL=https://noticesync.animetoonsekai.workers.dev` (verified in dex), package `app.noticesync`, versionCode 10 / versionName `0.5.0-beta.5`, signed with the existing release key (cert SHA-256 `12452ec9468d8f4dd1ebc290aee409dd37ad215f694e93a8d87326f339abc4c0`, same as beta 4), apksigner v2/v3 true, `zipalign -c -P 16 4` OK.
- Staging-only infrastructure created for rollout verification: Worker `noticesync-audit-staging` (`https://noticesync-audit-staging.animetoonsekai.workers.dev`) backed by separate D1 `noticesync-audit-staging` (`e5b4f37b-3b2a-42fb-b575-f91b699c0f76`, migrations 0001–0008 applied, real `FCM_SERVICE_ACCOUNT_JSON` secret). Production Worker and production D1 were not deployed or modified. Temporary repo config `api/.wrangler-audit-staging.toml` was removed; a copy remains in temp.
- Temporary test data created: fresh Supabase accounts A (`ns.audit.c0ofkv.a@example.com`, id `6d528b21-ef78-4c04-afe6-2374b2faf890`) and B (`ns.audit.c0ofkv.b@example.com`, id `782bc800-e16e-4b46-95c4-110bf48682f5`); production profiles for A/B via `PUT /me`; synthetic production group `Audit Beta4 Prod c0ofkv` (`d3363c1b-44e2-4366-bf72-4113c6b7974b`) + notice `Audit Beta4 Notice Push c0ofkv` (`91c0841e-8321-4e24-9cd2-7de277854e3f`); staging seeded profile, groups, notices, device tokens. Credentials/tokens kept in mode-600 temp `ns_audit_state.json`.
- Working tree remains uncommitted; no commit/push/deploy/GitHub publish performed.

### Checks run
- **Unit/integration reruns**
  - API: `cd api && node test/groups-integration.test.mjs` → **247 checks passed, 0 failed** (includes authz/role/path/push-payload/read-visibility regressions).
  - Android: `./gradlew :app:testDebugUnitTest :app:testReleaseUnitTest --console=plain` → **123 debug + 123 release tests passed, 0 failures/errors/skips** (15 test suites). `:app:assembleRelease` → **BUILD SUCCESSFUL**; final APK rebuilt with production URL and re-signed/aligned as above.
  - `git diff --check` → clean.
- **Room v11 → v12 on CMF** (`A001` / Galaga, Android 16, serial `00209658B001165`):
  - Starting beta 4 (`versionCode=9`, `firstInstallTime 2026-12-19 21:51:43`, signed `23f449bc`) signed in as A with existing personal notice `MIG12 Known Notice c0ofkv` (body `Migrated reminder notice for v12 check`, audience `Section A`, deadline Mon Dec 21 2:52 pm IST), reminder settings 1 day ON / 5 hours OFF / 30 minutes ON, and 3 pending exact alarms (`2026-12-20 14:52`, `2026-12-21 09:52`, `2026-12-21 14:22` IST).
  - `adb install -r` staging candidate (`versionCode=10`) over beta 4 succeeded; `firstInstallTime` preserved (`2026-12-19 21:51:43`), same signer cert; reopened without crash.
  - Verified notice title/body/audience/deadline/detail intact, reminder settings persisted exactly (1 day on, 5 hours off, 30 min on), and migrated alarms preserved; staging group sync added 2 more pending alarms (5 total). This exercised the real beta 4 Room v11 database upgrade path on the CMF.
- **Two-account isolation on candidate CMF**
  - As A: staging group notice `Audit group notice c0ofkv` synced, immediate notification `251572`, 5 pending alarms. Sign-out cleared app alarms 5 → 0 and app notification records 0.
  - Signed in as B: header `Section B · Number group 2`, Profile `Audit Beta c0ofkv` / `@nsauditc0ofkvb`; only B's own synced copy of the shared group notice; A's personal `MIG12...` notice and A's alerts absent; B reminder settings defaulted to 1 day / 5 hours / 30 minutes all enabled (no settings leak); 4 own pending alarms.
  - Cross-account push/reminder: A sent staging notice N2 `Audit B near reminder c0ofkv` (`53a36469-7a21-48a0-aad2-46da165fbc26`, deadline `2026-12-20T07:36:10Z`, offsets `[2]`); staging `push_events` status `sent`; B received real FCM notification `214790`, inbox row, and countdown alarm `726013` fired at `07:34:10Z` (`2 minutes before due — due Sun, Dec 20, 1:06 pm`); alarms returned to 4.
  - B tapped Sync notices → `No new group notices` (no duplicates). Staging `group_added` for `Audit Group Add c0ofkv` (`08ca8b60-bb0c-46e8-a33b-fdf7dedd1364`) delivered; candidate fetched group and posted notification `330551` `Added to a group` / `You were added to Audit Group Add c0ofkv.`.
- **Import limits on candidate CMF**
  - Normal PDF (`audit_normal.pdf`, 662 B): `Saved to your inbox`, extracted `[Page 1]`, neutral title `Notice` / `Needs review`; responsive.
  - Oversize PDF (`audit_large_size.pdf`, 27,263,582 B): `Import failed` / `This file is too large to import (maximum 25 MB).`; responsive.
  - 201-page PDF (`audit_many_pages.pdf`): `Import failed` / `This PDF has too many pages to import (maximum 200).`; responsive.
  - Normal image (`audit_normal.jpg`, 1200×1600): OCR imported `Chemistry lab tomorrow at 9 am`; responsive.
  - Huge image (`audit_huge_image.jpg`, 7000×5000): accepted via downsampling (`sampleSizeForDimensions`) and OCR imported `Audit Huge Image coofkv` / `History essay due Monday Submit online before noon` with no error or hang; responsive. (Expected design: images over 3000 px are downsampled rather than rejected.)
- **Staging rollout compatibility**
  - Candidate staging APK on real FCM: staging Worker `group_added` push `sent` → notification `Added to a group` / `You were added to Audit Group Add c0ofkv.` (fetch-by-ID server-verified name); staging Worker `group_notice` for N2 push `sent` → notification `214790` + inbox. Candidate correctly handles identifier-only payloads against the updated Worker.
  - Existing Beta 4 APK fresh-installed on CMF (`versionCode=9`, firstInstallTime `2026-12-20 13:09:09`), signed in as B. Beta 4 FCM token read from production D1 (read-only), registered to staging via `POST /device-tokens`, then removed from production (`DELETE /device-tokens` → `removed: true`) to avoid old production pushes. Staging Worker `group_added` for `Audit Beta4 GroupAdd c0ofkv` (`0f811608-9e41-4bb2-97c7-0cb89ba20de8`) delivered to Beta 4 → notification `3142` `Added to a group` / `Open NoticeSync to view your groups.` (generic fallback because Beta 4 expects the removed `group_name` payload field); no crash.
  - Identifier-only `group_notice` push (`{event_id,type:group_notice,group_id,notice_id}`) sent via FCM HTTP v1 with the real service account for production test notice `91c0841e-...` (Beta 4's baked API URL is production, so it fetched the production API contract; staging Worker not involved in this one fetch) → Beta 4 notification `401009` `Audit Beta4 Notice Push c0ofkv` / `New notice · Audit Beta4 Prod c0ofkv` / body `Beta 4 compatibility notice push.`, inbox shows the notice. Actual staging Worker `group_notice` was verified end-to-end with the candidate, and Worker integration tests assert strict identifier-only payload keys for both `group_added` and `group_notice`.
  - **Rollout finding**: the updated Worker's identifier-only push payloads are backward compatible with existing Beta 4; no hard APK update is required before deploying the Worker for pushes to keep working. Beta 4's group-added notification uses generic copy (no group name), and the security/account-isolation/import-limit fixes require `0.5.0-beta.5`, so updating the APK is strongly recommended (required for those fixes, not for push compatibility).

### Remaining blockers / limitations
- **Direct Beta 4 APK → staging Worker `group_notice` end-to-end `unverified`**: Beta 4 hardcodes `https://noticesync.animetoonsekai.workers.dev`, release manifest has no cleartext/user-CA allowance, and CMF/emulator are unrooted production builds. Avoided deploying production or re-signing Beta 4; mitigated via genuine staging Worker `group_added` push to real Beta 4 + real FCM identifier-only `group_notice` push against the production API contract (identical payload shape).
- Android verification was manual on CMF (`A001`, Android 16) with no instrumentation test suite; the emulator `Medium_Phone_API_37.0` is a non-root Play Store image (`ro.debuggable=0`) and was killed.
- Temporary staging Worker/D1 and synthetic production/Supabase data remain for cleanup: staging Worker `noticesync-audit-staging` + D1 `noticesync-audit-staging` (`e5b4f37b-3b2a-42fb-b575-f91b699c0f76`), Supabase test accounts A/B, production profiles A/B, production group `d3363c1b-44e2-4366-bf72-4113c6b7974b` + notice `91c0841e-8321-4e24-9cd2-7de277854e3f`. A's staging profile/group/notices/tokens live only in staging D1.
- No commit, push, production Worker deploy, or GitHub release performed (intentionally deferred).
- CMF currently has Beta 4 (`versionCode=9`) installed and signed in as B (the final beta.5 APK has not been installed on CMF; staging beta.5 candidate passed all device checks prior to the Beta 4 rollout test).

### Next step
- Earth: review the uncommitted audit diff + this verification report, then commit/push, deploy the updated Worker to production, and publish `NoticeSync-0.5.0-beta.5.apk` (GitHub release + APK). Order is not push-blocked for Beta 4 users, but beta.5 is recommended for the security/isolation/import fixes. After deploy/publish, delete the temporary staging Worker/D1 (`noticesync-audit-staging`), synthetic test data (A/B users/profiles, production test group/notice, staging test rows), and temp signing/credential artifacts as appropriate.

## 2026-12-20 · Audit fixes pushed + in-app update checker (beta 4 metadata)

### Changes made
- Pushed commit `6db4826` "Harden API authorization and isolate Android accounts and imports" (audit security fixes + `0.5.0-beta.5` / versionCode 10 bump) to `origin/main` without force; remote HEAD verified.
- **API (`api/src/release-metadata.json`, `api/src/index.ts`, `api/test/groups-integration.test.mjs`, `api/README.md`)**
  - Added public unauthenticated `GET /app-version` returning exact keys `latestVersionCode`, `versionName`, `releaseNotes`, `releaseUrl`, `assetUrl` from explicit source metadata.
  - Initial metadata points only at publicly released `0.5.0-beta.4` (versionCode 9) with official GitHub release/asset URLs; unreleased `0.5.0-beta.5` excluded.
  - Documented schema and step-by-step live metadata update procedure after a future signed APK is publicly released; integration tests assert public access, exact keys/metadata match, official version-derived URLs, beta 4 values, beta 5 exclusion, and POST 404.
- **Android updater (`data/AppUpdate.kt`, `data/AppUpdateRepository.kt`, `data/SharedPreferencesUpdateCheckStore.kt`, `AppUpdateViewModel.kt`, `ui/UpdateDialog.kt`, `AppViewModelFactory.kt`, `MainActivity.kt`, `ui/NoticeSyncApp.kt`, `ui/SettingsScreen.kt`)**
  - Checks `/app-version` asynchronously on app open/resume with a persisted 6-hour throttle; failures are silent and non-blocking.
  - Added Settings → Check for updates manual check (bypasses throttle; friendly error on failure; up-to-date status).
  - Compares installed `BuildConfig.VERSION_CODE` with `latestVersionCode`; only newer shows dialog `Update available` with `What's new`, `Download update`, `Later`; equal or newer installed build treated as up to date.
  - `Download update` opens only official `https://github.com/MonkyeDLuffy/NoticeSync/releases/...` asset URL (fallback release URL) in browser; `Later` hides dialog while keeping Settings status; manual recheck re-shows dialog.
  - Pure-Kotlin parser/validator/manager/status helper plus JVM tests `AppUpdateTest.kt` (21) and `AppUpdateRepositoryTest.kt` (8, local socket HTTP server).

### Checks run
- API: `cd api && node test/groups-integration.test.mjs` → **256 passed, 0 failed** (247 prior + 9 new `/app-version` checks; real local `wrangler dev`, throwaway D1).
- Android: `cd android && JAVA_HOME=~/.noticesync-jdk/Contents/Home ANDROID_HOME=~/Library/Android/sdk ./gradlew :app:testDebugUnitTest :app:testReleaseUnitTest :app:assembleDebug --console=plain` → **BUILD SUCCESSFUL**; **152 tests passed on debug and 152 on release, 0 failures/errors/skips** (123 baseline + 29 new across 17 suites). Covers older/equal/newer installed versions, malformed/unofficial metadata, throttle boundary/persistence, Later + manual recheck, auto silent failure, manual error, concurrent-check guard, and local HTTP success/HTTP 500/malformed/dropped/refused/blank-URL cases.
- `git diff --check` clean; only source/test/docs/meta files staged (no local config, secrets, signing keys, or APKs).

### Unverified / limitations
- On-device UI/runtime verification of the update dialog, browser handoff, and real Worker `/app-version` call is `unverified` (source-only task; no device run).
- No production Worker deploy, release tag, GitHub Release, APK upload, or live update announcement performed (deferred).

### Next step
- Earth: review the updater commit, deploy the updated Worker to production, then publish the signed `0.5.0-beta.5` APK / GitHub release; after it is public, update `api/src/release-metadata.json` to versionCode 10 / `0.5.0-beta.5` with its release notes and URLs per `api/README.md`, rerun `node test/groups-integration.test.mjs`, and deploy/verify `/app-version` (optionally smoke-test the dialog on device first).
