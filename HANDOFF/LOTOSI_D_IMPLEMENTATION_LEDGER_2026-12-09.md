# LOTOSI — D Implementation Ledger / Non-Overlap Control

**Ngày kiểm kê:** 2026-12-09 (Asia/Ho_Chi_Minh)  
**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Baseline nguồn:** `main` @ `6be89fca709b92a2d2d5d9a9f5aba0b2dc14ec0d`  
**Nhánh thử nghiệm duy nhất:** `work/d-ai-learning`  
**Phạm vi:** hoàn thiện D cho cả 5 trò chơi; không thay đổi predictor/weights hiện hành, source roster/quorum, lịch quay, canonical schema hoặc tạo nguồn dữ liệu song song.

## 1. Quy tắc triển khai để không chồng lấn

1. Chỉ dùng một nhánh thử nghiệm D: `work/d-ai-learning`. Không tạo nhánh con theo D1/D2/... .
2. Tất cả thay đổi D đi theo thứ tự trong sổ này. Mỗi bước phải cập nhật trạng thái tại đây; không tạo một task/worker/repository khác nếu nhiệm vụ tương đương đã có.
3. Một loại sự kiện có một nguồn ghi có thẩm quyền. Các màn hình, báo cáo và P9 chỉ đọc hoặc chiếu dữ liệu từ nguồn đó.
4. Không tạo Forecast Evaluation journal thứ hai, Feedback journal thứ hai, Training Receipt journal thứ hai hoặc Neural Checkpoint repository thứ hai.
5. Không gọi một bản ghi dự báo là “huấn luyện”. Forecast Receipt, Evaluation Receipt, Dataset Snapshot, Feature Artifact, Neural Checkpoint và Training Receipt có ý nghĩa tách biệt.
6. Không tự tạo forecast theo timer. Forecast chỉ được tạo sau hành động **YÊU CẦU DỰ BÁO** của người dùng; xử lý sau kết quả hợp lệ mới được tự động.
7. Không bật Training/Resume/Promotion bằng stub, fixture hoặc báo cáo kiểm thử. Khi thiếu kiến trúc, công thức Feature hoặc phê duyệt, phải fail-closed.
8. Không merge vào `main` khi chưa có CI trên đúng HEAD nhánh thử nghiệm, không kiểm tra diff và không có nghiệm thu D tương ứng.

## 2. Dữ liệu và tác vụ hiện có — bản đồ dùng lại

| Ý nghĩa dữ liệu/tác vụ | Thành phần duy nhất hiện có | Quy tắc D |
|---|---|---|
| Kết quả thật + provenance | SQLite `lotosi-canonical-history.db`, `SqliteCanonicalDrawHistoryRepository` | Không tạo canonical history thứ hai |
| Bằng chứng nguồn | `immutable-source-evidence`, `FileImmutableEvidenceRepository` | Giữ raw evidence và SHA-256 |
| Điều kiện TRUE/Admission | `EvaluateStoredTrainingAdmissionUseCase` | Dùng một instance app-scoped; không nhân đôi policy |
| Lịch sử đồng bộ | `drawSyncCheckpoints` (SharedPreferences) | Không trộn với model checkpoint |
| Đồng bộ kết quả nền | `LOTOSIAutomaticDrawSyncWorker` / `LOTOSIAutomaticDrawSyncScheduler` | Dùng lại một periodic work duy nhất; không tạo worker đồng bộ thứ hai |
| Forecast số học | `forecast-receipts` / `FileForecastReceiptRepository` | Receipt bất biến trước kỳ quay |
| Forecast Top-10 G3 | `g3-top10-forecast-receipts` / `FileThreeDigitTopTenForecastRepository` | Giữ payload G3 chuyên biệt; không tạo evaluation journal riêng |
| Evaluation cho numeric và G3 | `forecast-evaluations` / `FileForecastEvaluationRepository` | Một journal đánh giá chung; G3 dùng typed diagnostics |
| Candidate bank G3 | `g3-candidate-banks` | Manifest ứng viên, không phải feedback outcome |
| Feedback replay | `InspectFeedbackReplayDatasetUseCase` | Projection chỉ đọc; không tạo feedback ledger song song |
| Snapshot | `dataset-snapshots` | Input bất biến theo product/scope/cutoff/fingerprint |
| Feature Catalog | `feature-catalog` | 7 scopes / 18,612 definitions đang DRAFT; chưa tự phê duyệt |
| Feature Artifact | `feature-store` | Một kho Artifact được kiểm tra lineage |
| Neural Checkpoint | `neural-checkpoints` | Kho bytes bất biến hiện tại; chưa đủ typed resume |
| Training Receipt | `training-receipts` | Một journal huấn luyện bất biến |
| P9 | `BuildP9NeuralTrainingAuditReportUseCase` | Read-only; không chạy trainer, không sửa model |
| OOS/Champion–Challenger diagnostics | Các runner/report P6 và G3 hiện hữu | Tái sử dụng; không tạo bộ so sánh thứ hai cùng semantics |

