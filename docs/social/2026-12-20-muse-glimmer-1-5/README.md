# Muse Glimmer 1.5 (30B) social rollout — 20 December 2026

Publishing kit and record for the **20 December 2026** Quenderin 0.6.6 source + `quenderin.org` rollout adding Meta Superintelligence Labs' [Muse Glimmer 1.5](https://research.meta.ai/blog/muse-glimmer-1-5) (Apache 2.0, ~29.6B dense multimodal).

- **Canonical blog post:** `https://quenderin.org/blog-muse-glimmer-1-5-december-2026`
- **Catalog & discovery:** `https://quenderin.org/models` (`29` curated models + live `meta-models` discovery via `/api/model-releases`)
- **Changelog:** `https://quenderin.org/changelog#2026-12-20-v0-6-6`
- **Source repository:** `https://github.com/alikatgh/quenderin`

## Claims & release-status guardrails (strict)

Every post below preserves Quenderin's honesty rules:
- Explicitly separates **source & website integration (`0.6.6` in source)** from **public store availability** (App Store iOS `0.6.5` live / macOS `0.6.5` in review after `0.6.4` live; Google Play closed testing Alpha `0.6.5` in review; Windows/Linux GitHub Releases `v0.6.4`).
- Explicitly notes **`inferenceVerified: false`** (catalog parity, SHA-256 manifests, vision patch preimage/postimage digests, Worker tests, and host suites pass; full-weight 30B inference and physical-device runs have not been executed locally).
- Explicitly states hardware reality: **19.25 GB `Q4_K_M` download** (24 GB footprint floor / ~31.2 GB working memory; 32 GB Mac or 24 GB+ GPU class — not a phone model), plus **2.06 GB `mmproj` Q8_0** for still-image **Ask about an image** (32 GiB available-memory floor).
- Explicitly lists out-of-scope features: video input, ATEM tool calling, JSON grammar/agent actions, and DFlash-2 speculative decoding.

---

## Editorial artwork (ChatGPT continuing thread)

Reuse the persistent signed-in ChatGPT thread:
- **URL:** `https://chatgpt.com/c/6acc6673-0a78-83e8-9b0e-fa8c3c6b013a`
- **Chat title:** `Generate Header Image Prompt`
- **Continuity:** Same teal-and-copper braided elf, ordinary modern clothing, warm golden-hour cinematic realism, waterfall city background, zero text/logos/watermarks/performance claims. Preserve C2PA Content Credentials on upload (LinkedIn) and enable the AI-content label (Facebook).

### Prompt to paste into `Generate Header Image Prompt`

> Continue our Quenderin editorial series with the same teal-and-copper braided elf in ordinary modern clothes on a sunlit workshop terrace overlooking the waterfall city at golden hour. Keep the warm cinematic realism and no text, no logos, and no UI screenshots or performance claims.
>
> Scene for Meta's Muse Glimmer 1.5 (30B) coming to Quenderin: the elf sits beside two developers at a wooden workbench holding a compact luminous teal-and-copper crystalline prism device (representing the 30B local model running on a single desktop/laptop workstation), while a small warm optical glass lens rests beside it on the desk catching light from a printed photograph on the table (representing still-image vision). Keep the human scale realistic, warm, and focused on craft. Aspect ratio 3:2 (1536 × 1024).

### Alt text (for LinkedIn / X / Facebook accessibility)

> AI-generated editorial illustration: Quenderin's teal-and-copper braided elf sits with two developers in modern clothes at a sunlit workbench overlooking a waterfall city, inspecting a compact glowing teal-and-copper local-AI prism beside a small glass optical lens and a printed photograph.

---

## 1. Facebook Page (`https://www.facebook.com/quenderin`)

- **Profile:** `Albert - Main - CMax` (or Page admin session)
- **Settings:** Audience `Public`, **AI content label ON**, Boost OFF, post once (zero duplicates).
- **Attach:** Downloaded PNG from ChatGPT thread above.
- **First comment (immediately after posting):**
  `https://quenderin.org/blog-muse-glimmer-1-5-december-2026`

### Caption

> Muse Glimmer 1.5 (30B) is now wired into Quenderin's source and live on quenderin.org.
>
> Meta Superintelligence Labs just released Muse Glimmer 1.5 under Apache 2.0 — a ~29.6B dense multimodal model designed to run locally on a 32 GB Mac or 24 GB+ GPU.
>
> What landed in Quenderin 0.6.6 source today across Desktop, Apple (QuenderinKit), and Android (quenderin-core + JNI):
> • Text chat: pinned official ggml-org Q4_K_M weights (19.25 GB download, 24 GB footprint floor before overhead), formatted with Meta's official chat_template.jinja (Reasoning strength: 8) and our fail-closed to=user channel filter so private reasoning never leaks into chat.
> • Still-image vision ("Ask about an image"): reuses the exact same Q4_K_M file paired with the 2.06 GB Q8_0 vision projector behind a 32 GiB memory gate, with PROJECTOR_TYPE_MUSE_GLIMMER_1_5 backported from llama.cpp #35153.
> • Live discovery on quenderin.org: /api/model-releases now recognizes Meta's meta-models namespace so new open releases surface automatically.
>
> Honest boundaries: this is a source and website update (0.6.6 in source), not a published store release. Video input, ATEM tool calling, and DFlash-2 speculative decoding are not enabled. Catalog parity across all 29 models, SHA-256 manifests, patch digests, and host test suites pass; full-weight 30B inference (inferenceVerified: false) and physical-device tests remain separate. Current store listings stay separate until 0.6.6 builds pass review (App Store iOS 0.6.5 live, macOS 0.6.4 live / 0.6.5 in review, Android closed beta 0.6.5 in review, Desktop GitHub Releases v0.6.4).
>
> Full engineering note in the first comment.
>
> Artwork: AI-generated editorial illustration.

