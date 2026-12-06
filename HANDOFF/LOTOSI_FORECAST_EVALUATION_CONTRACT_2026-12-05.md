# LOTOSI — FORECAST EVALUATION & NEXT-DRAW SELF-SCORING CONTRACT
**Ngày:** 05/12/2026 (Asia/Ho_Chi_Minh)  
**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Nhánh chuẩn:** `main`  
**Trạng thái:** SPECIFICATION / NOT IMPLEMENTED IN PRODUCTION

---

## 1. Mục đích và ranh giới

Mỗi lần LOTOSI phát hành dự báo phải có một quy trình đánh giá riêng, tự động đối chiếu dự báo đó với **kết quả thực tế của kỳ quay kế tiếp đúng sản phẩm và đúng phiên**. Báo cáo phải lưu điểm dự báo, các số khớp, kết quả so với baseline và lịch sử đánh giá.

Đây là chức năng đánh giá dự báo, **không phải** thống kê cặp kết quả lịch sử A/B/C:
- A/B/C/SPECIAL: so sánh từng cặp kết quả đã lưu trong cùng bể dữ liệu.
- Forecast Evaluation: so sánh một bản dự báo đã khóa trước giờ quay với kết quả của kỳ mục tiêu kế tiếp.
- Hai chức năng có bảng, bộ lọc, công thức và báo cáo riêng. Không dùng nhãn A/B/C để chấm điểm dự báo.

Tự chấm điểm nghĩa là chương trình tính điểm theo quy tắc đã khóa và lưu báo cáo. **Không có nghĩa tự động thay đổi thuật toán, weights hoặc tự huấn luyện**. Training và Promotion hiện vẫn DISABLED.

---

## 2. Bản ghi dự báo bất biến — Forecast Receipt

Mỗi forecast run phải phát hành một bản ghi không thể sửa ngược sau khi biết kết quả, gồm tối thiểu:

- forecastRunId duy nhất và forecastCreatedAt (Asia/Ho_Chi_Minh hiển thị; lưu Instant UTC).
- productId, drawSlot, targetDrawDate và khóa kỳ mục tiêu kế tiếp.
- Khi kết quả công bố, gắn actual drawId/drawAt đúng theo nguồn chính thức; không thay target bằng một kỳ khác.
- inputSnapshotId, historyFingerprint, featureArtifactId/schemaId nếu có.
- predictorId, predictorVersion, modelVersion, cấu hình/tham số và phiên bản quy tắc chấm điểm.
- Danh sách dự báo có thứ tự/rank; mỗi bộ số dự báo; số lượng candidate/ticket; hash nội dung dự báo.
- Thời điểm cutoff dữ liệu. Bắt buộc: `inputCutoffAt <= forecastCreatedAt < targetDrawAt`.
- Trạng thái: CREATED/LOCKED, WAITING_FOR_RESULT, SCORED, hoặc INVALIDATED với lý do có audit.

Forecast Receipt phải được ghi bền vững trước giờ quay và read-back kiểm tra hash. Sau giờ quay, không được sửa số, thứ tự, rank, cutoff, model version hay target. Chỉnh sửa dự báo tạo forecastRunId mới chỉ được phép trước giờ quay; bản cũ được giữ nguyên lịch sử và ghi trạng thái.

Với Lotto 5/35, DAY_13 và NIGHT_21 vẫn là hai danh tính kỳ quay riêng khi freeze Forecast Receipt và đối chiếu actual; tuyệt đối không lấy kết quả phiên này để chấm phiên kia. Tuy nhiên, **AI_LOTTO chỉ có một luồng học duy nhất**: lịch sử và feature training dùng chung dữ liệu đã xác minh của cả hai phiên theo thứ tự thời gian, không chia model/weights/checkpoint theo ngày hoặc đêm.

---

## 3. Khóa kết quả thực tế trước khi chấm

