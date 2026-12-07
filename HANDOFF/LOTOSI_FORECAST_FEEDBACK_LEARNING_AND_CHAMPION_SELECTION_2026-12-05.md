# LOTOSI — FORECAST FEEDBACK, ERROR ANALYSIS & CHAMPION–CHALLENGER LEARNING
**Ngày:** 05/12/2026 (Asia/Ho_Chi_Minh)  
**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Nhánh chuẩn:** `main`  
**Trạng thái:** YÊU CẦU NGHIỆP VỤ / THIẾT KẾ CHI TIẾT — CHƯA IMPLEMENT PRODUCTION

---

## 1. Mục tiêu người dùng

LOTOSI phải vận hành theo một vòng lặp khép kín:

1. Tự phát hành dự báo cho kỳ kế tiếp và khóa nguyên trạng dự báo trước giờ quay.
2. Sau khi kết quả kỳ đó được xác minh và lưu canonical, tự đối chiếu từng bộ dự báo với kết quả thật.
3. Tự chấm điểm; phân tích từng số trùng, từng số dự báo sai và các số thực tế đã bỏ sót.
4. Phân tích các đặc trưng đã biết tại thời điểm dự báo: tần suất, mật độ, độ trễ/gap, nhóm số nặng/nhẹ và các đặc trưng đã được định nghĩa/version hóa.
5. Đánh giá phương pháp nào có hiệu suất ngoài mẫu tốt hơn baseline và ổn định hơn qua nhiều cửa sổ.
6. Lưu phương pháp tốt nhất thành **Champion** cùng version, weights/config, feature schema, snapshot, kết quả kiểm định và lý do được chọn.
7. Dùng Champion đã được chấp nhận làm cơ sở cho dự báo lần kế tiếp; các phương pháp mới chạy dưới dạng **Challenger** để tiếp tục cạnh tranh có kiểm soát.

Mục tiêu là học từ sai số quan sát được và lựa chọn phương pháp tốt hơn bằng kiểm định, không phải khẳng định có thể tìm ra quy luật chắc chắn trong một quá trình quay số ngẫu nhiên.

---

## 2. Ba hệ thống phải tách rời

| Hệ thống | Câu hỏi cần trả lời | Không được làm |
|---|---|---|
| A/B/C/SPECIAL lịch sử | Hai kết quả đã lưu trong cùng bể trùng nhau bao nhiêu số? | Không dùng để chấm dự báo |
| Forecast Evaluation | Dự báo đã khóa khớp kết quả kỳ kế tiếp bao nhiêu? | Không sửa dự báo sau khi biết kết quả |
| Feedback Learning | Qua nhiều kỳ, phương pháp nào ổn định và tốt hơn baseline? | Không tự động promotion theo một kỳ điểm cao |

Forecast feedback chỉ nhận đầu vào từ Forecast Receipt đã khóa và actual draw đã được xác minh. Không lấy nhãn A/B/C để thay thế chỉ số chấm dự báo.

---

## 3. Vòng lặp vận hành sau mỗi kỳ

### Bước 1 — Freeze forecast trước kỳ quay
- Ghi immutable Forecast Receipt theo contract `LOTOSI_FORECAST_EVALUATION_CONTRACT_2026-12-05.md`.
- Bắt buộc có product + slot + target draw identity/date, forecast time, input cutoff, snapshot/history fingerprint, predictor/model version, feature schema, candidate list/rank, ticket budget và hash.
- Không cho sửa ngược sau target draw. Chỉnh sửa hợp lệ trước giờ quay phải tạo run/version khác, giữ bản cũ trong audit.
- Mỗi sản phẩm có một training/model stream độc lập. Lotto 5/35 chỉ có **một stream AI_LOTTO**, dùng chung lịch sử, feature snapshot, weights và checkpoint từ cả DAY_13 lẫn NIGHT_21; tuyệt đối không tách state học theo phiên. Slot vẫn được giữ trong danh tính từng draw và target Forecast Receipt để xác minh/chấm đúng kỳ. Max 3D và Max 3D Pro không dùng chung model state.