### Chú ý các điểm dễ nhầm

- P6 exact-next-draw Evaluation và G3 typed Evaluation có payload khác nhau nhưng cùng ghi vào `forecast-evaluations`. Không được tách thêm journal theo màn hình hoặc theo model.
- P6 paired comparison và G3 candidate-bank OOS là các phép so sánh theo domain khác nhau; output báo cáo riêng không đồng nghĩa có thêm Evaluation Receipt.
- Các lần kiểm tra history ở Snapshot, Feature Builder và Neural Pipeline là defense-in-depth tại các ranh giới khác nhau; không gộp/xóa khi chưa chứng minh cùng ranh giới bảo vệ.
- Worker nền 15 phút đã được đăng ký trong `LOTOSIApplication.onCreate()`. Worker hiện đồng bộ kết quả và gọi Evaluation; nó **không** huấn luyện Neural.
- `DashboardViewModel.refreshArchive()` cũng kích hoạt P6 matured-evaluation để phục vụ phản hồi ngay sau thao tác refresh. Đây là cùng use case/journal và idempotent, không phải journal thứ hai. D6 sẽ rà soát single-flight để tránh chạy đồng thời hai lần mà không làm mất cập nhật tức thời.
- P9 Audit đọc receipt/checkpoint; nó không phải Training Run và không phải bằng chứng model đã học.

## 3. Bốn tầng chức năng và trạng thái gốc

| Tầng | Vai trò | Trạng thái tại baseline |
|---|---|---|
| L1 — Data Foundation | 2/3 source admission, immutable evidence, SQLite canonical history, draw-sync | Có nền tảng; dữ liệu private trên thiết bị chưa được kiểm kê thực tế từ GitHub |
| L2 — Dataset & Feature Engineering | 365-day schedule coverage, Snapshot, 7 Feature Catalog scopes, deterministic calculators, Feature Artifact | Framework có; standard catalogs vẫn DRAFT nên production build bị khóa |
| L3 — Forecast & Feedback | Manual forecast, freeze, verified exact-target evaluation, baseline, feedback projection, rolling OOS | Một phần hoạt động; G3 có explanation/ablation; generic feedback chưa nối sang trainer |
| L4 — Neural Lifecycle | Runtime, independent model states, typed checkpoint/resume, challenger training, champion/promotion/rollback | Chưa hoàn thành; production executor hiện là stub `completed=false` |

## 4. Các cổng triển khai D

### D0 — Baseline, inventory, duplicate control
**Trạng thái:** Đang thực hiện trên nhánh thử nghiệm.

- Khóa baseline `6be89fca...`.
- Xác minh các branch/PR đang mở; không sử dụng PR #24 (mốc B) làm nhánh D.
- Tạo sổ này làm một nguồn theo dõi thứ tự và trạng thái D.
- Dọn đúng một điểm trùng: `EvaluateStoredTrainingAdmissionUseCase` được khởi tạo hai lần trong `AppContainer`; chuyển thành một instance dùng chung cho `AdmittedNeuralTrainingPipeline` và `CreateVerifiedPoolRecordUseCase`.
- Không thay đổi policy, điều kiện Admission hoặc tác động ghi dữ liệu.

**Exit:** compile/unit/Android instrumentation/Source Guard PASS trên nhánh thử nghiệm; diff xác nhận chỉ có một instance Admission.

### D1 — Canonical DB và dữ liệu lịch sử
**Trạng thái:** Source structure đã có; kiểm kê live device DB còn thiếu.

- SQLite hiện là version 3, với canonical draws, evidence links và reconciliation audits; kho file AI là các store riêng trong app-private storage.
- Kiểm tra backup/restore, foreign keys, integrity, transaction, idempotence, schema migration và một canonical writer.
- Lấy inventory từ bản backup/export thiết bị để xác nhận số dòng, số dòng theo product/slot, oldest/newest draw, duplicate/gap, evidence coverage và độ phủ rolling 365 ngày.
- Không dùng fixtures hoặc số dòng từ repository để thay dữ liệu thật của thiết bị.

