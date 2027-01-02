# Release verification · 1.1.0

## Income, expenses and reporting

The development and release host suites passed 233 tests per variant. Coverage includes populated upgrades from Room 1–8, matching wallets for different participants, repeat processing after reopening SQLite, manual settlement and deletion during rate retrieval, historical estimates, negative balances, partial totals and drill-downs. Lint reported no errors on all three variants.

A Samsung Galaxy S24 Ultra ran an isolated build with the same application sources, a separate application ID and no Firebase configuration. A temporary instrumented test used only a synthetic local profile. In Russian, it entered 12 USD of income in a KZT profile, verified the USD wallet was selected, created a category from the picker and saved without a conversion prompt. For an expense it selected the dollar wallet and checked that the amount currency changed to USD. It saved 3 USD and verified the increase of 9 USD in the wallet, an automatic dated KZT estimate and access to both display modes. The test packages were removed afterwards.

This exercise covered the local workflow. It did not install a signed upgrade over a personal ledger or repeat a live two-person Firebase session. For release checks use the [operator instructions](release.md). For a manual regression repeat the income and expense steps on a test profile, verify the original amounts after restart, then disconnect before entering a new currency pair. Reconnect and check the posting date and rate source. Check that a manual settlement survives refresh.

# Release verification · 1.0.1

## Account selection

The original app picked the most recent active source account or the first account returned by Room. Local row order could differ between devices. The amount field already used the profile currency. A Compose regression test reproduced the wrong account selection in a synthetic KZT profile by reversing the order of the KZT and USD wallets for the participant.

