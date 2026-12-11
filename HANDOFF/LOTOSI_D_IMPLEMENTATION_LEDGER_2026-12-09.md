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
| L1 — Data Foundation | 2/3 source admission, immutable evidence, SQLite canonical history, draw-sync | Có nền tảng; chủ dự án xác nhận đã thử nghiệm trên thiết bị vật lý; cần inventory DB để xác nhận counts, provenance, gaps và coverage thực tế |
| L2 — Dataset & Feature Engineering | 365-day schedule coverage, Snapshot, 7 Feature Catalog scopes, deterministic calculators, Feature Artifact | Đã mở kiểm định; 7 standard catalog scopes vẫn DRAFT, chưa được tự phê duyệt hoặc mở production build |
| L3 — Forecast & Feedback | Manual forecast, freeze, verified exact-target evaluation, baseline, feedback projection, rolling OOS | Numeric MEGA/POWER/LOTTO attribution và typed G3 feedback explanation đã được nối vào một Feedback Replay projection read-only; CI toàn bộ PASS. Live-device receipt/data coverage chưa được xác nhận |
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
**Trạng thái:** OPEN / ACTIVE — chủ dự án xác nhận đã thử nghiệm trên Android vật lý. Kiểm thử lặp lại dùng Android Emulator API 35 trong CI. Inventory DB/export vẫn là đầu việc cần hoàn tất để chứng minh số dòng, provenance, gap và coverage thực; thiếu inventory không còn là lý do khóa việc triển khai D1.

- SQLite hiện là version 3, với canonical draws, evidence links và reconciliation audits; kho file AI là các store riêng trong app-private storage.
- Kiểm tra backup/restore, foreign keys, integrity, transaction, idempotence, schema migration và một canonical writer.
- Lấy inventory từ bản backup/export thiết bị để xác nhận số dòng, số dòng theo product/slot, oldest/newest draw, duplicate/gap, evidence coverage và độ phủ rolling 365 ngày.
- Không dùng fixtures hoặc số dòng từ repository để thay dữ liệu thật của thiết bị.

**Exit:** DB integrity và backup/restore tests PASS; live device inventory có provenance, không gap/duplicate chưa xử lý.

### D2 — Feature approval và Snapshot lineage
**Trạng thái:** OPEN / ACTIVE — chủ dự án xác nhận đã thử nghiệm trên thiết bị vật lý; tiếp tục rà soát semantics, calculator parity và snapshot lineage bằng Android Emulator API 35. Catalog definitions vẫn DRAFT cho đến khi có phê duyệt hợp lệ; không tự mở production Feature build.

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

**Status:** PASS trên HEAD `75809e41304fcbd918142a105b8dd8421fd2ad23`; exact-snapshot replay và per-ticket score check nằm trong CI đã PASS.

- Reuses the exact persisted Snapshot referenced by the Forecast Receipt.
- Replays only the exact registered SHADOW predictor and selector version for MEGA/POWER or LOTTO.
- Reconstructs per-number rank, model score, heat band/score, historical frequency, recent-20 frequency and gap from the existing scorer/selector. No second feature calculator or prediction formula is introduced.
- Classifies numbers as HIT, FALSE_POSITIVE or MISSED_ACTUAL separately by MAIN and (for LOTTO 5/35) BONUS.
- Verifies reconstructed per-ticket scores against the immutable pre-draw Forecast Receipt before exposing attribution.
- G3 continues using the existing typed per-code diagnostics/ablation already embedded in the shared Evaluation Receipt.
- Attribution is a read-only projection only. It creates no journal, writes no data, changes no weights and is not itself a training command or proof of causal explanation.

**Not covered by D3.1:** unsupported legacy predictor versions remain marked UNSUPPORTED; exact-snapshot absence or score/lineage mismatch is marked REJECTED. Numeric attribution does not consume data into Neural Training until D2/D4 define and approve that training contract.


### D3.1.1 — POWER 6/55 fixture domain correction

- Initial CI exposed a test-only invalid Jackpot 2 fixture; the production validator correctly rejected a Jackpot 2 that duplicated a MAIN number.
- The final fixture chooses Jackpot 2 from `1..55` and excludes all six MAIN values for both historical sample rows and the synthetic actual.
- The corrected source is present at HEAD `75809e41304fcbd918142a105b8dd8421fd2ad23` and the full Android CI on that HEAD passed.
- Production validator, product rules, predictor, weights, schedules and canonical data were not changed.


## 8. D3.2 — Dashboard explanation of numeric feedback

**Status:** PASS trên HEAD `75809e41304fcbd918142a105b8dd8421fd2ad23`; reducer mapping and rendering are covered by the passing unit suite.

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

**Status:** PASS trên HEAD `75809e41304fcbd918142a105b8dd8421fd2ad23`; `g3FeedbackAttributionUiMapperPreservesTopTenOutcomesAndAblation` passed in the full unit suite.

- Reads `threeDigitTopTenDiagnostics` from each existing G3 Evaluation Receipt in the read-only `g3Samples` projection.
- Displays MAX 3D and MAX 3D PRO separately, preserving product, draw slot, target date and `SPECIAL_ONLY` / `V32_ALL_PRIZES` scope.
- Shows each frozen method's Top-10, matched codes, false positives and missed-actual ranks.
- Displays pre-draw rank/score, occurrence rates and additive score components from the exact typed diagnostic.
- Shows existing component ablations (baseline hits, ablated hits and delta) with their stored descriptive-only certification label.
- Limits the UI projection to the latest three G3 samples and bounded detail lists; no G3 evaluator, predictor, journal or score is recreated.

**Exit evidence:** UI mapper test checks typed Top-10 outcomes, missed-rank mapping, additive score component and ablation delta. Existing diagnostics codec remains the authoritative integrity gate.


## 10. D3 integrated verification — exact HEAD evidence

**Verified branch HEAD:** `75809e41304fcbd918142a105b8dd8421fd2ad23`  
**PR:** #25 — open, Draft, not merged.  
**Canonical main:** `6be89fca709b92a2d2d5d9a9f5aba0b2dc14ec0d` (unchanged at verification).

