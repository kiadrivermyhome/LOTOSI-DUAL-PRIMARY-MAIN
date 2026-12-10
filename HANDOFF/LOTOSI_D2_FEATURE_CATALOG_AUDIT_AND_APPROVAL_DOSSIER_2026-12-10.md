# LOTOSI D2 — Feature Catalog Audit & Approval Dossier

**Ngày kiểm toán:** 2026-12-10 (Asia/Ho_Chi_Minh)  
**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Nhánh kiểm toán:** `work/d-ai-learning`  
**Source HEAD được rà soát:** `d46e0d35257997d70b6399963ed5d9242a0c345a`  
**Phạm vi:** D2.1 kiểm toán 8 calculator → D2.2 đối chiếu 7 Catalog → D2.3 snapshot/no-future-leakage → D2.4 hồ sơ phê duyệt.


> **CẬP NHẬT TRẠNG THÁI:** Các finding CAT-01/02/03 và LIN-01/02 trong bản kiểm toán ban đầu bên dưới đã được xử lý ở source và test tại HEAD 954b355bf53f993fb6a2d83d282d7f744bfc74a8. Trạng thái kiểm chứng mới nhất và các giới hạn còn mở được ghi tại **Mục 7 — D2 remediation verification** cuối tài liệu. Mục 7 được ưu tiên khi đọc trạng thái hiện tại.

## 0. Kết luận điều hành

**D2 source audit: HOÀN TẤT Ở MỨC RÀ SOÁT MÃ NGUỒN.**  
**D2 semantic approval: CHƯA ĐƯỢC PHÊ DUYỆT.**  
**7 Catalog: VẪN DRAFT.**  
**Production Feature Build / Neural Training: GIỮ KHÓA.**

Rà soát xác nhận code hiện có 8 calculator identity, 7 catalog scope và 18.612 feature definitions. Các công thức cốt lõi được triển khai nhất quán với mô tả ở mức code review; test parity đã có cho các ví dụ đại diện. Tuy nhiên, chưa đủ cơ sở để phê duyệt production vì phát hiện các khoảng trống kiểm soát cần giải quyết:

1. Hai formula ID của nhóm 3 chữ số mang tên `all-prize` nhưng đang được dùng cho cả phạm vi `SPECIAL_ONLY`.
2. Validator không khóa cứng quan hệ giữa metric trong `fieldId`, `formulaId` và implementation calculator; một metadata mapping sai vẫn có thể qua kiểm tra hình thức.
3. Feature Artifact / FeatureDataset không lưu định danh Catalog cụ thể đã sinh ra các giá trị.
4. Lineage sau khi lưu chỉ giữ hợp của các draw nguồn ở cấp sample, chưa giữ lineage riêng cho từng field/lookback.
5. Approval codec kiểm tra đủ trường tham chiếu/người duyệt/thời điểm, nhưng không tự xác minh người duyệt có thẩm quyền. Việc phê duyệt phải có quy trình quản trị được xác thực độc lập.

Các phát hiện trên không có nghĩa phép tính hiện tại đã sai trên dữ liệu production; chúng là các khoảng trống về định danh ngữ nghĩa, khả năng kiểm chứng và kiểm soát phê duyệt. Không thay đổi code, formula, weight, schema, dữ liệu, pipeline hoặc trạng thái DRAFT trong đợt kiểm toán này.

## 1. D2.1 — Kiểm toán 8 calculator

### 1.1 Bản đồ calculator

Tất cả calculator hiện dùng `formulaVersion = 1.0.0`.