### Bước 2 — Chờ actual result hợp lệ
- Chỉ nhận kết quả kỳ kế tiếp có exact productId + drawId + drawAt + drawSlot, đã qua 2/3, raw evidence SHA-256, schema, chronology, reconciliation và canonical history read-back.
- Nếu pending/conflict/invalid/unverified thì giữ WAITING_FOR_RESULT/BLOCKED; không học từ dữ liệu đó.
- Không dùng kết quả mới hơn, kỳ khác hoặc dữ liệu chưa được admission để lấp chỗ trống.

### Bước 3 — Tự chấm, lưu evaluation receipt
Với mỗi candidate đã khóa, lưu:
- Danh sách số dự báo; danh sách số thực tế; các số giao nhau; số dự báo nhưng không xuất hiện (false positives); số thực tế nhưng không dự báo (missed hits).
- Số lượng trùng, tỷ lệ khớp, exact-match flag; các chỉ tiêu bonus/special riêng.
- Với 3D: token chuỗi 3 ký tự (giữ zero đầu), prize-group và loại hit đúng contract riêng.
- Baseline cùng sản phẩm, cùng target draws, cùng ticket budget.
- forecastRunId, actual draw identity, evaluationVersion, metricVersion và audit hash.

Chạy lại cùng receipt phải idempotent. Một target không được chấm hai lần dưới hai danh tính kỳ khác nhau.

### Bước 4 — Phân tích vì sao trùng và vì sao sai
Báo cáo per-draw gồm:
- **Hit analysis:** số nào trùng; các feature value của số đó tại thời điểm forecast cutoff.
- **False-positive analysis:** số đã chọn nhưng không xuất hiện; tần suất/gap/mật độ của chúng trước kỳ quay.
- **Missed-hit analysis:** số thực tế xuất hiện nhưng mô hình không chọn; feature và rank của chúng trước kỳ quay; lý do theo quy tắc mô hình (ví dụ rank nằm ngoài top-K, feature thấp, bị giới hạn ticket budget).
- **Pattern diagnostic:** tỷ lệ hit/miss theo dải tần suất, gap, density bin, số nặng/nhẹ và cửa sổ thời gian; chỉ tổng hợp từ dữ liệu có sẵn trước từng lần dự báo.
- **Bias check:** mô hình có thiên lệch chọn quá nhiều số tần suất cao/thấp, dải số, chẵn/lẻ hoặc vị trí hay không, nếu các trường đó được định nghĩa trong model.

Không được gán “nguyên nhân thật” cho một số chỉ vì nó nóng/lạnh hoặc xuất hiện dày/thưa. Báo cáo phải phân biệt:
1. Quan sát mô tả;
2. Giả thuyết về feature/mô hình;
3. Bằng chứng cải thiện đã vượt qua OOS.
Một kỳ đơn lẻ chỉ tạo diagnostic event, không được tự động thay đổi weights.

---

## 4. Feature families cho việc học ngược

Feature Builder phải được định nghĩa/version hóa trước khi training. Các họ đặc trưng người dùng yêu cầu:

### 4.1 Frequency — tần suất
- Đếm số lần xuất hiện từng số trong cửa sổ lịch sử có cutoff rõ ràng.
- Tách theo đúng sản phẩm, slot và loại số chính/bonus.
- So sánh với tần suất kỳ vọng của phân phối nền phù hợp, không chỉ sắp xếp tần suất thô.
- Mọi cửa sổ (ví dụ recent/medium/long) phải được đánh giá OOS; không chọn cửa sổ chỉ vì nó đẹp trên cùng tập đã dùng để điều chỉnh.

### 4.2 Density — mật độ
- Mật độ theo dải số/range/bin, nhóm lân cận và phân bố tập trung/phân tán của bộ kết quả.
- Mọi cách chia bin/range phải có version và không thay đổi giữa các lần so sánh một model version.
- Kiểm tra xem density feature có tăng hiệu suất thực sự trên dữ liệu tương lai hay chỉ mô tả lại quá khứ.

