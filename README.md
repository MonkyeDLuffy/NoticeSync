<p align="center">
  <img src="android/app/src/main/res/drawable-nodpi/notice_mark.png" width="180" alt="NoticeSync orange eye logo">
</p>

<h1 align="center">NoticeSync</h1>

<p align="center">
  A private Android inbox for college notices.<br>
  Find out which announcements apply to your class and when you need to act.
</p>

<p align="center">
  <a href="https://github.com/MonkyeDLuffy/NoticeSync/releases/download/v0.4.1/NoticeSync-0.4.1.apk"><strong>Download APK · v0.4.1</strong></a>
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

## WhatsApp auto-import

**Upgrading to v0.4.1?** Auto-import pauses after the update. Your saved notices and chat choices stay on your phone. Review the disclosure and tap **Agree and turn on** to resume.

This feature is optional. You can always share or paste a message manually.

1. Open **Settings → WhatsApp Auto-import** and grant Android notification access.
2. Turn on auto-import and confirm the consent prompt. Chats appear as WhatsApp or WhatsApp Business notifications arrive.
3. Search for a group or individual chat and switch it on. **New chats start off.**
4. Pull down in **My notices** or tap **Refresh** to rescan active notifications. Repeated scans skip messages already imported.

Android grants notification access across apps. NoticeSync filters for WhatsApp notifications and imports notice-like messages only from enabled chats. It keeps identifying information for detected chats so you can choose them later. It does not save message bodies from disabled chats.

**Missing a message?** Refresh can only check notifications Android still exposes. It cannot retrieve full chat history, cleared notifications or hidden message text. Share or paste the original message instead.

## Where your data lives

Read the [NoticeSync privacy policy](android/app/src/main/assets/PRIVACY.md) online or open **Settings → Privacy policy** in the app, even offline.

| Data | Storage and processing |
| --- | --- |
| Personal notices, extracted text, chat preferences and reminders | Room database on this phone, separated by signed-in account |
| PDF extraction, image recognition and audience matching | On device with PDFBox-Android, ML Kit and Kotlin rules |
| Sign-in and account sessions | Supabase Auth |
| Student profile | Cloudflare Worker and D1 |

Personal imports stay out of the shared notice feed. **Signing in on another phone won't restore your local inbox.** Clearing app data or uninstalling the app can remove saved notices and reminders.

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

## Explore the code

- [Compose screens](android/app/src/main/kotlin/app/noticesync/ui/) — inbox, profile, deadline picker and settings
- [Android data layer](android/app/src/main/kotlin/app/noticesync/data/) — local storage, OCR, parsing and reminder rules
- [WhatsApp listener](android/app/src/main/kotlin/app/noticesync/WhatsAppNotificationListener.kt) — notification filtering and duplicate detection
- [Unit tests](android/app/src/test/kotlin/app/noticesync/data/) — audience matching, parsing, reminders and WhatsApp rules

The repository also includes class-representative publishing and shared-feed code. The default student experience opens **My notices**.