| # | Formula ID | Công thức được triển khai | Phạm vi |
|---:|---|---|---|
| 1 | `lotosi.number.frequency.count` | Đếm số lần candidate xuất hiện trong đúng channel và lookback | MAIN / SPECIAL / BONUS |
| 2 | `lotosi.number.density.adjacent-count` | Đếm số lần candidate−1 và candidate+1 xuất hiện; chặn biên miền số | MAIN / SPECIAL / BONUS |
| 3 | `lotosi.number.heavy-light.binomial-zscore` | `(observedCount − Np) / sqrt(Np(1−p))` | MAIN / SPECIAL / BONUS |
| 4 | `lotosi.number.gap.draw-count` | Khoảng cách theo số kỳ từ lần xuất hiện gần nhất; chưa xuất hiện = N+1 | MAIN / SPECIAL / BONUS |
| 5 | `lotosi.threed.frequency.all-prize-token-count` | Đếm lần xuất hiện đúng token 3 chữ số trong scope đầu vào | ALL_PRIZES / SPECIAL_ONLY |
| 6 | `lotosi.threed.density.adjacent-token-count` | Đếm lần xuất hiện token−1 và token+1; miền 000..999 | ALL_PRIZES / SPECIAL_ONLY |
| 7 | `lotosi.threed.heavy-light.uniform-mean-delta` | `observedCount − totalTokensInScope/1000` | ALL_PRIZES / SPECIAL_ONLY |
| 8 | `lotosi.threed.gap.all-prize-draw-count` | Khoảng cách theo số draw có token; chưa xuất hiện = N+1 | ALL_PRIZES / SPECIAL_ONLY |

### 1.2 Đánh giá công thức

**Nhóm số học**

- Frequency sử dụng đúng candidate và channel đã chọn.
- Density cộng số lần xuất hiện của hai số kề, không tính chính candidate; ở số biên chỉ dùng neighbor tồn tại trong miền.
- Heavy/Light dùng xác suất biên theo mỗi draw: MAIN dùng `k/M`; SPECIAL của POWER và BONUS của LOTTO dùng `1/channelMax`. Công thức là độ lệch chuẩn hóa theo mô hình Bernoulli qua các draw; phải được hiểu là feature thống kê mô tả dưới giả định draw độc lập, không phải bằng chứng dự báo.
- Gap = 1 khi candidate xuất hiện ở draw ngay trước target; nếu lần xuất hiện gần nhất cách xa hơn thì tăng theo số draw; không xuất hiện trong cửa sổ được biểu diễn bằng `windowDrawCount + 1`.

**Nhóm 3 chữ số**

- Frequency và Density đếm theo token nguyên vẹn; chuỗi mã giữ định dạng 3 ký tự, bao gồm `000`, `007`.
- ALL_PRIZES dùng các token thuộc các prize group trong scope; SPECIAL_ONLY chỉ dùng prize group SPECIAL.
- Heavy/Light ở đây là độ lệch so với trung bình đồng đều `totalTokensInScope / 1000`, không phải z-score và không phải kiểm định ý nghĩa thống kê.
- Gap được tính theo số draw trong scope đã chọn; không xuất hiện dùng `N+1`.

**Kết quả code review:** công thức triển khai hiện tại phù hợp với các diễn giải nêu trên trong những trường hợp test đã bao phủ. Chưa xem đây là phê duyệt thống kê cuối cùng cho mọi lookback, product và boundary case.

### 1.3 Bằng chứng test hiện có

- `StandardFeatureModelCatalogRegistryTest`: xác nhận đúng 7 catalog, 18.612 definitions, 8 formula identity khác nhau; mỗi Catalog còn DRAFT.
- `StandardFeatureCalculatorParityTest`: có đối chiếu giá trị tính tay cho Mega MAIN, Power SPECIAL, Lotto MAIN/BONUS và MAX 3D ALL_PRIZES/SPECIAL_ONLY.
- `FeatureSemanticCatalogTest`: kiểm tra metadata, schema binding, canonical encoding, approval evidence và DRAFT không qua `isApprovedForBuild`.
- `DeterministicFeatureDatasetBuilderTest`: kiểm tra calculator được cấp đúng cửa sổ trước target, replay deterministic, null/range/non-finite handling và Lotto ALL_SESSIONS.

**Các test bổ sung cần có trước khi phê duyệt:** parity trên MAX 3D PRO; boundary candidate 1/55/45/35/12 và 000/999; kiểm tra gap ở nhiều vị trí; các cửa sổ 6M/9M và LOTTO 30D/60D/90D; lower-bound tháng lịch; đối chiếu từng formula-version ở toàn bộ bảy scope.

## 2. D2.2 — Đối chiếu 7 Catalog với 8 calculator

### 2.1 Ma trận Catalog