### 4.3 Heavy / Light — số nặng / số nhẹ
- Định nghĩa “nặng/nhẹ” bằng độ lệch tần suất so với kỳ vọng nền trong cửa sổ đã khóa, không dùng cảm tính hay một ngưỡng tùy tiện.
- Ghi rõ số đang được xếp vào nhóm nào tại cutoff; không dùng tần suất được tính sau kỳ mục tiêu.
- Kiểm tra hiệu năng trên các nhóm heavy/light ở từng giai đoạn OOS. Không mặc định số nặng tiếp tục nặng hoặc số nhẹ sắp xuất hiện.

### 4.4 Gap / recency — độ trễ
- Số kỳ hoặc thời gian từ lần xuất hiện gần nhất tính đến cutoff.
- Tách gap của số chính với bonus/special.
- Kiểm tra bằng OOS; không diễn giải “lâu chưa xuất hiện” thành “đến hạn phải xuất hiện”.

### 4.5 Các feature khác
Chỉ thêm khi có công thức rõ, dữ liệu nguồn xác định, version, kiểm tra missing/outlier và giả thuyết có thể kiểm chứng. Không tạo feature chỉ vì tương quan trên toàn bộ lịch sử; phải tính lại trong từng training cutoff để ngăn leakage.

**Nguyên tắc:** Feature value của một forecast run phải có thể tái tạo chính xác từ snapshot tại inputCutoffAt. Mỗi feature field phải có fieldId, semantic description, formula version, units/range, input lineage và missing-value rule.

---

## 5. Candidate bank: nhiều phương pháp cạnh tranh có kiểm soát

Tách candidate theo từng sản phẩm:
- POWER_6_55;
- MEGA_6_45;
- LOTTO_5_35 (một candidate/model track dùng chung cả DAY_13 và NIGHT_21; mỗi forecast target vẫn giữ slot gốc);
- MAX_3D;
- MAX_3D_PRO.

Candidate có thể là frequency-based, gap-based, density-based, probabilistic baseline, rule-based hoặc ensemble, nhưng chỉ được đưa vào nếu:
- Có mã nguồn và provenance hợp lệ;
- Có công thức/feature semantics rõ;
- Replay deterministic với cùng snapshot/config/seed;
- Không chứa nguồn bị loại trừ hoặc dependency không được duyệt;
- Pass schema, source isolation, leakage và parity tests.

Không tự dựng lại các thuật toán lịch sử từ tên trong báo cáo cũ. Phải có source archive hoặc commit chính xác để audit code, dependency và behavior trước khi khôi phục. Không thay predictor hiện hành bằng một candidate chưa kiểm định.

---

## 6. Champion–Challenger và cách chọn phương pháp tốt nhất

### 6.1 Champion
- Một Champion riêng cho từng product training stream; Lotto 5/35 dùng một Champion chung cho cả DAY_13 và NIGHT_21.
- Lưu predictor ID/version, model version, code commit, feature schema/version, config/weights, seed, training snapshot/fingerprint, các evaluation receipt và báo cáo OOS.
- Champion hiện tại tiếp tục là phương pháp sử dụng cho lần kế tiếp cho tới khi một Challenger vượt đầy đủ promotion gates.
- Nếu chưa có candidate nào vượt baseline đáng tin cậy, ghi rõ **NO QUALIFIED CHAMPION / BASELINE ONLY**; không ép chọn một phương pháp yếu nhất trong nhóm.

### 6.2 Challenger
- Candidate mới được chạy song song trong SHADOW trên cùng target dates và cùng ticket budget.
- Forecast của Challenger cũng phải được freeze trước target, không được chỉ chạy trên các kỳ có vẻ thuận lợi.
- So sánh theo paired outcomes trên cùng một tập kỳ; không so hai phương pháp trên hai giai đoạn khác nhau rồi kết luận hơn/kém.

