# LOTOSI G3 OOS — Stored Input Inventory
Date: 2026-12-06
Status: **DEVICE RECEIPT INVENTORY PENDING — NO REAL OOS RUN AUTHORIZED**

## Canonical source checked
- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`
- Branch: `main`
- Source baseline checked: `1cae96fef2180a765bae938f52873daef9090057`
- Previous accepted G3 runner source: `656d54a8d21ece4d4f304d9a49ea72bcf7fe2e44`
- No branch was created.

## Git repository data inventory
A recursive tree inspection of the canonical repository found no persisted data files matching:
- `*.bank` — predeclared Candidate Bank manifests
- `*.g3forecast` — frozen G3 pre-draw forecast receipts
- `*.evaluation` — shared Forecast Evaluation receipts
- `*.oos-report` — persisted Candidate OOS reports
- SQLite/database exports or app-private receipt archives

The repository contains implementation source and unit-test fixtures only. A test fixture is not evidence of a real prospective forecast or a real qualifying OOS target.

## On-device storage locations verified from AppContainer
The Android app uses `context.filesDir` for these stores:
- `g3-candidate-banks/`
- `g3-top10-forecast-receipts/`
- `forecast-evaluations/`
- `g3-candidate-oos-reports/`

The CI GitHub repository cannot inspect Android's private `filesDir`. Therefore the on-device receipt counts, bank IDs, expected targets and evidence lineage remain **UNKNOWN**, not zero.

## Backup path verified
`LOTOSIBackupCoordinator.collectPersistentFiles()` recursively includes all readable files under `context.filesDir` in the LOTOSI backup archive as `app_files/<relative-path>`, excluding temporary `.tmp` files. This includes the four G3/evaluation directories listed above.

The dashboard exposes the existing action:
- Kho dữ liệu → **SAO LƯU DỮ LIỆU VÀO ĐIỆN THOẠI**

The resulting `LOTOSI_BACKUP_*.zip` is the required evidence package for device-side receipt inventory. Do not upload an APK/CI-results ZIP in its place.

## Execution-path finding
The current Dashboard UI/ViewModel event set does not invoke:
- `createG3CandidateBank`
- `freezeG3TopTenForecast`
- `evaluateG3TopTenForecast`
- `runStoredG3CandidateBankOos`

These use cases are instantiated by AppContainer, but the reviewed Dashboard path has no user event that creates a bank, freezes a prospective forecast, links a TRUE actual result to the shared Evaluation store, or runs the stored OOS runner. No synthetic data may be introduced to fill this gap.

## Next required evidence and acceptance sequence
1. Obtain a LOTOSI app backup ZIP exported from the actual Android installation using the existing **SAO LƯU DỮ LIỆU VÀO ĐIỆN THOẠI** action.
2. Inspect archive manifest SHA-256 values and inventory the four app-private stores. Report exact counts of valid/invalid records, Candidate Bank IDs, each bank's declared target timestamps, matching frozen Forecast receipt IDs, Evaluation IDs/versions, exact target identities and source-evidence digests.
3. Do not alter the backup or restore it into a device as part of inventory. Keep source ZIP immutable; extract to a separate audit workspace.
4. If bank/forecast/evaluation receipts are absent, stop and report the missing production/prospective workflow. Do not fabricate historical forecasts or retroactively freeze predictions after target dates.
5. Run OOS only when one real predeclared bank has a complete unambiguous set of exact stored Forecast/Evaluation receipts for every expected target and the selected Evaluation version is consistent across all targets.
6. The resulting report must remain `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`. No AI training, checkpoint resume, Champion promotion or production weight changes are authorized.

## Related verified source files
- `app/src/main/java/com/lotosi/app/AppContainer.kt`
- `app/src/main/java/com/lotosi/app/data/FileThreeDigitCandidateBankRepository.kt`
- `app/src/main/java/com/lotosi/app/data/FileThreeDigitTopTenForecastRepository.kt`
- `app/src/main/java/com/lotosi/app/data/FileForecastEvaluationRepository.kt`
- `app/src/main/java/com/lotosi/app/data/LOTOSIBackupCoordinator.kt`
- `app/src/main/java/com/lotosi/app/presentation/DashboardViewModel.kt`
- `app/src/main/java/com/lotosi/app/presentation/DashboardUiEvent.kt`
- `app/src/main/java/com/lotosi/app/MainActivity.kt`
