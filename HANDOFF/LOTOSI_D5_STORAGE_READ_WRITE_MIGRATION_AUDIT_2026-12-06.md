# LOTOSI — D5 Storage, Read/Write and Migration Audit

**Date:** 2026-12-06 (Asia/Ho_Chi_Minh)  
**Code baseline audited:** `fbc80627d9a9a2f49730b2d000053f390f9a1406`  
**Canonical repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Branch:** `main` only  
**Scope:** repository-level work only; no physical-device backup was available during this audit.

## 1. Executive disposition

The repository has typed, content-addressed storage boundaries for canonical evidence, snapshots, Feature Store artifacts, forecast receipts, evaluations, G3 Candidate Banks, G3 OOS reports, P6 paired reports and neural checkpoint/training-receipt files.

The audit distinguishes three states:

- **Implemented storage/codec:** a typed repository and content/integrity validation exist.
- **Registered but not invoked by the dashboard:** AppContainer exposes the use case, but no user action currently creates those records.
- **Runtime disabled / data unknown:** no production trainer is connected, and Android-private file counts cannot be inferred from the Git repository.

No migration of actual device data was attempted. The user's app-private backup is not part of the CI artifact, and the on-device counts remain **UNKNOWN**, not zero.

## 2. Canonical data paths

All file-backed paths below are rooted at Android `context.filesDir`. The exact names are taken from `AppContainer.kt`.

| Logical data | App-private path / store | Write or processing entry point | Read / integrity boundary | Current disposition |
|---|---|---|---|---|
| Immutable raw source evidence | `immutable-source-evidence/` — `FileImmutableEvidenceRepository` | Manual Refresh source-admission flow | Evidence SHA-256 and canonical history integrity validation | Active ingestion boundary |
| Canonical draw history | SQLite database — `SqliteCanonicalDrawHistoryRepository` | Manual Refresh after 2-of-3 + schema/admission | Canonical identity, product/pool/slot, source evidence and SQLite integrity | Active canonical writer |
| Dataset snapshots | `dataset-snapshots/` — `FileDatasetSnapshotRepository` | `CreateDatasetSnapshotUseCase` | `DatasetSnapshotCodec`, source evidence re-verification, snapshot ID and ordered history fingerprint | Registered; no Dashboard create action |
| Semantic feature catalog | `feature-catalog/` — `FileFeatureSemanticCatalogRepository` | Semantic catalog append | Schema-bound `FeatureSemanticCatalogCodec`, catalog digest, approval evidence | DRAFT/review storage; no approved production formulas |
| Feature Store | `feature-store/` — `FileFeatureArtifactRepository` | `CreateValidatedFeatureArtifactUseCase` via `BuildPersistFeatureDatasetUseCase` | Typed `FeatureDataset` payload, snapshot/schema/product/pool/slot/fingerprint and validated-reader read-back | Implemented, fail-closed pending approved catalog/calculators |
| Numeric Forecast receipts | `forecast-receipts/` — `FileForecastReceiptRepository` | `FreezeForecastReceiptUseCase` | `ForecastReceiptCodec`; immutable candidate ranks, cutoff, snapshot and policy | Registered; no approved production predictor caller |
| Shared Evaluation journal | `forecast-evaluations/` — `FileForecastEvaluationRepository` | Numeric evaluator and G3 Top-10 evaluator append to the same store | `ForecastEvaluationCodec`; exact actual identity, result payload, evidence digests and evaluation version | One authoritative per-target outcome journal |
| G3 Top-10 Forecast receipts | `g3-top10-forecast-receipts/` — `FileThreeDigitTopTenForecastRepository` | `FreezeThreeDigitTopTenForecastUseCase` | `ThreeDigitTopTenForecastReceiptCodec`; complete 000–999 ranking and pre-draw lineage | Registered; Dashboard freeze action still missing |
| G3 Candidate Bank manifests | `g3-candidate-banks/` — `FileThreeDigitCandidateBankRepository` | `CreateThreeDigitCandidateBankUseCase` | `ThreeDigitCandidateBankCodec`; product/scope/method family and predeclared target set | Registered; Dashboard declaration action still missing |
| G3 aggregate OOS reports | `g3-candidate-oos-reports/` — `FileThreeDigitCandidateBankOosReportRepository` | Stored G3 runner → compare-and-persist use case | Report digest, per-target snapshot/evaluation/evidence links, exact baseline and diagnostics | OOS UI caller exists; real execution waits for valid device receipts |
| P6 paired aggregate reports | `p6-paired-champion-reports/` — `FileP6PairedChampionChallengerReportRepository` | `CompareAndPersistP6PairedChampionChallengerUseCase` | Content-addressed report codec, target lineage, paired scores, Welford/Student-t and HAC/MBB fields | Repository/wrapper implemented; no Dashboard comparison caller |
| Neural checkpoints | `neural-checkpoints/` — `FileNeuralCheckpointRepository` | Only an admitted production trainer could create checkpoints | Checkpoint codec and immutable file repository | Storage only; payload has no model decoder/resume runtime |
| Training receipts | `training-receipts/` — `FileTrainingReceiptRepository` | Only a completed production training pipeline could append | Receipt codec and P9 read-only audit | Storage only; production trainer is disabled |