| Gate | Workflow run | Result |
|---|---:|---|
| Android CI | [48351580448](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48351580448) | SUCCESS |
| CodeQL | [48351580433](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48351580433) | SUCCESS |
| Clean Source Guard | [48351580230](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48351580230) | SUCCESS |

**Artifact:** `LOTOSI-Android-CI-Results`, ID `16310011227`, 5,361,693 bytes, SHA-256 `2f74969b119513b8338856cbb8aa09c3ab2355d3ef8f5b83a87342de99906f3a`.

- Unit tests: **566 PASS / 0 failure / 0 error / 0 skipped**, across 86 XML class reports.
- Android instrumentation: **28/28 PASS** on API 35 emulator.
- Kotlin source inventory at this branch: 112 production files, 86 unit-test files, 9 Android instrumentation-test files.
- Debug APK SHA-256: `1a6cbe0be723176042be4327ad70af00448cf39b74fd552a67cb290c69c546d1`.
- PR-only hardened Release APK SHA-256: `c6fdba3d4892d03826e02bbde1f889961dd58a7a46a75c6841412be7930cc534`. This was built with the ephemeral PR signing key. Production release signing/build steps were skipped; this is not production release evidence.

### D3 result

D3.1 numeric attribution, D3.2 numeric Archive display and D3.3 typed G3 explanation are **source + CI validated** on the exact HEAD above. The projection is read-only; the same Forecast/Evaluation journals remain authoritative; no feedback or training journal was added; no predictor, weights or production trainer was enabled.

### Remaining gates before D4

- **D1 live data:** the uploaded 07-12 handoff ZIP contains only the handoff Markdown and PDF, not a SQLite/device backup. Therefore live row counts, canonical source evidence and rolling 365-day coverage remain NOT VERIFIED.
- **D2 Feature approval:** the seven Feature Catalog scopes remain DRAFT; no catalog was self-approved or used to open production Feature builds.
- **D4 Neural Runtime:** BLOCKED. The current `AppContainer` executor still returns `completed=false` with “No production trainer is wired; execution remains disabled.” `LOTOSIModelRegistry` keeps training and promotion disabled. Checkpoints remain opaque byte payloads, not typed model/optimizer/scheduler/RNG state. The handoff instructions prohibit choosing model topology, loss, optimizer or tensor schema without an approved per-model specification.

**Decision:** D3 implementation and CI gates PASS. Do not enable Training/Resume/Promotion and do not start production D4 runtime work until D1/D2 evidence gates and the five independent model specifications are approved. Preserve the single D branch/PR; do not merge to `main` without explicit acceptance.


### D1.0 — Align Archive coverage guidance with the enforced history policy

- Corrected a stale UI note that said LOTTO 5/35 needed 180 days.
- Archive guidance now uses `TrainingHistoryWindowPolicy.MINIMUM_LOTTO_HISTORY_DAYS` and `MINIMUM_HISTORY_DAYS` directly; the policy sets both to **365 days**.
- Existing unit test `lottoRequiresBothSessionsOnEveryDayFor365CalendarDays` asserts the unified ALL_SESSIONS 365-day window and both separate DAY_13/NIGHT_21 sessions.
- No history, schema, schedule, prediction or training behavior changed. This is display-only and the latest HEAD will be validated by CI.


## 11. D1/D2 re-open decision — 2026-12-10

**Owner direction:** D1 and D2 are reopened as OPEN / ACTIVE because the project owner confirms that trial testing has already been performed on a physical Android device. Do not require additional owner-operated physical-device runs as a prerequisite to continue implementation.

**Repeatable automated test environment:** Use Android Emulator API 35 in GitHub Actions for SQLite integration, migration, integrity, backup/restore, feature-catalog and regression checks. The latest pre-update branch head `007817fec20385ac6e5cc4bf5aaaec1ca23d7e7d` completed Android CI run [48428749467](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48428749467); its Android instrumentation log records **28/28 tests completed, 0 failed, 0 skipped**. This run is evidence for that exact pre-update SHA only; the ledger-only commit must receive its own CI before it is treated as validated.

**D1 remaining acceptance evidence:** preserve the reported physical-device trial; obtain/read the actual canonical DB inventory or app backup/export to verify real row counts, product/slot coverage, draw identity, evidence provenance, duplicates, gaps, integrity and the 365-calendar-day policy. Emulator fixtures are regression evidence, not a substitute for live-device history.

**D2 remaining acceptance evidence:** review the existing seven catalogs and eight calculators for field semantics, formula/version, units, inputs, lookback/cutoff, null policy, bounds, product/slot separation, deterministic replay and snapshot/artifact lineage. Keep all catalog definitions DRAFT until explicit approval is recorded; no fixture or test run may self-approve a catalog.

**Change boundary:** this decision changes only this ledger. It does not modify D3.2 or any application source, predictor, weights, algorithm, canonical schema, training data, production pipeline, Training/Resume/Promotion flags, or branch topology. Continue on the existing `work/d-ai-learning` branch; do not create another branch.


## 12. D4 activation — 2026-12-10

**Owner direction:** Continue with D4 on the existing `work/d-ai-learning` branch and existing PR #25. Do not create a D4 branch or a parallel implementation. D1/D2 remain OPEN for their separate verification work; this D4 activation is a bounded architecture/runtime-readiness phase and does not waive their approval gates.

### 12.1 Current source audit — verified at branch HEAD `30f79da53c1e5c6ce954285fa99b15f12232a3a6`