Chỉ chạy evaluator khi kết quả kỳ mục tiêu đã:
1. Khớp đúng productId + drawId + drawAt + drawSlot.
2. Qua nguồn chính đang được phê duyệt, quorum 2/3, schema, evidence SHA-256, chronology, reconciliation audit và Training Admission/canonical history gate hiện hành.
3. Được ghi hoặc xác nhận đã có trong canonical history và đọc lại thành công.

PENDING, CONFLICT, INVALID, UNVERIFIED, ADMISSION_REJECTED hoặc STORAGE_REJECTED không được chấm. Trạng thái phải là WAITING_FOR_RESULT hoặc BLOCKED; tuyệt đối không lấy kết quả chưa xác minh, kết quả của kỳ khác hay dữ liệu nhập tay không có provenance.

---

## 4. Cách chấm điểm cho trò chơi số chính

### 4.1 Power 6/55 và Mega 6/45
Với mỗi bộ dự báo gồm đúng sáu số chính, so sánh tập số chính với sáu số chính đã quay:
- matchedMainCount = số phần tử giao nhau, từ 0 đến 6.
- mainHitRate = matchedMainCount / 6 × 100%.
- exactMainMatch = true chỉ khi trùng cả sáu số chính.
- Lưu chính xác danh sách số khớp và số không khớp.

Power 6/55 Jackpot 2/số đặc biệt giữ thành chỉ tiêu bonus riêng; không cộng vào matchedMainCount hoặc mainHitRate. Quy tắc Jackpot 2 phải theo schema nguồn hiện hành.

### 4.2 Lotto 5/35
Với mỗi bộ dự báo gồm đúng năm số chính:
- matchedMainCount = số phần tử giao nhau, từ 0 đến 5.
- mainHitRate = matchedMainCount / 5 × 100%.
- exactMainMatch = true chỉ khi trùng đủ năm số chính.
- Bonus 1–12 ghi nhận và chấm ở chỉ tiêu phụ độc lập; không gộp vào số khớp chính.

DAY_13 và NIGHT_21 được chấm riêng theo đúng target draw identity.

### 4.3 Max 3D và Max 3D Pro
- Tách sản phẩm, model, lịch sử và báo cáo.
- Bảo toàn token kết quả dưới dạng chuỗi đúng ba ký tự, kể cả số 0 đầu (ví dụ `007`).
- Đánh giá theo đúng nhóm giải/prize group mà bản dự báo công bố. Ghi exact token hit, prize-group hit và position/digit hit chỉ khi loại dự báo có định nghĩa vị trí.
- Không đổi token sang số nguyên; không gộp hai sản phẩm; không dùng A/B/C 6 số cho 3D.

---

## 5. Đối chiếu baseline công bằng

Mỗi báo cáo phải đặt predictor cạnh baseline ngẫu nhiên/đồng xác suất dùng cùng:
- sản phẩm, phạm vi số, số lượng số trong mỗi bộ;
- số bộ dự báo (ticket budget) và số kỳ được đánh giá;
- quy tắc xử lý bonus/special;
- thời điểm cutoff và tập kỳ lịch sử.

Với một bộ chọn r số trong N số và kết quả thực tế chọn k số, baseline giao nhau dùng phân phối hypergeometric:
`P(X=x) = C(r,x) × C(N-r,k-x) / C(N,k)`.
Kỳ vọng số trùng ngẫu nhiên là `E[X] = r × k / N`.

Giá trị đối chiếu cho một bộ có cùng kích thước với kết quả chính:
- Power 6/55: N=55, r=k=6, E[X]=36/55 ≈ 0,655 số.
- Mega 6/45: N=45, r=k=6, E[X]=36/45 = 0,8 số.
- Lotto 5/35: N=35, r=k=5, E[X]=25/35 ≈ 0,714 số.

Đây là kỳ vọng lý thuyết, không phải lời hứa xác suất thắng và cũng không phải điểm dự báo. Bonus và 3D phải có baseline/null riêng, được định nghĩa theo không gian kết quả chính xác của từng sản phẩm.

