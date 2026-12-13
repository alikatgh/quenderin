# Release & store submission

The signing, build and console path for native app updates. Never add credentials
to this record or create new credential files. Use the established project wrapper
or already-authorized signing configuration. A debug build is not a signed store release.

## 12–13 December 2026 — Apple 0.6.5 (build 38), Android 0.6.5 (versionCode 10, ChatGPT-style chat UI), and CI hardening

Source preparation, dependency hygiene, and hosted release candidates refreshed on
`main` (no local model weights were downloaded, no simulator or physical device was
run, and no signed store upload was pushed from this workspace):

- **Apple `0.6.5` (PR `#305`, build floor `38`) with CryptoKit OS-only encryption.**
  PR `#304` replaced the non-exempt custom crypto path with OS-provided Apple
  CryptoKit (enabling France App Store distribution without an ANSSI declaration),
  and PR `#305` bumped iOS and macOS to `MARKETING_VERSION = 0.6.5` with
  `CURRENT_PROJECT_VERSION = 38`. App Store Connect submission remains gated on
  running Xcode Cloud / reviewing in Chrome profile **Apple Developer**.
- **Android `0.6.5` (`versionCode = 10`, `targetSdk = 36`) + ChatGPT-style chat UI.**
  PR `#319` aligned `android/app/build.gradle.kts` (`versionName = "0.6.5"`,
  `versionCode = 10`, `compileSdk = 36`, `targetSdk = 36`) and refreshed the Play
  release notes and generated website docs. PR `#320` (`6fa863fd`) overhauled the
  direct AI chat experience (`ChatScreen.kt`, `ResponseActions.kt`, `Markdown.kt`,
  `MarkdownParsing.kt`) with full-width editorial assistant replies, selectable
  prose, language-labeled copyable code blocks, a unified rounded-24dp multi-line
  composer, a streamlined model pill + one-tap `New chat` top bar, starter cards,
  and smart streaming scroll.
- **Hosted unsigned Android beta candidate staged & verified.**
  Workflow `android-beta-candidate.yml` (`run 48988668618`, draft tag
  `android-beta-0.6.5-candidate-6fa863f`) built the post-PR `#320` unsigned release
  bundle (`quenderin-android-0.6.5-10-6fa863f-unsigned.aab`, SHA-256
  `95a67bced683322fc254534996f9ca474236f79a6a09d9da8de9cbd6d88498ef`). Live Google
  Play Console check on 12 December (Chrome profile **Albert - Main - CMax**)
  confirmed Closed testing - Alpha (`4700414835984777148`) currently serves
  `0.6.4 (9)` (10 December 2026) with the 12+ opted-in tester threshold met (14-day
  Production clock running) and zero active policy banners. Offline signing via
  `tools/android-release/sign-with-prompts.zsh` against the active upload certificate
  (`88:0A:CA:18:…`) and Play Console upload remain owner-gated steps.
- **Website, CI, and formatting hygiene.**
  Updated `quenderin.org` (Cloudflare Worker) and `quenderin.pages.dev` (Pages) to
  serve the `0.6.5` docs. Updated `tools/github_dependency_snapshot.py` detector pin
  to `1.5.1` to match `gradle/actions/setup-gradle@v6.4.1`, added Maven Central
  mirror fallback (preserving exact SHA-256 verification) in `.github/workflows/ci.yml`,
  tightened `.github/dependabot.yml` compatibility ignores, and added root
  `.editorconfig` and `.prettierignore` rules.

## 29 November 2026 — signer pin matches the active Play upload certificate

`tools/android-release/sign_aab.py` now pins the upload certificate Play activated
on 2026-11-11T13:57:55Z:

- SHA-256 `88:0A:CA:18:0C:19:3B:CB:D6:70:F1:AF:DD:C2:B0:E1:5E:95:F7:55:77:18:05:E4:70:AA:5E:75:38:4F:8B:6F`
- SHA-1 `A5:34:0E:4D:EF:C0:9B:A6:06:AB:14:CC:CF:F8:31:52:BA:05:02:6E`

The previous upload certificate
`8B:38:F4:E5:85:88:3A:B7:37:F2:91:8F:49:90:BA:40:17:67:A0:39:37:EB:2A:68:72:88:BD:E3:E9:49:CF:3D`
was retired on that activation. These values match the 22 November Play
signing-state record in this file. The repository has no public certificate PEM
for an independent fingerprint check. Albert should confirm the fingerprint in
Play Console (App integrity, Upload key certificate) before a signed bundle is
uploaded. This pin change did not sign or upload a bundle.

## 24 November 2026 — Apple 0.6.3 / build floor (35), Android updates, and store handoff refresh

Source preparation refreshed on `main` ahead of store uploads (no signed store
archive was created or submitted from this workspace, no model weights were
downloaded locally, and no simulator or physical device was run):

- **Apple marketing version `0.6.3` (PR `#247`) and build floor raised `31 -> 35`.**
  PR `#247` (`5e7b4d1`) bumped `MARKETING_VERSION` to `0.6.3` because iOS `0.6.2`
  and macOS `0.6.1` are already Ready for Sale on the App Store. This update
  raises `CURRENT_PROJECT_VERSION` from `31` to `35` in
  `apple/QuenderinApp/project.yml` (both `Quenderin` iOS and `QuenderinMac`
  macOS targets) and all four matching build configurations in
  `apple/QuenderinApp/Quenderin.xcodeproj/project.pbxproj`, keeping the source
  floor strictly above processed App Store Connect build `34` while Xcode Cloud
  workflow **Bonsai 2 App Store** (`76741952-1095-40B7-AA3D-9DA19B3682F2`, Chrome
  profile **Apple Developer**) assigns live cloud build numbers.
- **Android bumped to `0.6.3` / `versionCode = 8` / `targetSdk = 36` (matching Apple `0.6.3`).**
  Aligned `android/app/build.gradle.kts` (`versionCode = 8`, `versionName = "0.6.3"`,
  `compileSdk = 36`, `targetSdk = 36`) with Apple's `0.6.3` release train on top of
  PR `#227` (`ee63104`, 21 Android Gradle/AndroidX updates), Kotlin 2.x `compilerOptions`
  (`ecdafcf`), the 22 November Kromoss + Hex speech source integrations (`3364a3c`), and
  the 24 November `model-releases.json` refresh (`4260046`). Live Play Console check on
  25 November (Chrome profile **Albert - Main - CMax**) confirmed Closed testing - Alpha
  still serves `2 (0.2.0)` (Jul 12, 2026) with an empty draft `6 (0.6.0)` and `7` opted-in
  testers; active Play upload certificate
  `88:0A:CA:18:0C:19:3B:CB:D6:70:F1:AF:DD:C2:B0:E1:5E:95:F7:55:77:18:05:E4:70:AA:5E:75:38:4F:8B:6F`
  matches the local reset keystore (`upload-keystore.p12`, outside git). The
  previous upload certificate `8B:38:F4:E5…` was retired on 11 November 2026.
- **Store copy & open compliance gates.** Refreshed
  [the 0.6.1 store draft](releases/2026-11-09-native-061/store-copy.md) to reflect
  Kromoss and Hex as experimental source integrations (`inferenceVerified: false`),
  separate from live store builds (`0.6.0` on App Store, `0.2.0` on Play Closed
  testing - Alpha). Open owner gates remain unchanged: Apple export compliance /
  French encryption filing (Issue `#217`), Play `Declare your trader status`
  banner, and Play Production 12-tester / 14-day threshold (`7` opted-in as of
  22 November).

## 22 November 2026 — Google Play upload-key verification & live console refresh

Google Play Console (`ai.quenderin.app`, checked read-only in **Albert - Main - CMax**)
shows two material changes since the 9 November record:

- **Upload key reset is now active.** `appSigning:getPlaySigningState` records the
  replacement upload certificate SHA-256
  `88:0A:CA:18:0C:19:3B:CB:D6:70:F1:AF:DD:C2:B0:E1:5E:95:F7:55:77:18:05:E4:70:AA:5E:75:38:4F:8B:6F`
  (SHA-1 `A5:34:0E:4D:EF:C0:9B:A6:06:AB:14:CC:CF:F8:31:52:BA:05:02:6E`) as active
  (reset activated `2026-11-11T13:57:55.000Z`). That matches the local reset keystore
  (`upload-keystore.p12` and `upload_certificate.pem`), although the older local
  `upload-key-reset.receipt.json` file was never updated after submission.
- **Closed testing and policy state.** Closed testing - Alpha
  (`4700414835984777148`) remains **Active** across 178 countries serving live release
  `2 (0.2.0)` (12,427 supported devices, `quenderin-testers@googlegroups.com`), with
  draft `6 (0.6.0)` containing no AAB (`Latest version: -`). **Policy status** shows an
  enforcement error (`App must target Android 16 (API level 36) or higher`, enforced
  31 August 2026) against that older live `0.2.0` binary; `main`
  (`android/app/build.gradle.kts`) already sets `compileSdk = 36`, `targetSdk = 36`,
  `versionCode = 7`, and `versionName = "0.6.1"`. Production remains **Inactive**
  (`7` opted-in testers; needs `>= 12` opted-in testers for `>= 14` days), and the
  console displays the banner `Declare your trader status`.

