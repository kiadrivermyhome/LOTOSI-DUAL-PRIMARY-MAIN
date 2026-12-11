# LOTOSI — MASTER HANDOFF / AUDIT / WORK PLAN

**Cập nhật:** 11/12/2026 — 17:23:37 ICT (UTC+7)  
**Repository chuẩn:** kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN  
**Nhánh chuẩn:** main  
**Main baseline:** e87892ce03be0ace939844387bd03131c99fc6c6  
**PR đang xử lý:** https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/pull/26  
**PR #25:** đã merge vào main; chính sách 161 Draw ID đã nằm trên main.  
**Working branch hiện dùng:** work/d-ai-learning — không tạo nhánh mới.

> Đây là bản bàn giao hiện hành cho chat tiếp theo. Đọc tài liệu này trước khi tiếp tục. Không dùng báo cáo 07/12 hoặc D5 ngày 06/12 làm trạng thái hiện tại nếu nội dung mâu thuẫn với mã nguồn và báo cáo này.

## 1. Trạng thái tổng quát

| Hạng mục | Trạng thái |
|---|---|
| Dự án | XỔ SỐ KIỂU MỸ; độc lập, không tích hợp Vietlott |
| Sản phẩm | POWER 6/55, MEGA 6/45, LOTTO 5/35, MAX 3D, MAX 3D PRO |
| Android | minSdk 30, targetSdk 35, versionName 1.0.2 |
| Canonical history | SQLite lotosi-canonical-history.db, schema version 3 |
| Nguồn dữ liệu | XSKT.com.vn, Minh Chính, Xổ Số Minh Ngọc |
| Quorum | 2/3 nguồn độc lập khớp đúng product + Draw ID + ngày + slot + payload |
| Training input | Chính xác 161 natural provider Draw IDs cho mỗi product stream |
| LOTTO 5/35 | 161 kỳ gộp trong ALL_SESSIONS; giữ riêng DAY_13/NIGHT_21 |
| Feature Store | Có schema/catalog/calculator registry; catalog còn DRAFT, production build chưa được mở |
| Neural Training / Resume / Promotion | DISABLED |
| Dữ liệu thực trên điện thoại | UNKNOWN — chưa có backup SQLite từ thiết bị để kiểm đếm |
| Release công khai | Chưa tìm thấy GitHub Release đã publish |
| Repository visibility | GitHub hiện trả về public; cần chủ dự án xác nhận nếu yêu cầu bảo mật là Private |

## 2. Giờ nghiệp vụ — chuẩn duy nhất UTC+7

### 2.1 Quy tắc

- Múi giờ nghiệp vụ duy nhất: Asia/Ho_Chi_Minh (ICT, UTC+07:00).
- Ngày nhập, ngày tra cứu nguồn, lịch phiên, cutoff, ngày mục tiêu, thời điểm thao tác, giao diện và báo cáo công việc đều phải diễn giải/hiển thị theo ICT.
- Timestamp lưu trữ vẫn là Instant hoặc UTC epoch milliseconds. Không cộng thêm 7 giờ vào giá trị đã lưu.
- Chuyển LocalDate + LocalTime sang Instant đúng một lần theo LOTOSITime; chuyển ngược từ Instant về ngày nghiệp vụ cũng phải dùng cùng zone.
- LOTTO 5/35: DAY_13 = 13:00 ICT; NIGHT_21 = 21:00 ICT; result availability metadata = 13:10 và 21:10 ICT.
- Các sản phẩm còn lại: 18:00–18:30 là publication/draw reference window ICT, không được coi là timestamp phát hành kết quả chính xác nếu nguồn không công bố.
- Log GitHub có thể lưu UTC; khi bàn giao cho người dùng phải quy đổi sang ICT và ghi rõ UTC+7.

### 2.2 Thay đổi trong PR #26

Đã tạo app/src/main/java/com/lotosi/app/domain/LOTOSITime.kt làm nguồn zone/clock chuẩn. Đã chuyển các điểm thời gian trong:
- AppContainer, UpdateAllGamesCoordinator, LatestDrawDiscoveryCoordinator.
- DashboardViewModel, DashboardViewModelFactory, DashboardUiStateReducer, DashboardScreenRenderer.
- PrimarySourceEndpointResolver và PrimarySourceHtmlParser.
- Six-number, LOTTO 5/35, G3 session/forecast, Candidate Bank, Forecast Receipt và Forecast Evaluation.
- Canonical-history coverage audit.

