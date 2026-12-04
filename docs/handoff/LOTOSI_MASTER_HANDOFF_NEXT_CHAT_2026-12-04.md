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
  `f202777e52cd6f2cc4ac792dfe127a190c2415b8`
- Commit message: `fix(admission): explicitly reject inactive quorum sources`
- Commit time: `2026-12-04T04:28:30Z`.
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

Đây là các kho kỹ thuật được đề xuất để triển khai, **không tính vào 5 bể dữ liệu lớn và 9 bể con**:

| Kho logic | Nội dung |
|---|---|
| `DATASET_SNAPSHOT_STORE` | Snapshot dữ liệu bất biến, phạm vi kỳ, product, schema/version và SHA-256 |
| `TRAINING_RECEIPT_STORE` | Admission decision, các nguồn đã chấp nhận, evidence hashes, Snapshot ID, model ID |
| `MODEL_CHECKPOINT_STORE` | Weights, optimizer/training state, model version, run ID và khả năng resume |
| `EVALUATION_AUDIT_STORE` | Backtest/OOS, thống kê, metric, lỗi và báo cáo kiểm định |

Mỗi AI có định danh model/checkpoint riêng. Training Receipt phải liên kết tối thiểu tới Dataset Snapshot ID và Pipeline Run ID. Checkpoint phải liên kết Receipt ID, Snapshot ID, Model ID/version và Run ID. Không nhầm dữ liệu lịch sử với weights/checkpoints.

**Gap hiện tại:** chưa tìm thấy Dataset Snapshot Repository, Training Receipt Repository, Checkpoint Repository hoặc resume workflow trong `main`. `datasetSnapshotId` hiện chỉ là giá trị chuỗi, chưa chứng minh tập dữ liệu trainer thực sự đọc đúng snapshot đó.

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

## 10. TRẠNG THÁI MÃ NGUỒN THỰC TẾ TẠI HEAD ĐÃ XÁC MINH

### 10.1 Các thành phần đã có — CODE-VERIFIED

- `LotteryProduct.kt`: cấu hình năm Product ID hiện có và lịch quay.
- `LotteryResultPayload.kt`: sealed payload; number-draw và three-digit-draw schema; validation.
- `PrimarySource.kt`: active source set là XSKT, Minh Chính, Minh Ngọc; identity provider cũ chỉ giữ cho historical decode và không active.
- `PrimarySourceAdapter.kt`: adapter interface.
- `DrawVerification.kt`: `TwoOfThreeVerifier`.
- `TrainingAdmissionPolicy.kt`: xác minh policy độc lập; kiểm tra nguồn active, evidence, schema/provenance/hash/chronology và recompute quorum.
- `EvaluateStoredTrainingAdmissionUseCase.kt`: nạp evidence và gọi admission policy.
- `ImmutableEvidenceRepository.kt` / `FileImmutableEvidenceRepository.kt`: lưu bằng chứng nguồn bất biến theo SHA-256.
- `AdmittedNeuralTrainingPipeline.kt`: gate admission trước khi gọi executor và kiểm tra Run ID trả về.
- Các test tương ứng cho schedule, payload validation, evidence repository, 2/3, training admission và pipeline gate.

### 10.2 Những thành phần còn thiếu/chưa xác minh — NOT-VERIFIED

- Concrete production HTTP adapters cho đủ ba nguồn và toàn bộ sản phẩm.
- Raw HTTP parser fixtures đã được kiểm chứng cho tất cả sản phẩm/slot.
- Canonical draw-history repository đầy đủ và đường đọc huấn luyện thực tế.
- Năm bể lớn + chín bể con theo kiến trúc mới.
- Product contract `3D+` trong enum/source/data pipeline.
- Sáu model registry/executors riêng theo game.
- Dataset Snapshot persistence và xác minh trainer đang dùng đúng snapshot.
- Training Receipt persistence.
- Model Checkpoint persistence/resume.
- Evaluation/OOS audit persistence cho từng model.
- Ba AI monitor và supervisor.
- Sự kiện kích hoạt dự đoán tiếp theo khi match >=3.

Không được tuyên bố các hạng mục trên đã hoàn thành chỉ vì các lớp admission gate hiện có đã compile/test thành công.

## 11. CI / GITHUB BẰNG CHỨNG MỚI NHẤT

HEAD: `f202777e52cd6f2cc4ac792dfe127a190c2415b8`

| Workflow | Run ID | Kết quả | Phạm vi đã xác minh |
|---|---:|---|---|
| LOTOSI Android CI | `47266830278` | **PASS** | canonical Android source precondition, JDK/Gradle/SDK setup, API 30+ gate, Kotlin compilation, unit tests, Debug APK build, upload artifact/report |
| LOTOSI Clean Source Guard | `47266830286` | **PASS** | no prohibited legacy traces in operational paths; reference ZIP is not used by workflows |

Run URLs:
- Android CI: https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47266830278
- Source Guard: https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47266830286

CI job details đã đọc trực tiếp: Android job `android-tests` thành công ở tất cả step gồm `Verify Android 11+ minimum platform`, `Verify Kotlin compilation`, `Run unit tests`, `Build Debug APK`; Source Guard job `source-policy` thành công ở cả hai kiểm tra policy.

**Không thấy connected instrumentation test step trong run Android mới nhất này.** Không ghi instrumentation PASS theo run này.

### Kích thước cây mã nguồn tại HEAD

- Git tree entries: 51 file.
- Kotlin production files dưới `app/src/main`: 17.
- Kotlin test files dưới `app/src/test`: 8.

Đây là số đếm tại HEAD `f202777...`, cần đếm lại khi HEAD thay đổi.