| Catalog | Field structure | Lookback hiện khai báo | Formula family | Số field |
|---|---|---|---|---:|
| MEGA_6_45 / NUMBER_CHANNELS | MAIN 01..45 | 3M, 6M, 9M | 4 number calculators | 540 |
| POWER_6_55 / NUMBER_CHANNELS | MAIN 01..55 + SPECIAL 01..55 | 3M, 6M, 9M | 4 number calculators | 1.320 |
| LOTTO_5_35 / NUMBER_CHANNELS | MAIN 01..35 + BONUS 01..12 | 15D, 30D, 60D, 90D | 4 number calculators | 752 |
| MAX_3D / ALL_PRIZES | CODE.000..999 | All available prior history | 4 three-digit calculators | 4.000 |
| MAX_3D / SPECIAL_ONLY | CODE.000..999 | All available prior history | 4 three-digit calculators | 4.000 |
| MAX_3D_PRO / ALL_PRIZES | CODE.000..999 | All available prior history | 4 three-digit calculators | 4.000 |
| MAX_3D_PRO / SPECIAL_ONLY | CODE.000..999 | All available prior history | 4 three-digit calculators | 4.000 |
| **Tổng** | **7 scope** |  | **8 calculator identities** | **18.612** |

Công thức sinh số lượng:
- MEGA: 45 candidate × 3 windows × 4 metrics = 540.
- POWER: (55 MAIN + 55 SPECIAL) × 3 windows × 4 metrics = 1.320.
- LOTTO: (35 MAIN + 12 BONUS) × 4 windows × 4 metrics = 752.
- Mỗi scope G3: 1.000 token × 4 metrics = 4.000.

### 2.2 Đối chiếu route và semantics

- POWER: MAIN và SPECIAL được tính thành hai channel riêng. Special có xác suất biên 1/55 theo công thức hiện hành.
- MEGA: chỉ có MAIN; không tạo SPECIAL channel.
- LOTTO: một scope `ALL_SESSIONS`; DAY_13 và NIGHT_21 giữ draw identity riêng trong chronology; MAIN và BONUS không trộn.
- MAX 3D / MAX 3D PRO: mỗi sản phẩm có pool/model riêng; ALL_PRIZES và SPECIAL_ONLY là hai Catalog khác nhau. Chuỗi token được zero-pad 3 ký tự.
- Mỗi field trong schema có một definition tương ứng cùng thứ tự; calculator được tra theo cặp `formulaId + formulaVersion`.

### 2.3 Phát hiện cần xử lý

**CAT-01 — Formula ID lệch tên so với scope:** `lotosi.threed.frequency.all-prize-token-count` và `lotosi.threed.gap.all-prize-draw-count` đang được tái sử dụng trong SPECIAL_ONLY. Implementation lấy token theo context scope nên kết quả SPECIAL_ONLY không đọc prize groups khác; tuy nhiên tên formula ID vẫn khẳng định all-prize. Cần đổi sang tên trung tính theo scope hoặc tách ID riêng cho ALL_PRIZES/SPECIAL_ONLY, có versioning và parity test tương ứng. Không tự sửa trong bước audit.

**CAT-02 — Thiếu ràng buộc metric ↔ formula:** `FeatureSemanticCatalogCodec` kiểm tra cấu trúc `fieldId`, format của `formulaId`/`formulaVersion` và metadata; `DeterministicFeatureDatasetBuilder` kiểm tra có calculator cho đúng cặp ID/version. Nhưng chưa có crosswalk bắt buộc rằng suffix `.FREQUENCY` chỉ được ghép với calculator Frequency, `.DENSITY` với Density, v.v.; cũng chưa so sánh `formulaExpression` với đặc tả đã đăng ký. Một Catalog khai báo metric suffix và formula ID không tương thích có thể qua kiểm tra hình thức nếu vẫn đủ calculator tương ứng. Cần thêm registry/crosswalk kiểm tra fail-closed và negative test.

**CAT-03 — Phủ test chưa đồng đều:** MAX 3D PRO có test cấu trúc/pool/schema độc lập, nhưng chưa có parity calculator trực tiếp riêng cho sản phẩm này. Các cửa sổ thời gian lớn và một số biên candidate cũng chưa được test đầy đủ.

## 3. D2.3 — Snapshot, source lineage và chống rò rỉ tương lai

### 3.1 Những kiểm soát đang có trong source

