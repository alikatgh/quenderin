# Quenderin Engineering Progress & Next Steps — 2026-12-10

Snapshot of public engineering status on `alikatgh/quenderin` (branch off `main` at `73421e0f`).

## Release Status

- **Apple App Store (`0.6.4`):** Live on both iOS and macOS (published 2026-12-06).
- **Google Play Closed Testing – Alpha (`0.6.4`, versionCode `9`):** Approved and published (2026-12-10). Production access remains gated by Google Play's closed-testing requirement (12+ opted-in testers for 14 continuous days).
- **Android Speech Runtime Build (PR #300):** Merged to `main` (`73421e0f`). Includes `scripts/build_android_speech.sh`, CI wiring, Gradle fail-closed guard, unit tests, and documentation.
- **Website:** Live at `https://quenderin.org`.

## Open Pull Requests & Blockers

1. **PR #299 (`site/app-store-064-live-20261209`):** Updates website copy across 12 languages, changelog, and blog for the 0.6.4 App Store release. Ready for maintainer merge to publish GitHub Pages.
2. **PR #298 (`fix/mac-ui-test-saved-row-20261205`):** CI checks green (26/26). Held pending one Xcode Cloud macOS UI test run before merge.
3. **PR #295 (lockfile update):** **Do not merge** — introduces a high-severity `npm audit` vulnerability (`tar <=8.0.1`).
4. **PR #282:** Open draft.
5. **Dependabot PRs pending triage:** `#291` (clean), `#288`, `#286`, `#272`, `#271`, `#270`, `#262`, `#261`, `#258`, `#257`, `#256`, `#243`, `#241`. Each should be verified against required CI checks (`Test 20.x`, `Test 22.x` including `npm audit`, and `Model catalog parity`) before merging.
6. **Cloudflare Worker CI Deployment:** GitHub Actions deploy currently skips because the `CLOUDFLARE_API_TOKEN` repository Actions secret has not yet been configured (requires Workers Scripts Edit + Cloudflare Pages Edit permissions).

## Next Steps

- Merge PR #299 once approved to publish the 0.6.4 website, changelog, and blog updates.
- Configure `CLOUDFLARE_API_TOKEN` in GitHub Actions secrets to enable automated Worker/Pages deployments.
- Run Xcode Cloud macOS UI tests for PR #298 and merge if green.
- Triage and merge passing Dependabot PRs one by one; close or supersede PR #295.
- Complete the 14-day Google Play closed-testing period (12+ opted-in testers) and apply for Production access.
