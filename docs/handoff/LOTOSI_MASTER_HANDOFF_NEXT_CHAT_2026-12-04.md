# LOTOSI — MASTER HANDOFF FOR NEXT CHAT

**Ngày chốt:** 04/12/2026 (Asia/Ho_Chi_Minh)  
**Mục đích:** Tài liệu tiếp nối duy nhất cho các NEXT CHAT.  
**Nguyên tắc:** Đọc toàn bộ tài liệu này trước khi thực hiện bất kỳ thay đổi mã nguồn hoặc dữ liệu nào.

---

## 0. CÁCH ĐỌC VÀ PHÂN BIỆT TRẠNG THÁI

Các nhãn trong tài liệu:

- **USER-LOCKED:** Quy tắc người dùng đã trực tiếp chỉ định.
- **CODE-VERIFIED:** Đã kiểm tra trên GitHub `main` tại ngày bàn giao.
- **DESIGN-PENDING:** Thiết kế đã đề xuất/thống nhất về mặt hội thoại nhưng chưa có mã nguồn triển khai hoặc còn điểm cần xác định.
- **NOT-VERIFIED:** Chưa có bằng chứng kỹ thuật đủ để kết luận.

Không được biến nội dung `DESIGN-PENDING` thành tuyên bố đã triển khai hoặc đã PASS.

## 1. NGUỒN SỰ THẬT DUY NHẤT — GITHUB

