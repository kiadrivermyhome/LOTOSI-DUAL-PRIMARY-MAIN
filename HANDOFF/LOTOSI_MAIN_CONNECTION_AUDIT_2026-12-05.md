# LOTOSI — RÀ SOÁT ĐIỂM KẾT NỐI ĐÃ CÓ TRÊN MAIN NHƯNG CHƯA TRIỂN KHAI ĐẦY ĐỦ

**Ngày kiểm tra:** 05/12/2026 (Asia/Ho_Chi_Minh)  
**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Nhánh:** `main` duy nhất  
**HEAD kiểm tra:** `671b3cb3209c9d12f0d5ac03f3600aae1f851a0d`  
**Phạm vi:** static source-to-call-path audit trên mã production, DI/AppContainer, Activity/ViewModel/UI, Domain/UseCase/Repository, tests, CI và kiến trúc L0–L8. Không sửa mã, dữ liệu hay cấu hình.

## 1. Kết luận điều hành

Không được đánh đồng việc **có class / có repository / được khởi tạo trong AppContainer** với việc chức năng đã được gọi trong luồng ứng dụng.

- **P1.1–P1.5:** có mã và được nối vào dashboard ở mức chức năng đã nghiệm thu. Tuy nhiên P1 chưa hoàn toàn đạt tiêu chí tách mọi nghiệp vụ khỏi Activity: `MainActivity` vẫn trực tiếp khởi chạy `LOTOSIBackupCoordinator`; DashboardViewModel vẫn giữ một số wrapper coroutine/state/event. UI hiện là Home + Archive + A/B/C, chưa phải toàn bộ màn hình AI/Forecast đã duyệt.
- **L1–L2 / dữ liệu:** ingestion, 2-of-3 admission, immutable evidence, SQLite, sync coordinator và read-back có đường chạy thực tế. Nghiệm thu live trên thiết bị thật vẫn là cổng riêng, không được suy ra từ CI emulator.
- **L3 Feature Store:** snapshot, schema, codec, artifact persistence và validator đã có; nhưng chưa có Semantic Feature Catalog đầy đủ, chưa có deterministic Feature Builder; use case tạo snapshot và tạo artifact chưa được gọi từ workflow/UI hiện hành.
- **L4–L7:** chưa có production predictor, ensemble/ranking, ticket budget, Forecast Receipt/freeze, Evaluation Receipt, next-draw self-scoring, rolling backtest hoặc OOS được kết nối.
- **L8 AI:** admission/pipeline/checkpoint/receipt/P9 có hạ tầng; nhưng pipeline chưa được gọi từ ứng dụng, executor production là stub `completed=false`, không có model-specific restore/resume hoặc Model Registry/Champion–Challenger.
- **P5 có hai cách gọi trong hồ sơ:** P5 của architecture roadmap là L5/L6 (ranking + forecast freeze); “PHASE 5” của roadmap thuật toán là ALG-01 source intake. Cả hai chưa có production implementation; ALG-01 còn BLOCKED vì thiếu source archive thuật toán có provenance.

## 2. Baseline và CI được xác minh

| Mục | Kết quả |
|---|---|
| HEAD `main` | `671b3cb3209c9d12f0d5ac03f3600aae1f851a0d` |
| Branch inventory | Chỉ `main` |
| `main.protected` | `false` — Branch Protection/Ruleset chưa bật |
| Git tree | 183 entries / 146 blobs; không bị truncate |
| Kotlin production | 54 files |
| Kotlin unit tests | 38 files |
| Kotlin instrumentation | 7 files |
| Android CI #47504229576 | SUCCESS trên đúng HEAD |
| Source Guard #47504229566 | SUCCESS trên đúng HEAD |
| Unit test XML | 268 tests, 0 failure/error/skipped |
| Android API 35 instrumentation | 20 tests, 0 failure/error/skipped |
| Tổng | **288/288 PASS** |
| CI artifact | #15926187237; 2,687,587 bytes; ZIP SHA-256 `21fc60b97c05a82b60497ee9d81545faf58487eedb8279c326a3c59421fd0ebc`; CRC PASS |
| APK trong artifact | 6,879,228 bytes; SHA-256 `19e887f70f7a9dd62023f27a905b1d23bed1c9f9dab6f8d0cd0f1bd5ef6de293` |

CI xác nhận build/test trong môi trường GitHub Actions/API 35; CI không chứng minh APK hash trên điện thoại vật lý, không chứng minh provider live luôn trả dữ liệu hợp lệ, và không chứng minh AI đã được huấn luyện.

