# LOTOSI — MainActivity Symbol Dependency Ledger
Date: 2026-12-04

## Source basis
- Archive: `LOTOSI_MAIN_UPLOAD_PACKAGE_2026-12-03.zip`
- Entry: `LOTOSI_WORKING/app/src/main/java/vn/loteai/app/MainActivity.kt`
- File: 673,638 bytes; 10,646 lines.
- Static Kotlin declaration scan: **278 function declarations**.
- The scan includes overloads and local/nested functions. Same-file lexical occurrence counts are not a resolved call graph.
- Archive is reference-only. It is not the canonical source tree on GitHub `main`. No application code was moved and no test PASS is claimed.

## Responsibility mapping — symbol groups

| Observed symbols / representative methods | Destination | Extraction rule |
|---|---|---|
| `onCreate`, `onDestroy`, `onTrimMemory`, `onLowMemory`, `onActivityResult` | MainActivity / Activity Result API / lifecycle owner | Keep only platform lifecycle delegation and host setup; move application behavior out. |
| `showActionMenu`, `showForecastMenu`, `showSixNumberForecastMenu`, `showLotosiPipelineStatus`, `showLotteryDatabaseMenu`, `showSettingsMenu`, `showThreeDigitHistory`, `showRecentResultsPage`, `showMessage` | Navigation + Screens / UI components | Retain rendering and navigation only. Replace direct business work with ViewModel events. |
| `renderPage`, `render`, `renderHistorySummary`, `renderRecentHistoryInto`, `homeActionCard`, `gameTile`, `ballView`, `styleDialog`, `dp`, `roundedBg` | UI components / presentation utilities | Keep Android View/resource code in presentation; no repository or engine access. |
| `refreshOverlapOptions`, `onItemSelected`, `onNothingSelected`, `chooseSixNumberProduct`, `selectSixNumberGame`, `observeThreeDigitAdaptiveBacktestViewModel` | Feature ViewModels | Own screen UiState and event-to-UseCase dispatch. Verify callbacks and selected-game state. |
| `fetchOfficial`, `fetch`, `fetchOfficialPage`, `syncResults`, `syncHistory`, `syncThreeDigitResults`, `updateLatestResults` | Source adapters + ingestion UseCases | Isolate network access, source identity, raw evidence and fetch status. Validate actual endpoint/page formats before implementing production adapters. |
| `parseArrayOrWrappedJson`, `parseDateMillis`, `collectCodes`, `extract`, `scan`, `parsedDate`, `slotMinutes`, `drawKey`, `mainNumbers`, `dateOf`, `specialCodes`, `canonicalNumbers`, `drawDateKey`, `orderTimestamp`, `drawIdOrder` | Parser / domain normalization | Make deterministic and independently testable; include product, draw ID, date/time and session in identity. |
| `startLotosiPipelineRun`, `resumeLotosiPipelineRun`, `recoverLotosiPipelineRun`, `runThreeDigitSequentialPipeline`, `tryBeginPipeline`, `setPhase`, `endPipeline`, `issue` | Pipeline UseCases + application-scoped Orchestrator | Own Run ID, ordered stage execution, idempotency, cancellation policy, checkpoint and recovery. Must not depend on Activity lifetime. |
| `runABCStep3WalkForward`, `runABCStep3WalkForwardWithWindow`, `runMandatoryBacktest`, `runMandatoryThreeDigitBacktest`, `backtestAdaptiveVsFixedOutOfSample`, `backtestThreeDigitSpecialPrize`, `validateThreeDigitOutOfSample`, `runPass16*`, `runStage3*`, `simulateRandomHits`, `audit` | Backtest / OOS / statistical audit domain services + UseCases | Preserve methodology and chronology; add characterization tests before moving. No future-data leakage. |
| `predictThreeDigitSpecialPrize`, `rankTop10`, `top10`, `analyzeHistoryAndGenerateThreeDigitNumbers`, `saveThreeDigitStatisticsAndForecast`, `predict`, `predictMainFromHistory`, `predictSpecialFromHistory`, `scoreMainWithOnlineLearning`, `trainSixNumberPoolsWithMonteCarlo` | Separate 3D and 6-number engines + prediction/training UseCases | Keep engines isolated; preserve algorithms, weights, training inputs and output parity. |
| `threeDigitModelArchiveRepository`, `threeDigitAdaptiveBacktestRepository`, `threeDigitOutOfSampleRepository`, `threeDigitModelEvolutionRepository`, `threeDigitPredictionHistorySnapshotRepository`, `readThreeDigitHistoryRowsSnapshot`, `readThreeDigitFeatureStoreSnapshot` | Repository interfaces + data implementations | Move behind DI; repositories own data access and transaction boundaries. |
| `readBytesLimited`, `readInternalBytesLimited`, `readCanonicalHistoryText`, `writeCanonicalHistoryArray`, `writeBytesDurably`, `commitTempFile`, `readJsonArray`, `writeJSONArrayAtomically`, `writeJSONObjectAtomically`, `appendJsonRecord`, `readItems`, `writeItemsLocked`, `encryptInternalStore` | Storage / Security / Repository | Preserve atomicity, bounded reads, encryption and integrity checks; test corruption and recovery. |
| `startExportBackup`, `startImportBackup`, `createBackupJson`, `exportBackupTo`, `readAndValidateBackup`, `restoreSnapshotFileVerified`, `verifyRestoreJsonPayload`, `recoverPendingBackupRestoreAtStartup`, `confirmRestore` | Backup/Restore UseCases + repositories | Stage, validate and commit restore transactionally; Activity handles picker and UI only. |
| `requestP7ReportTxt`, `writeP7ReportTxtToUri`, `exportStep3Report`, `exportSystemHealthTxt`, `writeSystemHealthTxtToUri` | Reporting / Export UseCases | Build report data outside Activity; UI receives export state/result. |
| `startManagedTask`, `cancelManagedTask`, `postUiIfActive`, `hasMemoryHeadroom`, `logMemorySnapshot`, `pruneDisposableCache`, `pruneOrphanTempFiles` | Application task manager / Worker / maintenance service | Define dispatcher, cancellation and process-death behavior; never retain Activity in long-running tasks. |
| `deleteOneManualDraw`, `restoreOneDeletedManualDraw`, `clearHistory`, `saveItem`, `appendThreeDigitEvolutionEvent`, `refreshHistory` | History/Ledger UseCases + repositories | Validate mutations, preserve audit history and commit atomically. |

