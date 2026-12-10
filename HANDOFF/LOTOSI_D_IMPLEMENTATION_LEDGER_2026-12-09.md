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
**Trạng thái:** OPEN / ACTIVE — D4.1 source-contract inventory is recorded in `HANDOFF/LOTOSI_D4_MODEL_RUNTIME_SPECIFICATION_2026-12-10.md`. Five model/product/pool/input/output identities and existing SHADOW boundaries are documented. Architecture, tensor/label, loss/objective, optimizer, runtime and model-specific serialization approvals remain PENDING; production trainer stays disabled.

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


## 13. D4.1 — Five-model source-contract inventory (2026-12-10)

**Specification:** `HANDOFF/LOTOSI_D4_MODEL_RUNTIME_SPECIFICATION_2026-12-10.md`  
**Status:** Source-contract inventory COMPLETE; neural architecture/training specification approval PENDING.

- Records exact model IDs, product IDs, pool IDs, training scopes and configured draw slots for POWER, MEGA, LOTTO, MAX 3D and MAX 3D PRO.
- Records source-backed result payload and current SHADOW output contracts, including POWER special-number validation, LOTTO ALL_SESSIONS with separate DAY_13/NIGHT_21 and MAIN/BONUS, and three-digit 20-token payload with zero-padding.
- Records seven existing Feature Catalog scopes, 18,612 definitions and eight registered calculators as inventory facts; all definitions remain DRAFT. Counts are not tensor shapes.
- Separates current SHADOW predictors and random-control diagnostics from any future Neural Runtime contract.
- Explicitly leaves architecture/topology, tensor shape, labels, loss/objective, optimizer, scheduler, RNG, serialization format, resources and acceptance thresholds PENDING_APPROVAL for each model.
- No production source, D3 implementation, predictor, formula, weight, canonical schema, training data, production pipeline or enablement flag was changed.
- No tests were run by this documentation-only commit. CI must be checked on the exact branch commit when the D4 branch is submitted through its review path.

**Decision:** D4.1 documents the current source contract only. Do not start a production trainer or choose Neural hyperparameters until the five model-specific approvals and upstream D1/D2 evidence gates are accepted.

## 14. D4.2 — Runtime interface and conformance plan (2026-12-10)

**Specification:** `HANDOFF/LOTOSI_D4_2_RUNTIME_INTERFACE_AND_CONFORMANCE_PLAN_2026-12-10.md`  
**Status:** Interface responsibilities and conformance cases DOCUMENTED; concrete runtime API and model-specific approvals PENDING.

- Retains the existing single orchestration boundary: `NeuralTrainingCommand`, `NeuralTrainingExecutor.execute(command, featureDataset)`, and `AdmittedNeuralTrainingPipeline`. No parallel executor, training use case, runtime coordinator, journal or repository is introduced.
- Defines architecture-neutral responsibilities for exact runtime resolution, identity/input validation, five-stream state isolation, approved execution, output/checkpoint verification, fail-closed behavior and resource lifecycle.
- Documents the five-stream cross-load rejection matrix and product-specific safeguards for POWER, MEGA, LOTTO ALL_SESSIONS/MAIN/BONUS and MAX 3D / MAX 3D PRO zero-padded prize tokens.
- Defines conformance cases RT-001 through RT-048, including invalid admission/lineage, cross-stream loading, product semantics, executor failure, checkpoint persistence and receipt integrity.
- Requires reuse of existing unit/instrumentation test suites; fake executors remain test-only and cannot be wired into production AppContainer.
- Restore decoder, model/optimizer/scheduler/RNG completeness, parent checkpoint lineage and resume equivalence remain D5 gates.
- D1/D2 remain OPEN / ACTIVE. Catalogs remain DRAFT. D4 production runtime remains BLOCKED. Training / Resume / Promotion remain DISABLED.
- Documentation-only change: no production Kotlin, predictor, formula, weight, canonical schema, training data, production pipeline, UI, worker or D3.1/D3.2/D3.3 implementation changed.
- No tests or CI workflows were run by this documentation-only step. The conformance cases are defined, not executed; no runtime or neural training is claimed.

