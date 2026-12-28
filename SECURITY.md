# Security policy

**[Report a vulnerability privately](https://github.com/KeelMatrix/KeelCent/security/advisories/new)** through GitHub. Please keep exploit details out of public issues, pull requests and CI logs.

Use this channel for suspected unauthorized access, leaked data, invitation misuse, permission bypasses or tampering with financial records. For an ordinary calculation error with no security impact, see [Support](SUPPORT.md).

## What to send

- The affected version or commit, Android version and whether the profile was local, owned or shared.
- The access you expected, what actually happened and which people or records could be affected.
- Minimal reproduction steps with invented names and amounts. Include a proposed fix if you have one.

Never attach a real database, backup, token, signing key, invitation, email address or unredacted log. If a credential may be exposed, describe its type and where it appeared. Contact the operator privately so they can revoke or rotate it.

## Scope and handling

Security fixes target the latest [stable source release](https://github.com/KeelMatrix/KeelCent/releases/latest). Reports about older versions are welcome. Include whether the issue also affects the latest version if you can check safely. There is no separate backport schedule.

Test only with your own synthetic records and an instance you control. Use the [local Firestore emulator](docs/development.md#local-firestore-rule-tests) for authorization tests. Stop if you encounter anyone else's information.

Maintainers use the private advisory to clarify impact, reproduce the issue and coordinate a fix and disclosure with the reporter. Keep discussion private while the issue is being assessed. If you run a separate instance, review both app updates and any associated rules or index changes. Updating the APK alone cannot deploy Firestore rules.
