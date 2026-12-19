<p align="center">
  <img src="android/app/src/main/res/drawable-nodpi/notice_mark.png" width="180" alt="NoticeSync orange eye logo">
</p>

<h1 align="center">NoticeSync</h1>

<p align="center">
  A private Android inbox for college notices.<br>
  Find out which announcements apply to your class and when you need to act.
</p>

<p align="center">
  <a href="https://github.com/MonkyeDLuffy/NoticeSync/releases/download/v0.5.0-beta.1/NoticeSync-0.5.0-beta.1.apk"><strong>Download APK · v0.5.0-beta.1</strong></a>
  &nbsp; · &nbsp;
  <a href="https://github.com/MonkyeDLuffy/NoticeSync/releases/latest">Latest release</a>
  &nbsp; · &nbsp;
  <a href="android/app/src/main/assets/PRIVACY.md">Privacy policy</a>
  &nbsp; · &nbsp;
  <a href="#build-from-source">Build from source</a>
</p>

<p align="center">Android 7.0+ &nbsp; · &nbsp; Kotlin &nbsp; · &nbsp; Jetpack Compose</p>

---

## From a class message to a reminder

Imagine your class group gets a screenshot that says *“Section A students must submit the lab record by Friday at 4 PM.”* Share it with NoticeSync. The app reads the text on your phone, compares the audience with your class profile, and suggests a deadline. You can check the original wording and correct the date before relying on the reminder.

1. **Set up your class.** Sign in or create an account, then enter your course, batch year and section.
2. **Add a notice.** In **My notices**, import a PDF, screenshot or text file, paste a message, or create a notice manually. You can also share content from another Android app.
3. **Check the details.** Open a notice to see the summary, audience, source and due date. Scanned PDFs and screenshots use on-device text recognition. If the deadline is unclear, you can leave it unset.
4. **Get a reminder.** The bell opens your notification inbox. Tap a reminder to return to the notice.

### What the badges mean

| Badge | Meaning | Reminder behaviour |
| --- | --- | --- |
| 🟢 **For you** | The audience matches your profile or you confirmed **For me**. | Enabled by default when a deadline is set. |
| 🟠 **Not yours** | The audience conflicts with your profile or you chose **Not for me**. | Silent. The notice stays in your inbox. |
| 🟡 **Needs review** | The app couldn't confidently match the audience. | Silent unless you opt in. |

Use **Review notice** to correct the summary, audience or deadline and confirm your decision. You can change it later. To remove a notice, press and hold the delete button for two seconds. Tap **Undo** to restore it.

### Deadline reminders

By default, NoticeSync schedules alerts **1 day**, **5 hours** and **30 minutes** before a deadline. Only future alerts are scheduled. In **Settings → Deadline reminders**, you can add custom timings, include notices that need review, or turn reminders off.

Allow phone notifications for alerts outside the app. If exact alarms are unavailable, Android may deliver alerts later than scheduled.

## Groups (beta)

Group admins can create a group, add students by their exact `@username` or permanent **Notice ID (NID)** from Profile, configure audience labels, and send a notice to a label or explicitly to everyone in the group. Each admin group card has **History** beside **Send**, listing that admin's prior sends in that group newest first with the audience (or **Send to all**) and the recipient count recorded at send time; tap an entry for details.

Notices delivered to you sync into **My notices** when the app opens, when you refresh, and periodically via Android background refresh. They appear as **For you** with the group name. Self-hosted builds can enable instant FCM push for new group notices and new memberships once Firebase is configured — see [Firebase / FCM setup](docs/FCM_SETUP.md); without those credentials, instant push while the app is closed remains unavailable. Group notices and memberships are stored by the Cloudflare Worker in D1; personal inbox imports stay on your phone.

Group admins can also share a reusable **Invite QR** (downloadable/shared PNG; regenerating replaces the old code immediately). Students open it from **Groups → Join via QR → Scan QR code / Choose image** or an invite link, confirm the group name explicitly, and join as a regular member. Invite links use an HTTPS App Link or the `noticesync://join/<code>` fallback; domain, signing, migration, and verification setup is in [Group QR invites](docs/QR_INVITES.md).

