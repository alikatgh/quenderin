# Quenderin macOS 0.6.3 — Guideline 2.3.10 fix and resubmit

Verified live via App Store Connect API on 26 Nov 2026, 12:56:02 Asia/Ulaanbaatar (UTC+8).

## Change (only locale: en-US)

Field: description (keywords, promotionalText, whatsNew unchanged; no Android in those fields).

Before:
On Mac, a local command is available. iPhone and Android accept only a server on this device.

After:
On Mac, a local command is available. iPhone accepts only a server on this device.

That was the only Android (or Google Play / APK) mention in any localization field. Description length 2579 → 2568.

## Live state after resubmit

- App: 6789854363 (Quenderin), platform MAC_OS, version 0.6.3
- Version id: 97bc53d9-56f5-450f-b5ea-166cbe037e77
- appStoreState / appVersionState: WAITING_FOR_REVIEW / WAITING_FOR_REVIEW
- Build: 36, id 3f70d832-821e-4654-a80c-d01dc0d32d25, processing VALID (unchanged)
- Submission: reused 3bd283bc-ced8-4997-9e19-27fce9ac0ab9 (was UNRESOLVED_ISSUES)
- Submission state: WAITING_FOR_REVIEW
- submittedDate: 2026-11-26T04:55:47.449Z = 26 Nov 2026, 12:55:47 Asia/Ulaanbaatar (UTC+8)
- Item: READY_FOR_REVIEW
- Re-fetched localizations: 0 case-insensitive 'android' (or google play / apk) hits
- iOS versions not touched (iOS 0.6.3 remains READY_FOR_SALE)
- Pricing, territories, screenshots unchanged

## Screenshots

Four APP_DESKTOP screenshots (01-chat, 02-model-library, 03-agent, 04-welcome). Visual check of CDN previews: Mac UI only (e.g. "ON THIS MAC", "lives on your Mac"). No Android visible. Left as-is.

## Files

original/, edited/, description.diff, api/, verify/, screenshots/
