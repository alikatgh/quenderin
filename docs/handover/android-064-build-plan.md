# Android 0.6.4 (versionCode 9) AAB: build plan (prepared 5 Dec 2026, nothing built, nothing uploaded)

Source facts (origin/main): android/app/build.gradle.kts versionCode = 9, versionName = "0.6.4"; applicationId ai.quenderin.app; arm64-v8a only. Release signing comes from a gitignored android/keystore.properties; the upload keystore exists only on Albert's Mac and never leaves it.

Why it was not built on the box: earlier Gradle :app:bundleRelease (native CMake arm64 / Prism llama.cpp) died under load ~300, 95-100% disk and OOM; /tmp/q064-build is gone; box root is at 100% inodes. Do NOT retry the heavy native build here.

Preferred route (free, GitHub-hosted ubuntu runner on the public repo): workflow ".github/workflows/android-beta-candidate.yml" ("Android unsigned beta candidate", manual workflow_dispatch from main only, never signs or uploads to Play). Inputs needed:
1. source_commit: 40-char commit reachable from main. b77d4b555b4cceedce55dbd97b4ca5fa00eb2b05 (0.6.4 bump) is on main; later main commits (e.g. 6a50a2d2044a0b6e1b1d2612a3b98c1e9d60909c) only add tests/scaffolding/docs, so either is valid; prefer the exact commit Albert wants shipped.
2. draft_release_id: an existing dedicated unpublished prerelease draft targeting that exact commit (create it first; this is a GitHub write, needs Albert's yes).
3. version_name = 0.6.4, version_code = 9.
Blocker: the bot's PAT lacks actions:write, so workflow_dispatch is refused. Albert must press "Run workflow" in the Actions tab (or give the dispatch yes + a token with actions:write).
After the run: download the unsigned AAB from the draft release, verify the .sha256/.receipt.json, then sign on Albert's Mac with tools/android-release/sign_aab.py (pins upload cert SHA-256 88:0A:CA:18:0C:19:3B:CB:D6:70:F1:AF:DD:C2:B0:E1:5E:95:F7:55:77:18:05:E4:70:AA:5E:75:38:4F:8B:6F; confirm in Play Console first). Show Albert the signed AAB before any Play upload (browser step as albert.chromium@gmail.com; no Play API credentials exist).

Open decision for Albert: no build step supplies -Pquenderin.speechLibDir, so dictation would ship without the on-device speech engine. Decide before production rollout (docs must stay honest: dictation is CI-compiled, not device-tested).
Previous artifacts on box: /workspace/quenderin-android-063/quenderin-android-0.6.3-8-54d7ad2-signed.aab (0.6.3), /workspace/quenderin-android-061/ (0.6.1 signed+unsigned). Play record (25 Nov): Alpha serving 2 (0.2.0); production inactive.
