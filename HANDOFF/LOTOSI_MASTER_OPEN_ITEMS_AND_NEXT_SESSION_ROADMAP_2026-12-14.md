# LOTOSI — Báo cáo tổng tồn đọng và lộ trình bàn giao phiên tiếp theo

**Ngày lập:** 2026-12-14 (Asia/Ho_Chi_Minh)  
**Repository duy nhất:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**PR tích hợp đang làm việc:** [PR #31](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/pull/31)  
**Nhánh:** `fix/master-raw-intake-incremental`  
**HEAD kiểm tra:** `88a6fbbb1458773001f98239e213e2e2e42a9efe`  
**PR state:** OPEN / DRAFT / NOT MERGED  
**Số commit PR:** 154  
**Số file thay đổi:** 46  
**Nguyên tắc:** một Master Baseline duy nhất; không mở nhánh song song; không merge khi chưa nghiệm thu; không thay đổi nguồn dữ liệu, thuật toán dự báo, weights hiện hữu hoặc Canonical schema nếu chưa có yêu cầu và bằng chứng.

---

## 0. Tóm tắt trạng thái cho phiên mới

### Trạng thái PR và CI tại HEAD nêu trên

Năm workflow cùng exact HEAD đã SUCCESS:

| Workflow | Run ID | Kết quả |
|---|---:|---|
| Android CI | 49331815835 | SUCCESS |
| CodeQL | 49331815553 | SUCCESS |
| Clean Source Guard | 49331815580 | SUCCESS |
| History Pagination Evidence Probe | 49331815782 | SUCCESS |
| Data Pool Validation | 49331815773 | SUCCESS |

Lưu ý bắt buộc: CI SUCCESS chỉ xác nhận các bước kiểm tra được cấu hình. Nó **không tự chứng minh** production Data Pool có đủ 161 kỳ Canonical TRUE cho từng stream, cũng không chứng minh production Neural Trainer đã chạy.

### Kết luận tiến độ “5 bước trước đó”

Cuộc trao đổi trước đã đặt ra 5 bước nghiệm thu theo hạng mục dữ liệu:

1. Discovery cursor/checkpoint.
2. Phân trang all-time.
3. Canonical Data Pool thật: 161 kỳ liên tiếp/stream.
4. Production signing/build/publish.
5. Nghiệm thu tích hợp cuối cùng.

Sau đó chủ dự án đã điều chỉnh phạm vi: **chỉ thu thập 200 kỳ gần nhất mỗi stream, không truy lịch sử all-time**.

Đánh giá hiện tại:
- Bước 1: PARTIAL — có giới hạn intake 200 và chọn ID gần nhất; chưa có persistent source-index checkpoint, index vẫn được tải lại ở mỗi bulk run.
- Bước 2: SUPERSEDED / NOT REQUIRED — yêu cầu all-time đã bị chủ dự án hủy; không tiếp tục crawl lịch sử sâu.
- Bước 3: PARTIAL — đã có probe live 200 kỳ và kiểm tra CI, nhưng chưa có bằng chứng production Data Pool/Canonical thật đủ 161 kỳ liên tục, TRUE, quorum 2/3 trên cả năm stream.
- Bước 4: NOT ACCEPTED — Release signing/build/publish production chưa được nghiệm thu.
- Bước 5: NOT STARTED — phụ thuộc đóng các bước trước và kiểm thử toàn bộ end-to-end.

**Vì vậy, theo chuỗi năm bước này: đã hoàn thành 0/5 ở mức nghiệm thu cuối; bước 2 được hủy theo thay đổi yêu cầu, bước 1 và bước 3 mới PARTIAL.** Không ghi nhận PARTIAL thành PASS.

---

## 1. Yêu cầu đã được chủ dự án xác nhận — không được tự ý thay đổi

### 1.1 Nguồn dữ liệu và cửa sổ thu thập

Ba nguồn được policy hiện hành liệt kê:
- XSKT: `XSKT_COM_VN`
- Minh Ngọc: `MINH_NGOC_NET_VN`
- Minh Chính: `MINH_CHINH`

Không được lấy dữ liệu trực tiếp từ website/API Vietlott. LOTOSI lưu kết quả của các sản phẩm Vietlott, nhưng chỉ thu thập qua ba nhà cung cấp trung gian đã duyệt: XSKT.com.vn, Minh Chính và Xổ Số Minh Ngọc. Phải tách product/operator identity (Vietlott game) khỏi ingestion-provider provenance (domain thực tế phục vụ response bytes). Một page của nhà cung cấp có thể hiển thị nhãn Vietlott mà không làm thay đổi source identity; metadata luôn ghi host và URL thực tế.

Mỗi stream chỉ intake **200 Draw ID tự nhiên mới nhất**. Không crawl all-time, không dùng cursor lịch sử sâu, không lấy thêm dữ liệu cũ để bù một điều kiện coverage. Những dữ liệu cũ đã có trong Canonical History/backup không được xóa.

### 1.2 Readiness input window

Chính sách ngày 11/12/2026:
- Mỗi sản phẩm dùng 161 Draw ID tự nhiên liên tiếp.
- 200 là giới hạn reservoir thu thập; 161 là input window cho training/forecast.
- Lotto 5/35 là **một stream ALL_SESSIONS**, tổng 161 Draw ID, giữ nguyên từng session `DAY_13` và `NIGHT_21`.
- Không áp dụng minimum coverage 365 ngày cho LOTTO 5/35. Hai session mỗi ngày được đánh giá theo số Draw ID tự nhiên và lịch session, không theo 365 ngày.
- Không được tự thay đổi số 161 hoặc thay thành 161 kỳ/session.
- Quorum 2/3 nguồn vẫn là điều kiện Canonical TRUE.

Tài liệu chính sách: `HANDOFF/LOTOSI_FIXED_161_DRAW_INPUT_WINDOW_POLICY_2026-12-11.md` và `docs/MASTER_RAW_INTAKE_INCREMENTAL_POLICY.md`.

### 1.3 Bảo toàn

- Không thay đổi thuật toán dự báo SHADOW hiện hữu.
- Không thay đổi weights hiện hữu.
- Không trộn model state/checkpoint giữa năm model stream.
- Không ghi UNPARSED vào Canonical History.
- Không biến raw HTTP response, index link hoặc duplicate capture thành draw.
- Giữ chính xác payload: Mega 6/45; Power 6/55 (SPECIAL khác MAIN); Lotto 5/35 (BONUS 1–12 được phép trùng MAIN); Max 3D và Max 3D Pro (20 token theo nhóm giải, giữ token 3 ký tự và leading zero).
- Android minimum API 30.
- GitHub Data Pool là nguồn bootstrap cho APK; lần chạy đầu tải Data Pool từ GitHub và xác minh manifest/archive/hash trước khi apply.

---

## 2. Trạng thái thu thập 200 kỳ — bằng chứng live mới nhất

Artifact: `LOTOSI-History-Pagination-Probe`  
Run ID: `49331815782`  
Artifact ID: `16779760614`  
Source HEAD: `88a6fbbb1458773001f98239e213e2e2e42a9efe`  
Captured: `2026-12-14T16:14:24.025Z`  
ZIP SHA-256: `a4680dcb2e14496d4abcd02269682d8514fe86d65565f1fe5ddf5e2fe9f60aa`  
ZIP bytes: 1,265,180; entries: 156.

Manifest ghi:
- `collectionScope=LATEST_200_PER_PRODUCT_STREAM_ONLY`
- `targetDrawsPerStream=200`
- `deepHistoryTraversal=false`

XSKT:
| Stream | HTTP | Kết quả probe | Ghi chú |
|---|---:|---:|---|
| MEGA_6_45 | 200 | 217 DOM/link results | Selector cần đảm bảo đúng 200 Draw ID stream |
| POWER_6_55 | 200 | 217 DOM/link results | Selector cần đảm bảo đúng 200 Draw ID stream |
| MAX_3D | 200 | 216 DOM/link results | Selector cần đảm bảo đúng 200 Draw ID stream |
| MAX_3D_PRO | 200 | 217 DOM/link results | Selector cần đảm bảo đúng 200 Draw ID stream |
| LOTTO_5_35 | 200 | 231 DOM/link results | Index chứa hai phiên/slot; cần identity/draw selection chuẩn |

Minh Ngọc:
| Stream | HTTP | Số bản ghi | AJAX requests |
|---|---:|---:|---:|
| MEGA_6_45 | 200 | 200 | 19 |
| POWER_6_55 | 200 | 200 | 19 |
| MAX_3D | 200 | 200 | 19 |
| MAX_3D_PRO | 200 | 200 | 19 |
| LOTTO_5_35 | 200 | 200 | 19 |

Đánh giá:
- Đã xác nhận các trang index hoạt động và cơ chế tải vừa đủ 200 phía Minh Ngọc.
- XSKT trả nhiều hơn 200 node/link trên DOM. Cần chứng minh parser/selector giới hạn đúng 200 **natural DrawIdentity** sau khi xét product/slot, không đếm thô HTML nodes.
- Probe là read-only, không nhập vào Canonical History và không phải bằng chứng 2/3 quorum.
- Artifact này **không phải** production SQLite/Data Pool.

---

## 3. Tồn đọng dữ liệu/Raw Lake/Data Pool

### 3.1 Persistent source-index checkpoint — OPEN

Code `BulkSourceReservoirCoordinator.kt`:
- Có `DEFAULT_RECORDS_PER_PRODUCT=200`.
- Constructor fail-closed nếu `maxRecordsPerProduct != 200`.
- Hợp nhất Draw ID từ ba approved providers, loại numeric Draw ID mơ hồ, sắp xếp giảm dần và `.take(200)`.
- Sau đó mới lấy exact-identity observation theo nhu cầu quorum.

Khoảng trống:
- Ba discovery index vẫn bị request lại mỗi bulk run.
- Chưa có persistent source-specific index checkpoint có source/product/slot, fetchedAt, ETag/Last-Modified nếu provider hỗ trợ, raw SHA-256, parser version, captured IDs và bounded-window marker.
- Chưa có kiểm chứng restart/retry/304/no-change và stale checkpoint.
- Checkpoint tuyệt đối không được advance sang lịch sử cũ ngoài latest-200.

### 3.2 Exact identity corroboration và evidence reuse — OPEN/PARTIAL

Đã có reuse evidence khi source + identity + SHA-256 + normalized result khớp.
Cần kiểm chứng thực tế:
- Chỉ request nguồn còn thiếu evidence cho exact identity.
- Không fetch lại source evidence đã lưu và hợp lệ.
- Duplicate raw capture không tạo bản ghi lặp.
- Một nguồn không bao giờ đủ Canonical TRUE.
- Hai nguồn độc lập phải khớp exact identity, slot, draw date và normalized payload.
- Third source dissent vẫn lưu audit; không ghi đè verified canonical.

### 3.3 Raw Lake và Backup/Restore — PARTIAL (code/test có, chưa chốt nghiệm thu end-to-end)

Mục tiêu:
- Một Master Raw Evidence Lake append-only.
- Tách verified source evidence và UNPARSED captures.
- Raw record có provenance; SHA-256; duplicate detection.
- Backup/Restore không biến UNPARSED thành Canonical.
- Không xóa/ghi đè evidence cũ.

Cần chứng minh:
- ZIP backup chứa tất cả metadata/body blobs cần thiết.
- Restore round-trip giữ chính xác file counts, SHA-256, identities, provenance.
- Corrupt/missing body fails closed.
- Không import UNPARSED vào Canonical.
- Test trên backup thật từ thiết bị/production-like DB, không chỉ fixture.

### 3.4 Canonical Data Pool production — BLOCKED

Builder `tools/data-pool/build_data_pool.py` có kiểm tra:
- SQLite schema version 3.
- Năm stream keys chính xác.
- Canonical rows phải `TRUE`.
- Evidence reference có metadata và raw blob.
- 2-of-3 evidence tối thiểu.
- Minimum 161 draws/stream.
- Archive SHA-256, Release manifest.

Workflow Data Pool Validation run `49331815773` gồm:
1. Checkout exact event commit.
2. Set up Python 3.12.
3. Compile data-pool tools.
4. Test data-pool completeness, quorum, payload and raw-evidence integrity.

Workflow này **không** dựng Data Pool thật từ live SQLite của thiết bị. Artifact list trống. Do đó không được báo production Data Pool PASS.

Còn thiếu:
- SQLite canonical backup/export thực của thiết bị.
- Inventory chính xác theo product + slot, draw IDs, oldest/newest, duplicate/gaps.
- Evidence metadata + raw body files đối chiếu được.
- Ít nhất 161 Draw ID tự nhiên liên tiếp Canonical TRUE cho mỗi stream.
- Quorum 2/3 độc lập, không suy ra từ số raw captures.
- Build Data Pool ZIP và manifest thật.
- Kiểm tra ZIP CRC, SHA-256 và import/read-back.
- Xác nhận Github Release `data-pool-current` trỏ đúng asset/manifest.
- APK lần đầu tải, validate, apply và restore không mất dữ liệu.

Lưu ý: `GitHubDataPoolBootstrapper.kt` hiện yêu cầu `minimumDrawsPerStream=161`, năm stream count >=161, schema version 3 và quorum 2. Giữ nguyên trừ khi có quyết định kỹ thuật mới được chủ dự án chấp thuận. LOTTO 5/35 không bị khóa 365 ngày.

---

## 4. Neural Training — tồn đọng P0/P1

### 4.1 Điều đã có

- Admission policy và `EvaluateStoredTrainingAdmissionUseCase`.
- Immutable Dataset Snapshot và history fingerprint.
- Validated Feature Dataset/Artifact readers.
- Feature semantic Catalog data contracts.
- `LotterySupervisedTrainingExampleBuilder` ghép sequence tensor với target chính xác từ cùng snapshot.
- `AdmittedNeuralTrainingPipeline` fail-closed shell.
- File checkpoint repository/codec với SHA-256, immutable read-back.
- File training receipt repository/codec.
- P9 read-only audit report.

### 4.2 Lý do trainer chưa được kết nối — xác minh tại AppContainer.kt

AppContainer khởi tạo `AdmittedNeuralTrainingPipeline` bằng executor giả lập trả về:
`completed=false`, detail `No production trainer is wired; execution remains disabled.`

Vì vậy pipeline shell không thể train.

Ngoài ra:
- Dashboard có event `AuditNeuralTraining` và method đọc P9 report.
- Không có caller từ Dashboard gọi `AdmittedNeuralTrainingPipeline.run()`.
- `LOTOSIModelRegistry.kt` tự bắt buộc `trainingEnabled=false`, `candidateSelectionEnabled=false`, `promotionEnabled=false`, `championEntryId=null`.
- D4 model-family proposal là PROPOSAL, không phải model runtime được chấp thuận.
- Không thấy ML/Neural runtime dependency trong `app/build.gradle.kts`; dependencies hiện tại gồm AndroidX, coroutines, WorkManager, Jsoup, OkHttp, BouncyCastle và test dependencies.

### 4.3 Feature Catalog — BLOCKED

D2 source remediation CAT-01/02/03 + LIN-01/02 có hồ sơ CI; nhưng:
- 7 production Catalog scopes vẫn DRAFT.
- Chưa có approval reference/authorized reviewer cho từng immutable Catalog ID.
- D1 live DB evidence/inventory chưa nghiệm thu.
- Không được tạo approval giả chỉ để mở gate.
- Cần hoàn tất independent review theo hồ sơ D2 và xác minh đúng Catalog semantic digest.

Các finding cần theo dõi trong D2 dossier:
- Crosswalk metric ↔ formula ID/version ↔ calculator.
- Catalog semantic identity bound vào FeatureDataset/Artifact/Training lineage.
- Lineage theo field/lookback hoặc khả năng replay đủ để kiểm chứng.
- Parity/boundary tests, bao gồm MAX 3D PRO.

### 4.4 D4 model runtime specification — BLOCKED

Bốn họ phương pháp đã được đề xuất:
1. ARIMA / Statistical Time Series.
2. LSTM / Deep Learning.
3. Random Forest / XGBoost.
4. Monte Carlo / Simulation (baseline, không có optimizer/weights).

Năm stream riêng:
- AI_POWER / POWER_POOL.
- AI_MEGA / MEGA_POOL.
- AI_LOTTO / LOTTO_POOL / ALL_SESSIONS.
- AI_MAX3D / THREED_SHARED_POOL.
- AI_MAX3D_PRO / MAX_3D_PRO_POOL.

Cần owner/spec review rõ:
- Architecture cho từng family/stream.
- Label/target/output contracts.
- LSTM hidden size, loss, optimizer và hyperparameters đang chỉ là proposal.
- LOTTO MAIN/BONUS output separation; session encoding.
- POWER SPECIAL không trùng MAIN.
- MAX 3D prize-group target, giữ multiplicity và token leading zero.
- Max 3D/Max 3D Pro tách model state.
- RF/XGBoost/ARIMA serialization/runtime.
- Monte Carlo record riêng, không ghi Neural receipt.
- OOS protocol và baseline.

Không tự lấy giá trị proposal thành production default.

### 4.5 D5 Typed Checkpoint và Resume — NOT IMPLEMENTED

Current `NeuralCheckpointCandidate` lưu opaque payload bytes, epoch, trainingStep, timestamp. `NeuralCheckpoint` thêm run/product/snapshot/fingerprint/modelVersion/SHA-256 và feature artifact/schema IDs.

Chưa có typed format bảo đảm restore:
- Architecture ID/hash, tensor names/shapes/dtypes và serialization version.
- Weights/buffers.
- Optimizer state, scheduler state nếu dùng, RNG state.
- Epoch/batch position/global step.
- Normalization/preprocessing state.
- Parent checkpoint/run/receipt IDs.
- Dataset Snapshot, Catalog, schema, fingerprint lineage.
- Model runtime/library version.
- Explicit resume request/select exact checkpoint.

Executor interface hiện chỉ `execute(command, featureDataset)`; chưa nhận exact source checkpoint/resume state.

### 4.6 D6 Neural Runtime — NOT IMPLEMENTED

Phải tạo runtime thật:
- Initialize/load state.
- Forward.
- Loss.
- Backpropagation.
- Optimizer update.
- Train/validation split theo chronology.
- Early stopping chỉ trên train-validation.
- Determinism/seed.
- Serialize/restore.
- Inference adapter và typed output.

Không được giả vờ train hoặc trả SUCCEEDED nếu không có optimizer update và checkpoint read-back hợp lệ.

### 4.7 D7 Training Orchestrator — NOT WIRED

Thiếu:
- Run lifecycle RUNNING/SUCCEEDED/FAILED/CANCELLED.
- Start/stop/cancel/retry.
- Background Worker/job coordination; không giữ training trong UI thread.
- Duplicate run protection và concurrency lock.
- Per-stream queue/resource budgeting.
- App restart recovery.
- Pipeline caller thật.
- P9 receipt reconciliation: run → receipt → checkpoint → parent/resume lineage.
- Error/retry telemetry.

### 4.8 D8 OOS / validation và D9 registry/promotion

D8:
- Rolling-origin OOS mới cho từng model candidate.
- Forecast freeze trước draw; actual chỉ đọc sau draw.
- Exact same targets/cutoffs cho comparator.
- Calibration/Brier/log loss khi dùng probability.
- Top-k metrics, confidence interval, bootstrap, multiple-testing correction, DM-HAC khi phù hợp.
- Model candidate không được sửa weights từ OOS rồi báo cùng OOS đó như test độc lập.

D9:
- Durable Model Registry và model artifact loading.
- Model version + config/architecture/feature schema hashes.
- Candidate/champion selection.
- Explicit owner approval, promotion/rollback.
- Không cập nhật production predictor hiện tại khi chưa được duyệt.

---

## 5. Build, release, APK và đồng bộ GitHub Data Pool

Chưa nghiệm thu:
- Production signing secrets/keystore ở môi trường release thật.
- `verifyReleaseHardening` với production keystore thật.
- Assemble signed production Release APK.
- APK SHA-256 và signing certificate fingerprint.
- GitHub Release `data-pool-current` publish + manifest/assets verified.
- App trên thiết bị Android 11/API30+ lần đầu cài đặt, tải GitHub Data Pool, xác minh hash, apply database, restart và verify counts.
- Incremental update tiếp theo chỉ apply khi commit/hash mới hợp lệ.
- Backup/Restore sau bootstrap và sau cập nhật.
- APK release artifact cuối cùng phải đồng bộ đúng source SHA/manifest/Data Pool commit.

Android CI PASS chỉ xác nhận workflow CI; production release chưa có bằng chứng.

---

## 6. Ma trận backlog để phiên mới tiếp tục

| ID | Hạng mục | Trạng thái | Điều kiện đóng |
|---|---|---|---|
| B01 | Latest-200 scope | IMPLEMENTED + PROBE PASS | Parser/coordinator integration test xác nhận đúng 200 identities/product |
| B02 | XSKT DOM over-return | OPEN | Chứng minh selector 200 DrawIdentity/product, đặc biệt Lotto slots |
| B03 | Minh Ngọc latest-200 | PROBE PASS | Parser/provider contract test, identity order/duplicates |
| B04 | Minh Chính latest-200 | PARTIAL | Probe, parse contract và cross-source identity evidence |
| B05 | Persistent index checkpoint | OPEN | Restart/retry/no-change tests, bounded latest-200 only |
| B06 | Exact evidence reuse | PARTIAL | Live evidence reuse/retry metrics, no duplicate writes |
| B07 | Raw Lake backup/restore | PARTIAL | Real DB round-trip, CRC/SHA and UNPARSED isolation |
| B08 | Live SQLite inventory D1 | BLOCKED | Device backup/export, full inventory |
| B09 | Canonical Data Pool production | BLOCKED | Five streams, 161 continuous TRUE each, quorum 2/3, real archive |
| B10 | GitHub Data Pool bootstrap | PARTIAL | Real published asset and on-device bootstrap test |
| B11 | 7 Catalog semantic approval D2 | BLOCKED | Independent authorized approval per exact Catalog ID |
| B12 | D4 architecture review | BLOCKED | Approved family/stream architecture and targets |
| B13 | D5 typed checkpoint/resume | NOT STARTED | Versioned encode/decode, restore and lineage tests |
| B14 | D6 LSTM runtime | NOT STARTED | Actual forward/backward/optimizer train step and deterministic tests |
| B15 | D6 ARIMA runtime | NOT STARTED | Fit/forecast/serialization and tests |
| B16 | D6 RF/XGBoost runtime | NOT STARTED | Fit/predict/serialization and tests |
| B17 | Monte Carlo baseline | PARTIAL/PROPOSAL | Reproducible runner, exact constraints, uncertainty report |
| B18 | D7 orchestrator | NOT STARTED | Background run lifecycle, retry/cancel/restart |
| B19 | P9 audit lineage | PARTIAL | End-to-end receipt/checkpoint/run/resume reconciliation |
| B20 | D8 OOS | PARTIAL existing framework; new models absent | Frozen independent OOS evidence per candidate |
| B21 | D9 Registry/promotion | NOT STARTED | Durable model registry, champion, approval and rollback |
| B22 | Production signed APK | NOT ACCEPTED | Real production signing/build/release, SHA256 |
| B23 | APK GitHub Data Pool sync | NOT ACCEPTED | Physical device first-run and incremental update acceptance |
| B24 | Final PR #31 merge | BLOCKED | All acceptance criteria, exact-head CI and review |

---

## 7. Thứ tự triển khai tiếp theo — không bỏ bước

### Giai đoạn 1 — Hoàn thiện bước 3/5 dữ liệu
1. Dừng mọi all-time probe. Chỉ xử lý latest 200.
2. Kiểm tra XSKT parser cắt đúng 200 DrawIdentity mỗi stream; không đếm DOM links/slot phụ.
3. Thêm regression test Minh Ngọc 200, XSKT 200, LOTTO ALL_SESSIONS 200 combined.
4. Hoàn thiện Minh Chính current-window cross-check.
5. Bổ sung persistent source-index checkpoint trong phạm vi latest-200.
6. Kiểm tra exact-source evidence reuse và quorum 2/3.
7. Thu thập SQLite thật từ thiết bị; build Data Pool thật.
8. Chứng minh 161 consecutive Draw IDs / Canonical TRUE / quorum 2/3 cho mỗi stream.
9. Chỉ sau đó xác nhận bước 3 PASS.

### Giai đoạn 2 — Bước 4/5 production release
10. Verify Data Pool manifest/ZIP/SHA/CRC.
11. Publish GitHub Release `data-pool-current`.
12. Signed production APK, signing certificate and SHA.
13. Test first install/bootstrap và incremental sync trên Android 11+.
14. Backup/restore round trip.

### Giai đoạn 3 — AI Training D4–D9
15. D1 live DB proof và D2 semantic Catalog approvals.
16. D4 approve model family/stream specification.
17. D5 typed checkpoint and Resume.
18. D6 LSTM runtime first as isolated SHADOW; then ARIMA/RF/XGBoost; Monte Carlo separate.
19. D7 orchestrator/work manager/P9.
20. D8 independent OOS.
21. D9 durable registry/champion/promotion/rollback.
22. No production promotion until explicitly approved.

### Giai đoạn 4 — Bước 5/5 nghiệm thu tổng thể
23. Full regression + CI exact HEAD.
24. Check file/test/source counts, PR diff, dependency, source guard and CodeQL.
25. Confirm one Master Baseline, data source invariants, APK sync, backup/restore.
26. Final evidence bundle: commit SHA, workflow IDs, artifacts, SHA-256, APK signing fingerprint, DB inventory and acceptance matrix.
27. PR #31 only merged after all required gates have PASS and owner approval.

---

## 8. Lệnh/điểm bắt đầu cho phiên kế tiếp

1. Mở repository `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`.
2. Mở PR #31, branch `fix/master-raw-intake-incremental`.
3. Xác nhận HEAD hiện tại trước khi sửa; không dùng SHA cũ để ghi file nếu branch đã thay đổi.
4. Đọc file này trước mọi thao tác.
5. Tiếp tục backlog **B02 → B04 → B05 → B06 → B08 → B09**, không nhảy thẳng sang Training.
6. Không sửa AppContainer/Neural runtime cho đến khi dữ liệu và D1/D2/D4 acceptance dependency được chốt; có thể chuẩn bị D5 design độc lập nhưng không bật execution.
7. Không merge, không publish production APK và không đổi thuật toán/nguồn dữ liệu.

### Các nguồn chính trong repository

- `docs/MASTER_RAW_INTAKE_INCREMENTAL_POLICY.md`
- `HANDOFF/LOTOSI_FIXED_161_DRAW_INPUT_WINDOW_POLICY_2026-12-11.md`
- `HANDOFF/LOTOSI_P7_NEURAL_RUNTIME_CHECKPOINT_RESUME_AUDIT_2026-12-06.md`
- `HANDOFF/LOTOSI_D2_FEATURE_CATALOG_AUDIT_AND_APPROVAL_DOSSIER_2026-12-10.md`
- `HANDOFF/LOTOSI_D4_MODEL_RUNTIME_SPECIFICATION_2026-12-10.md`
- `HANDOFF/LOTOSI_D4_3_MODEL_FAMILY_PROPOSAL_2026-12-10.md`
- `HANDOFF/LOTOSI_D4_3C_SUPERVISED_TRAINING_EXAMPLE_BUILDER_2026-12-10.md`
- `app/src/main/java/com/lotosi/app/data/BulkSourceReservoirCoordinator.kt`
- `app/src/main/java/com/lotosi/app/data/GitHubDataPoolBootstrapper.kt`
- `tools/data-pool/build_data_pool.py`
- `app/src/main/java/com/lotosi/app/domain/TrainingHistoryWindowPolicy.kt`
- `app/src/main/java/com/lotosi/app/domain/AdmittedNeuralTrainingPipeline.kt`
- `app/src/main/java/com/lotosi/app/domain/NeuralCheckpoint.kt`
- `app/src/main/java/com/lotosi/app/domain/TrainingReceipt.kt`
- `app/src/main/java/com/lotosi/app/domain/LOTOSIModelRegistry.kt`
- `app/src/main/java/com/lotosi/app/AppContainer.kt`
- `app/src/main/java/com/lotosi/app/presentation/DashboardViewModel.kt`

---

## 9. Changelog báo cáo

- 2026-12-14: Chốt status PR #31/HEAD và 5 workflow exact-head.
- 2026-12-14: Đối chiếu artifact latest-200 probe; ghi nhận XSKT DOM over-return và Minh Ngọc đúng 200/stream.
- 2026-12-14: Chốt số bước cũ: 0/5 nghiệm thu cuối; bước all-time bị superseded theo chủ dự án.
- 2026-12-14: Xác định index checkpoint chưa có, Data Pool Validation không dựng live device DB.
- 2026-12-14: Tổng hợp Neural D4–D9 và điều kiện release/merge còn thiếu.

**Báo cáo này là tài liệu handoff/trạng thái, không phải tuyên bố tất cả hạng mục đã sửa hoặc PASS.**
