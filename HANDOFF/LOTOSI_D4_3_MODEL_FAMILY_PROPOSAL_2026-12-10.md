# LOTOSI D4.3 — Đề xuất đặc tả 4 nhóm mô hình cho 5 sản phẩm

**Ngày:** 10/12/2026  
**Nhánh:** `work/d-ai-learning (PR #25 integration branch)`  
**Phạm vi:** Đặc tả đề xuất để triển khai candidate/SHADOW; không phải phê duyệt production.  
**Căn cứ taxonomy:** hình tham chiếu do chủ dự án cung cấp: ARIMA/Thống kê chuỗi; LSTM/Deep Learning; Random Forest/XGBoost; Monte Carlo/Simulation.

## 1. Quyết định thiết kế

LOTOSI sử dụng bốn nhóm phương pháp nêu trên làm khung mô hình:

1. **ARIMA / Statistical Time Series** — mô hình chuỗi thời gian và baseline thống kê.
2. **LSTM / Deep Learning** — mô hình học chuỗi draw bằng sliding window.
3. **Random Forest / XGBoost** — mô hình học máy trên đặc trưng dạng bảng.
4. **Monte Carlo / Simulation** — baseline mô phỏng xác suất, không phải mô hình Neural và không có optimizer/weights.

Bốn nhóm là bốn họ phương pháp. Không mặc định cả bốn phải được triển khai production cho mọi sản phẩm. Mỗi sản phẩm có candidate riêng, state riêng và đánh giá OOS riêng. Không dùng chung weights, fitted state hoặc checkpoint giữa năm model stream.

**Quyết định về phạm vi nguồn cũ:** theo chỉ đạo của chủ dự án, không tiếp tục truy tìm source cũ. Các đề xuất dưới đây là đặc tả LOTOSI mới dựa trên taxonomy đã xác nhận và product contracts hiện có; không tuyên bố đã khôi phục model, weights hoặc cấu hình của dự án cũ.

## 2. Bản đồ 4 nhóm × 5 sản phẩm

| Sản phẩm / stream | ARIMA / thống kê chuỗi | LSTM / Deep Learning | Random Forest / XGBoost | Monte Carlo |
|---|---|---|---|---|
| POWER 6/55 — `AI_POWER` | Chuỗi hit/miss riêng cho từng số MAIN và SPECIAL; giữ khác biệt Jackpot 2 | Sliding window; đầu ra MAIN 55 và SPECIAL 55 tách kênh; không chọn SPECIAL trùng MAIN | Candidate-level classification cho MAIN/SPECIAL với nhãn riêng | Rút 6 số MAIN không trùng từ 55; SPECIAL phải khác toàn bộ MAIN |
| MEGA 6/45 — `AI_MEGA` | Chuỗi hit/miss cho từng số MAIN | Sliding window, một đầu ra MAIN 45 | Candidate-level classification cho MAIN 45 | Rút 6 số khác nhau từ 45 |
| LOTTO 5/35 — `AI_LOTTO` | Chuỗi hit/miss có điều kiện slot; giữ DAY_13/NIGHT_21 | Một timeline ALL_SESSIONS có session identity; đầu ra MAIN 35 và BONUS 12 tách kênh | Candidate-level MAIN/BONUS, có đặc trưng slot; không tự cấm BONUS trùng MAIN | Tuân thủ 5 MAIN từ 35 và 1 BONUS từ 12 theo đúng validator; không áp quy tắc không trùng nếu source contract cho phép |
| MAX 3D — `AI_MAX3D` | Chuỗi hit/miss theo token 000–999 và prize scope | Chuỗi token theo draw; giữ token 3 ký tự và prize-group identity | Candidate-level token/prize-group; không làm mất nhóm giải | Mô phỏng theo số slot/prize-group và ràng buộc payload hiện hành |
| MAX 3D PRO — `AI_MAX3D_PRO` | Tương tự MAX 3D nhưng state riêng | Tương tự MAX 3D nhưng weights/checkpoint riêng | Tương tự MAX 3D nhưng fitted state riêng | Mô phỏng độc lập theo product rules của MAX 3D PRO |