## Sharing into NoticeSync

WhatsApp auto-import has been removed in v0.5.0-beta.1. Previously imported notices, reminders and local chat history remain on the phone, and manual sharing is still available: use Android **Share → NoticeSync** with a PDF, screenshot/image or plain text, or open **My notices** to import a PDF, paste text or create a notice yourself. NoticeSync no longer requests Android notification access.

## Where your data lives

Read the [NoticeSync privacy policy](android/app/src/main/assets/PRIVACY.md) online or open **Settings → Privacy policy** in the app, even offline.

| Data | Storage and processing |
| --- | --- |
| Personal notices, extracted text, local source history and reminders | Room database on this phone, separated by signed-in account |
| Group memberships, audience labels and delivered group notices | Cloudflare Worker and D1 |
| PDF extraction, image recognition and audience matching | On device with PDFBox-Android, ML Kit and Kotlin rules |
| Sign-in and account sessions | Supabase Auth |
| Student profile | Cloudflare Worker and D1 |

Personal inbox imports are not uploaded to the shared notice service. **Signing in on another phone won't restore your local personal inbox.** Clearing app data or uninstalling the app can remove saved notices and reminders.

## Build from source

The Android app uses JDK 17 and Android SDK 34. Open the [android](android/) directory in Android Studio or use the Gradle wrapper from a macOS or Linux terminal.

### 1. Configure the app

From the repository root, copy the [configuration template](android/local.properties.example) if you don't already have local settings.

```bash
cd android
cp -n local.properties.example local.properties
```

Set these values in `android/local.properties`. Keep any existing `sdk.dir` entry.

```properties
API_BASE_URL=https://your-worker.example.com
SUPABASE_URL=https://your-project.supabase.co
SUPABASE_ANON_KEY=your-public-anon-key
```

Use a public client key for the same Supabase project as the Worker. Keep service-role keys, signing keys and passwords out of the app and repository.

Group invite QR codes default to the public HTTPS Worker base URL
`https://noticesync.animetoonsekai.workers.dev`; set `INVITE_BASE_URL` in
`local.properties` (or build with `-PINVITE_BASE_URL=https://...`) if your
Worker domain differs. The host must be HTTPS and should match the App Links
host in `AndroidManifest.xml`; see [docs/QR_INVITES.md](docs/QR_INVITES.md).

### 2. Test and build

Run these commands from `android/`.

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. To install it on a connected development device, run `./gradlew :app:installDebug`.

The debug package (`app.noticesync.debug`) and release package (`app.noticesync`) can coexist. Each has its own local inbox.

### 3. Run your own backend

The [TypeScript Worker](api/src/index.ts) verifies Supabase access tokens and serves profiles from D1. For a local backend, install Node.js and npm, then run the following from the repository root.

```bash
cd api
npm install
cp -n .dev.vars.example .dev.vars
```

Set `SUPABASE_URL` and `SUPABASE_JWT_ISSUER` in `.dev.vars`. Then apply the [database migrations](api/migrations/) and start the Worker.

```bash
npx wrangler d1 migrations apply noticesync --local
npm run dev
```

Check `GET /health` at the URL Wrangler prints. For phone testing, configure an HTTPS Worker URL the device can reach. Before deploying your own Worker, update the D1 binding and Supabase settings in [wrangler.toml](api/wrangler.toml).

Optional instant push needs a Firebase project, Firebase app IDs in `android/local.properties`, and the Worker secret `FCM_SERVICE_ACCOUNT_JSON`. Follow [docs/FCM_SETUP.md](docs/FCM_SETUP.md) when you are ready to configure it.

## Explore the code

- [Compose screens](android/app/src/main/kotlin/app/noticesync/ui/) — inbox, groups, profile, deadline picker and settings
- [Android data layer](android/app/src/main/kotlin/app/noticesync/data/) — local storage, OCR, parsing, group sync and reminder rules
- [Unit tests](android/app/src/test/kotlin/app/noticesync/) — audience matching, parsing, reminders and group delivery rules

The repository also includes class-representative publishing and shared-feed code. The default student experience opens **My notices**.