Version 1.0.1 (12) [prefers a matching active account](ledger.md#money-and-balances). The same screen check passed for both roles in English and Russian, light and dark. It also verified that edits and duplicates of a USD transaction kept the USD account. Separate tests cover archived accounts, recent foreign-currency payments, multiple matches and profiles without a matching wallet.

## Patch validation

Both development variants passed 226 host tests each on the corrected source before the version bump. The 1.0.1 release variant passed the same 226 tests, including migration tests. Lint reported no errors. The remaining warnings concern available dependency or tool updates. No database schema, synchronization format, cloud configuration or dependency change was needed.

The signed package has the same application ID, certificate, permissions and bundled notices as 1.0.0. Version code increased from 11 to 12. Signature, alignment and checksum checks passed. This patch was verified locally. The physical tests below cover the original release.

To verify after [updating in place](private-install.md#update-safely), close any open entry form. In an isolated shared KZT profile with one active KZT and one active USD wallet, open **+** on both installations. Check that the amount and account show KZT. Select USD manually, cancel and reopen **+**. Confirm that the new draft defaults to the KZT account again.

# Release verification · 1.0.0

**The signed 1.0.0 build passed the owner-device checks for a controlled private rollout.** Preserve the original installations and backups. Complete the signing-key backup before handing out the APK.

## What passed

- Both development variants and the non-debuggable release compiled at version 1.0.0 (11). Each ran 223 host tests in 32 suites, including seven populated Room migrations. These are the same test cases across three builds. Lint reported zero errors. The development reports mention Gradle and the Compose BOM and the release report mentions the BOM. No dependency changes were needed.
- All 28 authorization cases passed in the local Firestore emulator. A separate billing-free project has an independent Android client, Google-only authentication, matching web and Android OAuth clients, both release certificate fingerprints and the owner-verified administrator marker. The Frankfurt Standard Native default database matched the exact repository rules, all field exemptions and the ready invitations index. An anonymous administrator read was denied. No real quota stress or public distribution was performed.
- A clean checkout rejected a missing project pin, missing release file and development project mismatch. With a synthetic debug client, the second development build used offline resources. Removing that client without cleaning produced an offline debug APK without stale cloud resources.
- The 66,017,789-byte release APK passed signature, alignment, manifest and [notice checks](licences.md#before-private-distribution). It has a single v3 signer distinct from the development key. A separate signing run reproduced the file exactly. A password-protected test copy signed a challenge verified against the original certificate. An independent, offline owner backup still needs confirmation.
- The installed APK matched the local SHA-256. The release process started and Firebase initialization succeeded with the screen locked. The existing development APK created and reread a synthetic backup in an isolated test database. A separate host check ran the release code against those exact bytes in a new Room database. It verified the independent binding, regenerated IDs, creator separation, duplicate detection, no repeated scheduled postings, USD 228.50 and EUR 13.25, KWD precision, historical conversions, budgets, archives, five active transactions and ten historical events. It reopened the database before comparing results. The host check used a temporary fixture outside the repository.

## Signed release on the Samsung Galaxy S24 Ultra

The signed production APK was exercised on a Galaxy S24 Ultra beside the original development installations. Google sign-in matched the independently verified project owner. The app displayed **Instance administrator** and retained the session across a cold start. Two Android activity launches after a process stop took 187 ms on the empty workspace and 181 ms offline with the fixture (ADB TotalTime, single observations, excluding synchronization time).

- Restored a complete synthetic development backup through Android DocumentsUI. Production had zero cloud ledgers both before and after local restore. Verified Home in Russian dark and English light, then restored system preferences. Opened bundled notices, refreshed Frankfurter rates, checked budget utilization and the completed monthly schedule.
- Saved an all-time report CSV and a new full backup through the same document provider. All five unique CSV rows matched the restored originals in minor units, scales, currencies, accounts and payers, including KWD 1.250. Both backup digests, eleven sections, remapped relationships, archived account, one recoverable deletion, ten events, three budget versions, recurring schedule and skip matched. Independent balances agreed with Home. Reports showed income USD 50.25, estimated expenses USD 11.75 and estimated net USD 38.50.
- Explicit linking created one cloud ledger of 35 rows and six initial entry receipts, with no participants. Imported private history stays local as [documented](migration.md). A reserved test address lacked profile-creation access. The app generated an invitation and QR code, then revoked it. An independent read confirmed revocation. No code was sent and no access granted.
- With Wi-Fi and mobile data off and no active Android network, a USD 1.00 expense reduced the USD balance to 227.50. Both applicable budgets showed the new dollar spent. This survived a process stop and cold restart while the cloud counts were unchanged. After reconnection the app synchronized automatically. Independent inspection confirmed one additional expense in USD under the owner, one new receipt, no duplication and no conflicts.
- Reinstalling the byte-identical signed APK over itself succeeded. The session, administrator status, balances and synchronized state persisted. Cold launch took 203 ms. This tests same-version replacement. A future higher-version APK has yet to be tested. A hot return took 48 ms and Android recorded no release crash or ANR exits. The synthetic profile was moved to recoverable Deleted profiles. Its deletion marker and revoked invitation were confirmed remotely. Three QA documents were removed from the phone after hash verification.

## Private distribution checks

The owner confirmed **External** and **In production** in Google Auth Platform. This concerns Google sign-in. Financial access remains subject to Firestore rules. The APK has not been published or sent to anyone. Before distribution, secure an independent offline copy of the signing key and keep the recovery passphrase separately.

The live checks covered owner access, denial of creation rights for the test address, invitation creation and revocation. Acceptance and restricted-member operations with a second Google account on this exact release remain unverified outside the rules emulator. Confirm them with the first trusted invitee on an isolated profile before sharing financial records. See [private scope](private-install.md), [migration](migration.md) and [release operations](release.md).

## Evidence from earlier builds

The [0.8.x archive](quality-history.md) retains the original measurements and reproduction procedures. Use it to compare results across versions. For the current interruption test, follow the [download recovery procedure](development.md#resume-a-download-after-process-termination).

| Question | Evidence |
| --- | --- |
| How did concurrent edits and revocation behave? | [Two-account development tests](quality-history.md#targeted-follow-up-on-081) |
| How did saving a transaction scale? | [Local performance at four ledger sizes](quality-history.md#local-performance) |
| Can downloads span several daily allocations? | [Simulated recovery](quality-history.md#recovery-exercise) and [current capacity assumptions](synchronization.md#planning-capacity) |
| How were interrupted operations and UI behavior tested? | [Device procedures](quality-history.md#samsung-checks) and [test map](../AGENTS.md#checks) |
