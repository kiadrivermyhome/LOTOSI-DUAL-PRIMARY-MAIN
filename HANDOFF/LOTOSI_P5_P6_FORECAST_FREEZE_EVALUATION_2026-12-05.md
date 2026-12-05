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
