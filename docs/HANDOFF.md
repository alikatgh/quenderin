# Handoff — pick up here

_Last updated: 2026-09-05 (inference SLO pass: Android >n_batch prefill abort fixed, warmup-at-load both engines, `scripts/bench_inference.sh`)._  
_(Agent memory is machine-local — this file is the cross-machine source of truth.)_

## TL;DR — **not** “product ready” yet

Ship/CI checklists can be green while the **day-one product still feels unfinished**. Treat
“software complete” in older audits as **engine/compliance ready**, not **usable for real people**.

| Layer | Honest state |
|-------|----------------|
| **iOS** | Live on App Store; real llama when xcframework linked. Empty chat now has starters. Still small-model quality ceiling. |
| **Android** | Closed beta; real inference only when `jni/llama.cpp` present in the build. Same UX gaps as iOS historically. |
| **Desktop Electron** | Research prototype — **not** the product (`docs/PRODUCT.md`). |
| **CI / catalog** | Green; 13 models parity + live URLs. |
| **First-run wait** | DownloadWaitPlayground (tips + mini-game + ETA) — shipped 2026-08-04. |
| **First chat** | Starter chips + auto-open first chat — shipped. |
| **Prefill honesty** | “Thinking · Ns” typing bubble — shipped. |
| **Small-model prompt** | Lead-with-answer / no-invent system prompt twins — shipped. |
| **ChatTier** | tiny/small/full maxTokens + prompt suffix — shipped. |
| **Engine honesty** | Demo banner + Settings row; release fails without native llama — shipped. |
| **Prefill phase** | Loading prompt vs Writing labels — shipped. |
| **Photo attach** | Honest vision-not-yet refusal; pickers accept images — shipped (real vision still ⏳). |
| **Golden chat gate** | Structural CI on starters/tiers/vision copy — shipped (`npm run check:golden-chat`). |
| **Desktop general prompt** | Lead-with-answer / no-invent + maxTokens 512 — shipped (aligned with mobile). |
| **Localization pass** | Engine honesty, generation phase, attach/vision help, download-wait strings in iOS catalog + Android ru/ko/ja/zh — shipped 2026-08-04. |
| **Localized starters** | Empty-chat chips + prompts in ru/ko/ja/zh — shipped (not English-only on first run). |
| **Empty-reply / Continue cues** | Locale-aware via `ChatUserFacing` (ru/ko/ja/zh) — shipped. |
| **Android copy message** | Long-press Copy + Report menu — shipped (parity with iOS). |
| **Demo mock replies** | Starter-aware canned answers + demo footer (no more one wall for every prompt) — shipped. |
| **Android model router** | First-message Switch suggestion + Settings routing toggle — shipped (iOS parity). |
| **Android Agent handoff** | Computer-task short-circuit + Open in Agent chip — shipped (iOS parity). |
| **Android low-quality heads-up** | Empty-chat warning for Low quant — shipped (iOS parity). |
| **RU ActionIntent** | Computer-task detection for Russian phrasing — shipped both platforms. |
| **Android Agent auto-run** | Open in Agent starts the run (iOS parity) — shipped. |
| **Android Settings i18n** | Section titles + speed/model rows localized — shipped. |
| **Guided handoff locale** | Computer-task education reply in ru/ko/ja/zh — shipped. |
| **Android Agent empty i18n** | Title, examples, working rows, recents — shipped. |
| **Picker + router reason i18n** | Model picker shell + localized route reasons — shipped. |
| **Image refusal locale** | Vision-not-yet copy in ru/ko/ja/zh — shipped. |
| **New chat + halt locale** | History empty title + agent halt banners — shipped. |
| **History You: + DateCalc RU** | Preview prefix + Russian date triggers — shipped. |
| **iOS app target compiles (Xcode 16.2 / Swift 6)** | `UIDevice` @MainActor + @Sendable `onPreferenceChange` fixed; new CI job `mobile-ios-app` builds the app for the simulator — shipped 2026-09-05. |
| **Demo replies** | Canned picks match the last user turn only ("Hello" no longer gets the email draft) — both twins, 2026-09-05. |
| **Mock-UI QA harness** | `scripts/ios_sim_run.sh --mock` / Android twin `scripts/android_emu_run.sh --mock` (debug-only intent extra `quenderin.mock_ui`) (DEBUG env `QUENDERIN_MOCK_UI=1`) walks onboarding → chat → history → settings → agent on a simulator with no model. Chat, Settings, Agent screens visually verified 2026-09-05. |
| **One fit gate everywhere** | Agent briefing + speed dial (both twins) now follow the device selector (were total-RAM: "can run 14B" on 8 GB). Jump-to-latest arrow no longer shows on short chats; composer placeholder no longer truncates; hairline above the disclaimers. |
| **Storage-honest recommendation** | When only free disk demoted the pick, onboarding names the model space would unlock (both twins, 5 locales) — shipped 2026-09-05. |
| **Inference SLO pass** | `docs/INFERENCE_SLO.md` = the cloud-parity contract + measured Mac rows. Fixed: Android shared loop aborted the process on any >512-token prefill (`decodeChunked` + `clampToContext`, reproduced + pinned by smoke Part 3); both engines now warm the context at load (Gemma 3 4B first token 3.7 s → 0.14 s). `scripts/bench_inference.sh mac|android` re-measures. **S23 rows pending** (phone unplugged / 49 °C). **Main CI has been red since 2026-08-22** (JNI check vs upstream HEAD `llama_sampler_init_penalties` drift + npm audit) — owner said CI is not the priority; noted, not fixed — shipped 2026-09-05. |
| **Picker ↔ recommendation parity** | "Choose a model" now reads the selector's per-app-budget gate (was total RAM → crowned 14B after recommending 4B). Both twins + tests — shipped 2026-09-05. Verified on the iPhone 16 Pro simulator. |