**Exit:** DB integrity và backup/restore tests PASS; live device inventory có provenance, không gap/duplicate chưa xử lý.

### D2 — Feature approval và Snapshot lineage
**Trạng thái:** DRAFT / fail-closed.

- Dùng lại `StandardFeatureModelCatalogRegistry`, 7 catalog scopes, 18,612 definitions và 8 calculators đã có.
- Đối chiếu riêng từng product/model: field semantics, formula/version, unit, source, lookback, cutoff, missing/null policy, bounds và approval identity.
- Không tạo catalog thứ hai, không seed thêm một bản sao; không nâng DRAFT thành APPROVED bằng test fixture.
- Chỉ sau khi định nghĩa được duyệt mới mở production Feature build.

**Exit:** 7 scopes được duyệt đúng thẩm quyền; artifacts được xây dựng từ snapshot hợp lệ, deterministic replay và read-back lineage PASS.

### D3 — Forecast → Evaluation → Feedback
**Trạng thái:** Evaluation đã có; feedback/training handoff chưa đầy đủ.

- Giữ manual forecast và immutable Forecast Receipt hiện hữu.
- Giữ Worker kết quả nền; sau canonical TRUE read-back, dùng exact product + draw + slot + time để đối chiếu.
- Giữ một Evaluation journal. Không tạo feedback journal riêng; mở rộng typed diagnostic/feedback projection từ đúng Forecast + Evaluation + canonical actual.
- Với numeric games: cần thêm feature attribution có thể tái tính từ frozen pre-draw inputs, phân biệt hit/false-positive/missed actual; không kết luận nguyên nhân từ một kỳ.
- Với G3: tái sử dụng typed diagnostics/ablation hiện có.
- Feedback sample target T chỉ được sử dụng cho target sau T (strict-prior).

**Exit:** mỗi forecast target có tối đa một Evaluation theo identity/version; feedback replay deterministic, no-future-leakage và liên kết snapshot/hash đầy đủ.

### D4 — Neural Runtime cho 5 model
**Trạng thái:** Chưa có production trainer; kiến trúc model chưa được đặc tả đầy đủ.

- Model stream: `AI_POWER`, `AI_MEGA`, `AI_LOTTO`, `AI_MAX3D`, `AI_MAX3D_PRO`.
- Một orchestrator/framework có thể dùng chung; model weights, training data, optimizer state, checkpoint và model state tuyệt đối không chia sẻ giữa sản phẩm.
- LOTTO dùng một `ALL_SESSIONS` stream cho DAY_13 + NIGHT_21, nhưng giữ draw identity riêng; MAIN/BONUS là channel điểm riêng.
- MAX 3D và MAX 3D PRO tách hoàn toàn.
- Tạo runtime contract/interface và conformance tests sau khi từng model architecture + input/output + objective/loss + optimizer/state được duyệt.
- Không tự đặt topology/tensor shape/optimizer/hyperparameter; không biến executor stub thành fake trainer.

**Exit:** 5/5 runtime độc lập có train/predict/serialize/restore thật; tests chứng minh không cross-load state.

### D5 — Typed Checkpoint và Resume
**Trạng thái:** storage bytes + digest có; true resume chưa có.

- Giữ legacy opaque checkpoint read-compatible; không diễn giải lại bytes cũ.
- Envelope mới phải có format/version, model/architecture hash, product/scope, feature schema/artifact, weights/buffers, optimizer/scheduler/RNG state cần thiết, epoch/step và lineage.
- Resume phải chỉ định chính xác source checkpoint + prior Training Receipt; cấm chọn “latest” ngầm.
- Check compatibility trước khi gọi decoder; fail-closed khi lệch model/product/schema/version hoặc thiếu state bắt buộc.
- Receipt mới nối parent run/receipt/checkpoint và snapshot trước/sau.

**Exit:** cold-start và resume đều chạy được; monotonic epoch/step; exact checkpoint selection; corruption/version/schema mismatch tests PASS.

### D6 — Automatic post-draw orchestrator
**Trạng thái:** draw-sync + evaluation nền đã có; training queue chưa có.