### 2.1 Quy tắc tách model state

- POWER, MEGA, LOTTO, MAX 3D và MAX 3D PRO là năm namespace bất biến.
- MAX 3D và MAX 3D PRO không được đọc checkpoint hoặc fitted model của nhau.
- POWER MAIN/SPECIAL; LOTTO MAIN/BONUS; 3D ALL_PRIZES/SPECIAL_ONLY phải giữ đúng scope/channel trong feature lineage và prediction output.
- LOTTO dùng một timeline `ALL_SESSIONS`, nhưng mỗi draw vẫn giữ slot DAY_13 hoặc NIGHT_21. Không làm phẳng mất giờ quay.
- Mọi mã 3D luôn là String đúng 3 ký tự; giữ `000`, `007` và prize-group identity.
- Không đưa nguồn dữ liệu hoặc product identity bị loại trừ vào LOTOSI.

## 3. Đặc tả đề xuất theo nhóm mô hình

Các cấu hình định lượng dưới đây là **giá trị khởi tạo cho thí nghiệm SHADOW**, không phải hyperparameter đã được phê duyệt. Chúng chỉ được khóa sau train-only validation; OOS cuối cùng phải được giữ nguyên, không dùng để chọn cấu hình.

### 3.1 ARIMA / Statistical Time Series

**Input:** chuỗi hit/miss nhị phân theo candidate/channel, chỉ dùng draw trước target. Chuỗi được đánh chỉ số theo thứ tự draw; không giả định lịch ngày đều nhau. Với LOTTO, giữ slot như biến điều kiện hoặc tách chuỗi phân tích theo slot nhưng vẫn giữ identity trong ALL_SESSIONS.

**Fit proposal:**
- Candidate order grid: (p,q in {0,1,2}), (d in {0,1}).
- Chọn order trong train window bằng AICc; không dùng dữ liệu validation/OOS để chọn order.
- Seasonal ARIMA chỉ được đưa vào khi chứng minh seasonal period phù hợp với lịch draw và cải thiện ổn định qua rolling validation.
- Output mặc định là raw ranking score, không tự diễn giải thành xác suất; không clip/chuẩn hóa thành xác suất nếu chưa có calibration test.

**Target:** hit/miss của candidate ở draw kế tiếp, tách theo channel/prize scope.

**State cần lưu:** model order, differencing, hệ số ước lượng, residual variance/diagnostics, train cutoff, product/channel/scope, feature/data fingerprint, implementation/library version và serialization version.

**Giới hạn:** chuỗi hit/miss xổ số là rời rạc và thưa; ARIMA chỉ là candidate/diagnostic benchmark cho xu hướng chuỗi, không được tuyên bố mô tả được quy luật sinh số hoặc có lợi thế dự báo nếu chưa qua OOS.

### 3.2 LSTM / Deep Learning

**Input contract đề xuất:**
- Sliding window chỉ gồm draw strictly-before target.
- Một training sample được định danh theo product + target draw + candidate + channel/scope.
- Input tensor logic: `[batch, window_length, feature_count]`; `feature_count` được cố định bởi exact approved feature/input schema, không lấy 18.612 làm tensor width.
- Có candidate identity và channel/session context; không trộn model state giữa product streams.
- Chỉ dùng feature có cutoff trước target; không đưa kết quả target hoặc draw tương lai vào bất kỳ timestep nào.

**Window experiments (không phải production defaults):**
- MEGA/POWER: 39, 78, 117 draw tương ứng các cửa sổ 3/6/9 tháng đã được ghi nhận là experimental candidates.
- LOTTO: 30, 60, 120, 180 draw tương ứng 15/30/60/90 ngày với hai session/ngày. Mọi sample phải giữ DAY_13/NIGHT_21.
- MAX 3D/MAX 3D PRO: dùng cửa sổ theo draw-count được chốt bằng rolling train-only validation; không tự coi 3D là cùng tần suất với 6-number games.