Đã thêm LOTOSITimeTest: kiểm tra 13:00, 21:00, 18:00 ICT, ranh giới ngày UTC→ICT và zone của app clock.

Đã sửa nhãn Backfill từng hiển thị sai 365 NGÀY và 180 NGÀY · ALL_SESSIONS thành:
- Bốn sản phẩm: 161 KỲ.
- LOTTO 5/35: 161 KỲ · ALL_SESSIONS.

Đã thêm test bảo vệ nhãn này cho cả sáu phiên.

### 2.3 Giới hạn cần giữ

DrawIdentity.drawAt ở một số parser được tạo từ slot-window anchor khi nguồn chỉ xác nhận ngày/slot, không phải giờ phát hành thực tế. Không được tự diễn giải anchor thành timestamp phát hành chính xác. G3 đã có ThreeDigitTargetSessionKey tách product + ngày địa phương + slot khỏi actual draw timestamp được xác minh sau đó. Không đổi schema timestamp hiện tại nếu chưa có thiết kế migration và backup thiết bị.

## 3. Kiểm định chính sách 161 Draw ID

Đây là số kỳ theo Draw ID tự nhiên, không phải số ngày lịch.

- Mỗi product stream phải có đúng 161 Draw ID tự nhiên mới nhất, liên tiếp, không thiếu, trùng, sai định dạng hoặc đảo thứ tự.
- Chọn theo natural provider Draw ID; timestamp chỉ là provenance, không dùng thay thế Draw ID.
- Thiếu 161, đứt chuỗi hoặc dữ liệu không hợp lệ: fail-closed; không tự bù, không sinh Draw ID, không âm thầm rút ngắn.
- POWER, MEGA, MAX 3D và MAX 3D PRO: mỗi product một cửa sổ riêng 161 kỳ.
- LOTTO 5/35: một cửa sổ ALL_SESSIONS 161 kỳ tổng; không phải 161 DAY_13 cộng 161 NIGHT_21. Mỗi row giữ slot thật.

Các đường vào đã được rà:
- Canonical History → Snapshot 161.
- Automatic Feature Preparation → cùng snapshot/fingerprint.
- Feature Dataset/Artifact → kiểm tra snapshot/schema/cutoff.
- Neural admitted pipeline → kiểm tra lại 161 nhưng trainer chưa hoạt động.
- ARIMA, Tabular, Supervised Sequence builders → đã có gate từ chối snapshot thiếu 161.
- MEGA/POWER, LOTTO, MAX 3D/MAX 3D PRO SHADOW forecast → dùng snapshot chung theo product.
- OOS/feedback → đọc Forecast Receipt và actual canonical đã đóng băng, không nạp actual tương lai vào training input.

Các lookback nhỏ hơn 161 như 39/78/117 hoặc 30/60/120/160 là cửa sổ tính feature bên trong snapshot, không phải thay thế cửa sổ đầu vào 161. Không tự ý tăng lookback hay thay predictor.

**Cảnh báo:** code đã áp dụng 161 không chứng minh điện thoại hiện có đủ 161 bản ghi TRUE cho từng stream. Chỉ backup SQLite thực tế và audit read-only mới xác nhận được dữ liệu thiết bị.

## 4. Nền tảng dữ liệu và đường đọc/ghi

### 4.1 Đường dữ liệu chính

Provider adapters → source observations → identity/payload validation → independent 2-of-3 quorum → immutable source evidence → Manual Refresh admission → SQLite canonical history.

Sau đó:

Canonical history → 161-draw Dataset Snapshot → SHADOW forecast / Feature preparation → immutable Forecast Receipt → matured-result evaluation → shared Evaluation journal → OOS / feedback reports.

Worker tự động chạy mỗi 15 phút để đồng bộ, đánh giá receipt đã trưởng thành, xử lý G3 OOS đủ điều kiện, kiểm tra feedback/history coverage và gọi automatic feature preparation. Worker không tự huấn luyện hoặc promote model.

### 4.2 Các store chính trong Android filesDir

