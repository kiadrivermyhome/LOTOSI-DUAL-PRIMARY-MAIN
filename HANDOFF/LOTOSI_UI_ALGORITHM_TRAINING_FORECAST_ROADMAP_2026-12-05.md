# LOTOSI — UI DESIGN BASELINE, ALGORITHM GAP AUDIT & COMPLETION ROADMAP
**Ngày:** 05/12/2026 (Asia/Ho_Chi_Minh)  
**Repository chuẩn:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Nhánh:** duy nhất `main`  
**HEAD được rà soát:** `5ec25f11317986fad350b4a7ad84a462f5165ea7`  
**Phạm vi:** tài liệu định hướng và audit tĩnh; không thay đổi mã nguồn ứng dụng, predictor, AI weights, dữ liệu huấn luyện hoặc trạng thái bật/tắt training.

---

## 1. Giao diện chuẩn được chốt từ hai mẫu người dùng cung cấp

### 1.1 Ngôn ngữ thiết kế
- Nền **Deep Navy** làm màu nền xuyên suốt; không dùng nền đen tuyệt đối.
- Thẻ nội dung xanh navy sáng hơn nền, bo góc; viền Sapphire/Cyan mảnh, có hiệu ứng sáng vừa phải.
- Chữ trắng/ngà, tiêu đề đậm, số liệu dễ đọc; trạng thái dùng xanh lá/vàng/đỏ có ý nghĩa nhất quán.
- Nút hành động chính **CẬP NHẬT TẤT CẢ TRÒ CHƠI** nổi bật, một thao tác cập nhật chung; không tạo thêm nút cập nhật riêng cho từng trò chơi.
- Dữ liệu hiển thị phải lấy từ SQLite/kho bằng chứng/đầu ra nghiệp vụ thật. Không dùng số liệu, ngày, mã kỳ hoặc kết quả giả từ ảnh mẫu làm dữ liệu thật.

### 1.2 Cấu trúc màn hình
1. **Trang chủ:** nhận diện LOTOSI; nút cập nhật tất cả; trạng thái đồng bộ; số bản ghi mới/đã có/chờ xác minh/lỗi; danh sách năm sản phẩm và sáu phiên; điều hướng dưới.
2. **Kho dữ liệu:** tab Tổng quan / Lịch sử kỳ quay / Nhật ký cập nhật; tổng số kỳ, dung lượng, khoảng ngày, số kỳ từng sản phẩm, lần cập nhật gần nhất và quy tắc lưu trữ.
3. **Kết quả trùng A – B – C:** ba tab sản phẩm số; giải thích A/B/C; tổng hợp số kỳ và tỷ lệ; kết quả gần nhất; chỉ số liệu đã đối chiếu từ lịch sử.
4. **Danh sách kết quả trùng:** lọc theo sản phẩm, loại trùng và khoảng ngày; hiển thị kỳ quay, mã kỳ, ngày quay, kết quả thật, nhóm trùng; phân trang và xuất CSV.
5. **Thống kê trùng A – B – C:** thống kê theo giai đoạn, tổng hợp toàn bộ và xu hướng; cho phép mở bảng dữ liệu chi tiết.
6. **Max 3D / Max 3D Pro:** khu vực phân tích riêng cho kết quả 3 chữ số; giữ nguyên token 3 ký tự và tách biệt hai sản phẩm/model. Không áp dụng nhãn A/B/C của trò chơi 6 số cho 3D.

### 1.3 Định nghĩa nghiệp vụ A/B/C
- **A:** kết quả lịch sử có đúng 3 số trùng với nhóm số được đối chiếu.
- **B:** kết quả lịch sử có đúng 4 số trùng.
- **C:** kết quả lịch sử có đúng 5 số trùng.
- Đây là **phân loại kết quả đã xảy ra**, không phải dự báo, không phải nhóm số dự báo, không phải cấp độ AI.
- Ba tab sản phẩm theo thiết kế: Power 6/55, Mega 6/45, Lotto 5/35.
- Trước khi viết bộ đếm chính thức, phải khóa quy tắc đếm số trùng theo từng payload. Hiện schema lưu số chính và số đặc biệt/bonus ở trường riêng; không tự ý gộp bonus của Power 6/55 hoặc Lotto 5/35 vào số chính, không tự ý loại bonus. Chính sách tính match phải được ghi rõ và có test riêng cho từng sản phẩm. Nhóm đúng 6 số (nếu có) phải có quy tắc riêng, không được cộng chồng vào A/B/C.
- Tất cả thống kê A/B/C phải tái lập được từ dữ liệu lịch sử chuẩn; không được lấy ví dụ minh họa trên mockup làm số liệu.

