# LOTOSI — MainActivity Responsibility Mapping
Date: 2026-12-04 (Asia/Ho_Chi_Minh)

## 1. Audit basis and limitations

- Reference archive: `LOTOSI_MAIN_UPLOAD_PACKAGE_2026-12-03.zip` supplied in this conversation.
- Inspected entry: `LOTOSI_WORKING/app/src/main/java/vn/loteai/app/MainActivity.kt`.
- File size: 697,724 bytes.
- File length: 10,647 lines.
- Static declaration scan: 254 function declarations (includes overloads and locally/nested declared functions; this is not a count of distinct business capabilities).
- The archive is a reference artifact, not the canonical source tree. Its contents have not been copied into the current GitHub `main`.
- The current canonical repository does not yet contain a complete Android Gradle project. This document is an architecture/audit plan, not a claim that refactoring or Android tests have been completed.

## 2. Required responsibility boundary

`MainActivity` must be reduced to:
1. Application entry/host setup.
2. UI host and navigation setup.
3. Lifecycle-aware UI wiring.
4. No domain rules, persistence, source ingestion, scheduling, pipeline orchestration, backtest, training, forecasting, or statistical computation.

The Activity must not instantiate repositories/engines directly, execute long-running jobs, own durable state, or coordinate pipeline stages.

## 3. Function-family mapping

| Existing MainActivity function family | Destination | Responsibility after extraction |
|---|---|---|
| `renderPage`, `render`, `show*Menu`, `show*Dialog`, `show*Page`, `homeActionCard`, `gameTile`, `ballView`, `styleDialog`, `dp`, `roundedBg` | Screen / UI Components + Navigation | Render screens, collect user intent, display UiState. UI-only helpers remain in presentation layer. |
| `refreshOverlapOptions`, `chooseSixNumberProduct`, `selectSixNumberGame`, `observeThreeDigitAdaptiveBacktestViewModel` and UI event handlers | Feature ViewModels | Convert UI actions into UseCase calls; expose immutable UiState and one-off UI effects. |
| `updateLatestResults`, `syncResults`, `syncThreeDigitResults`, `fetchOfficial`, `fetch`, `fetchOfficialPage`, `urls`, `verifyManualSixNumberGamesAgainstAutomaticSource` | Source adapters + ingestion UseCases | Fetch only approved source observations, parse/normalize, retain raw evidence and provenance. Never place HTTP/parser code in Activity. |
| `parseArrayOrWrappedJson`, `parseDateMillis`, `collectCodes`, `extract`, `scan`, `parsedDate`, `slotMinutes`, `drawKey`, `mainNumbers`, `dateOf`, `specialCodes`, `canonicalNumbers`, `drawDateKey`, `orderTimestamp`, `drawIdOrder` | Domain normalizers / parsers | Pure deterministic transformations with explicit product and draw identity. |
| `issue`, `saveAuditCheckpoint`, `loadAuditCheckpoint`, `runABCStep3WalkForward*`, `runThreeDigitSequentialPipeline`, `startLotosiPipelineRun`, `resumeLotosiPipelineRun`, `recoverLotosiPipelineRun`, pipeline status/diagnostic handlers | Pipeline UseCases + Pipeline Orchestrator | Own run lifecycle, ordered stages, idempotency, recovery, checkpointing, Run ID and receipts. UI only starts/observes/cancels supported operations. |
| `rankTop10`, `top`, `top10`, `predictThreeDigitSpecialPrize`, `analyzeHistoryAndGenerateThreeDigitNumbers`, `saveThreeDigitStatisticsAndForecast`, `predict`, `predictMainFromHistory`, `predictSpecialFromHistory`, `scoreMainWithOnlineLearning`, `trainSixNumberPoolsWithMonteCarlo` | Domain prediction/learning engines + prediction UseCases | Preserve existing algorithms and weights. Activity must not calculate rankings, scores, predictions or train models. |
| `backtest*`, `runPass16*`, `runStage3*`, `validateThreeDigitOutOfSample`, `exportThreeDigitWalkForwardAuditTxt`, `runSixNumberProbabilityAuditExport`, `simulateRandomHits`, statistical audit functions | Backtest / OOS / Statistical Audit UseCases and engines | Time-ordered evaluation, no future leakage, reproducible metrics and auditable reports. |
| `threeDigitModelArchiveRepository`, `threeDigitAdaptiveBacktestRepository`, `threeDigitOutOfSampleRepository`, `threeDigitModelEvolutionRepository`, `threeDigitPredictionHistorySnapshotRepository`, `readThreeDigitFeatureStoreSnapshot`, `rebuildThreeDigitFeatureStore`, `readThreeDigitHistoryRowsSnapshot` | Repository interfaces + data implementations | Encapsulate persistence, transactions, Feature Store snapshots and model archive access. |
| `readBytesLimited`, `readInternalBytesLimited`, `readCanonicalHistoryText`, `writeCanonicalHistoryArray`, `writeBytesDurably`, `commitTempFile`, `writeJSONArrayAtomically`, `writeJSONObjectAtomically`, `readJsonArray`, `appendJsonRecord`, encryption/store helpers | Storage / Security / Repository layer | Atomic writes, bounded reads, encryption, integrity checks and recovery. |
| `startExportBackup`, `startImportBackup`, `createBackupJson`, `exportBackupTo`, `readAndValidateBackup`, `restoreSnapshotFileVerified`, `verifyRestoreJsonPayload`, `recoverPendingBackupRestoreAtStartup`, `confirmRestore` | Backup/Restore UseCases + repositories | Validate, stage, commit and recover backups without embedding storage logic in Activity. |
| `showP7*`, `requestP7ReportTxt`, `writeP7ReportTxtToUri`, `showStep3Report*`, `exportStep3Report`, `showSystemHealth*`, `writeSystemHealthTxtToUri` | Reporting / Export UseCases + UI | Build report content outside Activity; Activity handles document-picker/navigation and rendering state only. |
| `startManagedTask`, `cancelManagedTask`, `postUiIfActive`, memory/cache/temp cleanup helpers | Application-scoped task manager / workers / storage maintenance | Own concurrency, cancellation, lifecycle independence and cleanup. Long-running work must survive screen recreation where required. |
| `deleteOneManualDraw`, `restoreOneDeletedManualDraw`, `clearHistory`, `saveItem`, `readItems`, `appendThreeDigitEvolutionEvent` | History / Ledger UseCases + repositories | Validate mutations, preserve audit trail, perform transactional writes and enforce source admission policy. |