### 6.3 Tiêu chí quyết định
Không chọn phương pháp chỉ theo một kỳ trúng nhiều số hoặc điểm trung bình lịch sử cao nhất. Mỗi track phải xem:
1. Mean main-number hits per ticket và phân phối hit count 0..K;
2. Exact-match/bonus/3D metrics theo đúng sản phẩm;
3. Delta so với uniform/hypergeometric baseline cùng ticket budget;
4. Kết quả rolling-origin validation và untouched OOS;
5. Confidence interval và độ ổn định qua nhiều cửa sổ;
6. Paired model comparison, multiple-testing correction và các diagnostic thống kê phù hợp;
7. Data coverage, số kỳ hợp lệ và tỷ lệ kỳ bị loại;
8. Không có future leakage, target substitution hoặc cherry-picking.

Dùng các kiểm định độc lập đã nằm trong backlog (Welford/Bessel, Student-t, Moving Block/Stationary Bootstrap tối thiểu 10.000 lần khi giả định phù hợp, calibrated Chi-square, Runs/Ljung–Box, Holm/Bonferroni/BH, Diebold–Mariano với Newey–West HAC) khi thiết kế thống kê tương ứng đã được xác định. Không chạy kiểm định máy móc khi null/assumptions không phù hợp.

### 6.4 Promotion
- Candidate chỉ được đề xuất trở thành Champion sau khi vượt baseline trong OOS theo metric và acceptance threshold đã khóa trước khi thử nghiệm.
- Kiểm tra lại bằng một OOS holdout không dùng để điều chỉnh.
- Ghi model selection report, lý do chọn, lý do loại từng Challenger và người/phiên bản phê duyệt.
- Promotion không làm mất Champion cũ; phải lưu rollback pointer.
- Nếu kết quả mới giảm chất lượng hoặc drift vượt ngưỡng đã phê duyệt, cảnh báo và quay về Champion gần nhất đã được chứng minh.

Threshold, minimum sample size và mức cải thiện có ý nghĩa phải được chốt trước từng thử nghiệm; không đặt ngưỡng sau khi thấy kết quả.

---

## 7. Quy trình học ngược và dự báo kỳ kế tiếp

Sau khi evaluation receipt được tạo:
1. Append diagnostic record với hit/miss, pre-draw feature vector và baseline delta.
2. Cập nhật tập lịch sử đánh giá của từng candidate; không sửa forecast cũ.
3. Tạo training/evaluation dataset version mới chỉ từ các draw đã được admitted và các feature được tính tại cutoff lịch sử tương ứng.
4. Huấn luyện hoặc hiệu chỉnh **Challenger trong SHADOW** bằng dữ liệu quá khứ đã được phép; tách train/validation/OOS theo thời gian.
5. Chạy lại rolling-origin evaluation cùng baseline; áp dụng promotion gates.
6. Nếu Challenger đạt gates và được phê duyệt, lưu thành Champion version mới; nếu không, giữ Champion cũ.
7. Phát hành dự báo kỳ kế tiếp bằng Champion đã được chấp nhận và ghi Forecast Receipt mới.

Không sử dụng kết quả của kỳ T để tạo lại dự báo của chính kỳ T. Kết quả T chỉ có thể tham gia input snapshot cho dự báo T+1 sau khi đã được canonical verification và admission.

---

## 8. Các điều kiện kỹ thuật bắt buộc

- Forecast Receipt, Evaluation Receipt, Feature Snapshot, Model Version và Promotion Record phải có identity/hash rõ, append-only và read-back.
- Evaluator không được tự gọi nguồn dữ liệu, ghi canonical result hoặc thay đổi forecast receipt.
- Feature Builder không được đọc dữ liệu sau cutoff.
- Training job nhận đúng snapshot/feature artifact/model version được khai báo; resume chỉ từ checkpoint có lineage và compatibility đã xác minh.
- Mismatch runId, product, slot, target, fingerprint, feature schema, model version hoặc checkpoint phải fail closed.
- Không thay đổi các số đã forecast sau khi biết kết quả.
- Không trộn dữ liệu giữa các product. Riêng Lotto 5/35, hợp nhất dữ liệu DAY_13 và NIGHT_21 theo thứ tự thời gian vào cùng một training stream; không tạo model, feature state, weights hay checkpoint riêng theo phiên. Forecast/Evaluation vẫn đối chiếu theo đúng drawId và drawSlot gốc.
- Cần audit replay: cùng receipt + cùng actual draw + cùng metric version luôn tạo cùng score/report.
- Cần rollback model và tái lập dự báo cũ từ model/config/snapshot đã lưu.

