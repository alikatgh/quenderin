# Release checklist — 0.6.4

Source preparation only. This pull request stays a draft until Albert merges it.
Nothing in this preparation was tagged, uploaded to a store, or deployed.
Merge, tag, and store submission stay with Albert. Never force-push.

Live store version stated for this preparation: **0.6.3**. This session did not
open App Store Connect or Play Console. Recheck both consoles before archiving
or uploading.

## Versions in this pull request

| Platform | Identifier | Version | Build |
|---|---|---|---|
| iOS | `ai.quenderin.Quenderin` (`Quenderin`) | `0.6.4` | floor `36` |
| macOS | `ai.quenderin.Quenderin` (`QuenderinMac`) | `0.6.4` | floor `36` |
| Android | `ai.quenderin.app` | `0.6.4` | `versionCode` `9` |
| Windows / Linux Electron | `com.quenderin.desktop` | `0.6.4` | GitHub tag `v0.6.4` (not created) |

Apple values are in `apple/QuenderinApp/project.yml` (both targets) and all four
`MARKETING_VERSION` / `CURRENT_PROJECT_VERSION` rows in
`apple/QuenderinApp/Quenderin.xcodeproj/project.pbxproj`. `Info.plist` and
`Info-macOS.plist` use `$(MARKETING_VERSION)` and `$(CURRENT_PROJECT_VERSION)`.
Android values are in `android/app/build.gradle.kts` (`targetSdk` `36`).
Electron version is `package.json` (lockfile root version matches). There is no
separate shared app-version file. `shared/*.json` `"version"` fields are schema
versions and stay unchanged.

Paste-ready What's New text:
[docs/releases/2026-11-29-native-064/store-copy.md](docs/releases/2026-11-29-native-064/store-copy.md).

The in-app What's new row opens `quenderin.org/changelog`. This PR updates
`website/changelog.html`. The live site changes only when the website workflow
runs after merge.

## Token limit

The GitHub token available to the agent that opened this PR cannot write
Actions (`workflow_dispatch`). Albert starts every workflow below from the
GitHub UI, signed in as himself, after the commit he wants is on `main`.
Pull-request CI (including the Apple compile jobs) starts on its own when the
PR is open.

## 1. Merge

1. Read the PR checks. The CI workflow runs on `pull_request` to `main` and
   includes iOS QuenderinKit tests, the Apple Prism framework, the iOS simulator
   app target, Android core, Android `assembleDebug` / `bundleRelease`, and the
   website docs check.
2. Merge the pull request yourself when those checks are acceptable. Leave the
   branch history intact (no force-push).
3. Merging `website/**` triggers `.github/workflows/deploy-website.yml` on
   `main`. That publishes GitHub Pages and, when the existing
   `CLOUDFLARE_API_TOKEN` repo secret is set, the Worker `quenderin`
   (`wrangler.site.jsonc`) plus the `quenderin.pages.dev` preview. That updates
   the public changelog. Skip or revert the website files before merge if the
   public changelog should wait.

## 2. Apple — iOS and macOS

Chrome profile: **Apple Developer**. App **6789854363**, bundle
`ai.quenderin.Quenderin`. Team `f68608a6-96f8-4330-b123-b99c104eec71`.

1. In App Store Connect, read the highest processed build for this app. The
   source floor is **36**, one above the 0.6.3 floor of 35. Xcode Cloud can
   assign a higher number than `CURRENT_PROJECT_VERSION`. If any processed
   build is **36 or higher**, raise `CURRENT_PROJECT_VERSION` on both targets
   in `project.yml` and in all four `project.pbxproj` configurations so the
   floor is strictly above that build, then merge that bump before archiving.