**Architecture starting candidate:**
- Một LSTM layer, hidden size 16 hoặc 32; dropout tối đa 0.10.
- Shared sequence encoder chỉ chia sẻ trong cùng một product stream; output head riêng theo channel/scope.
- Đầu ra là candidate score cho từng kênh; decoder phải áp đúng số lượng/chọn số và ràng buộc của product.
- Không dùng một head chung để gộp MAIN, SPECIAL, BONUS hoặc 3D prize scopes.

**Target/loss:**
- Với 6-number và LOTTO: candidate-level binary hit label (y_{c,t}in{0,1}) cho draw kế tiếp, tách MAIN/SPECIAL/BONUS. LSTM dùng Binary Cross-Entropy with logits làm loss candidate-level ban đầu; lựa chọn này không mô hình hóa đầy đủ phụ thuộc giữa các số và phải được đánh giá bằng top-k/OOS cùng calibration.
- POWER SPECIAL được kiểm tra không trùng MAIN ở decoder.
- LOTTO BONUS giữ đúng quy tắc hiện hành; không tự cấm trùng MAIN.
- Với 3D: target phải giữ prize-group identity. Hình thức tensor/label cuối cho prize group phải được chốt theo result payload contract trước khi code; không nén 20 token thành một tập mất thông tin group.

**Optimizer/training proposal:**
- AdamW, learning rate khởi tạo (10^{-3}), weight decay (10^{-4}), batch size 16.
- Tối đa 50 epochs; early stopping patience 8 dựa trên train-only validation.
- Deterministic seed và ghi nhận framework/runtime version.
- Candidate config này chỉ dành cho SHADOW; không thay weights hoặc predictor production.

**Resume state:** weights/buffers, optimizer state, scheduler nếu sử dụng, RNG, epoch, batch/global step, preprocessing/normalization state, architecture/config hash, input schema ID, Catalog ID, snapshot/fingerprint, parent checkpoint ID và parent Training Receipt. Thiếu thành phần bắt buộc thì Resume phải fail-closed.

### 3.3 Random Forest / XGBoost

**Training row:** một candidate + target draw + product/channel/prize scope. Feature columns lấy từ đúng Feature Catalog version đã duyệt, đúng order; nhãn là candidate hit/miss ở draw kế tiếp.

**Model candidates:**
- Random Forest: 300 trees, max depth 6, minimum leaf 5 làm cấu hình khởi đầu.
- XGBoost: objective `binary:logistic`, 300 boosting rounds, max_depth 3, learning_rate 0.03, subsample 0.8, colsample_bytree 0.8, lambda 1; early stopping chỉ dùng train-validation.
- Không chọn estimator dựa trên OOS. Hyperparameter sweep phải được giới hạn và multiple-testing correction ghi nhận.

**Target:** binary hit/miss cho từng candidate/channel/prize group. Với 3D, candidate identity và prize group không được gộp mất.

**Output:** ranking score; chỉ được gọi là calibrated probability sau khi có calibration fit riêng trên tập validation và kiểm định calibration trên OOS.

**State cần lưu:** serialized fitted forest/booster, model class, library/runtime version, exact feature schema/order/digest, target definition, hyperparameters, fit cutoff, training snapshot/fingerprint, calibration state/version và model hash. Đây là fitted estimator state, không phải Neural optimizer checkpoint.

### 3.4 Monte Carlo / Simulation

Monte Carlo là **baseline mô phỏng**, không phải model cần huấn luyện bằng gradient.

**Input:** product rules/constraint chính xác, probability assumptions đã ghi, PRNG algorithm/version, seed, số vòng mô phỏng, code/config version.

**Run proposal:** 100.000 simulations cho một cấu hình baseline; dùng seed cố định để tái lập. Có thể tăng số vòng sau khi đo sai số Monte Carlo và chi phí tính toán.

**Constraints:**
- MEGA: 6 số khác nhau trong miền 1–45.
- POWER: 6 MAIN khác nhau trong miền 1–55; SPECIAL/JACKPOT 2 phải khác toàn bộ MAIN.
- LOTTO: 5 MAIN trong 1–35 và 1 BONUS trong 1–12; áp đúng quy tắc validator, không tự thêm ràng buộc trùng/lặp.
- MAX 3D/MAX 3D PRO: giữ miền token 000–999 và cấu trúc prize-group/slot theo payload; không tự bịa phân phối prize-group.

