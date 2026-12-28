# Install KeelCent privately

GitHub provides the [source code](https://github.com/KeelMatrix/KeelCent). For a shared profile, get the app from the operator who invited you. An independently built copy uses separate configuration.

## Install on Android 10 or later

1. Get `keelcent-1.0.1.apk` directly from the person running your KeelCent instance. Confirm the SHA-256 checksum with them through a trusted channel. If it differs, stop.
2. Save the APK to your phone and open it in Files. If Android prompts, allow **Install unknown apps** for that file manager only. Tap **Install**, then turn off the permission again. Keep Play Protect enabled. If installation is blocked by device policy, ask the device administrator. [Android installation guidance](https://developer.android.com/distribute/marketing-tools/alternative-distribution)
3. Open **KeelCent**. The release package is `io.github.keelmatrix.keelcent`. The two development installations use separate storage and can stay installed. To move your own profile, follow the [manual backup and restore steps](portability.md#restore-or-migrate).

## Join a shared profile

1. Read **Privacy policy** on the sign-in panel or in Settings. You can use local profiles offline. To join a shared profile, connect to the internet and choose **Sign in with Google** using the exact Google account that received the invitation.
2. On the welcome screen or in Settings, open **Sharing and invitations → Join with a code or QR**. Paste the invitation code or choose **Scan QR code from an image** and select the saved image.
3. Tap **Review invitation**. Confirm your account and the profile reference with the sender. Members will see your email address. If you trust the invitation, tap **Accept invitation**. Open **Account and sync → Sync now** and select the shared profile when it appears.

Each invitation works once within 24 hours. Ask for a fresh one if it expired, was revoked or was declined. New members start with read access. Ask the owner for the permissions you need. Google sign-in alone gives no access to another person's records.

## Update safely

Finish syncing edits. Where authorized, use **Settings → Data and backup → Create full backup** for each profile and protect the readable JSON files. Get the newer APK and checksum from the same operator. Open it and choose **Update**. Afterward, confirm balances, history and pending changes. If Android refuses the update or offers an unexpected new installation, stop and contact the operator. Never uninstall or clear storage to force an update. [Android checks the application ID, signing identity and version code](https://developer.android.com/google/play/app-updates).

## Distribution boundaries for the operator

- **Audience.** This arrangement assumes fewer than 100 people, all personally known to the operator. Google treats that as personal use under its [OAuth policy](https://developers.google.com/identity/protocols/oauth2/policies). A separate release Firebase project does not by itself trigger the production OAuth requirement for a public homepage on a verified domain with terms and privacy links. Reassess before inviting anyone outside that group.
- **Sign-in.** Use an External audience. Google's Personal mode allows only the project creator. With Sign in with Google alone (`openid`, email and profile), [Testing status](https://support.google.com/cloud/answer/15549945?hl=en) does not require a test-user list or impose the usual seven-day authorization expiry. It cannot enforce membership. Keep access controls in Firestore. No [sensitive-scope verification](https://support.google.com/cloud/answer/9110914?hl=en) is needed for these scopes. [Verified branding](https://developers.google.com/identity/protocols/oauth2/production-readiness/brand-verification) is separate. Keep the app name and support contact accurate.
- **Privacy.** Make the policy easily accessible to all invitees before sign-in and keep a reachable operator contact. [Google's user data policy](https://developers.google.com/terms/api-services-user-data-policy) applies even to authentication only. Public availability also requires a privacy policy URL in OAuth settings.
- **Android.** Direct APK distribution does not require Google Play publication. The [Android verification FAQ](https://developer.android.com/developer-verification/guides/faq) excludes direct sideloads from the September 2026 participating-store deadline. Recheck the [rollout](https://developer.android.com/developer-verification) before each distribution as coverage expands in 2027. If verification becomes relevant, Android offers [free limited distribution](https://developer.android.com/developer-verification/guides) for up to 50 devices. Android installation invitations and KeelCent profile invitations are separate.
