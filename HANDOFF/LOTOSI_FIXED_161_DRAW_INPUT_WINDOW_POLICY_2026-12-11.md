# LOTOSI — Fixed 161-Draw Input Window Policy

**Effective:** 2026-12-22 (Asia/Ho_Chi_Minh)  
**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Working branch:** `work/d-ai-learning`  
**Platform:** Android 11 / API 30+  
**Scope:** LOTOSI products only. No Vietlott integration.

## 1. Authoritative input contract

Every product-specific training or prospective-forecast snapshot contains exactly the **161 most recent consecutive natural provider Draw IDs** available at its declared cutoff:

| Product | Model stream | Required snapshot |
|---|---|---:|
| POWER 6/55 | `AI_POWER` / product history | 161 draws |
| MEGA 6/45 | `AI_MEGA` / product history | 161 draws |
| LOTTO 5/35 | `AI_LOTTO` / `ALL_SESSIONS` | 161 draws total |
| MAX 3D | `AI_MAX3D` / product history | 161 draws |
| MAX 3D PRO | `AI_MAX3D_PRO` / product history | 161 draws |

Selection is by provider-issued natural Draw ID, not elapsed days or calendar coverage. The selected IDs must be consecutive, unique, valid and in ascending order. A 160-draw history, a missing ID, duplicate numeric ID, malformed ID or out-of-order sequence is rejected; the system must not silently shorten the window.

For LOTTO 5/35, the 161 records form one product-wide stream. Each row retains its actual `DAY_13` or `NIGHT_21` identity. Do not build 161 records per session or 322 records total. The exact target session remains attached to its forecast and evaluation receipt.

### 1B. Training coverage is draw-count based, not calendar-day based

There is no independent 365-calendar-day minimum for Training or Feature readiness. A calendar-day gate misrepresents products with different draw frequencies: LOTTO 5/35 produces two natural draw IDs per day, while the other product streams produce fewer IDs per week. Requiring 365 days therefore over-collects LOTTO history while potentially leaving lower-frequency products short of the required draw count.

The authoritative readiness measure is the number and continuity of verified natural Draw IDs:

- Every one of the five model streams requires exactly the latest 161 consecutive Canonical TRUE natural Draw IDs for its immutable Training/Feature input snapshot.
- LOTTO 5/35 counts DAY_13 and NIGHT_21 together in one `ALL_SESSIONS` sequence; 161 is the combined total, not 161 per session.
- The elapsed calendar span is an outcome of each product's actual draw schedule. It is not a separate admission threshold and must not be compared with a fixed 365-day value.
- A shorter history, a missing ID in the latest 161-ID window, an invalid ID or a duplicate natural ID blocks readiness. Do not pad, backfill by assumption, or report a shorter suffix as Training-ready.
- Canonical storage may continue accepting each individually verified draw while Training/Feature readiness is pending. The 161-ID gate does not stop incremental ingestion.

This rule replaces the former 365-calendar-day Training/Feature input coverage condition. **No universal 365-calendar-day coverage gate applies to Training, Feature readiness or OOS evaluation.** OOS readiness is determined by its own frozen-forecast, matured-target, predeclared evaluation-range and statistical-validation contracts; calendar span is descriptive metadata only and cannot independently block or unlock OOS. This clarification does not alter OOS scoring methodology, RAW retention (maximum 200), Canonical admission (2-of-4), source evidence validation, model formulas, architecture or weights.

## 1A. Canonical History retention is not capped at 161

The canonical database and GitHub Data Pool retain the full verified history available for each product. The 161-draw value is not a storage cap and must never be used to trim older canonical rows or their immutable evidence.

The canonical layer accepts only records that pass the exact-draw 2-of-4 verification and independent raw-evidence/provenance admission. Any two of the four approved active providers may form the matching quorum; the other providers are not mandatory. Dissenting or unusable responses remain attached to the reconciliation audit/evidence layer.

Each training or prospective-forecast snapshot is a separate immutable view containing exactly the latest 161 consecutive natural provider Draw IDs at its cutoff. When a newly verified draw advances the upper boundary, the next snapshot slides forward by natural Draw ID. The oldest draw leaves that snapshot only; it remains in Canonical History, backups and subsequent full-history Data Pool exports.

