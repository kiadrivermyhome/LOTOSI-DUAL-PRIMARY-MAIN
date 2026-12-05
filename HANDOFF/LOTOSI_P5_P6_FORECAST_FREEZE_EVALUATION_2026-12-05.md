# LOTOSI — P5 Forecast Freeze / P6 Evaluation Contract

**Date:** 2026-12-05  
**Canonical repository:** \`kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN\`  
**Branch:** \`main\` only  
**Status:** immutable receipt and exact-target evaluator infrastructure added; production forecast generation remains blocked until P4 supplies a source-backed predictor.

## P5 — Forecast Receipt

\`ForecastReceiptCodec\` stores and validates:
- run ID, product, slot, target local date and configured draw instant;
- optional target draw ID (filled only when known at pre-draw time);
- forecast creation time and input cutoff;
- dataset snapshot ID and history fingerprint;
- optional feature artifact/schema pair;
- predictor ID/version, model version and score-policy version;
- explicit ticket budget and the exact candidate/rank/score payloads supplied by an upstream predictor;
- immutable SHA-256 receipt digest.

Admission rejects invalid product/slot calendars, a future input cutoff, a forecast created at or after the target draw, mismatched feature-lineage pairs, invalid product-specific candidate payloads, duplicate candidates, non-finite scores, non-contiguous ranks and ticket-budget overflow.

\`FileForecastReceiptRepository\` is append-only, keyed by a SHA-256 derivative of the run ID, atomically committed and read-back verified. A run ID cannot be overwritten by different content.

**Boundary:** this module does not create candidates, rank candidates, compute scores or invoke a predictor. It only freezes supplied predictor output.

## P6 — Exact-next-draw Evaluation

\`EvaluateForecastAgainstCanonicalDrawUseCase\` scores only when the actual record:
1. has status \`TRUE\`;
2. passes canonical identity, payload and evidence-integrity validation;
3. matches the forecast product, draw slot and exact configured draw instant;
4. matches the frozen target draw ID when that ID was known at forecast time;
5. matches the forecast target date in \`Asia/Ho_Chi_Minh\`.

For number draws, it records main-number hits, misses and false positives; special/bonus matching is a separate nullable field. The main-number null baseline is the exact hypergeometric distribution:

\[
P(X=x)=\\frac{\\binom{r}{x}\\binom{N-r}{k-x}}{\\binom{N}{k}},
\\qquad E[X]=\\frac{rk}{N}.
\]

For three-digit products, it preserves three-character tokens and reports exact token intersections/misses/false positives independently by prize group. No token is parsed as an integer, so leading zeros remain significant.

\`ForecastEvaluationCodec\` produces a content-addressed evaluation receipt linked to the forecast receipt digest, actual draw identity, exact source evidence digests, evaluation version, ticket-level scores and applicable baseline. \`FileForecastEvaluationRepository\` is append-only, atomic and read-back verified.

A rolling OOS batch use case is also wired. It requires a single product/slot/model/predictor/policy track, identical exact ticket budget, all target instants inside a declared OOS window, input cutoffs no later than a model freeze, and exactly one canonical actual for every target. It resolves every actual and evaluates the full batch before appending the first evaluation receipt. Missing actuals, mixed model versions or mixed budgets reject the batch.

The resulting OOS summary is explicitly `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`. It reports average main hits, hit rate and mean hypergeometric expectation (or 3D prize-group token counts). It is not a statistical acceptance gate: confidence intervals, multiplicity correction, paired model testing, calibration and Champion/Challenger promotion remain unimplemented/blocked. It only supplies deterministic exact-target scoring, rolling descriptive aggregation and an analytical main-number null distribution.

## P4 and P7 dependency gates

- **P4 / ALG-01:** still BLOCKED. The supplied handoff ZIPs contain Markdown only; they do not contain an actual predictor source artifact or source provenance. No formula, weights or model behavior is reconstructed.
- **P7:** checkpoint/receipt storage and read-only P9 audit exist. The production neural executor remains deliberately disabled and returns \`completed=false\`. There is no production trainer adapter, model-specific checkpoint decoder/resume implementation or promotion workflow. No training, resume or model promotion is activated.

## Acceptance constraints

- Android API 30+ only.
- One source tree and \`main\` only.
- No invented ranking/selection formula, predictor, feature formula or training weights.
- Forecast receipts must be frozen before the target draw.
- Evaluations only consume verified canonical actual results and must never rewrite actual history.
- P5/P6 infrastructure PASS requires CI and instrumentation on the exact commit; production forecast/evaluation readiness requires the separate P4/P6 evidence gates above.
