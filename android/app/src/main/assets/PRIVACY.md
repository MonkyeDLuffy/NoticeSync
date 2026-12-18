# NoticeSync privacy policy

18 December 2026 · Android app.noticesync

## Accounts and profiles

NoticeSync uses Supabase Auth for email and password sign-in. The app stores session credentials in its private storage. A Cloudflare Worker verifies the session and stores your profile in D1. This includes your name, username, academic details and any optional roll or ERP number you enter. These services receive network request information such as your IP address.

## Your inbox

The app processes personal PDFs, images and text on your device. It stores notice text, summaries, source details, deadlines, reminders and review choices locally by account. Personal inbox imports are not sent to the shared notice service. Google ML Kit processes images locally for text recognition. Google receives SDK usage and performance metrics and may provide updates.

## Groups and delivered notices

If a group admin adds you to a group or sends a notice to an audience you belong to, the Worker stores the group membership and notice delivery and the app downloads it to your local inbox. Group notices sync when the app opens, when you refresh, and periodically in the background. The app shows a phone alert for newly received group notices when notifications are allowed. Group names, memberships, audience labels and notice content are stored in the Worker's D1 database. NoticeSync does not read your WhatsApp notifications or run WhatsApp background auto-import; you can still share PDFs, screenshots or text into NoticeSync manually.

## Your choices

Reminder and group-notice alerts may show titles on your lock screen. Android notification and exact alarm settings control delivery. Hold to delete a notice. Signing out or deleting one notice does not erase all stored metadata. Clear the app's storage to erase local data for all accounts on this device. Local data cannot be restored by signing in again. Online account, profile, group and delivery records remain until separately deleted. Edit profile details in Profile.

## Contact

For privacy questions or account deletion requests, contact the NoticeSync maintainer at https://github.com/MonkyeDLuffy/NoticeSync/issues to arrange a private follow-up. Do not post personal details, passwords, IDs or messages publicly.

Google ML Kit terms https://developers.google.com/ml-kit/terms
Google privacy policy https://policies.google.com/privacy