Unverified or conflicting observations do not become canonical rows and do not enter training snapshots. The 161-draw readiness requirement does not activate neural training, alter model weights or bypass feature, lineage, OOS or approval gates.

## 2. Feature lookbacks remain subordinate to the 161-draw snapshot

The snapshot is the maximum source-history boundary. Registered feature lookbacks operate only inside that snapshot and never fetch extra history:

- POWER / MEGA: 39, 78 and 117 prior-draw windows, with the target kept separate.
- LOTTO: 30, 60, 120 and 160 prior-draw windows, with the target kept separate. The 160-draw lookback plus one target fits the 161-draw snapshot.
- MAX 3D / MAX 3D PRO: all available strictly-prior history within the same 161-draw snapshot; prize-group scope remains separately registered.

A sequence tensor's requested `windowLength` is a model-input slice inside the validated snapshot. It is not permission to read additional history, and it is not an approved production hyperparameter by itself.

## 3. Enforced source-to-model path

1. `CreateDatasetSnapshotUseCase` reads the canonical product stream, applies the fixed Draw-ID selector and persists one immutable 161-draw snapshot.
2. `TrainingHistoryWindowPolicy.selectInputWindow` selects exactly 161 consecutive natural Draw IDs; `evaluate` rechecks the persisted snapshot and LOTTO scope.
3. `AuditCanonicalHistoryCoverageUseCase` independently computes the same selected window and its history fingerprint for readiness reporting.
4. `PrepareAutomaticFeatureDatasetsUseCase` uses the audit fingerprint and the shared snapshot creator; it cannot substitute a calendar-day window.
5. `BuildPersistFeatureDatasetUseCase` and `DeterministicFeatureDatasetBuilder` recheck the 161-draw policy before creating a feature artifact.
6. `AdmittedNeuralTrainingPipeline` rechecks the exact snapshot, product, target, evidence, scope and feature-artifact lineage before an executor can be called.
7. Training-data adapters (`ArimaTrainingSeriesBuilder`, `TabularTrainingExampleBuilder`, and `LotterySupervisedTrainingExampleBuilder`) must reject snapshots that do not pass the same 161-draw policy.
8. Forecast entry workflows use the same snapshot creator: six-number diagnostic, LOTTO 5/35 diagnostic and G3 candidate-bank session freeze. Their predictor engines receive the exact immutable snapshot; they must not fetch or append history independently.
9. OOS and feedback replay evaluate already-frozen forecast receipts against exact canonical actuals. They do not create a new training window or alter the frozen forecast input.

## 4. Integrity and leakage controls

- Canonical `TRUE` admission and the approved independent 2-of-4 evidence quorum remain mandatory; this policy does not lower or change either requirement.
- Snapshot product, pool, model stream, draw slot, payload, evidence references, cutoff, snapshot ID and history fingerprint must match.
- No source evidence retrieved after the declared cutoff may be admitted.
- Feature samples may use only strictly-prior draws; the target draw is a label, not a feature.
- LOTTO `DAY_13` and `NIGHT_21` stay in one chronological input stream while preserving session identity.
- The five product/model streams, weights, checkpoints and receipts remain isolated.

## 5. Validation status and limits

The code-level contract is covered by tests for all five products selecting 161 IDs, 160-draw rejection, missing-ID rejection, forward sliding of the window, and the pooled LOTTO session stream. Direct ARIMA, tabular and supervised-example adapters are also gated by the same policy.

The exact PR HEAD must pass Android API 30+, Kotlin compilation, unit tests, Android API 35 SQLite instrumentation, PR-only hardened Release checks, CodeQL and Clean Source Guard.

**Important:** CI fixtures prove code behavior; they do not prove that the physical device currently has 161 verified canonical records for each product. D1 still requires an actual device DB backup/export and per-product Draw-ID/evidence inventory. If a product has fewer than 161 eligible draws, feature preparation, training and prospective forecast must wait rather than pad, fabricate or silently reduce the input.

Production Neural Training, Resume and Promotion remain **DISABLED** until D1/D2/D4/D5 gates and separate approvals are complete. This policy does not authorize a production training run, algorithm/weight change, model promotion or merge to `main`.

## 6. Supersession

This fixed 161-draw contract supersedes the earlier 365-calendar-day policy document dated 2026-12-07 and all current code-path references that treat 365 days as the required model input. The older document is retained only as historical audit evidence.
