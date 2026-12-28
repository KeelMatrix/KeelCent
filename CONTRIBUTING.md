# Contributing to KeelCent

Thanks for helping improve KeelCent. Documentation fixes, translations, reproducible bug reports and small code changes are all welcome. Follow the [code of conduct](CODE_OF_CONDUCT.md). For a suspected vulnerability, use [private reporting](SECURITY.md).

## Make a change

1. Search [existing issues](https://github.com/KeelMatrix/KeelCent/issues). For a large change, describe the user problem and discuss the approach first. Small corrections can go straight to a pull request.
2. Fork the repository, clone your fork and create a branch from the current `main`. Use the [developer setup](docs/development.md#build-from-a-clean-checkout) to build locally. Most changes need only JDK 17 and the Android SDK.
3. Reproduce the behavior with synthetic records. For a bug, add a test that fails before the fix where practical. Keep changes focused and avoid unrelated formatting.
4. Run the relevant checks below. Commit with your own Git identity and open a pull request against `main`. Describe what changed, how you tested it and anything still unverified.

## Choose your checks

Run these from the repository root. Use `.\gradlew.bat` in PowerShell.

| Change | Useful first check |
| --- | --- |
| Money, transfers or recurring entries | `./gradlew :app:testDebugUnitTest --tests 'io.github.keelmatrix.keelcent.data.*'` |
| Database schema or persistence | `./gradlew :app:testDebugUnitTest --tests 'io.github.keelmatrix.keelcent.storage.*'` |
| Synchronization or permissions | `./gradlew :app:testDebugUnitTest --tests 'io.github.keelmatrix.keelcent.cloud.*'` and the [rules emulator](docs/development.md#local-firestore-rule-tests) |
| UI or localization | `./gradlew :app:testDebugUnitTest --tests '*HostScreenTest' :app:lintDebug` |
| Documentation | Preview the Markdown, follow changed links and check command examples. |

To reproduce both Android variants in CI, run `./gradlew :app:assembleDebug :app:assembleDebug2 :app:testDebugUnitTest :app:testDebug2UnitTest :app:lintDebug :app:lintDebug2 --continue --no-scan`. The [CI workflow](.github/workflows/ci.yml) also checks exported Room schemas and runs the Firestore authorization suite separately. No production credentials are needed. A maintainer may need to approve the first workflow run from a fork.

## Protect user data

- Use invented examples. Never submit account information, Firebase client files, secrets, signed builds, private logs or financial backups. See [Privacy](PRIVACY.md).
- Preserve original amounts and currency precision. Explain rounding or reporting changes and test missing conversions and transfers.
- Include a non-destructive migration, exported schema and populated upgrade tests for schema changes. Keep pending edits recoverable.
- Enforce authorization in Firestore rules as well as the UI. Test denied operations with the local emulator.
- For visible changes check English and Russian, both themes, masking and large text. If you could not exercise a device, say so.
- For dependency changes, review [licences and notices](docs/licences.md). Mention any change in network use or permissions.

The [architecture guide](docs/architecture.md) explains where changes belong. Contributions are submitted under the repository's [Apache 2.0 license](LICENSE).