- `CreateDatasetSnapshotUseCase` lấy dữ liệu từ canonical pool history theo đúng product/pool/scope và cutoff; kiểm tra bằng chứng nguồn trước khi ghi snapshot.
- `DatasetSnapshotCodec` kiểm tra product/pool/scope hợp lệ, draw chronology, duplicate identity, payload/provenance integrity, draw không vượt cutoff, snapshot ID và history fingerprint.
- Snapshot yêu cầu draw có trạng thái canonical TRUE và source evidence liên kết hợp lệ; dữ liệu sau cutoff bị từ chối.
- LOTTO dùng duy nhất `ALL_SESSIONS`, giữ DAY_13/NIGHT_21 và có policy 365 ngày với đủ hai session mỗi ngày.
- `DeterministicFeatureDatasetBuilder.selectInputs` chỉ chọn draw có `drawAt < target.drawAt`. CalendarDuration dùng lower bound bao gồm; DrawCount lấy đúng số draw trước target; G3 dùng toàn bộ prior history trong snapshot.
- Mỗi calculator được truyền `FeatureCalculationContext` riêng theo lookback của field, không nhận draw sau target.
- `FeatureDatasetCodec` kiểm tra target và source identity thuộc đúng snapshot; source draws theo chronology; không source nào sau feature cutoff hoặc không strictly-before target; vector có đúng số field và chỉ gồm finite Float64.
- `ReadValidatedFeatureDatasetUseCase` kiểm tra artifact digest, product/pool/slot/cutoff, snapshot ID/history fingerprint, schema ID và nội dung dataset.
- Các test hiện có gồm `inputCutoffMustPrecedeTargetAndIncludeAllListedSourceDraws`, `everyTargetAndSourceIdentityMustExistInTheExactSnapshot`, `calculatorReceivesOnlyItsOwnPreTargetLookbackWindow`, `calendarLookbackUsesExplicitZoneAndInclusiveLowerBound`, `lottoSharedFeatureDatasetPreservesTargetSlotsAndUsesOnlyChronologicalAllSessionsHistory` và snapshot evidence/cutoff tests.

**Đánh giá:** kiểm soát không-rò-rỉ tương lai ở bước tạo snapshot và builder đã được thể hiện rõ trong source và test. Đây là kết luận về implementation/fixtures; không thay thế xác minh live database trên thiết bị (D1 vẫn OPEN).

### 3.2 Khoảng trống lineage cần xử lý

**LIN-01 — Artifact chưa bind Catalog ID:** `FeatureArtifact` giữ snapshot ID, history fingerprint, product/pool/slot, cutoff và schema version. Dataset payload giữ schema ID và values. Nhưng không có `catalogId`/semantic digest trong FeatureDataset, FeatureArtifact hoặc ReadValidatedFeatureDatasetRequest. Vì vậy artifact chưa tự chứng minh nó được sinh bởi chính xác Catalog version/semantic definitions nào. Nếu formula semantics thay đổi mà schema field IDs/schema version không đổi, artifact cũ vẫn có thể thỏa schema gate. Cần gắn catalog ID vào dataset/artifact/read gate và training lineage trước production build.

**LIN-02 — Source lineage chỉ lưu ở cấp sample:** calculator nhận context theo lookback riêng của field, nhưng `FeatureSample.sourceDraws` lưu hợp của các source draws dùng cho toàn bộ sample. Sau khi lưu, không thể đối chiếu độc lập từng field value với đúng tập draw/lookback riêng của field. Cần quyết định lineage tối thiểu theo field hoặc cơ chế tái lập có catalog ID cố định trước khi phê duyệt production.

**LIN-03 — D1 live inventory chưa xác minh:** test fixtures chứng minh kiểm soát snapshot/cutoff/evidence trên dữ liệu thử. Chúng không chứng minh số dòng, provenance, gap/duplicate hoặc rolling 365-day coverage của SQLite thực tế trên thiết bị. D1 phải cung cấp DB inventory/backup export có nguồn gốc; không suy ra live coverage từ CI fixture.

## 4. D2.4 — Hồ sơ phê duyệt chính thức (bản dự thảo)

### 4.1 Điều kiện phê duyệt mỗi Catalog

Hồ sơ phê duyệt phải định danh chính xác:
- Product ID, pool ID, training scope và feature scope.
- Catalog version, schema version, schema ID và Catalog ID/hash.
- Số lượng field definitions, danh sách field IDs có thứ tự và formula ID/version.
- Công thức đã kiểm chứng, đơn vị, source policy, lookback, cutoff, missing-value policy và bounds.
- Kết quả calculator parity, snapshot/lineage replay, future-leakage tests và kiểm tra độc lập.
- Finding liên quan và bằng chứng đã khắc phục.
- Tài liệu/phê duyệt tham chiếu, người có thẩm quyền và thời điểm phê duyệt.