**Persisted run record:** seed, PRNG, assumptions, iteration count, constraints, summary distribution, uncertainty/Monte Carlo standard error, run time, source snapshot/cutoff và configuration hash. Không ghi Monte Carlo thành Neural Training Receipt, không tạo weights/checkpoint giả.

## 4. Statistical Validation — không phải model family thứ năm

Các kiểm định là lớp đánh giá độc lập áp dụng cho output/baseline, không phải neural architecture:

- Chi-square Goodness-of-Fit: kiểm tra phân phối tần suất quan sát so với phân phối kỳ vọng; điều kiện expected counts phải phù hợp, nếu không phải gộp nhóm hoặc dùng phương pháp phù hợp.
- Runs test hoặc Ljung–Box: đánh giá cấu trúc phụ thuộc/autocorrelation.
- Multiple-testing correction: Holm/Bonferroni/BH theo giả thuyết và family of tests đã xác định.
- Moving Block Bootstrap hoặc Stationary Bootstrap: CI cho chuỗi có phụ thuộc; tối thiểu 10.000 iterations theo yêu cầu validation.
- Diebold–Mariano với Newey–West HAC: so sánh sai số dự báo theo chuỗi thời gian.
- Exact hypergeometric/multivariate baseline và Welford variance/Bessel correction được giữ trong nhánh baseline/statistical audit tương ứng.

Không tuyên bố một mô hình vượt ngẫu nhiên chỉ dựa trên tần suất hit thô hoặc một khoảng OOS ngắn. Báo cáo phải có sample size, expected baseline, confidence interval, effect size, p-value và multiple-testing correction.

## 5. So sánh và nghiệm thu OOS

Mỗi product-stream giữ một rolling-origin evaluation riêng:

1. Train chỉ trên dữ liệu trước target; snapshot/fingerprint và Feature Catalog ID được cố định.
2. Freeze candidate forecast trước draw; actual chỉ được mở sau draw để đánh giá.
3. So sánh bốn model-family candidates với null/random baseline và frequency/delay baseline hiện hành.
4. Lưu predictions, target identity, timestamp, model/config hash và evaluation receipt; không ghi đè production forecast.
5. Dùng cùng target draws và cùng cutoff cho các phương pháp so sánh.
6. Đánh giá top-k hit count, log-loss/Brier khi có probability được calibration, calibration error và uncertainty.
7. Dùng bootstrap theo block cho CI và DM-HAC cho paired forecast errors khi điều kiện áp dụng đáp ứng.
8. Chỉ xem xét promotion khi OOS độc lập, nhiều kỳ, đã hiệu chỉnh multiple testing và được phê duyệt riêng.

## 6. Bản đồ trạng thái 20 tổ hợp

Tất cả tổ hợp dưới đây bắt đầu ở **PROPOSED_SHADOW**; đây là đề xuất để đánh giá, không tuyên bố model đã được implement hoặc huấn luyện.

| Product stream | ARIMA | LSTM | RF/XGBoost | Monte Carlo |
|---|---|---|---|---|
| AI_POWER | PROPOSED_SHADOW | PROPOSED_SHADOW | PROPOSED_SHADOW | BASELINE_PROPOSED |
| AI_MEGA | PROPOSED_SHADOW | PROPOSED_SHADOW | PROPOSED_SHADOW | BASELINE_PROPOSED |
| AI_LOTTO | PROPOSED_SHADOW | PROPOSED_SHADOW | PROPOSED_SHADOW | BASELINE_PROPOSED |
| AI_MAX3D | PROPOSED_SHADOW | PROPOSED_SHADOW | PROPOSED_SHADOW | BASELINE_PROPOSED |
| AI_MAX3D_PRO | PROPOSED_SHADOW | PROPOSED_SHADOW | PROPOSED_SHADOW | BASELINE_PROPOSED |

