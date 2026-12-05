# LOTOSI — P0.2 / P3 Connection and Feature Flow Audit

**Date:** 2026-12-05 (Asia/Ho_Chi_Minh)  
**Repository:** \`kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN\`  
**Canonical branch:** \`main\` only  
**Purpose:** record the actual caller → use case → repository → reader path and distinguish implemented infrastructure from a production capability that is not yet approved or connected.

## 1. P0.2 — Single-source connection map

| Flow | Caller / entry point | Writer / processor | Read-back / verification | Status |
|---|---|---|---|---|
| Dashboard archive | MainActivity → DashboardViewModel.RefreshArchive | GetDashboardArchiveOverviewUseCase | SQLite canonical history + immutable evidence inventory | Connected |
| Global update | MainActivity → DashboardViewModel.UpdateAllGames | AppContainer UpdateAllGamesCoordinator → ManualRefreshCoordinator → admission → SQLite/evidence/audit | Dashboard archive refresh reads canonical rows | Connected |
| Backup export | Android SAF picker in MainActivity → DashboardViewModel.exportBackup | AppContainer LOTOSIBackupCoordinator | ZIP manifest, per-file SHA-256, SQLite snapshot integrity | Connected; Activity no longer calls data coordinator |
| Backup restore | Android SAF picker in MainActivity → DashboardViewModel.restoreBackup | AppContainer LOTOSIBackupRestoreCoordinator | Fail-closed archive validation, empty-store guard, SQLite integrity and read-back | Connected; no overwrite of non-empty history |
| Canonical pool history | AppContainer single ReadCanonicalPoolHistoryUseCase | Read-only query over SqliteCanonicalDrawHistoryRepository | Canonical identity / slot constraints | Shared instance |
| Dataset snapshot | AppContainer CreateDatasetSnapshotUseCase | SQLite canonical pool reader + immutable evidence verifier → FileDatasetSnapshotRepository | Snapshot codec/fingerprint and exact 2-of-3 re-verification | Registered; no dashboard action currently creates snapshots |
| Semantic catalog | FeatureSemanticCatalogCodec → FileFeatureSemanticCatalogRepository | Atomic append-only catalog file keyed by catalog SHA-256 | Decode, schema binding, canonical re-encode and ID check | Persisted, but no approved production catalog is registered |
| Feature build | BuildPersistFeatureDatasetUseCase | DeterministicFeatureDatasetBuilder → CreateValidatedFeatureArtifactUseCase → FileFeatureArtifactRepository | Repeat-build fingerprint comparison → ReadValidatedFeatureDatasetUseCase | Connected as a fail-closed use case; no production formulas/calculators are approved |
| P9 audit | Archive screen → DashboardViewModel.AuditNeuralTraining | BuildP9NeuralTrainingAuditReportUseCase | Read-only receipt/checkpoint/snapshot/feature lineage audit | Connected; read-only |
| Neural execution | No production UI/worker caller | AdmittedNeuralTrainingPipeline has a stub executor returning completed=false | No production checkpoint is produced by that executor | Disabled / not a trained model |

## 2. Duplicate writer and boundary controls

1. The former untyped \`CreateFeatureArtifactUseCase\` remains only for source compatibility and now rejects writes. It cannot create an artifact from arbitrary opaque bytes.
2. \`FileFeatureArtifactRepository.append\` now requires a canonical decodable \`FeatureDataset\` payload and checks that its snapshot ID, history fingerprint, product, pool, draw slot, schema version and cutoff match the containing artifact.
3. The validated writer remains \`CreateValidatedFeatureArtifactUseCase\`; the validated reader remains \`ReadValidatedFeatureDatasetUseCase\`. The repository will not accept a payload that the reader cannot decode.
4. Snapshot creation receives the shared \`ReadCanonicalPoolHistoryUseCase\` from AppContainer rather than constructing another reader on every execution.
5. MainActivity retains Android document selection and lifecycle hosting; backup/restore I/O is delegated through DashboardViewModel to the app-scoped coordinators.

## 3. P3.1 — Semantic Feature Catalog

The catalog contract records, per ordered schema field: field identity, display name, description, formula identity/version/expression, value type, unit, source policy, lookback (draw count or calendar duration), cutoff policy, missing-value policy, numeric bounds and approval evidence.

The codec now supports canonical encode/decode with exact schema binding and content identity. The file repository is append-only, atomic and read-back verified. DRAFT catalogs can be stored for review but are not eligible for building. Approval requires a review reference, reviewer and timestamp.

**Production state:** no approved production feature definitions or formulas have been registered. Test-only formulas and approvals remain test fixtures, not production metadata.

## 4. P3.2 — Deterministic Feature Builder

The builder accepts only a validated immutable snapshot, the matching schema, a fully approved semantic catalog and an injected calculator for every formula ID/version. It passes each calculator only the field-specific lookback window, constrained to source draws before the target and at/before the feature cutoff. Missing values skip the affected target; non-finite and out-of-range values reject the build.

The existing builder tests cover replay identity, lookback boundaries, target/source lineage, missing values, ranges, duplicate calculators, product/slot separation and defensive copies. The P3.3 workflow additionally runs the same build twice before writing and rejects differing dataset fingerprints or skipped-target results.

**Production state:** builder machinery is implemented; approved production formulas/calculator adapters are absent. No feature vector is claimed to be a predictor or an approved training input.

## 5. P3.3 — Snapshot → Builder → Artifact → Validated Reader

The connected orchestration now:
1. Reads the exact persisted snapshot and revalidates its identity/fingerprint.
2. Builds a schema-bound feature dataset using the approved catalog and injected calculators.
3. Repeats the build against the same inputs and rejects non-deterministic output.
4. Writes through the validated artifact use case and content-addressed file repository.
5. Reads the artifact back through the fail-closed reader and compares the resulting dataset identity and snapshot lineage.

The service is registered in AppContainer. It is not automatically executed after ingestion, does not invent formulas, and does not start neural training.

## 6. P4 / ALG-01 — Predictor source provenance

**BLOCKED — source artifact unavailable.**

The supplied 2026-12-03 GitHub audit ZIP contains one Markdown file (6,232 bytes); the supplied conversation archive ZIP contains one Markdown file (16,096 bytes). Neither contains predictor Kotlin/source code or a reproducible predictor build. The checked-in source audit likewise found no production predictor with attributable source provenance.

No predictor formula, ensemble weights, legacy candidate rule or algorithm is reconstructed from names, prior outputs, screenshots or recollection. P4 can only resume when an exact source archive or repository commit containing the actual implementation and provenance is available for audit.

## 7. P5–P7 — Remaining production gates

| Phase | Remaining requirement | Current truthful status |
|---|---|---|
| P5 Ranking / Forecast Freeze | Source-backed predictor outputs, approved ensemble/selection policy, explicit ticket budget, ranked candidates and immutable forecast receipt/freeze | Not implemented; cannot infer scoring or selection rules without P4 and explicit policy |
| P6 Evaluation / OOS | Exact-next-draw evaluation receipts, baseline, rolling-origin backtest, untouched OOS, calibration and multiplicity-aware statistical tests | Not implemented as a production pipeline |
| P7 Neural Training | Real trainer adapter, shadow-only execution, model-specific checkpoint decoder/resume, Model Registry, champion/challenger approval and rollback | Storage/admission/report infrastructure exists; production trainer and model lifecycle remain disabled |

The P9 report is a read-only audit and does not imply that any model has been trained. The AppContainer neural executor remains a deliberate stub that returns \`completed=false\`. No checkpoint resume, model promotion or production training is activated.

## 8. Acceptance boundary

- Android API 30+ only.
- One repository, one \`main\` branch; no side branches.
- Do not change the lottery catalog, draw schedules, source roster, quorum, canonical history or training data in this work.
- Do not invent formulas, predictor behavior, weights or selection rules.
- DRAFT/unknown catalog semantics fail closed.
- P4 and all dependent production ranking/evaluation/training claims remain blocked until source provenance and approval gates are satisfied.

This report is a source-to-call-path audit, not a claim that P4–P7 production capabilities are complete.
