# Licences and third-party notices

KeelCent source is distributed under the [Apache License 2.0](../LICENSE). Keep that licence with copies of the source. The [Apache licence](https://www.apache.org/licenses/LICENSE-2.0) describes preservation of notices and identification of modified files. The project licence does not replace the terms of individual dependencies.

## Android inventory

The [offline notices asset](../app/src/main/assets/THIRD_PARTY_NOTICES.txt) lists resolved module coordinates, licence declarations and bundled acknowledgements. KeelCent includes the asset in both development variants. See Google's [open source notices guidance](https://developers.google.com/android/guides/opensource).

For 0.8.0 the resolved `debugRuntimeClasspath` had 201 distinct coordinates and `debug2RuntimeClasspath` had 195. The difference was six Compose tooling and preview coordinates. The combined review examined 151 cached Android and Java archives. The other coordinates include platforms and multiplatform metadata. Executable code can contain fewer components than the resolved graph.

| POM declaration | Coordinates | Examples and evidence |
| --- | ---: | --- |
| Apache-2.0 | 182 | AndroidX, Compose, WorkManager, Room, Kotlin, coroutines, ZXing, Firestore and gRPC |
| BSD-3-Clause | 2 | DataStore's external protobuf and [protobuf-javalite](https://github.com/protocolbuffers/protobuf/blob/v36.1/LICENSE) |
| MIT | 1 | Animal Sniffer annotations |
| Go licence | 1 | [RE2/J 1.6](https://github.com/google/re2j/blob/re2j-1.6/LICENSE), 2009 Go Authors terms |
| Android SDK licence | 13 | Google Play services, Google ID, reCAPTCHA, Firebase Auth and Auth interop. See [Android SDK terms](https://developer.android.com/studio/terms). |
| Play Core and Play Integrity terms | 2 | [Play Core](https://developer.android.com/guide/playcore), [Play Integrity](https://developer.android.com/google/play/integrity/terms) and [Google APIs terms](https://developers.google.com/terms) |

Omitting Firebase project files disables KeelCent's live cloud setup. The build still resolves Google SDK binaries. Before distribution, review the current SDK and API terms for the intended channel alongside this technical inventory.

## Verify or regenerate

Build both APKs first using the [development instructions](development.md). Run these one-line commands from the repository root. Use the appropriate Gradle wrapper launcher and Python 3.10 or newer. Save reports as UTF-8 plain text under the ignored build directory.

1. `./gradlew --console=plain :app:dependencies --configuration debugRuntimeClasspath > app/build/runtime-debug.txt`
2. `./gradlew --console=plain :app:dependencies --configuration debug2RuntimeClasspath > app/build/runtime-debug2.txt`
3. `python tools/notices.py app/build/runtime-debug.txt app/build/runtime-debug2.txt --check`

After a dependency change, remove `--check` from the last command to regenerate the asset. Review changes to declarations, copyright holders and notice texts. Rebuild both APKs and check for `assets/THIRD_PARTY_NOTICES.txt` and readable notices in Settings.

[The generator](../tools/notices.py) reads selected versions from the dependency reports, follows parent POMs and examines local AARs, JARs and nested JARs in the same Gradle cache. It uses the Python standard library without downloading components. The Google libraries supplied 98 named acknowledgement entries across their indexed text resources. The generator follows their byte offsets, normalizes whitespace at line ends, groups matching texts and preserves distinct bundled notices. RE2/J's separate Go terms come from the matching copyright block inside a cached Cronet notice. `LicenseRef-` names identify local descriptions of vendor terms. Review upstream changes manually, including any newly introduced terms, additional assets or notice formats.

The inventory covers these Android runtime graphs. Host test runners, Gradle plugins and the local Firestore test workspace are development tools. Check their upstream terms if redistributing those tools separately.

## Before private distribution

A separate 0.8.1 build with a local test ID and no Firebase configuration resolved 195 release components. All appeared in the 201-component inventory. Its APK contained one notice asset identical to the build input. This verifies packaging for that dependency graph. Repeat the comparison using `./gradlew --console=plain :app:dependencies --configuration releaseRuntimeClasspath` and inspect the actual signed package and Settings screen before distribution.

Keep attribution accessible and preserve applicable vendor terms. In particular, see the [Play Core terms](https://developer.android.com/guide/playcore) for redistribution within the app. Review [Google OAuth production requirements](https://developers.google.com/identity/protocols/oauth2/policies#homepage) separately from dependency notices. The operator needs a public app description on a verified domain they own, with links to terms and a privacy policy. Check the [user data disclosures](https://developers.google.com/terms/api-services-user-data-policy) against real use. These requirements do not require publishing the APK or repository. No production domain or policy pages were verified in this pass.
