# Native 0.6.4 store notes

Prepared 29 November 2026 from `main` `5267d550` on branch `release/0.6.4`.
Paste these notes with the signed build. This file is not a submitted update
and it is not the version currently on the stores.

The owner states the live store version is **0.6.3**. This session did not
open App Store Connect or Play Console.

## Versions in source

- Apple iOS `Quenderin` and macOS `QuenderinMac`: marketing version **0.6.4**,
  `CURRENT_PROJECT_VERSION` floor **36**.
- Android `ai.quenderin.app`: `versionName` **0.6.4**, `versionCode` **9**,
  `targetSdk` **36**.
- Windows and Linux Electron: `package.json` **0.6.4**. The last published
  GitHub tag is `v0.2.1`.

## What this build contains

On-device reasoning display (Off, Auto, or Hide), a context-length choice, and
JSON replies on Apple and Android. A checker finishes before hidden reasoning
is released. Show Thinking still works when no checker is selected.

macOS can serve an opt-in OpenAI-compatible API on `127.0.0.1` only. It is off
until enabled. An optional key is stored in the Mac Keychain. iOS does not
serve it.

The desktop package includes `quenderin run`. Plain chat and run do not execute
model-requested tools.

Experimental catalog engines stay manual choices. Vision-in-chat stays off.
Open voice pull requests (#269, #251, #253, #252, #266) are not in this build.
Hosted compilation and fixtures are not tested full-weight inference.

## iPhone What's New

471 characters. Apple's limit is 4,000.

```text
Choose how reasoning is shown: Off, Auto, or Hide. Pick a context length that fits this iPhone, and ask for a JSON reply when you need structured text.

A checker finishes before hidden reasoning is released. Show Thinking still works when no checker model is selected. Local chats and files stay on the device.

Plain chats do not run model-requested tools. Experimental catalog engines stay manual choices and are not tested inference. No Quenderin account is required.
```

## Mac What's New

657 characters. Apple's limit is 4,000.

```text
Choose how reasoning is shown: Off, Auto, or Hide. Pick a context length that fits this Mac, and ask for a JSON reply when you need structured text.

A checker finishes before hidden reasoning is released. Show Thinking still works when no checker model is selected. Local chats and files stay on the device.

On this Mac only, Settings can serve an OpenAI-compatible API on 127.0.0.1. It stays off until you turn it on. An optional key is kept in the Mac Keychain. Other computers cannot connect.

Plain chats do not run model-requested tools. Experimental catalog engines stay manual choices and are not tested inference. No Quenderin account is required.
```

## App Review notes

```text
0.6.4 adds on-device reasoning display (Off, Auto, or Hide), a context-length choice, and JSON replies. No Quenderin account is required. Choose and download a small compatible model over Wi-Fi for ordinary local chat. Nothing downloads automatically.

A checker model is used only when its file is already on the device. Hidden reasoning is released only after that check finishes. Show Thinking still works when no checker is selected. Doctor does not run a model.

On Mac only, Settings can turn on an OpenAI-compatible API bound to 127.0.0.1. It is off by default. An optional key is stored in the Mac Keychain. iPhone does not serve this API.

DeepSeek, My computer, and Step 5 are unchanged optional destinations. Each sends data only after the person chooses it. An experimental catalog entry is a manual engine choice, not tested inference. Vision in the chat composer is not enabled in this build.

Host fixtures and hosted compilation are the checks for this source. This build is not tested full-weight inference, and no simulator or physical device was run for this submission.
```

## Google Play release notes

409 characters. The Play Console limit is 500 per language. Use en-US.

```text
0.6.4 (version code 9). Choose how reasoning is shown (Off, Auto, or Hide), pick a context length that fits this phone, and ask for a JSON reply. A checker finishes before hidden reasoning is released. Show Thinking still works when no checker is selected. Local files stay on the device. Plain chats do not run model-requested tools. Experimental engines are manual choices, not tested inference. No account.
```

Play's existing available track was Closed testing - Alpha, last recorded on
`2 (0.2.0)`. Confirm the live track and the highest uploaded version code
before attaching a signed `0.6.4` / version code `9` bundle. An unsigned bundle
is not a published Google Play update.

## Windows, Linux, and Microsoft Store

540 characters. Use this for the Microsoft Store "what's new" field and, if
you replace the auto-generated GitHub release body, for the `v0.6.4` release.

```text
0.6.4 for Windows and Linux. Choose how reasoning is shown (Off, Auto, or Hide), pick a context length that fits this computer, and ask for a JSON reply. A checker finishes before hidden reasoning is released. Show Thinking still works when no checker is selected.

The desktop package includes quenderin run. Plain chat and run do not execute model-requested tools. The public Mac app is the Mac App Store build, which can also serve an opt-in loopback API. Experimental engines are manual choices and are not tested inference. No account.
```

`desktop-release.yml` creates the GitHub release with `--generate-notes`, so
the published body is commit text unless you edit it. The public Mac download
stays the App Store app. Electron macOS builds stay lab-only.