**D4.2 result:** runtime responsibilities and required conformance evidence are now explicit. Proceed to concrete API/adapter implementation only after model-specific specifications and upstream D1/D2 approvals are reviewed. Do not enable Training/Resume/Promotion.


## 15. D4 model-family taxonomy from owner reference (2026-12-10)

The owner supplied a reference image naming four model families for lottery-data analysis:

1. ARIMA / Statistical time series — trend, cycle, frequency and standard deviation.
2. LSTM / Deep Learning — learn historical draw sequences using sliding windows.
3. Random Forest / XGBoost — tabular feature assessment (frequency, absence cycles and prize statistics).
4. Monte Carlo / Simulation — simulate draw scenarios and number-selection strategies.

This corrects the earlier D4 framing: do not assume five wholly new Neural architectures. Treat the four items as model-family categories to audit and potentially reuse across the five isolated LOTOSI streams. Do not assume every family was implemented for every stream.

**Evidence boundary:** the image documents the owner-provided taxonomy and intended analytical roles. It does not provide source paths, exact configurations, training scripts, trained weights, checkpoint files or product-to-model mapping. The public LottoForecast release notes inspected in this work say AI ranking is performed server-side with the model configured by an administrator on a separate Worker; that public release repository does not expose the private model source. The LoteAI PWA source is a frequency/delay heuristic port with preliminary walk-forward backtest, not proof of the four-family training stack. The source for the old trained models remains unverified.

**D4 changes in interpretation:**
- Audit all four families against all five product streams, up to 20 combinations, with exact source/commit and artifact evidence.
- Specify state per family: statistical fit/diagnostics for ARIMA; window/tensor/weights/optimizer state for LSTM; feature schema/tree booster serialization for Random Forest/XGBoost; probability/constraint/PRNG/seed/iteration config for Monte Carlo.
- Do not impose one optimizer or checkpoint format on all families. Simulation does not have neural weights; tree and statistical fitted state need compatible estimator serialization; LSTM resume may require full optimizer/scheduler/RNG state.
- Reuse old pure model components only after verifying compatibility with LOTOSI's five products, current feature semantics, and exclusion of legacy source/data dependencies.
- Keep D1/D2 approvals and existing no-go boundaries. Training, Resume and Promotion remain DISABLED.

**Disposition:** model-family taxonomy RECORDED. Exact old source, weights/configuration and trained-state compatibility remain SOURCE_NOT_PROVIDED. D4.1/D4.2 are updated as plans only; no production code or test status changed.


## 16. D4.3 — LOTOSI-specific four-family model proposal (2026-12-10)

**Owner-confirmed taxonomy:** ARIMA / Statistical Time Series; LSTM / Deep Learning; Random Forest / XGBoost; Monte Carlo / Simulation.

**Decision:** no further search/recovery of old-project source is required by owner direction. Develop LOTOSI-specific candidates from the confirmed taxonomy and current five-product contracts. No claim is made that old source, model weights or training configurations were restored.

**D4.3 proposal artifact:** `HANDOFF/LOTOSI_D4_3_MODEL_FAMILY_PROPOSAL_2026-12-10.md`.

- Maps all four families across POWER 6/55, MEGA 6/45, LOTTO 5/35, MAX 3D and MAX 3D PRO; every stream retains independent state.
- ARIMA: candidate hit/miss time series and fitted-order/diagnostic state; no generic Neural optimizer.
- LSTM: sliding-window candidate/channel sequences; proposed candidate-level binary hit target and BCE-with-logits loss; initial small network/AdamW values are SHADOW proposals only. Input tensor width follows an approved schema, not the aggregate count of 18,612 fields.
- RF/XGBoost: candidate-level tabular rows, binary hit labels, schema-ordered features and family-specific fitted-estimator serialization.
- Monte Carlo: exact product constraints, explicit distribution assumptions, PRNG/seed and iteration count; simulation only, no neural weights or Training Receipt.
- Chi-square is placed under Statistical Validation, not model training.
- Proposed windows use recorded experimental windows for MEGA/POWER and LOTTO; 3D window and prize-group tensor contract still require product-level validation.
- OOS design requires frozen pre-draw forecasts, same targets/cutoffs for all candidates, random and simple baselines, block-bootstrap confidence intervals, multiple-testing correction and HAC-aware forecast comparison where applicable.