Mỗi definition chỉ được mang trạng thái APPROVED khi được bao phủ bởi hồ sơ duyệt tham chiếu đến đúng immutable Catalog ID. Không ghi tên người duyệt hoặc timestamp giả để làm pass gate.

### 4.2 Bảng ký duyệt theo scope

| Scope | Definitions | Reviewer / authority | Approval reference | Timestamp | Trạng thái |
|---|---:|---|---|---|---|
| MEGA_6_45 / NUMBER_CHANNELS | 540 | Chưa ghi nhận | Chưa có | Chưa có | DRAFT |
| POWER_6_55 / NUMBER_CHANNELS | 1.320 | Chưa ghi nhận | Chưa có | Chưa có | DRAFT |
| LOTTO_5_35 / NUMBER_CHANNELS | 752 | Chưa ghi nhận | Chưa có | Chưa có | DRAFT |
| MAX_3D / ALL_PRIZES | 4.000 | Chưa ghi nhận | Chưa có | Chưa có | DRAFT |
| MAX_3D / SPECIAL_ONLY | 4.000 | Chưa ghi nhận | Chưa có | Chưa có | DRAFT |
| MAX_3D_PRO / ALL_PRIZES | 4.000 | Chưa ghi nhận | Chưa có | Chưa có | DRAFT |
| MAX_3D_PRO / SPECIAL_ONLY | 4.000 | Chưa ghi nhận | Chưa có | Chưa có | DRAFT |

### 4.3 Điều kiện khóa trước khi chuyển APPROVED

- [ ] CAT-01 formula IDs được làm rõ (neutral scope identity hoặc tách scope IDs) và có versioning.
- [ ] CAT-02 có crosswalk metric ↔ formula ID/version ↔ calculator và negative tests.
- [ ] CAT-03 test parity được mở rộng cho MAX 3D PRO, lookback/calendar boundary và candidate edges.
- [ ] LIN-01 Catalog ID/semantic digest được gắn vào FeatureDataset/Artifact/read/training lineage.
- [ ] LIN-02 quyết định và kiểm chứng lineage theo field/lookback.
- [ ] D1 cung cấp live canonical DB inventory/backup export để xác minh dữ liệu thật.
- [ ] Mỗi catalog được review độc lập bởi người có thẩm quyền; approval reference liên kết đúng catalog hash.
- [ ] Toàn bộ test/CI chạy trên exact commit cuối cùng sau khi sửa các finding.

**Quyết định phê duyệt hiện tại:** CHƯA PHÊ DUYỆT. Không đổi bất kỳ definition nào sang APPROVED. Không mở production Feature build, Training, Resume hoặc Promotion.

## 5. CI và phạm vi bằng chứng

PR validation cho source integration HEAD `d46e0d35257997d70b6399963ed5d9242a0c345a` đã kích hoạt các workflow:

| Workflow | Run | Kết quả |
|---|---:|---|
| Android CI | [48431862290](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48431862290) | SUCCESS |
| CodeQL | [48431862284](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48431862284) | SUCCESS |
| Clean Source Guard | [48431862257](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48431862257) | SUCCESS |

Android CI log cho biết unit-test step và build hoàn tất SUCCESS; SQLite instrumentation trên Android Emulator API 35 ghi nhận **28/28 tests, 0 failed, 0 skipped**. Workflow đã checkout synthetic PR merge commit `ea2001a7c01edf7c31444dfcd304a56af4cf3807` (gồm PR head `d46e0d3...`), vì vậy đây là PR merge-check evidence, không phải tuyên bố test trên riêng SHA gốc `d46e0d3...`. Các workflow này chứng minh build/test gate của source tree tại thời điểm đó; chúng không phải phê duyệt Catalog và không xác minh dữ liệu live trên thiết bị.

## 6. Change boundary

Đợt D2 audit này chỉ bổ sung hồ sơ kiểm toán. Không thay đổi:
- 8 calculator implementations, formula outputs hoặc version hiện hành;
- 7 Catalog definitions hoặc approval statuses;
- feature schema, dataset/artifact format, snapshot/source data;
- predictor, weights, algorithm, training data hoặc production pipeline;
- D3.1/D3.2/D3.3;
- Training / Resume / Promotion flags.