Nếu có nhiều bộ dự báo, evaluator phải chấm tất cả bộ đã khóa; các chỉ số top-N/portfolio phải dùng cùng ticket budget và quy tắc tổng hợp đã đăng ký trước khi biết kết quả. Không được chỉ báo cáo bộ tốt nhất sau khi quay hoặc thay đổi N để làm đẹp thành tích.

---

## 6. Báo cáo tự chấm điểm

Mỗi forecast run sau khi chấm phải có:
- target product/slot/date/drawId và trạng thái xác minh kết quả.
- từng bộ dự báo, kết quả thực tế, số khớp, tỷ lệ khớp, số chính/bonus/3D được tách riêng.
- predictor score, baseline expectation, chênh lệch so với baseline và số lượng kỳ/bộ dự báo đã đánh giá.
- thống kê tích lũy theo sản phẩm, theo predictor/model version, theo cửa sổ thời gian và theo ticket budget.
- danh sách forecast còn chờ kết quả hoặc bị khóa do dữ liệu chưa xác minh.
- evaluationVersion, công thức/version, snapshot/fingerprint và audit trail để tái tính độc lập.

Không gộp nhiều sản phẩm vào một điểm duy nhất. Không dùng tỷ lệ khớp trên một kỳ đơn lẻ để kết luận predictor tốt hơn ngẫu nhiên.

### Giao diện Dự báo đề xuất
Khu vực **ĐÁNH GIÁ DỰ BÁO** là tab/nhánh riêng với:
1. Dự báo đã khóa cho kỳ kế tiếp.
2. Kết quả thực tế sau khi xác minh.
3. Điểm từng bộ và tỷ lệ số khớp.
4. So sánh với baseline ngẫu nhiên.
5. Lịch sử điểm theo sản phẩm/model và biểu đồ hiệu suất.
6. Trạng thái chờ kết quả/xác minh hoặc đã chấm.

Không đặt khu vực này chung với màn hình A/B/C/SPECIAL lịch sử.

---

## 7. Rolling backtest / OOS

- Dùng rolling-origin/walk-forward. Tại mỗi mốc, build snapshot chỉ đến thời điểm cutoff và phát hành forecast giả lập trước kỳ target kế tiếp.
- Khóa forecast trước target; sau đó mới nạp target result trong tập đánh giá. Không shuffle ngẫu nhiên làm phá vỡ thứ tự thời gian.
- Phân chia train/validation/OOS theo thời gian; OOS không được dùng lại để chọn feature, weights, cửa sổ hoặc tham số rồi vẫn gọi là OOS.
- Mỗi kỳ phải có baseline cùng budget, prediction receipt và evaluation receipt.
- Báo cáo số kỳ, số forecast, coverage, missing/invalid targets, confidence interval, multiple-testing correction và độ ổn định theo cửa sổ.
- Exact hypergeometric/null test và các phép kiểm định độc lập phải được hiệu chuẩn theo giả thuyết không và đặc tính từng sản phẩm.
- Chỉ so sánh predictor khi cùng tập target và cùng quy tắc chấm.

---

## 8. Lưu trữ và an toàn vận hành

- Forecast receipt và evaluation receipt là hai loại bản ghi riêng, append-only.
- Unique identity cho evaluation tối thiểu gồm forecastRunId + target draw identity + evaluationVersion.
- Chạy lại cùng đánh giá phải trả về ALREADY_IDENTICAL; dữ liệu khác dưới cùng identity phải bị từ chối, không ghi đè.
- Nếu kết quả thực tế được điều chỉnh bởi nguồn sau khi đã xác minh, phải tạo reconciliation/correction record mới, giữ nguyên bản dự báo gốc và toàn bộ evaluation cũ; không âm thầm sửa điểm cũ.
- Evaluator không được gọi provider, không ghi canonical draw history và không tự kích hoạt training.
- Evaluation failure không được làm hỏng Forecast Receipt hoặc canonical history.

---

## 9. Điều kiện nghiệm thu bắt buộc