**State:** D4.3 is a proposed specification only. No application source, predictor, formula, model weights, training data, canonical schema, D3.2, production pipeline or runtime flag was changed. No CI was run by this docs-only update. D1 live canonical DB and D2 formal Catalog approval remain OPEN; Training/Resume/Promotion remain DISABLED.


## 17. D4.3 source contract mapping — cross-check completed (2026-12-10)

The four-family proposal was cross-checked against current integration source baseline `954b355bf53f993fb6a2d83d282d7f744bfc74a8` on `work/d-ai-learning`.

- Product/pool identity is exact for all five streams: POWER_POOL, MEGA_POOL, LOTTO_POOL, THREED_SHARED_POOL (MAX_3D), MAX_3D_PRO_POOL.
- POWER requires six unique MAIN and a special value outside MAIN; MEGA is six unique MAIN without special; LOTTO keeps ALL_SESSIONS and DAY_13/NIGHT_21 with MAIN/BONUS separate, and BONUS may repeat MAIN.
- 3D result contract is exactly SPECIAL 2 + FIRST 4 + SECOND 6 + THIRD 8 = 20 three-digit strings. Leading zeroes are preserved; current validator does not enforce uniqueness.
- Existing model registry and SHADOW outputs were recorded as comparators, not mislabeled as ARIMA/LSTM/RF/XGBoost implementations.
- Proposed 3D training target uses group-aware counts [batch,4,1000] for ALL_PRIZES and [batch,1000] for SPECIAL_ONLY, preserving prize group and possible duplicate multiplicity. This is a proposal, not current production tensor schema.
- FeatureDataset uses exact ordered schema/catalog/snapshot/cutoff and grouped field-level source lineage. Catalog approval remains a prerequisite.

**D4.3 source-mapping status:** product/pool/channel/result contracts VERIFIED FROM SOURCE. Family model mapping and candidate objectives/configurations remain PROPOSED. No code or production behavior changed; this documentation commit does not execute tests or CI. D1 and D2 formal approval gates remain open; Training/Resume/Promotion remain disabled.


## 18. D4.3-B — Input/Tensor/Target data-contract implementation (2026-12-10)

**Exact integration source:** `089d9c9d4ae79b59616d6db9d9c9f30cb3c6decb` on existing `work/d-ai-learning` / PR #25 (Draft, unmerged).

**Files added:** 1 Kotlin production file + 1 Kotlin test file.
- `LotteryModelTrainingDataContract.kt`: number candidate-hit target vectors; 3D group-count vectors; catalog-bound LSTM sequence tensor builder.
- `LotteryModelTrainingDataContractTest.kt`: 9 new tests covering number channels, Power/LOTTO overlap constraints, 3D scope and duplicate token counts, zero-padding, ordered tensor, LOTTO session identity, cross-stream rejection, schema/Catalog mismatch, incomplete windows and future-leakage cutoff.

**Exact-head CI status when recorded:**
- Kotlin compilation: SUCCESS.
- Unit test step: SUCCESS (includes all 9 new tests).
- Debug APK build: SUCCESS.
- Debug signing certificate verification: SUCCESS.
- Source Guard run 48451411657: SUCCESS.
- Android API 35 SQLite instrumentation run 48451411729: IN PROGRESS.
- CodeQL run 48451411719: IN PROGRESS (build stage had passed; analysis ongoing).

A prior completed JUnit artifact from source parent `d8efa8eb` showed 585 total unit tests, 0 failures/errors/skips, including this 9-test class; do not attribute that total to final SHA `089d9c9d` until its own final artifact is available. The final exact-SHA unit-test step is SUCCESS but its final artifact has not yet been retrieved at this point.

