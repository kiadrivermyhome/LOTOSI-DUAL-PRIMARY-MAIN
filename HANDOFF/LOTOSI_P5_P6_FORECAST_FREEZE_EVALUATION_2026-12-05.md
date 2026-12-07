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

---

# P5 G2 SHADOW → FORECAST RECEIPT — FINAL CI ACCEPTANCE — 2026-12-07

- P5 adapter commit ancestry: `0220beb0a00c988916df06132419b35ef1b833dc`, missing-import fix and bounded-fixture test fix culminated in tested commit `cf6da3d59397e90430c6d135d815febb62fb19d8`.
- Android CI #47752110147: **SUCCESS** on exact commit `cf6da3d...`.
- Clean Source Guard #47752110158: **SUCCESS** on the same exact commit.
- Android 11+ gate, Kotlin compilation, unit tests, Debug APK, stable signing, KVM and Android API 35 SQLite instrumentation: all PASS.
- Independently inspected artifact #16029824169: **476 unit + 23 instrumentation = 499/499 PASS**; failures=0, errors=0, skipped=0.
- Test XML inventory: 68 unit suites + 1 instrumentation suite.
- ZIP size: **3,276,265 bytes**; 198 entries; CRC PASS.
- ZIP SHA-256: `e70ea3d0931dca616c1ef1ef007686ab3cc40bc6897f193219bf86eacf7a6e1a`, matching GitHub's artifact digest.
- Debug APK: **8,299,772 bytes**; SHA-256 `90def5df10327345400f19af63ad8588740a1b81244e5827e6cf9876653c95bb`.

P5 is **PASS as a SHADOW forecast-freeze path**. Five G2 hot/cold tickets are bound to an exact pre-draw snapshot/fingerprint and next scheduled target, then written to the existing immutable `forecast-receipts` store. Power 6/55 receipts intentionally predict six main numbers only; Jackpot 2 is null/unpredicted. Canonical actual validation remains strict and still requires the real Jackpot 2. This does not activate production routing.


---

# P6 MATURED FORECAST → CANONICAL TRUE EVALUATION RECONCILIATION — 2026-12-07

## Implemented P6 path

- New `EvaluateMaturedForecastReceiptsUseCase` scans the existing immutable Forecast Receipt journal.
- A receipt is evaluated only after its exact frozen target instant is earlier than the evaluation time.
- It queries the existing canonical pool history using exact pool, product, slot and target instant. Canonical history read rejects non-TRUE or evidence/identity-invalid records.
- It invokes the existing `EvaluateForecastAgainstCanonicalDrawUseCase`, then appends to the existing `forecast-evaluations` journal and verifies read-back.
- It does not create or mutate canonical draw history, reselect tickets, rewrite forecasts, add a second evaluation store, train, tune, or promote.
- Replays detect the same forecast + exact target + evaluation version; the append-only Evaluation repository also independently enforces semantic target uniqueness.
- Future forecasts are skipped; missing actuals remain pending; ambiguous actual rows, non-TRUE/integrity failures and corrupt Evaluation journals are surfaced without scoring.
- Version: `p6-canonical-true-v1`.

## Application trigger and visibility

The ViewModel invokes reconciliation on Archive refresh (including app startup and post-sync archive refresh), serializes concurrent execution, then refreshes the existing read-only Feedback Replay projection. The Archive screen displays the latest counts and marks the reconciliation healthy only when no invalid forecasts, duplicate run IDs, missing actuals, ambiguous actuals, canonical-history rejection or Evaluation-journal/write errors remain. Future targets are counted but are not treated as errors.

## Tests added

- Matured exact canonical TRUE forecast is evaluated and persisted.
- Replaying the same forecast/target/version does not create a second Evaluation.
- Missing canonical actual remains pending and writes nothing.
- Future target is skipped without reading history.
- PENDING/non-TRUE actual is rejected and never scored.

P6 evaluation reconciliation is implemented in this commit. Rolling OOS and paired Champion–Challenger still require sufficient matured evaluation samples and a genuinely distinct, predeclared challenger track. No model promotion is performed.


---

# P6 STORED DASHBOARD COMPARISON UPDATE — 2026-12-07

The exact main commit `8811de90180e5a1de8d6d613e5f5c9188acd3ee9` adds an explicit Archive action to select a Champion and a predeclared Challenger family from complete, persisted numeric forecast tracks. A domain runner reloads the immutable Forecast Receipt and shared Evaluation journals and verifies integrity/coverage, evaluation version, product/slot/policy/ticket budget and chronology before invoking the existing paired comparator. The existing comparator independently revalidates exact OOS targets, snapshot/fingerprint/cutoff, canonical TRUE payload/evidence, per-ticket scoring and hypergeometric baseline.

One immutable report is appended to the existing `p6-paired-champion-reports` journal and read back. Replays are idempotent; semantic conflicts fail closed. All reports remain `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`; fewer than ten paired draws remain `INSUFFICIENT_SAMPLE`. This does not choose a Champion automatically, change weights, train, resume checkpoints or promote a model.

On exact SHA `8811de9...`, Source Guard #47758869523 is SUCCESS. Android CI #47758869509: API 30+ gate, Kotlin compile, unit tests, Debug APK and stable signing checks PASS; API 35 SQLite instrumentation was IN PROGRESS when this note was prepared. See the latest handoff addendum for the final CI conclusion.


---

# FINAL P6 EXACT-COMMIT ACCEPTANCE — 2026-12-07

- Explicit Archive Champion/Challenger action and persisted-track execution are implemented in source commit `8811de90180e5a1de8d6d613e5f5c9188acd3ee9`.
- Android CI #47758869509: **SUCCESS** on that exact SHA; Clean Source Guard #47758869523: **SUCCESS** on the same SHA.
- Independently verified reports: **491/491 unit + 23/23 Android API 35 instrumentation = 514/514 PASS**, zero failures/errors/skips.
- Artifact #16033143318: 3,339,777 bytes, 204 entries, CRC PASS, SHA-256 `a68dfaeaa9469e22f5e758b5804b8abbf8714fccb9647dd4489cc9efc69ccbf0`, matching GitHub digest.
- Debug APK 8,414,512 bytes; SHA-256 `c00a00810625af3f03d9639b7e38c8fe18b1e4a0009c3946afb17c0e611116e2`; stable signing verification PASS.
- Acceptance is SHADOW / descriptive only. No training, resume, tuning, automatic Champion selection or promotion.
