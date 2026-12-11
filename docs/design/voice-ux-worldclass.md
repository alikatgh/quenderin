# World-class voice UX

Implemented locally on `feat/voice-ux-worldclass-20261129`, based on PR #251 head `09b6295`.
The pass adds native speech model downloads and finishes composer dictation. Host verification
uses synthetic data. Device behavior and speech inference are pending.

## 1. The contract

| Decision | Desktop (Electron) | Apple (Mac + iPhone) | Android |
| --- | --- | --- | --- |
| Gesture | Hold mic, release | Hold mic, release | Hold mic, release; after a permission prompt the recording continues in tap-to-stop mode |
| Shortcut | Ctrl/⌘+Shift+M (existing) | VoiceOver activation toggles; no global key yet | Standard accessibility click action |
| Where text goes | Draft (append, never clobber) | Draft (append) | Draft (append) |
| Auto-send | Existing opt-in, General Chat only | None; Send is always explicit | None; Send is always explicit |
| Cap | 2:00 (existing) | 2:00 | 2:00 |
| Permission | Existing `systemPreferences` bridge; prompt after gesture | Mic + Speech authorization requested only when the gesture starts | `RECORD_AUDIO` requested only when the gesture starts |
| First-run default | Handy 29-model catalog | On-device Apple Speech; installed Hex model if Apple Speech is unavailable | Installed Hex model; otherwise setup with the recommended English model |
| `apple_speech` on Android | n/a | n/a | Never offered as runnable |
| Look / Listen | n/a | Kept; only loading/disabled state added | Kept; only loading/disabled state added |

Draft append rule across clients. trim the transcript; if empty, leave the draft untouched;
otherwise trim the end of the draft and join with one space. Desktop had a whitespace-only
transcript bug (`"Draft "`), fixed in this branch.

Inline errors give the user a next step.

- permission denied → platform-specific Settings path;
- no microphone → connect/check input;
- no speech → "No speech detected…";
- no model → setup sheet/path;
- engine missing → update to a build with the local engine or use Apple Speech.

## 2. Implementation

### Apple

- The composer appends speech to the draft. Apple Speech uses the full device locale and requires
  on-device recognition. Mic and Speech Recognition permission requests follow the first gesture.
  Releasing during a system prompt invalidates the recording attempt. An installed Hex model is
  available as a fallback. At the two-minute cap the resulting transcript goes into the draft.
- `VoiceModelInstaller` shares the image installer’s URLSession streaming code and claims its
  destination through `DownloadCoordinator`. It reserves disk space, honors the existing
  cellular preference, and stages the file under `.partial`. It verifies the catalog byte count
  and SHA-256 through `SpeechModelInstaller.verifyFile` before an atomic rename into
  Application Support/Quenderin/speech-models. A failed transfer preserves any existing model.
- The composer and Settings → Voice open the same sheet. It shows Apple Speech availability,
  offers the catalog’s English Parakeet Unified model, and exposes download progress, verification,
  cancel, retry, and removal. Removing an installed file is blocked while it is being verified
  for native use, loaded, or transcribed. Closing the sheet cancels the foreground transfer.
- The app’s XcodeGen spec includes mic and Speech Recognition usage strings. The macOS
  plist includes both usage strings. The macOS entitlements allow audio input
  under Hardened Runtime and App Sandbox.

### Android

- `SpeechModelDownloader` uses the existing JVM range client and verifies exact size and SHA-256
  using `SpeechModelFiles` before an atomic rename into `filesDir/speech-models`. A failed
  checksum preserves any existing file. The native engine holds a lease through verification,
  loading, and transcription, so removal and replacement are blocked during use.
- The existing WorkManager foreground service runs a separate speech job. It uses chat’s
  Wi-Fi-only default and unmetered-work constraint. Pause retains a partial, resume and retry
  request its remaining bytes, and cancel discards the partial. The composer shows progress
  while the app is open. Settings → Voice opens the same setup dialog and can remove models.
  The model comes from bundled English catalog metadata. Apple Speech entries stay excluded.
- Model preflight runs before the microphone permission prompt. After a grant the mic switches
  to tap-to-stop. Leaving the active screen or pausing the Activity cancels capture and pending
  transcription. A ViewModel keeps the local draft and its attachments through Activity
  recreation. Recording audio stays in memory, and backup rules exclude downloaded weights.
- New composer and setup labels use Android string resources. Core verification errors use
  the existing English error style.

### Desktop and perception