| Dữ liệu | Đường lưu / repository | Trạng thái |
|---|---|---|
| Source evidence | immutable-source-evidence/ | Active |
| Canonical history | SQLite lotosi-canonical-history.db | Active writer duy nhất |
| Dataset snapshots | dataset-snapshots/ | Typed store |
| Semantic Feature Catalog | feature-catalog/ | DRAFT |
| Feature Store artifacts | feature-store/ | Typed writer; fail-closed khi catalog chưa duyệt |
| Numeric Forecast receipts | forecast-receipts/ | SHADOW receipts |
| Shared Evaluation journal | forecast-evaluations/ | Một journal kết quả authoritative |
| G3 Top-10 receipts | g3-top10-forecast-receipts/ | Active qua Candidate Bank workflow |
| G3 Candidate Banks | g3-candidate-banks/ | Active |
| G3 Candidate OOS reports | g3-candidate-oos-reports/ | Active khi receipt đủ điều kiện |
| P6 paired reports | p6-paired-champion-reports/ | Active qua paired comparison |
| Neural checkpoints | neural-checkpoints/ | Storage only; chưa có production decoder/resume |
| Training receipts | training-receipts/ | Storage/audit only; chưa có production trainer |

drawSyncCheckpoints lưu riêng trong SharedPreferences; không trộn với model checkpoints.

### 4.3 Backup / restore / migration

- Backup quét đệ quy file bền vững dưới filesDir, đồng thời tạo SQLite snapshot, lưu sync preferences, version metadata, kích thước và SHA-256.
- Restore kiểm tra archive path, digest, SQLite integrity, schema/user_version và foreign-key; từ chối restore vào store không rỗng hoặc ghi đè file khác nội dung.
- Restore hiện là restore-to-empty-store, không phải in-place migration.
- Mỗi file codec có version riêng; chưa có một app-wide schema migration registry.
- Chưa có backup thật từ điện thoại trong lần audit này. Không thực hiện migration hoặc sửa dữ liệu thiết bị khi chưa có bản backup độc lập đã kiểm chứng.

## 5. Các luồng đang sử dụng và luồng chưa nối

### 5.1 Đang nối/đang chạy

- Manual Refresh và Update All Games.
- Source adapters, parser, evidence store, quorum admission và SQLite canonical writer.
- 161 snapshot và history coverage audit.
- MEGA/POWER six-number SHADOW diagnostic/forecast.
- LOTTO 5/35 SHADOW diagnostic/forecast, giữ DAY_13/NIGHT_21.
- G3 session forecast, Candidate Bank, freeze, evaluation và OOS khi đủ receipt.
- P6 paired Champion–Challenger comparison thủ công; không tự đổi Champion/weights.
- P9 neural audit là read-only.
- Automatic worker và matured Forecast Receipt evaluation.
- Backup/restore UI path.

### 5.2 Đã đăng ký nhưng chưa có caller thực tế

1. RollingForecastOosEvaluationUseCase: chưa có UI/worker caller; numeric rolling OOS chưa chạy theo luồng riêng.
2. PlanP6ShadowChallengerRotationUseCase: chưa nối vào dashboard/worker; paired comparison có caller nhưng rotation planner chưa dùng.
3. CreateSnapshotAndBuildFeatureDatasetUseCase: wrapper orchestration chưa có caller; đường automatic đang đi qua PrepareAutomaticFeatureDatasetsUseCase → BuildPersistFeatureDatasetUseCase.
4. AdmittedNeuralTrainingPipeline: có object/store contracts nhưng không được gọi bởi UI/worker; production executor vẫn là stub trả completed=false. Đây là khóa an toàn có chủ ý, không được tự bật.
5. architectureTopology: metadata descriptor, không phải runtime router. Không coi việc tạo object này là đã có dynamic architecture execution.

Các repository/use case như readCanonicalPoolHistory, createG3CandidateBank, freezeG3TopTenForecast, evaluateG3TopTenForecast, compareAndPersist... có thể chỉ được gọi gián tiếp qua use case khác; không đánh dấu là dead code chỉ vì không có caller trực tiếp từ Activity.

**Nguyên tắc xử lý:** không xóa ngay các entry point trên. Trước hết xác minh caller toàn repository, test, backup/restore và file format. Sau đó hoặc nối vào đúng workflow đã duyệt, hoặc đánh dấu deprecated/remove bằng một change riêng.

## 6. Các thiếu sót và rủi ro còn lại