---

## 9. Chống overfitting và diễn giải đúng tính ngẫu nhiên

Các kỳ quay độc lập theo cơ chế xác suất không có nghĩa là tần suất, gap hay density lịch sử tự tạo ra lợi thế dự báo. Những feature này là giả thuyết cần kiểm chứng, không phải quy luật đã được chứng minh.

LOTOSI phải:
- So sánh với baseline xác suất chính xác của từng sản phẩm.
- Chỉ đánh giá trên dự báo đã khóa trước kỳ quay.
- Giữ untouched OOS và không điều chỉnh mô hình trên OOS.
- Điều chỉnh multiple testing khi thử nhiều feature/window/weights.
- Báo cáo sample size và uncertainty; không quảng bá cải thiện nếu khoảng tin cậy còn tương thích với baseline.
- Không dùng một chuỗi ngắn điểm cao để thay Champion.
- Có thể kết luận “chưa có phương pháp nào vượt baseline”; đó là kết quả hợp lệ.

---

## 10. Trạng thái triển khai và thứ tự ưu tiên

**Hiện tại:** các hợp đồng Forecast Receipt / next-draw evaluation mới ở mức specification. Trong source tree được audit, production predictor, semantic Feature Builder, trainer thật, rolling OOS và model registry chưa hoàn thiện; không có căn cứ để tuyên bố hệ thống đang tự học hoặc tự cải thiện.

Thứ tự thực hiện:
1. Thu nhận và audit nguồn thuật toán lịch sử đúng repository/commit; không đoán công thức.
2. Hoàn thành semantic Feature Builder theo product và cutoff. Lotto 5/35 phải tính feature trên lịch sử kết hợp DAY_13 + NIGHT_21 theo thứ tự thời gian trong một schema/stream; không partition feature dataset theo phiên.
3. Hoàn thiện Forecast Receipt + evaluator + Evaluation Receipt và baseline.
4. Hoàn thiện rolling-origin/backtest/OOS và statistical suite.
5. Xây candidate bank và Champion–Challenger SHADOW.
6. Nối trainer/registry/checkpoint resume sau khi admission, data integrity, leakage và evaluation gates PASS.
7. Chỉ promotion sau khi OOS gates và phê duyệt riêng đạt.

**AI Training, checkpoint resume activation và Production Promotion hiện vẫn DISABLED.** Tài liệu này không cấp phép bật các thành phần đó, không thay đổi thuật toán hiện hành, weights, nguồn/quorum, lịch quay, schema lịch sử hoặc dữ liệu đã lưu.


---

## PRIORITY DECISION — NEW FEEDBACK DESIGN BEFORE LEGACY POSITIONAL LEARNING (2026-12-06)

This is the primary implementation direction for LOTOSI. It takes precedence over directly porting the old project's positional-feedback selector or copying its historical 3D learner weights.

### Primary design
1. Preserve the immutable forecast-before-draw and verified exact-target evaluation boundary.
2. For every forecast method, retain its pre-draw feature vector, ordered candidate ranks, score components and input snapshot/fingerprint. After the result is verified, explain true positives, false positives and missed actuals from that frozen pre-draw state.
3. Evaluate feature families (frequency, recency, gap, density, heavy/light and other explicitly defined fields) as hypotheses. Add ablation/attribution tests so the system can test whether a feature adds value beyond the probability baseline; do not treat a descriptive correlation as a cause.
4. Build a predeclared candidate bank of alternative methods per product training stream. Lotto 5/35 has one shared candidate bank across both daily sessions; preserve exact session identity only for each forecast target and its verified evaluation. Compare candidates on identical rolling-origin targets and fixed budgets, including exact product baseline, uncertainty and multiple-testing controls.
5. Treat the learning result as a Challenger SHADOW update. Keep the current baseline/qualified Champion unchanged unless the challenger passes predeclared OOS and confirmatory gates.
6. Make “rotation” an evidence-controlled selection step over qualified candidates, not an automatic rotation of numbers or a forced change after a single miss. Preserve fixed candidate/ticket budgets, method identity and a deterministic audit trail. A rotation that cannot produce the declared number of valid unique candidates must fail closed.

