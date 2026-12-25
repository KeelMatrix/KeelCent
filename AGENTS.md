# KeelCent contributor guide for agents

## Scope and safety

This repository contains a Kotlin Android app and a separate deny-all Firestore configuration. Milestone 2 is an offline UI prototype. Keep financial data in memory. Do not introduce authentication, cloud access, production resources, monitoring, billing, CI/CD or persistent financial records. Never deploy or change cloud resources as part of an app build. Treat user instructions for the current milestone as authoritative.

* Start with the relevant files below. Avoid broad scans, sibling repositories, repeated equivalent commands and unrelated edits. Limit routine repository state checks to four commands. Use RTK where helpful, especially for noisy output, and bound fallback logs to relevant errors.
* Use the installed Caveman skills when relevant for concise communication, review, commits and summaries. Never compress instructions, source or project configuration. Keep public docs platform-neutral. Present user-facing commands as one-liners.
* Work autonomously on reversible, requested changes. Explain consequential decisions first and ask before destructive actions, new paid services or scope changes. Never add compatibility behavior unless explicitly requested.
* Keep Firebase client files, project aliases, credentials, signing keys, local SDK paths and device captures out of Git. No private identifiers in examples. Never read or print secrets to debug a build.
* Commit validated increments and push to `origin/main` as KeelMatrix, using the repository's configured GitHub identity for both author and committer. Verify attribution. No co-authors, tags, releases, workflows or CI triggers. Never discard existing work. Await milestone approval before starting the next one.

## Build boundaries

Read `docs/development.md` for the portable toolchain, side-by-side APKs, devices and optional independent Firebase setup. Use JDK 17, the installed Android SDK and the pinned wrapper. No Android Studio or emulators. Keep builds lightweight and avoid concurrent Gradle invocations on constrained hosts.

* `settings.gradle.kts`, `build.gradle.kts` and `app/build.gradle.kts` configure repositories, built-in Kotlin, Compose, SDK levels and build types. Keep both development application IDs and distinct launcher names. Never wire production credentials into either.
* `gradle.properties` caps workers and JVM heap. The first build needs access to Google's Maven repository and Maven Central. Use `--offline` only once dependencies are cached.
* `firebase.json` and `firestore.rules` are separate infrastructure. Do not loosen rules to make a demo work.

## Source map

Start under `app/src/main/java/io/github/keelmatrix/keelcent/`. Unit tests mirror that package in `app/src/test/java/`.

* `data/Ledger.kt` defines positive minor-unit entries, reference checks, ordering, account balances and the fixed demo conversion. Transfers require distinct accounts and affect neither income nor spending. Aggregate displayed entries so the rows reconcile with totals.
* `data/SampleRepository.kt` seeds three profiles relative to the supplied local date, including three completed months. Each update validates the profile and replaces an immutable snapshot.
* `data/HistoryFilter.kt` provides shared date, type, category, member and text search. Apply the same filters for chart drill-downs and History.

## Checks

For balances and sample integrity use `./gradlew :app:testDebugUnitTest --tests io.github.keelmatrix.keelcent.data.SampleRepositoryTest`. For filtering use `./gradlew :app:testDebugUnitTest --tests io.github.keelmatrix.keelcent.data.HistoryFilterTest`. Both run in `./gradlew :app:testDebugUnitTest --tests 'io.github.keelmatrix.keelcent.data.*'`.

From the repository root, substitute the host's Gradle wrapper launcher as appropriate. For a build-only change, start with `./gradlew :app:checkDebugAarMetadata :app:checkDebug2AarMetadata`. Run targeted unit tests when changing data or filtering. Before delivery, run both variants' unit tests, lint and assemblies. Check each APK signature and manifest with SDK tools. Verify UI on a user-authorized physical test device, including both languages and themes. Avoid storing device identifiers or unrelated phone data. Record gaps honestly.

Keep this file current with the source map, interaction contracts and verified commands as the project evolves.