**Unimplemented by design:** no ARIMA fitting adapter, RF/XGBoost candidate-row adapter or model serializer, Monte Carlo simulator, LSTM runtime/optimizer, typed checkpoint decoder or Resume implementation. This commit creates no training receipt and does not perform training.

**Boundary:** existing predictors, scoring formulas, model weights, training data, Feature Catalog definitions/status, D3.2, production pipeline and all runtime flags remain unchanged. D1/D2 remain open. Training/Resume/Promotion remain DISABLED.


## 19. D4.3-C — Supervised Training Example Builder (2026-12-10)

**Integration source SHA:** `50f6b48a52d6327158f69509dc73f526cd913f81` on `work/d-ai-learning`, PR #25 Draft/unmerged.

- Added `LotterySupervisedTrainingExampleBuilder`: joins the sequence tensor with the exact target payload in the same immutable DatasetSnapshot.
- Requires snapshot + FeatureDataset consistency, exact model/product/pool/session/schema/Catalog identity, explicit Catalog APPROVED metadata, standard Catalog semantic crosswalk, target presence in both snapshot and feature dataset, and a complete pre-target input window.
- Target labels are read from the snapshot target draw, never passed as a free-standing payload.
- Product mapping: MEGA MAIN; POWER MAIN + non-overlapping SPECIAL; LOTTO ALL_SESSIONS + MAIN/BONUS (BONUS may repeat MAIN); MAX 3D/PRO group-aware target under approved ALL_PRIZES or SPECIAL_ONLY Catalog scope.
- Added 5 tests: MEGA exact pairing, LOTTO target session/bonus overlap, 3D scope/count labels, DRAFT Catalog rejection, and mismatched snapshot rejection.
- Exact CI run 48474285581: Kotlin compile and unit-test steps SUCCESS; Debug APK build SUCCESS; Android API 35 instrumentation IN PROGRESS at ledger update. CodeQL 48474285572 SUCCESS; Clean Source Guard 48474285580 SUCCESS. Exact final aggregate test total remains pending artifact retrieval.
- Data adapter only. No model runtime, optimizer, weights, checkpoint, Training Receipt, training execution or Resume path was added.

**Boundary:** No predictor, scoring formula, model weights, training data, Feature Catalog production status, canonical history schema, D3.2, production pipeline or runtime flag changed. Production Catalogs remain DRAFT; D1/D2 gates stay open. Training/Resume/Promotion remain DISABLED.

Full handoff: `HANDOFF/LOTOSI_D4_3C_SUPERVISED_TRAINING_EXAMPLE_BUILDER_2026-12-10.md`.


## 20. D4.3-B final CI result reconciliation (2026-12-10)

The formerly in-progress CI state listed in Section 18 is now resolved for source SHA `089d9c9d4ae79b59616d6db9d9c9f30cb3c6decb`:

- Android CI run 48451411729: SUCCESS; 585 unit tests, 0 failures/errors/skipped.
- API 35 instrumentation: 28 tests, 0 failures/errors/skipped.
- CodeQL run 48451411719: SUCCESS.
- Clean Source Guard run 48451411657: SUCCESS.
- Artifact `LOTOSI-Android-CI-Results` ID `16356832849`; SHA-256 `dbc13b607000879ebc3c1e9f4480b5204a45e2daf1ee732ef5c77c90ba2f8f35`.
- The 9 tests in `LotteryModelTrainingDataContractTest` passed.

This closes D4.3-B verification only. D4.3-C source SHA `50f6b48a52d6327158f69509dc73f526cd913f81` has its own CI evidence: Kotlin compile and unit-test steps SUCCESS, CodeQL and Clean Source Guard SUCCESS; Android API 35 instrumentation remains IN PROGRESS as of this addendum. Do not transfer D4.3-B's aggregate counts to D4.3-C.

Training/Resume/Promotion remain disabled.
