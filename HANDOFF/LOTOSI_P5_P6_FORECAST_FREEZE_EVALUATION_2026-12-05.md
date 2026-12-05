# LOTOSI — P5 Forecast Freeze / P6 Evaluation Contract

Date: 2026-12-05  
Repository: kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN  
Canonical branch: main only  
Minimum Android: API 30+

## P5 — Forecast Receipt and Freeze Gate

`ForecastReceiptCodec` validates the target product/slot/calendar and freezes the candidate payloads, ranks, scores, ticket budget, target local date/draw instant, optional draw ID, predictor/model/score-policy versions, input snapshot/fingerprint, cutoff, optional Feature Artifact/schema pair and content digest.

`FreezeForecastReceiptUseCase` is now the only app-scoped production admission boundary for writing a forecast receipt:
1. Reads the exact snapshot ID from the persisted DatasetSnapshotStore.
2. Revalidates the snapshot's canonical content fingerprint and snapshot ID.
3. Requires exact product and draw-slot equality with the forecast track.
4. Requires the request cutoff to equal the stored snapshot cutoff exactly.
5. Rechecks that every source draw belongs to the same product/slot, is no later than the cutoff and is strictly before the target draw.
6. If a Feature Artifact is included, requires the Validated Reader and verifies artifact ID, source snapshot ID/fingerprint, product, pool, slot, cutoff and schema ID.
7. Creates the Forecast Receipt only after all gates pass, then appends and verifies immutable read-back. Replaying the same run ID/content is idempotent; conflicting content is rejected by the repository.

The use case is registered in AppContainer with the file-backed snapshot, receipt and validated feature repositories. It is fail-closed: missing snapshots, corrupt snapshots, mismatched cutoff/fingerprint, target/future draws, missing validated reader or mismatched feature lineage cannot produce a stored receipt.

**Boundary:** this does not generate candidates, rank numbers, calculate scores or invoke a predictor. It freezes upstream output only. Production forecasts remain blocked until P4 supplies a source-backed predictor and approved score/selection policy.

## P6 — Exact-next-draw Evaluation

`EvaluateForecastAgainstCanonicalDrawUseCase` scores only when the actual record:
1. has status `TRUE`;
2. passes canonical identity, payload and evidence-integrity validation;
3. matches the forecast product, draw slot and exact configured draw instant;
4. matches the frozen target draw ID when that ID was known at forecast time;
5. matches the forecast target date in `Asia/Ho_Chi_Minh`.

Number draws report main-number hits/misses/false positives separately from bonus/special. The main-number null baseline is the exact hypergeometric distribution. Three-digit products preserve three-character tokens and score by prize group, including leading zeros.

Evaluation receipts are content-addressed and linked to the forecast digest and actual source evidence. The repositories are append-only and read-back verified.

The rolling OOS batch evaluator requires one product/slot/model/predictor/policy track, identical exact ticket budget, cutoffs no later than the training freeze, all targets inside the declared OOS window and exactly one canonical actual for every target. It resolves all actuals before writing the first evaluation. Missing actuals, mixed versions or mixed budgets reject the batch.

OOS output is explicitly `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`. Confidence intervals, multiplicity correction, paired model testing, calibration and Champion/Challenger promotion remain unimplemented/blocked.

## P4 and P7 dependency gates

- **P4 / ALG-01:** BLOCKED. The supplied handoff ZIPs contain Markdown only; they do not contain the original predictor source or its provenance. No formula, weights, ranking or model behavior is reconstructed.
- **P7:** checkpoint/receipt storage and read-only P9 audit exist. The production neural executor remains deliberately disabled and returns `completed=false`. No production trainer adapter, model-specific checkpoint decoder/resume implementation or promotion workflow is connected. No training, resume or promotion is activated.

## Acceptance constraints