- Tái sử dụng periodic worker hiện tại cho result acquisition; không tạo worker sync thứ hai.
- Thiết lập single-flight/idempotent orchestration cho exact-target evaluation để Worker và Archive refresh không xử lý cùng target đồng thời.
- Sau Evaluation read-back: tạo feedback projection, chuẩn bị dataset và chỉ queue training khi D2/D4/D5 gates đều được bật hợp lệ.
- Unique training identity: product stream + snapshot fingerprint + model/runtime version.
- Retry/process-death phải resume cùng job identity, không tạo duplicate receipt/checkpoint.
- Không tự sinh Forecast cuối chu kỳ; người dùng vẫn yêu cầu forecast thủ công.

**Exit:** instrumentation chứng minh từ canonical TRUE → Evaluation → Feedback → Training Receipt → Checkpoint read-back khi UI đóng; retry không phát sinh duplicate.

### D7 — Rolling OOS / baseline / paired comparison
**Trạng thái:** numeric rolling OOS, P6 paired diagnostics và G3 stored OOS có một phần; còn descriptive-only.

- Tái sử dụng exact OOS target set, ticket budget và existing evaluation journal.
- Candidate và Champion phải được chấm trên cùng target draw, cutoff, snapshot và actual evidence.
- Giữ holdout chưa dùng cho tuning, multiple-testing, uncertainty và sample-size gates.
- Không xem report descriptive-only là promotion certificate.
- Không dựng thêm OOS runner cùng semantics.

**Exit:** independent reproducible OOS, no leakage, null calibration, paired uncertainty và predeclared thresholds PASS.

### D8 — Model Registry, Champion, Promotion, Rollback
**Trạng thái:** Registry mới là code-defined metadata; chưa có durable model lifecycle.

- Nâng Registry hiện hữu thành runtime/versions state sau khi D4/D5/D7 đủ điều kiện.
- Một Champion độc lập trên mỗi product stream; Challenger luôn SHADOW.
- Lưu code/runtime/model/feature/weights/snapshot/OOS evidence và approval.
- Promotion yêu cầu gate và phê duyệt; giữ Champion trước để rollback.
- Không tự promotion sau một kỳ hoặc chỉ vì score cao nhất trong nhóm yếu.

**Exit:** promotion/rollback được lưu bất biến, truy xuất và kiểm tra lại bằng P9.

### D9 — Full-cycle acceptance
**Trạng thái:** Chưa thực hiện cho toàn bộ Neural lifecycle.

- End-to-end tất cả 5 sản phẩm, test cả DAY_13/NIGHT_21 và MAIN/BONUS theo đúng semantics.
- Test app process death, network retry, duplicate source results, evaluation replay, checkpoint restore, storage full/corruption và backup/restore.
- P9 phải truy vết Draw → Snapshot → Feature → Forecast → Evaluation → Feedback → Training Run → Checkpoint/Resume → Model Version → OOS → Promotion/Rollback.
- CI Android 11+ trên đúng SHA: platform gate, compile, toàn bộ unit tests, Debug APK/signature, SQLite instrumentation API 35, CodeQL và Clean Source Guard.

**Exit:** tất cả gates PASS trên cùng commit; D chỉ đóng sau khi có evidence và acceptance.

## 5. Điều kiện không được vượt qua

- Không có live DB export: không được kết luận dữ liệu 365 ngày trên thiết bị đã đầy đủ.
- Catalog còn DRAFT: không tạo production Feature Artifact.
- Chưa duyệt model architecture: không tạo model topology/hyperparameters.
- Chưa có typed resume: không bật checkpoint resume.
- Chưa đủ untouched OOS: không promotion.
- Không lấy số test/fixtures/CI làm bằng chứng model đã huấn luyện trên dữ liệu thật.

## 6. Change log nhánh D

| Commit/step | Thay đổi | Trạng thái |
|---|---|---|
| D0.1 | Tạo duy nhất nhánh `work/d-ai-learning` từ baseline đã khóa | Đã tạo |
| D0.2 | Thêm sổ kiểm soát D và bản đồ nguồn dữ liệu/tác vụ | Trong commit đầu |
| D0.3 | Dùng chung một instance Training Admission trong AppContainer | Trong commit đầu |
| D0.4 | Không thay đổi predictor/weights/schema/data/schedules/workers | Được giữ nguyên |

**Trạng thái hiện tại:** D chưa hoàn thành. Đây là điểm xuất phát có kiểm soát để triển khai lần lượt trên một nhánh, chạy CI và kiểm tra diff trước khi xem xét nối `main`.