**Implementation status:** NOT IMPLEMENTED BY THIS DOCUMENT.  
**Training/Resume/Promotion:** DISABLED.  
**D1 live DB evidence:** OPEN.  
**D2 semantic Catalog approval:** OPEN; Catalogs remain DRAFT.  
**D4 model-family proposal:** DOCUMENTED, pending owner/specification review.  
**D5 typed checkpoint/resume:** NOT STARTED.

## 7. Thứ tự triển khai đề xuất

- D4.3-A: hoàn tất product/payload contract mapping và freeze schema/target cho từng stream.
- D4.3-B: tạo test-only contract fixtures để chứng minh tensor/window/target không leakage và không lẫn scope.
- D4.3-C: triển khai ARIMA và RF/XGBoost ở dạng SHADOW sau khi D1/D2 inputs được chấp nhận.
- D4.3-D: triển khai LSTM SHADOW sau khi tensor/target/window được freeze và có baseline thống kê để đối chiếu.
- D4.3-E: Monte Carlo chạy như simulation baseline độc lập, không đi qua Neural trainer.
- D5: typed checkpoint theo từng family; chỉ LSTM cần optimizer/RNG state nếu optimizer được sử dụng. Tree/ARIMA có serialization state riêng. Monte Carlo chỉ lưu run config/state.
- D6/D7/D8/D9 chỉ tiếp tục theo đúng dependency gates; không tự promote.

**Boundary:** tài liệu này không đổi predictor, feature formula, model weights, training data, canonical schema, D3.2, production pipeline hoặc runtime flags. Không cấp quyền production training.


## 8. Current LOTOSI source-contract cross-check

This section grounds the proposal against the current integration source on branch `work/d-ai-learning`, source code baseline `954b355bf53f993fb6a2d83d282d7f744bfc74a8` (the later `e6e3f022` commit only adds handoff documentation).

### 8.1 Product streams, pools and draw scope

| Model ID | Product | Pool ID | Input scope / slots | Source-backed rule |
|---|---|---|---|---|
| `AI_POWER` | POWER_6_55 | POWER_POOL | PRODUCT_HISTORY / EVENING | 6 unique MAIN in 1..55; specialNumber required in 1..55 and must differ from all MAIN values |
| `AI_MEGA` | MEGA_6_45 | MEGA_POOL | PRODUCT_HISTORY / EVENING | Exactly 6 unique MAIN in 1..45; no specialNumber |
| `AI_LOTTO` | LOTTO_5_35 | LOTTO_POOL | ALL_SESSIONS / DAY_13 + NIGHT_21 | Exactly 5 unique MAIN in 1..35 plus independent specialNumber in 1..12; bonus may equal a MAIN |
| `AI_MAX3D` | MAX_3D | THREED_SHARED_POOL | PRODUCT_HISTORY / EVENING | Separate product stream; ThreeDigitDraw prize-group payload |
| `AI_MAX3D_PRO` | MAX_3D_PRO | MAX_3D_PRO_POOL | PRODUCT_HISTORY / EVENING | Separate product stream and pool from MAX_3D |

The current payload validator uses the field name `specialNumber` for both POWER's Jackpot 2 and LOTTO's bonus. Model/feature names may label the LOTTO channel BONUS, but adapters must map it to the exact payload field and retain the product-specific overlap rule.

### 8.2 Exact 3D payload contract and target representation

The current `LotteryResultPayload.ThreeDigitDraw` stores `prizeGroups: Map<String, List<String>>`. The validator requires exactly these four groups and counts:

| Canonical group | Values per draw |
|---|---:|
| SPECIAL | 2 |
| FIRST | 4 |
| SECOND | 6 |
| THIRD | 8 |
| **Total** | **20** |

Every item must match exactly three digits, including leading zeroes. The current validator checks group names/counts/token format, but does not impose uniqueness across the 20 tokens. Do not silently add a uniqueness rule or deduplicate tokens in model preprocessing/simulation.