### Legacy methods are supplemental candidates only
- The old 3D positional feedback equation, old per-position selector and old Top-15/two-code rotation are **not** the primary learning design and must not be copied into production by default.
- They may be retained as isolated SHADOW comparators/Challengers after product, pool, prediction-scope and strict-prior lineage are proven. They must win the same OOS comparison before they can influence a later candidate selection.
- Historical V3.2, SPECIAL prospective and Monte Carlo code parity proves implementation parity on fixtures, not real-world predictive skill. The owner's assessment that the old forecasts were unsatisfactory is a reason not to grant those methods Champion status without independent OOS evidence.
- Monte Carlo random control remains a null/baseline diagnostic, not a training label or learner.
- This priority does not change existing predictor weights, algorithms, training inputs, production paths or disabled AI/Promotion gates.

### Implementation order
Forecast Freeze / exact verified evaluation → pre-draw explanation and baseline diagnostics → semantic feature dataset → candidate bank and rolling OOS → feedback-informed Challenger SHADOW → qualified rotation/portfolio selection → Champion gates. Build only missing contracts after checking the existing P5/P6 classes and read/write paths; one canonical record per semantic event.


---

# USER OPERATING DECISION — MANUAL FORECAST, AUTOMATIC POST-DRAW LEARNING (2026-12-07)

This decision supersedes the earlier wording in Section 1 that said LOTOSI should automatically issue the next forecast. **LOTOSI must not generate or publish a forecast automatically on a timer.**

## A. The only manual action in the forecast/learning loop

- The user presses **YÊU CẦU DỰ BÁO** only when they want a forecast for a specific upcoming draw.
- The request must identify one exact product + draw slot + target date/draw. LOTOSI resolves that product's configured next eligible draw; it must not silently substitute another product or slot.
- The target draw must still be in the future. Enforce `inputCutoffAt <= forecastCreatedAt < targetDrawAt`, plus the approved pre-draw cutoff/window. A request at or after the draw cutoff is rejected; LOTOSI must never create a late forecast for a draw whose outcome may already be known.
- A successful request creates and read-back verifies one immutable Forecast Receipt. Editing/re-requesting before cutoff creates a new run/version and preserves the old receipt. After cutoff, the forecast is immutable.
- **No scheduled forecast worker, automatic next-draw forecast, or hidden forecast generation is allowed.** When no user request exists, there is no forecast receipt and no forecast score for that target.

## B. Everything after a verified actual result is automatic

The user must not need to press separate buttons for result evaluation, feedback analysis, training, checkpointing, or resume.

