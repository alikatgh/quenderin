# Store Listing Kit — paste-ready copy + form answers

Draft copy for App Store Connect and Play Console. Use the
[store submission checklist](STORE_SUBMISSION.md) to verify the selected build
and complete the outstanding form answers.

Use platform-specific copy: iPhone and Android offer local chat and a small
calculator/unit/date agent. Mac also has optional tools governed by per-tool
consent and macOS permissions. Screenshots and claims must reflect the submitted build.

## Native 0.6.4 — What's New / release notes

Paste with the signed 0.6.4 build. The source update alone does not establish
store availability. Full notes, counts, and review text are in
[the 0.6.4 store draft](releases/2026-11-29-native-064/store-copy.md).

iPhone (471 characters; Apple limit 4,000):

```text
Choose how reasoning is shown: Off, Auto, or Hide. Pick a context length that fits this iPhone, and ask for a JSON reply when you need structured text.

A checker finishes before hidden reasoning is released. Show Thinking still works when no checker model is selected. Local chats and files stay on the device.

Plain chats do not run model-requested tools. Experimental catalog engines stay manual choices and are not tested inference. No Quenderin account is required.
```

Mac (657 characters; Apple limit 4,000):

```text
Choose how reasoning is shown: Off, Auto, or Hide. Pick a context length that fits this Mac, and ask for a JSON reply when you need structured text.

A checker finishes before hidden reasoning is released. Show Thinking still works when no checker model is selected. Local chats and files stay on the device.

On this Mac only, Settings can serve an OpenAI-compatible API on 127.0.0.1. It stays off until you turn it on. An optional key is kept in the Mac Keychain. Other computers cannot connect.

Plain chats do not run model-requested tools. Experimental catalog engines stay manual choices and are not tested inference. No Quenderin account is required.
```

Google Play en-US (409 characters; limit 500):

```text
0.6.4 (version code 9). Choose how reasoning is shown (Off, Auto, or Hide), pick a context length that fits this phone, and ask for a JSON reply. A checker finishes before hidden reasoning is released. Show Thinking still works when no checker is selected. Local files stay on the device. Plain chats do not run model-requested tools. Experimental engines are manual choices, not tested inference. No account.
```

Windows and Linux Electron / Microsoft Store (540 characters):

```text
0.6.4 for Windows and Linux. Choose how reasoning is shown (Off, Auto, or Hide), pick a context length that fits this computer, and ask for a JSON reply. A checker finishes before hidden reasoning is released. Show Thinking still works when no checker is selected.

The desktop package includes quenderin run. Plain chat and run do not execute model-requested tools. The public Mac app is the Mac App Store build, which can also serve an opt-in loopback API. Experimental engines are manual choices and are not tested inference. No account.
```

## Native 0.4.0 candidate — What's New / release notes

Use with the corresponding signed 0.4.0 build after its release checks pass.
The source update alone does not establish store availability.

```text
Added experimental Bonsai 2 2B, 4B and 9B choices, with model-specific memory checks and pinned downloads.

Added experimental native text support for Muse Spark Open, including complete multipart verification, resumable installation and final-answer filtering. Muse requires a high-memory machine and is unavailable on ordinary phones. It is never selected automatically.

Improved model compatibility checks and recent-release discovery. Your model selection and conversations remain under your control.
```

For iPhone and Android, lead with the smaller Bonsai choices. Do not imply that
the Muse catalog entry fits the phone. App Review should use an ordinary small
model; Muse's 304 GB download is optional, and tools, vision/audio and distributed
execution are not enabled for it. This task does not include device or full-model
validation; release evidence belongs in `RELEASE.md`.

## Native 0.3.0 — previous release notes

```text
Explore recent open-model releases right from model selection, with download-size filters and links to model cards. Keep a saved list available offline and refresh it when you're online.

Improved Stop handling while long prompts are processed. On iPhone, model-fit guidance now uses the phone's per-app memory budget.

Your selected model stays under your control. Browsing releases never starts a model download or switches your active model. Chat inference continues to run entirely on your device.
```

For Android, omit the iPhone sentence. For Mac, omit that sentence and use
“model selection” for the Mac picker. Upload these notes with the signed, tested
update; the website launch does not mean this update is already in the stores.

---