---

## 2. Trạng thái kiểm tra mã nguồn trên main

### 2.1 Tình trạng repository/CI tại thời điểm audit
- HEAD `main`: `5ec25f11317986fad350b4a7ad84a462f5165ea7`.
- Chỉ có một nhánh: `main`; không tạo nhánh mới hoặc cây nguồn song song.
- Inventory: **162 entries / 125 blobs; 45 Kotlin production, 32 Kotlin unit-test, 4 Kotlin instrumentation-test**.
- Android CI [#47475304690](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47475304690): **SUCCESS** trên mã ứng dụng `553b4fbe8bb620be595f284f3891105703fe7ef4`; toàn bộ các bước của job gồm Android API 30+, Kotlin compile, unit tests, Debug APK, signing fingerprint và SQLite instrumentation API 35 đều SUCCESS.
- Clean Source Guard [#47475304700](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47475304700): **SUCCESS** trên commit ứng dụng `553b4fbe...`.
- Clean Source Guard [#47475363055](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47475363055): **SUCCESS** trên HEAD tài liệu `5ec25f1...`.
- `main.protected=false`: bảo vệ nhánh chưa bật; chủ repo cần bật required checks, cấm force-push và xóa nhánh trong GitHub Settings.
- CI thành công không đồng nghĩa đã kiểm thử live mọi nguồn trên thiết bị thật; G1 physical acceptance còn các bước read-back SQLite/bằng chứng và xác nhận đủ sáu phiên theo handoff hiện hành.

### 2.2 Phần đã có trong mã vận hành
- Danh mục năm sản phẩm và sáu phiên quay; Lotto 5/35 DAY_13 và NIGHT_21 tách biệt.
- Ba nguồn chính và quorum 2/3; kiểm tra exact draw identity, payload, provenance, raw SHA-256, chronology, immutable evidence, audit và canonical SQLite write.
- Dataset Snapshot có product/pool/slot riêng, fingerprint bất biến, kiểm tra dữ liệu không vượt cutoff.
- Feature Dataset có schema ID, source lineage, feature cutoff, target identity, thứ tự thời gian, vector hữu hạn và kiểm tra không dùng source draw sau cutoff/target.
- Checkpoint và Training Receipt có lưu trữ append-only, kiểm tra digest/lineage và read-back.
- P9 là báo cáo đối chiếu receipt/checkpoint theo kiểu read-only; không tự chạy hoặc sửa training state.

### 2.3 Khoảng trống thuật toán và dự báo đã xác nhận
**A. Predictor production chưa có**
- Không thấy engine dự báo 6 số hoặc 3D đang được nối trong cây production hiện tại trên `main`.
- Báo cáo audit trước xác định các candidate (logistic scoring, long-frequency, recent-20, adaptive blend, special-number path, random baseline, exact hypergeometric baseline; 3D occurrence ranking, special-prize blend, positional feedback, Online Learner V3.2) nằm trong archive lịch sử, **không phải engine production hiện tại**.
- Không được nhập lại archive nguyên gói; archive có dấu vết nguồn cũ bị loại trừ. Chỉ xem xét module thuần sau dependency/source review và parity tests.

**B. Feature Store mới là hợp đồng + validator, chưa phải feature builder hoàn chỉnh**
- `FeatureSchemaDefinition` hiện lưu field ID có thứ tự; `FeatureSample` lưu vector số.
- Validator kiểm tra lineage, schema, cutoff và chống temporal leakage, nhưng mã hiện tại không định nghĩa ý nghĩa và công thức của từng feature, cũng không chứng minh giá trị số thực sự được tính đúng từ các draw đã khai báo.
- Cần feature catalog có định nghĩa, version, công thức, nguồn đầu vào, kiểm thử tính lặp lại và test đối chiếu độc lập trước khi huấn luyện.

**C. Neural trainer đang bị khóa ở stub**
- `AppContainer.kt` nối `AdmittedNeuralTrainingPipeline` với executor trả về `completed=false` và thông báo không có production trainer; training vẫn DISABLED.
- Pipeline hiện cung cấp admission/snapshot/feature/checkpoint/receipt boundary và có test với test executor. Điều này không chứng minh mô hình đã train.
- Chưa có model architecture/runtime/trainer production, model registry, metric output và evaluator gắn với pipeline.
- Checkpoint payload là opaque bytes. Repository đã lưu/đọc và kiểm integrity; chưa có model-specific decoder/restore/resume runtime được nối.
- P9 xác minh receipt/checkpoint lineage và integrity, không đánh giá model có dự báo tốt hay không.

**D. Backtest/OOS và statistical validation chưa được hoàn tất trên main**
- Chưa có production backtest/OOS evaluator được kết nối với predictor.
- Những phép kiểm định dưới đây vẫn là backlog; không được diễn giải là đã chạy: exact hypergeometric/joint bonus null; Welford + Bessel correction; Student-t; Moving Block/Stationary Bootstrap tối thiểu 10.000 lần; Chi-square đã hiệu chuẩn; Runs/Ljung–Box; Holm/Bonferroni/BH; Diebold–Mariano với Newey–West HAC.
- G1 live-device acceptance và freshness policy vẫn cần hoàn thành riêng trước khi mở đường dữ liệu huấn luyện.

**E. Điểm hardening trong pipeline**
- `AdmittedNeuralTrainingPipeline` dùng `require` khi executor trả về runId khác command. Nếu executor production lỗi hợp đồng, lời gọi có thể ném exception thay vì trả kết quả rejection có kiểu rõ ràng. Cần đổi sang fail-closed typed rejection và thêm regression test trước khi nối trainer thật.
- Không có căn cứ để bật training hoặc promotion chỉ vì checkpoint/receipt ghi được; phải bổ sung đánh giá chất lượng, OOS và registry gate.

---

## 3. Công việc cần tiếp tục — thứ tự và tiêu chí đóng

| Mã | Công việc | Trạng thái | Điều kiện hoàn tất |
|---|---|---|---|
| UI-01 | Chuẩn hóa Deep Navy theo các mẫu đã duyệt | SPECIFIED / chưa code | Trang chủ, kho dữ liệu, lịch sử, thống kê và màn hình chi tiết đồng bộ; dữ liệu thật; không placeholder |
| UI-02 | Màn hình kết quả trùng A/B/C cho ba sản phẩm số | SPECIFIED / chưa code | A=đúng 3, B=đúng 4, C=đúng 5; semantics bonus đã khóa; không hiển thị như dự báo |
| ALG-01 | Rà soát archive thuật toán và nguồn phụ thuộc | TODO | Có manifest candidate, license/source review, dependency scan, source-exclusion scan; không merge nguyên archive |
| ALG-02 | Khôi phục candidate 6 số vào SHADOW | TODO | Golden parity, deterministic replay, exact/random baseline và no-future-leakage PASS |
| ALG-03 | Khôi phục candidate 3D vào SHADOW | TODO | Token 3 ký tự giữ dạng String; Max 3D và Max 3D Pro tách data/model/state; parity và no-leakage PASS |
| D5-01 | Hoàn thiện semantic Feature Store | TODO | Feature ID có công thức/version/đơn vị/nguồn; builder xác định; deterministic values; lineage và cutoff tests PASS |
| D5-02 | Hoàn thiện Prospective / Backtest / OOS repositories và validators | TODO | Một canonical read/write path; schema-specific validation; không đọc tương lai; migration không mất dữ liệu |
| STAT-01 | Xây bộ kiểm định thống kê độc lập | TODO | Mỗi phép kiểm định có null, assumptions, test fixtures và report; không tự sửa weights/predictor |
| TRAIN-01 | Đổi executor stub thành trainer SHADOW có kiểm soát | BLOCKED | Chỉ mở sau G1 và D5/STAT gates; train chỉ trên admitted snapshot; receipt/checkpoint liên kết đúng run/product/model/schema |
| TRAIN-02 | Model Registry + checkpoint resume | TODO | Version/model compatibility; restore exact state; interrupted/resumed run reproducible; conflict/corrupt checkpoint fail closed |
| FORECAST-01 | Hoàn thiện forecast engine 6 số | TODO | Mỗi sản phẩm độc lập; output tái lập; baseline comparison; rolling-origin backtest và OOS report |
| FORECAST-02 | Hoàn thiện forecast engine 3D | TODO | Max 3D / Max 3D Pro tách biệt; bảo toàn leading zero; đánh giá riêng từng prize group |
| RELEASE-01 | Promotion sang production | DISABLED | Tất cả quality/OOS/integrity gates PASS và có phê duyệt riêng; không tự bật |

### 3.1 Bộ kiểm định bắt buộc cho candidate forecasting
1. Đối chiếu xác suất nền bằng phân phối hypergeometric đúng cho từng sản phẩm; bonus/special phải dùng joint/multivariate distribution phù hợp, không lấy công thức 6/45 áp cho mọi loại.
2. Rolling-origin / walk-forward: tại mỗi kỳ chỉ được dùng lịch sử đã tồn tại trước kỳ mục tiêu.
3. So sánh candidate với uniform-random/exact-null; báo cáo uncertainty, sample size và multiple-testing correction.
4. Kiểm tra ổn định qua nhiều cửa sổ, thời kỳ và phiên; không chỉ chọn cửa sổ đẹp nhất.
5. Báo cáo OOS riêng, không dùng tập OOS để chỉnh feature/weight rồi vẫn gọi là OOS.
6. A/B/C là kết quả thống kê lịch sử theo match count; không lấy tỷ lệ A/B/C làm bằng chứng tự thân rằng predictor có khả năng dự báo.

### 3.2 Quy trình huấn luyện dự kiến (chưa bật)
1. Chỉ đọc canonical history đã qua 2/3 và Training Admission; xác minh lại immutable evidence.
2. Tạo snapshot bất biến theo product + pool + draw slot + cutoff; lưu history fingerprint.
3. Dùng feature builder có semantic version để tạo feature artifact; mỗi sample có target, feature cutoff và source draw lineage.
4. Chia train/validation/OOS theo thời gian, không random shuffle phá vỡ chronology.
5. Chạy trainer ở SHADOW; ghi model version, hyperparameters, seed, dataset/snapshot/fingerprint, feature schema, start/end, metrics và log.
6. Lưu checkpoint; read-back, xác minh digest và model compatibility; test resume từ checkpoint.
7. Đánh giá baseline, calibration, stability và OOS; ghi evaluation receipt độc lập với training receipt.
8. Chỉ promotion sau tất cả quality gates và phê duyệt riêng. Hiện bước 4–8 chưa có production implementation/activation; training vẫn DISABLED.

---

## 4. Các nguyên tắc không thay đổi
- Một repo, một cây nguồn chuẩn, một nhánh `main`; không tự tạo nhánh hoặc ZIP song song.
- LOTOSI độc lập, không đưa Vietlott hoặc nguồn bị loại trừ vào operational code, data, tests, fixtures, workflows hay AI pipeline.
- Năm sản phẩm và sáu phiên quay; Lotto DAY_13/NIGHT_21 tách biệt.
- Ba nguồn chính hiện hành và quorum 2/3 giữ nguyên.
- Android 11+ (API 30+) giữ nguyên.
- Không thay đổi prediction algorithm, weights, training inputs, product schedule, canonical schema meaning hoặc dữ liệu lịch sử trong đợt cập nhật tài liệu này.
- AI Training, Neural Training, checkpoint resume activation và Production Promotion tiếp tục **DISABLED**.
- Không gọi A/B/C là dự báo. Không dùng ảnh mockup hoặc dữ liệu giả làm kết quả thật.

---

## 5. Kết luận audit
Ở HEAD được rà soát, nền móng dữ liệu và admission tương đối đầy đủ, nhưng LOTOSI chưa có chuỗi sản phẩm dự báo hoàn chỉnh: **predictor production chưa có; feature semantics/builder còn thiếu; trainer thật chưa nối; checkpoint chưa có runtime resume; backtest/OOS và evaluator thống kê chưa hoàn tất**. Vì vậy công việc tiếp theo phải là hoàn thành audit + shadow candidates + semantic Feature Store + validation, rồi mới nối trainer và triển khai dự báo; không bật training/promotion trong lúc các cổng này chưa đạt.


---

## CURRENT IMPLEMENTATION UPDATE — 2026-12-05

### Exact A/B/C result matching
- Static source review found that the previous domain implementation used cumulative thresholds: a result with 4 matches belonged to A and B, and a result with 5/6 matches belonged to A/B/C. That did not match the specified exact categories.
- Updated `AbcOverlapGroup` to mutually exclusive exact match counts: **A = exactly 3, B = exactly 4, C = exactly 5**.
- A 6-of-6 match is intentionally outside A/B/C. Bonus/special numbers remain excluded from the overlap comparison, consistent with the existing canonical query contract.
- Updated domain unit tests, history-query tests for Power and Lotto, and Android SQLite instrumentation expectations to verify exact buckets and no overlap.
- This is historical result classification only; it does not change any prediction algorithm or forecast candidate.

### Neural pipeline fail-closed hardening
- Replaced an executor run-ID `require` that could throw with a typed `ReceiptRejected` result when executor.runId differs from command.runId.
- Added regression assertions that the mismatched executor result writes neither checkpoint nor training receipt.
- Trainer remains a disabled stub in AppContainer; no training or promotion was activated.

### Validation
- Source Guard #47478413174: SUCCESS on code commit `8a5678f38dc51df6de3e5a87eea73d478d97571a`.
- Android CI #47478413234: launched on the same commit; final conclusion and test counts must be read from that run before declaring PASS.
- Code commits: `d9efb89d7151ad9a5ebacf495290d8e0374ed477` (typed executor rejection + unit test), followed by `8a5678f38dc51df6de3e5a87eea73d478d97571a` (exact ABC domain + tests).


---

## 6. Audit correction and execution status — 2026-12-05 (latest main review)

This addendum supersedes any earlier status in this roadmap where it conflicts with the latest code or the current handoff.

### Verified implementation updates
- **A/B/C backend classification is implemented** in `LotteryDataPool.kt` and `CanonicalPoolHistory.kt`: A/B/C are mutually exclusive exact counts (3/4/5 main-number matches). Six matches belong to none of these groups. Unit and Android SQLite integration expectations were updated in commit `8a5678f38dc51df6de3e5a87eea73d478d97571a`. The corresponding user-facing full Navy screen flow is still a UI implementation task, not complete merely because the query/domain layer exists.
- The current A/B/C implementation explicitly excludes special/bonus numbers from the match count. This is the current code behavior, not a newly approved rule for every product. Product-specific bonus treatment must be confirmed before expanding the UI or changing the query semantics.
- **Training executor run-ID mismatch is already hardened**: commit `8a6d5fc404fca11f2d9b6063806269d11ac5d27a` replaces a throwing `require` with typed `ReceiptRejected`; commit `d9efb89d7151ad9a5ebacf495290d8e0374ed477` adds regression coverage asserting no checkpoint or receipt is written. The earlier note describing this as a pending fix is superseded.
- Production neural executor remains a deliberate disabled stub in `AppContainer.kt`; no real model training is running.

### Source archive intake result
- The two uploaded handoff ZIPs contain only Markdown documents, not historical algorithm Kotlin modules.
- The uploaded Android CI ZIP contains the built APK and test reports, not the predictor source archive.
- The current canonical Git tree has no production predictor, forecasting engine, backtest/OOS evaluator or semantic feature-builder implementation files.
- Therefore ALG-01 candidate source restoration/parity/dependency review remains **BLOCKED / NOT RUN** until the actual historical algorithm source archive or exact repository commit is supplied. Candidate names in old reports are not sufficient to reconstruct formulas or dependencies. No algorithm was guessed or copied.

### Current repository and CI evidence
- Latest reviewed canonical `main` HEAD: `cc334c60843352920d461aac87497075ff48fb70`.
- Only branch: `main`.
- Clean Source Guard #47478503700: **SUCCESS** on the latest reviewed handoff HEAD.
- Android CI #47478413234: **IN PROGRESS** on code commit `8a5678f38dc51df6de3e5a87eea73d478d97571a`; do not mark the A/B/C code update fully CI-accepted until API 35 instrumentation and the workflow finish successfully.
- The 2-of-3 active provider roster in current `SOURCE_POLICY.md` and `PrimarySource.kt` is XSKT.com.vn, Minh Chính and Xổ Số Minh Ngọc. XoSo.xyz appears only as a deprecated historical identity for reading old evidence and is not an active provider. The 2026-12-03 handoff's old trio wording is superseded by the 2026-12-04 replacement recorded in SOURCE_POLICY.

### Next executable sequence
1. Obtain the actual legacy algorithm source archive or exact source repository/commit; inspect it offline first, inventory all modules/dependencies and prohibited-source contamination, then compare candidate behavior against documented baselines.
2. Until source arrives, do not invent feature formulas or forecast weights. Keep semantic Feature Builder, production predictor, OOS evaluator, real trainer and checkpoint resume **NOT IMPLEMENTED / DISABLED**.
3. After algorithm provenance and formula approval, define per-product feature semantics and build deterministic, independently tested feature generation; then construct rolling-origin backtest/OOS.
4. Keep production promotion disabled until all statistical and OOS gates pass.


---

# CORRECTION — PAIRWISE A/B/C + SPECIAL SIX MATCH — 2026-12-05

## Confirmed business definition
The comparison basis is **stored, verified historical draw results compared against other stored results in the same product data pool**. It is not prediction output and is not an arbitrary forecast-number set.

For each unordered pair of stored draw results within the same product pool, compare the set of main numbers (order/position ignored) and count the intersection:
- **A:** exactly 3 common main numbers.
- **B:** exactly 4 common main numbers.
- **C:** exactly 5 common main numbers.
- **SPECIAL — 6/6:** exactly 6 common main numbers; this separate category exists only for **Mega 6/45** and **Power 6/55**.
- Lotto 5/35 has five main numbers, so an exact 5/5 match remains **C**; it has no 6/6 category.
- The special/bonus field is excluded from these overlap counts. It stays independently stored and must not be silently merged into main-number matching.
- Categories are mutually exclusive: one pair can appear in only one of A, B, C or SPECIAL. Pairs with fewer than three common main numbers do not enter these groups.
- Pair identity must preserve both source draw identities. The same unordered pair must not be counted twice as A–B and B–A.

## Existing implementation gap identified at current code commit
- The current `AbcOverlapGroup`/ `NumberOverlapClassifier` classifies exact 3/4/5 intersections when two main-number lists are supplied.
- `ReadCanonicalPoolHistoryUseCase` currently accepts `referenceMainNumbers`; it does not require that the reference list be loaded from another canonical stored draw. Therefore it does not yet guarantee a complete stored-result-to-stored-result pool scan.
- There is no distinct SPECIAL 6/6 category/query/UI counter in the inspected domain contract. Six matches currently do not enter A/B/C, but are not yet exposed in a separate persisted-history view.
- The next implementation must use verified canonical rows from one exact product pool, compare unordered draw pairs, retain both draw IDs/dates/slots and matching-number set, expose the SPECIAL category only for Mega 6/45 and Power 6/55, and test that Lotto 5/35 5/5 remains C.
- Do not include bonus/special numbers in overlap matching unless the owner separately changes this rule in writing.

## Validation required before UI acceptance
1. Pairwise unit tests for 3, 4, 5 and 6 common main numbers.
2. Prove no A/B/C overlap with SPECIAL and no duplicate reverse pair.
3. Prove comparisons never cross product pools; preserve Lotto DAY_13/NIGHT_21 identities.
4. Prove Mega/Power SPECIAL 6/6 is present, while Lotto has no 6/6 group.
5. Verify only canonical rows whose source verification and evidence integrity pass are counted.
6. Verify counts from the UI equal a reproducible recomputation from canonical history.

**Status:** business rule confirmed; current A/B/C exact classifier exists for a supplied reference list; full pairwise pool scan and separate SPECIAL 6/6 reporting remain TODO. No predictor, model weights, training data or production training state is changed.


---

# FORECAST EVALUATION — NEXT-DRAW SELF-SCORING — 2026-12-05

The complete acceptance contract is [LOTOSI_FORECAST_EVALUATION_CONTRACT_2026-12-05.md](LOTOSI_FORECAST_EVALUATION_CONTRACT_2026-12-05.md).

The Forecast section must have its **own independent evaluation path**, separate from historical A/B/C/SPECIAL pool-overlap analytics:
- Freeze an immutable forecast receipt before the next target draw, bound to exact product + draw slot + target date, input snapshot/fingerprint, predictor/model version, ranked candidate(s), cutoff and forecast timestamp.
- Only evaluate after the exact next draw passes the current 2-of-3 evidence/canonical-history gate. Pending/conflict/unverified data stays unscored.
- Score every issued candidate against that actual draw: main-number hits and hit rate; keep bonus/special metrics separate; preserve 3D tokens as three-character strings and score prize groups separately.
- Compare performance against a fair uniform/hypergeometric baseline using the same product, target set, ticket budget and time window. For multiple candidates, lock the aggregation/top-N rule before the result is known; no post-draw cherry-picking.
- Save an immutable evaluation receipt and a separate UI: target/result, matched numbers, score, baseline delta, cumulative performance and outstanding evaluations.
- Run rolling-origin/walk-forward backtests and OOS with strict time cutoffs and no future leakage.
- “Self-score” means deterministic evaluation only. It does not retrain, tune weights or change the production predictor.

**Status:** contract/documentation added; production forecast engine, Forecast Receipt, evaluator, evaluation receipt, baseline comparator, rolling OOS and UI are not implemented. Training/checkpoint-resume/Promotion remain DISABLED.


---

# CLOSED-LOOP FORECAST LEARNING — 2026-12-05

The user requires LOTOSI to diagnose forecast hits/misses after each verified target result, learn from accumulated evidence and retain the best qualified method for the next cycle. Detailed contract: [LOTOSI_FORECAST_FEEDBACK_LEARNING_AND_CHAMPION_SELECTION_2026-12-05.md](LOTOSI_FORECAST_FEEDBACK_LEARNING_AND_CHAMPION_SELECTION_2026-12-05.md).

Required flow:
- Freeze each forecast before its target draw; verify exact next-draw actual result via existing 2-of-3 canonical gate.
- Score every locked candidate; retain matched numbers, false positives, missed actuals, rank, hit rate and baseline delta in immutable receipts.
- Produce a per-draw diagnosis and multi-draw aggregation for frequency, density, heavy/light, gap/recency and other semantically versioned pre-draw features. Diagnostics must not claim causal explanations from a single result.
- Compare Champion and Challenger methods on the same rolling-origin targets and fixed ticket budgets; use exact per-product probability baselines, untouched OOS, confidence/uncertainty and multiple-testing control.
- Store one Champion per independent product/slot track, including code/model/version, features, parameters/weights, input snapshot/fingerprint, validation evidence, approval and rollback pointer. Use that Champion for subsequent forecasts until a Challenger passes all predeclared gates.
- If no method passes, report BASELINE ONLY / NO QUALIFIED CHAMPION. Never promote based on one high-scoring draw or choose a candidate post hoc.
- A/B/C/SPECIAL history overlap remains a separate historical analytics subsystem.

**Implementation status:** fully specified in the new contract, not yet implemented. Production predictor, semantic feature builder, forecast receipt/evaluator, training runtime and Champion registry are still not complete. AI Training, checkpoint resume activation and Promotion remain DISABLED.


---

# WHOLE-PROJECT ARCHITECTURE ADOPTION — 2026-12-05

The user has approved the L0 Governance + L1–L8 workflow architecture as the design roadmap for the entire LOTOSI project.

**Authoritative architecture:** [docs/architecture/LOTOSI_DATA_AI_ARCHITECTURE.md](../docs/architecture/LOTOSI_DATA_AI_ARCHITECTURE.md).

This approval supersedes any earlier roadmap wording that conflicts with the new eight-layer workflow. The distinction is important:
- The existing technical topology remains one Global Supervisor plus exactly four peer functional domains. Its topology test remains valid.
- L0–L8 are logical workflow responsibilities across those four domains, not eight Gradle modules, eight managers or a replacement hierarchy.
- The five-product / six-session catalogue, three primary sources, 2-of-3 quorum, Android API 30+ and one-main-branch rule remain unchanged.
- The eight workflow layers are: L1 Source Ingestion & Verification; L2 Canonical Data & Snapshots; L3 Semantic Feature Engineering; L4 Prediction Engines; L5 Ensemble, Ranking & Selection; L6 Forecast Freeze & Publication; L7 Evaluation & Diagnostic Feedback; L8 Controlled Learning & Model Lifecycle. L0 Governance controls every layer.
- Current connected foundations must be preserved. Semantic Feature Builder, production predictor/selection, Forecast Receipt, full evaluator/OOS and Model Registry remain gaps; neural executor remains a disabled stub.
- AI Training, checkpoint resume activation and Production Promotion remain DISABLED. Architecture adoption does not authorize changing predictor algorithms, weights, historical data or production behavior.

**Next sequential item: P0.1 — source-to-architecture mapping audit.** Map current entry points, repositories, UseCases, coordinators, ViewModels, tests and side effects to L0–L8 and the four peer domains. Reconcile the existing MainActivity responsibility map and symbol dependency ledger. Produce a verified gap matrix before any source refactor. This first task is audit/documentation only; do not create a branch or parallel baseline.


---

# P0.1 SOURCE-TO-ARCHITECTURE AUDIT — 2026-12-05

- Audited current canonical `main` at `7e9edab2c96bdaaab7f42a1db0e19597006548f5`; inventory is 165 tree entries / 128 blobs; 45 production Kotlin, 32 unit-test Kotlin and 4 Android instrumentation Kotlin files.
- Current canonical `MainActivity.kt` is 304 lines / 12,443 blob bytes and has seven function declarations. It is a dashboard/archive presentation host using `DashboardViewModel`; it is not the legacy 10,646-line file described in the three older MainActivity archive handoffs.
- The older `MAINACTIVITY_RESPONSIBILITY_MAP`, `MAINACTIVITY_STATE_FIELD_AUDIT` and `MAINACTIVITY_SYMBOL_DEPENDENCY_LEDGER` documents describe `LOTOSI_MAIN_UPLOAD_PACKAGE_2026-12-03.zip`, not current `main`. Their counts are reference-only and are not a safe current refactor list.
- The current `DashboardViewModel` is the primary P1 extraction candidate: it owns `refreshArchive`, the sequential six-session incremental update loop and `planNextSyncDate`; it directly depends on concrete repositories/coordinators and launches the workflow in `viewModelScope`.
- The dashboard instrumentation test verifies product/session rows and the single global update button but deliberately does not press the button. No `DashboardViewModelTest` was found; downstream discovery, manual refresh, persistence and policy tests exist, but the complete six-session orchestration/cooldown/cancellation matrix is not covered.
- L1/L2 foundations and L8 receipt/checkpoint/admission infrastructure exist. L3 semantic Feature Builder is partial; L4 production predictor, L5 ranking/selection, L6 Forecast Receipt, L7 complete evaluator/OOS and L8 production trainer/Model Registry are missing or not connected.
- Current app source was not changed. P0.1 static source mapping is complete for the first pass; full inter-file call graph and parity proof remain required before refactor.
- **Next:** add characterization tests, then P1.1 archive read UseCase → P1.2 sync-date planning UseCase → P1.3 app-scoped six-session orchestration → P1.4 thin ViewModel → P1.5 Deep Navy/Sapphire UI shell. Preserve existing behavior and gates. No branch; main only.
- Source Guard for the architecture adoption commit `7e9edab2c96bdaaab7f42a1db0e19597006548f5` passed as run [#47480424309](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47480424309). This is a documentation-only Source Guard result, not a new Android app build/test result.