## 12. KIỂM TOÁN CAPTURE LỊCH SỬ 7 NGÀY — GIỚI HẠN PHẠM VI

Artifact lịch sử đã kiểm tra:

- Workflow run: `47264288875`
- Artifact ID: `15808091828`
- Artifact: `LOTOSI-Approved-Provider-Historical-Capture.zip`
- SHA-256: `4bb0f26c31bc9201b5dc6a51712b2592f7d683f1cad208629f30a94cdebedc28`
- 36 ZIP entries (manifest + 35 responses); manifest có 35 item và SHA-256/body byte count tương ứng.
- Khoảng ngày: 27/11–03/12/2026.
- Trong kiểm tra độc lập: Minh Chính và Minh Ngọc khớp Lotto 5/35 cả hai slot 13h/21h trong 7 ngày (14/14); XSKT có match 12/14 slot.
- Ngày 29/11/2026, trang XSKT không có block Lotto nên 2 slot XSKT giữ trạng thái missing/quarantine; không được suy diễn evidence XSKT từ provider khác.
- Không quan sát thấy bất đồng kết quả giữa provider trong 14 slot; hai nguồn Minh Chính + Minh Ngọc tạo quorum cho hai slot bị thiếu ở XSKT.

Giới hạn: đây là audit hẹp chủ yếu cho Lotto 5/35; không phải payload capture đủ ba nguồn × năm sản phẩm, không tự động tạo canonical history, không phải Training Receipt và không cho phép bật Production Ingestion/AI Training.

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

Thực hiện tuần tự, không làm song song tràn lan:

1. **Refresh baseline:** fetch HEAD `main`, current tree, workflow runs và exact file content/SHA. HEAD nêu trong handoff chỉ là mốc 04/12/2026.
2. **Close data model:** khảo sát toàn bộ canonical history/read path và schema trước khi thiết kế Dataset Snapshot; không tự tạo format dữ liệu huấn luyện.
3. **Product scope update:** chuẩn bị contract cho 3D+ (Product ID, result schema, draw schedule, source page) nhưng không đoán dữ liệu thiếu; giữ nguyên năm product đang chạy cho tới khi contract được xác minh.
4. **Pool contract:** định nghĩa các entity/repository cho 5 bể lớn và 9 bể con; bảo đảm mỗi record có product/draw/slot/provenance và không cross-contaminate.
5. **Match/ABC engine:** dùng set intersection, order-independent; phân nhóm A/B/C và kiểm tra nhiều tổ hợp dự đoán có thể giao nhau; bonus không tự cộng.
6. **Forecast trigger:** tạo event/UseCase khi kết quả đã xác minh đạt >=3 số match; gọi AI đúng game và target kỳ kế tiếp; đóng timestamp trước kỳ quay.
7. **Model registry:** xác định sáu model ID riêng; shared 3D dataset không đồng nghĩa shared model weights.
8. **Training persistence:** xây Snapshot → Admission Receipt → Pipeline Run → Checkpoint/Resume → Evaluation Audit sau khi xác định actual dataset contract/trainer.
9. **Monitoring:** triển khai các monitor và supervisor theo quyền hạn chỉ-đọc/khóa gate; không tự sửa dữ liệu gốc hoặc weights.
10. **Tests/CI:** thêm unit/integration tests cho pool routing, ABC, match threshold, wrong product, wrong slot, source disagreement/missing, future leakage, forecast timestamp, model isolation, snapshot/receipt/checkpoint mismatch, resume và monitor lock.
11. **Verify and report:** chạy CI thực tế; ghi commit, file counts, test counts, run IDs và kết luận PASS/FAIL/NOT RUN/BLOCKED.

## 15. CHECKLIST BẮT BUỘC KHI MỞ NEXT CHAT

- [ ] Đọc toàn bộ Master Handoff này.
- [ ] Xác nhận một repository chuẩn: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`, branch `main`.
- [ ] Fetch HEAD mới nhất; không mặc định HEAD trong tài liệu vẫn là mới nhất.
- [ ] Xác nhận ba nguồn chính: XSKT.com.vn, Minh Chính, Xổ Số Minh Ngọc.
- [ ] Áp dụng đúng quorum 2/3 theo cùng Product ID + Draw ID + ngày/giờ/slot + kết quả.
- [ ] Giữ đúng 5 bể lớn/9 bể nhỏ: 3 pool số có A/B/C; 1 shared Max 3D + 3D+; 1 Max 3D Pro riêng.
- [ ] Giữ sáu AI game riêng; đặc biệt Max 3D và 3D+ chung storage pool nhưng không chung weights/model.
- [ ] Ghi nhận 3D+ là phần mở rộng chưa có trong code hiện tại; không tự đoán contract.
- [ ] Áp dụng set intersection, không xét vị trí; trigger forecast kỳ tiếp theo khi có ít nhất 3 số chính trùng.
- [ ] Không bật AI Training khi chưa có canonical dataset, snapshot/evidence, admission receipt và executor được xác minh.
- [ ] Không đổi thuật toán/weights/quorum hoặc tạo nhánh/baseline mới nếu chưa được cho phép.
- [ ] Chỉ báo PASS khi có log CI/test thực tế.

**Mệnh lệnh tiếp nối:** Tiếp tục từ trạng thái `main` thực tế, tuân thủ Master Handoff này. Không lặp lại công việc đã PASS. Không tự ý đổi quy tắc nghiệp vụ. Nếu phát hiện khác biệt giữa tài liệu và code hiện tại, báo rõ `HANDOFF DRIFT`, xác minh GitHub rồi mới sửa; không tự động ghi đè mã nguồn.

---

**End of LOTOSI Master Handoff — 2026-12-04**