- `LOTOSIModelRegistry` is a code-defined metadata inventory, not a durable model registry, model loader, trainer, candidate selector or Champion record.
- The five isolated stream IDs are `AI_POWER`, `AI_MEGA`, `AI_LOTTO`, `AI_MAX3D` and `AI_MAX3D_PRO`. Their product/pool/model routing is validated against the product catalog.
- LOTTO 5/35 uses one `ALL_SESSIONS` input stream while retaining `DAY_13` and `NIGHT_21` draw identities and separate MAIN/BONUS score channels.
- MAX 3D and MAX 3D PRO are separate product/model streams. No model state may be shared between them or any other stream.
- `NeuralTrainingExecutor.execute(command, featureDataset)` currently accepts a validated feature dataset and returns an opaque execution/checkpoint candidate. It has no explicit resume-state input.
- `AdmittedNeuralTrainingPipeline` validates the exact admission, snapshot, evidence and feature-artifact lineage before calling its executor; checkpoint persistence/read-back precedes the immutable Training Receipt.
- The production `AppContainer` executor intentionally returns `completed=false` with `No production trainer is wired; execution remains disabled.`
- `NeuralCheckpoint` currently protects opaque payload bytes with SHA-256 and binds run/product/snapshot/history fingerprint/model version/epoch/step/time and optional feature artifact/schema. It does not type model tensors/weights, architecture hash, optimizer, scheduler or RNG state.
- `TrainingReceipt` has no typed parent checkpoint/resume lineage. There is no production runtime, typed checkpoint decoder or true resume path.

### 12.2 D4 work status

**D4: OPEN / ACTIVE — architecture contract audit and specification preparation only.**  
**Production trainer/runtime: BLOCKED pending approved model-specific specifications.**  
**Training / Resume / Promotion: DISABLED.**

Work that can proceed without changing algorithms or guessing an architecture:
1. Inventory the existing five model streams, their product/pool/draw-slot identity and the existing prediction/result contracts.
2. Define a review template for each stream covering approved model purpose, input Feature Schema/Artifact, target/output contract, model architecture/version identity, loss/objective, optimizer and state requirements, deterministic/reproducibility requirements, serialization format, device/resource limits and conformance acceptance tests.
3. Map each specification to the already existing feature catalog, dataset snapshot, admission, checkpoint and receipt boundaries. Do not add parallel journals or repositories.
4. Prepare contract/conformance-test requirements for independent per-stream state, invalid product/schema rejection, exact model identity and no cross-load.
5. Keep all runtime execution disconnected until specifications and upstream gates are approved.

### 12.3 Per-stream isolation matrix

| Model stream | Product / scope already present | D4 isolation requirement |
|---|---|---|
| `AI_POWER` | POWER 6/55 / product history | Own model version, weights, optimizer state, checkpoint and receipt lineage |
| `AI_MEGA` | MEGA 6/45 / product history | Own model version, weights, optimizer state, checkpoint and receipt lineage |
| `AI_LOTTO` | LOTTO 5/35 / ALL_SESSIONS; DAY_13 and NIGHT_21 retained; MAIN/BONUS separate | Own model state; preserve session identity and independent MAIN/BONUS channels |
| `AI_MAX3D` | MAX 3D / product history and existing typed G3 scopes | Own model state and typed three-digit representation; preserve leading zero |
| `AI_MAX3D_PRO` | MAX 3D PRO / product history and existing typed G3 scopes | Separate from MAX 3D; own model state and product-specific lineage |

This matrix records existing source identity and isolation requirements only. It does not approve a network topology, tensor shape, loss, optimizer, hyperparameter or production feature schema.

### 12.4 D4 exit gates — not yet passed

- Five model-specific specifications reviewed and approved; no inferred defaults.
- Each runtime passes a common interface conformance suite while keeping weights/optimizer/checkpoint state isolated by product stream.
- Cold-start train/predict/serialize/restore is demonstrated for each approved model.
- Typed checkpoint envelope and exact decoder validate architecture/model/product/feature-schema identity and all required trainable state.
- Resume selects the exact declared source checkpoint and prior Training Receipt; no implicit latest-checkpoint lookup; mismatch/corruption fails closed.
- Training Receipt and P9 audit reconcile run → model/runtime version → input snapshot/feature artifact → checkpoint → optional parent checkpoint/receipt.
- Tests prove no cross-load between POWER, MEGA, LOTTO, MAX 3D and MAX 3D PRO; LOTTO session/channel and G3 zero-padding semantics remain intact.
- Training remains disabled until D1/D2 required evidence/approvals, D4 runtime tests and D5 typed checkpoint/resume gates are all accepted.

### 12.5 Change boundary for this activation

This addendum is a documentation-only D4 activation. It changes no application source, D3.1/D3.2/D3.3 implementation, predictor, formula, scoring weights, training data, canonical schema, production pipeline, UI, worker, feature approval status or runtime enablement. Continue exclusively on `work/d-ai-learning`; keep PR #25 Draft and unmerged until the complete D acceptance evidence is available.

## 13. D2 audit — 8 calculator, 7 Catalog, snapshot và approval dossier (2026-12-10)

**Hồ sơ:** `HANDOFF/LOTOSI_D2_FEATURE_CATALOG_AUDIT_AND_APPROVAL_DOSSIER_2026-12-10.md`  
**Source HEAD được rà soát:** `d46e0d35257997d70b6399963ed5d9242a0c345a`

**D2.1 — 8 calculator:** code review đã lập bản đồ 4 numeric calculators và 4 three-digit calculators. Test parity hiện có kiểm tra ví dụ đại diện cho MEGA MAIN, POWER SPECIAL, LOTTO MAIN/BONUS và MAX 3D ALL_PRIZES/SPECIAL_ONLY. Chưa xem là statistical approval đầy đủ cho mọi product/window/boundary.

**D2.2 — 7 Catalog:** xác nhận 7 scope, 18.612 definitions và 8 formula identity. Cấu trúc product/pool/channel/lookback được đối chiếu. Findings:
- `CAT-01`: hai three-digit formula IDs mang tên all-prize đang dùng chung cho ALL_PRIZES và SPECIAL_ONLY; cần scope-neutral ID hoặc tách ID/version.
- `CAT-02`: thiếu crosswalk fail-closed giữa metric suffix của field, formula ID/version và calculator implementation.
- `CAT-03`: parity coverage còn thiếu MAX 3D PRO trực tiếp, một số lookback/calendar boundaries và candidate edges.

