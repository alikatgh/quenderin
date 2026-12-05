# Brief: Honghub (鸿鹄汇) × Quenderin, third-round video interview

Compiled 23 Nov 2026, UB time (UTC+8). Read-only. This is not legal advice. Tags: **[C]** confirmed from a source opened on 18 or 23 Nov · **[N]** news report · **[U]** unverified · **[ALBERT]** only Albert can supply.

## Status (do not overstate it)
- Quenderin is Honghub **project 173**. It passed initial screening on 6 Nov 2026 16:57 UB [C, Mail]. This is the third round, a video interview; Albert missed the 17 Nov slot [C, WeChat 17 Nov].
- **Not admitted. No grant, no investment, no agreement.**
- Applied as an individual, part-time, "open to discussing" Hangzhou [C, application 26 Oct]. Revenue and MRR were 0 at the time.
- An earlier application for WallMarkets was declined on 25 Sep 2026 [C, Mail].

## Who the backer is
- **Honghub 鸿鹄汇**: "Asia's first accelerator for one-person companies (OPC)". HQ is Hangzhou, Shangcheng District, 融信中心 13F, next to Hangzhou East station [C site; N]. Bangkok and Shenzhen are listed as "coming soon" [C].
- **Entity:** 鸿鹄汇（杭州）创业孵化器有限公司 [N: Hangzhou CPPCC site, 15 Apr 2026]. A company registration number was not found [U].
- **People** [C, honghub.com/en]: Johnny Zou 邹凌 (Founder; venture-capital background, publicly cited as 13+ years in Asian PE/VC), Daiwei Tang (Venture Captain), Annabelle Zhou (Communications), William Wang (Community Head). 王家豪 is quoted as a partner [N, Xinhua 24 Jun 2026]. Contact: contact@honghub.com, X @honghub_HQ.
- **Offer** [C, FAQ 23 Nov]: a **US$50,000 grant** (the homepage says "**up to** 50k"), co-working space for 1–5 people, mentors, events and network. "Admission carries **no investment obligations or equity requirements of any kind**." Homepage: "No equity dilution **during the funding round**." Founders keep full IP. Rolling admission. Living in Hangzhou is encouraged but not required. They can "withdraw resource support" if participation rules aren't met.
- **Scale** [N, Xinhua 24 Jun 2026]: 2,000+ applications and 51 projects admitted since Sep 2025 (AI productivity, animation, short drama, AI film). About 2.5% get in.
- **Who funds it** [N]: Shangcheng District pays for the space, fit-out and utilities. Honghub is described as a "policy vehicle". The district has set up a **RMB 1 billion OPC fund**, RMB 100 million a year in OPC support, "Super Individual" awards up to RMB 200k, and personal guaranteed loans up to RMB 500k. The CPPCC article (Apr 2026) says Honghub "does not require valuation lock-in or priority investment rights" (不强制要求提前估值锁定与优先投资权).
- **Policy tailwind** [C, Hangzhou gov gazette]: 杭政办函〔2026〕30号 "AI+OPC" measures take effect **22 Dec 2026**: free compute vouchers, "拨转投" (grant-to-investment) up to RMB 1M per project, and OPC community support. They apply to **legally registered** OPCs, so a China entity may be needed to use the city benefits [inference].
- **Portfolio examples** [N]: 李雲帆's "作文说" (AI essay grading, 15k users in 4 months). Admitted founders included 4 foreign nationals (Hangzhou Daily, Dec 2025).

## Red flags and open points (ask about them, don't accuse)
1. "No equity" is public wording **scoped to the grant stage**. The FAQ also says "initial investment", "portfolio", "returns". The written agreement is the only thing that counts [U].
2. Willingness to share decides how "resources, **returns** and decision-making influence" are distributed. That is undefined.
3. Support can be withdrawn under **unpublished** participation rules. Clawback of paid money is unknown.
4. Who actually pays the US$50k (Honghub, the district, or the fund), in what currency, on what schedule, and whether it is "up to" or a fixed amount: all unknown.
5. investors.honghub.com has a mismatched TLS certificate (18 Nov). Don't treat it as an official document room.
6. A US$20–30M BVI fund was mentioned in earlier notes but never confirmed [U].

## Export controls, sanctions, data: what matters for Albert
(Not legal advice. Get a lawyer before signing anything.)
- **Russian citizen, receiving money from a Chinese entity, living in Mongolia.** The practical risk is **payment rails**: CNY or USD wires to or from Russian nationals face bank compliance holds. Ask how they have paid foreign founders before (bank, currency, KYC documents) [U].
- **Visa / work in China:** nothing is published. Going on-site would need a lawful visa or work route. They have admitted foreign founders, but that is not a rule we can rely on.
- **US export controls:** Quenderin is MIT-licensed open source and is already public. Publicly available software is generally outside the EAR. The app uses open-weight models (llama.cpp/GGUF) and Albert trains no frontier model, so there is low exposure. Do **not** take on Chinese government-linked work involving controlled US hardware or compute.
- **China AI rules:** if Quenderin is distributed or marketed to the Chinese public as a generative-AI service, China's generative-AI filing (备案) and AI-content labelling rules (since 1 Sep 2025) may apply. A purely on-device app with no hosted service is a stronger position, but confirm it. The optional DeepSeek connection means users' text goes to DeepSeek under their own key.
- **Data:** the App Store privacy label says **"Data Not Collected"** [C], local chat needs no account, and conversations stay on the device. That is a selling point: no user data crosses borders. Do not agree to share user data or telemetry, or to move source control to China, without review.
- **IP:** the FAQ says founders keep their IP [C]. Make sure the agreement doesn't assign or license the code, or add a non-compete.
- **Mongolia / university:** check whether a grant affects Albert's student visa status in UB [ALBERT].

## What we want from the call
1. Leave with a **written agreement or draft** and the next step and date.
2. Show a dependable product: a live notes-to-draft demo, offline.
3. Make the fit clear: a solo AI-native founder (exactly their OPC thesis) who ships fast. 0.4.0 → 0.6.2 shipped between 17 Oct and 13 Nov.
4. Agree on **remote participation first**, with a Hangzhou visit to be planned.

## Sources
honghub.com, honghub.com/en, honghub.com/en/faq, apply.honghub.com/questionnaire (fetched 23 Nov 10:05 UB, copies in src/) · hzzx.gov.cn 2026-04-15 · zj.xinhuanet.com 2026-06-24 · finance.sina.com.cn 2026-09-05 (Zou Ling at the Yabuli forum) · zfgb.hangzhou.gov.cn 杭政办函〔2026〕30号 · earlier research: /workspace/agy-sakhagpt-browse-audit/docs/funding/HONGHUB-TERMS-20261118.md and HONGHUB-INTERVIEW-PREP-20261118.md · Mac: ~/Documents/projects/pitches/docs/honghub-quenderin-answers.md (copy in src/).