**Trạng thái cuối:** D2 audit report và approval dossier draft đã hình thành; D2 remains OPEN / ACTIVE cho tới khi các finding được xử lý, live D1 evidence được đối chiếu và phê duyệt chính thức được ghi nhận.


## 7. D2 remediation verification — exact source HEAD 954b355 (2026-12-10)

**Integration branch:** work/d-ai-learning  
**Validated source HEAD:** 954b355bf53f993fb6a2d83d282d7f744bfc74a8  
**PR:** #25 — Draft, open, not merged  
**Canonical main:** unchanged at 6be89fca709b92a2d2d5d9a9f5aba0b2dc14ec0d.

### 7.1 Finding resolution

| Finding | Status | Remediation |
|---|---|---|
| CAT-01 | RESOLVED | Three-digit Frequency/Gap formula IDs changed to scope-neutral identities: lotosi.threed.frequency.token-count and lotosi.threed.gap.draw-count. Calculator math, output and formula version remain unchanged. |
| CAT-02 | RESOLVED | Standard Catalog validator enforces fail-closed mapping of schema/catalog, ordered fields and operational semantic definitions (field/formula/version/expression/source/lookback/cutoff/unit/range). Builder invokes validator; negative crosswalk tests added. |
| CAT-03 | RESOLVED AT SOURCE/CI | Direct MAX 3D PRO parity for ALL_PRIZES and SPECIAL_ONLY; numeric/token boundary, gap-position, 6M/9M, and LOTTO 30D/60D/90D boundary tests added. |
| LIN-01 | RESOLVED | Catalog ID is bound through FeatureDataset v2, FeatureArtifact v2, read validation, training command/admission, TrainingReceipt and P9. v1 dataset/artifact decoding and legacy receipt reads remain supported. |
| LIN-02 | RESOLVED | FeatureFieldSourceLineage records source draws grouped by fields sharing the same lookback; codec validates field coverage, ordering, chronology, snapshot/scope/cutoff/pre-target rules and consistency with the sample union. No additional repository or journal created. |
| LIN-03 / D1 | OPEN | Actual device SQLite inventory/backup and live rolling 365-day coverage are not certified by CI fixtures. Raw DB/backup evidence is still required. |

### 7.2 Exact-head CI evidence

All workflow results below are tied to source HEAD 954b355bf53f993fb6a2d83d282d7f744bfc74a8:

- Android CI run 48444680081: SUCCESS.
- CodeQL run 48444680024: SUCCESS.
- Clean Source Guard run 48444680006: SUCCESS.
- Source Policy check 148805111362: SUCCESS.
- Android unit tests: 576 tests, 0 failures, 0 errors, 0 skipped.
- Android Emulator API 35 instrumentation: 28 tests, 0 failures, 0 errors, 0 skipped.
- Android 11+ platform gate, Kotlin compilation, Debug APK build/signature verification: SUCCESS.
- PR-only hardened Release build, signature/checksum/key-separation verification: SUCCESS.
- CI artifact LOTOSI-Android-CI-Results, artifact ID 16354019200, SHA-256 52aa34813c46aee543e1bae7259a9a495f74058789d88eb31374ee7aab2b0c3d.

Production Release publishing/build/signing was SKIPPED by the PR workflow. No production release was published. CI proves source/build/test gates only; it does not verify actual SQLite records on a user's device.

### 7.3 Approval and production gates

The seven Catalog scopes and all 18,612 definitions remain DRAFT. Do not assign APPROVED, reviewer identity, approval reference or timestamp without an authorized independent review of the exact immutable Catalog ID.

D1 remains OPEN until a real canonical SQLite backup/export and inventory are provided and checked for per-product/session counts, oldest/newest dates, provenance, duplicates, gaps and scheduled-draw coverage.

Production Feature Build, Training, Resume and Promotion remain DISABLED. Do not treat the successful emulator run as live-history certification or semantic Catalog approval.

**Disposition:** D2 implementation remediation CAT-01/02/03 + LIN-01/02 is complete at source/CI level. D2 semantic approval and D1 live DB certification remain OPEN. This section supersedes the earlier initial-audit findings where those findings are now marked resolved.