| Ưu tiên | Thiếu sót | Hệ quả |
|---|---|---|
| P0 | CI của PR #26 chưa hoàn tất | Chưa được merge thay đổi ICT vào main |
| P0 | Raw Capture Audit #15 từng fail do hard-coded run ID đã hết hạn artifact | Đã sửa trigger trong PR #26 sang workflow_run; cần một capture run mới để chứng minh |
| P1 | Không có backup SQLite thật từ thiết bị | Chưa xác nhận được 161 bản ghi thật cho 5 product streams |
| P1 | Parser timestamp anchor và actual provider timestamp chưa được phân biệt thống nhất ở mọi sản phẩm | Tránh coi giờ slot là giờ kết quả thực tế |
| P1 | LotteryProduct.isScheduled là compatibility filter cho forecast/OOS và vẫn được G3/3D engine sử dụng | Cần xác nhận lịch ngày/tuần này còn đúng; tuyệt đối không dùng nó làm quy tắc ingestion/backfill/training |
| P1 | Feature catalogs còn DRAFT; chưa có approval evidence cho production formulas/calculators | Feature Store chưa đủ điều kiện tạo dataset production |
| P1 | Chưa có runtime model được duyệt cho năm stream | Không có Neural Training/Resume thật |
| P1 | Chưa có checkpoint decoder/model-specific resume lineage đã duyệt | Không thể khôi phục/tiếp tục training an toàn |
| P2 | Rolling numeric OOS và P6 rotation planner chưa nối | Thiếu workflow đánh giá/ra quyết định đầy đủ |
| P2 | Không có GitHub Release đã publish được tìm thấy | Chưa xác nhận bản phát hành production có thể cài |
| P2 | Repository hiện public; còn 7 nhánh ngoài main | Rủi ro quản trị/bảo mật và nhầm nguồn code |

### Nhánh hiện có

- main: nguồn chuẩn.
- work/d-ai-learning: nhánh làm việc duy nhất đang tái sử dụng cho PR #26.
- work/d4-neural-runtime: workstream D4 còn tách riêng; không tự merge khi chưa duyệt runtime spec.
- fix/b-lotto-365-day-coverage-label và work/history-coverage-400-days: nhánh cũ mang giả định 365/400 ngày, không còn phù hợp với 161 Draw ID.
- fix/ci-release-signing-tag-only, security/debug-signing-rotation, work/ui-security-final: nhánh lịch sử của các PR trước.

Không tạo nhánh mới, không xóa nhánh, không tạo ZIP song song trong lần này.

## 7. Đánh giá điểm sẵn sàng

**6.5/10 — điểm readiness kỹ thuật của ứng dụng, không phải điểm độ chính xác dự đoán.**

| Năng lực | Điểm | Lý do |
|---|---:|---|
| Android platform/build/CI | 8.5/10 | API 30+, build/test/SQLite instrumentation có pipeline |
| Nguồn dữ liệu và integrity | 7.5/10 | 3 nguồn, 2/3 quorum, immutable evidence, canonical SQLite |
| Storage/backup | 7/10 | Typed stores, SHA-256, backup/restore fail-closed; chưa có device backup/migration |
| Forecast SHADOW | 6.5/10 | Các luồng chính đã nối, nhưng vẫn SHADOW và OOS chưa đầy đủ |
| Feature Store production | 4/10 | Catalog DRAFT, chưa có approval production |
| Neural training/resume | 2/10 | Runtime/decoder chưa được duyệt; đang DISABLED |
| Physical-device/release acceptance | 4/10 | Chưa có live device evidence và chưa xác nhận GitHub Release |

Ứng dụng có nền tảng dữ liệu và forecast SHADOW tương đối tốt, nhưng chưa nên đánh giá là sản phẩm AI production hoàn chỉnh.

## 8. Kế hoạch công việc tiếp theo

### Giai đoạn A — đóng PR #26
1. Hoàn tất Android CI, CodeQL và Clean Source Guard trên đúng HEAD mới nhất.
2. Sửa mọi lỗi compile/test nếu có; chỉ sửa lỗi trong phạm vi timezone/UI label/workflow.
3. Sau khi CI PASS, xin xác nhận merge vào main; không tự merge khi chưa được phép.
4. Sau merge, chạy workflow Raw Capture mới; xác nhận workflow_run tự lấy đúng artifact và Raw Capture Audit PASS.

### Giai đoạn B — xác nhận dữ liệu thật
1. Nhận backup app-private từ thiết bị Android 11+.
2. Tạo bản sao bất biến; audit read-only SQLite integrity, schema v3, row counts, evidence references và sequence.
3. Xác minh từng product có đúng 161 natural Draw IDs; LOTTO 5/35 là 161 total ALL_SESSIONS và slot identity không mất.
4. Nếu thiếu/đứt/trùng: báo cụ thể, không tự bù hoặc sửa lịch sử.