## 3. Ma trận kết nối theo kiến trúc

| Hạng mục | Mã có trên main | Điểm gọi thực tế | Kết luận |
|---|---|---|---|
| P1.1 Archive overview | `GetDashboardArchiveOverviewUseCase` | `AppContainer` → `DashboardViewModelFactory` → `DashboardViewModel.refreshArchive()` | **CONNECTED / ACCEPTED** |
| P1.2 Sync planner + Clock | `SyncDatePlanner`, `Clock` | `AppContainer` → `UpdateAllGamesCoordinator` → `executeSession()` | **CONNECTED / ACCEPTED** |
| P1.3 Six-session coordinator | `UpdateAllGamesCoordinator` | `MainActivity` → `DashboardViewModel` → `UpdateAllGamesRunner.run()` | **CONNECTED / ACCEPTED** |
| P1.4 ViewModel boundary | `DashboardViewModel`, `DashboardUiStateReducer` | Activity creates VM; screen observes `uiState`; UI dispatches `DashboardUiEvent` | **CONNECTED / ACCEPTED**, còn wrapper coroutine/state trong VM |
| P1.5 UI shell | `DashboardScreenRenderer` | Home/Archive, all-games update, archive refresh, backup, pairwise A/B/C | **CONNECTED / ACCEPTED trong phạm vi Home/Archive**; chưa có Forecast/AI screens |
| L1 source fetch/parse | HTTP client, adapters, endpoint resolver, parser | `AppContainer` → discovery/manual refresh → 2-of-3 → evidence/admission → SQLite | **CONNECTED**; live physical acceptance còn riêng |
| L2 canonical history | SQLite repository, pool/history readers | Manual Refresh, archive, discovery, pairwise scan | **CONNECTED** |
| L2 Dataset Snapshot | `CreateDatasetSnapshotUseCase`, File repository | Repository/use case được tạo trong AppContainer; chưa thấy caller ở UI/workflow runtime | **REGISTERED, NOT TRIGGERED** |
| L3 Feature Artifact write | `CreateValidatedFeatureArtifactUseCase`, FileFeatureArtifactRepository | Được tạo trong AppContainer; chưa có builder/caller từ ứng dụng | **REGISTERED, NOT TRIGGERED** |
| L3 Feature Dataset read | `ReadValidatedFeatureDatasetUseCase` | Được nối làm dependency cho Pipeline và P9; hai đường gọi cấp trên chưa được trigger từ UI/workflow | **INTERNAL GATE CONNECTED, NO LIVE CALL PATH** |
| L4 Predictor | Không có engine production được kiểm chứng | Không có engine gọi Feature Dataset và phát candidate scores | **NOT IMPLEMENTED** |
| L5 Ensemble / ranking | Không có candidate bank, ensemble, ranking, portfolio hoặc ticket-budget service | Không có caller/entry point | **NOT IMPLEMENTED** |
| L6 Forecast Receipt/freeze | Không có model/repository/service production | Không có pre-draw publish/freeze path | **NOT IMPLEMENTED** |
| L7 Evaluation/OOS | Không có evaluator/receipt/baseline/rolling OOS production | Không có exact-next-draw scoring path | **NOT IMPLEMENTED** |
| L8 Trainer | `AdmittedNeuralTrainingPipeline` có mặt | AppContainer cài executor stub; không có call `pipeline.run()` từ app | **STUB / NOT TRIGGERED / DISABLED** |
| L8 Checkpoint | `FileNeuralCheckpointRepository` và codec | Có storage/read-back; checkpoint payload opaque bytes; chưa có model decoder/restore/resume runtime | **STORAGE ONLY** |
| L8 Training Receipt | `FileTrainingReceiptRepository` | Chỉ pipeline có thể append; pipeline không được gọi, executor production không hoàn thành | **STORAGE ONLY** |
| P9 audit | `BuildP9NeuralTrainingAuditReportUseCase` | Được tạo trong AppContainer; chưa có UI/worker/action gọi `execute()` | **READ-ONLY USE CASE REGISTERED, NOT EXPOSED** |

## 4. Các điểm kết nối có sẵn nhưng hiện chưa được dùng trong luồng ứng dụng

### 4.1 `AppContainer.kt`

Các property sau được khởi tạo nhưng không được truyền vào Activity/ViewModel hoặc workflow đang hoạt động:

1. `readCanonicalPoolHistory` — use case đọc lịch sử pool; UI A/B/C đang dùng `ReadCanonicalPairwiseOverlapHistoryUseCase` riêng.
2. `createDatasetSnapshot` — tạo snapshot từ canonical history; không thấy nút, scheduler hay event gọi `execute()` sau khi có kết quả mới.
3. `createValidatedFeatureArtifact` — ghi dataset artifact đã qua contract; chưa có Feature Builder/caller để tạo `FeatureSample`/vector thực tế.
4. `p9NeuralTrainingAuditReport` — report đọc receipt/checkpoint; chưa có màn hình hoặc trigger chạy report.
5. `admittedNeuralTrainingPipeline` — object có đủ admission/snapshot/feature/checkpoint/receipt dependencies, nhưng executor được cài trực tiếp trả về `completed=false` và thông báo `No production trainer is wired; execution remains disabled.`; không thấy app call `run()`.
6. `globalSupervisor` và `architectureTopology` — được tạo như registry/topology; chưa thấy `globalSupervisor.route(identity)` tham gia routing nghiệp vụ thực tế. `LOTOSIManagementTopology` là descriptor/registry, chưa phải ba game manager đang điều phối service thật.

`readValidatedFeatureDataset` được nối bên trong Pipeline và P9, nhưng đó chỉ là dependency wiring. Vì Pipeline/P9 chưa có runtime caller, cổng đọc Feature Store chưa tham gia một chu trình chạy do người dùng kích hoạt.

### 4.2 Hai đường tạo Feature Artifact song song

Trong `FeatureArtifact.kt` vẫn có `CreateFeatureArtifactUseCase` nhận `featureSchemaVersion` và `payload: ByteArray` bất kỳ (sau kiểm tra snapshot/hash). Đường này không được đăng ký trong `AppContainer`.

Đường được đăng ký hiện tại là `CreateValidatedFeatureArtifactUseCase` trong `FeatureDatasetContract.kt`, yêu cầu `FeatureSchemaDefinition` + `FeatureSample`, rồi mã hóa `FeatureDatasetCodec` trước khi append.

Đây là hai writer entry points có độ chặt khác nhau. Artifact được tạo bằng payload tùy ý có thể không decode được bởi `ReadValidatedFeatureDatasetUseCase`, vì reader yêu cầu `FeatureDatasetCodec.decode()`. Chưa thấy bằng chứng đường cũ được dùng trong production; cần hợp nhất/đóng đường cũ hoặc thêm rào cản tương thích trước khi triển khai Feature Store thật. Không tự ý xóa trước khi kiểm tra dữ liệu cũ/migration.

### 4.3 Thiếu Semantic Feature Builder

`FeatureFieldDefinition` hiện chỉ có `fieldId`. Hợp đồng chưa mô tả:
- tên nghiệp vụ và định nghĩa toán học;
- formula/version, unit và value type;
- nguồn draw/lineage và lookback;
- cutoff policy và xử lý missing/null;
- giới hạn/range hợp lệ và phép tính tham chiếu độc lập.

`FeatureDatasetCodec` đã kiểm tra schema identity, product/pool/slot, source lineage, target/source identities, cutoff, thứ tự thời gian và finite numeric values. Nhưng validator không thể chứng minh vector được tính đúng công thức vì builder và formula catalog chưa tồn tại. Đây là khoảng trống cốt lõi của L3.

## 5. Các hạng mục AI / Forecast còn thiếu trên main

1. **L3 Feature Catalog + deterministic builder:** chưa có semantic definitions/formulae và builder tính frequency/recency/gap/density/heavy-light từ snapshot. Các feature kể trên vẫn là giả thuyết, không phải luật dự báo đã chứng minh.
2. **L4 Predictor 6 số và 3D:** không có production engine kết nối từ FeatureDataset. Các tên candidate trong archive cũ không thay thế source code/provenance.
3. **L5 Selection:** không có candidate bank, model scoring, ensemble, ranked list, ticket-budget enforcement, portfolio diversification hoặc deterministic selection.
4. **L6 Forecast Freeze:** không có immutable Forecast Receipt, target-next-draw key, cutoff snapshot, predictor/model/config hash, locked candidate list hoặc publish path.
5. **L7 Feedback:** không có Evaluation Receipt, exact-next-draw evaluator, hit/miss diagnostics, fair baseline, rolling-origin backtest, untouched OOS hoặc multiple-testing correction.
6. **L8:** không có real neural trainer, model architecture/runtime, optimizer/model-state codec, model-specific checkpoint restore/resume, Model Registry, Champion/Challenger, approval/rollback runtime.
7. **Statistical suite:** chưa có implementation/tests cho full exact hypergeometric/null suite, Welford + Bessel, Student-t, MBB/Stationary Bootstrap ≥10,000, calibrated Chi-square, Runs/Ljung–Box, Holm/Bonferroni/BH, Diebold–Mariano + Newey–West HAC.
8. **AI UI:** hiện UI chỉ có Home/Archive, update-all, backup và historical pairwise A/B/C/SPECIAL. Chưa có Feature Catalog monitor, Snapshot/Feature artifact inventory, P9 report viewer, Forecast, Evaluation, Backtest/OOS, Training receipts/checkpoint/registry screens.