## 3. Caller graph and duplicate-writer ruling

### Feature Store

`CreateSnapshotAndBuildFeatureDatasetUseCase` orchestrates:

`CreateDatasetSnapshotUseCase → DeterministicFeatureDatasetBuilder → CreateValidatedFeatureArtifactUseCase → ReadValidatedFeatureDatasetUseCase`.

The builder requires a schema-matched semantic catalog with every definition marked APPROVED and one injected calculator for every formula ID/version. It uses only the supplied immutable snapshot and strict pre-target field-specific lookbacks. Build output is run twice before persistence; differing dataset IDs or skipped-target results reject the operation.

The untyped legacy `CreateFeatureArtifactUseCase` remains a disabled compatibility path. `CreateValidatedFeatureArtifactUseCase` is the active typed writer. No duplicate active Feature Store writer was found in the audited call paths.

**Production boundary:** no production semantic formula/calculator set is approved. No frequency, density, heavy/light, gap or other feature formula was invented or registered by this audit.

### G3 Forecast / Evaluation / OOS

- Candidate Bank creation is registered in AppContainer but has no Dashboard event.
- G3 pre-draw forecast freeze is registered but has no Dashboard event.
- G3 exact-target evaluation is registered and appends to the shared `forecast-evaluations/` journal, but has no Dashboard event.
- The stored G3 OOS runner is now called from Archive only for a valid Bank with a complete, unambiguous Evaluation version. It reloads and validates the immutable journals before the report writer is called.
- Do not create a second G3 feedback/evaluation journal. The shared Evaluation receipt remains the authoritative outcome record; G3 aggregate OOS reports remain summary/comparison artifacts.

### P6 paired Champion–Challenger

The new comparison wrapper and report repository are registered in AppContainer. They remain passive until a validated Champion/Challenger request is supplied. The P6 aggregate report is distinct from the per-target Evaluation journal and may not write a Champion, alter weights, train, resume a checkpoint or promote a model.

### P7

P9 is an explicit read-only Dashboard action. The production neural executor remains a stub returning `completed=false`. There is no Dashboard action that runs the training pipeline, and no model-specific checkpoint decoder/resume runtime.

## 4. Backup and restore boundary

`LOTOSIBackupCoordinator.collectPersistentFiles()` recursively enumerates all readable files below `filesDir`, excludes only temporary `.tmp` files, checks that canonical paths remain inside the app data root and stores them under `app_files/<relative-path>`.

The backup also captures:
- a materialized SQLite snapshot of the canonical history database;
- sync checkpoint preferences;
- app version metadata;
- manifest file sizes and SHA-256 digests.

`LOTOSIBackupRestoreCoordinator`:
1. Copies the selected ZIP to a bounded temporary workspace.
2. Validates archive paths, manifest, per-file size/SHA-256 and the SQLite snapshot.
3. Refuses restore when the existing canonical store is non-empty.
4. Preflights file destinations and rejects different existing files rather than overwriting them.
5. Applies verified files/history with rollback of newly created destinations if restore fails.