## Required field-level dependency pass
A function-to-class mapping is not safe without the Activity field map. The next audit must enumerate every property and record:
- property name, type, mutability and declaration line;
- every read/write and owning function;
- captured references in lambdas, callbacks, threads and coroutines;
- Android Context/View/Lifecycle/resource dependencies;
- dispatcher/thread assumptions and cancellation;
- file/table/preferences key and side effects;
- classification as transient UI state, durable domain state, cache or service dependency;
- target owner and tests required.

Prioritize mutable Activity state, executors/threads/handlers, selected product/session, cached history and forecasts, repository/engine instances, checkpoint state and backup/restore flags.

## Required cross-file call graph
Before moving any method, resolve:
1. all callers and references across the archive (including function references and callbacks);
2. dependencies on Activity fields and implicit `this`;
3. `runOnUiThread`, `lifecycleScope`, Context, permissions and Android resources;
4. network, file/database and transaction side effects;
5. current unit/instrumentation tests and output parity.

The 278 count is a declaration count, not a count of independent business operations. The symbol groups above are a first-pass classification, not a mechanical move list.

## Extraction sequence
1. Complete property/state ledger and cross-file call graph.
2. Extract pure parsers/normalizers with characterization tests.
3. Extract persistence and backup operations behind repositories.
4. Extract source ingestion into independent adapters and UseCases.
5. Extract Pipeline orchestration into an application-scoped service.
6. Isolate 6-number and 3D engines behind separate UseCases.
7. Extract feature ViewModels and UI components.
8. Reduce MainActivity to lifecycle host/navigation; delete old code only after parity tests.

## Acceptance gates
- No network, parsing, persistence, training, forecast, statistical audit, backtest or Pipeline stage logic in MainActivity.
- ViewModels own screen state, not domain workflows.
- UseCases are testable without Android UI classes.
- Pipeline survives Activity recreation and has idempotent start/recovery.
- 6-number and 3D model paths remain separate.
- Existing algorithm outputs and weights remain unchanged.
- Backtest/OOS has no future leakage.
- Current 2-of-3 source/provenance rules remain unchanged.
- Android API 30+ only.
- No refactor or test PASS claim until code is present on canonical `main` and actual CI passes.