## Shared facts (both stores)
- **App name:** Quenderin
- **Identifiers:** Apple `ai.quenderin.Quenderin` (Mac + iPhone); Android `ai.quenderin.app`
- **Category:** Productivity (primary) · Utilities (secondary)
- **Age rating:** **17+ / Mature 17+** — the app runs unrestricted open-source LLMs that can produce mature text on direct prompting.
- **Price:** Free · **No in-app purchases · No ads**
- **Privacy behavior** — Local chat runs on-device without an account after model setup. Optional connections use separate conversations and send data to the selected destination. Model downloads and supported searches use Hugging Face, and model selection can fetch public release metadata from quenderin.org. Network providers receive ordinary connection information such as an IP address. Use the [submission data-flow inventory](STORE_SUBMISSION.md#2-source-data-flow-inventory) and hosted privacy policy to review each store's answers.
- **Privacy policy URL:** `https://quenderin.org/privacy` (served by the marketing site's Cloudflare Worker)
- **Marketing URL:** `https://quenderin.org`
- **Support email:** `quenderin@aulenor.com` (same address in-app, on the website, and for content reports)

---

## Apple App Store

- **App Name (30):** `Quenderin: Offline AI Chat`
- **Subtitle (30):** `On-device, private LLM`
- **Promotional Text (170):** `Private AI on your Mac or iPhone. Find a model that fits, download it once, and chat offline without an account. Explore recent releases when you're online.`
- **Keywords (100):** `offline ai,on-device,private,local llm,chatbot,assistant,gguf,llama,gemma,qwen,mistral,phi`
- **Description:**
```
Quenderin runs AI chat on your Mac or iPhone. Choose a model that fits, download it once, and chat offline. Your local conversations and attached files stay on your device.

• Local chat runs on-device without an account. No ads or chat tracking.
• Your choice of model — built-in choices from Llama, Qwen, Gemma, Phi, Mistral and DeepSeek, with device-aware fit guidance.
• Explore recent releases — download-size filters and model-card links, with a saved list for offline browsing. New releases are labeled when compatibility hasn't been tested in this app.
• Chat offline once your model is downloaded.
• A handy on-device agent for quick calculator, unit-conversion, and date math.

Model downloads, search and release-list refreshes need an internet connection. Browsing releases never downloads weights or changes your active model automatically. Optional online connections such as DeepSeek, My computer and Step 5 send separate conversations or tasks to the selected destination.

Responses are generated by the open model you choose and are not filtered; they may be inaccurate or objectionable. For ages 17+.
```
- **App Review notes:**
```
To review local chat, choose a small model and download it from Hugging Face over Wi-Fi. Once installed, local chat and attachments stay on-device and the chat works offline without a login.

My computer is a separate, optional online connection. It uses an existing account on a configured Remote Harness server to connect to a trusted computer. DeepSeek and Step 5 are separate optional online connections.

Opening model selection can fetch public release metadata from quenderin.org. That list also works from a bundled or saved snapshot offline. Unknown releases are labeled as untested and link to their model cards; they are not automatically installed or selected. Download size is separate from memory-fit guidance.

On iPhone, the agent offers local calculator, unit-conversion and date tools.
```
- **Age-rating questionnaire:** Unrestricted Web Access → **No**; “Mature/Suggestive Themes” / user-generated AI text → answer so it lands **17+** (the model output is uncurated).
- **App Privacy (nutrition label):** Review the existing declaration against the public privacy policy and the submitted build's network behavior.
- **Export compliance** — Offline local chat uses a separate path. The optional **My computer** connection protects remote session payloads with bundled Snow and Noise IK (X25519, ChaCha20-Poly1305 and SHA-256) outside Apple's OS crypto. The final App Store Connect encryption declaration and France filing or exemption determination remain pending with Albert. [Export compliance checklist](EXPORT_COMPLIANCE.md) · [Issue #217](https://github.com/alikatgh/quenderin/issues/217)
- **EULA:** use Apple’s Standard EULA (App Information → no custom file needed).

## Google Play

- **Title (30):** `Quenderin: Offline AI`
- **Short description (80):** `Private, on-device AI chat. Pick a model, download once, then chat offline.`
- **Full description:**
```
Quenderin runs AI chat on your Android phone. Choose a model that fits, download it once, and chat offline. Your local conversations and attached files stay on your device.

• Local chat runs on-device without an account. No ads or chat tracking.
• Your choice of model — built-in choices from Llama, Qwen, Gemma, Phi, Mistral and DeepSeek, with device-aware fit guidance.
• Explore recent releases — download-size filters and model-card links, with a saved list for offline browsing. New releases are labeled when compatibility hasn't been tested in this app.
• Chat offline once your model is downloaded.
• A small on-device agent for calculator, unit-conversion, and date math.

Model downloads and release-list refreshes need an internet connection. Browsing releases never downloads weights or changes your active model automatically. Optional online connections send separate conversations or tasks to the selected destination.

Responses come from the open model you choose and are not filtered; they may be inaccurate or objectionable. Rated for ages 17+.
```
- **Data safety form** — Review the existing answers against the public privacy policy and the [submission data-flow inventory](STORE_SUBMISSION.md#2-source-data-flow-inventory), including the selected build's optional network features.
- **Content rating (IARC):** answer truthfully → **Mature 17+** (unrestricted user-directed AI text).
- **Target audience:** 18+ (or 16+ with the mature caveat). **Contains ads: No.**
- **Foreground service:** declare type **dataSync** (App content → Foreground services) — used to keep the model download alive while backgrounded.

---

## Screenshot shot-list (capture on a real device)
Capture these 5 on the required sizes (iPhone 6.7"+6.5"; Android phone), no device-control claims in captions:
1. **Onboarding** — "Runs entirely on your device."
2. **Model picker** — the device-aware list ("recommended for your phone").
3. **Chat** — a real on-device reply (with the AI-content disclaimer visible).
4. **Agent** — a calculator/unit/date answer.
5. **Offline-ready** — the "safe to go offline" state.

Optional: a 15–30s preview video of onboarding → download → first offline reply.
