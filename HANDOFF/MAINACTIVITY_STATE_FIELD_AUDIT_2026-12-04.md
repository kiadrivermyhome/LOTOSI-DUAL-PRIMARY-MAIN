# MainActivity State and Field Dependency Audit — 2026-12-04

## Scope and evidence

- Audit input: user-provided `LOTOSI_MAIN_UPLOAD_PACKAGE_2026-12-03.zip`.
- Source inspected: `LOTOSI_WORKING/app/src/main/java/vn/loteai/app/MainActivity.kt`.
- File size: 10,646 lines.
- This is a static source audit of the uploaded archive, not a claim that this archive is identical to the current GitHub `main` tree.
- No application source was modified and no Android build/test was run for this audit.

## Member-state inventory

A brace-depth scan of the class body identified 32 direct member property declarations. Local variables inside methods are excluded from this count. The declarations are listed below with their source line numbers.

| Line | Member | Current responsibility / dependency | Intended owner |
|---:|---|---|---|
| 44 | `threeDigitAdaptiveBacktestEventsJob` | Lifecycle-bound event collection job | 3D Backtest ViewModel/UI lifecycle |
| 45 | `threeDigitAdaptiveBacktestProgressDialog` | Android progress UI | UI layer |
| 46 | `threeDigitAdaptiveBacktestViewModel` | 3D backtest presentation state | 3D Backtest ViewModel |
| 47 | `threeDigitAdaptiveBacktestCoordinator` | Coordinates 3D adaptive backtest workflow | 3D Backtest UseCase/coordinator |
| 48 | `threeDigitModelLearningCoordinator` | 3D learning coordination | 3D learning application/domain service |
| 49 | `threeDigitLearningService` | Constructs online learning service | 3D learning composition root |
| 54 | `threeDigitLearningState` | 3D learning state management | 3D learning state repository/service |
| 55 | `threeDigitFeedbackRepository` | Persists 3D feedback/prospective data | Repository/data layer |
| 64 | `threeDigitQualityAuditRepository` | Persists 3D quality audit data | Repository/data layer |
| 190 | `prefs` | SharedPreferences access | Settings repository |
| 191 | `body` | Main screen container | UI screen |
| 192 | `product` | Product selector Spinner | UI screen |
| 193 | `historyText` | History text view | UI screen |
| 194 | `historyCards` | History card container | UI screen |
| 195 | `syncStatus` | Sync status view | UI state rendered by UI |
| 196 | `products` | Supported game definitions | Domain/product catalog |
| 197 | `sixNumberPredictionViewModel` | Six-number prediction presentation state | Six-number Prediction ViewModel |
| 201 | `managedTaskExecutor` | Single-thread task execution | Application-scoped task manager |
| 202 | `managedTaskLock` | Task registry synchronization | Application-scoped task manager |
| 203 | `managedTasks` | Managed Future registry | Application-scoped task manager |
| 1882 | `abcGroupPoolFile` | ABC group-pool file location | Repository/storage |
| 1886 | `abcNearCycleFile` | ABC near-cycle file location | Repository/storage |
| 1892 | `abcAutoStateFile` | ABC auto-state file location | Repository/storage |
| 1897 | `abcAutoCheckRunning` | ABC auto-check execution flag | ABC workflow coordinator |
| 1976 | `abcBuildRunning` | ABC build execution flag | ABC workflow coordinator |
| 2765 | `pendingSystemHealthTxt` | Pending system-health export payload | Reporting/export state holder |
| 2767 | `pendingStep3SplitSource` | Pending Step 3 file selection | UI event state / import-export UseCase |
| 3153 | `pendingP7ReportTxt` | Pending P7 report export payload | Reporting/export state holder |
| 3248 | `step3LocalAuditRunning` | Step 3 local audit execution flag | Step 3 audit coordinator |
| 3251 | `step3LocalAuditCancel` | Step 3 local audit cancellation flag | Step 3 audit coordinator |
| 3765 | `abcStep3Running` | ABC Step 3 execution flag | ABC workflow coordinator |
| 3768 | `abcStep3CancelRequested` | ABC Step 3 cancellation flag | ABC workflow coordinator |

## Findings

1. **Android UI state is mixed with workflow state.** The activity owns view references and progress UI alongside 3D learning/backtest state, ABC workflow flags, and export payloads.
2. **Persistence is reachable directly from the Activity.** Repository instances and storage file handles are Activity members; move construction and I/O ownership behind repositories and application wiring.
3. **Task execution is Activity-owned.** The executor, lock, and Future registry should move to an application-scoped task manager so work is not coupled to Activity recreation.
4. **Cancellation flags and running flags are distributed.** ABC and Step 3 flags should be consolidated into explicit workflow state managed by their coordinators; preserve current cancellation and recovery semantics.
5. **Pending export state is UI workflow state, not domain state.** Keep Android result-contract/file-picker interaction in UI, but move report generation and file operations to dedicated UseCases/repositories.
6. **Product definitions should not be owned by the Activity.** The Activity should observe product choices from a domain catalog or ViewModel state.

## Required cross-reference checks before extraction

The inventory above identifies ownership candidates, not a safe-to-move instruction. Before each property is moved, trace:
- every read/write site and the exact methods that mutate it;
- constructor/lazy initialization order and captured lambdas;
- synchronization boundaries and executor shutdown/cancellation behavior;
- lifecycle callbacks and UI-thread dispatch;
- file path derivation, atomic-write and encryption dependencies;
- tests that assert state transitions, restart recovery, and export/import behavior.

Do not delete or relocate a property solely because its name appears in this table. Move only after callers, side effects, and parity tests are documented.

## Recommended extraction order

1. Move `managedTaskExecutor`, `managedTaskLock`, and `managedTasks` into an application-scoped task manager; verify duplicate-run prevention, cancellation, and shutdown behavior.
2. Move `prefs`, ABC file handles, and repository construction into settings/repository/data wiring; preserve storage paths and serialization.
3. Move ABC and Step 3 running/cancel flags into workflow coordinators with explicit state transitions.
4. Move report payload preparation into reporting state/UseCases while leaving platform file-picker contracts in the Activity.
5. Reduce the remaining Activity members to view references and lifecycle/UI host state.

## Status

- Static member inventory: complete for the uploaded source file.
- Read/write call-site ledger for each property: not yet complete.
- Cross-file dependency graph: not yet complete.
- Source extraction/refactor: not started.
- Android verification: not run for this audit.
