# LOTOSI — P6 Paired Champion–Challenger OOS Comparison

Date: 2026-12-05 (Asia/Ho_Chi_Minh)  
Repository: kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN  
Canonical branch: main only  
Status: implementation candidate; CI acceptance pending

## Objective

Compare a current Champion track against a predeclared family of Challenger tracks on the exact same OOS targets and ticket budget. This is an evaluation/diagnostic function only. It is not a production model selector, trainer or promotion workflow.

## Input and pairing contract

Each model track supplies:
- its frozen \`ForecastReceipt\` list;
- its corresponding content-addressed \`ForecastEvaluationReceipt\` list;
- a stable model-track ID.

The comparison request supplies one Champion, a non-empty predeclared Challenger family, the training freeze, OOS start/end, report evaluation time, evaluation version, bootstrap iteration count and deterministic seed.

Before scoring, each track must pass receipt digest validation and a one-to-one forecast/evaluation parent link. Receipt metadata must be internally stable by product, slot, predictor/version, model version and score policy. Forecast input cutoff must not exceed training freeze; target draws must lie inside the OOS window; forecasts must have been created before targets.

For each target, all model tracks must match exactly on:
1. product ID;
2. draw slot;
3. actual draw ID and instant;
4. pre-draw snapshot ID and history fingerprint;
5. input cutoff;
6. canonical actual payload and evidence SHA-256 references;
7. evaluation version;
8. ticket budget.

Different target sets, target identities, source actuals, snapshot lineages or budgets reject the entire report. No partial comparison is returned.

The comparator additionally re-derives each ticket's hit count, hit rate, exact match, matched values, false positives, missed values and special match from the frozen Forecast Receipt and Evaluation Receipt's actual payload. It re-computes the product-specific hypergeometric baseline. Any mismatch rejects the track. Actual identity/pool routing and active primary evidence-hash references are checked through the canonical history integrity validator.

## Paired scoring and statistics

For target draw \(t\), define a model's score as the mean main-number hit count across its fixed ticket budget. For Challenger \(c\):

\[
d_{c,t} = \overline{H}_{c,t} - \overline{H}_{Champion,t}
\]

Positive \(d\) favors the Challenger; negative \(d\) favors the Champion. The independent statistical observation is one target draw, not each ticket.

The report includes per-target scores, mean score by track, mean paired differential and:
- deterministic circular Moving Block Bootstrap 95% interval;
- Newey–West HAC DM-style statistic and asymptotic two-sided p-value on paired score differentials;
- Ljung–Box and runs-test diagnostics on the differential series;
- Holm–Bonferroni adjusted p-values across the computable predeclared Challenger family.

Fewer than 10 paired target draws yields \`INSUFFICIENT_SAMPLE\`; interval and inferential p-values are not emitted. The family-wise test count records only comparisons for which a p-value was computable.

## Limitations and non-promotion boundary

The HAC comparison is asymptotic and DM-style; it is not a complete small-sample exact test. The in-memory comparison report is not yet stored as a separate immutable aggregate/model-selection journal. This implementation does not calculate calibration, predeclared minimum meaningful effect, untouched confirmatory holdout, approval evidence or rollback pointer. Those remain required before promotion.

The comparison result is always \`DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED\`. It never writes Champion/Registry state, modifies forecast receipts or actual history, trains, resumes checkpoint, tunes weights or promotes a model.

## Focused tests

The new test suite covers:
- same target set and equal ticket budget with multiple Challengers;
- draw-level paired scoring and Holm family adjustment;
- missing target in one track;
- different input snapshot/fingerprint;
- mismatched actual payload/evidence;
- unequal ticket budgets;
- duplicate track IDs and Champion included as a Challenger.

## Acceptance

This document describes an implementation candidate prepared after the CI-accepted P6 diagnostics baseline. It is not accepted until the exact commit containing the implementation passes Android 11+ verification, Kotlin compile, all Unit Tests, Debug APK build, stable signing verification, SQLite instrumentation API 35 and Clean Source Guard on \`main\`.


---

## Dashboard execution wiring — 2026-12-07

Supersedes the earlier statement that the implementation candidate had no application execution caller. Commit `8811de90180e5a1de8d6d613e5f5c9188acd3ee9` now wires explicit user-selected Champion and predeclared Challenger track IDs from the Archive through Dashboard event/ViewModel/AppContainer to `RunStoredP6PairedOosComparisonUseCase`. Roles are not selected automatically. The runner reloads the persisted journals, fails closed on invalid/incomplete or incompatible tracks and calls the existing immutable compare-and-persist service. The resulting report is read back and remains descriptive-only / not promotion-certified.

CI acceptance on exact commit: Clean Source Guard #47758869523 SUCCESS; Android CI #47758869509 had API 30+, Kotlin compile, unit, APK/signature checks PASS, with API 35 SQLite instrumentation still in progress when this update was authored. Do not claim complete Android CI until that run concludes.


---

## Final Dashboard execution and CI acceptance — 2026-12-07

- Exact code commit: `8811de90180e5a1de8d6d613e5f5c9188acd3ee9`.
- Android CI #47758869509: **SUCCESS**; Clean Source Guard #47758869523: **SUCCESS**, both on that same SHA.
- Reports inspected independently: 491 unit + 23 API 35 instrumentation = 514/514 PASS; failures/errors/skips = 0.
- Artifact #16033143318; 3,339,777 bytes; 204 entries; CRC PASS; SHA-256 `a68dfaeaa9469e22f5e758b5804b8abbf8714fccb9647dd4489cc9efc69ccbf0`.
- APK: 8,414,512 bytes; SHA-256 `c00a00810625af3f03d9639b7e38c8fe18b1e4a0009c3946afb17c0e611116e2`; signing certificate check PASS.
- The runner is connected to the Archive UI with explicit Champion selection and a predeclared Challenger family. All selected tracks are reloaded and checked for complete canonical TRUE evaluations, common product/slot/policy/budget/evaluation version, exact targets and matching pre-draw snapshot/evidence.
- The output is an immutable report, always `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`; fewer than 10 paired targets remain `INSUFFICIENT_SAMPLE`. No model promotion is performed.