The mapping is by observed function names and surrounding responsibility patterns. Each function must be inspected with its callers, state dependencies and tests before moving; names alone are not sufficient to approve a mechanical move.

## 4. Target module boundaries

```
app/
  presentation/
    navigation/
    home/
    history/
    forecast/
    backtest/
    data/
    settings/
    reports/
    viewmodel/
  domain/
    model/
    identity/
    validation/
    prediction/
    learning/
    backtest/
    pipeline/
    usecase/
  data/
    source/
      xskt/
      minhchinh/
      xosoxyz/
    repository/
    local/
    featurestore/
    modelarchive/
    backup/
  appcore/
    di/
    task/
    worker/
```

This is a target package boundary, not an instruction to create empty modules. Existing project namespace and Gradle module boundaries must be confirmed before file moves.

## 5. Extraction order — small, reversible stages

1. **Inventory and dependency map:** enumerate Activity fields, function callers, callbacks, shared mutable state, Android Context usage, file paths and existing tests.
2. **UI-only extraction:** move reusable view builders/dialogs to UI components without changing behavior.
3. **ViewModel boundary:** move screen state and event handling into feature ViewModels; Activity becomes a host.
4. **UseCase boundary:** move business workflows out of ViewModels; keep ViewModels thin.
5. **Repository boundary:** route every persistence read/write through repositories and transactions.
6. **Pipeline boundary:** move start/resume/recover/status and stage coordination into application-scoped orchestration.
7. **Engine boundary:** isolate 6-number and 3D engines while preserving algorithm outputs and weights.
8. **Regression and removal:** delete only duplicated Activity logic after caller, parity and test verification.

Do not combine multiple stages in one large rewrite. Do not change lottery/source policy, prediction algorithms, AI weights, training inputs or production stage order as part of this refactor.

## 6. Mandatory acceptance checks per stage

- MainActivity has no network, parser, database/file I/O, model training, backtest or pipeline-stage implementation.
- ViewModels expose state and dispatch UseCases; they do not become a replacement god object.
- UseCases are testable without Android UI classes.
- Repositories own persistence and data transactions.
- Pipeline execution is independent of Activity lifecycle and supports idempotent start, status observation, cancellation policy, recovery and checkpoint continuity.
- Six-number and 3D learning/prediction paths remain isolated.
- Existing tests pass; add focused unit/integration tests before deleting old implementations.
- Compare outputs on the same fixed input fixtures to establish behavioral parity.
- No future-data leakage in backtest/OOS.
- All admitted result data still obeys the current three-primary-source 2-of-3 policy and provenance gates.
- Android API 30+ remains the minimum platform.

## 7. Immediate next audit artifact

Before editing MainActivity, produce a symbol-level dependency ledger for every function and important field:
- declaration and line range;
- callers/call sites;
- state/field dependencies;
- Android framework dependencies;
- I/O and side effects;
- current tests;
- destination class;
- extraction status and parity evidence.

Only after this ledger is reviewed should code extraction begin.
