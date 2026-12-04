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
- HEAD mới nhất đã xác minh lúc lập handoff:  
  `223ccb914e813149ff04d7d11cd87f8535abdcc2`
- Commit message: `audit(source): promote Max 3D quorum after historical validation`
- Commit time: `2026-12-04T07:53:17Z`.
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
2. **Promote audited source evidence to reviewed fixtures:** chọn capture hợp lệ từ 47-response historical artifact; tạo sanitized immutable fixtures có source URL, provider, capture time, body SHA-256 và parser version. Không commit raw personal/environment noise hoặc dùng dữ liệu giả.
3. **Complete parser contract:** kiểm thử từng source/product; wrong product/draw/date/slot, stale/missing response, duplicate, conflicting payload, malformed bonus, derived 3D rows và leading-zero tokens. Giữ Lotto 13h/21h tách riêng.
4. **Implement concrete HTTP adapters:** mỗi provider adapter chỉ gọi domain được duyệt, kiểm soát redirect/final host, timeout/status/content type/body size; trả raw bytes và exact URL cùng parsed observation. Không nới quorum 2/3.
5. **Wire Manual Refresh safely:** nối ba adapter vào `ManualRefreshCoordinator`/AppContainer; chỉ expose thao tác sau khi adapter fixtures/tests đạt đủ cổng. Không ghi canonical history nếu thiếu raw proof, exact identity, 2/3, schema, admission hoặc chronology. Không ghi đè draw đã có.
6. **End-to-end tests:** xác nhận missing source, one dissenting source, no matching pair, wrong product/slot, SHA tamper, stale page, idempotent replay và canonical conflict; xác nhận không kích hoạt AI Training.
7. **Pool/ABC and forecast:** giữ logical pools và ABC set-intersection; hoàn thiện routing và trigger dự đoán kỳ tiếp theo khi ít nhất 3 số chính trùng; đóng timestamp chống future leakage.
8. **3D+ contract:** chỉ thêm Product ID/schedule/schema/source sau khi có bằng chứng; chưa tự suy diễn từ Max 3D.
9. **Model/training completion:** model registry sáu game, executor thật, resume, evaluation/OOS, monitor và supervisor; giữ model weights riêng. Snapshot/receipt/checkpoint stores đã có một phần, không làm lại các repository đã PASS.
10. **Verify and report:** chỉ ghi PASS khi có log thật; báo commit, changed files, file counts, test counts, run IDs và trạng thái. Không tạo nhánh mới hoặc ZIP baseline song song.

## 15. CHECKLIST BẮT BUỘC KHI MỞ NEXT CHAT

- [ ] Đọc toàn bộ Master Handoff này và fetch HEAD hiện tại của `main`.
- [ ] Một repository chuẩn: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`; một branch `main`; không tạo nhánh/baseline mới.
- [ ] Ba nguồn chính: XSKT.com.vn, Minh Chính, Xổ Số Minh Ngọc; quorum 2/3 theo cùng Product ID + Draw ID + date/time/slot + full result.
- [ ] Raw Capture Audit: 6/6 identities TRUE; 7/7 mutation tests PASS.
- [ ] Historical Capture: 47/47 raw HTTP responses; Lotto 244/244 slot checks; 12/12 scheduled product draws TRUE; ghi rõ nguồn thiếu ở Mega #01595 và Lotto 29/11.
- [ ] Max 3D group mapping đã có bằng chứng ba kỳ × ba nguồn; không còn CANDIDATE trong snapshot audit.
- [ ] Canonical SQLite history, immutable evidence, dataset snapshot, receipt/checkpoint stores và read-only P9 audit đã có trong source tree.
- [ ] Concrete HTTP adapters và Manual Refresh wiring vẫn chưa hoàn tất; không bật Manual Update khi chưa qua production gates.
- [ ] Năm Product ID hiện có; 3D+ vẫn chưa có contract và chưa được thêm vào catalog.
- [ ] Không bật AI Training: production executor vẫn là disabled stub; snapshot/receipt/checkpoint persistence không đồng nghĩa trainer thật đã chạy.
- [ ] Không đổi thuật toán/weights/quorum; không lấy ZIP làm source tree; chỉ báo PASS khi có CI/test logs thực tế.

**Mệnh lệnh tiếp nối:** tiếp tục từ trạng thái `main` thực tế; không lặp lại hạng mục đã PASS. Nếu handoff và code lệch nhau, báo `HANDOFF DRIFT`, xác minh GitHub trước rồi mới sửa.

**Mệnh lệnh tiếp nối:** tiếp tục từ trạng thái `main` thực tế; không lặp lại hạng mục đã PASS. Nếu handoff và code lệch nhau, báo `HANDOFF DRIFT`, xác minh GitHub trước rồi mới sửa.

---

**End of LOTOSI Master Handoff — 2026-12-04**