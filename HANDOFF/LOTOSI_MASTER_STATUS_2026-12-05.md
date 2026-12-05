# LOTOSI — Master Status and Acceptance Record

Date: 2026-12-05 (Asia/Ho_Chi_Minh)  
Repository: kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN  
Canonical branch: main only  
Minimum Android: API 30 (Android 11+)

## Verified baseline

HEAD before the current P5 Freeze Gate change: `fe4fc7a38ce53fad7029369f60a7ec4522bc70e1`.

Android CI run `47527894515` and Clean Source Guard run `47527894502` both completed SUCCESS on that exact baseline. Android CI included API 30+ verification, Kotlin compilation, Unit Tests, Debug APK build, signing verification and API 35 SQLite instrumentation.

The P5 Freeze Gate commit must pass the same applicable checks on its own HEAD before this added work is marked PASS.

## Phase disposition

| Phase | Implemented infrastructure | Remaining production gate |
|---|---|---|
| P0.2 | MainActivity/ViewModel/repository boundary, app-scoped backup/restore, shared canonical pool reader, duplicate writer controls | Continue source-level duplicate-writer audit as flows expand |
| P3.1 | Schema-bound semantic catalog codec and append-only repository | No approved production formulas/catalog |
| P3.2 | Deterministic snapshot/schema/catalog/calculator builder | No reviewed production calculators |
| P3.3 | Snapshot → Builder → validated Artifact → validated Reader | Connected; fail-closed without approved feature definitions |
| P4 / ALG-01 | No source-backed production predictor found | BLOCKED pending exact source archive/commit and provenance |
| P5 | Immutable Forecast Receipt plus persisted-snapshot Freeze Gate | No forecast generation without P4 |
| P6 | Exact-target TRUE-result evaluator, hypergeometric baseline and rolling descriptive OOS | Not promotion-certified; statistical acceptance gates remain |
| P7 | Neural checkpoint/receipt storage and read-only P9 audit | Production trainer remains disabled; no real resume or promotion |

## P5 Freeze Gate

The new `FreezeForecastReceiptUseCase`:
- reads the exact persisted snapshot and revalidates its ID/fingerprint;
- requires product, slot and cutoff equality;
- rejects source draws after cutoff or at/after the target draw;
- validates optional Feature Artifact lineage through the Validated Reader;
- only then creates, appends and reads back the immutable receipt.

Missing/corrupt snapshot, fingerprint/cutoff mismatch, future-data leakage or invalid feature lineage must reject before receipt persistence.

## P4 blocker

The supplied 2026-12-03 ZIP handoffs contain Markdown only, not the original predictor source or provenance. No formula, ensemble, ranking, candidate scoring or weights are inferred from screenshots or outputs.

## P7 blocker

AppContainer's neural executor deliberately returns `completed=false`. No production trainer adapter, model-specific checkpoint decoder/resume implementation, Champion promotion or training activation is present.

## Preservation rules

- One repository, one main branch; no side branches.
- Do not alter product catalog/schedules, source roster, quorum, canonical history, training data or production weights.
- Never invent predictor/feature/ranking formulas or model behavior.
- DRAFT/unapproved feature semantics and model actions fail closed.
- Forecast receipts must be frozen before target draw.
- Evaluation reads verified canonical actuals only and never rewrites actual history.
- Infrastructure PASS does not imply P4/P7 production readiness.

A phase is PASS only when its exact commit passes applicable Android 11+, Kotlin, unit, APK/signature, API 35 instrumentation and Source Guard checks.


## Latest validation and active P6 work

- P5 Forecast Freeze Gate commit `12c381c455eb48cd56b70dcdffcf22e11f0b6297`: Android CI run `47531599069` **SUCCESS**, including Android 11+ verification, Kotlin compile, Unit Tests, Debug APK, signature verification and SQLite integration on API 35. Source Guard run `47531599057` **SUCCESS**.
- P6 statistical OOS diagnostics have been added to the working change set after that P5 validation. The next commit must pass its own Android CI and Source Guard before P6 additions are accepted.
- P6 remains descriptive only. Paired Champion/Challenger testing, integrated family-wise correction across a registered challenger family, calibration and promotion gates remain incomplete.


## P6 statistical diagnostics change set

The rolling numeric OOS summary now derives one observation per target draw (mean candidate hits minus the exact hypergeometric expected hits per ticket) and reports deterministic circular Moving Block Bootstrap interval, Newey–West HAC DM-style score-vs-null statistic, Ljung–Box serial-correlation diagnostic and runs-test diagnostic. A Holm–Bonferroni family-adjustment utility is available for a predeclared set of p-values.

Fewer than 10 OOS draws produce `INSUFFICIENT_SAMPLE` with no confidence interval or inferential p-values. 3D products do not receive numeric hit-count diagnostics. Results remain `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`.

This change set is not yet CI-accepted. Paired Champion–Challenger DM comparison, wiring Holm correction into a multiple-Challenger family, calibration, immutable aggregate OOS-report journal and promotion gates remain outstanding.