1. Forecast receipt được tạo trước thời điểm target draw và không thể sửa sau đó.
2. Chấm đúng kỳ kế tiếp chính xác theo product + slot + date + drawId; Lotto DAY_13/NIGHT_21 tách.
3. Chỉ chấm khi canonical actual result đã qua 2/3 và integrity gate.
4. Unit tests cho 0 đến 6 hit Power/Mega; 0 đến 5 hit Lotto; bonus tests độc lập.
5. 3D tests bảo toàn leading zero, prize group và tách Max 3D / Max 3D Pro.
6. Hypergeometric baseline được kiểm bằng exact enumeration/known cases; ticket budget match.
7. Replay idempotent, duplicate/revised/corrupt receipt fail closed.
8. Rolling-origin tests chứng minh không có future leakage.
9. Tổng điểm có thể tái tính từ Forecast Receipt + canonical actual draw + evaluation version.
10. Forecast Evaluation không gọi predictor để viết lại forecast, không đổi model weights và không bật training.

---

## 10. Trạng thái hiện tại và bước thực hiện

**NOT IMPLEMENTED:** Trong source tree đã rà soát chưa có production forecast engine, immutable Forecast Receipt, next-draw evaluator, evaluation receipt hoặc baseline-comparison UI. Tài liệu này là hợp đồng yêu cầu, chưa phải chức năng đã chạy.

Thứ tự thực hiện:
1. Khôi phục/duyệt nguồn predictor có provenance; không tự dựng thuật toán từ tên gọi.
2. Chốt contract và test cho Forecast Receipt + exact-next-draw identity.
3. Xây evaluator độc lập và baseline hypergeometric cho 6 số/5 số; sau đó định nghĩa baseline riêng cho bonus và 3D.
4. Xây rolling-origin/backtest/OOS và evaluation report.
5. Thêm màn hình Đánh giá dự báo riêng.
6. Chỉ khi toàn bộ test/OOS gates đạt mới đề xuất trainer SHADOW; Training, checkpoint resume activation và Promotion tiếp tục DISABLED cho tới khi được duyệt riêng.

Không thay đổi lịch quay, product schema, canonical history, nguồn/quorum, prediction weights hoặc training data chỉ để triển khai evaluator.


---

# FEEDBACK LEARNING EXTENSION — 2026-12-05

Self-scoring is the first stage of a controlled feedback-learning loop, not the end of the process. After each verified next-draw evaluation:
1. Store exact hits, false positives, missed actual numbers, rank, ticket budget, pre-draw feature vector and baseline delta in an immutable evaluation/diagnostic receipt.
2. Analyze frequency, density, heavy/light classification and gap only from feature values calculated before that target draw. Separate descriptive evidence from hypotheses; one draw never proves a cause.
3. Accumulate outcomes across many locked forecasts and compare candidate methods on identical target draws.
4. Maintain one Champion per product training stream and evaluate new Challengers in SHADOW. Lotto 5/35 has one AI_LOTTO Champion/Challenger stream shared by DAY_13 and NIGHT_21; target receipts retain the exact draw slot. A Champion record includes model/code version, feature schema, parameters/weights, training snapshot/fingerprint, OOS metrics, confidence/uncertainty and approval/rollback references.
5. Keep the last qualified Champion for the next forecast. A Challenger replaces it only after predeclared rolling validation + untouched OOS, baseline comparison, multiple-testing control and approval gates pass.
6. If no candidate robustly exceeds the correct random baseline, report NO QUALIFIED CHAMPION / BASELINE ONLY; do not select a winner just because it had the highest historical score.

This extension is specified in [LOTOSI_FORECAST_FEEDBACK_LEARNING_AND_CHAMPION_SELECTION_2026-12-05.md](LOTOSI_FORECAST_FEEDBACK_LEARNING_AND_CHAMPION_SELECTION_2026-12-05.md). Frequency, density, heavy/light and gap are hypotheses/features to evaluate, not proven predictive laws. The current production predictor and weights are not automatically changed after each draw. Training, checkpoint resume activation and Promotion remain DISABLED until all gates and separate approval pass.