This is a **restore-to-empty-store** contract, not an in-place schema migration. It intentionally protects existing user data.

## 5. Codec/version inventory and migration boundary

The audited codecs have independent format-version numbers; there is no single app-wide data schema version or central migration registry. Examples include:

- Dataset Snapshot codec: format v1.
- Feature Semantic Catalog codec: format v1.
- Feature Artifact codec: format v1.
- Numeric Forecast Receipt codec: format v1.
- Forecast Evaluation codec: current v2 with explicit legacy v1 decoding/preservation in its typed receipt.
- G3 Top-10 Forecast Receipt codec: format v2.
- G3 Candidate Bank codec: format v1.
- G3 Candidate OOS Report codec: format v1.
- P6 Paired Champion–Challenger Report codec: format v1.

**Required migration rule before any future format change:**

1. Preserve every original file and the source backup archive unchanged.
2. Add an explicit version-specific decoder for each supported prior format; never interpret an old version's fields using new semantics.
3. Decode into typed records in a separate staging directory; reject any corrupt, unknown or semantically ambiguous record.
4. Re-encode to the new version with deterministic IDs, preserving product, pool, slot, target identities, actual source timestamps, source/evidence references, cutoffs and evaluation lineage.
5. Independently validate old/new semantic equality, record counts, all cross-store references, per-file SHA-256 and read-back.
6. Promote staged output atomically only after all stores pass; retain the original archive as rollback evidence.
7. For a real handset, perform no migration until its immutable backup has been inspected and the owner has an independently verified backup copy.

No migration code was added because no new storage schema meaning was approved in this change set, and the actual device data inventory is unavailable.

## 6. Independent time-identity blocker for G3

The approved source policy says the 18:00–18:30 value is a publication/draw window, not proof of an exact timestamp. Current G3 Bank/Forecast/Report contracts still use the slot window start as a fixed target instant. This audit confirms that a versioned pre-draw session identity must separate:
- product + local target date + slot (known before the draw);
- configured publication window;
- source-published actual draw ID and timestamp (known only after the result arrives).

Do not create new G3 banks or freeze new G3 forecasts until a versioned contract and backward-compatible decoder/migration tests implement that distinction. Existing immutable files must not be rewritten in place.

## 7. Non-phone completion status

| Work item | Status | Evidence / blocker |
|---|---|---|
| Data-store path inventory | **AUDITED** | AppContainer and repository code paths listed above |
| Caller/read/write map | **AUDITED** | P0.2/P3 flow plus G3/P6 current Dashboard events |
| Duplicate Feature Artifact writers | **AUDITED** | Untyped writer remains disabled; validated writer is unique active writer |
| Backup includes new file stores | **CODE-VERIFIED** | Recursive filesDir enumeration covers new P6 and G3 subdirectories |
| Restore protects existing data | **CODE-VERIFIED** | Refuses non-empty store and rejects differing file collisions |
| In-place migration | **NOT IMPLEMENTED / NOT APPROVED** | No format change approved; device backup/data inventory unavailable |
| Production feature formulas | **BLOCKED** | No approved semantic definitions/calculators; do not invent |
| G3 create/freeze/evaluate Dashboard links | **NOT IMPLEMENTED** | Use cases registered but no events/callers |
| G3 stored OOS button | **CI-ACCEPTED** | Only invokes when receipt inventory is exact and complete |
| P6 paired report persistence | **IMPLEMENTED / CI PENDING AT AUDIT TIME** | Added codec, content-addressed file journal, semantic duplicate guard and read-back wrapper |
| AI Training/checkpoint resume/Promotion | **DISABLED** | No production executor/model runtime |

## 8. Invariants preserved

No provider roster, 2-of-3 quorum, product list/schedule, canonical history, existing predictor formula/weights, training data, model weights or production pipeline was changed by this audit. No test fixture is claimed as real device data. AI Training, checkpoint resume activation and Promotion remain DISABLED.
