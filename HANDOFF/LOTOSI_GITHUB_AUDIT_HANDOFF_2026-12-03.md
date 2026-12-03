# LOTOSI — CURRENT VERIFIED HANDOFF
Date: 2026-12-03

## 1. Immutable rules
- One canonical source tree; one accepted Master Baseline; continue on `main` and do not create unnecessary branches or duplicate ZIPs.
- Three primary sources only: XSKT.com.vn, Minh Chính, XoSo.xyz.
- At least 2/3 matching for the exact same product, draw ID, date/time and slot = `TRUE`; eligible for AI training after schema, provenance, SHA-256 and chronology validation. All three sources are not required.
- Other sources are backup/reference only and cannot replace the 2/3 quorum.
- No excluded legacy provider, data, endpoint, adapter or provenance in operational source, tests, fixtures, history, Feature Store, training, backtest/OOS or CI.
- Android API 30+ only.
- Preserve algorithms, AI weights and production pipeline unless a narrowly scoped user-approved change is required.

## 2. Repository
- `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`
- Private, default branch `main`.
- Latest known main commit at handoff: `80710944bf83f9602c5b7f38e5742b07b88d08b0`.
- The retained ZIP `LOTOSI_MAIN_UPLOAD_PACKAGE_2026-12-03.zip` remains reference-only. It has not been extracted, built from, patched or republished.

## 3. Work completed
### CI and source policy
- `SOURCE_POLICY.md`: updated to the fixed three-source policy and 2-of-3 admission threshold.
- `.github/workflows/main.yml`: old ZIP bootstrap/self-publishing behavior removed. Workflow now builds only the real Android project committed to canonical `main`.
- `.github/workflows/source-policy.yml`: scans operational paths and checks that workflows do not wire the reference ZIP into source/build operations.
- `README.md`: documents canonical-source and data-admission rules.
- Clean Source Guard passed on:
  - https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47153239685
  - https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47153274103

### Clean Android foundation added to main
- Gradle project: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `app/build.gradle.kts`.
- Android application manifest and minimal `MainActivity`.
- Minimum SDK 30, compile/target SDK 35, Java 17, Kotlin 2.0.21, Android Gradle Plugin 8.7.3.
- Domain verification model and `TwoOfThreeVerifier`.
- Fixed source enum for the three primary providers and an adapter contract. The three network adapters/parsers are NOT yet implemented.
- Unit tests cover:
  1. two matching sources => TRUE and training eligible;
  2. two matching plus one dissenting source => TRUE, preserve dissent;
  3. one available source => PENDING;
  4. two differing sources without a pair => CONFLICT;
  5. wrong draw identity cannot form quorum;
  6. conflicting duplicate observations from one provider are quarantined.
- Android 11 instrumentation smoke test added.

## 4. CI status — do not overstate
- Source Guard on latest source commit `80710944bf83f9602c5b7f38e5742b07b88d08b0`: PASS.
- Android workflow on commit `97b4eb30b098985459abd4b1ddd3494784243819`: was still in progress at last check; its first run began before the final unit-test assertion correction.
  https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47153239648
- Android workflow for corrected test commit `80710944bf83f9602c5b7f38e5742b07b88d08b0`: queued/pending at last check.
  https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47153274035
- Therefore compile, unit tests, instrumentation and APK build are NOT YET CONFIRMED PASS. Recheck Actions before reporting status.

## 5. Data-source research and adapter boundary
Public page inspection confirms:
- XSKT.com.vn documents RSS feeds for the three traditional regions and individual provinces: https://xskt.com.vn/rss
- Minh Chính publishes region result pages with prize tables, e.g. https://www.minhchinh.com/ket-qua-xo-so-mien-bac.html
- XoSo.xyz homepage displays separate traditional North/Central/South result tables: https://xoso.xyz/
- These sites may contain other unrelated content. Adapters must request and parse only the approved traditional result pages/feeds, never crawl or ingest unrelated product sections.
- Endpoint URLs, date-specific page routes, DOM selectors/RSS payloads and normalized schemas still require direct fixture capture and parser tests. Do not guess URLs/selectors or mark adapters integrated based only on search snippets.

## 6. Next steps
1. Recheck the Android Actions runs above and repair any compile/test/instrumentation failures on `main`.
2. Once Android baseline passes, capture representative allowed result pages/feeds from each of the three primary sources for the same draw date and region.
3. Implement source-specific parsers with fixtures and exact source provenance; filter unrelated sections at request and parse boundaries.
4. Implement fetch/retry/timeouts, parser version, retrieved-at timestamp, canonical draw identity and SHA-256 capture.
5. Connect three adapters to the verifier; enforce 2-of-3 before canonical history and AI training admission.
6. Test 2-of-3 positive, single-source pending, no-pair conflict, third-source dissent, duplicate-source conflict, missing source, wrong date/region/slot, malformed/partial results and leading-zero preservation.
7. Add persistence, receipt lineage, Feature Store, training and no-future-leakage backtest/OOS integration only after source data contract is accepted.
8. Produce an APK and an iPhone-downloadable source/handoff archive only after CI actually builds the artifact. Do not report a non-existent APK.

## 7. Acceptance/reporting
- Record commit SHA, exact changed-file list, Kotlin source/test counts, CI run URLs and actual conclusions.
- Only report PASS when the corresponding job/step has completed successfully.
- One canonical source tree. No unnecessary branches or parallel baselines.
