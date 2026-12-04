# LOTOSI — FULL PROJECT AUDIT ARCHIVE
**Date:** 2026-12-04 (Asia/Ho_Chi_Minh)

This archival report is paired with the latest operational handoff:
[HANDOFF/LOTOSI_HANDOFF_LATEST_2026-12-04.md](../../HANDOFF/LOTOSI_HANDOFF_LATEST_2026-12-04.md).

## Verified baseline before documentation commits
- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`, Private, default branch `main`.
- HEAD: `3cde0cb6601b566e47c905152d12e344a443289e`.
- Tree: 134 entries, 102 blob files; 39 Kotlin production, 25 Kotlin unit-test, 2 Kotlin instrumentation-test; 5 workflow files.
- Source Guard #47342079670: SUCCESS on HEAD.
- Android CI #47341879236: SUCCESS on `358fc3c66557a4b338e36d5a8ae4cc6ef0e3bb9f`; Kotlin compile, unit tests, Debug APK, SQLite instrumentation Android API 35 all passed. Later commit only repaired policy workflow/script, no app/Kotlin source changes.

## Executive assessment
Data verification, source provenance, canonical history, snapshot, checkpoint/receipt storage and P9 audit foundations exist. The app is buildable and testable. Production prediction engines and neural trainer are not complete: predictor runtime/model registry is not restored; neural executor remains a disabled stub; checkpoint payload is opaque bytes. Do not claim AI training or autonomous prediction is active.

## Canonical scope and immutable controls
- Five products: Power 6/55, Max 3D Pro, Mega 6/45, Max 3D, Lotto 5/35.
- Lotto 5/35 has separate 13:00 and 21:00 identities.
- Active primary sources: XSKT.com.vn, Minh Chính, Xổ Số Minh Ngọc (`xosominhngoc.net.vn`). XoSo.xyz is historical-only.
- Locked quorum: exactly two distinct matching active providers = `TRUE`; third source is optional and dissent is retained. Training Admission still validates schema, raw evidence, URL, parser version, SHA-256 and chronology.
- Android API 30+.
- No prohibited legacy lottery source in operational code/data/tests/workflows. No changes to prediction algorithms, weights, historical inputs or production pipeline without explicit authorization.

## Repository findings
Implemented: source adapter/discovery contracts, date/slot identity, 2-of-3 verifier and admission, immutable evidence, SQLite canonical history, dataset snapshots/fingerprint, checkpoint/receipt stores, P9 read-only audit, basic dashboard and supervisor/manager routing descriptors.
Incomplete: full supervisor/game-manager UI; production 6-number and 3D prediction engines; neural architecture/runtime/trainer; end-to-end live ingestion validation for every provider/product/slot. Existing CI validates code, tests and captured DOM contracts, not continuous live-provider availability.

## Historical algorithm inventory — archive only
Candidate algorithms found in historical archive, not active production on main:
- Six-number: logistic scoring, long-frequency, recent-20 frequency, adaptive blend, special-number frequency/gap, random-uniform baseline, exact hypergeometric baseline, shadow meta-learner.
- Three-digit: pooled occurrence ranking, special-prize frequency blend, positional digit feedback, Online Learner V3.2.
- P7 Neural Shadow and ABC descriptors.
Historical archive contains excluded-source traces and must never be extracted/merged wholesale. Recover only isolated source-independent algorithm modules after dependency review, golden parity tests and no-future-leakage checks.

## Statistical validation backlog
Implement as separate evaluation modules, not production prediction changes:
1. Exact hypergeometric distribution and correct joint/multivariate distributions for bonus/special-number products.
2. Welford online variance with Bessel correction (n−1).
3. Student-t confidence intervals with degrees of freedom.
4. Moving Block or Stationary Bootstrap, minimum 10,000 replicates.
5. Calibrated Chi-square Goodness-of-Fit under the correct draw null.
6. Runs test or Ljung–Box for temporal dependence.
7. Holm/Bonferroni and Benjamini–Hochberg multiple-testing correction.
8. Diebold–Mariano paired loss comparison with Newey–West HAC.

## D5 and engineering completion plan
- D5-01: single migration boundary for Prospective foreground and P8.
- D5-02: one canonical Prospective read/write repository.
- D5-03: semantic row validators for each Backtest/OOS schema.
- D5-04: common verified-receipt gate for Manual Adaptive Backtest and Pipeline Adaptive OOS.
- D5-05: immutable source-history fingerprint in Feature Store.
- ABC Replay remains shadow-only until durability, recovery, quarantine and caller tests pass.

## Prioritized phases
- G0 Governance: enable main branch protection/ruleset; require Android CI and Source Guard; prohibit force-push/deletion; supersede outdated 03/12 handoffs.
- G1 Live ingestion: raw HTTP capture from all three providers for all five products and six slots; preserve status, headers, final URL, retrieval time, parser version, SHA-256; test stale/missing/conflict/slot/leading-zero cases.
- G2 Restore six-number candidates in SHADOW with parity and leakage tests.
- G3 Restore 3D candidates in SHADOW with string-preserved three-digit tokens and isolated product models.
- G4 Complete D5 Feature Store/Prospective/Backtest-OOS.
- G5 Add independent statistical validation suite and null calibration.
- G6 Restore P7 Neural Shadow, model registry/runtime, checkpoint resume and manager UI.
- G7 Production Training/Promotion only after all gates pass and separate user approval.

## Explicit limitations
- `main.protected=false` at audit time. Branch protection has not been enabled.
- This audit and handoff are documentation-only. No app source, algorithm, weight, training data or production pipeline changed. No new tests were run for documentation-only commits.
- Android CI success is tied to the run/commit cited above, not a claim of new tests after documentation commits.