1. **Automatic result acquisition:** a persistent background draw-sync job checks each configured product/slot after its result-availability time. It uses the existing discovery, 2-of-3 source verification, raw-evidence SHA-256, schema, chronology, reconciliation, Training Admission and canonical write/read-back gates. Bounded retry is permitted for `NOT_PUBLISHED` or transient provider unavailability. `PENDING`, `CONFLICT`, `INVALID`, `UNVERIFIED`, admission rejection or storage rejection must never enter evaluation/training.
2. **Automatic exact-target evaluation:** after a new canonical TRUE result is written/read back, enqueue a unique, idempotent evaluation job. It matches only the exact frozen product + draw ID + draw time + slot + target date. If a matching pre-draw Forecast Receipt exists, score it and append/read-back verify the Evaluation Receipt. Replays return the same result; conflicting identities fail closed.
3. **Automatic feedback analysis:** after Evaluation Receipt verification, build the immutable diagnostic/replay sample from the original frozen forecast, exact verified actual, pre-draw feature vector, hits, false positives, missed actuals, rank/ticket budget and baseline delta. Do not infer causation from one draw and never rewrite the forecast.
4. **Automatic training preparation:** append the newly admitted TRUE actual to the eligible product training history; build the next time-bounded Dataset Snapshot and Feature Dataset from approved/versioned semantics only. Feature input for target T must use only information available before T. Keep training, validation and untouched OOS separated chronologically.
5. **Automatic Challenger training:** enqueue/execute a unique background training job for the product stream when—and only when—the semantic Feature Catalog, model architecture/runtime, typed checkpoint codec, optimizer/scheduler/RNG state contract, dataset admission and all required tests are approved. Store immutable Training Receipt and checkpoint with read-back verification. Run as SHADOW Challenger; keep the qualified Champion unchanged.
6. **Automatic validation, not automatic promotion:** run the predeclared rolling OOS, baseline, uncertainty and multiple-testing gates. A candidate that fails remains rejected/SHADOW. Champion replacement still requires the predeclared acceptance and approval gates. Training must not silently change production predictor weights.
7. **No forecast is generated at the end of this cycle.** The newly trained/validated model is merely ready for the next manual **YÊU CẦU DỰ BÁO** action.

If no Forecast Receipt exists for a verified target, LOTOSI may still include that admitted actual in the approved historical training dataset, but it must not fabricate a forecast, score or prediction-error sample for that draw.

## C. Product-stream isolation

- Keep one independent training stream per product.
- LOTTO 5/35 keeps the single `AI_LOTTO` stream shared by DAY_13 and NIGHT_21, ordered by actual chronology. Each forecast/evaluation keeps its exact slot identity.
- MAX_3D and MAX_3D_PRO remain separate model/data streams.
- Never mix products, target slots or draw identities to fill missing data.

## D. Background execution and idempotency requirements

Use persistent Android background work (WorkManager or an approved equivalent), not a ViewModel-only coroutine:
- Unique work key for draw sync: product + slot + target date.
- Unique work key for evaluation: forecastRunId + exact actual draw identity + evaluationVersion.
- Unique work key for training: product training stream + source snapshot/fingerprint + model/runtime version.
- A retry must resume the same logical work and must not duplicate canonical rows, Evaluation Receipts, Training Receipts or checkpoints.
- The queue must survive process death/reboot and continue when the UI is not open, subject to Android background/network constraints.
- The Dashboard is a read-only monitor for WAITING_FOR_RESULT, VERIFIED, EVALUATED, TRAINING_QUEUED, TRAINING_RUNNING, SHADOW_VALIDATING, BLOCKED and FAILED states. Do not require manual Evaluate/Train/Resume buttons.

## E. Current implementation status — do not overclaim

The source currently has:
- `EvaluateMaturedForecastReceiptsUseCase`, which can score matured Forecast Receipts against exact canonical history; the Dashboard currently invokes it from Archive refresh / ViewModel lifecycle.
- `AdmittedNeuralTrainingPipeline` and immutable checkpoint/receipt stores, but the production AppContainer trainer is deliberately a `completed=false` stub.
- `InspectFeedbackReplayDatasetUseCase` is a read-only projection, not a trainer.
- `UpdateAllGamesCoordinator` is an app-scoped updater invoked through the Dashboard event path; the repository has no WorkManager/PeriodicWorkRequest/AlarmManager background worker at this commit.

Therefore the requested behavior is a **target operating contract, not yet active automation**. Implementation remains blocked until persistent result-sync/evaluation work is wired to canonical TRUE writes and an approved production neural runtime + typed resume format exists. Do not mark Automatic Learning ACTIVE until an end-to-end test proves draw admission → exact evaluation → training receipt → checkpoint read-back without a manual UI action.

AI Training and Promotion remain DISABLED until these conditions pass. This decision does not approve an architecture topology, feature formula, model hyperparameter, optimizer, learning rate, tensor shape, or model promotion threshold.