## 6. P1 / P5 được xác định đúng nghĩa

### P1
Hồ sơ acceptance trên main ghi P1.1–P1.5 PASS/ACCEPTED, với CI và Source Guard riêng theo từng bước. Mã hiện tại có luồng Activity → ViewModel → Coordinator/UseCase → Repository → UI state.

Giới hạn còn lại:
- `MainActivity` vẫn tự tạo `LOTOSIBackupCoordinator`, lấy `canonicalDrawHistoryRepository`, chạy export trong `lifecycleScope` và xử lý kết quả/toast. Backup đang hoạt động, nhưng boundary chưa hoàn toàn là Activity chỉ làm presentation.
- DashboardViewModel vẫn xử lý một phần coroutine/event/state transitions và pairwise summary; sync-date planning/six-session orchestration đã được chuyển ra `SyncDatePlanner`/`UpdateAllGamesCoordinator`.
- P1.5 hiện là shell Home/Archive, không phải toàn bộ UI roadmap L3–L8.

### P5 — theo Architecture Roadmap
P5 = L5/L6 ranking + ticket budget + immutable Forecast Receipt + pre-draw freeze. **Không có implementation production trên main.**

### PHASE 5 — theo Algorithm Roadmap
PHASE 5 = ALG-01 historical predictor source intake. Hồ sơ hiện ghi **BLOCKED / NOT RUN** do hai ZIP handoff 03/12 chỉ chứa Markdown, CI ZIP chỉ có APK/report, và main không chứa predictor source đủ để phục hồi công thức. Không được tự dựng thuật toán theo tên candidate hoặc trí nhớ.

## 7. P2 / G1 và governance còn mở

- Android CI hiện pass toàn bộ test, nhưng không thay thế live source/manual refresh trên thiết bị thật.
- G1 vật lý còn phải xác minh binary đang cài bằng ADB SHA-256, post-tap Manual Refresh result và SQLite/evidence/audit read-back cho thiết bị; không gỡ ứng dụng hoặc xóa dữ liệu để kiểm tra.
- Branch protection đang `false`. Chủ repo cần bật ruleset/required checks, cấm force-push và xóa `main`.
- Các raw-capture workflow trong `.github/workflows/` ghi rõ đây là research/raw capture, `parserStatus=NOT_APPLIED_RAW_CAPTURE_ONLY` hoặc capture-only; không được coi artifact capture là canonical history, Forecast Receipt hay training input.

## 8. Thứ tự xử lý khuyến nghị — không đổi thuật toán/weights

1. **P0.2 — Hoàn tất call graph/read-write matrix:** gắn từng UseCase/Repository với caller duy nhất, đánh dấu property chỉ đăng ký và đường writer trùng.
2. **P3.1 — Semantic Feature Catalog:** chốt schema metadata, version, formula, unit, source, lookback, cutoff, null/range handling theo từng product/slot; không tính feature thật trước khi định nghĩa được duyệt.
3. **P3.2 — Deterministic Feature Builder:** tính từ immutable snapshot, kiểm same-input replay, independent recomputation, cutoff/no-future-leakage, sample isolation; nối Builder → CreateValidatedFeatureArtifactUseCase → FileFeatureArtifactRepository → ReadValidatedFeatureDatasetUseCase.
4. **P3.3 — Runtime entry/readback:** chỉ sau tests mới thêm action/UseCase coordinator cho snapshot → feature build; không tự động chạy trainer.
5. **P4/PHASE 5 — Algorithm source intake:** yêu cầu đúng source archive hoặc exact repository commit có provenance; không reconstruct/guess.
6. Sau khi P4 qua audit mới mở P5 ranking/forecast freeze; P6 evaluator/OOS; P7 trainer SHADOW/registry/resume.
7. Khóa Training, checkpoint resume activation và Promotion DISABLED đến khi tất cả gates pass và có phê duyệt riêng.

## 9. Ranh giới thay đổi trong lần rà soát

**Chỉ kiểm tra. Không commit, không tạo branch, không sửa source, không thay đổi schema/history/provider/quorum/schedule/algorithms/weights/training data.**