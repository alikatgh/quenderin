# Diligence addendum: Honghub / Quenderin (knowledgeWork helper, 23 Nov 2026, about 10:15 UB time, UTC+8)

Another agent wrote BRIEF / ONE-PAGER / TALKING-POINTS / CHECKLIST in the parent folder at the same time I was working. To avoid a lost-update race (LESSONS §13), this file **only adds** findings and doesn't overwrite theirs. Merge what's useful.

## A. Meeting evidence (where "this week" comes from)
- **Mac Calendar**, calendar "Рабочий": **Tue 24 Nov 2026, 09:00 UB**: "Honghub: watch 173 WeChat group for new booking QR, book a slot immediately". That's the only Honghub event this week. **No booked call time, platform or link exists** in any source.
- Mac Calendar also has **Mon 30 Nov 00:00: "Deadline: LIN·STARX"**. That's the other Chinese (OPC competition) item, a materials deadline and not a talk.
- **Google Calendar** (all 4 calendars, 23–29 Nov): no events. **Gmail adal.beracht.at + wallmarkets**: no investor, backer or China mail. wallmarkets only had Apple and Xcode Cloud mail about Quenderin.
- Tracker (`~/Documents/projects/pitches/data/pitches.sqlite3`, attempt `quenderin-honghub-followup-20261031`, updated 18 Nov 19:50 UB): status Interview. "Initial screening passed 6 Nov 2026. The 17 Nov third-round video slots were missed (booking closed 16 Nov 17:00)… slots reopen Tuesday 24 Nov 2026."
- Grok memo (Mac `pitches/GROK_MEMO.md`, 6 Nov): Albert reported a Honghub meeting on **Mon 9 Nov**. The outcome was never recorded (to-do `todo-honghub-monday-meeting-details` = Deferred). **[ALBERT]: did that call happen, and what was said?**

