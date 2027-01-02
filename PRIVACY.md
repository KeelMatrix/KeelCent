# KeelCent privacy guide

This describes the KeelCent source distributed here. People can build the app independently and choose their own Firebase project. Ask the person who supplied your build which operator runs it. The in-app **Privacy policy** is available in English and Russian.

## What stays on the phone?

Local profiles work without signing in. KeelCent stores accounts, transactions, notes, budgets, recurring schedules, history and preferences in app-private storage. It keeps a local copy of synchronized records so you can work offline. Protect your device with a screen lock.

The app disables Android automatic backup. It includes no advertising, Google Analytics or Crashlytics. KeelCent does not sell your data.

## What can leave the phone?

| Action | Data and destination |
| --- | --- |
| Sign in with Google | Firebase Authentication receives your Google identity, verified email and basic profile to maintain your session and separate workspaces. The Firebase SDK stores session tokens on your device. |
| Link a profile | Firestore receives its financial records, including names, notes, archived items and Trash. Changes and cloud history sync across authorized installations. Signing in or moving a local profile into an account alone does not upload it. |
| Invite someone or join a profile | Firestore stores email-bound invitations, member IDs, email addresses and permissions. You choose how to send the invitation. Members can see records and activity, including recorder labels that may reveal email addresses. |
| Request exchange rates | [Frankfurter](https://frankfurter.dev/) receives a date range and can see your IP address. Automatic lookups can run during entry, when viewing historical reports and in the background. Requests omit account details and financial records. Choose **Settings → Exchange rates → Manual only** to stop automatic requests, even for local profiles. |
| Export, back up or share | Android passes a readable file to the storage provider or recipient you choose. Files can include amounts, names, notes and historical labels even while the screen is masked. |

Google may process IP addresses, app and SDK information internationally to operate and protect its services. See [Firebase privacy and security](https://firebase.google.com/support/privacy) and the [Google privacy policy](https://policies.google.com/privacy).

## Who can see shared data?

The Firebase project operator can administer the underlying data. Within KeelCent, Google sign-in alone gives no access to someone else's profile. Members have individual permissions. A payer label does not grant access.

Removing access cannot recall files or information already copied. A disconnected device can retain cached data until it reconnects and learns of revocation. The [file access guide](docs/portability.md#which-records-are-available) explains checks and timing during export.

## Retention, deletion and requests

Signing out hides account data on the device without erasing it. KeelCent sets no automatic deletion deadline for records, history, Trash or expired invitations. Clearing app storage removes local data, including unsynced changes. Cloud records and copies saved elsewhere remain.

For access, correction or deletion requests, contact your build provider or inviter privately and ask them to reach the project operator. Shared history may need to be retained for other members. Do not post personal requests in GitHub issues or send a password or financial backup. Report app vulnerabilities [privately](SECURITY.md).