---

## 2. LinkedIn Company Page (`https://www.linkedin.com/company/quenderin/`, company `135196272`)

- **Settings:** Audience `Anyone`, preserve C2PA Content Credentials (`cr` badge), add Alt Text above, Boost OFF, post once.

### Copy

> Meta Superintelligence Labs' Muse Glimmer 1.5 (30B, Apache 2.0) is now integrated in Quenderin 0.6.6 source and live in the quenderin.org catalog.
>
> Integrating a brand-new multimodal release honestly requires checking both the text graph and the vision projector line by line:
>
> 1. Text chat (Desktop, Apple QuenderinKit, Android quenderin-core/JNI): LLM_ARCH_MUSE_GLIMMER is already compiled in our pinned Prism llama.cpp runtime (e8fd209c) with no breaking graph change for Q4_K_M weights. We pinned ggml-org/Muse-Glimmer-1.5-30B-GGUF at immutable revision 4d7120d7 (19.25 GB, 24 GB memory floor before overhead) and wired Meta's official chat_template.jinja (Reasoning strength: 8) plus fail-closed recipient channel filtering (to=user visible; to=self / to=commentary hidden).
> 2. Still-image vision ("Ask about an image"): Muse Glimmer 1.5 introduces a new projector type (muse-glimmer-1.5) with unswapped W/H position-embedding interpolation and split pt=2 temporal patch convolutions. We backported the still-image path from llama.cpp #35153 into our pinned vision patch and paired the Q4_K_M weights with mmproj-Muse-Glimmer-1.5-30B-Q8_0.gguf (2.06 GB) behind a 32 GiB available-memory floor.
> 3. Live discovery on quenderin.org: Added meta-models to our first-party Cloudflare Worker (/api/model-releases) so Meta's open releases surface automatically without changing trusted app defaults.
>
> Verification & store boundary:
> This is a source and website update (version 0.6.6 in source), not a new store rollout. Cross-platform parity across all 29 curated models, SHA-256 verification, vision patch preimage/postimage hashes, Worker tests, and unit suites passed; full-weight 30B inference (inferenceVerified: false) and physical-device runs have not been performed. Video input, ATEM tool calling, and DFlash-2 speculative decoding remain out of scope. Store builds remain at their current published/in-review versions (iOS 0.6.5 live, macOS 0.6.4 live / 0.6.5 in review, Android closed Alpha 0.6.5 in review, Desktop v0.6.4) until signed 0.6.6 builds clear CI and review.
>
> Engineering note: https://quenderin.org/blog-muse-glimmer-1-5-december-2026
>
> Artwork: AI-generated editorial illustration.

---

## 3. X / Twitter

### Single post (<= 280 chars)

> Meta's Apache 2.0 Muse Glimmer 1.5 (30B) is now in Quenderin 0.6.6 source + live on quenderin.org:
> • Pinned ggml-org Q4_K_M (19.25 GB) for local text chat across Desktop/Apple/Android
> • Still-image vision via #35153 projector backport
> Source update (inferenceVerified: false): https://quenderin.org/blog-muse-glimmer-1-5-december-2026

### Optional 3-post technical thread

**Post 1/3:**
> Meta Superintelligence Labs just dropped Muse Glimmer 1.5 (30B dense multimodal, Apache 2.0). We wired it into Quenderin 0.6.6 source across Desktop, Apple, Android, and quenderin.org — with both text chat and still-image vision. Here's what actually changed under the hood 🧵

**Post 2/3:**
> Text worked on day one because `LLM_ARCH_MUSE_GLIMMER` was already in our pinned llama.cpp runtime (e8fd209c). Vision needed real work: Glimmer 1.5 uses `PROJECTOR_TYPE_MUSE_GLIMMER_1_5` (unswapped W/H pos-emb resize + split `pt=2` conv2d slabs), so we backported the still-image path from llama.cpp #35153 and paired the Q4_K_M GGUF (19.25 GB) with `mmproj-Q8_0` (2.06 GB).

**Post 3/3:**
> Every client uses Meta's official `chat_template.jinja` (`Reasoning strength: 8.`) with a fail-closed `to=user` channel filter, and `quenderin.org/api/model-releases` now discovers `meta-models/*`. Honest note: source + website update only (`inferenceVerified: false`, store builds separate).
> https://quenderin.org/blog-muse-glimmer-1-5-december-2026

---

## 4. Reddit (`r/LocalLLaMA`)