## B. Sanctions screening (done 23 Nov 2026, name match only, not legal clearance)
Downloaded the OFAC SDN list (`sdn.csv`, `alt.csv`) and the consolidated non-SDN list (`cons_prim.csv`, `cons_alt.csv`) from treasury.gov and searched them:
- "HONGHUB", "HONG HU HUI", "PRIMAVERA", "ZOU, LING": **no match**.
- Control check: "QIJI" **matched**. MiraclePlus 奇绩创坛 entities were added on **19 Oct 2026** under PAIPA with full blocking ([OFAC recent action](https://ofac.treasury.gov/recent-actions/20261019)). Keep MiraclePlus out. If Honghub ever routes money or co-investment through a MiraclePlus entity, stop.
- Not checked: the BIS Entity List and the UK, EU and UN lists. That needs the trade.gov CSL search, which requires a key. Recommend running it before signing.

## C. Founder background: Johnny Zou 邹凌
- Impact Week 2026 speaker bio: over 13 years in USD VC. **Co-head of 春华创投** (Primavera Capital's venture arm) in 2021. Early backer of 未知君 (Xbiome), 冰洲石, Vast, 珀乐互动 and Fansai. Launched Honghub on **11 Sep 2025**. https://programmes.impactweek.com/speaker/johnny-zou
- LinkedIn (public snippet): "Head of Primavera Venture Partners / Founder of Honghub". **Managing Director, Primavera Capital Group, since Jun 2013**, Hong Kong. https://linkedin.com/in/johnny-zou-2b5b0316
- So Honghub is very likely a feeder into **Primavera's** world. Primavera (春华资本, founded by Fred Hu) is a large HK/China PE and VC firm. Expect that "Soar"-stage follow-on money could come from Primavera-linked funds. **Ask directly** (TALKING-POINTS Q on follow-on terms).
- **Reputation note (opinion, one source):** Vermilion China (4 Aug 2026), "Beijing's Backdoor into American Strategic Industries", alleges that Primavera's LPs include Chinese state-linked funds (Beijing S&T Innovation Fund, CICC Capital), that Fred Hu served on the CPPCC, and that Primavera co-invests with CloudWalk (which is on the US Entity List). Primavera itself was **not** on the OFAC lists above. This matters mainly if Quenderin later wants US government users, some US investors, or US defence-adjacent customers. https://www.vermilionchina.com/p/beijings-backdoor-into-american-strategic
- Opening coverage: Hangzhou Net, 12 Sep 2025. US$50k, 1,000+ m², "does not require taking equity, locking a valuation or priority investment rights" (不要求提前占有股权、锁定估值或优先投资权利). https://hznews.hangzhou.com.cn/jingji/content/2025-09/12/content_9081592.htm
- Hangzhou CPPCC site, 19 Dec 2025: 1,200 m², 42 desks and 16 offices, 500+ applications, "十几个" (a dozen or so) admitted. Space is free from the district, and utilities are paid by 闸弄口街道. The district **plans quarterly funding to Honghub for key projects**. https://www.hzzx.gov.cn/cshz/content/2025-12/19/content_9146873.htm

## D. Product facts verified today (for the one-pager)
- iTunes lookup API (country=us / cn / mn): **v0.6.2, current version released 13 Nov 2026, first release 19 Jul 2026**. Languages: EN, JA, KO, RU, ZH. Ratings count: US 0, **CN 1**, MN 0. The app **resolves in the China storefront** (lookup returns resultCount 1 for cn). That's relevant to China's generative-AI filing question. Treat it as unverified whether that's a problem; ask a China adviser.
- GitHub API: alikatgh/quenderin is public, MIT, created 24 Jul 2025, **0 stars / 0 forks**, 25 open issues, last push 22 Nov 2026. Don't cite GitHub traction.
- quenderin.org/tell-me-more still says the store build is **0.6.0**, "checked on 9 November", and that "Version 0.6.1 … has not been sent to the App Store". The App Store shows **0.6.2**, so this page is out of date. Fixing it needs Albert's yes (production deploy).
- Apple emails (wallmarkets@gmail.com) show iOS reviews complete on 19 Oct, 1 Nov, 9 Nov and 13 Nov 2026, and macOS on 17 Oct, 20 Oct, 6 Nov and 9 Nov 2026. That supports a "shipping fast" claim.

## E. Points to check in the other agent's one-pager before it goes to Honghub
1. It states **"Russian citizen"**. `pitches/PROFILE.md` marks citizenship as **"Internal only — not disclosed in any submitted application."** Remove it from anything you send, unless Albert decides to disclose it (it may come up because of the visa question). Saying it on the call is Albert's call; don't put it in writing by default.
2. It states **"Journalism degree, NEFU Yakutsk"** and lists other apps. PROFILE.md (27 Oct) has Education = `UNKNOWN — needs Albert`. Confirm the source, or mark it [ALBERT].
3. The "Release pace" line includes **0.3.0 (12 Oct)**. Apple emails confirm 0.4.0 onwards via the version history. 0.3.0 wasn't re-checked.

## F. Deal-term options (to settle before the call; don't agree to anything on the call)
| Option | Meaning | Watch for |
|---|---|---|
| A. Grant only (public offer) | US$50k, 0% equity, keep IP | Written agreement, paying entity, clawback, eligible use, tax, whether it can be paid to an individual outside China |
| B. Grant + time-limited right of first refusal or pro-rata | They can join a later round | Cap at 12–18 months; no veto; no exclusivity |
| C. SAFE or convertible instead of a grant | Converts later | Valuation cap and discount; needs an entity first |
| D. Equity in a new HK or China entity | Standard investment | Where the IP sits, control, FX and ODI rules, effect on later non-China investors |
| E. In-kind only (desk, compute, introductions) | Lowest risk | A fallback if cash requires relocating or setting up a company now |

## G. What Albert must tell us (no duplicates of the other pack)
1. Confirm "the Chinese backer" = **Honghub**. If not: name, company, contact channel, date.
2. The booked slot after 24 Nov 09:00: date, time, platform, language, interviewers.
3. What happened at the reported **9 Nov** Honghub meeting, if it took place.
4. Whether citizenship and education may be written in materials.
5. Current App Store Connect figures and revenue; the 31 Oct paid-inquiries answer.
6. Your terms stance: grant only, or open to equity or a right of first refusal; hours a week; full-time date; Hangzhou days.