### Highest-impact remaining product work (agent-doable)

1. **Real vision / photo understanding** — still ⏳ (mmproj / multimodal path). Large engine project.
2. **Live golden eval with real models** — structural gate exists; token-quality eval needs device/model.
3. **On-device pp vs tg bench after 0.2.1 variants** — `scripts/bench_inference.sh android` does it end-to-end (needs the phone attached and < 38 °C); prefill must be several× decode if i8mm loaded.
4. **Per-token UI coalescing** — both chats reparse Markdown + copy the list per token; batch to display frames (`docs/INFERENCE_SLO.md` gap 1).

Capability purpose strings (Settings) localized 2026-08-22 (ru/ko/ja/zh). CPU-variant backends ON (JNI threadpool via registry). iOS `load_mode` dual-API + F16 `n_ctx` recompute. See `docs/ASAP_IMPROVEMENTS.md`.

### Owner-only (still)

Facebook secrets/images · store console pastes · physical-device tok/s · signing/notarize desktop · Play production.

---

## What shipped recently (engineering)

| When | What |
|------|------|
| 2026-08-06 | UX: model picker + ModelRouter reason i18n |
| 2026-08-06 | Agent: Android empty-state + working rows i18n (ru/ko/ja/zh) |
| 2026-08-06 | Settings: Android section i18n + locale-aware guided handoff reply |
| 2026-08-06 | Agent: Android handoff auto-runs; iOS Continue/Today/Switch localization |
| 2026-08-06 | Chat: Android low-quality empty-state heads-up + RU ActionIntent patterns |
| 2026-08-05 | Chat: Android ActionIntent handoff (guided reply → Agent tab) |
| 2026-08-05 | Chat: DemoMockReplies + Android ModelRouter suggestion chip |
| 2026-08-05 | Chat: ChatUserFacing empty/continue locale packs + Android copy long-press |
| 2026-08-05 | Chat: localized first-run starters (ru/ko/ja/zh) |
| 2026-08-04 | i18n: engine/phase/wait strings + desktop general prompt parity |
| 2026-08-04 | CI: JNI `load_mode` dual-API + npm audit overrides |
| 2026-08-04 | UX: download wait playground (game + tips) iOS/Android/desktop |
| 2026-08-04 | UX: **ChatStarters** empty-state chips + download ETA |
| 2026-08-04 | Chat: Thinking·Ns, ChatTier, demo-mode honesty |
| 2026-08-04 | Android: **fail-closed release** without `jni/llama.cpp` |

---

## Key links

- App Store: https://apps.apple.com/app/id6789854363  
- Android beta: https://play.google.com/apps/testing/ai.quenderin.app  
- Product thesis: `docs/PRODUCT.md`  
- Failure ledger: `docs/KNOWN_FAILURE_MODES.md`  
- Site: https://quenderin.org  

---

## 14 December 2026 — 0.6.5 store status and progress (Quenderin bot notes)

### Progress

