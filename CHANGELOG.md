# Changelog

## 20 December 2026 — Quenderin 0.6.6: Muse Glimmer 1.5 (30B text + still-image vision) in source

- **Muse Glimmer 1.5 (30B, Apache 2.0) text chat** added as an experimental manual
  catalog entry (`muse-glimmer-1.5-30b`) across Desktop (`src/constants.ts`),
  Apple (`ModelCatalog.swift`), and Android (`ModelCatalog.kt`), expanding the
  canonical manifest to **29 models**. Pins `ggml-org/Muse-Glimmer-1.5-30B-GGUF`
  at revision `4d7120d7c9272fb8b6a99856c30d1a551dcbc2aa`
  (`Muse-Glimmer-1.5-30B-Q4_K_M.gguf`, `19,246,235,712` bytes, SHA-256
  `46f1b94507d91fe7ffe943504e99e6c82dd763ba7cb380de85d9f6cbca16719a`) with a
  24 GB footprint floor (~31.2 GB working memory with overhead). Uses
  `LLM_ARCH_MUSE_GLIMMER` already compiled in Prism `e8fd209c` together with
  Meta's official `chat_template.jinja` (`Reasoning strength: 8.`) and
  fail-closed recipient channel filtering (`to=user` visible; `to=self` /
  `to=commentary` hidden) across Desktop, Swift, Kotlin, and Android JNI.
- **Still-image vision ("Ask about an image"):** adds `muse-glimmer-1.5-30b` to
  `shared/vision-models.json`, reusing the same `Q4_K_M` GGUF paired with
  `mmproj-Muse-Glimmer-1.5-30B-Q8_0.gguf` (`2,055,298,080` bytes, SHA-256
  `c4710bf65bd1434e801932207a8912944b0b00153c748949fd76b266f7e5eb48`) behind a
  32 GiB available-memory floor. Backports `PROJECTOR_TYPE_MUSE_GLIMMER_1_5`
  still-image support (unswapped W/H position-embedding interpolation + split
  `pt=2` dual-conv2d patch merge) from upstream `llama.cpp #35153`
  (`b4db4ebf88c515e9d525c4065748741e0912e829`) into
  `scripts/patches/vision-prism-e8fd209.json` (SHA-256
  `3859dd3bd57b9870e92b0e75c34ec46f649436123943525da90cf05d4f3f88bc`) and adds
  `museglimmer15` prompt/channel support to `native/vision`. Video input, ATEM
  tool calling, and DFlash-2 speculative decoding remain out of scope.
