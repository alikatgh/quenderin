# L557 — Naming user-chosen destinations

**Decision** — Keep the current product copy, privacy disclosures, and logs.
Names let users match a choice to the recipient, the account that may be
charged, or the service named in an error.

- **DeepSeek.** The website, privacy policy, and Apple and Android screens
  name DeepSeek: setup, navigation and entry rows, and in-chat headers and
  consent dialogs. Setup and the policy show `api.deepseek.com`, where the key
  check and cloud conversation go. Chat requests may incur charges on the user's
  DeepSeek account. On-screen authentication, rate-limit, and HTTP `402`
  quota/balance errors name DeepSeek so users know which account or service to
  check. The reviewed transports emit no provider-named logs.
  [Website](../../website/tell-me-more.html) · [Privacy policy](../legal/privacy-policy.md#optional-direct-deepseek-connection)
- **Hugging Face (`huggingface.co`).** Website catalog links and store copy
  identify the model source. Apple names the host in catalog search, links, and
  connection errors. Android names it in model-profile links. The privacy policy
  identifies who receives download requests and search terms. Users choose the
  model or search, and the name helps them find the matching model card and
  license. The desktop downloader also writes `HuggingFace` (no space) in its
  console output via `logger.log` when info logging is enabled. Info is the
  default outside `NODE_ENV=production`; production defaults to warn.
  [Privacy policy](../legal/privacy-policy.md#model-discovery-and-downloads) · [Downloader](../../src/services/llm.service.ts)
- **Google.** The Android beta guide, [download page](../../website/download.html),
  and [tell-me-more page](../../website/tell-me-more.html) name Google Groups and
  Google Play because testers open both and need the same Google account. For
  in-app reports, users choose to send an excerpt to the Quenderin developer.
  Google is not a destination the user picks; it is the fixed Apps Script
  hosting processor for that inbox. The Android confirmation still discloses
  that role before the user sends, and the privacy policy names the inbox and
  links Google's policy, so the user can give informed consent. That is
  different from naming passive website-hosting infrastructure. Report failures
  show a generic delivery status in the app.
  [Beta guide](../../website/blog-android-beta.html) · [Privacy policy](../legal/privacy-policy.md#ai-generated-content)

The separate Cloudflare naming review concerns website hosting and is not
part of this decision.