- macOS UI test fix merged: [#329](https://github.com/alikatgh/quenderin/pull/329), merge `508091ce` (current `main`), required checks green.
- Xcode Cloud built iOS and macOS 0.6.5 build 40 from `508091ce`; both submitted for App Store review 14 Dec 2026 11:44 UB.
- Android 0.6.5 (versionCode 10) unsigned bundle built by CI [run 49222938746](https://github.com/alikatgh/quenderin/actions/runs/49222938746) from `508091ce`, signed on Albert's Mac with the upload key (certificate `88:0A:CA…`), uploaded to Play closed testing (Alpha) release "10 (0.6.5)" and sent for review 14 Dec 2026 18:55 UB; Publishing overview then showed "Changes in review". Signed AAB SHA-256 `5321e6d0906898f1087503456aa5d77bddd0a878ac462ed4b396ae82d5afffbe`. The 0.6.4 (9) bundle was left not included; Production and testers untouched.
- CHANGELOG 0.6.5 entry proposed on branch `docs/changelog-065-20261214` (this PR).

### Store status (read-only check, 14 Dec 2026 23:29–23:31 UB)

- **iOS 0.6.5 (build 40):** `READY_FOR_SALE` / `READY_FOR_DISTRIBUTION`, review submission `COMPLETE` with item `APPROVED`; public listing shows 0.6.5 released 14 Dec 2026 22:44 UB.
- **macOS 0.6.5 (build 40):** `WAITING_FOR_REVIEW` (submission `WAITING_FOR_REVIEW`, item `READY_FOR_REVIEW`); App Store Connect still shows macOS 0.6.4 as READY_FOR_SALE (the current live Mac version).
- **Google Play:** not re-checked, because Play Console status needs a signed-in browser and the public Play page does not show closed-testing releases; last known state is "Changes in review" at 18:55 UB.

### Verified vs untested

- **Verified:** CI and Xcode Cloud builds, bundle identity (`ai.quenderin.app` 0.6.5, versionCode 10, targetSdk 36), fixed LFM2.5 link inside the bundle, upload-certificate signature, checksum match after copying, and the App Store Connect states above.
- **Untested:** 0.6.5 has not been run on a physical phone or Mac.

### What's left

- Track the macOS App Store review and the Play Alpha review and fix any rejection.
- Merge the changelog/notes PR only on Albert's yes.
- GitHub draft prerelease `android-beta-0.6.5-candidate-508091c` is still a draft (publishing it needs Albert's yes).
- France App Store availability is Albert's decision.
- The `CLOUDFLARE_API_TOKEN` repository secret is still unset because the GitHub token cannot write repository secrets (Albert must add it).
- The Mappster Play review submission is held for Albert's yes.

### Hard gates

- Merge, push to `main` or protected branches, deploy, store submission, delete, force-push, reset, spend, and external messages all need Albert's explicit yes.
- No secrets in git.


---

## 15 Dec 2026 end-of-day state (about 01:45 Asia/Ulaanbaatar, UTC+8)

This section is the current state for Albert's morning review. Earlier sections are kept for history. The 14 Dec section above still says PR #330 was not merged; it has since been merged (see below).

### Stores
- **iOS 0.6.5 (build 40):** live on the App Store (`READY_FOR_SALE`) since 22:44 UB on 14 Dec. Re-checked read-only via App Store Connect at 01:45 UB on 15 Dec: still `READY_FOR_SALE` / `READY_FOR_DISTRIBUTION`, iOS review submission `COMPLETE`.
- **macOS 0.6.5 (build 40):** was `WAITING_FOR_REVIEW` at the last check (23:50 UB, 14 Dec). Re-checked read-only via App Store Connect at 01:45 UB on 15 Dec: now `IN_REVIEW` (version state `IN_REVIEW`; review submission `548b43c8` `IN_REVIEW`). macOS 0.6.4 is still the live Mac version.
- **Android 0.6.5 (versionCode 10, AAB SHA-256 `5321e6d0906898f1087503456aa5d77bddd0a878ac462ed4b396ae82d5afffbe`):** submitted to Play closed testing (Alpha) and was "Changes in review" at 18:55 UB on 14 Dec. Not re-checked overnight (Play Console status needs a signed-in browser).

### Repository
- [PR #330](https://github.com/alikatgh/quenderin/pull/330) (CHANGELOG 0.6.5 + handover notes + regenerated docs) merged at 00:32 UB on 15 Dec (GitHub `mergedAt` 2026-12-14T16:32:29Z) as `6d691a90`, with all required checks green. The optional "Apple core (pinned Prism runtime)" check was cancelled because no macOS runner was available; it is not a code failure.
- The public docs site picks up the handover notes at the next site deploy. No site deploy has run.

### Waiting on Albert's yes or his own action
- Publishing the GitHub draft prerelease `android-beta-0.6.5-candidate-508091c`.
- France availability on the App Store.
- Adding the `CLOUDFLARE_API_TOKEN` repository secret himself (the GitHub token cannot write secrets).
- The held Mappster Play review submission.
- Any site deploy.

### Untested
- 0.6.5 has not been run on a physical phone or Mac.

### Coding rule (from 15 Dec 2026 00:52 UB)
- New Quenderin coding tasks use OpenCode `google-ai-plan/gemini-4-neon` first while it is available, with automatic fallback to agy `gemini-4-neon-high` (g42944418, then albert.chromium) if it errors or is out of quota.

### Hard gates (unchanged)
- Merge, push to `main` or protected branches, deploy, store submission, delete, force-push, reset, spend and external messages all need Albert's explicit yes. No secrets in git.

## 15 Dec 2026, ~19:15 UB — Antigravity notes (Albert 19:03 UB: update notes, merge and push sitting finished work)
- Notes PR #332 merged into main as 445f68256 earlier today. No other finished, tested work waiting for main.