- Repository chuẩn: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`
- Branch chuẩn: `main`
- Visibility đã kiểm tra: **Public**.
- Baseline lúc khởi tạo tài liệu: `223ccb914e813149ff04d7d11cd87f8535abdcc2` (lịch sử).
- **Current verified HEAD on 2026-12-04:** `5e3522618524e3277c8d24040ac836e6cf2b2aa9`.
- Latest Android CI: run `47307994950` — PASS.
- Latest Clean Source Guard: run `47307994863` — PASS.
- Latest accepted code remains on `main`; no additional branch or PR.
- Quy tắc tuyệt đối: **ONE SOURCE TREE / ONE MASTER BASELINE / ONE `main`**.

### Quy tắc GitHub

1. Luôn fetch HEAD, file SHA và nội dung hiện hành trước khi sửa.
2. Chỉ sửa cây mã nguồn chuẩn trên `main`; không tạo nhánh mới nếu chưa được người dùng cho phép hoặc không có lý do kỹ thuật thực sự bắt buộc.
3. Không tạo nhiều ZIP/baseline/cây mã nguồn song song.
4. ZIP đính kèm hoặc ZIP tham khảo không phải nguồn mã chuẩn; không giải nén ZIP để thay thế mã nguồn GitHub và không để CI lấy mã nguồn từ ZIP.
5. Không được tuyên bố đã commit, push, sửa hoặc PASS nếu chưa có phản hồi công cụ/log thực tế.
6. Sau mỗi thay đổi phải báo: commit SHA, file thay đổi, lý do, số file, test đã chạy, CI run ID và trạng thái.
7. Không lặp lại việc đã PASS trừ khi có bằng chứng hồi quy.

**Lưu ý về tài liệu cũ:** Hai HANDOFF ngày 03/12 tải lên trước đó có một số thông tin đã lỗi thời. Dùng trạng thái hiện hành trong tài liệu này: repository Public, nguồn chính thứ ba là Xổ Số Minh Ngọc, và `main` hiện đã có Android project thực tế. Không phục hồi các nội dung cũ đã bị thay thế.

## 2. NGUỒN DỮ LIỆU CHÍNH VÀ QUY TẮC XÁC MINH

### 2.1 Ba nguồn chính cố định — USER-LOCKED / CODE-VERIFIED

1. XSKT.com.vn — `xskt.com.vn`
2. Minh Chính — `minhchinh.com` (bao gồm host `www`)
3. Xổ Số Minh Ngọc — `xosominhngoc.net.vn`

Không tự ý thêm, xóa hoặc thay thế nguồn chính. Nguồn khác, nếu được cho phép sử dụng, chỉ là nguồn tham chiếu/dự phòng và không được tính vào quorum 2/3.

### 2.2 Quy tắc 2/3

Một kết quả chỉ được xác nhận `TRUE` khi **ít nhất 2 trong 3 nguồn chính khớp chính xác** trên cùng:

- Product ID;
- Draw ID hoặc định danh kỳ quay chuẩn;
- Ngày quay;
- Giờ/slot quay;
- Cấu trúc và toàn bộ kết quả đã chuẩn hóa.

Quy tắc:

- Không bắt buộc cả ba nguồn đều phản hồi.
- Một nguồn thiếu dữ liệu/không truy cập được không tự động tạo `CONFLICT`.
- Hai nguồn khớp, nguồn thứ ba khác: vẫn áp dụng quorum 2/3, nhưng phải giữ lại bất đồng và provenance; không âm thầm xóa.
- Không có cặp khớp: không `TRUE`, không được vào huấn luyện.
- Không ghép hai sản phẩm, hai kỳ hoặc hai slot khác nhau để tạo quorum.
- Nguồn dự phòng không thể thay thế một nguồn chính để đủ 2/3.

**Quan trọng:** `TRUE` là xác minh nguồn. Admission cho AI còn phải qua schema, active-source, raw evidence, SHA-256, parser version, chronology và integrity. Không được đồng nhất `TRUE` với quyền tự động chạy huấn luyện mà bỏ qua các cổng còn lại.

### 2.3 Biên nguồn và provenance

- Chỉ ghi nhận đúng website thực tế đã lấy dữ liệu; không gán nhãn nguồn khác với domain thực tế.
- Lưu exact page URL, provider domain, fetched-at timestamp, parser version, raw response bytes và SHA-256.
- Không lấy dữ liệu từ nguồn/đầu mối xổ số ngoài phạm vi được phê duyệt vào runtime, canonical history, feature store, backtest/OOS, forecast hoặc AI training.
- Nguồn cũ đã bị thay thế chỉ được giữ để giải mã bằng chứng lịch sử nếu cần; không được tính vào active quorum hoặc training.

### 2.4 Tình trạng adapter

- `PrimarySourceAdapter.kt` hiện là interface.
- Chưa có bằng chứng rằng ba concrete live adapters đã hoàn thiện và được kiểm tra bằng raw HTTP fixtures cho toàn bộ sản phẩm.
- Trang hiển thị/rendered text chỉ là bằng chứng khảo sát; chưa đủ làm parser contract sản xuất.
- Trước khi bật ingestion, phải có raw HTTP capture thực tế từ ba nguồn cho từng sản phẩm, bao gồm Lotto 13h/21h riêng biệt và ví dụ số 3D có số 0 đầu; tạo fixture bất biến, parser test và test lỗi trước.

## 3. PHẠM VI TRÒ CHƠI, SCHEMA VÀ LỊCH QUAY

### 3.1 Product IDs hiện có trong mã nguồn — CODE-VERIFIED

`SOURCE_POLICY.md` và `LotteryProduct.kt` hiện có năm sản phẩm:

| Product ID | Tên | Lịch | Khung giờ/slot |
|---|---|---|---|
| `POWER_6_55` | Power 6/55 | Thứ Ba, Năm, Bảy | 18:00–18:30 |
| `MAX_3D_PRO` | Max 3D Pro | Thứ Ba, Năm, Bảy | 18:00–18:30 |
| `MEGA_6_45` | Mega 6/45 | Thứ Tư, Sáu, Chủ Nhật | 18:00–18:30 |
| `MAX_3D` | Max 3D | Thứ Hai, Tư, Sáu | 18:00–18:30 |
| `LOTTO_5_35` | Lotto 5/35 | Hằng ngày | DAY_13 và NIGHT_21 |

18:00–18:30 là khung thời gian đã công bố, không phải timestamp chính xác. Lotto 5/35 có hai slot độc lập 13:00 và 21:00; không gộp kỳ ngày với kỳ tối.

### 3.2 Mở rộng 3D+ theo chỉ định mới — USER-LOCKED DESIGN / CODE-PENDING

Người dùng đã bổ sung **3D+** vào nhóm dữ liệu chung với Max 3D. Tuy nhiên, tại HEAD hiện tại, `3D+` chưa có Product ID trong enum hiện hữu và chưa được xác minh schedule/schema/adapter.

- Mục tiêu: thêm 3D+ vào nhóm sản phẩm LOTOSI.
- Không tự đoán draw schedule, result schema, trang nguồn hay mã sản phẩm của 3D+.
- Trước khi thêm vào `LotteryProduct`, source adapters, lịch sử và CI phải xác minh contract của sản phẩm.
- Phạm vi mục tiêu sau khi bổ sung: sáu game/model độc lập gồm Power 6/55, Mega 6/45, Lotto 5/35, Max 3D, 3D+, Max 3D Pro. Hiện mã nguồn mới biểu diễn năm sản phẩm; 3D+ là phần mở rộng chưa triển khai.

### 3.3 Schema số

- Mega 6/45: 6 số chính trong 1–45, không có số đặc biệt.
- Power 6/55: 6 số chính trong 1–55 và 1 số đặc biệt riêng.
- Lotto 5/35: 5 số chính trong 1–35 và số đặc biệt trong 1–12; số đặc biệt không tự động tính vào số trùng ABC.
- Max 3D/Max 3D Pro: giữ tên nhóm giải và từng mã 3 chữ số dưới dạng chuỗi; tuyệt đối không chuyển thành integer làm mất số 0 ở đầu.
- Schema cho 3D+ chưa được xác minh.

## 4. KIẾN TRÚC BỂ DỮ LIỆU ĐÃ ĐƯỢC NGƯỜI DÙNG CHỈ ĐỊNH

**Đây là thiết kế nghiệp vụ mục tiêu; chưa có bằng chứng các bể này đã được triển khai trong mã nguồn.**

### 4.1 Ba bể lớn cho ba trò chơi nhóm sáu số — USER-LOCKED

Có **3 bể lớn**:

1. `POWER_POOL` — Power 6/55
2. `MEGA_POOL` — Mega 6/45
3. `LOTTO_POOL` — Lotto 5/35

Mỗi bể lớn chứa ba bể nhỏ A/B/C, tổng cộng **9 bể nhỏ**:

| Bể lớn | Bể nhỏ A | Bể nhỏ B | Bể nhỏ C |
|---|---|---|---|
| `POWER_POOL` | `POWER_A` | `POWER_B` | `POWER_C` |
| `MEGA_POOL` | `MEGA_A` | `MEGA_B` | `MEGA_C` |
| `LOTTO_POOL` | `LOTTO_A` | `LOTTO_B` | `LOTTO_C` |

Quy ước số trùng, không xét vị trí:

- A: đạt ít nhất 3 số trùng.
- B: đạt ít nhất 4 số trùng.
- C: đạt ít nhất 5 số trùng.
- Lưu số lượng trùng chính xác; nhóm cao hơn cũng đạt các ngưỡng thấp hơn (ví dụ 5 số đạt A, B và C), trừ khi người dùng thay đổi quy ước phân tầng.
- Đối với Lotto 5/35, chỉ so sánh 5 số chính; số đặc biệt được giữ riêng và không cộng vào ABC.

### 4.2 Hai bể lớn cho nhóm 3D — USER-LOCKED

4. `THREED_SHARED_POOL`: chứa dữ liệu của **Max 3D và 3D+**.
5. `MAX_3D_PRO_POOL`: chứa dữ liệu Max 3D Pro riêng.

Không tạo ABC A/B/C cho 3D khi người dùng chưa đưa ra quy tắc tương ứng. Giữ mọi token 3 chữ số dưới dạng chuỗi.

### 4.3 Tổng số bể

- **5 bể lớn**: 3 bể cho ba trò chơi sáu số + 1 bể chung Max 3D/3D+ + 1 bể riêng Max 3D Pro.
- **9 bể nhỏ A/B/C** nằm bên trong ba bể lớn sáu số.
- Tổng cộng **14 thành phần bể logic nếu đếm cả 5 bể cha và 9 bể con**; không gọi nhầm thành 14 bể lớn.

Bể lớn là nguồn dữ liệu tổng thể để AI của game học; A/B/C là tầng phân loại/khai thác mẫu, không phải ba AI độc lập và không khóa AI chỉ học một nhóm A/B/C.

### 4.4 So khớp không phụ thuộc vị trí — USER-LOCKED

- So sánh theo tập hợp giá trị và số lượng phần tử giao nhau, không so sánh vị trí/index/thứ tự.
- Ví dụ `03, 12, 18, 25, 31, 42` và `12, 03, 25, 18, 40, 31` trùng 5 số dù thứ tự khác nhau.
- Mỗi bộ kết quả/dự đoán riêng lẻ vẫn phải tuân thủ quy tắc số hợp lệ và không lặp trong cùng bộ.
- Cho phép nhiều bộ dự đoán trong cùng một kỳ có các số giao nhau; không ép các bộ dự đoán phải loại trừ nhau.
- Không trộn số đặc biệt/bonus vào tập số chính khi tính ABC, trừ khi có quy tắc riêng được người dùng chấp thuận.

## 5. KIẾN TRÚC AI DỰ ĐOÁN — MỖI GAME MỘT AI RIÊNG

**USER-LOCKED:** Mỗi trò chơi có AI huấn luyện riêng. Không dùng chung model weights giữa các trò chơi.

| Game | Dataset pool | AI / Model riêng |
|---|---|---|
| Power 6/55 | `POWER_POOL` (gồm A/B/C) | `AI_POWER` |
| Mega 6/45 | `MEGA_POOL` (gồm A/B/C) | `AI_MEGA` |
| Lotto 5/35 | `LOTTO_POOL` (gồm A/B/C) | `AI_LOTTO` |
| Max 3D | `THREED_SHARED_POOL` | `AI_MAX3D` |
| 3D+ | `THREED_SHARED_POOL` | `AI_3D_PLUS` |
| Max 3D Pro | `MAX_3D_PRO_POOL` | `AI_MAX3D_PRO` |

### Ranh giới dữ liệu và mô hình

- Ba AI Power/Mega/Lotto học dữ liệu trong toàn bộ bể lớn của chính game đó; ABC là các nhóm con để phân tích, không phải giới hạn tập huấn luyện.
- Max 3D và 3D+ dùng chung một bể lưu trữ, nhưng có hai AI/model, hai quá trình train, hai Model ID và hai bộ weights/checkpoints độc lập.
- Max 3D Pro có bể dữ liệu và AI riêng.
- Không chia sẻ weights, optimizer state hoặc checkpoint giữa các game.
- Điểm cần khóa trước khi triển khai 3D+: bể `THREED_SHARED_POOL` là một kho chung nhưng cách mỗi AI đọc dữ liệu phải giữ Product ID. Mặc định an toàn là mỗi AI chỉ huấn luyện trên bản ghi đúng Product ID của mình; không trộn mẫu Max 3D và 3D+ vào cùng một model nếu chưa có lệnh rõ ràng của người dùng.

## 6. AI GIÁM SÁT VÀ CƠ CHẾ ĐIỀU PHỐI

Đề xuất kiến trúc giám sát được đặt ra trong hội thoại; **chưa có model/service thực tế trong source tree**:

1. `AI_MONITOR_DATA`: kiểm tra provider, draw identity, slot, schema, provenance, SHA-256, dữ liệu thiếu/trùng và bất đồng.
2. `AI_MONITOR_PATTERN`: giám sát các mẫu giao nhau, ngưỡng A/B/C, số lượng trùng và dấu hiệu bất thường.
3. `AI_MONITOR_TRAINING`: giám sát Dataset Snapshot, Admission Receipt, Pipeline Run ID, Checkpoint, Backtest và OOS.
4. `AI_SUPERVISOR_CORE`: tổng hợp trạng thái, điều phối giám sát và khóa admission khi cổng kiểm định không đạt.

Tổng kiến trúc mục tiêu: **6 AI dự đoán riêng theo game + 3 AI giám sát chuyên trách + 1 Supervisor = 10 AI/đơn vị AI**. Trong triển khai thực tế, các cổng quyết định an toàn phải được thực thi bằng quy tắc xác định/kiểm tra được; không giao cho mô hình AI quyền tự sửa kết quả quay, sửa dữ liệu gốc hoặc tự thay đổi weights.

Trạng thái giám sát nên thể hiện rõ `PASS`, `WARNING`, `REJECT`, `NOT_RUN`; luôn lưu lý do và bằng chứng. Monitor không được đánh dấu kết quả quay sai chỉ vì khác với dự đoán.

## 7. ĐIỀU KIỆN KÍCH HOẠT DỰ ĐOÁN KỲ TIẾP THEO

**USER-LOCKED:** Khi có kết quả kỳ quay đã xác minh và so với bộ dự đoán trước đó có từ 3 số chính trùng trở lên, hệ thống bắt buộc kích hoạt dự đoán cho kỳ kế tiếp bằng AI riêng của game đó.

Quy trình:

1. Nhận kết quả thực tế từ nguồn đã xác minh `TRUE` theo 2/3 và qua schema/provenance checks.
2. Tải các bộ dự đoán đã được lưu trước kỳ quay, đúng Product ID và đúng draw target.
3. So sánh giá trị số theo tập hợp, không xét vị trí.
4. Tính chính xác số lượng số chính trùng; lưu các số giao nhau và mã dự đoán/kỳ quay.
5. Nếu ít nhất một bộ dự đoán đạt từ 3 số trùng trở lên, ghi nhận ABC theo ngưỡng và phát sự kiện `PREDICT_NEXT_DRAW_REQUIRED`.
6. Gọi đúng AI/model của trò chơi tạo dự đoán cho kỳ tiếp theo.
7. Gắn timestamp tạo dự đoán, Product ID, target draw/slot, Model ID/version, Dataset Snapshot ID và Pipeline Run ID (khi các thành phần này được triển khai).
8. Đóng dấu thời gian và lưu dự đoán trước kỳ quay mục tiêu; sau khi kỳ mục tiêu có kết quả mới được chấm Backtest/OOS.
9. AI giám sát kiểm tra tính toàn vẹn, không được sửa kết quả hoặc tự đổi model weights.

Nếu không có bộ nào đạt 3 số, không kích hoạt theo cơ chế thành tích này. Cơ chế này không đồng nghĩa với bảo đảm xác suất trúng trong kỳ tiếp theo. Không sử dụng kết quả vừa quay để dự đoán ngược cho chính kỳ đó.

## 8. CÁC KHO HẠ TẦNG PHỤC VỤ HUẤN LUYỆN AI

Đây là các kho kỹ thuật, không tính vào 5 bể dữ liệu lớn và 9 bể con.

### Đã có trong mã nguồn — CODE-VERIFIED

- `DatasetSnapshot.kt`: snapshot codec, history fingerprint và snapshot ID được tính từ nội dung; validate product, pool, slot, chronology, evidence lineage và integrity.
- `FileDatasetSnapshotRepository.kt`: lưu/đọc snapshot bất biến.
- `TrainingReceipt.kt` và `FileTrainingReceiptRepository.kt`: lưu receipt bất biến.
- `NeuralCheckpoint.kt` và `FileNeuralCheckpointRepository.kt`: lưu/đọc checkpoint cùng payload digest, model version, run ID, snapshot ID và history fingerprint.
- `AdmittedNeuralTrainingPipeline.kt`: kiểm tra snapshot đã tồn tại và hợp lệ trước khi gọi executor; kiểm tra checkpoint read-back/lineage trước khi ghi receipt.
- `P9NeuralTrainingAuditReport.kt`: báo cáo đối chiếu read-only giữa receipt, checkpoint và snapshot.
- `AppContainer.kt`: đã khởi tạo và nối các repository này.

### Giới hạn còn lại — NOT-VERIFIED / NOT-IMPLEMENTED

- Không có production neural trainer được nối. Executor hiện tại trong `AppContainer` luôn trả về `completed=false` với thông báo không có production trainer; vì vậy AI Training vẫn bị vô hiệu hóa.
- Chưa có bằng chứng một trainer thực tế tiêu thụ toàn bộ snapshot để huấn luyện; pipeline hiện mới xác minh snapshot ở ranh giới trước executor.
- Chưa có workflow resume training đã được kiểm định end-to-end dù checkpoint storage/readback đã có.
- Chưa có registry/executor riêng đã xác minh cho sáu model/game.
- Chưa có kho Evaluation/Backtest/OOS hoàn chỉnh cho từng model.

Không nhầm persistence của snapshot/receipt/checkpoint với production training đã vận hành. Không gọi training khi chưa có executor thật và đầy đủ admission gates.

## 9. QUY TRÌNH DỮ LIỆU → ABC → DỰ ĐOÁN → HUẤN LUYỆN → KIỂM ĐỊNH

Quy trình mục tiêu:

1. **Capture:** lấy raw response từ ba provider chính; lưu exact URL, provider, fetched-at và bytes.
2. **Parse:** xác định Product ID, Draw ID, ngày, timestamp/slot; parse theo schema product; giữ token 3D có số 0 đầu.
3. **Evidence:** hash SHA-256 chính raw bytes đã lưu; gắn parser version và provenance.
4. **Reconcile:** đối chiếu 2/3 trên cùng draw identity; giữ mọi bằng chứng và bất đồng.
5. **Canonical History:** chỉ nhận record đúng schema/identity; không ghi đè âm thầm record đã xác minh.
6. **Pool Routing:** đưa record vào đúng bể lớn theo game; với ba game số, cập nhật các nhóm A/B/C dựa trên đối chiếu dự đoán/thực tế; 3D đi đúng bể 3D.
7. **Forecast Comparison:** so kết quả vừa xác minh với dự đoán đã đóng dấu trước kỳ quay.
8. **Trigger:** đạt từ 3 số chính trùng trở lên thì kích hoạt AI game để dự đoán kỳ kế tiếp.
9. **Forecast Freeze:** lưu prediction trước draw mục tiêu để chống future leakage.
10. **Admission:** chỉ tạo training run khi source quorum, schema, evidence, chronology và snapshot đều hợp lệ.
11. **Training:** gọi executor của đúng AI/game; ghi receipt và pipeline run.
12. **Checkpoint:** lưu weights/state độc lập theo model; hỗ trợ resume có kiểm định.
13. **Evaluation:** Backtest/OOS theo thời gian, không leakage; báo cáo metric và audit.
14. **Monitoring:** 3 monitor + supervisor đánh giá dữ liệu, pattern, training và cảnh báo; không tự sửa dữ liệu/mô hình.

## 10. TRẠNG THÁI MÃ NGUỒN THỰC TẾ TẠI CODE/AUDIT BASELINE

### 10.1 Thành phần đã có — CODE-VERIFIED

- `LotteryProduct.kt`: năm Product ID hiện có và schedule; `3D+` chưa có trong enum.
- `LotteryResultPayload.kt`: schema number draw và three-digit draw; giữ token 3D dưới dạng chuỗi.
- `PrimarySource.kt`: active source set đúng XSKT, Minh Chính, Minh Ngọc; identity nguồn cũ chỉ lưu để giải mã evidence lịch sử.
- `PrimarySourceAdapter.kt`: interface adapter; chưa có concrete live adapters.
- `DrawVerification.kt`: exact identity và `TwoOfThreeVerifier`.
- `TrainingAdmissionPolicy.kt` / `EvaluateStoredTrainingAdmissionUseCase.kt`: kiểm tra active sources, exact quorum, schema, provenance, raw SHA-256, chronology và evidence.
- `ImmutableEvidenceRepository.kt` / `FileImmutableEvidenceRepository.kt`: raw evidence append-only, content-addressed và kiểm integrity.
- `SqliteCanonicalDrawHistoryRepository.kt`: canonical history SQLite; key gồm product/draw/date-time/slot; ghi idempotent và từ chối ghi đè nội dung khác; có đường đọc lịch sử và pool view.
- `CanonicalDrawHistoryIntegrity.kt`, `CanonicalPoolHistory.kt`: kiểm integrity và đọc logical pool; ABC dùng set intersection, là view/query-time chứ không nhân bản record.
- `LotteryDataPool.kt`: khai báo 5 logical pools và 9 ABC subsets cho ba game số. Tuy nhiên `3D_PLUS` chưa phải Product ID chạy được.
- `DatasetSnapshot.kt`, `FileDatasetSnapshotRepository.kt`: snapshot persistence, canonical encoding, fingerprint và chronology/integrity checks.
- `TrainingReceipt.kt`, `FileTrainingReceiptRepository.kt`: receipt persistence.
- `NeuralCheckpoint.kt`, `FileNeuralCheckpointRepository.kt`: checkpoint persistence và readback verification.
- `AdmittedNeuralTrainingPipeline.kt`, `P9NeuralTrainingAuditReport.kt`: admission/persistence gate và P9 read-only audit.
- Có unit/instrumentation tests cho canonical SQLite history, snapshot, receipt, checkpoint, pool query và admission pipeline.

### 10.2 Thành phần còn thiếu/chưa xác minh — NOT-VERIFIED

- Concrete production HTTP adapters cho cả ba nguồn và đủ năm sản phẩm.
- Sanitized immutable raw fixtures và parser contract tests đa ngày, đủ sản phẩm/slot, gồm error/stale/wrong product/wrong draw/duplicate/conflict/leading-zero cases. Bộ capture 47 response hiện là research artifact, chưa phải fixture production được đóng gói trong app.
- Wiring ba live adapters vào `ManualRefreshCoordinator` và `AppContainer`; Manual Update vẫn chưa được bật trong ứng dụng.
- Contract chính thức của `3D+`: Product ID, schema, schedule, source route và parser.
- Model registry và production trainer/executor riêng cho từng game; executor hiện tại vẫn là disabled stub.
- Resume training end-to-end, Evaluation/Backtest/OOS persistence, ba AI monitors và Supervisor.
- Event/UseCase dự đoán kỳ kế tiếp khi kết quả đã xác minh đạt ít nhất 3 số chính trùng.

Không được tuyên bố production ingestion, Manual Update hoặc AI Training đã sẵn sàng chỉ vì research parser/audit hoặc các persistence repositories đã PASS.

## 11. CI / GITHUB BẰNG CHỨNG MỚI NHẤT

**Code/audit baseline:** `223ccb914e813149ff04d7d11cd87f8535abdcc2`  
Commit: `audit(source): promote Max 3D quorum after historical validation`.

| Workflow | Run ID | Kết quả | Phạm vi |
|---|---:|---|---|
| LOTOSI Android CI | `47287614123` | **PASS** | API 30+ gate, Kotlin compile, unit tests, Debug APK và Android API 35 SQLite instrumentation |
| LOTOSI Clean Source Guard | `47292853503` | **PASS** | kiểm tra source policy và bảo đảm ZIP tham khảo không được dùng làm source/build |
| LOTOSI Raw Capture Audit | `47292853498` | **PASS** | 15 observations; 6/6 identities TRUE; 0 CANDIDATE; 7/7 mutation tests |
| LOTOSI Approved Provider Historical Capture | `47292014971` | **PASS** | 47/47 raw responses; Lotto 244/244 checks; 12/12 product draw identities TRUE |

Run URLs:
- Android CI: https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47287614123
- Source Guard: https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47292853503
- Raw Capture Audit: https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47292853498
- Historical Capture: https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47292014971

Android CI run `47287614123` được chạy ở commit `4277da36...`; không có file `app/**` nào thay đổi trong các commit audit nguồn sau đó. Vì vậy vẫn dùng kết quả Android CI này cho code Android chưa thay đổi; không tuyên bố Android CI đã chạy lại tại audit commit.

### Kích thước cây mã nguồn tại code/audit baseline

- Git tree entries: 114.
- Tổng file: 83.
- Kotlin production: 31.
- Kotlin unit tests: 17.
- Kotlin instrumentation tests: 2.
- Python source-audit tools: 6.

Các số lượng trên được đếm tại commit `223ccb9...`; nếu HEAD đổi, phải đếm lại.

## 12. KIỂM TOÁN RAW CAPTURE VÀ LỊCH SỬ — CẬP NHẬT 04/12/2026

### 12.1 Single-snapshot raw HTTP audit

- Capture run: `47258186563`
- Artifact ID: `15805391902`
- ZIP SHA-256: `897b573b0f5f64b371a8958b9dc61dcf49b6ec159116ccb4fe0bb6217b120a00`
- 7 raw response bodies; all HTTP 200; manifest SHA-256/byte count verified.
- Parser output: 15 source observations; 6/6 exact draw identities TRUE.
- Mutation tests: 7/7 PASS.
- Max 3D #01166 từng là CANDIDATE do mapping nhóm giải XSKT mới có snapshot đơn. Trạng thái này đã được giải quyết bằng multi-date capture ở mục 12.2.

### 12.2 Expanded historical product capture — CODE/CI VERIFIED

- Workflow run: `47292014971`
- Artifact ID: `15820540586`
- Artifact SHA-256: `42f38224c51e221d338ebd8bea541ad4728abd11877664496849596cbc9d381e`
- 48 ZIP members: manifest + 47 raw HTTP response bodies.
- Capture range: 27/11–03/12/2026.
- All 47 responses returned HTTP 200; manifest body length and SHA-256 verified.

Inventory: XSKT 21 responses (7 daily + 14 dedicated Lotto pages); Minh Chính 7 daily pages; Minh Ngọc 19 dated pages (7 Lotto + 12 scheduled Mega/Power/Max 3D/Max 3D Pro).

**Lotto 5/35:** 244/244 historical slot contract checks PASS. Minh Chính + Minh Ngọc khớp 14/14 slot. XSKT khớp 12/14; hai slot ngày 29/11/2026 thiếu XSKT evidence. Hai slot này vẫn đạt 2/3 nhờ Minh Chính + Minh Ngọc; tuyệt đối không gán evidence của nguồn khác cho XSKT.

**Mega, Power, Max 3D, Max 3D Pro:** 12/12 scheduled draw identities đạt exact 2/3 TRUE. Có 11 identity đủ ba nguồn; Mega #01595 ngày 29/11 chỉ có Minh Chính + Minh Ngọc vì XSKT thiếu evidence. Không quan sát thấy payload disagreement.

Max 3D group mapping đã được đối chiếu trên ba draw IDs #01164 (27/11), #01165 (30/11) và #01166 (02/12), với payload normalized khớp từ cả ba nguồn ở cả ba kỳ. Parser loại các dòng giải dẫn xuất “Max 3D+”, “phụ ĐB” và “Trùng …”; token 3 chữ số vẫn là string. Vì vậy Max 3D #01166 được chuyển từ CANDIDATE sang TRUE trong source audit snapshot.

### 12.3 Giới hạn vẫn còn

Đây là research capture/parser audit trên tập ngày và route giới hạn. Nó không tạo canonical history rows, Dataset Snapshots, Training Receipts, checkpoints hoặc training runs; không cho phép Production Ingestion/AI Training. Chưa có production HTTP adapter, chưa có sanitized immutable fixture suite trong runtime, và Manual Update chưa được nối/bật.

## 13. RÀNG BUỘC AI, THỐNG KÊ VÀ ANDROID

### AI / dữ liệu

- Không thay đổi prediction algorithms, model weights, production pipeline hoặc tập dữ liệu huấn luyện hiện hành ngoài phạm vi người dùng chỉ thị rõ.
- Không thay đổi quorum 2/3.
- Không rò rỉ dữ liệu tương lai trong Backtest/OOS.
- Historical dataset và model weights/checkpoints là hai loại dữ liệu khác nhau.
- Mọi model có snapshot, receipt, run, checkpoint và version traceability.

### Các kiểm định thống kê đã được yêu cầu

1. Student-t critical value; bootstrap mặc định tối thiểu 10.000 iterations.
2. Monte Carlo baseline: hypergeometric closed-form cho nhóm sáu số; công thức đa biến phù hợp cho Lotto 5/35 và bonus Power 6/55.
3. Welford variance với Bessel correction (`n−1`).
4. Chi-square Goodness-of-Fit.
5. Runs test hoặc Ljung–Box cho autocorrelation.
6. Multiple-testing correction.
7. Moving Block Bootstrap hoặc Stationary Bootstrap.
8. Diebold–Mariano test với HAC / Newey–West.

Không gộp các module chỉ vì tên tương tự; phải chứng minh schema/data meaning equivalent trước khi gộp.

### Android

- Minimum supported API: 30 (Android 11+).
- Không đặt acceptance criteria cho Android 10 hoặc thấp hơn.

## 14. KẾ HOẠCH TIẾP TỤC — THỨ TỰ BẮT BUỘC

Thực hiện tuần tự trên canonical `main`, không làm song song tràn lan:

1. **Refresh baseline:** fetch HEAD `main`, tree, workflow runs và exact file SHA trước mỗi lần thay đổi.
2. **Raw evidence + parser contract — CODE/CI VERIFIED for the current representative capture set:** 18 captured-DOM parser cases cover all five products, all three active providers, and both Lotto slots. Keep extending date/DOM drift coverage only from SHA-256-verified raw capture; do not treat a bounded sample as proof of all future pages.
3. **Concrete HTTP transport/adapters — CODE-WIRED:** `AppContainer` instantiates one `HttpPrimarySourceAdapter` for each active primary provider. Each uses the allowlisted HTTPS transport and `PrimarySourceHtmlParser`. Runtime freshness and live-provider availability still require real captured responses; CI tests do not assert live network service availability.
4. **Manual Refresh orchestration — CODE-WIRED, UI NOT DONE:** `AppContainer` connects those three adapters to `ManualRefreshCoordinator`, immutable evidence storage, verified-pool admission and SQLite canonical history. `refresh(identity)` requires an exact `DrawIdentity`, re-fetches all three providers, and only saves after raw evidence/schema/chronology/exact 2-of-3 admission. It never starts AI Training.
5. **Latest-draw discovery + UI — NEXT:** `DiscoverLatestDrawUseCase` now selects the newest observed timestamp per Product ID/slot and evaluates that frontier only. It is a pure domain component over supplied observations; it is not yet connected to date-scoped live-source discovery or the Dashboard UI. Build date/slot discovery from real provider pages, bind candidates to raw evidence, and expose Manual Refresh only after discovery returns a candidate with exact quorum. Do not substitute an older quorum for a newer pending draw.
6. **End-to-end tests:** retain and extend cases for missing source, one dissenting source, no matching pair, wrong product/slot, SHA tamper, stale page, duplicate-source disagreement, idempotent replay and canonical conflict; confirm no AI Training is triggered.
7. **Pool/ABC and forecast:** giữ logical pools và ABC set-intersection; hoàn thiện routing và trigger dự đoán kỳ tiếp theo khi ít nhất 3 số chính trùng; đóng timestamp chống future leakage.
8. **3D+ contract:** chỉ thêm Product ID/schedule/schema/source sau khi có bằng chứng; chưa tự suy diễn từ Max 3D.
9. **Model/training completion:** model registry sáu game, executor thật, resume, evaluation/OOS, monitor và supervisor; giữ model weights riêng. Snapshot/receipt/checkpoint stores đã có một phần, không làm lại các repository đã PASS. Production neural trainer remains a disabled stub.
10. **Verify and report:** chỉ ghi PASS khi có log thật; báo commit, changed files, file counts, test counts, run IDs và trạng thái. Không tạo nhánh mới hoặc ZIP baseline song song.

## 15. CHECKLIST BẮT BUỘC KHI MỞ NEXT CHAT

- [ ] Đọc toàn bộ Master Handoff này và fetch HEAD hiện tại của `main`.
- [ ] Một repository chuẩn: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`; một branch `main`; không tạo nhánh/baseline mới.
- [ ] Ba nguồn chính: XSKT.com.vn, Minh Chính, Xổ Số Minh Ngọc; quorum 2/3 theo cùng Product ID + Draw ID + date/time/slot + full result.
- [ ] Raw Capture Audit: 6/6 identities TRUE; 7/7 mutation tests PASS.
- [ ] Historical Capture: 47/47 raw HTTP responses; Lotto 244/244 slot checks; 12/12 scheduled product draws TRUE; ghi rõ nguồn thiếu ở Mega #01595 và Lotto 29/11.
- [ ] Max 3D group mapping đã có bằng chứng ba kỳ × ba nguồn; không còn CANDIDATE trong snapshot audit.
- [ ] Canonical SQLite history, immutable evidence, dataset snapshot, receipt/checkpoint stores và read-only P9 audit đã có trong source tree.
- [x] Three HTTP adapters are instantiated and ManualRefreshCoordinator is wired in AppContainer; do not confuse this with a completed Dashboard UI or latest-draw discovery path.
- [ ] Date/slot-based live draw discovery and Dashboard Manual Refresh UI are still pending; discovery must retain the newest observed frontier and fail closed below 2/3.
- [ ] Năm Product ID hiện có; 3D+ vẫn chưa có contract và chưa được thêm vào catalog.
- [ ] Không bật AI Training: production executor vẫn là disabled stub; snapshot/receipt/checkpoint persistence không đồng nghĩa trainer thật đã chạy.
- [ ] Không đổi thuật toán/weights/quorum; không lấy ZIP làm source tree; chỉ báo PASS khi có CI/test logs thực tế.

**Mệnh lệnh tiếp nối:** tiếp tục từ trạng thái `main` thực tế; không lặp lại hạng mục đã PASS. Nếu handoff và code lệch nhau, báo `HANDOFF DRIFT`, xác minh GitHub trước rồi mới sửa.

---

## 16. CURRENT STATE ADDENDUM — VERIFIED 04/12/2026

This addendum supersedes older status statements above where they say that concrete provider adapters or AppContainer/Manual Refresh wiring are not implemented.

### Current canonical GitHub state
- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`
- Branch: `main`; it is the only branch. Open PRs: **0**.
- Current HEAD: `5e3522618524e3277c8d24040ac836e6cf2b2aa9`.
- File inventory: **95 files**; **36 Kotlin production files**, **23 Kotlin unit-test files**, **2 Kotlin instrumentation-test files**.

### Latest verified CI
- Android CI run [47307994950](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47307994950): **SUCCESS** at the exact HEAD above.
- Clean Source Guard run [47307994863](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47307994863): **SUCCESS** at the same HEAD.
- Android CI result: Android API 30+ check PASS; Kotlin compile PASS; **147/147 unit tests PASS**; Debug APK build PASS; KVM setup PASS; **9/9 instrumentation cases PASS** on Android API 35; result artifact upload PASS.
- Android CI artifact ID: `15826289813`, name `LOTOSI-Android-CI-Results`.
- Latest changes added `LatestDrawDiscovery.kt` and `DiscoverLatestDrawUseCaseTest.kt`; 8 discovery unit tests cover the newest observed frontier, 2/3 quorum, dissent, one-source pending, older-quorum non-substitution, conflict, duplicate-source rejection, ambiguity, Lotto 13:00/21:00 separation, inactive sources and schedule validation.

### Current production wiring — distinguish code from UI
- `AppContainer` instantiates `HttpPrimarySourceAdapter` for each member of `PrimarySource.ACTIVE_PRIMARY_SOURCES`.
- Those adapters share `ApprovedPrimarySourceHttpClient` and `PrimarySourceHtmlParser`. The transport restricts HTTPS hosts/redirects and bounds response size/time.
- `AppContainer` also wires `ManualRefreshCoordinator` to the immutable evidence repository, `CreateVerifiedPoolRecordUseCase` and SQLite canonical history.
- `ManualRefreshCoordinator.refresh(identity)` requires a known exact `DrawIdentity`. It re-fetches the three active primary sources, validates capture identity/payload/raw SHA-256, evaluates exact 2-of-3 and admission, then writes only through the immutable SQLite history contract. Pending/conflict/admission/storage rejection do not write a new canonical draw. It never triggers AI training.
- **Not yet implemented:** date/slot-based provider discovery that obtains the unknown latest draw ID; wiring the pure `DiscoverLatestDrawUseCase` to those live captures; Dashboard UI to display discovery state and invoke Manual Refresh.
- `DiscoverLatestDrawUseCase` is currently a pure function over supplied `SourceObservation` values. It selects the newest observed timestamp for the requested product/slot, returns AMBIGUOUS when different draw identities share that timestamp, and never falls back to an older draw with quorum when the newest observed draw is only PENDING. It performs no HTTP, persistence or training.
- The current Dashboard shows the product catalog only. Do not describe Manual Refresh as user-accessible yet.
- The production neural training executor remains the explicit disabled stub. Snapshot/checkpoint/receipt persistence does not mean a real training run occurred.

### Mandatory next actions
1. Add date-scoped discovery URL resolution for each provider/product/slot using the observed raw-page routes; keep Lotto 13:00 and 21:00 separate.
2. Add a discovery parser that extracts the current product card and draw ID/date/slot from the exact fetched raw HTML; use the current SHA-256 manifest/captured-DOM workflow for contract tests.
3. Combine per-source discoveries through `DiscoverLatestDrawUseCase`; a newer single-source observation must remain PENDING even if an older draw has a two-source quorum.
4. Only when a candidate is QUORUM_TRUE, allow an explicit user action to call `ManualRefreshCoordinator.refresh(candidateIdentity)`, which re-fetches and revalidates raw evidence before canonical write.
5. Add Dashboard UI with per-product/slot status, source outcomes and disabled states for PENDING/CONFLICT/AMBIGUOUS. No automatic AI Training.

All user-locked rules remain unchanged: one source tree/one `main`; three active sources XSKT.com.vn, Minh Chính, Xổ Số Minh Ngọc; five LOTOSI products only; exact 2-of-3; API 30+; no Vietlott; no changes to algorithms or weights; no training activation without a separate approved task.

---

**End of LOTOSI Master Handoff — 2026-12-04**

## 17. VERIFIED MANAGEMENT TOPOLOGY — 04/12/2026

This section records the first code implementation of the requested management hierarchy. It supersedes the earlier statement that the topology existed only as a design proposal, but it does **not** claim that prediction/training managers are fully operational.

### Implemented on canonical main
- Code commit adding topology: `3bf24b6ae9bbec5bf5d8630615189f36543dee47`.
- AppContainer wiring: `74a369b28c7e535d4fce91d716080a5e56e0f6a9`.
- Test commit: `301df040d01761f7c6b475850a8b5c622269acaf`.
- Files added:
  - `app/src/main/java/com/lotosi/app/domain/LOTOSIManagementTopology.kt`
  - `app/src/test/java/com/lotosi/app/domain/LOTOSIManagementTopologyTest.kt`
- File modified:
  - `app/src/main/java/com/lotosi/app/AppContainer.kt`
- Topology: one `LOTOSI_GLOBAL_SUPERVISOR` routes through exactly three manager IDs:
  1. `SIX_NUMBER_MANAGER`: Power 6/55 and Mega 6/45.
  2. `LOTTO_5_35_MANAGER`: Lotto 5/35.
  3. `THREE_DIGIT_MANAGER`: Max 3D and Max 3D Pro.
- Model IDs remain product-specific: `AI_POWER`, `AI_MEGA`, `AI_LOTTO`, `AI_MAX3D`, `AI_MAX3D_PRO`. They are not shared between products.
- Pool routing remains canonical: POWER_POOL, MEGA_POOL, LOTTO_POOL, THREED_SHARED_POOL and MAX_3D_PRO_POOL.
- The resolved route retains Lotto `DAY_13` versus `NIGHT_21` explicitly.
- `3D_PLUS` is not in `LotteryProduct` and is not routeable yet. Its pool mention alone does not make it an implemented product; source/schedule/schema/product contract is still required.
- `AppContainer.globalSupervisor` exposes the deterministic topology to the application composition root.

### Scope boundary — do not overstate
This layer is a deterministic product-to-manager/pool/model routing registry. It does not yet contain real model execution, data ingestion discovery UI, forecasts, AI monitors, a production trainer, checkpoint resume or autonomous management behavior. Production neural training remains disabled. It does not modify algorithms, weights, training data, source quorum, schedules or pipeline stages.

### Verification for this code revision
- Latest app code HEAD tested: `301df040d01761f7c6b475850a8b5c622269acaf`.
- Clean Source Guard run `47330357482`: SUCCESS.
- Android CI run `47330357443`: started on the exact code HEAD above; API 30+ verification, Kotlin compilation, unit-test job and Debug APK build completed successfully. Android API 35 instrumentation was still in progress at the time this note was prepared; do not claim the full Android CI PASS until the workflow concludes.
- Inventory at code HEAD: 99 tracked files; 38 Kotlin production files; 24 Kotlin unit-test files; 2 Kotlin instrumentation-test files.


## 18. DATE-SCOPED LATEST DRAW DISCOVERY + DASHBOARD — VERIFIED CODE UPDATE 04/12/2026

This section records the next implementation step after the Global Supervisor/three-manager topology. It supersedes the earlier statement that date-scoped live-source discovery and Dashboard Manual Refresh UI were not yet implemented. It does not claim that every provider can currently produce a usable timestamp or that ingestion is fully operational for every product.

### Implemented
- Code HEAD: `d60fe26ff364f76225965b9cda733fa8c924f3ea`.
- Date-scoped resolver already existed; a discovery parser now extracts exact draw ID, date, slot and provider-published timestamp from the date-scoped page.
- `PrimarySourceDiscoveryAdapter` contract and `HttpPrimarySourceAdapter.discover()` now use the same approved-host HTTPS client and raw response bytes.
- `LatestDrawDiscoveryCoordinator` scans scheduled dates newest-first for one product/slot and queries the three active primary providers concurrently.
- It looks back to an older date only when all three providers explicitly return NOT_PUBLISHED for the newer date.
- If any newer provider observation, invalid parse/capture or transport failure exists, that date closes the frontier. It does not substitute an older draw with quorum.
- The existing `DiscoverLatestDrawUseCase` evaluates only captures for the newest observed date and exact Product ID + Draw ID + timestamp + slot.
- Dashboard now has one row per Product ID/slot. Lotto 5/35 DAY_13 and NIGHT_21 are separate.
- Discovery action only reads and evaluates; it never writes history or triggers AI Training.
- The explicit history-update button appears only after QUORUM_TRUE. It calls `ManualRefreshCoordinator.refresh(identity)`, which re-fetches and revalidates all evidence/schema/2-of-3/admission constraints before writing canonical history.

### Timestamp integrity
- Draw timestamp is taken only from an explicit time in provider HTML and validated against the configured product slot.
- The schedule window (e.g. 18:00–18:30) is **not** converted into an assumed exact timestamp.
- If the source page does not expose a parseable exact time, discovery returns INVALID/PENDING. This can block quorum for a product/date until enough approved sources publish exact same-draw timestamps. Do not loosen this gate by guessing a time or by replacing the newest date with an older draw.
- Current captured fixture tests prove exact timestamps for both Lotto sessions and one Minh Ngọc Mega example; they deliberately confirm that the XSKT Mega fixture without an exact time is rejected.
- Further raw captures are required to verify exact timestamp coverage for every product/provider.

### Files changed in the implementation
- Added `app/src/main/java/com/lotosi/app/data/LatestDrawDiscoveryCoordinator.kt`.
- Added `app/src/test/java/com/lotosi/app/data/LatestDrawDiscoveryCoordinatorTest.kt`.
- Modified `PrimarySourceAdapter.kt`, `HttpPrimarySourceAdapter.kt`, `PrimarySourceHtmlParser.kt`, `AppContainer.kt`, `DashboardUiState.kt`, `DashboardViewModel.kt`, `DashboardViewModelFactory.kt`, `MainActivity.kt`, and `PrimarySourceHtmlParserTest.kt`.

### Tests / CI at code HEAD
- Parser tests added: exact timestamp discovery; Lotto day/night timestamp separation; rejection when non-Lotto page has no published exact timestamp.
- Coordinator tests added: newest one-source observation blocks older quorum; exact newest 2-of-3 returns a refresh candidate; unavailable provider blocks fallback; only three NOT_PUBLISHED responses allow searching an older scheduled date.
- Clean Source Guard run `47332796083`: **SUCCESS** on code HEAD `d60fe26...`.
- Android CI run `47332796110`: Android API 30+, Kotlin compile, unit tests, Debug APK and KVM setup all **PASS**. Android API 35 instrumentation was **IN_PROGRESS** at report time; do not claim full Android CI PASS until workflow conclusion is SUCCESS.
- Code inventory: 101 tracked files; 39 Kotlin production files; 25 Kotlin unit tests; 2 instrumentation test files.

### Remaining work
1. Verify the final Android API 35 instrumentation conclusion on run `47332796110`.
2. Capture/validate exact provider-published timestamps for all five products across the three active providers. Where the source does not publish exact time, keep the result pending; do not infer.
3. Add product/slot-specific dashboard and manual-refresh tests, including invalid/stale pages, no matching pair, newest-one-source versus older-quorum, duplicate provider records and canonical write rejection.
4. Verify the runtime flow on a real Android 11+ device and inspect per-source outcomes. This is not yet device-tested.
5. Do not enable neural training. The production trainer remains a disabled stub.


## 19. SOURCE IDENTITY / TIMESTAMP SEMANTICS CORRECTION — 04/12/2026

This section supersedes the overly strict timestamp interpretation in the earlier Section 18.

### Verified evidence
- Historical raw capture: workflow run `47292014971`, artifact ID `15820540586`.
- ZIP SHA-256: `42f38224c51e221d338ebd8bea541ad4728abd11877664496849596cbc9d381e`.
- Independent verification: ZIP CRC PASS; 47/47 HTTP 200 HTML response bodies matched manifest byte counts and SHA-256 digests.
- Date range: 27/11–03/12/2026; XSKT 21 bodies, Minh Chính 7, Minh Ngọc 19.
- Historical audit: 12/12 scheduled Mega/Power/Max 3D/Max 3D Pro draw identities reached 2-of-3 payload TRUE; 11 were 3/3, one was 2/3 because XSKT evidence was missing.
- Lotto 5/35: 14/14 slots (two per day across seven days) reached 2-of-3. Minh Chính + Minh Ngọc matched 14/14; XSKT evidence was missing for both 29/11 sessions. Missing observations remain missing; no source was imputed.
- Detailed table: `docs/source-audit/HISTORICAL_PRODUCT_QUORUM_AUDIT_2026-12-04.md`.

### Correct identity model
The three providers do not consistently publish the exact same wall-clock draw time for evening products. Their page `dateModified` value is a page modification timestamp and must not be misrepresented as the draw time.

The stable cross-provider draw identity is:
`Product ID + canonical Draw ID + local draw date + configured draw slot`.

For backward compatibility with current `DrawIdentity.drawAt` storage, the application now uses the catalog `DrawSlot.windowStart` as a deterministic **canonical slot anchor**. This is an ordering/identity key only; it is not claimed to be the exact broadcast time. The actual response acquisition time remains in `SourceObservation.retrievedAt`.

Lotto 5/35 remains strict: provider content must identify `13:00` versus `21:00`; they are separate draw slots and separate identities.

### Implementation on main
- Parser version: `approved-html-dom-v2`.
- `PrimarySourceHtmlParser.parseDiscovery()` now parses exact Product ID, Draw ID, local date and slot, then uses the catalog slot anchor. It no longer rejects a source solely because that page omits a precise evening draw clock.
- Draw ID, result payload, schema, source URL allowlist, raw SHA-256, and retrievedAt checks remain.
- Unit test now covers 18 date-scoped parser cases across XSKT, Minh Chính and Minh Ngọc, including all five product types and both Lotto slots.
- Cross-provider discovery produces a matching identity when date, draw ID and slot match, regardless of whether a provider publishes an exact evening clock.
- The coordinator's frontier rule is unchanged: only three explicit NOT_PUBLISHED responses permit looking back; a newer captured/invalid/unavailable observation blocks fallback to an older quorum.

### Verification
- Code HEAD under Android CI: `9f693c2667565060a0e3d430efc6f8119bd488ab`.
- Clean Source Guard run `47334707352`: SUCCESS.
- Android CI run `47334707372`: Android API 30+ verification, Kotlin compilation, unit-test job, Debug APK build and KVM setup PASS. Android API 35 instrumentation was in progress at the time the task log was updated; check the run's final conclusion before claiming full CI PASS.
- Current code inventory: 101 files; 39 Kotlin production; 25 unit-test Kotlin; 2 instrumentation Kotlin.

### Remaining work
1. Confirm the final Android API 35 instrumentation result for run `47334707372`.
2. Verify live discovery + manual refresh on a real Android 11+ device with source outcomes recorded per product/slot.
3. Extend captured provider fixtures to future dates and DOM variants; keep no-quorum, invalid/stale-page and missing-source cases fail-closed.
4. Do not activate AI training, alter model weights or change prediction algorithms.


## CURRENT VERIFIED STATE — 04/12/2026 (SUPERSEDES OLDER CI STATUS)

- Canonical code commit: `1bac8e144fe55c477a031d3183ca54aa09841375` — `fix(transport): reject case-variant duplicate Age headers`.
- Android CI run [#47380365343](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47380365343): **SUCCESS**, exact code SHA above. All 20 primary workflow steps succeeded, including Android 11+/API 30+ gate, Kotlin compile, Unit Tests, Debug APK build and Android API 35 SQLite instrumentation.
- Clean Source Guard run [#47380365352](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47380365352): **SUCCESS**, exact same code SHA.
- Independent CI artifact audit: **180/180 Unit Tests + 15/15 Android Emulator API 35 Instrumentation Tests = 195/195 PASS**; failures=0, errors=0, skipped=0. Regression test `rejectsDuplicateAgeHeadersWithDifferentCasingAndDisconnects` is present and passed.
- Artifact ID `15863917487`; name `LOTOSI-Android-CI-Results`; size 2,545,454 bytes; 103 ZIP entries; ZIP CRC PASS; SHA-256 `396691d33dcecdd984ae90a434f67c85f36c866adf681e17886e426d5c4a1169`.
- APK built from the exact code commit: `LOTOSI-debug-1bac8e1.apk`; 6,543,124 bytes; SHA-256 `5f9a6a9b46c230013c68f5a45e6a040b43efe7eb25d30b0509b67c5af261c29d`.
- Repository inventory at this code HEAD: 112 tracked files; 40 Kotlin production files, 27 Kotlin unit-test files, 4 Kotlin instrumentation-test files.
- Branch inventory: only `main`; HEAD was verified as `1bac8e144fe55c477a031d3183ca54aa09841375` before this documentation-only update. No extra branch or parallel baseline created.
- Physical Android 11+ device/live-provider G1 acceptance remains **NOT RUN**. Android Emulator API 35 PASS is not physical-device evidence. AI Training and Promotion remain **DISABLED**. No maximum HTTP `Age` threshold is approved.
- No lottery product/schedule, provider roster, 2-of-3 quorum, prediction algorithm, AI weights, historical training input, or production training behavior was changed by this transport fix.


## 20. LATEST VERIFIED TRANSPORT AND AUTOMATED CI — 04/12/2026

This section supersedes every older statement in this master handoff that labels the currently tested code or CI as pending.

- Code SHA: `1bac8e144fe55c477a031d3183ca54aa09841375`; exact commit has Android CI SUCCESS (#47380365343) and Source Guard SUCCESS (#47380365352).
- 195/195 automated tests PASS: 180 Unit Tests and 15 Android Emulator API 35 Instrumentation Tests; 0 failures, 0 errors, 0 skipped.
- The additional regression test rejects case-variant duplicate HTTP `Age` header keys and verifies the connection is disconnected.
- CI artifact ID `15863917487`; ZIP SHA-256 `396691d33dcecdd984ae90a434f67c85f36c866adf681e17886e426d5c4a1169`; 103 entries; CRC PASS.
- Exact tested APK: `LOTOSI-debug-1bac8e1.apk`; SHA-256 `5f9a6a9b46c230013c68f5a45e6a040b43efe7eb25d30b0509b67c5af261c29d`.
- Current inventory at tested code: 112 tracked files; 40 production Kotlin, 27 unit-test Kotlin, 4 instrumentation Kotlin. Only branch is `main`.
- G1 physical Android 11+ live-provider acceptance is **NOT RUN**. API 35 Emulator results do not replace physical-device evidence. Training/Promotion remain **DISABLED**.
- No changes were made to algorithms, weights, source roster, 2-of-3 quorum, schedules/product definitions, historical training data or production trainer activation.


## CURRENT VERIFIED STATE — 2026-12-05 (SUPERSEDES OLDER CI AND G1 LABELS)

- Current canonical code commit: `be702c606149029cde183ae253f0cca8114a2f7c`; repository branch inventory is only `main`.
- Android CI [#47387776607](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47387776607): **SUCCESS** on that exact SHA. Kotlin compile, all unit tests, Debug APK build and SQLite instrumentation on Android Emulator API 35 all succeeded.
- Independent XML audit: **181/181 Unit Tests + 15/15 Instrumentation Tests = 196/196 PASS**; failures=0, errors=0, skipped=0. Includes the sale/first-draw date metadata test and device/emulator SQLite tests for five products, six slots, manual-refresh persistence, conflicts, stale evidence and distinct Lotto slots.
- Source Guard [#47387776543](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47387776543): **SUCCESS** on the same commit.
- CI artifact ID `15869353141`, 103 ZIP entries, CRC PASS, ZIP SHA-256 `ad86b97392d85ab6411db71576be873ed53bb28d84ff018793a866b1d4aaaf7a`.
- Exact CI APK `LOTOSI-debug-be702c6.apk`: 6,544,300 bytes; SHA-256 `32430af544ffefe0905152704d5a5278903fd75ac33d879ba085ee5967c6670a`.
- Owner supplied photographs confirming the app is installed, launched and has run discovery on a physical phone. G1 status is therefore **PARTIALLY EXECUTED**, not NOT RUN.
- Screenshots show Power 6/55 PENDING on 2026-12-05; Max 3D Pro QUORUM 2/3 on 2026-12-03; Mega 6/45 and Max 3D QUORUM 2/3 on 2026-12-04; Lotto DAY_13 and NIGHT_21 PENDING on 2026-12-05. Screenshots show XSKT INVALID for all displayed cases; Minh Chính and Minh Ngọc CAPTURED for the three 2/3 candidates; all three sources INVALID for Power/Lotto PENDING cases.
- The physical handset model/API, installed build version/hash, Manual Refresh completion, actual SQLite before/after state, immutable evidence read-back and negative-path storage outcomes are not established by the photographs. Emulator API 35 results do not replace those handset-specific gates.
- AI Training and Promotion remain **DISABLED**. Do not promote research captures or candidates to canonical history without the approved live Manual Refresh and admission path. The 2-of-3 quorum, product schedule and provider roster remain unchanged.

## TASK RECORD — PRODUCT-DATES-CI-AND-PHYSICAL-G1-EVIDENCE-2026-12-05

- Integrated the owner-supplied sale-start and first-draw dates into the five-product catalog and added the metadata invariant test.
- Android CI #47387776607 PASS and Source Guard #47387776543 PASS on code SHA `be702c606149029cde183ae253f0cca8114a2f7c`.
- Independent test audit: 181 unit + 15 API 35 instrumentation = 196/196 PASS; zero failures/errors/skipped.
- CI APK SHA-256: `32430af544ffefe0905152704d5a5278903fd75ac33d879ba085ee5967c6670a`; size 6,544,300 bytes.
- CI ZIP SHA-256: `ad86b97392d85ab6411db71576be873ed53bb28d84ff018793a866b1d4aaaf7a`; 103 entries; CRC PASS.
- Owner's physical-phone photographs prove install/launch and discovery execution. G1 upgraded from NOT RUN to PARTIALLY EXECUTED. The app build installed on the phone is not yet hash-matched; Manual Refresh and SQLite persistence/read-back are not established.
- No source roster, quorum, algorithm, weights, schedules or training data changed in this evidence update.


## ADDENDUM — LATEST PHYSICAL HANDSET CAPTURE — 2026-12-05 00:49 LOCAL (USER-PROVIDED BUILD LABEL: be702c6)

New screenshots IMG_8815.jpeg, IMG_8816.jpeg and IMG_8817.jpeg were supplied by the owner. The owner identifies the running build as `be702c6`; this is an owner-provided label and is not yet a binary SHA-256 verification of the installed package.

Observed latest outcomes:

| Product / slot | App checked date | UI status | Provider labels |
|---|---|---|---|
| Power 6/55 / EVENING | 2026-12-05 | PENDING | XSKT, Minh Chính, Minh Ngọc: INVALID |
| Max 3D Pro / EVENING | 2026-12-05 | PENDING | XSKT, Minh Chính, Minh Ngọc: INVALID |
| Mega 6/45 / EVENING | 2026-12-04 | QUORUM 2/3 — ready for explicit Manual Refresh | XSKT, Minh Chính, Minh Ngọc: CAPTURED |

This latest Mega 6/45 screen is a material improvement over the prior handset capture: XSKT changed from `INVALID` to `CAPTURED` for the displayed Mega 6/45 date while the UI retained the exact 2-of-3 matching-pair candidate status. This is product/date-specific evidence only; it does not establish XSKT parsing for Power 6/55, Max 3D Pro, Max 3D or Lotto 5/35.

The visible `XÁC MINH LẠI VÀ CẬP NHẬT LỊCH SỬ` button is still present, but the screenshots do not show a post-tap success result, database before/after state or immutable evidence read-back. Therefore G1 remains PARTIALLY EXECUTED. AI Training and Promotion remain DISABLED.