**D2.3 — Snapshot/no-future-leakage:** source xác nhận cutoff, chronology, canonical TRUE/evidence, product/scope, source draw strictly-before target, finite feature values, deterministic replay và read-back lineage gates. Tests tương ứng đã tồn tại. Findings:
- `LIN-01`: FeatureDataset/Artifact chưa lưu catalog ID/semantic digest; artifact không tự chứng minh semantic Catalog cụ thể đã sinh ra values.
- `LIN-02`: FeatureSample lưu union source draws ở cấp sample, chưa lưu per-field lookback lineage.
- `LIN-03`: live SQLite/device inventory vẫn chưa được xác minh; CI fixtures không thay thế D1 export.

**D2.4 — Approval dossier:** bản dự thảo đã ghi đủ 7 Catalog scope/count và các trường cần phê duyệt. Toàn bộ 7 Catalog vẫn DRAFT; reviewer/reference/timestamp chưa có. Không tự đánh dấu APPROVED.

**CI evidence:** PR validation workflows cho merge-check commit `ea2001a7c01edf7c31444dfcd304a56af4cf3807` (gồm PR head `d46e0d35257997d70b6399963ed5d9242a0c345a`) đều SUCCESS: Android CI [48431862290](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48431862290), CodeQL [48431862284](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48431862284), Clean Source Guard [48431862257](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48431862257). API 35 instrumentation: 28/28 PASS. Đây là PR validation evidence, không phải Catalog approval hoặc live DB certification.

**Change boundary:** documentation-only. Không thay đổi calculator, formula, Catalog fields/status, feature schema, snapshot/artifact format, algorithm, weights, training data, production pipeline, D3.1/D3.2/D3.3 hoặc runtime flags.

**Decision:** D2 remains OPEN / ACTIVE. Resolve CAT-01/02/03 and LIN-01/02, obtain D1 live evidence, then perform formal independent approvals. Production Feature Build / Training / Resume / Promotion remain blocked.


## 14. D2 remediation verification — exact source HEAD 954b355 (2026-12-10)

**Integration branch:** work/d-ai-learning  
**Validated source HEAD:** 954b355bf53f993fb6a2d83d282d7f744bfc74a8  
**PR:** #25 — Draft, open, not merged  
**Canonical main:** unchanged at 6be89fca709b92a2d2d5d9a9f5aba0b2dc14ec0d.

### 14.1 D2 remediation status

| Finding | Result | Control |
|---|---|---|
| CAT-01 | RESOLVED | Three-digit Frequency/Gap formula IDs are scope-neutral; calculator mathematics/output unchanged. |
| CAT-02 | RESOLVED | Fail-closed semantic crosswalk validates exact schema/catalog pairing, ordered fields and operational definition semantics; negative tests added. |
| CAT-03 | RESOLVED AT SOURCE/CI | MAX 3D PRO parity, ALL_PRIZES/SPECIAL_ONLY, candidate/token boundaries, gap positions and calendar/LOTTO lookback tests added. |
| LIN-01 | RESOLVED | Catalog ID bound through FeatureDataset/Artifact/read validation/training receipt/P9 with backward-compatible decoding. |
| LIN-02 | RESOLVED | Field/lookback source lineage and codec validation implemented. |
| LIN-03 / D1 | OPEN | Actual device SQLite inventory and live rolling 365-day coverage still require raw backup/export evidence. |

### 14.2 Exact-head CI

- Android CI 48444680081: SUCCESS.
- CodeQL 48444680024: SUCCESS.
- Clean Source Guard 48444680006: SUCCESS.
- Source Policy check 148805111362: SUCCESS.
- Unit tests: 576 passed; 0 failures/errors/skipped.
- Emulator API 35 instrumentation: 28 passed; 0 failures/errors/skipped.
- Android 11+ platform check, Kotlin compile, Debug APK and signature validation: SUCCESS.
- PR-only hardened Release build/signature/checksum/key-separation: SUCCESS.
- Artifact LOTOSI-Android-CI-Results ID 16354019200; SHA-256 52aa34813c46aee543e1bae7259a9a495f74058789d88eb31374ee7aab2b0c3d.
- Production Release publish/build/signing: SKIPPED by PR workflow; no production release.

### 14.3 Remaining gates

- Keep all seven Catalogs DRAFT pending independent authorized semantic review of exact immutable Catalog IDs.
- Obtain actual canonical SQLite backup/export and verify per-product/session counts, date range, provenance, duplicate/gap status and scheduled draw coverage.
- Do not use CI fixtures as a substitute for production history.
- Do not enable production Feature Build, Training, Resume or Promotion from CI PASS alone.
- Do not change prediction algorithms, model weights, training data, D3.2 or canonical production data in this remediation.
- Keep PR #25 Draft and unmerged; main remains unchanged. No additional branch was created.

**Disposition:** D2 code remediation is COMPLETE at source/CI level. D2 semantic approval and D1 live DB certification remain OPEN. This section supersedes the earlier Section 13 remediation-pending wording, which remains as the historical audit record.


## 15. D4.3-D — ARIMA and tabular data adapters (2026-12-10)

**Scope:** in-memory, data-only adapters. No model fitting, runtime selection, persistence or production training.

- ArimaTrainingSeriesBuilder creates a separate chronological hit/miss history for each candidate/channel. The exact target observation is separate from strictly-prior history. LOTTO retains one ALL_SESSIONS stream with each DAY_13/NIGHT_21 identity. Three-digit candidate IDs retain three characters and occurrence counts per prize group.
- TabularTrainingExampleBuilder creates candidate-level rows for Random Forest/XGBoost consumers from the existing ordered candidate-specific fields in the exact registered Feature Catalog. Labels come from the exact target draw in the same snapshot. Product/model/pool, channel, prize scope, target identity, schema/catalog IDs and field lineage are retained.
- POWER MAIN/SPECIAL and LOTTO MAIN/BONUS remain separate. LOTTO BONUS may equal MAIN. MAX 3D and MAX 3D PRO remain distinct model streams. 3D token multiplicity and leading zeroes are preserved.
- The tabular adapter rejects DRAFT Catalogs. Test-only approved Catalog copies do not mutate the seven production Catalog records.
- The adapters do not modify predictor code, weights, feature formulas, canonical history, training data, Forecast/Evaluation/Feedback journals, UI, workers, runtime registry, checkpoint or production pipeline.
- Exact-head CI is required before acceptance. D1 live SQLite/365-day evidence and D2 formal Catalog approval remain OPEN. This work does not satisfy or bypass either gate.
- Monte Carlo remains the next separate simulation-baseline task for all five product streams. It must reuse exact product constraints and must not create Neural Training Receipts.