2. Open the existing Xcode Cloud product:
   [Quenderin Xcode Cloud](https://appstoreconnect.apple.com/teams/f68608a6-96f8-4330-b123-b99c104eec71/xcode-cloud/products/4F96019F-D3C2-4ECE-AA57-12D901AC24A3/groups).
   Reuse workflow **Bonsai 2 App Store**
   (`76741952-1095-40B7-AA3D-9DA19B3682F2`). Keep `QUENDERIN_RUNTIME=prism` and
   the existing iOS `Quenderin` and macOS `QuenderinMac` App Store archive
   actions. Point the manual start at the merged `main` commit. Record the
   full SHA. Create no new workflow.
3. After processing, create version **0.6.4** for iPhone and for Mac if 0.6.3
   is the latest Ready for Sale version. Select that exact Cloud build on each
   platform. Paste the iPhone and Mac What's New blocks from the store draft.
   Paste the App Review notes from the same file.
4. Complete export compliance for this build yourself. Issue
   [#217](https://github.com/alikatgh/quenderin/issues/217) (French encryption
   filing) is still the open gate in `docs/RELEASE.md`. Choose the declaration
   that matches this binary. Select **Automatically release this version** when
   that matches the existing release practice.
5. GitHub Actions Apple jobs compile and test. They do not upload a store
   archive. The store upload is the Xcode Cloud archive above.

## 3. Android — Google Play

Chrome profile: **Albert - Main - CMax**. Package `ai.quenderin.app`. Track
**Closed testing → Alpha** (`4700414835984777148`).

1. In Play Console, read the highest `versionCode` on every track and the full
   SHA-256 of the **active upload** certificate. The 22 November 2026 record
   says the active certificate since `2026-11-11T13:57:55Z` is
   `88:0A:CA:18:0C:19:3B:CB:D6:70:F1:AF:DD:C2:B0:E1:5E:95:F7:55:77:18:05:E4:70:AA:5E:75:38:4F:8B:6F`
   (SHA-1 `A5:34:0E:4D:EF:C0:9B:A6:06:AB:14:CC:CF:F8:31:52:BA:05:02:6E`).
   Closed testing - Alpha was still serving `2 (0.2.0)` on 25 November. Confirm
   the live numbers. Use `versionCode` **9** only when it is unused and greater
   than every uploaded code. `targetSdk` **36** is already set.
2. `tools/android-release/sign_aab.py` still pins the older certificate
   `8b38f4e585883ab737f2918f4990ba401767a03937eb2a687288bde3e949cf3d`
   (`8B:38:F4:E5…`). `sign()` exports the keystore certificate and rejects it
   unless that pin matches. The same pin is asserted in
   `tools/android-release/test_generate_upload_key.py` and printed in
   `tools/android-release/README.md`. After the console SHA-256 matches the
   active `88:0A:CA:18…` certificate, update those three places together.
   Keep `android/keystore.properties`, `*.jks`, `*.p12`, and passwords out of
   git.
3. Unsigned candidate, after the version is on `main`:
   - Create an unpublished GitHub release that is both **draft** and
     **prerelease**, with tag
     `android-beta-0.6.4-candidate-<first 7 hex chars of the full main SHA>`,
     `target_commitish` equal to that 40-character SHA, and no assets yet.
   - Run **Android unsigned beta candidate**
     (`.github/workflows/android-beta-candidate.yml`) via `workflow_dispatch`
     on `main`. Inputs: `source_commit` (full SHA), `draft_release_id` (the
     release's numeric id), `version_name` `0.6.4`, `version_code` `9`.
   - The workflow checks the commit is an ancestor of `origin/main`, builds an
     unsigned AAB, and uploads it to that draft. It does not sign and it does
     not upload to Play.
4. Sign the verified AAB with the active upload key (step 2), check
   `jarsigner -verify` and `keytool -printcert -jarfile`, and confirm the
   certificate matches the console upload certificate.
5. Upload the signed AAB to the existing Alpha track. Paste the Play release
   notes (409 characters, en-US) from the store draft. Review listing, App
   access, and Data safety against that exact bundle. Resolve **Declare your
   trader status** in the console. Production access still requires at least
   **12 testers opted in for 14 continuous days**; the last recorded count was
   7. Recheck the dashboard before applying.

## 4. Electron — Windows and Linux

Public macOS stays the App Store app in section 2. Electron `.dmg` builds stay
lab-only (`docs/MAC_APP_STORE.md`).

1. The desktop version in `package.json` is **0.6.4**. Published GitHub tags
   stop at `v0.2.1`. The next tag is **`v0.6.4`** on the merge commit. A
   `v0.2.2` tag would not match this source version.
2. Publish installers with **Desktop release (Windows + Linux)**
   (`.github/workflows/desktop-release.yml`). It runs on a `v*` tag push or on
   `workflow_dispatch`. `workflow_dispatch` sets the tag to
   `v` + `package.json` version, so that is `v0.6.4`.
3. The workflow's `prepare` step creates the git tag when it is missing, opens
   a draft GitHub release titled `Quenderin v0.6.4` with `--generate-notes`,
   then the build jobs attach:
   - `Quenderin-Setup-x64.exe`
   - `Quenderin-Portable-x64.exe`
   - `Quenderin-x86_64.AppImage`
   - `Quenderin-amd64.deb`
   The `publish` step clears the draft after those four assets verify. Running
   this workflow publishes the GitHub release. The workflow token needs
   `contents: write`, which the workflow file already sets. Start it only when
   you want that publication.
4. The generated release body is commit notes. Replace it with the desktop
   What's New from the store draft if the listing should use that text
   (`gh release edit v0.6.4`).
5. Website download buttons use `releases/latest`, so they follow the published
   release. Locale strings still say preview `v0.2.x` (`dl.win.h2`,
   `dl.lin.h2`, `dl.inc.1b` in `website/i18n/*.json`). Update all 12 locales
   together after `v0.6.4` is the latest release. The i18n parity test covers
   those files.
6. Microsoft Store AppX is separate and manual on Windows:
   `npm run electron:build:win:store`. Fill `appx.identityName`, `publisher`,
   and `publisherDisplayName` in `electron-builder.yaml` from Partner Center
   before that build (`docs/MICROSOFT_STORE.md`). The Store package version
   comes from `package.json` and must be higher than the last uploaded Store
   package (the `0.2.1` line). Partner Center re-signs the package. This
   workflow does not upload to the Store.

## 5. Left out of this build

These pull requests were open on 29 November 2026 and are not described as
shipped:

- #269 voice composer dictation (stacked on #251)
- #251 optional local speech-to-text onboarding
- #253 voice launch docs
- #252 public-copy refresh for 0.6.3
- #266 follow-up nits from #265

`FeatureFlags.visionInChat` remains `false`.

## 6. Checks already run on this preparation

These are host checks on the release branch. They are not store uploads and
not tested full-weight inference.

- `python3 scripts/generate_website_docs.py --check` — 30 pages, 118 sources, 0 broken links
- `node --test scripts/tests/website-docs.test.mjs` — 5 passed
- `npm test` — 910 passed, 3 skipped
- `node --test scripts/tests/desktop-release.test.mjs` — 31 passed
- `python3 -m unittest` for `scripts.tests.test_android_beta_candidate` and `tools.android-release.test_generate_upload_key` — 63 tests, 2 skipped
- `:quenderin-core:test` — passed (JDK 17 toolchain)
- `:app:assembleDebug` without a llama.cpp checkout (mock engine) — passed; packaged `ai.quenderin.app` `versionName` `0.6.4`, `versionCode` `9`, `targetSdk` `36`
- Apple `project.yml` and `project.pbxproj` both read `0.6.4` / `36` on every target row
- The hosted CI `assembleDebug` / `bundleRelease` job with Prism, image, and Noise/JNA is the remaining Android package check. It runs on this pull request.

## 7. Still outside git

`keystore.properties`, upload keystores, Apple distribution certificates, the
Play upload password, `CLOUDFLARE_API_TOKEN`, and Partner Center publisher
identity. Paths and secret names above are enough to find the existing setup.