### Giai đoạn C — hoàn thiện data/feature layer
1. Phê duyệt schema/catalog/feature formula và calculator version cho từng product.
2. Chạy deterministic build hai lần, so sánh dataset ID/fingerprint và strict pre-target lineage.
3. Đọc lại artifact từ store và audit integrity.
4. Chỉ mở production feature admission khi tất cả approval evidence hợp lệ.

### Giai đoạn D — hoàn thiện AI runtime
1. Duyệt model specification riêng cho POWER, MEGA, LOTTO, MAX 3D, MAX 3D PRO.
2. Chỉ triển khai runtime sau khi duyệt architecture, tensor/target/loss/optimizer/hyperparameters và acceptance criteria.
3. Gắn runtime sau AdmittedNeuralTrainingPipeline; không tạo pipeline/checkpoint/receipt thứ hai.
4. Thêm model-specific checkpoint decoder, parent receipt lineage, resume validation, concurrency lock và failure recovery.
5. Giữ Training/Resume/Promotion DISABLED cho đến khi test OOS và approval gates đạt.

### Giai đoạn E — nối các workflow còn thiếu
1. Quyết định nối hay loại RollingForecastOosEvaluationUseCase.
2. Quyết định vai trò của PlanP6ShadowChallengerRotationUseCase; không tự động promote.
3. Quyết định giữ hay loại wrapper CreateSnapshotAndBuildFeatureDatasetUseCase sau khi xác nhận không có caller khác.
4. Chuẩn hóa semantics actual provider timestamp vs slot-window anchor.
5. Chạy G1 trên thiết bị thật: Manual Refresh, đủ năm sản phẩm/sáu slots, source disagreement, duplicate refresh, backup/restore.

### Giai đoạn F — release và quản trị
1. Xác nhận repo có phải chuyển Private theo chính sách bảo mật hay không.
2. Chỉ dọn các nhánh cũ sau khi xác nhận đã merge/không còn dữ liệu cần giữ.
3. Tạo tag và signed production release sau khi G1/G2/G3/D4/D5 gates hoàn tất.

## 9. CI evidence và tình trạng tại thời điểm bàn giao

### Main commit e87892ce03be0ace939844387bd03131c99fc6c6

- Android CI #880: SUCCESS; compile, unit tests, Debug APK và SQLite instrumentation API 35 PASS; instrumentation 31/31.
- CodeQL #396: SUCCESS.
- Clean Source Guard #1133: SUCCESS.
- Raw Capture Audit #15: FAILURE do workflow dùng run ID cố định 47258186563, artifact không còn tồn tại/hết retention.

### PR #26

- HEAD gần nhất tại thời điểm ghi: c912f4dfdde0893c7fe050b5dc196c451c4211a4.
- Clean Source Guard trên HEAD này: SUCCESS.
- Android CI và CodeQL: đang chạy.
- Một lần compile trước đó trên commit fb2e319 thất bại vì thiếu import LOTOSITime trong UpdateAllGamesCoordinator; đã thêm import ở commit c912f4d và đang chạy lại. Không được ghi nhận PASS trước khi run mới kết thúc.
- Workflow Raw Capture Audit mới chưa thể xác nhận cho tới khi PR được merge và một raw-capture run mới hoàn tất.

## 10. Quy tắc bắt buộc cho chat tiếp theo

1. Đọc file này trước; không yêu cầu người dùng nhắc lại bối cảnh.
2. Kiểm tra PR #26 và main HEAD hiện tại trước khi sửa.
3. Chỉ dùng một repository chuẩn và một nhánh làm việc đang có; không tạo nhánh/ZIP/log song song.
4. Không Vietlott; chỉ năm sản phẩm XỔ SỐ KIỂU MỸ nêu tại mục 1.
5. Mọi giờ báo cáo là ICT/UTC+7. Không cộng +7 vào epoch/Instant lưu trữ.
6. Không thay predictor algorithm, weights, source roster, quorum 2/3, 161 Draw-ID policy, training data, schema hoặc production pipeline khi chưa được duyệt.
7. Không merge, xóa nhánh, đổi visibility hoặc kích hoạt Training/Resume/Promotion khi chưa có xác nhận.
8. Mỗi change phải có test và CI trên đúng commit; ghi rõ PASS/FAIL/PENDING, không suy diễn.

**Bản bàn giao này là trạng thái kỹ thuật tại 11/12/2026; khi chat mới tiếp tục, phải refresh trạng thái GitHub/CI nhưng giữ nguyên các nguyên tắc và ranh giới ở trên.**
