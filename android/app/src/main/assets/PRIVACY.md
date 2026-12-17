# NoticeSync privacy policy

17 December 2026 · Android app.noticesync

## Accounts and profiles

NoticeSync uses Supabase Auth for email and password sign-in. The app stores session credentials in its private storage. A Cloudflare Worker verifies the session and stores your profile in D1. This includes your name, username, academic details and any optional roll or ERP number you enter. These services receive network request information such as your IP address.

## Your inbox

The app processes personal PDFs, images and text on your device. It stores notice text, summaries, source details, deadlines, reminders and review choices locally by account. Personal inbox imports are not sent to the shared notice service. Google ML Kit processes images locally for text recognition. Google receives SDK usage and performance metrics and may provide updates.

## Optional WhatsApp access

Android notification access lets the app receive notifications from all apps, including potentially sensitive information. NoticeSync filters by app and uses WhatsApp and WhatsApp Business notifications for this feature. The master switch starts off. When enabled, the app examines active and incoming notifications in the background. It can inspect sender and message information to identify a chat. It saves chat names, types, identifiers and detection times locally, even for chats you have not selected, so you can choose them.

Only selected chats can add notices. The app stores imported notice text, source chat and derived details on your phone. It keeps local hashes to avoid duplicates. Disabled chats' message bodies are not saved. NoticeSync does not upload notification content or read full WhatsApp chat history.

## Your choices

Turn off individual chats or the master switch under Settings → WhatsApp Auto-import. Turning off the master pauses imports and keeps chat choices. Revoke notification access separately in Android settings. You can still import manually. Reminder notifications may show titles on your lock screen. Android notification and exact alarm settings control delivery.

Hold to delete a notice. Signing out, revoking access or deleting one notice does not erase all stored metadata. Clear the app's storage to erase local data for all accounts on this device. Local data cannot be restored by signing in again. Online account and profile records remain until separately deleted. Edit profile details in Profile.

## Contact

For privacy questions or account deletion requests, contact the NoticeSync maintainer at https://github.com/MonkyeDLuffy/NoticeSync/issues to arrange a private follow-up. Do not post personal details, passwords, IDs or messages publicly.

Google ML Kit terms https://developers.google.com/ml-kit/terms
Google privacy policy https://policies.google.com/privacy