- Android API 30+ only.
- One source tree and `main` only.
- No invented ranking/selection formula, predictor, feature formula or training weights.
- A receipt is stored only after the snapshot and optional Feature Artifact pass the freeze gate.
- Evaluation consumes verified canonical actuals only and never rewrites actual history.
- This infrastructure is not a production forecast until P4 and statistical OOS approval gates are satisfied.


## P6 statistical OOS diagnostics — implementation update

The rolling numeric OOS summary now uses one observation per target draw:
`mean(ticket main hits for that draw) - hypergeometric expected hits per ticket`.
This prevents tickets within the same draw from being treated as independent temporal observations.

`P6OosStatisticalDiagnosticsCalculator` adds:
- deterministic circular Moving Block Bootstrap 95% interval (10,000 iterations by default; block length `ceil(sqrt(n))`);
- Newey–West HAC variance for a DM-style mean-score-vs-null diagnostic using a Bartlett kernel;
- Ljung–Box serial-autorrelation diagnostic;
- runs-test sign-sequence diagnostic;
- Holm–Bonferroni adjustment utility for a predeclared p-value family.

For fewer than 10 target draws, the calculator returns the mean baseline delta only and marks `INSUFFICIENT_SAMPLE`; no bootstrap interval or inferential p-values are emitted. Non-numeric 3D products do not receive numeric hit-count diagnostics.

These diagnostics are **DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED**. The aggregate diagnostics are returned in the rolling summary and can be recomputed from the persisted per-draw evaluation receipts; a separate immutable aggregate OOS-report journal is not yet implemented. The HAC test here compares one OOS score series with its hypergeometric null baseline; it is not a paired Champion-versus-Challenger Diebold–Mariano comparison. The Holm utility is not yet wired into a multi-Challenger comparison runner. No calibration, model promotion, predictor tuning or training is performed.


## P6 paired Champion–Challenger comparison — implementation candidate

\`P6PairedChampionChallengerComparisonUseCase\` consumes the content-addressed Forecast Receipts and Evaluation Receipts for one Champion track and a predeclared Challenger family. It does not call providers, retrain, tune, change weights, write a Champion record or promote a model.

Before a paired score is calculated, it requires:
- valid Forecast Receipt and Evaluation Receipt digests, exact parent receipt linkage and matching evaluation version;
- same product, slot, score policy and exact OOS target set (product + slot + draw ID + draw instant);
- same ticket budget for every paired target;
- same pre-draw input snapshot ID, history fingerprint and cutoff for each target;
- byte-for-byte equivalent actual payload and evidence-hash map across the paired model evaluations;
- evaluation time after the actual target and no later than the report evaluation time;
- canonical actual identity, product-pool routing, TRUE status contract and at least two approved primary evidence references;
- reproducible per-ticket hit counts, hit rates, false positives/missed hits, special-match flag and exact hypergeometric baseline recalculated from the frozen forecast/actual payload.

The paired unit is **one target draw**, not each ticket. For each target, the model score is average main-number hits per ticket; paired differential is \`Challenger - Champion\`. Positive values favor the Challenger.

For every predeclared Challenger in the request, the comparator reports draw-level paired scores and descriptive statistics, including deterministic Moving Block Bootstrap interval and Newey–West HAC DM-style comparison of paired score differentials. Holm–Bonferroni adjusts the computable p-values across the Challenger family supplied in that request. Under 10 paired target draws, inferential fields remain unavailable and the status is \`INSUFFICIENT_SAMPLE\`.

The result status remains \`DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED\`. This is not a Champion selection algorithm and does not authorize promotion. No immutable aggregate model-selection report journal is created yet; the current implementation candidate returns an in-memory report. Calibration, minimum meaningful effect thresholds, untouched confirmatory holdout, approval record and rollback pointer remain separate acceptance gates.

**Validation state:** implementation candidate and focused tests have been prepared after the last CI-accepted commit. They are not accepted until the next exact \`main\` commit passes Android CI and Source Guard.