- **Website & Worker (`quenderin.org`):** adds `meta-models` to
  `workers/model-releases.mjs` (`MODEL_AUTHORS`) and brand marks so
  `/api/model-releases` discovers Meta's `meta-models/*` releases; regenerates
  website catalog, docs portal, and adds
  [blog-muse-glimmer-1-5-december-2026](https://quenderin.org/blog-muse-glimmer-1-5-december-2026).
- **Version 0.6.6 in source for release preparation:** Desktop `package.json`
  `0.6.6`, Apple marketing version `0.6.6` (build floor `41`), Android
  `versionName` `0.6.6` (`versionCode` `11`, `targetSdk` `36`).
- **Verification & store boundary:** Source and website update only — not a
  published store release. Full-weight Muse Glimmer 1.5 text/image inference
  (`inferenceVerified: false`) and physical-device runs have not been executed.
  Store listings remain at their last verified releases (iOS `0.6.5` live,
  macOS `0.6.5` in review after `0.6.4` live, Android closed Alpha `0.6.5` in
  review, Desktop GitHub Releases `v0.6.4`) until signed 0.6.6 builds pass CI,
  signing, and store review.

## 14 December 2026 — Quenderin 0.6.5: Android, iOS and macOS store builds

- Android 0.6.5 (versionCode 10, targetSdk 36) adds a ChatGPT-style chat
  ([#320](https://github.com/alikatgh/quenderin/pull/320)): full-width replies,
  copyable code blocks, a multi-line composer, starter prompts, and a New chat
  button. Android version bump:
  [#319](https://github.com/alikatgh/quenderin/pull/319).
- Android 0.6.5 includes the fixed LFM2.5 24B-A2B model download link (catalog
  fix `ad353034`, [#328](https://github.com/alikatgh/quenderin/pull/328)).
- The Android 0.6.5 bundle was built by CI run
  [49222938746](https://github.com/alikatgh/quenderin/actions/runs/49222938746)
  from `508091ce`, signed with the Play upload key, and sent to Google Play
  closed testing (Alpha) for review on 14 December 2026. Its Play review result
  has not been re-checked.
- Apple 0.6.5 uses Apple CryptoKit OS-only encryption
  ([#304](https://github.com/alikatgh/quenderin/pull/304)) and the version bump
  to 0.6.5 ([#305](https://github.com/alikatgh/quenderin/pull/305)).
- iOS and macOS 0.6.5 build 40 were built on Xcode Cloud after the macOS UI-test
  fix ([#329](https://github.com/alikatgh/quenderin/pull/329), merge `508091ce`)
  and submitted for App Store review on 14 December 2026 at 11:44 (Ulaanbaatar
  time).
- Status checked in App Store Connect on 14 December 2026 at 23:29 (Ulaanbaatar
  time): iOS 0.6.5 (build 40) is approved, state `READY_FOR_SALE`, and the
  public App Store listing shows iPhone version 0.6.5 released 14 December 2026
  22:44 Ulaanbaatar time. macOS 0.6.5 (build 40) is still Waiting for Review.
- NOT device-tested: 0.6.5 has not been tested on a physical phone or Mac by
  this project; CI and Xcode Cloud compiled and tested the builds.

## 5 December 2026 — Quenderin 0.6.4: desktop release

- Desktop 0.6.4 is published for Windows and Linux:
  [v0.6.4](https://github.com/alikatgh/quenderin/releases/tag/v0.6.4) has the
  Windows Setup and Portable builds and the Linux `.deb` and AppImage, built by
  CI from `b77d4b5`. The Windows builds are unsigned.
- Local dictation in the chat composer on Mac, iPhone, and Android (hold-or-tap,
  two-minute cap) and the desktop speech-to-text picker, as described in the
  4 December entry below.
- Version 0.6.4 in source: desktop 0.6.4, Android 0.6.4 (versionCode 9), Apple
  0.6.4 ([#292](https://github.com/alikatgh/quenderin/pull/292), merge `b77d4b5`).
- The App Store listed Mac and iPhone as 0.6.3 on 5 December 2026. Apple
  approved 0.6.4 on 6 December 2026, and the App Store now lists Mac and
  iPhone as 0.6.4. Google Play is separate, so check each listing. CI compiled the Apple and Android apps; NOT device-tested. No
  microphone capture, speech-model download, or speech inference has been
  verified on a phone or a Mac.
  [Blog note](https://quenderin.org/blog-quenderin-0-6-4-december-2026).

## 4 December 2026 — local dictation on main (source)

Source on `main`, not a store release. CI compiled the Apple and Android apps; NOT device-tested. No simulator or device microphone capture, speech-model download, or speech inference was verified, and this is not a store release.

- Desktop speech-to-text picker and in-window push-to-talk
  ([#251](https://github.com/alikatgh/quenderin/pull/251), merge `45d0b4a`). Optional onboarding step and Settings →
  Voice list 29 curated on-device speech models from the Handy catalog, run
  with `transcribe.cpp`. Downloads are pausable and checked with SHA-256.
  Ctrl/⌘+Shift+M dictates into the Chat and Device Agent composers while the
  Quenderin window has focus; it is not a global shortcut.
- Composer dictation on Mac, iPhone, and Android
  ([#287](https://github.com/alikatgh/quenderin/pull/287), merge `5d431bc`, the work from
  [#269](https://github.com/alikatgh/quenderin/pull/269) rebuilt onto `main`). Hold-to-talk mic in the chat
  composer with a two-minute cap and elapsed-time warning. Apple Speech is
  used when available, then a local Hex/Parakeet model with a one-tap
  download; Android downloads a local Parakeet model through WorkManager.
- Hold-or-tap, history, and idle unload
  ([#289](https://github.com/alikatgh/quenderin/pull/289), merge `b4cda33`, the work from
  [#284](https://github.com/alikatgh/quenderin/pull/284) rebuilt onto `main`). A press starts recording. Release
  before 300 ms keeps recording until the next press; hold for 300 ms or
  longer is push-to-talk. VoiceOver, TalkBack, and Enter or Space always
  toggle. Voice settings keep the last 20 transcripts, copy the last one, or
  clear history; the desktop tray has Copy last transcript. Mac, iPhone, and
  Android can unload the speech model Never, Immediately, or after 2, 5, 10, or
  15 minutes or 1 hour (default 5). Desktop starts `transcribe.cpp` per
  request, so Unload is disabled there.
- Not included: pasting into other apps, the Accessibility API, a global
  hotkey, an Android keyboard (IME), an iOS keyboard extension, always-on
  dictation, or local-LLM transcript cleanup.
- Still open and not on `main`: store-copy refresh
  [#252](https://github.com/alikatgh/quenderin/pull/252), remaining Local API nits [#266](https://github.com/alikatgh/quenderin/pull/266), and the
  earlier voice write-ups [#253](https://github.com/alikatgh/quenderin/pull/253) and [#268](https://github.com/alikatgh/quenderin/pull/268), which
  describe voice as pending and are superseded by this entry.
- No store upload. The last store record on `main` is the 29 November
  source-status entry below. [Blog note](https://quenderin.org/blog-composer-dictation-december-2026).

## 29 November 2026 — source status

- macOS Local API on `main`: opt-in `127.0.0.1:11435`, Keychain Bearer key,
  eight-of-16 pre-auth connection cap, JSON grammar, no tools or images.
  Apple and Android thinking (Off / Show thinking / Hide thinking), context
  length (Auto, 2K, 4K, 8K) clamped to a window that fits, and plain
  `quenderin chat` / `quenderin run` with tool execution disabled.
  [#250](https://github.com/alikatgh/quenderin/pull/250),
  [#263](https://github.com/alikatgh/quenderin/pull/263),
  [#265](https://github.com/alikatgh/quenderin/pull/265).
  [29 November note](https://quenderin.org/blog-local-api-november-2026).
- Source versions: Apple marketing `0.6.3` (build floor 35) and Android
  `0.6.3` / versionCode 8 / targetSdk 36. The 24 November release record
  still lists iOS 0.6.2 and macOS 0.6.1 as Ready for Sale. Play closed
  testing was 0.2.0 on the 25 November check. No store upload in this note.
- [#267](https://github.com/alikatgh/quenderin/pull/267) keeps names for
  user-chosen destinations. No product copy change.
  [#264](https://github.com/alikatgh/quenderin/pull/264) groups Dependabot
  updates. CI uses codecov-action 7.1.1, setup-java 6, deploy-pages 5, and
  setup-python 7
  ([#202](https://github.com/alikatgh/quenderin/pull/202),
  [#200](https://github.com/alikatgh/quenderin/pull/200),
  [#139](https://github.com/alikatgh/quenderin/pull/139),
  [#138](https://github.com/alikatgh/quenderin/pull/138)).
- Not on `main` as of 29 November (the voice UI landed on 4 December, see
  the entry above): voice UI
  [#269](https://github.com/alikatgh/quenderin/pull/269),
  [#251](https://github.com/alikatgh/quenderin/pull/251),
  [#253](https://github.com/alikatgh/quenderin/pull/253),
  [#268](https://github.com/alikatgh/quenderin/pull/268);
  store-copy refresh
  [#252](https://github.com/alikatgh/quenderin/pull/252);
  remaining Local API nits
  [#266](https://github.com/alikatgh/quenderin/pull/266).

## Unreleased — macOS Local API

- Limit connections awaiting header validation to eight of 16 total. When a spare slot is
  available, excess clients can receive `503 connection_limit` with `Retry-After: 5`.
- Store the optional Bearer key in the device-local macOS Keychain. Remove the legacy
  preference after verifying the migration and keep enforcing the key if migration fails.

## Unreleased — Kromoss diffusion & Hex native speech integrations (2026-11-22)

- **Native Kromoss image generation (`lodestones/Kromoss`, Apache-2.0):**
  Bumped the symbol-isolated diffusion C ABI (`native/diffusion`) to v2 with
  `QUENDERIN_DIFFUSION_KROMOSS = 4` and `QUENDERIN_DIFFUSION_KROMOSS_DMD2 = 5`,
  explicit `cfg`, `flow_shift`, and `lora_path` parameters, and an upstream
  QKV LoRA key-remapping patch (`scripts/patches/sd-cpp-moss-lora-qkv.patch`)
  supporting the 8-step `8-steps-dmd2-lora.safetensors` accelerator alongside
  reused MOSS Image text encoder/VAE/tokenizer artifacts. Wired end-to-end across
  C CLI/JNI, Desktop TypeScript (`ImageGenerationService`, `quenderin image`),
  Apple Swift (`ImageModels`, `ImageGenerationEngine`), and Android Kotlin
  (`ImageModels`, `ImageModelInstaller`, `ImageGenerationEngine`).
- **Native Hex + `transcribe.cpp` speech & dictation (`anomalyco/hex` +
  `anomalyco/transcribe.cpp`, MIT):** Pinned Silero VAD v6.2 and all 20 speech
  presets (Parakeet Unified/v2/v3/Ultra, Orukeet, Fluid Speech Pro, Whisper
  Large v3 Turbo, Ivrit, NB-Whisper, KB-Whisper, Qwen3-ASR 0.6B/1.7B,
  SenseVoice Small, Cohere Transcribe, Nemotron 3.5 ASR, GigaAM v3, Granite
  Speech 5.0, Apple Speech) in `shared/speech-model-catalog.json`. Added a
  symbol-isolated `native/speech` C ABI (`quenderin_speech_*`), CLI
  (`quenderin-speech-cli`), and JNI bridge, Desktop `HexSpeechAdapter`
  supporting both `hex service --embedded` loopback v2 HTTP/SSE and native CLI,
  `quenderin voice` CLI commands, `VoiceService` integration without storing
  spoken transcripts in logs, Apple `SpeechModels`/`SpeechFormatting`/`NativeSpeechEngine`,
  and Android `SpeechModels`/`SpokenTextFormatter`/`NativeSpeechEngine`.
- **Verification scope:** All native C/C++ fixture harnesses, Swift/Clang
  resource-cleanup harnesses, Kotlin verifier checks, and Vitest unit suites
  ran against synthetic weights and audio fixtures (`inferenceVerified: false`).
  No multi-GB model weights were downloaded and no phone/simulator inference
  runs were executed locally.

## Unreleased — mobile MAX bindings (2026-10-26)

- Refresh the missing mobile MAX inputs: main `8d5597…` still has no
  Android/Adreno/Qualcomm/Dragonfly source, the only official release is
  `max/v26.7.0`, 26.7.0 publishes no Android/iOS wheel, no MEF exists, and the
  demo author has no public build source. The MLX tokenizer is recorded as an
  unadopted, unverified candidate. MAX stays blocked and unselectable.
- Add an Android JNI bridge and pure-Kotlin facade over the canonical C
  boundary: registry IDs, run-scoped callbacks/cancellation, supplementary
  Unicode and embedded NUL, explicit close-while-busy, and a hosted JNI/JVM
  fixture with a test-only synthetic runner. Production links no runner.
- Add an Apple SwiftPM C target staged byte-for-byte from the canonical C
  boundary with a SHA-256 receipt, plus a Swift wrapper for receipts,
  capability, streaming, cancel and close. Close waits for the active run;
  tests use a test-only Swift runner. Production links no runner.
- Harden the boundary: Android validates exactly 64 lowercase hash bytes before
  copying and snapshots the caller's file list; Apple cancel holds the model
  pointer lock across the bounded native call so close cannot free it mid-cancel.
  Both bindings add run-specific pending cancellation so a cancel before native
  admission is honored and a delayed token cannot cancel a later run.
- No vendor SDK, runner, weights, simulator or device was used. Neither binding
  is wired into model selection; phone performance/UI and store submission
  remain deferred.

## Unreleased — mobile MAX adapter boundary (2026-10-25)

- Add a vendor-neutral model-adapter boundary for a future mobile MAX backend:
  exact file sizes and SHA-256 receipts, exact runner ABI, telemetry/crash
  opt-outs, single-flight leases, bounded prompt/output/context/stream budgets,
  UTF-8 reassembly, token-boundary cancellation, capability probing and
  numeric-only performance reports. It loads no vendor runtime and contains no
  tokenizer, sampler, weights or GGUF loader.
- Add an inert runner double and sanitizer fixture covering verification
  failures, symlinks, opt-outs, streaming, split UTF-8, cancellation, sink
  abort, runner failure, output caps, context clamping, invalid requests and
  cleanup. Host compilation only; no SDK, weights or device.
- Record the mobile MAX audit in `native/max-runtime/mobile-lock.json`: pinned
  MAX 26.7 source contains no Android/Adreno/Qualcomm/Dragonfly paths, the
  Bonsai 2B GGUF is pinned but has no reviewed MEF/tokenizer/cache contract,
  mobile redistribution and telemetry are unreviewed, and the reported
  Snapdragon demonstration has no located public source/build recipe.
- Keep mobile MAX out of Automatic and reject unverified support, inference,
  phone-performance and store claims in a checked lock. Phone validation and
  store submission remain deferred; no model-weight download, simulator or
  physical-device run was performed.

## Unreleased — October open-model integrations (2026-10-18)

- Add nine pinned experimental text entries across all catalogs: MiniCPM-V 4.7
  1B/35B-A3B, LFM2.5-24B-A2B, all five Jais 3 sizes and Nemotron 3.5 Bolt 74B-A9B.
  Use complete model sizes, conservative memory floors, manual selection and
  compiled runtime gates. MiniCPM vision/video remains unavailable.
- Backport K2 Horizon, Arabic tokenization and per-layer Nemotron expert metadata
  onto the pinned Prism/Muse engine. Add publisher-specific Jais/Nemotron prompts,
  bounded final-answer filtering and generated-tensor graph/save-reload fixtures.
- Preserve patch preimages and recover from partial filesystem failures without
  replacing concurrent changes; failed recovery retains original backups.
- Add a separately built, symbol-isolated stable-diffusion.cpp C ABI for FLUX 3
  Image Klein and MOSS Image Base/SFT. Pin every component and the patched GGML
  source. Add native and Electron image workspaces and desktop image models/verify/generate
  commands, explicit installation/import, hashing, progress, cancellation and export.
- Keep FLUX publisher access/license review with the user. MOSS installation is
  explicit. The native image gate requires 24 GiB available memory; this is not
  a measured inference-memory claim. Existing outputs and corrupt originals are
  preserved. Bound native requests, output, subprocess duration and concurrency.
- Add native/desktop package identity checks, private runtime exports, Android
  dependency-closure/16 KiB checks and signed Apple image-framework verification.
- Record remaining gaps for Super VL, Step 5, Beam, Granite Switch, Hy-Memory and
  the announced E4B artifact. Do not list these as ready chat downloads.
- No local model-weight downloads or simulator/device runs. Full inference,
  native rendered UI, performance and new store distribution remain unverified.

## Unreleased — native 0.4.0: Bonsai 2 and Muse Spark Open (2026-10-16)

- Added experimental Bonsai 2 2B, 4B, and 9B manual choices across Android,
  iOS/macOS, and the shared desktop catalog. PTQ1_0 downloads are pinned to
  immutable publisher revisions, exact sizes, and SHA-256 checksums.
- Use size-specific conservative memory estimates for the verified small Bonsai
  files; preserve runtime checks, headroom, the 4,096-token cap, and existing defaults.
- Include PrismML in latest-release discovery and bundled offline metadata.
  The native release list checks runtime compatibility as well as memory fit.
- Add experimental native Muse Spark Open text-chat integration: a verified text
  architecture backport onto the pinned Prism runtime and a compiled capability
  probe. Older runtimes cannot enable it from catalog metadata alone.
- Treat its 22 Q2_K GGUF shards as one pinned 304.08 GB installation, with exact
  per-file sizes/checksums, complete-set validation, bounded sequential transfers,
  cancellation and verified-part reuse. Isolated or renamed split imports fail closed.
- Add the Muse prompt adapter and bounded final-channel streaming parser. Private
  reasoning stays hidden; unsupported raw, tool and grammar requests are rejected.
  Require conservative memory headroom and cap context at 4,096 tokens; ordinary
  phones cannot fit this model. No distributed or remote execution is introduced.
- Keep Muse out of automatic recommendations. Electron/CLI Muse installation stays
  unavailable until its multipart and chat adapters are implemented.
- Add an engineering post explaining the implementation, verification boundaries,
  and improvements: graph correctness, measured memory/performance, recovery,
  structured tools, multimodal inputs and upstream maintenance.
- No model weights were downloaded onto the development computer and no simulator
  or device was launched. Signed builds, full Muse inference and store publication
  are separate gates; this unreleased entry does not claim they have passed.

## Apple apps available — marketing update (2026-09-30)
- **Quenderin is free on the App Store for Mac and iPhone:**
  <https://apps.apple.com/app/id6789854363>. Native SwiftUI apps with on-device inference.
- Added the Apple launch blog post and website changelog entry, platform-specific store links,
  real app icons, and an install-to-offline-reply guide. Refreshed download, FAQ, README, and social materials.
- Repaired the homepage CSS 3D phone: continuous rounded depth, readable screen, and mobile copy first.

## 0.2.0 — iOS on the App Store (2026-07-20)
- **Quenderin: Offline AI Chat is live on the App Store** — free, on iPhone, worldwide (175 regions):
  <https://apps.apple.com/app/id6789854363>. The native SwiftUI app, fully offline and on-device —
  our first public store release. The Mac app is also available as of the September website update.

## Unreleased — native 0.3.0 candidate

- **Mac, iPhone and Android model discovery:** model selection now includes recent
  releases from the website's hourly feed, compact-download filters, model cards,
  compatibility labels and a saved snapshot that survives offline relaunches.
  Refreshing metadata never changes the active model or starts a weights download.
  Only checksum matches from the built-in catalog expose the existing install flow.
- The Apple model library now uses the iPhone selector's per-app memory budget for
  fit badges and recommendations, and adapts its grid to phone widths.

- **Current website model catalog:** the homepage and model guide now render the
  complete shared app catalog, with consistent RAM estimates and calculator data.
  Added hourly discovery of recent original-model GGUF releases, download-size
  filters, verified file metadata and a dated offline fallback. Newly discovered
  files stay separate from app recommendations until device validation.

### Responsive prompt processing (Apple + Android)
- Check Stop between bounded llama.cpp prompt batches (maximum 512 tokens), including
  the final batch. Cancelled prefills clear the native KV cache and its token mirror.
- Apple explicitly uses 512-token logical/physical batches, clamped to the loaded
  context, including the F16 cache fallback. Prompt ranges borrow storage without copies.
- Added Swift and C++ model-free regression checks. These source changes are not a
  new store release; GPU latency and answer quality still need device measurements.

### Android 0.2.1 engine cut (DOTPROD/I8MM variants)
- **CPU-variant backends ON** (`GGML_BACKEND_DL` + `GGML_CPU_ALL_VARIANTS`): JNI resolves `ggml_threadpool_new`/`free` via the CPU backend registry instead of linking them (that link was why variants stayed off in 0.2.0). Runtime pick of `android_armv8.6_1` (i8mm) etc. — the prefill lever (measured 3.5→9.0 tok/s on S23 when variants previously loaded).
- **`nativeLoadedNCtx`**: Kotlin `loadedContextTokens` is the window llama actually created after a q8_0→F16 KV fallback, not the pre-fallback request.
- iOS twin: F16 retry recomputes `n_ctx` via `ContextWindow.recommend(..., .f16)`; Swift `load_mode` dual-API matches JNI (`QUENDERIN_LLAMA_LOAD_MODE`).
- Vulkan stays opt-in (`-Pquenderin.vulkan=true`) — vendored llama.cpp Vulkan needs SPIRV-Headers, which the NDK does not ship.
- Settings capability titles + purpose strings localized (ru/ko/ja/zh). Android versionName **0.2.1** / versionCode 3.

### History preview + date-tool RU markers (usability)
- Conversation list “You:” prefix localizes (Вы/나/…); empty-title packs already shipped.
- DateCalc accepts Russian triggers (между, через, день недели) on both platforms; RU day-count plurals.

### New conversation + agent halt locale packs (usability)
- Empty history title localizes (“Новая беседа” etc.).
- Agent halt banners localize (RU first; EN default for tests/export).

### Image-attach refusal locale packs (usability)
- Vision-not-yet rejection reasons localize (ru/ko/ja/zh) while retaining English **vision** /
  **image** tokens for the golden-chat structural gate.

### Model picker + router reason i18n (usability)
- **ModelPickerSheet** title/sections/Current badge localized.
- **ModelRouter.reason** localizes (ru/ko/ja/zh) while classification stays parity-pinned.
- Agent grant-folder / “may read files” consent lines + Settings about blurb localized.

### Android Agent empty-state i18n (usability)
- Agent title, empty guidance, multi-step **example goals**, recent goals, working/planning rows,
  and remaining Settings captions are string-resourced for en/ru/ko/ja/zh — day-one Agent tab is
  no longer English-only for Russian-first users.

### Android Settings i18n + guided handoff locale packs (usability)
- **Settings screen** section titles and common rows (Speed/Model/Reasoning/Agent/Storage/…) are
  string-resourced for en/ru/ko/ja/zh — Russian-first users no longer see an English Settings shell.
- **Guided computer-task reply** is locale-aware on both platforms (`ActionIntent.guidedAssistantReply`).

### Agent handoff auto-runs on Android (usability parity)
- **Open in Agent** now starts the run immediately (twin of iOS): the chat CTA was already the
  run gesture; mutating steps still preview + ask. Goal field clears and history records on submit.
- iOS chat: localize Continue / Today / Switch / handoff a11y via catalog.

### Low-quality heads-up on Android + RU ActionIntent (usability)
- **Android empty chat**: same “lightest model” honesty as iOS when quant quality is Low
  (Q2_K etc.) — before the first disappointing answer.
- **Share subject** localized (`chat_share_subject`).
- **ActionIntent Russian patterns** (iOS + Android twins): computer-task handoff works for
  “открой браузер…”, “отправь письмо…”, etc., without false-firing on pure chat questions.

### Android chat→Agent handoff (usability parity)
- **ActionIntent short-circuit on Android chat**: computer-task prompts get a guided reply +
  **Open in Agent** chip (no “I cannot fulfill…” wall). `AgentHandoff` baton switches tab and
  fills the Agent goal field (user still taps Run — ask-before-act).
- `ChatModel.recordGuidedTurn` + `ActionIntent.displayAssistantText` twins of iOS.

### Demo mock feels usable + Android model router (usability)
- **DemoMockReplies** (iOS + Android): when no native llama is linked, starter-like prompts
  (math, packing, jet lag, dinner ideas, email) get a short useful canned answer **plus** an
  honest demo footer — not a single frozen “canned until linked” wall for every tap.
- **Android ModelRouter chip**: empty-chat first draft (≥12 chars) offers Switch to the best
  installed model (never silent). Settings → Routing toggle (`suggestBestModel`, default on).

### Chat recovery + copy parity (usability)
- **Locale-aware empty-reply notice + continue cue** (`ChatUserFacing` twins): zero-token and token-cap
  recovery no longer force English into a Russian (ko/ja/zh) chat.
- **Android long-press menu**: Copy + Report (was Report-only on long-press) — parity with iOS context menu.

### Localization + desktop prompt parity (usability)
- **iOS string catalog**: engine honesty, Loading prompt / Writing phase, attach help (vision not yet),
  demo banner, Send/Stop a11y — keys in `scripts/translations.tsv` → `Localizable.xcstrings`.
  Source uses `String(localized:)` where `String` params used to skip the catalog.
- **Android locales** (ru/ko/ja/zh-rCN): filled 28 missing keys — demo mode, engine row, generation
  phase, chat starters a11y, download-wait playground tips/scores.
- **Localized chat starters** (ru/ko/ja/zh): empty-chat chips + prompts resolve to the UI language so
  Russian-first users are not forced into English on first message (iOS `offlineChat(locale:)`,
  Android `offlineChat(languageCode)`).
- **Desktop general preset**: system prompt aligned with mobile ConversationContext (lead-with-answer,
  no invent); `maxTokens` 512 (was 2048) to curb ramble on small local models.

### Prefill phase + honest photo refusal + golden chat gate
- **GenerationPhase** (`loadingPrompt` → `writing`) drives “Loading prompt · Ns” / “Writing · Ns”
  (iOS + Android typing bubbles). Desktop shows “Loading prompt · Ns” during prefill.
- **Image attach** refused with an explicit vision-not-available message (not “isn’t a text file”).
  Pickers now **accept images** so that refusal is reachable (iOS + Android).
- **`shared/golden-chat-prompts.json`** + `npm run check:golden-chat` CI gate (starters,
  tiers, vision refusal copy).

### Ship path: no silent mock releases
- **Android release/bundle fails** without `jni/llama.cpp` (escape: `-Pquenderin.allowMockRelease=true`).
- **BuildConfig.QUENDERIN_HAS_NATIVE_LLAMA** + Settings “Inference engine” row (real vs demo).
- Mock canned reply no longer pretends to be real on-device AI (iOS + Android).

### ChatTier + honest demo mode
- **ChatTier** (tiny ≤2B / small ≤5.5B / full): shorter maxTokens + tighter prompt for small models
  (iOS GenerationOptions + Android LlamaEngine override).
- **Demo-mode banner** when the build has no native llama (mock engine) — no more fake “on-device” chat.
- Desktop empty-state suggestions aligned with mobile offline starters; Thinking · Ns on desktop too.

### Chat feels alive during prefill + sharper small-model prompt
- **“Thinking · Ns”** on the typing bubble (iOS + Android) so multi-second prefill isn’t a frozen UI.
- **System prompt** rewritten for 1–4B: lead with the answer, short bullets, no inventing facts/URLs/tool
  results, language-mirror + Agent redirect kept (twins in sync).
- **Android:** failed generation shows **Retry** (restores last prompt into the composer).

### Day-one usability (empty chat is no longer a blank stare)
- **Starter chips** on empty chat (iOS + Android): Summarize, Rewrite, Translate, Brainstorm,
  Explain simply, Quick math, Draft email, Packing list — prompts tuned for 1–4B offline models.
  Paste-ready chips fill the composer; complete prompts send in one tap.
- **Auto-open first chat** after onboarding when there is no history (skip empty Chats list).
- **Download ETA** (~N min left) from recent throughput on the wait playground.

### Download wait is no longer a dead screen
- **Catch-the-tokens mini-game + rotating tips** while the first model downloads (iOS, Android,
  desktop wizard). Sticky progress stays visible; multi-GB installs used to strand users on a
  percentage ring only.
- **Desktop:** setup wizard can continue (voice step) while the model keeps downloading in the
  background — no more disabled “Next” trap.

### Paged MoE — frontier-class agent quality on 16 GB machines
- **New catalog flagship: Qwen3.6 35B MoE** (`qwen36-35b-a3b`, UD-IQ3_XXS, 13.2 GB, sha256-pinned,
  all platforms + shared manifest). Only ~3B of 35B params run per token, so with mmap the OS page
  cache streams the experts from disk — measured 17.3 tok/s on a 16 GB M4 (CPU-only, 4–6 GB
  resident, zero swap). Directly attacks the "agent quality is model-bound" ceiling.
- **`MoEShape` (Swift):** detects the `…-35B-A3B` naming convention and estimates the paged
  RESIDENT set — open-catalog search & fitness no longer tell a 16 GB Mac that a runnable
  13 GB MoE "needs 20 GB". Filters gate MoE by ACTIVE params (size class per token) while
  download caps stay honest on total size.
- **GPU offload is now a policy, not a constant:** Swift `GpuOffloadPolicy` (twin of Android's
  `GpuOffloadPlanner`) keeps Metal offload when weights fit the app budget and goes CPU-only
  + mmap when they don't (wiring an over-budget file thrashes the Metal working set); desktop
  `gpuOffloadFits` does the same before trying GPU.
- Agent-screen upgrade copy is MoE-honest (13 GB download, SSD-streamed) — never the generic
  "slightly slower replies". `check_catalog_parity.py` fixed to parse hyphenated quant ids.

### Russian-first: UI localization + honest model-language info
- **Localized UI (macOS + iOS)**: 280-key string catalog (`scripts/translations.tsv` →
  `build_xcstrings.py` → `Localizable.xcstrings`, wired into both app targets) — Russian first,
  then ko/ja/zh-Hans filled. Known gap: long Settings captions built from concatenated
  literals are verbatim strings (SwiftUI skips localization) — needs a source-side pass.
- **Every catalog model states its languages** (`languages` field, all platforms + manifest,
  decode-safe for older persisted entries) — shown in the model profile, localized. Honest
  about Russian: the Llama 3.2 tier says "no Russian" out loud (a 1B answered a Russian user
  in English — the info was missing where the choice is made).
- **Chat prompt mirrors the user's language** on all three platforms ("Always reply in the
  same language the user writes in") — small models default to English otherwise.

### Autopilot — run a goal without babysitting it (macOS)
- **"Allow all steps for this goal"** on the per-step approval dialog: one grant covers the
  rest of the run; the broker resets at the next goal, so it never leaks.
- **Settings → Agent → Autopilot**: goals start pre-approved from step 1 (for runs you can't
  sit in front of). What it never skips: the SafetyBlocklist (refuses before approval is even
  consulted), standing consent tiers, the audit ledger, and undo. Off by default.
- New `scripts/build_mac_dmg.sh` — local-test DMG in one command (build → sign consistently →
  package); fixes the hardened-runtime/adhoc Team-ID launch crash.

## 0.2.0 — 2026-07-09

### Distribution
- **Version alignment:** desktop (`package.json`), Android (`0.2.0` / versionCode 2), Apple
  marketing version `0.2.0` / build 2.
- **Windows dual channel:** GitHub Releases keep Setup + Portable `.exe`; Microsoft Store path
  via AppX (`npm run electron:build:win:store`) — full owner guide
  [`docs/MICROSOFT_STORE.md`](docs/MICROSOFT_STORE.md).
- **macOS public product:** native **QuenderinMac** App Store only (free listing for branding) —
  [`docs/MAC_APP_STORE.md`](docs/MAC_APP_STORE.md). Electron mac remains lab-only; CI desktop
  release stays Windows + Linux only.
- Website `download.html` updated for Store policy + v0.2.x.

### Product-path engineering (desktop / core)
- Sampling profiles: shared JSON + CI parity; packaged Electron loads `shared/` with embedded
  fallback.
- Android PDF text extract (pure-Kotlin) + FlateDecode; desktop sampling + golden chores in CI.
- GUI reliability: `verify()` on type/key/menu (TS + Swift).
- Skill memory: record/recall **tool + input** sequences (`recordSteps` / `formatHint`).
- Chore breadth: `fs.organize` (batch by type, durable undo), `fs.collect` (multi-file read for
  summarize → `fs.write` reports).

### Notes for owners cutting the release
1. Tag `v0.2.0` → GitHub Actions publishes Win/Linux installers.
2. On Windows: fill Partner Center identity in `electron-builder.yaml` `appx.*`, then
   `npm run electron:build:win:store` and follow MICROSOFT_STORE.md.
3. On Mac: `docs/MAC_APP_STORE.md` for App Store Connect upload of QuenderinMac 0.2.0 (2).

## 0.1.0 — earlier

First public desktop preview (Windows/Linux installers), native mobile software-complete baseline.