- Desktop keeps its shortcut, 29-model Handy picker, onboarding voice step and optional
  General Chat auto-send. The composer shows an elapsed clock, a two-minute warning, and a
  labeled setup button at wider widths. A whitespace-only transcript leaves the draft intact.
  Microphone permission recovery retains the existing System Settings copy.
- Look and Listen still run the existing perception-role samples. Both buttons are disabled
  during loading. Android closes the perception seat when the sample dialog goes away.

## 3. Entry points

| Platform | Composer | Settings |
| --- | --- | --- |
| Apple | `ChatView` → `VoiceComposerMic` and `VoiceSetupSheet` | `SettingsView` → Voice |
| Android | `ChatScreen.Composer` → `VoiceComposerButton` and `VoiceSetupDialog` | `SettingsScreen` → Voice |
| Desktop | `VoiceComposerControl` → `VoiceInputButton` | `SettingsArea` → `VoiceSettingsSection` |

## 4. Remaining verification

### 4.1 Apple compile and signing

Run both app compile targets with Xcode and run the `VoiceDictationTests` and
`VoiceModelInstallerTests` Swift suites. Confirm that the signed App Store build can obtain
microphone and Speech Recognition authorization and use the on-device recognizer. Regenerate
the iOS Info.plist from XcodeGen before building the app.

### 4.2 Get a speech model · implemented

Composer and Settings downloads are wired on both mobile platforms. Device acceptance requires
builds with the native Hex runtime. The artifact is Parakeet Unified English, catalog ID `parakeet_unified_en` and size
731,357,568 bytes. Apple’s package already detects `apple/QuenderinKit/Frameworks/QuenderinSpeech.xcframework`.
Android accepts an optional verified arm64-v8a speech library directory through
`-Pquenderin.speechLibDir=/path/to/jniLibs`. The directory needs the source identity and
artifact hashes in the format validated by `scripts/verify_speech_android_package.py`.
Verify the actual APK or AAB with that script’s `--package` flag when preparing a release.
The plain Linux debug APK uses the engine-missing path when `-Pquenderin.speechLibDir` is omitted. Hosted Android CI and `scripts/build_android_speech.sh` now build and package the verified arm64-v8a speech libraries for release AABs; model weights remain a user download.

### 4.3 Device inference and permissions

On a real iPhone and Mac with on-device assets, exercise Apple Speech in English and Russian,
the fallback when assets are unavailable, and denied and revoked permissions. Confirm prompts
follow the gesture and inspect OS privacy indicators. On Android, exercise grant and permanent
denial, rotation and backgrounding during capture, a missing microphone, external microphones,
and the engine-missing state. Verify Look and Listen still restore the previous chat model.
Full-weight inference remains unverified on all native platforms.

### 4.4 Android capture lifecycle · implemented

Device tests still need to exercise rotation and backgrounding with a typed draft and queued
attachments. Confirm capture stops and the draft returns to the same chat.

### 4.5 Transfer and UX verification

Check native download interruptions, Wi-Fi policy, storage preflight, removal, and reinstall
on devices. Inspect small screens, long labels, light and dark appearance, Reduce Motion,
VoiceOver and TalkBack. Confirm the desktop layout at 360 px and the one-time warning with
VoiceOver and NVDA. Apple catalog localization and non-English Android translations remain open.

## 5. Host verification

```bash
cd ui && npx tsc -b && npx vitest run
# 13 files, 82 tests passed.

cd android
JAVA_HOME=/home/box/android-toolchain/jdk17 ANDROID_HOME=/tmp/opencode/android-sdk \
  ANDROID_SDK_ROOT=/tmp/opencode/android-sdk GRADLE_USER_HOME=/tmp/opencode/gradle-home \
  ./gradlew :quenderin-core:test :app:assembleDebug --no-daemon --max-workers=1 \
  -Dorg.gradle.jvmargs=-Xmx2g -Pkotlin.compiler.execution.strategy=in-process
./gradlew --stop
```

All 126 Android core tests passed, and the debug APK assembled with the bundled speech
catalog. Android host tests cover staging, exact size and SHA-256, atomic publication, stopped downloads
with byte-range resume, discarded partials, Wi-Fi and disk policy, and removal while in use.
Apple has injected installer tests for staging, cancellation, verification failures, policy
blocks and in-use protection. Those tests and the Swift app targets need an Apple toolchain.
The speech and chat catalog and Muse metadata checks passed. The optional native C++ fixture
requires a host C++ compiler, which was unavailable here. No model weights were downloaded
and no simulator or device was run.
