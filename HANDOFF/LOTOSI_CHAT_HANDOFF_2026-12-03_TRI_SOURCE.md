> **SUPERSEDED — HISTORICAL SNAPSHOT (2026-12-03).** Do not use this file as the current project state or current provider policy. Its third-provider reference to XoSo.xyz, its source-code inventory, and its CI status are outdated. The current authoritative handoff is [LOTOSI_HANDOFF_LATEST_2026-12-04.md](LOTOSI_HANDOFF_LATEST_2026-12-04.md); the current provider trio and all immutable rules are in [SOURCE_POLICY.md](../SOURCE_POLICY.md). Always fetch the latest `main` HEAD and Actions before work.

---

# LOTOSI — CURRENT CHAT HANDOFF
Date: 2026-12-03

## Immutable user rules
1. One canonical source tree and one accepted Master Baseline. Continue on `main`; no unnecessary branches, duplicate ZIP baselines or parallel source trees.
2. Three primary data sources: XSKT.com.vn, Minh Chính, XoSo.xyz.
3. At least two of three sources matching for the exact same product, draw identity, date/time and slot means `TRUE`; data is eligible for AI training after schema, provenance, SHA-256 and chronology validation. All three sources are not required.
4. Any other source is backup/reference only and cannot replace the 2-of-3 primary quorum.
5. No excluded legacy data, endpoints, adapters, provenance, tests, fixtures, or CI paths in the project.
6. Android API 30 (Android 11)+ only.
7. Do not change forecasting algorithms, AI weights or production pipeline outside the minimum approved work.

## Canonical repository
- https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN
- Private; default branch `main`.
- Continue from the latest HEAD; do not assume an earlier SHA is still current.
- The prior confirmation ZIP was audited and found unsuitable as a source baseline. It has been removed from the repository and must not be extracted or used by CI. A superseded duplicate handoff was also removed.
- The only accepted application source tree is now the clean Android project committed directly to `main`.

## Changes already committed
- Replaced the source policy with the definitive 3-source, 2-of-3 `TRUE` admission rule.
- Removed the old ZIP bootstrap and self-publishing behavior from Android CI.
- Reworked Source Guard to scan operational paths and reject the reference ZIP being wired into build steps.
- Added a clean Android Gradle project:
  - `settings.gradle.kts`
  - `build.gradle.kts`
  - `gradle.properties`
  - `app/build.gradle.kts`
  - `app/src/main/AndroidManifest.xml`
  - `MainActivity.kt`
- Added the primary source identity enum and source adapter contract.
- Added deterministic `TwoOfThreeVerifier` with these rules:
  - 2 matching sources => `TRUE`, training eligible.
  - 2 matching plus one dissent => `TRUE`, retain dissenting source for audit.
  - 1 available source => `PENDING`, not training eligible.
  - no matching pair => `CONFLICT`, not training eligible.
  - mismatched draw identity cannot form a quorum.
  - contradictory duplicate observations from one source are quarantined.
- Added seven unit tests (including all three possible matching-source pairs) and an Android instrumentation smoke test.
- Corrected the duplicate-source test expectation. The Android CI workflow was updated to cancel stale runs so only the latest mainline validation is retained.

## CI evidence and current state
- Clean Source Guard PASS on:
  - https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47153239685
  - https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47153274103
- Android workflow run for commit `97b4eb30b098985459abd4b1ddd3494784243819` was still in progress at the last check:
  https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47153239648
- Android workflow for the latest workflow/test corrections is pending/in progress; recheck the latest Actions page rather than relying on an older run:
  https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions
- Do not report compile, unit, instrumentation or APK as PASS until these workflow runs finish successfully.
- Latest source/policy guard PASS is confirmed; full Android test PASS is not yet confirmed.

## Source integration research
- XSKT.com.vn publishes RSS references for regional and provincial result feeds: https://xskt.com.vn/rss
- Minh Chính publishes region result pages with prize tables, e.g. https://www.minhchinh.com/ket-qua-xo-so-mien-bac.html
- XoSo.xyz homepage displays separate regional result tables: https://xoso.xyz/
- Only approved traditional result pages/feeds may be parsed. Sites may contain unrelated sections; adapters must isolate permitted paths and must not crawl or ingest unrelated product categories.
- Concrete endpoint routes, selectors/feed payloads, canonical product/draw schema and sample fixtures still need direct validation. Do not invent endpoint paths or mark adapters complete based only on search results.

## Next sequence
1. Recheck the active Android Actions runs and fix all compile/test/instrumentation failures on `main`.
2. Capture the same draw/date/region from each of the three primary sources and create sanitized parser fixtures.
3. Implement the three independent source adapters with parser versions, fetch timestamps, exact draw identity, SHA-256 evidence and robust failure handling.
4. Integrate adapters into the 2-of-3 verifier and prove positive, missing-source, disagreement, third-source dissent, wrong-date/region, partial-result and leading-zero cases.
5. Persist source evidence and verification receipts; only `TRUE` records may enter canonical history/Feature Store/training.
6. Add receipt lineage and no-future-leakage controls for training and backtest/OOS.
7. Produce APK/archive only after successful CI. Report real commit SHA, changed file counts and test logs.

## Reporting rules
- Always inspect actual repository HEAD and Actions logs before making claims.
- Report PASS only for completed successful jobs.
- Keep one canonical source tree on `main`; do not recreate the removed ZIP baseline.

## Confirmed product scope — 2026-12-03

The user confirmed LOTOSI's product category is **XỔ SỐ KIỂU MỸ**, not traditional provincial/regional lottery. Do not implement province/station-based draw identities.

Approved product schedule:
- Power 6/55 — Tuesday, Thursday, Saturday; 18:00–18:30.
- Max 3D Pro — Tuesday, Thursday, Saturday; 18:00–18:30.
- Mega 6/45 — Wednesday, Friday, Sunday; 18:00–18:30.
- Max 3D — Monday, Wednesday, Friday; 18:00–18:30.
- Lotto 5/35 — daily at 13:00 and 21:00 as separate sessions.

Implemented on canonical `main`:
- `LotteryProduct.kt`: five product definitions, weekday schedules and explicit draw slots.
- `LotteryProductScheduleTest.kt`: six schedule/catalog tests.
- `SOURCE_POLICY.md`: canonical product scope and draw identity rules.
- Draw identity remains product + source draw ID + actual draw timestamp/date + explicit slot; 18:00–18:30 is a window, not an exact timestamp.
- Primary-source adapters remain unimplemented pending validation of each site's actual product-specific page/feed and parser format. Do not scrape regional/provincial result tables as substitutes.

Latest main HEAD after this scope update: `17f8755f5f85c8c115ea7e354b43c4e24ecdce74`.
Android Build and Test run for the product catalog/test commit: https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47154967237 (in progress at handoff update).
Clean Source Guard for the latest documentation commit: https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47154975620 (in progress at handoff update).