## 7. D3.1 — Numeric post-draw score attribution (branch update)

**Status:** Implemented in source on `work/d-ai-learning`; CI validation pending.

- Reuses the exact persisted Snapshot referenced by the Forecast Receipt.
- Replays only the exact registered SHADOW predictor and selector version for MEGA/POWER or LOTTO.
- Reconstructs per-number rank, model score, heat band/score, historical frequency, recent-20 frequency and gap from the existing scorer/selector. No second feature calculator or prediction formula is introduced.
- Classifies numbers as HIT, FALSE_POSITIVE or MISSED_ACTUAL separately by MAIN and (for LOTTO 5/35) BONUS.
- Verifies reconstructed per-ticket scores against the immutable pre-draw Forecast Receipt before exposing attribution.
- G3 continues using the existing typed per-code diagnostics/ablation already embedded in the shared Evaluation Receipt.
- Attribution is a read-only projection only. It creates no journal, writes no data, changes no weights and is not itself a training command or proof of causal explanation.

**Not covered by D3.1:** unsupported legacy predictor versions remain marked UNSUPPORTED; exact-snapshot absence or score/lineage mismatch is marked REJECTED. Numeric attribution does not consume data into Neural Training until D2/D4 define and approve that training contract.


### D3.1.1 — Correct POWER 6/55 fixture domain after CI step-17 failure

- Source JUnit artifact `16304562514`, run `48344130128`, reports 565 tests / 1 failure. The failure was `DatasetSnapshotCodec.create` rejecting POWER 6/55 because Jackpot 2 equaled one of the six MAIN values; the fixture used a constant `11`.
- Follow-up test correction had already made the value distinct but used the wrong upper bound `1..45`. The product contract is Jackpot 2 in `1..55`, distinct from all six MAIN values.
- Correct both synthetic historical rows and synthetic actual Jackpot 2 generation to select the first value in `1..55` absent from the corresponding six MAIN values.
- Production validator, product rules, predictor, weights, schedules and canonical data are unchanged.
- Re-run the full Android CI, CodeQL and Clean Source Guard on the new exact branch head. The failed run remains historical evidence and must not be relabelled PASS.


## 8. D3.2 — Dashboard explanation of numeric feedback

**Status:** Implemented on the D test branch; validation pending.

- Reuses the existing Archive **Feedback Replay** card. No new screen, navigation or storage.
- Displays up to three most recent eligible numeric target samples, latest first.
- Displays per-channel HIT / FALSE_POSITIVE / MISSED_ACTUAL counts and up to twelve ranked number details per sample.
- Shows original predictor/version, target draw slot/date, model rank/score, historical frequency, recent-20 frequency, gap, and heat band where the existing selector defines one.
- LOTTO MAIN and BONUS remain separate. BONUS does not inherit MAIN heat metrics.
- Shows attribution READY / UNSUPPORTED / REJECTED totals. Unsupported versions are not guessed or silently replayed.
- UI explicitly labels attribution as descriptive model input/score reconstruction, not causal proof and not a training trigger.
- G3 remains on its existing typed per-code diagnostics; this UI change does not add a G3 journal or another evaluator.

**Exit evidence:** reducer test asserts most-recent-first ordering, channel separation and field mapping. Full Android CI must pass on the exact resulting commit.


## 9. D3.3 — G3 typed feedback explanation in the existing Replay card

**Status:** Implemented on the D test branch; validation pending.

- Reads `threeDigitTopTenDiagnostics` from each existing G3 Evaluation Receipt in the read-only `g3Samples` projection.
- Displays MAX 3D and MAX 3D PRO separately, preserving product, draw slot, target date and `SPECIAL_ONLY` / `V32_ALL_PRIZES` scope.
- Shows each frozen method's Top-10, matched codes, false positives and missed-actual ranks.
- Displays pre-draw rank/score, occurrence rates and additive score components from the exact typed diagnostic.
- Shows existing component ablations (baseline hits, ablated hits and delta) with their stored descriptive-only certification label.
- Limits the UI projection to the latest three G3 samples and bounded detail lists; no G3 evaluator, predictor, journal or score is recreated.

**Exit evidence:** UI mapper test checks typed Top-10 outcomes, missed-rank mapping, additive score component and ablation delta. Existing diagnostics codec remains the authoritative integrity gate.