No Android AAB was built, signed, or uploaded on 22 November 2026
(`android/keystore.properties` is still absent in the repo checkout, and Play Console's
public listing for `ai.quenderin.app` was not promoted). Apple App Store Connect and
Xcode Cloud (`0.6.0` live / `0.6.1` prepared, Issue #217) were not re-checked in this
session because only Chrome profile **Albert - Main - CMax** was attached to browser
automation and **Apple Developer** must remain isolated in its own profile.

## 9 November 2026, evening — 0.6.1 drafts saved, not submitted

Source for this candidate is main `6e87618908b2f919c929d9cf7ae4cfa87df0885f`
(PR #220). It includes the 0.6.1 preparation and the on-device roles, checker,
Look and Listen, local tools, Doctor, and Practice. GitHub CI
[run 42587997731](https://github.com/alikatgh/quenderin/actions/runs/42587997731)
succeeded on that commit. That is hosted compilation and fixtures. It is not
tested inference, not a simulator or device run, and not a signed archive.

App Store Connect, in the Chrome profile **Apple Developer**, shows iOS and
macOS **0.6.0** still **Ready for Sale**. The public lookup is unchanged.
New **0.6.1** versions were created for both platforms and left at **Prepare
for Submission**, with automatic release after approval. Their English
description, What's New, and review notes match
[the 0.6.1 store draft](releases/2026-11-09-native-061/store-copy.md). No
build is attached. Nothing was submitted for review.

The highest processed build is **34**, from
`a6f6454fef670edac1f4500b9d60d7a5d6b74723`. Xcode Cloud run 34 is the latest
and its workflow result is **Failed**. The next Cloud counter would be 35.
The existing workflow **Bonsai 2 App Store**
(`76741952-1095-40B7-AA3D-9DA19B3682F2`) is manual on `main` and runs two
tests plus two archives. It was not started. The team has eight Xcode Cloud
products, and this session could not read the live remaining compute hours.
The 3 November reading of 21 minutes is historical. Local disk was under 5 Gi
free, so no local archive was made.

Android was not signed or uploaded. The keystore at the canonical path is the
approved reset certificate `880aca18…84f8b6f`. Its receipt still says the
reset was not requested and the certificate is not registered for Play. On
9 November the last verified registered upload certificate was still
`8b38f4e5…949cf3d`. That certificate was retired when the upload key reset
activated on 2026-11-11T13:57:55Z; the active certificate is the 22 November
record above.
`android/keystore.properties` is absent. The Play Console shell for **Albert -
Main - CMax** loaded the existing app URL and did not include the certificate
record. The public Play page for `ai.quenderin.app` is still HTTP 404.

Issue #217, the French encryption filing, is still open. Builds 33 and 34
record `usesNonExemptEncryption` false. No new classification was entered for
0.6.1, because there is no 0.6.1 build to attach it to.

## 9 November 2026 — native 0.6.1 preparation, not a submission

Public App Store listing for app **6789854363**, bundle `ai.quenderin.Quenderin`,
shows **0.6.0** released **1 November 2026** (`currentVersionReleaseDate`
`2026-11-01T22:30:52Z`). The public what's new matches the 28 October 0.6.0
draft. That public release supersedes the 29 October statement that no 0.6.0
App Store submission was established. The public lookup has no
`CFBundleVersion`. iTunes Lookup fields do not include a build number.

Google Play's public page for `ai.quenderin.app` returned **HTTP 404** on
9 November. Play Console was not opened. The highest version code in source
before this preparation was **6**. The latest unsigned GitHub draft remains
[Android 0.6.0 (6)](https://github.com/alikatgh/quenderin/releases/tag/android-beta-0.6.0-candidate-0ad249d)
at `0ad249dfd6cf09a2f2e437b2ee7576ee990b4485`. That draft is not a Play upload.

The next native candidate is main `2875d5174e6d3249bbfd3f7aed906f254f6f1a3f`
(Turnstone, [PR #218](https://github.com/alikatgh/quenderin/pull/218)).
Prepared versions, not yet archived or uploaded:

- Apple marketing version **0.6.1**, build floor **31**. The last Cloud archive
  recorded in this file is build 30, and historical App Store build numbers
  matched Cloud build numbers (19, 22). Floor 31 was **not** read from App
  Store Connect. Do not archive it if a build above 30 was already processed.
- Android **0.6.1 / versionCode 7**. This is above the last known Play upload
  **2 (0.2.0)** and the unsigned draft code 6. It was **not** confirmed in
  Play Console.

Store draft copy is in
[the 0.6.1 notes](releases/2026-11-09-native-061/store-copy.md). Turnstone
changes local chat, model choice, one named note, one live writer, tool
switches, and an on-device hold for a sensitive reply. It does not change
remote crypto or add a destination. Host checks on this preparation passed:
Turnstone adaptation parity (13 shared ids), Muse metadata (22 records), and
catalog parity (28 models). Those checks are source and metadata evidence.
They are not tested inference, a rendered journey, or a signed artifact.

Nothing was submitted. The release gates below are still closed:

- **Store login.** This environment has an empty Chrome Default profile only.
  The required **Apple Developer** and **Albert - Main - CMax** profiles are
  absent. No new sign-in was started. Xcode Cloud was not started. Play
  Console was not opened. Live console build counters, review state, privacy
  answers, and track membership were not refreshed.
- **Android upload key.** `android/keystore.properties` is absent. No key was
  generated or registered. The 28 October finding stands: the registered
  upload certificate is unchanged and the private key was not available. The
  0.6.1 unsigned export was not dispatched. The exporter accepts a commit only
  after it is on `main`, and signing still cannot follow.
- **Export compliance.** This repository still has no French declaration,
  filing reference, territory change, or `ITSAppUsesNonExemptEncryption`
  value. The public 0.6.0 release does not record which answer Apple accepted
  for that build. Turnstone does not change the Noise inventory, so a new
  build still needs the owner's determination before distribution.
- **Required signed checks.** GitHub CI
  [run 42559149325](https://github.com/alikatgh/quenderin/actions/runs/42559149325)
  on `2875d517` had the native hosted jobs green: iOS QuenderinKit tests, iOS
  simulator-SDK compile, Apple Prism framework, Android core, Android debug
  APK, JNI syntax, and catalog parity. **Desktop native runtimes (macos-15)**
  was still compiling the desktop addon when this note was written, so the
  workflow was not complete. That desktop package is the Electron lab build,
  not the Mac App Store app. No Xcode Cloud run and no signed Android artifact
  exist for `2875d517` or for 0.6.1. Cloud UI journeys were already incomplete
  on 29 October; they have not been rerun. The public App Store privacy label
  still says **Data Not Collected**. Store privacy answers were not changed.

No model weights were downloaded. No simulator or physical device was run
for this preparation. Hosted CI's simulator-SDK compile, when green, is
compilation evidence only.

## 29 October 2026 — native integration evidence

The final integration preserves the Apple application and dependencies from
`a366f137c6293d9cccf70b384df8fcec6165eb6b`, with the independently reviewed,
test-only accessibility correction in `d2efd3b`, and Android source at
`25e50b497867383fa8755995f7b0093823fc8eb1`. The Apple tree matches `d2efd3b`
and the Android tree matches that exact Android revision; shared runtime, remote-SDK and release dependency
inputs are unchanged between them. Android retains its hosted-UI test dependency
additions. This integration is separate from store publication.

Cloud build 30 was started manually at the Apple revision above with the two
synthetic Test actions (iOS and macOS) and two signed Archive actions. The included
25-hour team allowance showed zero used immediately before the run. At the latest
observation, both signed Archive actions succeeded and iOS Test is still running.
The macOS journey failed because its exact error assertion read an empty
accessibility label. The retained recording shows the expected HTTPS error,
preserved server and email, cleared password, and disabled authorization. The
reviewed correction reads macOS static text through its value; its Cloud runtime
verification is still pending. This is not a passing Cloud result or evidence
of complete Apple runtime readiness.

Android's bounded, manual
[hosted UI run 40788876323](https://github.com/alikatgh/quenderin/actions/runs/40788876323)
at the Android revision above passed all four synthetic UI tests. Seven selected
PNGs were inspected, including the intentional offline reporting error, keyboard,
200% font and navigation-rail states. These results do not establish live
provider inference, successful report delivery, physical-device behavior or a
signed Play artifact. The reporting helpers and receiver fixtures are source
and synthetic-test evidence only.

The current published privacy HTML has SHA-256
`0a294395995ad23ebb4069ccb0e3a255fae2c3cc95f6b3ad8c61187e09b3ef5c`;
this integration retains that exact HTML and its matching policy source.
The Android upload key remains unavailable; its private human-entry step and
Google registration are outstanding. France remains enabled, while the owner's
ANSSI/export-compliance determination and filing evidence are unresolved as
described below. No 0.6.0 App Store or Play submission is established, and the
native update is not ready for publication while these gates remain open.

## 28 October 2026 — native 0.6.0 preparation

The user authorized updated iOS, macOS and Android store submissions. Preparation
started from main `b8ef18558dab1693c0baa666378dafd7c66a5f9a`; release changes
are prepared on `codex/native-060-20261028` in
[PR #196](https://github.com/alikatgh/quenderin/pull/196). Store drafts and source
preparation are separate from signed archives, uploads and review submissions.

Live console refresh in the established profiles:

- Apple iOS and macOS **0.5.0 (22) Ready for Distribution**. Both **0.6.0**
  drafts now show **Prepare for Submission**, with automatic release after
  approval selected. The existing App Store build is 22; source floor is 23.
- Xcode Cloud's included 25-hour team allowance showed **16h22 used / 8h38
  available** immediately before build 23, resetting October 28 at 15:02 local.
  No plan was changed. The existing workflow now starts manually from the 0.6.0
  branch; its obsolete automatic branch trigger was removed. Both archive actions
  in [build 23](https://appstoreconnect.apple.com/teams/f68608a6-96f8-4330-b123-b99c104eec71/xcode-cloud/products/4F96019F-D3C2-4ECE-AA57-12D901AC24A3/builds/d7febd65-02c0-4f8a-b395-b2a7bd5f07dd/summary)
  at `fafcbe0340d4d4c11ad00504deb7187db4e42b46` stopped during post-clone SDK
  staging, before archives or uploads. The generic error matches a reproduced
  Python 3.9.6 missing-`tomllib` failure; the Cloud log did not expose its Python
  version. The fix selects Python 3.11+ for source validation within the existing
  SDK watchdog. A new Cloud run must establish the repair. Recheck capacity
  before that run.
- Google Play still has **2 (0.2.0)** active on **Closed testing - Alpha** and
  the existing draft is now named **6 (0.6.0)** with updated release notes but
  without a new bundle. Source targets **0.6.0 / 6**. No new signed bundle has
  been uploaded. The live dashboard shows **7 opted-in testers** and disabled
  production access; Google requires at least **12 for 14 continuous days**.

[Cloud build 24](https://appstoreconnect.apple.com/teams/f68608a6-96f8-4330-b123-b99c104eec71/xcode-cloud/products/4F96019F-D3C2-4ECE-AA57-12D901AC24A3/builds/97eb2cd4-b02f-4273-84f3-5fda6113fc52/summary)
at `8b368d1b80e019963a7273e81c36027e5f1ef1df` passed Python bootstrap and
source validation, then compiled the host library, bindings and first two Apple
targets. Both actions stopped before archives when an Intel-target build could
not load `curve25519_dalek_derive`. This strongly matches the documented
[macOS 27 stripped-proc-macro defect](https://github.com/rust-lang/rust/issues/157750);
the malformed dylib itself was unavailable, so its precise loader failure is
unconfirmed. The Apple-only Cargo build-dependency strip override now preserves
host proc-macro dylibs. It changes neither the shipped target's strip profile nor
the Rust/dependency pins or cryptography.

[Cloud build 25](https://appstoreconnect.apple.com/teams/f68608a6-96f8-4330-b123-b99c104eec71/xcode-cloud/products/4F96019F-D3C2-4ECE-AA57-12D901AC24A3/builds/80860668-005c-47c0-924b-ddf1072f10b6/summary)
at `9c9bffbd3655fc9ec16d272c065c57cf1828b12f` passed SDK/runtime preparation,
archives and signed exports. The final unchanged remote-crypto gate then rejected
the exports. Inspection of the exact Mac App Store package and archive log found
all nine roots supplied to the linker, followed by default executable stripping;
both final architectures lost the required exports. Release application targets
now use `STRIP_STYLE=non-global`; the next signed exports must pass the same gate.
Local signature trust verification of the downloaded package was unavailable
(`CSSMERR_TP_NOT_TRUSTED`); metadata matched the expected team. This is not proof
of a signature-integrity failure or a passing local signature check.

The same source passed hosted iOS/macOS test-bundle compilation. Android's complete
APK/AAB build passed compilation, but its final dependency-alignment check failed.
The JNI CMake applied 16 KiB flags only to `SHARED` targets, while pinned ggml CPU
plugins use `MODULE`. A configure-only regression demonstrates that omission;
directory link options now cover both. Final packaged APK/AAB verification remains
required; the exact first rejected packaged DSO was not retained by that CI job.

The release packaging changes require the pinned real remote-crypto SDK in the
normal Prism/image packages, and verify final native payloads and provenance.
Apple Cloud staging and signed-export checks fail closed when the SDK or its
archive proof is missing or stale. Android export retains the main-source,
version, digest, unsigned/draft and no-overwrite gates. The private upload key
is still missing; the nonsecret Varlock-backed human signing command is in
[tools/android-release](../tools/android-release/README.md). Do not repeat the
previous broad key/password search or generate/reset an upload key implicitly.

The [privacy policy source](legal/privacy-policy.md), matching HTML, Apple
manifest and [store guidance](STORE_SUBMISSION.md) now distinguish local use
from optional direct DeepSeek and configured server/Host destinations. Store
copy is in [the 0.6.0 drafts](releases/2026-10-28-native-060/store-copy.md).
The old OS-only encryption exemption assertion is removed; complete the exact
artifact's export-compliance determination before distribution.

The privacy-only website candidate retains the exact active Worker module and
all 112 historical asset inputs except `privacy.html`. Its inline theme setup
avoids a dependency absent from those deployed assets. Independent content review,
secret scans and rendered preview passed. Automatic approval review initially
rejected possible service/environment grouping-tag normalization; the user
explicitly approved that specific publication and risk afterward. The policy is
now **published** at [quenderin.org/privacy](https://quenderin.org/privacy):
version `1c0320c7-15a4-42e0-9560-819dcc1edb42`, deployment
`02bb09ef-37f5-4f50-8a35-c504c28363c1`, 100% traffic on October 28.
The uploader changed only `/privacy.html` (110 public assets reused). Readback
matched the prior Worker ETag, bindings, compatibility, standard usage model,
asset routing and headers; the primary-domain page rendered the October 28
policy. A separate raw preview HTTP hash probe returned 403; it is not recorded
as a passing hash check. Store privacy declarations have not yet changed.

Hosted Debug test compilation first exposed an export-whitelist linker failure
when Xcode made QuenderinKit a dynamic package product. Scoping it to Release did
not repair the actual hosted Debug build: SwiftPM's Xcode bridge imparts those
flags across configurations. The revised contract retains all nine exact real
SDK/proof roots with `-u` and uses nonrestrictive `-export_dynamic`, preserving
Swift APIs without an export whitelist. More ordinary globals may remain exported;
hosted test-bundle linking, actual artifact size and exact signed Release export
verification remain required. Source fixtures alone do not establish them.

The user has approved bounded Xcode Cloud native tests and the free standard
public-repository GitHub-hosted Android test route, using synthetic fixtures.
No local simulator/emulator, physical-device run or local model-weight download
is authorized by those exceptions. Keep cloud execution, rendered results,
real inference and physical-device evidence distinct.

Remaining release gates: current hosted and signed-artifact checks; changed
native consent, credential persistence and rendered journeys; accurate live
privacy declarations and public policy; Google in-app reporting compliance;
and Android signing. The user authorized locating the existing upload key and
preparing a replacement if unavailable. A bounded metadata search found no usable
path or signing job; repository and `github-pages` environment secret counts are
zero. Historical encrypted-store/vault contents remain unverified. Private key
generation and Google registration have not occurred, and the registered upload
certificate pin remains unchanged. These gaps are not passing checks, and no
0.6.0 submission is established by this preparation.

Cloud build 26 was started manually at `2924041e24d07d17432de12f72eb0f2cb2c9ad60`
with one iPhone 17 / iOS 27 test destination, one Mac destination, and the two
existing archive actions. Test plans are required, serial, and bounded to 300
seconds per test. Included team capacity was 8h04 available of 25h before the
run. No paid plan or automatic trigger was enabled. Hosted checks then caught
the generated inference-performance cache identity left stale by the JNI CMake
change. Both platform constants are now regenerated; fresh hosted checks remain
required for that corrected revision.

Build 26's **iOS and macOS archive actions passed**, including the unchanged
signed-export crypto checks. Its test actions failed before the journeys: iOS
lacked simulator slices in the Prism/image frameworks; the separate Mac
`test-without-building` host had no cloned-source path. Test preparation now adds
genuine, verified simulator variants only for iOS `build-for-testing`; the
transported test phase validates genuine Cloud context and its test-products
directory. Build/archive source and signed gates stay intact. Independent review
and 54 focused runtime fixtures passed; fresh Cloud execution remains required.

The human-only replacement-upload-key helper now has independent review and 37
passing synthetic signer/generator tests, including private permissions, path
substitution, process cancellation and partial-output recovery. It generates no
key during those checks. Real key creation requires the human's hidden Terminal
password entry; no replacement certificate has been registered with Google.

### Cloud 27–28 and encryption provenance refresh

Cloud 28 at `1761d8430ff51212c4bdca3a8bd45eb071471dca` again passed both
signed archive actions. All three iPhone credential tests and all five Mac
app-hosted credential/window tests passed. Both UI journeys failed: the iPhone
recording shows the consent tap hitting its multiline label while the switch
remains off; the Mac recording shows the Cloud machine's lock screen at both
launch and failure. Mac activation failed before any journey assertion. No
application activation change is justified by that locked-host result. The
reviewed iPhone test correction targets the switch's trailing region and asserts
consent becomes on before the existing Connect-enabled assertion. A fresh bounded
Cloud run must establish this correction and the remaining journeys; archives
alone do not establish UI readiness or a store submission.

The previous store release used different encryption code. Cloud 22's source
`53994b799eb021bed10e2b58a727539283f02559` has system HTTPS and CryptoKit
SHA-256 integrity checks, without the native remote-crypto crate or its Swift
SDK target. Noise was introduced after that release (`7c3f7a45`), followed by
native integration (`26df619d`) and mandatory release packaging (`73920fd9`).
The 0.6 “My computer” production path now uses
`Noise_IK_25519_ChaChaPoly_SHA256` through the pinned Rust Snow default resolver:
X25519, ChaCha20-Poly1305 and SHA-256 implementations outside Apple's system
encryption APIs. The operating system supplies randomness; this does not make
the selected algorithms OS-provided. Local-model chat does not use this path.
Signed-export gates establish SDK inclusion, not a successful live Host session.

France remains enabled in the live app availability. No attached encryption
document or owner-supplied filing reference has been verified. Apple's current
[documentation table](https://developer.apple.com/help/app-store-connect/reference/app-information/export-compliance-documentation-for-encryption)
requires a French declaration for industry-standard encryption outside the Apple
OS when distributing in France. The old release's OS-only answer cannot be
reused as evidence for this new implementation. No government filing, legal
exemption, territory removal or replacement cryptography is established here;
complete the exact candidate's export determination before distribution.

## 23 October 2026 — native DeepSeek source preparation

The reviewed `codex/native-connections-20261023` change adds a separate native DeepSeek
destination before local model setup and in the existing Apple/Android shell.
The delivery checklist is [native-connections-roadmap.md](native-connections-roadmap.md).
This is source preparation, not an uploaded or submitted app version. Store
versions/counters and review states below remain dated evidence until refreshed.

[PR #170](https://github.com/alikatgh/quenderin/pull/170) merged as
`3c096da43fcb6414655946f41476647bf8da3b78`. Its exact feature source
`4abdd1f1794d1fe9e732d2737acc410a2fb7c9a6` passed
[all 18 CI jobs](https://github.com/alikatgh/quenderin/actions/runs/39899498601)
and the separate secret scan. This includes 644 Swift tests (six skipped), all
104 connection and 30 DeepSeek fixture executions, Android core/APK/unsigned AAB,
iOS SDK compilation and desktop packaging. Independent source review findings
were resolved before merge. No signed store artifact or native interaction result
is established by this source merge.

The direct API route uses the user's DeepSeek account and the fixed official
origin. Setup validates `/models`; each explicit Send starts one streaming Chat
Completions request. Tools, files, images, search/fetch, autonomous runs and funded
Quenderin services are not enabled by this increment. Provider account billing
limits have not been inspected; the application limits are not a financial cap.
Development checks use synthetic transports/keys and make no live inference calls.

Affected release risks and controls:

- **External work/cost:** one request per Send, one active run per session,
  120-second deadline, 4,096 output-token ceiling, no automatic retries or loops.
  Cancellation is scoped to the exact call; relaunch does not replay a request.
  These are application bounds. Any funded live validation/activation still needs
  the applicable approved allowance and verified provider-enforced maximum.
- **Resource exhaustion:** 8 MiB request/response, 1 MiB event/text and 65,536
  streaming-event bounds; limited local history (Apple 50 chats within one 8 MiB
  journal; Android 30 separately bounded chats). Exhaustion retains existing data
  and rejects new work. No model downloads are added to this route.
- **Credentials/privacy:** Apple Keychain and Android Keystore-backed encrypted
  storage; opaque references in profiles, isolated TLS transports, redirects and
  cookies/cache disabled, fixed redacted error messages. Android credentials are
  excluded from backup/transfer. Local conversations are not read by this route.
- **Integrity/recovery:** atomic local journal writes; unfinished turns remain
  visibly incomplete and cannot silently become later provider history. Failed
  initial reads stop new writes. Credential replacement/removal preserves durable
  ownership and fails closed. Opening cloud UI preserves the local shell/drafts.
- **Verification/publication:** shared request/SSE/model fixtures and strict
  native execution-marker guards supplement transport/controller failure tests.
  Fresh independent review covers the integrated source. No signing workflow,
  store submission, hosted relay or website deployment is triggered by this task
  branch. Existing PR checks use the established bounded public CI route.

The root dependency audit blocker was repaired with compatible Electron,
Vite/Vitest updates; a fresh local audit reports zero vulnerabilities. Compatible
UI updates pass 27 tests and a production bundle build, but its separate audit
still reports 5 high/2 moderate findings in the Tailwind 3 glob/braces chain and
selector parser. A Tailwind migration needs its own rendered verification.

Before any native store submission, refresh
the exact release source and store state, validate the signed Keychain/Keystore
and changed native journeys through an authorized route, update privacy/store
disclosures for direct third-party AI transmission, and resolve applicable policy
and release gates. The current prohibition on simulator/device runs leaves
rendered native interaction unverified. No source/test result substitutes for it.

## 23 October 2026 — remote Harness source preparation

The next source increment isolates the pinned V3 decrypted business carrier in
both native cores. Shared request/frame fixtures cover current RPCs, opaque
results, stream acknowledgements and strict contextual numbers. Fake coordinators
bound pending requests, deadlines and Host stream reservations; stale callbacks
cannot retire newer connections. Lost mutation acknowledgements remain unknown
and are never replayed. Both approval decisions fail closed until a negotiated
Host extension binds device/workspace/run/action/expiry.

This source does not connect to a Host. Enrollment, relay/WebSocket framing,
durable journal integration, native session UI and real Host verification remain
pending. [PR #171](https://github.com/alikatgh/quenderin/pull/171) merged as
`94ee6e0766081d3fbf75b4cdb5423e6d8e84b0f5`. Its exact source
`e7baa288e898c823e0b83cab465682b25b67b27c` passed all 18 CI jobs and the
separate secret scan. The isolated Rust Noise facade uses exact Snow/UniFFI pins
and an independently reviewed complete lock. Its bounded public Ubuntu
[host run](https://github.com/alikatgh/quenderin/actions/runs/39904655943) passes
nine Rust tests, clippy and actual generated Kotlin/JNA and Swift runtime probes
against the same library, including empty authenticated handshakes, transport,
tamper/replay continuation, errors and shutdown. The exported `shutdown` method
avoids collision with generated Kotlin wrapper disposal. No credentials,
provider/relay services, caches or artifact uploads are used. Platform native
linking/ABI checks, secure identity storage and export-compliance review remain
gates before encrypted remote release.

The next source increment implements DSHF plaintext fragmentation in both native
cores using 48 original shared fixtures. It bounds messages to 4 MiB, incomplete
assemblies to eight/8 MiB aggregate, lifetime to 120 seconds and used identifiers
to 4,096 per authenticated generation. Invalid active-generation input retires
the layer; stale-generation callbacks cannot retire a replacement. Kotlin runs
all 48 cases; exact-marker validation, 13 Python tests, Swift parsing and fresh
independent review pass. Hosted Swift and Android core checks at
`a4e6ec678a7a4f7a9bd0464bb6bb5e893bef60e6` execute all 48 cases exactly
once. The Swift suite runs 669 tests, six skipped, no failures. No network,
enrollment, identity generation or app activation is added by this layer.
All 18 CI jobs and the separate crypto host and secret-scan workflows pass at
that source. PR #173 is merged as `843d36f7fe19d7685d78262ca54ae9366445b770`.

A further source increment supplies the secure-link owner around injected Noise
and decoded packet ports. It bounds handshake time, counters and queued message
work, checks exact UTF-8 identity binding, serializes complete fragment batches,
and blocks replacement after failed transport cleanup. Kotlin requires the same
owner thread for link/coordinator interactions; its regression reproduces the
previous monitor inversion and proves off-thread rejection breaks that cycle.
All 28 original Kotlin host scenarios, 17 Python evidence-guard tests, Swift
parsing and fresh independent review pass after the fixes. At PR #174 source
`004661bda9b06eaeed6c50075756d6eb5d480688`, hosted Swift executes 670 tests,
six skipped with no failures; both native suites execute all 28 secure-link
cases exactly once. All 18 CI jobs and the separate secret scan pass before
PR #174 merges as `f7bc727eabdf89777f57dfc162bb893413c9e1d4`.
Fake-provider behavior is not evidence of
maintained Rust linkage, encrypted network interoperability, durable trust,
native interaction or signed release readiness.

The following host integration increment adds actual-Rust linked Swift/Kotlin
probes through the production owner, fragments and coordinator. They use only
memory-local synthetic traffic and ephemeral test keys, with fixed diagnostic
messages. No provider/Host/relay or funded service is activated. Existing source
pins, read-only public Ubuntu permissions, no-cache/no-artifact policy and
15-minute job cap remain; each new compile/process has a 180/30-second bound.
The only production extraction moves the unchanged privacy protocol/defaults to
a Foundation-only file. Local Kotlin type compilation, Swift parsing and three
crypto build-guard tests pass. At PR #175 source
`f91b138a0d27fa0e4abb70969e55716c6a21240c`,
[hosted crypto run 39911672366](https://github.com/alikatgh/quenderin/actions/runs/39911672366)
passes nine Rust tests, clippy, both original generated-binding probes and both
linked Swift/Kotlin probes. The pinned Kotlin 2.0.21 build and actual runtime
markers pass; hosted Apple/Android core regressions and all 18 CI jobs pass too.
PR #175 merges as `765f1e6be0bbbcb494e0309808fdcab8d25c1850`.
This source preparation supplies
no platform-signed artifact, account trust or store submission.

The next secure Control JSON increment uses the exact upstream handshake/relay
types and type-specific inclusive UTF-8 limits. Platform Base64 libraries provide
encoding/decoding; re-encoding rejects aliases, padding and noncanonical trailing
bits. Native safe integers, duplicate rejection and bounded IDs are documented
hardening. All 41 Kotlin cases / 150 steps, 50 combined Python gate tests, Swift
parsing and fresh independent review pass. Every linked-probe packet now uses
the JSON codec, retaining the original local generation. At source
`6ef4362a603fed34e3a025bd5246a5d3314248c0`, hosted Swift runs 671 tests,
six skipped with no failures, and executes all 41 cases exactly once. Both
actual-Rust linked JSON probes pass in crypto run 39914626417. All 18 CI jobs
and the secret scan pass before PR #176 merges as
`b1637ae914a0f4f45789efed7154cf58ab61cd9b`; no network,
enrollment, provider activation or store action is established.

The following Android scope fix removes a first-run dead end without changing
persisted history: an ephemeral authenticated transport binding permits genuine
workspace discovery before a saved profile exists. Discovery permits only
describe and the read-only workspace stream; all other operations fail before
send/journal/slot reservation. The 104 persisted contract fixtures remain strict.
Kotlin host checks pass 104 foundation fixtures/16 groups, 39 carrier fixtures/
28 groups and 28 secure-link cases. Integrated actual-generated/JNA linked source
compiles; fresh independent review passes. At source
`d937e79bd058f415eb0565b5def0880448a38aa6`, all 18 CI jobs, secret scan
and crypto host run 39920672609 pass, including both actual-Rust linked probes
through Control JSON. PR #177 merges as
`518af0679d3157809a5f3adc9f828b230df07a39`. No service, credential entry
or app activation occurs.

Current release preparation limits: no live relay/Host target has been supplied.
On 23 October the required Chrome Apple Developer profile redirected Quenderin's
Cloud page to App Store Connect login with `authResult=FAILED`. A login tab is
prepared for private human sign-in; Cloud workflow/capacity, live version counters
and review state were not refreshed. No Cloud build or store submission started.
Native crypto platform packaging, enrollment/trust, the remote-session UI and
signed/native interaction gates still precede a store release. The October
simulator/device prohibition remains in force.

## 23 October 2026 — Android unsigned export source gate

The existing manual-only `android-beta-candidate.yml` now requires four explicit
inputs: `source_commit` (lowercase full 40-character SHA), `draft_release_id`,
`version_name` (numeric major.minor.patch), and positive `version_code`. Dispatch
must use `main` in the public owner repository. Before candidate checkout or
building, the reviewed exporter requires a commit reachable from the checkout-time
`origin/main` snapshot,
matching committed Android package/version/code, and an existing unpublished
prerelease draft whose `target_commitish` is that exact SHA. The tag must be
`android-beta-<version_name>-candidate-<first-seven-SHA-characters>`; the three
asset names include version, code and the same source prefix. A new source needs
its own matching precreated draft; the October 20 draft and its assets remain
historical evidence and cannot be relabelled or replaced.

Source/draft gates repeat before export. Google's unmodified Apache-2.0
[bundletool 1.18.3](https://github.com/google/bundletool/releases/tag/1.18.3) checks
the actual AAB manifest package/version/code before staging; the receipt records
that metadata and the pinned tool digest. Its host-only HTTPS download has no
retry, a 120-second limit and an exact 32,520,401-byte ceiling, with size/SHA-256
verification before execution. The existing single 40-minute Ubuntu job,
512 MiB AAB ceiling, three-file export and no-overwrite rules remain. Synthetic
preflight/export tests cover rejected inputs, off-main source, old/mismatched
drafts, changed source, packaged metadata mismatch and upload collisions. No
workflow run, new draft, signing operation or Play upload is established by this
source repair; upload-key recovery and native interaction gaps remain above.

[PR #172](https://github.com/alikatgh/quenderin/pull/172) merged as
`8c50911ac7d4627c87524c1a35dc26fbab4ba4ac`; source
`ad8b80bbd74393f8129632e53d399443efbb3c8a` passes
[all 18 CI jobs](https://github.com/alikatgh/quenderin/actions/runs/39907181848)
and the separate secret scan. No manual candidate export was dispatched.

Independent source review and all 29 no-network fixtures pass. A separate host
inspection used that exact hash-verified Google JAR against the retained October
20 unsigned AAB (existing SHA-256 `5c40d38862aacd84d7c8aabdff983fb5ed7ca91b6357c4fbc2479c93837dc8da`).
Its real manifest matches `ai.quenderin.app`, `0.5.0`, code `5`; intentionally
expecting `0.5.1`/code `6` fails before staging/upload. The original AAB was read
without modification. This validates the packaged-metadata check against a
historical artifact, not a newly exported candidate or a Play submission.

## 20 October 2026 — Android Alpha recovery and bundle export

On 20 October 2026 the Quenderin App signing page registered upload SHA-256
`8B:38:F4:E5:85:88:3A:B7:37:F2:91:8F:49:90:BA:40:17:67:A0:39:37:EB:2A:68:72:88:BD:E3:E9:49:CF:3D`.
That certificate was retired when the upload key reset activated on
2026-11-11T13:57:55Z. The active upload certificate is recorded in the
22 November section.
The existing Alpha draft, release ID **2**, retains name **5 (0.5.0)** and its
English notes. No new bundle is attached; the previous **2 (0.2.0)** is excluded
from that draft. Do not include the old bundle to present it as the new version.

With explicit user authorization, seven previously unresolved release stores were
opened using each store's own existing signing properties. All seven saved
passwords authenticated, each store exposed one public certificate, and **none
matched Quenderin**. Four distinct SDK debug stores also authenticated without a
match. The separately checked user-referenced PKCS12 contained one other-app
certificate and no Quenderin certificate. One remaining generic encrypted store
has no established credential source and is **not ruled out**. Existing Keychain
public certificates and Quenderin-labelled credential metadata yielded no match;
no second local home or mounted external backup was available. These observations
do not establish that the original Quenderin key is lost. No private key was
exported, generated or reset. Reuse these results instead of repeating the same
password checks or asking for credential contents.

The user then directed recovery to the macOS keys application. An escalated,
attributes-only Keychain key search found no accessible label/tag match or public
key identifier matching the verified Play upload certificate. This is limited to
the current process's keychain search list and access groups. Native app control
failed before Keychain Access or Passwords opened; the Passwords vault's UI is
**not verified**. The pending human step is a Passwords search for Quenderin,
offgrid or alias_name and its non-secret entry title/path, not a credential value.

CI 39201633327 built the candidate but retained no downloadable AAB. A dedicated
**draft**, [Android 0.5.0 unsigned build export](https://github.com/alikatgh/quenderin/releases/tag/untagged-3afab393fd54dd936274),
ID **418062490**, targets exact app source
`eecf089ff328f7303a7d4a64358252e8913e32f5`.
[Export run 39380404019](https://github.com/alikatgh/quenderin/actions/runs/39380404019)
**passed** from workflow revision `3143e514771d79b1cd0cb893d2907a9274e5b2b8`.
The draft retains the **35,187,551-byte unsigned AAB**, checksum and provenance
receipt. SHA-256 is
`5c40d38862aacd84d7c8aabdff983fb5ed7ca91b6357c4fbc2479c93837dc8da`.
Real Prism JNI compilation, both image DSO pairs, dependency closure, 16 KiB
alignment, private backup/localization fixtures and core tests all passed. The
receipt agrees with GitHub's asset digest and exact source/version; its downloaded
bytes also match GitHub's receipt digest. The initial local fetch failed with
ENOSPC and only its incomplete file was removed. After measured headroom recovered,
all three assets downloaded successfully and matched their server digests. The
actual AAB passed unsigned ZIP/CRC/required-JNI structure checks locally. Retained
files are in canonical `android/app/build/outputs/verified-beta-0.5.0-5-eecf089/`.
This draft is neither a signed bundle nor a Play release. The export
uses standard public-repository Ubuntu compute and included Release binary
storage, with no Actions artifacts, persistent cache, Packages or LFS. This free
route avoids private billing access. Intended bounds are one job, 40 minutes,
three exported files, an AAB ceiling of 512 MiB and no automatic retries or asset
replacement. [Evidence](releases/2026-10-20-android-beta/preparation.json).

The Play Data safety form's previous **No collection/sharing** answer was reviewed
against optional Step 5. Updated answers are saved **as a draft**, not sent for
review: **Messages / Other in-app messages**, optional collection for app
functionality, no ephemeral-retention assertion, and no remote-deletion claim.
The user-initiated sharing exception is based on the initially unchecked consent,
visible host destination and explicit Send action. Remote origins require HTTPS;
plain HTTP is restricted to literal loopback. The console preview shows encrypted
transit and `https://quenderin.org/privacy`. Submit the declaration with the new
binary rather than representing its draft as a published update.

## Store browser profiles — verified 19 October 2026

| Service | Chrome profile |
|---|---|
| App Store Connect and Xcode Cloud | **Apple Developer** |
| Google Play Console | **Albert - Main - CMax** |
| Cloudflare publishing | **Albert - Main - CMax** (user-approved) |

Confirm the profile name and reuse the existing signed-in tab before store work.
Browser and tab IDs change between sessions; do not save an ID as the account
mapping. Do not open Play Console in Apple Developer: that profile's Google
account does not establish access to the registered Play developer. Reuse these
known profiles instead of starting new sign-in or account/terms setup flows.
Store-console access and access to the private Android upload key are separate
prerequisites; a public certificate is not a recovered private key.

## 19 October 2026 — native 0.5.0 submissions

- **iOS and macOS:** both **0.5.0 (22) Waiting for Review**, submitted on
  19 October with **Automatically release this version** selected. Public 0.4.0
  remains separate from the pending update. [iOS submission](https://appstoreconnect.apple.com/apps/6789854363/distribution/reviewsubmissions/details/3df425d2-02fa-47d1-a257-515b76f6e3c3)
  and [Mac submission](https://appstoreconnect.apple.com/apps/6789854363/distribution/reviewsubmissions/details/93d5cd80-87d5-4df6-ac28-53277255116f).
- **Exact release source:** `53994b799eb021bed10e2b58a727539283f02559`.
  [CI 39201633327](https://github.com/alikatgh/quenderin/actions/runs/39201633327)
  passed **all 18 jobs**, including the actual Android APK/unsigned AAB package
  checks, Apple runtime/SDK compilation and desktop package checks. Documentation
  recorded afterward does not alter the signed release source.
- **Signed Apple artifacts:** [Cloud build 22](https://appstoreconnect.apple.com/teams/f68608a6-96f8-4330-b123-b99c104eec71/xcode-cloud/products/4F96019F-D3C2-4ECE-AA57-12D901AC24A3/builds/cd511bc1-d650-405b-99d4-44a106bee5cd/summary)
  succeeded for iOS and universal macOS. The actual signed exports passed runtime,
  payload, signature and deployment-metadata gates, then both completed App Store
  Connect processing. Build 22 is selected in both submitted versions.
- **Existing Cloud workflow:** `Bonsai 2 App Store` still uses Prism and its
  iOS/macOS Archive actions. A manual-only start condition permits exactly
  `codex/native-050-20261019`; automatic pushes still target the old Bonsai branch.
  Before build 22, the included 25-hour plan showed 4h36 used / 20h24 available,
  resetting October 28 at 15:02 local. No plan change or paid upgrade was made.
- **Packaging defects repaired:** Cloud 20's Mac export synchronized the image
  framework build number to the app. The verifier now permits exactly that signed
  Mac case while keeping source identity, payload and signature checks strict.
  Cloud 21 passed that gate, and its Mac build processed successfully. Its iOS
  upload failed Apple processing with **90208 / 90360 / 90530**, because CMake's
  stock framework plist omitted `MinimumOSVersion`. The target-aware template now
  supplies minimum OS and supported platform; the verifier checks every Mach-O
  architecture and the app's deployment minimum. Forty Apple host fixtures pass,
  including malformed/missing metadata, wrong platform, mismatched slice minima,
  signature/payload tampering and the exact signed Mac exception. Independent
  review caught and resolved an older-CMake template-variable incompatibility.
  Twenty-three desktop diffusion fixtures also pass.
  [Cloud 20 artifact evidence](releases/2026-10-19-native-050/xcode-cloud-20-image-framework-evidence.json).
- **Google Play:** highest uploaded code remains **2 (0.2.0)**, at 100% on
  **Closed testing – Alpha**, with seven opted-in testers and production access
  unavailable. Source **0.5.0 / code 5** and hosted unsigned AAB compilation are
  prepared. The registered private upload key is still required: canonical
  `android/keystore.properties` is absent and no repository signing secret is
  configured. Console access and the public upload certificate do not provide
  that private key. No replacement key, reset or Play upload was performed.
- **Privacy and private storage:** native copy, canonical translations and the
  policy distinguish local inference from optional Step 5 transmission to the
  user's configured CUDA host. The host controls its retained copies. Apple
  system backups remain user-controlled; Android excludes approved memories from
  legacy backup, cloud backup and device transfer. Eight focused backup/resource
  fixtures pass, including negative exclusions and preservation of unmanaged
  Android translations. Canonical localization regeneration is deterministic.
- **Privacy page live:** [quenderin.org/privacy](https://quenderin.org/privacy)
  is deployed as Worker version `84a87b78-310e-4ecf-86fe-ad259374d6cb` at 100%.
  Exact existing Worker modules, runtime configuration, ASSETS binding, domain
  and subdomain settings were preserved. Only `/privacy.html` needed uploading;
  live policy/home/detail hashes and security headers passed. The existing model
  API returned JSON successfully. The user approved the official CLI's Account
  Read, Workers Scripts Write and mandatory Background Access permissions on
  Main - CMax. [Publication evidence](releases/2026-10-19-native-050/privacy-deployment.json).
- **Validation limits:** no local weights, local native builds, simulator runs or
  physical-device runs were performed. Full-weight inference, image quality,
  measured peak memory/speed and rendered native journeys remain unverified.
  Submission is not Apple approval or public availability. Android remains
  unsigned for store distribution. Windows/Linux distribution is separate.

The Mac source preserves its quit-on-last-window-close lifecycle and prior native
teardown remedy. Settings-only/window recovery in a signed candidate has not been
rendered under this update's explicit no-device-run constraint.

## October 18 source candidate — not a store release

[PR 163](https://github.com/alikatgh/quenderin/pull/163) expands the shared text
catalog to **28 entries** in TypeScript, Swift and Kotlin. The candidate includes
the runtime, complete-artifact installation and publisher chat adapters for Beam
and Muse on native Apple, Android and desktop. Beam requires all four parts
(**133,885,310,500 bytes**) and a 160 GiB whole-model memory floor; context and
working buffers may need more. Muse requires all 22 parts (**304,080,474,208
bytes**). A small metadata entry point is never treated as a complete model.

Dedicated app workflows now cover these additional releases:

- **Still-image questions:** managed model/projector pairs for MiniCPM-V 4.7 1B,
  MiniCPM-V 4.7 35B-A3B and Nemotron 3.5 Super VL 120B-A12B, with respective
  8/32/96 GiB available-memory floors. Native and desktop clients accept one
  bounded JPEG/PNG; video, audio and tools are unavailable.
- **Hy-Memory proposals:** separate native and desktop installation and inference,
  using the pinned community conversion, official no-thinking prompt and strict
  JSON validation. Only explicitly selected proposals enter a private approved
  memory store. No automatic conversation hook or generic chat path is enabled.
- **Granite Switch 4.1 8B:** an offline converter verifies the official checkpoint
  already on disk and creates a new GGUF plus conversion receipt. Native and
  desktop import/chat adapters verify that pair before loading. The receipt is
  conversion evidence, not a publisher signature or inference result. Speech,
  decision and guardian modes are not enabled.
- **Step 5 Preview:** native and desktop text clients connect, after explicit
  consent, to the user's existing CUDA host through the pinned official backend
  and Quenderin gateway. This is a remote specialist, not on-phone inference or
  automatic server provisioning.
- **Images:** isolated FLUX 3 Image Klein and MOSS Image Base/SFT workflows use
  three complete component presets and a 24 GiB available-memory floor. Gated
  FLUX files require the user's publisher access and license decision. Native
  import/install and desktop prepared-folder verification are explicit actions.

Nemotron Bolt E4B remains unavailable because no exact public artifact has been
verified. See [the model integration record](bonsai-2.md) for pinned sources,
resource limits, conversion commands and workflow boundaries.

Ordinary and specialist engines share an exclusive resource lease. The app
joins ordinary work and unloads idle text weights before measuring memory for a
specialist; selection and conversation state are preserved. Process-exit cleanup
closes admission, cancels and joins native workers and child processes, then
disposes the shared backend. Per-service cleanup does not free another workflow's
backend.

The image build uses a separate patched-GGML DSO. Desktop builds seal and probe
its CLI/resources and test both text/image library load orders. Android statically
links its private C++ runtime, seals stripped DSOs, preserves those bytes through
AGP, and checks final APK/AAB hashes, dependency closure and 16 KiB alignment.
Apple’s final signed-export gate now also checks the image framework payload,
platform/architectures, linkage, distribution signature and embedded image catalog.

Earlier partial verification used source `8a18dff844825440ea63a61691f2a77903cba8f1`.
[Hosted CI 39096103001](https://github.com/alikatgh/quenderin/actions/runs/39096103001)
passed Linux’s real pinned image build/probe, both Node test/build jobs, Kotlin
core, JNI syntax and the existing iOS SDK compile. It exposed a Swift 6 global-page
size concurrency error, experimental website fallback recommendation and a Beam
fixture variable-scope error that were subsequently corrected. It predates the
complete workflows above and is not evidence for the final candidate. Independent
reviews and targeted host fixtures cover source provenance, prompt protocols,
multipart installation, private storage, resource bounds, cancellation and cleanup.

**Final engineering verification passed** at revision
[`1d5f4452b0dd096fdaab737bc4581562f3bce666`](https://github.com/alikatgh/quenderin/commit/1d5f4452b0dd096fdaab737bc4581562f3bce666).
[CI 39106905620](https://github.com/alikatgh/quenderin/actions/runs/39106905620)
completed successfully with **all 18 jobs passing**. The separate
[catalog URL check 39106905664](https://github.com/alikatgh/quenderin/actions/runs/39106905664)
also passed on that exact revision.

- **Apple:** the actual iOS and universal macOS Prism frameworks, linked vision
  bridge, Swift tests and iOS SDK app compilation passed.
- **Android:** the actual Prism JNI app built a debug APK and an **unsigned**
  release AAB. Both packages passed image-library identity, dependency-closure
  and 16 KiB alignment checks; Kotlin core and native runtime/memory-guard tests
  passed.
- **Desktop:** Linux and Windows passed packaged ASAR addon probes and packaged
  image/vision runtime verification. The macOS Electron lab package passed its
  image and vision runtime proofs; it is separate from the native Mac App Store
  product. Independent image-runtime build jobs passed on all three host systems.
- **Windows private storage:** actual protected-DACL approval-store tests and
  positive/negative synthetic ACL policy fixtures passed on the Windows runner.

No local weights, simulator runs or physical-device runs are authorized for this
update. Full-weight inference, image quality, measured memory/speed and native
rendered UI and ARMv7 support remain unverified. The existing hosted Bonsai CPU
generation check does not validate full-weight inference for the new models.
At that engineering revision, no 0.5.0 archive, signing, store submission or public
app availability had been established. The October 19 record above carries the
subsequent native archive and processing results. The dated October 16 store record below is historical; the
October 19 refresh above supersedes its pending-review status.
Windows/Linux desktop packages and their distribution channels remain separate
from the native Apple and Android store releases.

## Verified release memory — 16 October 2026

This is the reusable project release record, recovered from the repository's
July release history and the live store consoles. Refresh dated state before
reusing it; build success, signing, submission and availability are separate.

- Apple app **6789854363**, bundle `ai.quenderin.Quenderin`, signing team
  `9M2B2P4KSA`. Both iOS and macOS **0.4.0 (19)** are **Waiting for Review**.
  Both submissions retain **Automatically release this version** and immediate
  release to all users after approval. **0.3.0 (15)** remains the public version;
  submission is not approval or public availability.
  - [iOS submission](https://appstoreconnect.apple.com/apps/6789854363/distribution/reviewsubmissions/details/58d4e201-3d64-4c88-a76f-d2762d80757d), submitted 16 October at 13:48 Asia/Ulaanbaatar.
  - [macOS submission](https://appstoreconnect.apple.com/apps/6789854363/distribution/reviewsubmissions/details/fb941b2e-296d-407f-b5b1-73c1d19bb308), submitted 16 October.
- Xcode Cloud team `f68608a6-96f8-4330-b123-b99c104eec71`, product
  `4F96019F-D3C2-4ECE-AA57-12D901AC24A3`, existing workflow **Bonsai 2 App Store**.
  Workflow ID: `76741952-1095-40B7-AA3D-9DA19B3682F2`. It is enabled, starts on
  pushes to `codex/bonsai2-27b-20261012`, and automatically cancels superseded
  builds. It has only iOS/macOS Archive actions, with no simulator/device actions.
  Latest successful build is **19**; both signed-export verifiers confirmed
  version 0.4.0, build 19 and the pinned Prism revision. Cloud build ID:
  `6e352c62-20dc-49ea-bb09-a21a47f3eb8d`. Source:
  `2c1bf547846c0565f97477ff0b967b46735deecc`, merged in
  [PR 161](https://github.com/alikatgh/quenderin/pull/161) as
  `d5b5dcb91bff011137ae355ed57a6dab7147303f`. Use a later counter for another
  archive and recheck the live value. At task start the included 25-hour plan
  showed 3h 13m used / 21h 47m available, resetting October 28; subsequent builds
  consumed part of that allowance. No paid upgrade was made.
- [Play Console](https://play.google.com/console/u/0/developers/6289191549337108258/app/4976280765138921912/releases/overview):
  developer `6289191549337108258`, app `4976280765138921912`, package
  **ai.quenderin.app**. Highest observed bundle is **2 (0.2.0)**, active on
  Closed testing → Alpha, track `4700414835984777148`. Candidate 0.4.0 uses code 4.
- Android's established build loads **`android/keystore.properties`** (root of
  the Gradle project). That file and its referenced private upload key are
  machine-local and gitignored. Git history confirms the July signed release;
  it does **not** contain the private key. No repository signing secrets were
  configured when checked on 16 October.
- [Registered upload certificate](https://play.google.com/console/u/0/developers/6289191549337108258/app/4976280765138921912/keymanagement)
  on 16 October 2026, SHA-256:
  `8B:38:F4:E5:85:88:3A:B7:37:F2:91:8F:49:90:BA:40:17:67:A0:39:37:EB:2A:68:72:88:BD:E3:E9:49:CF:3D`.
  That upload certificate was retired when the upload key reset activated on
  2026-11-11T13:57:55Z. Match the active upload SHA-256
  `88:0A:CA:18:0C:19:3B:CB:D6:70:F1:AF:DD:C2:B0:E1:5E:95:F7:55:77:18:05:E4:70:AA:5E:75:38:4F:8B:6F`
  (SHA-1 `A5:34:0E:4D:EF:C0:9B:A6:06:AB:14:CC:CF:F8:31:52:BA:05:02:6E`) before
  signing; Play's app-signing certificate is different. The private key for the
  retired certificate was not found on this Mac after checking project/standard
  signing paths, available session records, keychain metadata and a focused
  connected Drive search. Android 0.4.0 **compiled successfully** as an APK and
  unsigned release AAB in hosted CI; it was **not uploaded to Play**. Do not
  claim that recovering the public fingerprint recovered the private key.
- An earlier App Store Connect banner mentioned an updated Paid Applications
  Schedule, but both 0.4.0 submissions were accepted without a new agreement
  action. No legal terms were accepted in this task. Recheck any future blocker
  rather than assuming the earlier banner prevents submission.

[CI 38856241939](https://github.com/alikatgh/quenderin/actions/runs/38856241939)
passed all 13 jobs on the exact archived source. This includes tiny synthetic
Muse CPU decode and save/reload, bounded Bonsai generation on the hosted runner,
576 Apple runtime tests (9 skips), 574 standard Swift tests (6 skips), Android
packaging, Windows/Linux native-addon and packaged-app checks, and catalog and
source-provenance checks. Catalog URL liveness and independent engineering/UI
review also passed. Do not submit build 18: it predates the Muse graph fix.

The [engineering article](https://quenderin.org/blog-muse-engineering),
[model update](https://quenderin.org/blog-bonsai-small-muse-spark) and
[changelog](https://quenderin.org/changelog) are live. Static Worker publication
`cfa3e413-b0a8-438d-8550-033d76b798e9` preserved the existing Worker code and
settings. The expanded dynamic model-release feed is committed source only;
it was not activated. No Cloudflare deployment secret was configured in GitHub.

The October 16 task explicitly excludes local model downloads, simulators and
physical-device runs. Host fixture checks and hosted compilation are permitted;
full-weight Muse inference and native UI/device behavior remain unverified. Do not
present old screenshot or inference evidence as validation of the 0.4.0 candidate.

| Product | Public channel | Owner guide |
|---|---|---|
| **macOS** (native Swift) | **Mac App Store only** (free) | [MAC_APP_STORE.md](MAC_APP_STORE.md) |
| **iOS** | App Store | § iOS below + [STORE_SUBMISSION.md](STORE_SUBMISSION.md) |
| **Android** | Google Play | § Android below |
| **Windows** | Microsoft Store **+** GitHub `.exe` | [MICROSOFT_STORE.md](MICROSOFT_STORE.md) |
| **Linux** | GitHub AppImage/deb (+ Flathub later) | [WINDOWS_LINUX_STRATEGY.md](WINDOWS_LINUX_STRATEGY.md) |

---

## Android (Google Play)

### 1. Reuse the active upload keystore
Sign with the private upload key for the active Play upload certificate,
SHA-256
`88:0A:CA:18:0C:19:3B:CB:D6:70:F1:AF:DD:C2:B0:E1:5E:95:F7:55:77:18:05:E4:70:AA:5E:75:38:4F:8B:6F`
(SHA-1 `A5:34:0E:4D:EF:C0:9B:A6:06:AB:14:CC:CF:F8:31:52:BA:05:02:6E`).
The previous upload certificate
`8B:38:F4:E5:85:88:3A:B7:37:F2:91:8F:49:90:BA:40:17:67:A0:39:37:EB:2A:68:72:88:BD:E3:E9:49:CF:3D`
was retired on 11 November 2026, when the upload key reset activated at
2026-11-11T13:57:55Z. A different key cannot sign an update until Google's
separate upload-key reset process completes.
Do not generate a replacement as a workaround for a missing local configuration.
Inspect public certificate metadata with `keytool -list -v -keystore /path/to/key`;
enter passwords interactively, never in committed commands or task output.

### 2. Point the build at it — WITHOUT committing secrets
The established build reads the human-managed `android/keystore.properties`
(gitignored, together with `*.jks` and `*.keystore`). Restore the existing secure
signing setup; do not print, copy or create credential contents in an agent
session. A path or existing signing-job name is enough to locate the setup.
`app/build.gradle.kts` loads it and signs the **release** build automatically. With no file present,
release still *builds* (unsigned) — so CI and contributors are never blocked.

### 3. Build the release bundle
Use the pinned, patched Prism runtime, including the compiled Muse ABI. A stock
checkout or mock engine is not this release. First check disk headroom; hosted CI
is preferable when this Mac cannot fit native build output.

```sh
python3 scripts/prepare_prism_runtime.py fetch --destination /absolute/new/prism-source
ANDROID_NDK_HOME="$ANDROID_HOME/ndk/26.3.11579264" \
  bash scripts/build_android_diffusion.sh /absolute/new/android-diffusion
ANDROID_NDK_HOME="$ANDROID_HOME/ndk/26.3.11579264" \
  bash scripts/build_android_speech.sh /absolute/new/android-speech
cd android
./gradlew :app:bundleRelease --no-daemon --console=plain \
  -Pquenderin.runtime=prism -Pquenderin.llamaDir=/absolute/new/prism-source \
  -Pquenderin.diffusionLibDir=/absolute/new/android-diffusion/jniLibs \
  -Pquenderin.speechLibDir=/absolute/new/android-speech/jniLibs
cd ..
python3 scripts/verify_diffusion_android_package.py \
  --libraries /absolute/new/android-diffusion/jniLibs \
  --package android/app/build/outputs/bundle/release/app-release.aab
python3 scripts/verify_speech_android_package.py \
  --libraries /absolute/new/android-speech/jniLibs \
  --package android/app/build/outputs/bundle/release/app-release.aab
```

Output: `android/app/build/outputs/bundle/release/app-release.aab`. Without the
existing signing properties this is **unsigned**. Check with `jarsigner -verify`
and `keytool -printcert -jarfile` and match the active upload fingerprint in section 1.
The CI Android job compiles the release bundle and actual native runtime without
credentials; this does not upload a Play release. API 36, AGP 8.10.1 and Gradle 8.11.1
are the 0.4.0 build configuration. Keep the existing 16 KB native linker alignment.
[Current target API requirements](https://support.google.com/googleplay/android-developer/answer/11926878)
require API 36 for updates after 31 August 2026.

### 4. Play Console (your account)
- Open the existing `ai.quenderin.app` record and upload the signed `.aab` to an
  existing Alpha track. For this task, do not launch a device or simulator;
  report that runtime validation has not been performed.
- **Data safety form:** review against the public privacy policy. Network activity includes
  user-selected Hugging Face downloads, optional model search, and public release metadata
  from quenderin.org when model selection is opened. Those catalog/download
  requests carry no chats or files. In versions with the optional Step 5 workflow,
  an approved request sends its prompt and selected conversation to the user's
  configured CUDA host. Review the actual destination and consent behavior
  separately; a local-chat disclosure alone does not describe this workflow.
  Declare the **`dataSync`** foreground-service type used for model downloads.
- **Content rating (IARC):** file **Mature 17+** — an unrestricted local LLM can emit mature text.
- **Privacy policy URL:** `https://quenderin.org/privacy` (already hosted + in-app).
- Promote only after device validation and the console's production-access gates
  pass. The September record of 7 opted-in testers is historical, not current
  proof of production eligibility; check the current Dashboard before promotion.

---

## iOS (App Store)

### 1. Prepare the committed project

```sh
xcodegen generate --spec apple/QuenderinApp/project.yml
python3 scripts/generate_muse_artifacts.py --check
python3 scripts/check_catalog_parity.py
```

Commit both `project.yml` and the generated Xcode project when versions change.
Cloud regenerates and rejects project drift.

Both XcodeGen plist templates must use `$(MARKETING_VERSION)` and
`$(CURRENT_PROJECT_VERSION)`. Changing the build settings alone does not override
a hardcoded plist version: Cloud build 17 exported 0.3.0 despite the 0.4.0 build
setting. The signed-export verifier now requires the version and minimum build
declared by both targets in `project.yml`, while allowing Cloud's higher counter.

### 2. Use the existing Xcode Cloud workflow
Open [Quenderin Xcode Cloud](https://appstoreconnect.apple.com/teams/f68608a6-96f8-4330-b123-b99c104eec71/xcode-cloud/products/4F96019F-D3C2-4ECE-AA57-12D901AC24A3/groups).
Reuse **Bonsai 2 App Store**, explicit `QUENDERIN_RUNTIME=prism`, and its iOS
`Quenderin` / macOS `QuenderinMac` App Store Archive actions. Select the reviewed
pushed commit and record its full SHA. The post-clone hook builds the pinned
framework before package resolution; post-build hooks verify the signed exports,
source patch, compiled capability, catalog, versions and distribution-team signature.
A green build and completed App Store Connect preparation are required before
selecting that exact build in each platform's version. TestFlight distribution
is optional. For each submission select **Automatically release this version**.

### 3. App Store Connect (your account)
- **Privacy policy URL:** `https://quenderin.org/privacy` (paste into App Information).
- **Apple Standard EULA:** opt in (App Information → one click; "Submit for Review" stays grey otherwise).
- **Age rating:** **17+** (mature local-LLM output).
- **App Review notes (Guideline 4.2):** explain the ordinary device-sized models and optional large models, "be on Wi-Fi," and
  that onboarding *is* the first-use experience by design (it's not an empty app).
- **App privacy:** reconcile the exact shipped destinations and third-party
  processing with the current [store guidance](STORE_SUBMISSION.md); do not
  reuse the historical blanket "Data Not Collected" answer for remote routes.

---

## What stays out of git (and why)

`keystore.properties`, `*.jks`, `*.keystore`, `*.p12` are gitignored. The Android signing key and the
iOS distribution certs are the two things that, if leaked, let someone ship a malicious update under
your identity — they belong in your password manager / Apple's keychain, never the repo. Everything the
build needs to *find* them is an absolute path in the gitignored properties file.

---

## 28 October 2026 — GitHub security evidence

Main `3a2c96b303c735a43eca23e7312ebca0f5a15a5d` includes CodeQL, dependency
review, grouped Dependabot security updates and the bounded trusted-main Android
dependency submission job. Private vulnerability reporting, secret scanning,
push protection and the main PR/check ruleset are enabled. The Android graph's
actual generation/submission still requires its first successful main run;
source configuration is not proof of transitive dependency coverage.

The newly enabled Dependabot alerts expose 16 existing findings in
`native/remote-host/runtime-fixture/package-lock.json` and two build-time UI
parser findings. The fixture dependencies are outside native store artifacts.
Its current hosted test runs use bounded synthetic input, a sanitized environment
and disabled external networking. The critical Vitest advisory requires API/UI
exposure absent from this test route; Tinypool additionally requires a separate
prototype-pollution primitive not demonstrated here. High Vite exposure concerns
a Windows editor path, while this fixture runs on Ubuntu. Zod validation executes
with synthetic fixtures; no untrusted production request path was established.
These limits do not clear the alerts or prove the packages universally safe.

Dependabot PRs [205](https://github.com/alikatgh/quenderin/pull/205),
[206](https://github.com/alikatgh/quenderin/pull/206) and
[207](https://github.com/alikatgh/quenderin/pull/207) contain overlapping identical
Vitest lock updates. [204](https://github.com/alikatgh/quenderin/pull/204) leaves
18 nested vulnerable Zod copies. Each fixture update also needs both provenance
inventories and the reviewed workflow lock digest refreshed. A separate coherent
fixture repair must verify the full closure, schema compatibility, attribution,
provenance and the existing hosted Host/runtime gate before merging. The two
UI parser copies need their own UI build verification. No alert was dismissed
and none of these unverified dependency updates was merged during this audit.

## Cross-references
- `docs/SHIP_READINESS.md` — the full "needs you" ledger (questionnaires, accounts, the closed items).
- `docs/DEVICE_VERIFICATION.md` — capture the real tok/s (incl. the CPU-vs-GPU A/B) before listing.
- `android/INTEGRATION.md` — the native build + GPU/Vulkan opt-in.