## 16. Lottery Mathematical Engines — Python equation ports (2026-12-10)

Source inputs: user-provided Python examples for Lotto 5/35, Mega 6/45, Power 6/55, MAX 3D and MAX 3D Pro.

- \`LotteryMathematicalModels.kt\` adds separate deterministic probability, EV, scoring and wheel APIs for all five product streams.
- \`LotteryMathematicalModelsTest.kt\` adds probability normalization, EV, break-even, scoring, permutation, wheel coverage and invalid-input tests.
- Prize values and ticket prices are caller-supplied; sample values in the Python examples are not claimed to be verified current prize schedules.
- MAX 3D's n/1000 term is retained as expected match-count over n prize positions. A separate at-least-one probability assumes independent with-replacement prize positions.
- MAX 3D Pro capped pair wheels report partial coverage; they do not claim complete coverage when maxPairs < M*(M-1).
- Abbreviated Wheel guarantees apply only when all winning main numbers are inside the selected pool. Every required t-subset must be covered; oversized combinatorial requests fail before large allocation.
- Scoring equations are heuristic ranking functions, not calibrated winning probabilities.

Boundary: no production predictor, model weights, feature formulas, canonical history, training data, D3.2, model registry, forecast pipeline, UI, Training/Resume/Promotion flags, checkpoints or receipts were changed.
Exact-head Kotlin compile, unit tests, API 35 instrumentation and Clean Source Guard are required for acceptance.


## 17. P6 evidence-controlled SHADOW Challenger rotation planner (2026-12-10)

- Added \`P6ShadowRotationPolicyCodec\`: immutable SHA-256 policy identity, no default acceptance thresholds, minimum inferential draw count, effect thresholds, Holm-adjusted p-value threshold and minimum 10,000 moving-block bootstrap iterations.
- Added \`PlanP6ShadowChallengerRotationUseCase\`: validates the exact P6 paired OOS report and requires the policy declaration to precede the report's training freeze. A Challenger qualifies only when predeclared mean effect, moving-block bootstrap lower 95% bound, Student-t lower 95% bound, Newey-West/HAC p-value and Holm-adjusted family-wise p-value gates pass.
- Missing/invalid inferential evidence disqualifies an individual Challenger and preserves the report as descriptive evidence; if none qualify, the plan explicitly returns \`BASELINE_ONLY_NO_QUALIFIED_CHALLENGER\`.
- A qualified result is a deterministic recommendation for a subsequent SHADOW comparison only. It does not execute rotation, training, checkpointing or promotion.
- The plan binds report/policy digests, product model-stream identity, comparison slot and canonical model training slots. LOTTO 5/35 remains one \`AI_LOTTO\` / \`ALL_SESSIONS\` stream across DAY_13 and NIGHT_21. MAX 3D and MAX 3D PRO remain distinct streams.
- AppContainer exposes the planner as a read-only service. Registry candidate-selection, training and promotion flags remain false.
- Five unit tests cover qualification, baseline-only fallback, post-freeze policy rejection, tampered-report rejection and LOTTO stream isolation.

**Still OPEN:** no separate G3 candidate-bank rotation planner is added by this P6 step; G3's SPECIAL_ONLY and V32_ALL_PRIZES tracks remain isolated. The real trainer/optimizer/RNG-state codec is not introduced. The production trainer remains a deliberate disabled stub. All seven Feature Catalogs remain DRAFT pending independent approval; D1 live SQLite/365-day evidence remains open. These gates prevent automatic Challenger training/resume and Production Promotion.


## 17. Post-result G3 OOS + feedback replay dispatcher (2026-12-10)

- Added \`RunReadyG3CandidateBankOosUseCase\` to the existing app-scoped v2 Candidate Bank / Forecast / shared Evaluation / OOS report stores.
- The dispatcher considers only valid v2 session banks. It waits for the exact declared \`oosEndAt\`, requires every predeclared target to have one unique frozen Forecast and one exact shared Evaluation under exactly one complete Evaluation version, and refuses corrupt/orphan/ambiguous/mismatched journals.
- The OOS seed is deterministic from immutable Bank ID + selected complete Evaluation version. It invokes the existing stored OOS comparison with its required 10,000 bootstrap iterations; it does not create forecasts/actuals or alter scores/weights. Report certification remains \`DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED\`.
- Existing 15-minute worker now runs: canonical sync/admission -> matured numeric Evaluation -> G3 session Evaluation -> readiness-gated G3 OOS -> read-only feedback replay projection. WorkManager output carries post-result counts. No parallel feedback journal was introduced.
- P6 Champion/Challenger remains a manual explicit-role comparison. The worker does not choose a Champion or Challengers.
- Neural training/resume remains disabled. No neural runtime/typed checkpoint decoder exists; no fake trainer was added. D1 live SQLite/365-day evidence and D2 independent Catalog approval remain required gates.
- No Monte Carlo integration was added. No predictor, weights, features, history schema or canonical history was changed.
- Exact-head Android compile/unit/API 35 instrumentation, CodeQL and Clean Source Guard are required before acceptance.



## 18. Automatic training history gate — 366-day continuous window (2026-12-10)

**Owner direction:** A model stream must automatically become history-eligible after it has more than 365 calendar days of continuous, schedule-complete canonical history. No manual action is required to evaluate this condition. LOTTO 5/35 remains one `AI_LOTTO` / `ALL_SESSIONS` stream, and both `DAY_13` and `NIGHT_21` must be represented independently in the window.

### Implemented on `work/d-ai-learning`
- Raised the minimum from 365 to **366 calendar dates** for all five model streams.
- The rolling window checks every due scheduled draw date and rejects missing, duplicate, unscheduled or unconfigured-slot rows. The newest eligible date is evaluated using the configured local result-availability cutoff.
- The history coverage audit now builds a read-only, integrity-validated snapshot from canonical TRUE history and records the automatic-training readiness decision per product/slot.
- The existing 15-minute draw-sync worker runs that audit after a successful canonical sync and exposes ready/waiting model-stream counts in WorkManager output.
- No manual audit action is required; readiness is re-evaluated automatically after each successful sync.
- Tests now cover exactly 365 days (rejected), 366 days with complete scheduled coverage (eligible), sparse history, missing/duplicate/unscheduled draws and both LOTTO sessions.

### Explicit implementation boundary
This change automates the **history eligibility gate only**. It does not pretend that training has run. The production `NeuralTrainingExecutor` in `AppContainer` still returns `completed=false`; there is no typed neural model runtime, checkpoint decoder or verified resume implementation yet. Feature Catalog build status is also unchanged. Therefore no production training flag was enabled and no model weight was modified by this commit. The next implementation must connect an actual, source-compatible trainer to this automatically evaluated gate rather than simply changing a boolean flag.

**No change:** `main`, predictor equations, SHADOW scorer weights, feature formulas, canonical schema/data, lottery source/quorum, forecast algorithms or product/slot scopes. No new branch or parallel journal was created.


## 19. Automatic Feature Dataset preparation — DRAFT Catalog auto path (2026-12-10)

- Added `FeatureDatasetBuildMode`: manual builds retain the fully-approved Catalog requirement; automatic mode is available only after the exact 366-day schedule-complete `TrainingHistoryWindowPolicy` gate passes.
- Automatic mode accepts only an exact product/pool/scope/schema/catalog identity from the seven registered LOTOSI model Catalogs. It still enforces the immutable semantic definition digest, standard formula crosswalk, exact calculator identity/version, finite/range checks, strictly pre-target inputs, deterministic replay and Feature Artifact read-back.
- The automatic path does **not** rewrite any DRAFT Catalog as APPROVED and does not fabricate reviewer/reference/timestamp metadata.
- Added `PrepareAutomaticFeatureDatasetsUseCase`: waits for every required slot (both LOTTO sessions), binds the audit's exact history fingerprint, creates/reuses the immutable canonical snapshot, builds the registered Feature Dataset and writes one content-addressed Feature Artifact per product/schema/history identity. Existing valid artifacts are read back and skipped; ambiguous or corrupted matches fail closed.
- AppContainer and the existing 15-minute sync worker now invoke this preparation after the history audit and expose built/already-current/waiting/rejected counts. The job creates no new store or journal.
- A unit test exercises an exact registered DRAFT Catalog: manual mode remains blocked, automatic mode builds only with the complete 366-day snapshot.
- **Training execution is still a separate unfinished connection:** no trained model, neural receipt, checkpoint or resume is claimed by Feature Dataset preparation. The production executor remains the disabled stub until a real model runtime/decoder/resume implementation is connected and verified. No weights or prediction equations changed.


## 20. LOTTO session-specific automatic history readiness — regression correction (2026-12-10)

- LOTTO 5/35 remains one `ALL_SESSIONS` model snapshot, but the history audit reports the observed date span separately for `DAY_13` and `NIGHT_21`.
- A session cannot borrow the other session's history duration. Both sessions must independently have more than 365 calendar days and complete schedule coverage before automatic feature preparation can proceed.
- Regression fixture now asserts that a DAY_13 row 366 inclusive calendar days old does not make a NIGHT_21 row from the cutoff date appear to have 366 days.


## 14. Exact CI revalidation after 366-day assertion correction — 2026-12-10

**PR:** #25, Draft, open, not merged.  
**PR HEAD validated:** `5b54771cf96b343af10b67285db6ddccdd6e93dc`.  
**PR event merge/test source recorded by CI:** `c3ec7b1347bd5d3eccf23b7992219190802380a6`.  
**Canonical main:** `6be89fca709b92a2d2d5d9a9f5aba0b2dc14ec0d` (unchanged).

The preceding run exposed two stale test-message assertions that still expected “365” after the policy had been correctly raised to 366 calendar dates. Only the two test descriptions/assertions were corrected; production policy and history threshold were not relaxed.

| Gate | Workflow | Result |
|---|---|---|
| Android CI | [Run #726](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48500113788) | SUCCESS |
| Android 11+ platform gate | Step 15 | SUCCESS |
| Kotlin compilation | Step 16 | SUCCESS |
| Unit suite | Step 17 | **628 PASS / 0 failures / 0 errors / 0 skipped**, 93 XML test-suite reports |
| Debug APK build + signature verification | Steps 19–20 | SUCCESS |
| SQLite instrumentation on Android API 35 | Step 22 | **28/28 PASS / 0 failures / 0 errors / 0 skipped** |
| PR-only Release R8/resource shrinking + signature/checksum/key separation | Steps 25–26 | SUCCESS |
| CodeQL | [Run #242](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48500113813) | SUCCESS |
| Clean Source Guard | [Run #979](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48500113967) | SUCCESS |

Production signing/build steps 27–30 and the production publication job were skipped by design. The PR-only Release APK uses ephemeral PR signing material and is not production release evidence.

**Android CI artifact:** `LOTOSI-Android-CI-Results`, ID `16380599120`, size 5,593,862 bytes, SHA-256 `ee0f0ae1ce9c91f3396a7cd0c0639f6dd19e7a77dc5ef518d2a8c344a25a0d33`.

**APK digests:**
- Debug APK: `05f43b516af104b8c3214f9d60cbb64cc24cefd005567874bc1e8c25e73e7e51`.
- PR-only hardened Release APK: `54ed7502d2efe0ab5f34be9e8eeb0b9287bfbbf579d5a0acf29c042b19c23eb1`.

**Conclusion:** the corrected 366-day admission assertions and all Android CI, CodeQL and Clean Source Guard gates pass on the exact PR HEAD above. This validates the code/test gates only; it does not prove live-device DB coverage, Feature Catalog approval or production neural training.

## 15. D4 source-contract revalidation and five-model specification scaffold — 2026-12-10

**Status:** D4 remains OPEN / ACTIVE — specification preparation only. No production runtime is approved or enabled.

### 15.1 Exact current source findings

Reviewed on PR HEAD `5b54771cf96b343af10b67285db6ddccdd6e93dc`:

- `LOTOSIModelRegistry` contains the five distinct stream IDs: `AI_POWER`, `AI_MEGA`, `AI_LOTTO`, `AI_MAX3D`, `AI_MAX3D_PRO`. Its invariants still force Champion absent and candidate selection, Training and Promotion disabled.
- `LotteryModelTrainingDataContract` contains product-specific supervised label encoders. POWER has separate MAIN 6/55 and SPECIAL 1/55 labels; MEGA has MAIN 6/45 only; LOTTO has MAIN 5/35 and BONUS 1/12 separately; MAX 3D products use prize-group count vectors over the 1,000-token domain, preserving three-digit leading-zero identity.
- LOTTO's registered training input is one `ALL_SESSIONS` stream, retaining DAY_13/NIGHT_21 draw identity and separate MAIN/BONUS labels.
- `LotteryFeatureSequenceTensor` is explicitly documented as an in-memory LSTM input contract with row-major `[timeStep, orderedFeature]` values. Its builder is a data adapter only; it explicitly does not execute an LSTM or authorize training. Requested `windowLength` is not an approved production hyperparameter.
- `LotterySupervisedTrainingExampleBuilder` joins the exact snapshot, validated Feature Dataset, approved semantic Catalog and exact target. It builds data only and does not invoke or fit a trainer.
- Production `AppContainer` still injects a fail-closed executor returning `completed=false` with “No production trainer is wired; execution remains disabled.”
- `NeuralCheckpoint` remains opaque bytes plus digest and existing run/product/snapshot/history/model/epoch/step/time/feature lineage. It has no typed architecture/weights/buffers/optimizer/scheduler/RNG envelope or decoder.
- `TrainingReceipt` lacks typed parent checkpoint/receipt resume lineage. No exact-checkpoint resume runtime exists.

### 15.2 Documentation deliverable

Added `HANDOFF/LOTOSI_D4_FIVE_MODEL_SPECIFICATION_REVIEW_TEMPLATE_2026-12-10.md`.

It records only source-backed input/target/runtime boundaries and provides five independent model-spec approval records. Architecture topology/version, objective/loss, optimizer/schedule, regularization, sequence length, validation/holdout thresholds, deterministic RNG, typed serialization, resource limits and reviewer approval remain deliberately NOT SPECIFIED / NOT APPROVED.

### 15.3 Change boundary and next gate

This D4 step is documentation-only. No application source, predictor, formula, score, weight, training data, worker, schema, feature calculator, runtime flag, checkpoint bytes or receipt was changed. D1 live DB evidence and D2 Feature Catalog approval remain OPEN. Do not implement the production trainer, typed resume or model promotion until all required specifications and upstream gates are approved.


## 16. D1 evidence intake — physical-device coverage report and backup path (2026-12-10)

**Handoff package reviewed:** `LOTOSI_BAN_GIAO_CHAT_MOI_2026-12-07(1).zip`. It contains the handoff Markdown and PDF reports only; it contains no SQLite database, SQLite export or app-generated backup. It therefore cannot certify live canonical row counts, evidence links or rolling history coverage.

### 16.1 Existing in-app read-only audit

The current application already exposes the needed canonical coverage view:

- Open the Archive area and run **KIỂM TRA ĐỘ PHỦ LỊCH SỬ**.
- The report is read-only and queries the canonical repository. It reports, by product/slot, canonical TRUE count, oldest/newest draw date, observed history span, scheduled draw dates due, uniquely covered dates, gap candidates, ambiguous/duplicate dates, records outside the current schedule and the exact automatic-training history decision.
- For LOTTO 5/35, retain the single `ALL_SESSIONS` input stream while reviewing DAY_13 and NIGHT_21 coverage separately.
- Gap candidates are not proof that a result was missed; they require source reconciliation. Do not auto-backfill from the audit.

### 16.2 Existing encrypted backup path

The current Settings screen provides **BACKUP / RESTORE** and writes exactly one encrypted file:

- Filename: `LOTOSI_BACKUP.lotosi`
- Device location: `Download/LOTOSI/LOTOSI_BACKUP.lotosi`
- Encryption: AES-256-GCM with PBKDF2-HMAC-SHA256.
- Archive includes a point-in-time SQLite snapshot at `database/lotosi-canonical-history.db`, persistent app files and sync checkpoints, plus per-file SHA-256 manifest.
- Restore validation checks SQLite `integrity_check`, database version, required tables and foreign keys before restoring.

The encrypted backup is sensitive. Never send the numeric backup password in chat. The file's existence/hash can be checked without the password, but direct inspection of its encrypted database contents requires local decryption with the app password; the read-only Archive coverage report is the evidence source for visible per-product/slot coverage.

### 16.3 D1 disposition

**D1 remains OPEN / NOT CERTIFIED.** The handoff ZIP is not a database artifact. The next evidence intake is the complete read-only Archive coverage report from the physical device, with every product/slot row visible. The app-generated encrypted backup may be supplied as a companion integrity/provenance artifact; it does not replace the readable coverage report.

No code, canonical data, backup, schedule, source roster/quorum, training gate, predictor or model state was modified by this intake audit.


## 21. D4 runtime documentation consolidated into PR #25 — 2026-12-11

**Source:** documentation artifacts prepared on `work/d4-neural-runtime`; consolidated into the existing `work/d-ai-learning` branch. No additional integration branch was created.

### 21.1 Duplicate-path audit

Compared the D4 branch against the current PR #25 source. Nine paths overlap. Four files are byte-identical: `ForecastFeedbackAttribution.kt`, `InspectFeedbackReplayDatasetUseCase.kt`, `BuildForecastFeedbackAttributionUseCaseTest.kt`, and `DashboardUiStateReducerTest.kt`. Five paths differ: the D4 ledger, `AppContainer.kt`, `DashboardScreenRenderer.kt`, `DashboardUiState.kt`, and `DashboardUiStateReducer.kt`. The PR #25 versions contain later D work, P6 registration and PR #24 rolling-coverage fields; those newer PR #25 files are retained. No older D4-branch source file was copied over them.

### 21.2 D4 documents added to this branch

- `LOTOSI_D4_MODEL_RUNTIME_SPECIFICATION_2026-12-10.md` — D4.1 source-contract register.
- `LOTOSI_D4_2_RUNTIME_INTERFACE_AND_CONFORMANCE_PLAN_2026-12-10.md` — architecture-neutral runtime boundary and RT conformance plan.
- `LOTOSI_D4_3_MODEL_FAMILY_PROPOSAL_2026-12-10.md` — four-family proposal across five isolated model streams.
- `LOTOSI_D4_3B_INPUT_TARGET_CONTRACT_IMPLEMENTATION_2026-12-10.md` — product-specific target/tensor data contract.
- `LOTOSI_D4_3C_SUPERVISED_TRAINING_EXAMPLE_BUILDER_2026-12-10.md` — supervised input/target binding from the same immutable snapshot.

These are design and implementation records, not approvals of architecture, loss, optimizer, runtime or production training.

### 21.3 Exact-head evidence after consolidation of PR #24 functionality

Validated PR #25 source HEAD before this documentation-only consolidation: `831efc8d52624c7ca59a623fd361306e67409e29`.

- Android CI RUN #740: SUCCESS — https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48659700766
- Kotlin production compilation: PASS.
- Unit tests: **635 PASS / 0 failures / 0 errors / 0 skipped** across 94 XML suite reports.
- `LotteryModelTrainingDataContractTest`: **9/9 PASS**.
- `LotterySupervisedTrainingExampleBuilderTest`: **5/5 PASS**.
- PR #24 rolling coverage: `AuditCanonicalHistoryCoverageUseCaseTest` **9/9 PASS**; the updated automatic feature preparation fixture also passes.
- Debug APK build and debug signing certificate verification: PASS.
- Android API 35 SQLite instrumentation: **30/30 PASS / 0 failures / 0 errors / 0 skipped**.
- PR-only hardened Release build, signature, checksum, alignment and Debug/Release key-separation checks: PASS. Production signing/build/publication was skipped by design; this is not production-release evidence.
- CodeQL RUN #256: SUCCESS — https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48659700759
- Clean Source Guard RUN #993: SUCCESS — https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48659700851
- CI artifact ID `16464380171`; artifact ZIP SHA-256 `4d580bf1f01b72a412ce7fbdf3946e0e10b54f181ca0babab93305e9dc892d51`.

This evidence validates the exact pre-documentation source HEAD. The documentation-only commit that follows requires its own CI before it can be considered the new validated HEAD.

### 21.4 Gates remain closed

- D1 live-device canonical DB coverage/export evidence: OPEN.
- D2 seven production Feature Catalog approvals: OPEN; all remain DRAFT.
- D4 five model-specific architecture/runtime approvals: NOT APPROVED.
- D5 typed checkpoint/resume contract and implementation: NOT COMPLETE.
- Production Neural Training/Resume/Promotion: DISABLED.

No predictor, scoring formula, model weights, canonical schema, source roster/quorum, draw schedule, live database or production enablement was changed. `main` remains unchanged.


### 21.5 Superseding fixed 161-draw input contract (2026-12-11)

**Owner direction:** all five product streams use exactly 161 consecutive natural provider Draw IDs as the source snapshot for training-data preparation and prospective forecasting. This replaces the older 365-calendar-day policy recorded in earlier sections of this ledger.

- POWER 6/55, MEGA 6/45, MAX 3D and MAX 3D PRO: 161 draws per product stream.
- LOTTO 5/35: 161 draws total in one `ALL_SESSIONS` stream; every row retains `DAY_13` or `NIGHT_21`. It is not 161 draws per session.
- Selection uses natural provider Draw IDs, not calendar-day spans. Missing, duplicate, malformed, out-of-order or fewer-than-161 IDs fail closed.
- Registered feature lookbacks remain inside the 161-draw snapshot: P6 39/78/117; LOTTO 30/60/120/160 prior draws plus a separate target; 3D all available prior draws within the snapshot.
- The source-to-feature path uses `CreateDatasetSnapshotUseCase`, `TrainingHistoryWindowPolicy`, `PrepareAutomaticFeatureDatasetsUseCase`, `BuildPersistFeatureDatasetUseCase` and `DeterministicFeatureDatasetBuilder`.
- The neural pipeline already rechecks the exact 161-draw snapshot. The ARIMA, tabular and supervised-sequence training-data adapters now independently recheck the same policy, closing direct adapter bypasses.
- Six-number, LOTTO and G3 prospective forecast workflows all receive snapshots from the shared creator. OOS/feedback replay reads frozen receipts and exact canonical actuals; it does not create a new training input window.
- The obsolete compatibility property name `reference365DayDrawCount` has been replaced by `inputWindowDrawCount` to avoid representing a draw-count contract as a calendar-day rule.

**Test additions/coverage:** direct classical ARIMA/tabular adapters and supervised-example builder reject 160-draw snapshots; their successful fixtures now use 161 draws. Existing policy tests cover all five products, the 160-draw rejection, natural-ID continuity and the pooled LOTTO DAY_13/NIGHT_21 sequence.

**Evidence boundary:** CI validates code and synthetic fixtures only. Actual device availability of 161 verified records for each product remains NOT VERIFIED until D1 obtains and audits the physical-device canonical SQLite backup/export. If any product lacks 161 eligible records, its automatic feature preparation/training/forecast input remains blocked; no padding or synthetic records are permitted.

**No activation:** no algorithm, formula, score weight, source quorum, canonical history, live DB, checkpoint, trainer, Training/Resume/Promotion flag or production forecast schedule was changed. Production Neural Training/Resume/Promotion remain DISABLED. PR #25 remains Draft and unmerged; `main` remains unchanged.