**Refined learning target proposal:**
- Keep canonical group axis order `SPECIAL, FIRST, SECOND, THIRD`.
- For an ALL_PRIZES model, use a group-aware count target with logical shape `[batch, 4, 1000]`; each cell counts how many times token 000..999 occurs in that prize group for the target draw. This retains prize-group identity and repeated-token multiplicity.
- For SPECIAL_ONLY, use a target count vector with logical shape `[batch, 1000]` for exactly two SPECIAL values; it must not consume FIRST/SECOND/THIRD tokens.
- The existing SHADOW output contract ranks top ten: `SPECIAL_ONLY_TOP_10` and `ALL_PRIZES_POOLED_TOP_10`. The group-aware training target is not permission to change those existing SHADOW outputs. Any model adapter must explicitly map group-aware target scores to the applicable forecast scope and preserve current production/SHADOW boundaries.
- For the current count-based target, use a count-aware or per-slot objective only after permutation/duplicate semantics and gradient behavior are specified and tested. Do not flatten 20 prize values to an unordered binary set that loses duplicate counts.

### 8.3 Existing SHADOW methods are comparators, not new-family implementations

The current `LOTOSIModelRegistry` source already records:
- POWER and MEGA: the source-matched six-number online-logistic SHADOW scorer.
- LOTTO: one ALL_SESSIONS stream with independent MAIN 5/35 and BONUS 1/12 online-logistic SHADOW entries.
- MAX 3D and MAX 3D PRO: separate product/model streams, each with SPECIAL_ONLY methods, an ALL_PRIZES pooled V3.2 method, and a random-control diagnostic baseline.

These are existing comparators/output contracts. They are not evidence that ARIMA, LSTM or Random Forest/XGBoost have been implemented or trained. Monte Carlo random control must remain classified as a baseline and must not be promoted to a predictive model or Neural Training Receipt.

### 8.4 Feature schema and provenance contract

The current FeatureDataset contract binds product, pool, draw slot, ordered schema fields, source snapshot/history fingerprint, cutoff and (when catalog-bound) semantic Catalog ID. It supports grouped per-field lookback source lineage. The current standard semantic registry contains four 3D scopes across MAX 3D and MAX 3D PRO: ALL_PRIZES and SPECIAL_ONLY per product. All Catalogs remain DRAFT until approved.

Consequences for D4:
- A feature tensor must carry the exact schema ID, Catalog ID and ordered field list used to build it; 18,612 is the sum across catalogs, not the width of any one tensor.
- No 3D feature input may merge SPECIAL_ONLY with ALL_PRIZES.
- No LOTTO feature window may lose DAY_13/NIGHT_21 draw identity.
- No model training/build may bypass the DRAFT Catalog gate.

### 8.5 Source provenance for this cross-check

Integration branch: `work/d-ai-learning`. Code source baseline: `954b355bf53f993fb6a2d83d282d7f744bfc74a8`.

- `LotteryProduct.kt` — blob `68c73e58018c8baa580e4bb3c3d7611807861c3f`
- `LotteryDataPool.kt` — blob `7618a4ba91a3398f97090a07ce703feceb4e04f4`
- `LotteryResultPayload.kt` — blob `7ad05c05969e97d37d9bf2a7361f0875fb6efbe5`
- `LOTOSIModelRegistry.kt` — blob `6c2c5ac26d95c985c2d7b2a77d4b0e25bc56e1fe`
- `FeatureDatasetContract.kt` — blob `455e68f0b11fdb7204d050d162a076972a9e30cd`
- `StandardFeatureModelCatalogRegistry.kt` — blob `f257d7acd65761b413be777f7850979ab348930d`
- `LOTOSIModelRegistryTest.kt` — blob `dba4462a22d6da1db81e78b6a9d4820f94e41239`

**Cross-check result:** product/pool/channel and 3D group contracts are now source-grounded. D4.3 remains a proposal; no runtime model is implemented by this document.


## Review status update — 2026-12-11

This four-family proposal remains **PROPOSAL / NOT APPROVED**. The current PR #25 exact-head CI validates implementation and data-contract tests, not the selection or approval of ARIMA, LSTM, Random Forest/XGBoost or Monte Carlo as production runtimes. Per-stream architecture, objectives/loss, hyperparameters, optimizer/state, validation policy and typed serialization still require explicit approval. D1 and D2 remain open; production Training/Resume/Promotion remain disabled.