### Title
> Added Meta's Muse Glimmer 1.5 (30B, Apache 2.0) to Quenderin (open-source local AI client) — text chat + still-image vision via llama.cpp #35153 backport

### Body
> We just wired Meta Superintelligence Labs' **Muse Glimmer 1.5 (30B dense multimodal, Apache 2.0)** into [Quenderin](https://quenderin.org) (open-source local inference client for Desktop, Apple, and Android) in our `0.6.6` source branch and updated the live catalog/discovery feed on `quenderin.org`.
>
> **Technical summary:**
> - **Pinned artifacts (`ggml-org/Muse-Glimmer-1.5-30B-GGUF`, rev `4d7120d7`):**
>   - Text: `Muse-Glimmer-1.5-30B-Q4_K_M.gguf` (19.25 GB, SHA-256 pinned, 24 GB footprint floor before 1.3× overhead → ~31.2 GB working memory, targeting 32 GB Macs / 24 GB+ GPUs).
>   - Still-image vision ("Ask about an image"): reuses the same Q4_K_M model + `mmproj-Muse-Glimmer-1.5-30B-Q8_0.gguf` (2.06 GB, SHA-256 pinned) behind a 32 GiB available-memory floor.
> - **Runtime audit:** `LLM_ARCH_MUSE_GLIMMER` (`src/models/muse-glimmer.cpp`) was already present in our pinned Prism `llama.cpp` (`e8fd209c`) with no breaking graph change for Q4_K_M text. However, the 1.5 projector changed to `PROJECTOR_TYPE_MUSE_GLIMMER_1_5` (`"muse-glimmer-1.5"`), switching to unswapped W/H position-embedding interpolation and splitting `v.patch_embd.weight` / `.weight.1` for `pt=2` Conv3d temporal merge. We backported the still-image path from `llama.cpp #35153` (`b4db4ebf88`) into our cryptographically pinned vision patch.
> - **Prompt & channel filtering:** Desktop (TS), Apple (Swift), Android (Kotlin + JNI), and `native/vision` (C++) format turns per Meta's official `chat_template.jinja` (`Reasoning strength: 8.`, valid recipients `self`, `commentary`, `user`) with a fail-closed final-channel filter so `to=self` reasoning never leaks into visible output.
> - **Not included yet:** Video frame input, ATEM tool calling, grammar-constrained agent loops, and DFlash-2 speculative decoding.
> - **Honest verification status:** Catalog parity (29 models), SHA-256 pins, patch preimage/postimage digests, Worker tests, and unit suites pass. Full-weight 30B inference (`inferenceVerified: false`) and physical-device benchmarks haven't been run yet; this is a source + website update, not a published App Store / Play Store rollout yet.
>
> Full write-up: https://quenderin.org/blog-muse-glimmer-1-5-december-2026
> Source: https://github.com/alikatgh/quenderin

---

## 5. Hacker News & GitHub Discussions / Release Notes

### Hacker News title + link
- **URL:** `https://quenderin.org/blog-muse-glimmer-1-5-december-2026`
- **Title:** `Integrating Meta's Muse Glimmer 1.5 (30B) in Quenderin: text chat and #35153 vision backport`

### GitHub Discussion / v0.6.6 Release Notes Draft

> ## Quenderin 0.6.6 — Muse Glimmer 1.5 (30B, Apache 2.0)
>
> Adds Meta Superintelligence Labs' [Muse Glimmer 1.5](https://research.meta.ai/blog/muse-glimmer-1-5) (~29.6B dense multimodal) across Desktop, Apple (`QuenderinKit`), Android (`quenderin-core` + JNI), and `quenderin.org`:
>
> - **Text chat (`muse-glimmer-1.5-30b`):** Pinned `ggml-org/Muse-Glimmer-1.5-30B-GGUF` (`Muse-Glimmer-1.5-30B-Q4_K_M.gguf`, 19.25 GB, rev `4d7120d7`, SHA-256 `46f1b945…6719a`), 24 GB footprint floor (~31.2 GB working memory), official `chat_template.jinja` (`Reasoning strength: 8.`), and fail-closed `to=user` output filtering across all three clients.
> - **Still-image vision (`Ask about an image`):** Pairs the same `Q4_K_M` GGUF with `mmproj-Muse-Glimmer-1.5-30B-Q8_0.gguf` (2.06 GB, SHA-256 `c4710bf6…e5eb48`) behind a 32 GiB available-memory gate, backporting `PROJECTOR_TYPE_MUSE_GLIMMER_1_5` from `llama.cpp #35153`.
> - **Live model discovery (`quenderin.org`):** Adds `meta-models` to the Cloudflare Worker `/api/model-releases` allowlist and brand marks.
> - **Out of scope:** Video input, ATEM tool calling, grammar-constrained agent actions, and DFlash-2 speculative decoding.
> - **Verification status:** Cross-platform catalog parity (29 models), pinned SHA-256 manifests, vision patch digests, and host unit suites pass. Full-weight 30B inference (`inferenceVerified: false`) and physical-device runs have not been executed.
>
> Read the full engineering note: https://quenderin.org/blog-muse-glimmer-1-5-december-2026
