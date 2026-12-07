# LOTOSI — TASK LOG & AI / LEGACY ALGORITHM AUDIT
Ngày: 04/12/2026 (Asia/Ho_Chi_Minh)
Mã tác vụ: AUDIT-2026-12-04-001
Phạm vi: kiểm toán chỉ đọc; không sửa thuật toán, AI weights, dữ liệu, pipeline hay mã nguồn ứng dụng.

## 0. Kết quả thực hiện tác vụ
- Đã đọc lại hai bản bàn giao được cung cấp và kiểm tra chính sách đang có trên GitHub.
- Đã kiểm tra toàn bộ cây tệp của canonical repository tại thời điểm audit; đã đọc các thành phần nguồn, xác minh, admission, snapshot, checkpoint, receipt, P9 audit và UI hiện hành.
- Đã đối chiếu gói nguồn A1 từng được CI của repository cũ kiểm thử, chỉ dùng làm tài liệu tham khảo lịch sử.
- Đã lập danh mục thuật toán, cấu trúc P7 Neural Shadow, ABC descriptors và các hạng mục D5 còn thiếu.
- **Không có mã nguồn ứng dụng nào bị sửa trong tác vụ này. Không kích hoạt AI Training. Không thay đổi thuật toán hoặc trọng số.**

## 1. Nguyên tắc bắt buộc — khóa lại
1. Một canonical source tree, một Master Baseline, một nhánh chuẩn `main`. Không tạo nhánh, cây mã nguồn hoặc ZIP baseline song song khi chưa được cho phép.
2. Ba nguồn dữ liệu chính hiện hành: XSKT.com.vn, Minh Chính và Xổ Số Minh Ngọc (`xosominhngoc.net.vn`). Nội dung bàn giao ngày 03/12 ghi nguồn thứ ba cũ đã lỗi thời; `SOURCE_POLICY.md` trên main đã cập nhật nguồn thay thế.
3. Chỉ kết quả khớp ít nhất 2/3 nguồn chính cho đúng sản phẩm, Draw ID, ngày/giờ, slot và cấu trúc payload mới đạt `TRUE`. Phải qua kiểm tra schema, raw evidence, provenance, SHA-256 và chronology trước khi Admission.
4. Nguồn thiếu/không truy cập không tự động là conflict. Nguồn thứ ba bất đồng phải lưu dấu vết; không xóa evidence.
5. **NO VIETLOTT**: cấm đưa bất kỳ dữ liệu, adapter, endpoint, fixture, mock, test, workflow hay provenance của nguồn bị loại trừ trở lại luồng vận hành. Chỉ tiếp tục các thuật toán thuần, độc lập nguồn sau khi rà soát và kiểm thử lại.
6. Android tối thiểu API 30 (Android 11+).
7. Không thay đổi prediction algorithms, AI weights, pipeline production hoặc training inputs ngoài phạm vi được người dùng cho phép.
8. Sau mỗi tác vụ hoàn thành phải ghi một mục mới trong file log này, có baseline SHA, thay đổi, tệp, CI và trạng thái PASS/NOT RUN/BLOCKED. Không ghi PASS khi thiếu log đúng commit.

## 2. Canonical main — trạng thái GitHub được xác minh
Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`
Branch: `main`
HEAD tại thời điểm audit: `07708e2be792cd44ce7a06b5abd1e42696a48530`
Cây mã nguồn: 96 tracked files; 37 Kotlin production files; 25 Kotlin unit/instrumentation test files.

CI cùng HEAD:
- Android CI #190: SUCCESS — https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47314745822
  - API 30+ verification: PASS
  - Kotlin compilation: PASS
  - Unit tests: PASS
  - Debug APK: PASS
  - Android API 35 instrumentation: 11/11 tests completed; job SUCCESS
  - Artifact: `LOTOSI-Android-CI-Results`, ID `15830955925`, SHA-256 `7735de570b97d9dc7731edc4ed5bc5d4b4b0b012ffde6cb1faba19263d4e3d12`
- Clean Source Guard #281: SUCCESS — https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47314745708
  - Operational-path source scan: 77 files scanned, PASS
  - Reference ZIP is not wired into workflow source/build steps: PASS

**Cảnh báo cấu hình repository:** GitHub API hiện trả `visibility=public`, trái với yêu cầu repository Private; branch protection cũng đang disabled. Đây là rủi ro cấu hình cần chủ repository xử lý trong GitHub Settings. Không thay đổi được visibility/protection bằng công cụ đang dùng.

## 3. Kiểm tra AI hiện hành trên main — đang có gì thực sự?
### 3.1 Thành phần đang tồn tại
- `AppContainer`: DI/wiring cho nguồn, repository và UseCase; đây là composition root, **không phải Global AI Manager hoàn chỉnh**.
- Ba HTTP source adapters active: cùng dùng allowlisted HTTP client và parser.
- `ManualRefreshCoordinator`: gọi các adapter, lưu immutable raw evidence, đánh giá 2/3, lưu reconciliation audit; chỉ ghi canonical history sau khi admission thành công. Không gọi AI Training.
- `TrainingAdmissionPolicy` / `EvaluateStoredTrainingAdmissionUseCase`: kiểm chứng lại quorum, product/draw identity, payload, nguồn, URL, raw SHA-256 và chronology.
- `DatasetSnapshot`: đóng băng dữ liệu theo product/slot, fingerprint nội dung, giới hạn cutoff và chặn future leakage.
- `NeuralCheckpointStore` và `TrainingReceiptStore`: có hợp đồng lưu checkpoint/receipt bất biến, định danh run, product, snapshot, fingerprint và digest.
- `P9NeuralTrainingAuditReport`: chỉ đọc, đối chiếu receipt/checkpoint/snapshot và báo record thiếu, lỗi, orphan hoặc sai lineage.
- Dashboard/Activity hiện tại chỉ hiển thị danh mục sản phẩm. Chưa có giao diện vận hành Global Manager và ba Game Managers.

### 3.2 Những gì chưa tồn tại hoặc chưa được bật
- **Số tầng neural network đang cấu hình trong main: 0 tầng đã xác định.** `NeuralCheckpoint` chỉ giữ payload opaque; nó không định nghĩa architecture hoặc weights.
- Neural Training Executor trong `AppContainer` hiện là disabled stub, luôn trả kết quả `completed=false` với thông báo chưa có production trainer được nối.
- Chưa có model registry/runtime engine trên main để khôi phục toàn bộ các predictor cũ.
- Chưa có bằng chứng một lượt live ingestion hoàn chỉnh từ ba nguồn; CI hiện xác nhận code và captured DOM contracts, không chứng minh nguồn live luôn sẵn sàng.
- Snapshot/checkpoint/receipt storage **không đồng nghĩa** với trainer thật đã chạy hoặc model đã học.

**Kết luận:** main hiện có các cổng dữ liệu, admission, snapshot, checkpoint, receipt và audit; chưa có neural architecture/trainer production. Không được báo “AI đã huấn luyện” hoặc “đã có N tầng neural” ở trạng thái này.

## 4. Cấu trúc quản lý đích theo yêu cầu “1 tổng thể + 3 quản lý trò chơi”
Đây là kiến trúc đích được đề xuất để triển khai có kiểm soát; **chưa phải chức năng đã tồn tại trên main**.

### Tầng tổng thể — LOTOSI Global Supervisor
Quản lý chính sách nguồn 2/3, lịch và draw discovery, run ID, thứ tự pipeline, concurrency/lock, registry, trạng thái từng game, admission, provenance, thống kê chất lượng, cảnh báo, báo cáo, checkpoint/receipt và quyền cho phép promotion. Không trực tiếp trộn dữ liệu hoặc weights giữa game.

### Game Manager 1 — Nhóm 6 số
- Mega 6/45 và Power 6/55 thuộc cùng nhóm thuật toán 6 số.
- Mỗi game vẫn có product ID, miền số, lịch quay, dataset, model state, weights, backtest và checkpoint riêng.
- Chỉ dùng chung engine thuần khi đã chứng minh schema và ý nghĩa dữ liệu tương đương.

### Game Manager 2 — Lotto 5/35
- Là nhóm riêng vì có 5 số chính và special/bonus.
- Hai slot 13:00 và 21:00 phải là hai draw identity riêng; snapshot, forecast, backtest/OOS và lineage không được gộp.
- Không được lấy một cửa sổ dữ liệu của slot này để thay thế slot kia.

### Game Manager 3 — Nhóm 3D
- Max 3D và Max 3D Pro dùng cùng miền mã ba chữ số nhưng phải giữ product ID và schema riêng.
- Mã 000–999 phải lưu dạng String; bảo toàn số 0 đầu, thứ tự và nhóm giải.
- Feature Store, prospective, feedback, adaptive backtest, OOS, checkpoint và audit phải được tách theo product/lineage.

**Không nhầm ba Game Managers với A/B/C:** trong phiên bản cũ, A/B/C là ba nhóm mô hình thực nghiệm cho từng game, không phải ba tầng quản trị. Lotto 5/35 có hai slot vẫn nằm trong một Game Manager nhưng dữ liệu slot phải tách.

## 5. Đối chiếu thuật toán và thiết lập AI từ phiên bản trước
Nguồn đối chiếu: A1 candidate lấy từ artifact CI-2 của repository cũ, không phải canonical source hiện tại.
- Artifact run: https://github.com/kiadrivermyhome/LOTOSI-Android-Test/actions/runs/47021274553/artifacts/15680465710
- Outer artifact: 8,062,716 bytes; SHA-256 `6cb89350898361ee18d3dd54efda08b2c9a8e3f6538fd0cf513069fb613e9f85`.
- Inner source package: `LOTOSI_A1_P7_BackupRestore_Candidate.zip`; 2,465,358 bytes; SHA-256 `6ea741825d145ccbd2f3ac793a1df4a9d4d472168c0349402be82e9d10a2a052`; ZIP CRC PASS; 1,390 entries; 514 Kotlin files (277 production paths, 230 unit/instrumentation paths, 7 Kotlin paths ngoài hai nhóm này).
- Đây là archive lịch sử để kiểm toán; không phải baseline mới, không được giải nén vào main hoặc dùng để bootstrap mã nguồn. Source scan cho thấy archive cũ có dấu vết phụ thuộc nguồn không còn được phép; chỉ được xem xét thuật toán thuần sau khi cách ly và rà soát từng phụ thuộc.

### 5.1 Prediction Engine Registry cũ
Registry chứa 19 descriptors, không có nghĩa 19 engine production đang chạy:
- PRODUCTION_ENGINE: 2 entries; chỉ **1** được gắn `productionEligible=true`.
- SHADOW_ENGINE: 5.
- RESEARCH_ENGINE: 4.
- BASELINE: 3.
- LEARNER: 2.
- UTILITY: 1.
- EVALUATOR: 1.
- MODEL_DESCRIPTOR: 1.
Tổng 19.

Nội dung registry gồm:
- Sáu số: online logistic scorer; special-number frequency/gap path; long-frequency; recent-20; fixed/adaptive; online-logistic shadow; random-uniform baseline; exact hypergeometric baseline; Monte Carlo baseline; shadow meta-learner; walk-forward stability evaluator.
- 3D: pooled occurrence ranking; special-prize frequency blend 60/40; positional digit-feedback selection; prospective snapshot; online-learning replay; model-learning/ranking helper.
- Neural six-number shadow ranker và ABC experimental descriptor registry.

Lưu ý: second special-number path có trạng thái UNKNOWN; 3D prediction/selection/prospective paths phần lớn là UNKNOWN hoặc RESEARCH_ONLY; 3D learner/helper và evaluator có thể ACTIVE trong vai trò riêng nhưng không được đăng ký là production predictor. Registry cũ là metadata inventory, không phải runtime supervisor.

### 5.2 Thuật toán 6 số và kiểm định thống kê
- Main scorer cũ: online logistic learning theo từng draw, features gồm tần suất toàn lịch sử, recent-20 và gap; khởi tạo weights `[-1.4, 0.25, 0.15, 0.10]`, learning rate 0.035 và L2 0.0005. Đây là mô tả code lịch sử, **không phải cấu hình đã được khôi phục trên main**.
- Special-number baseline cũ: trộn tín hiệu tần suất và gap; trạng thái registry vẫn UNKNOWN, không tự nâng thành production.
- Shadow candidates: long frequency, recent-20 frequency, fixed/adaptive blend và online-logistic shadow. Shadow meta-learner chọn/đánh giá candidate; không tự động promote.
- Baselines: random-uniform ticket, exact hypergeometric và Monte Carlo comparison.
- Statistical audit đã có trong archive:
  - Student-t confidence interval và Bessel correction (n-1);
  - Welford online sample variance;
  - circular Moving Block Bootstrap, mặc định 10.000 replicates;
  - Diebold–Mariano với Newey–West HAC/Bartlett;
  - block sign-flip permutation, mặc định 10.000 replicates;
  - Holm, Bonferroni và Benjamini–Hochberg FDR;
  - Chi-square goodness-of-fit và Runs test.
- Các kết quả này chỉ phục vụ baseline/đánh giá walk-forward hoặc locked holdout. Không chứng minh có lợi thế dự báo bền vững trong một hệ thống ngẫu nhiên.

### 5.3 Thuật toán 3D cũ
- Pooled occurrence rank: tổng hợp mã hợp lệ theo từng sản phẩm, giữ chuỗi ba ký tự.
- Special-prize frequency blend: phương pháp nghiên cứu kết hợp tần suất toàn lịch sử và cửa sổ gần đây theo tỷ lệ 60/40.
- Positional digit feedback: học riêng hàng trăm, hàng chục và hàng đơn vị; phản hồi chỉ dùng forecast đã được chấm từ kỳ trước.
- Online learning V3.2: pool các mã 3D hợp lệ trong từng sản phẩm; dùng Empirical-Bayes prior strength 1, cửa sổ 30/100/300 kỳ, exponential decay (half-life xấp xỉ 41.6 kỳ), trọng số tổng hợp 30% all-history, 20% recent-30, 20% recent-100, 10% recent-300, 20% decay; kết hợp ba method bằng adaptive weights tính từ hits/tested.
- Có Monte Carlo random-control validation và Chi-square uniformity diagnostic; kết quả xếp hạng không được diễn giải như xác suất trúng đã calibration.
- Prospective forecast, feedback ledger, Feature Store, Adaptive Backtest, Special OOS và Adaptive OOS là các luồng riêng; không gộp schema khác ý nghĩa.

### 5.4 Neural Shadow và ABC cũ
- P7 Neural Shadow learner: 4 đầu vào (all-history frequency, recent-20 rate, recent-5 rate, gap) → 1 hidden layer có 6 units → 1 sigmoid output. Nếu đếm input + hidden + output thì là **3 lớp tổng cộng, 1 lớp ẩn**.
- Hyperparameters lịch sử: epochs=4, learningRate=0.04; minimum training history 30 draws; checkpoint theo game và history fingerprint.
- Có 3 instance tách biệt: Mega 6/45, Power 6/55, Lotto 5/35. Report ghi `SHADOW_ONLY`, `promotionAllowed=false`, `productionModelModified=false`.
- ABC registry có 9 descriptor: 3 game × A/B/C, groupSize lần lượt 3/4/5. Descriptor khởi tạo `CREATED_NOT_TRAINED`, `trainingRuns=0`, `eligibleForEnsemble=false`, `productionModel=false`. Đây là 9 định danh thực nghiệm, không phải 9 model đã huấn luyện.
- P7 Shadow và ABC không được coi là model production; phải giữ cách ly cho đến khi có acceptance gate riêng.

## 6. Hạng mục nâng cấp dang dở đã xác minh ở source cũ
Các mục sau được kiểm tra trên A1 candidate archive và tài liệu audit D5; không được mặc định rằng chúng đã tồn tại trên main hiện tại.

| Mã | Hạng mục | Kết quả trên A1 reference |
|---|---|---|
| D5-01 | Một migration entry cho prospective dùng chung foreground và P8 | **Chưa hoàn tất** — migration call được thấy ở P8; foreground path không gọi cùng entry boundary |
| D5-02 | Một repository chuẩn cho prospective read/write | **Chưa hoàn tất** — còn nhiều adapters/lambdas, chưa có một repository abstraction duy nhất |
| D5-03 | Semantic row validators cho từng loại Backtest/OOS | **Chưa hoàn tất** — reader kiểm tra JSON array/object cơ bản, chưa kiểm đủ identity/result/prediction/frozen-weight/pipelineRunId trên từng row |
| D5-04 | Đồng nhất verified-receipt admission cho Manual Adaptive Backtest và Pipeline Adaptive OOS | **Chưa hoàn tất trong candidate đã kiểm tra** — Pipeline lọc receipt-eligible trước; manual `toValidDraws` chưa áp dụng cùng gate. Contract decision cũ yêu cầu parity, không được làm yếu Pipeline gate |
| D5-05 | Lưu source-history fingerprint trong Feature Store | **Đã có trong A1 reference** — optional `sourceHistorySha256`, giữ khả năng đọc store legacy; cần kiểm chứng lại nếu port sang architecture mới |
| ABC Replay | Journal durability, read-after-write, retention, recovery/quarantine, production caller | **BLOCKED / SHADOW_ONLY** — chưa đủ bằng chứng để bật hoặc đưa vào production learning |

Các mục D5-01 đến D5-04 là backlog cần được tái kiểm toán và hoàn thiện khi tái áp dụng. D5-05 là cải tiến đã có trên archive cũ nhưng chưa được đưa vào canonical main hiện tại. ABC Replay tiếp tục bị khóa ở shadow-only.

## 7. Kết luận kiểm toán và thứ tự tiếp tục
### Kết luận
1. **Main hiện tại chưa có AI manager tổng thể hoặc ba Game Managers.** `AppContainer` chỉ là composition root; cần xây tầng quản lý thật sau khi xác định contract.
2. **Neural network trên main hiện tại: chưa được cấu hình/bật.** P7 cũ là một MLP shadow 3 lớp tổng, 1 hidden layer; không phải network production.
3. Registry cũ có 19 descriptors nhưng chỉ một entry được đánh dấu productionEligible; phần lớn là baseline, shadow, research, learner, utility hoặc metadata.
4. Các engine 6 số, 3D V3.2, statistical audit, P7 shadow và ABC cần được phục hồi có chọn lọc; không thể copy nguyên archive cũ vì có code/test/data adapters không đáp ứng chính sách nguồn mới.
5. Không được kích hoạt trainer hoặc promotion chỉ vì đã có checkpoint/receipt storage.

### Thứ tự đề xuất — tuần tự trên main
1. Chốt contract cho Global Supervisor và ba Game Managers như Mục 4; quản lý riêng data/model/weights/receipt/checkpoint từng product và slot.
2. Lập nguồn thuần algorithm inventory + dependency map; cách ly hoàn toàn adapters/fixtures/workflows nguồn cũ bị loại trừ.
3. Phục hồi 6-number algorithm family và statistical baselines bằng input contract mới; parity test trên synthetic fixtures và approved-source verified snapshots.
4. Phục hồi 3D V3.2, positional feedback, prospective, Feature Store, Adaptive Backtest và OOS; bảo toàn chuỗi mã 3 chữ số, product separation và no-future-leakage.
5. Hoàn thành D5-01 đến D5-04; giữ D5-05 compatibility; ABC Replay vẫn shadow-only cho đến khi hoàn thiện durability/recovery/caller tests.
6. P7 Neural Shadow chỉ được khôi phục ở shadow mode sau audit source/data và checkpoint schema; tuyệt đối không promotion.
7. Chỉ thiết kế/nối production trainer khi các bước trên PASS và có phê duyệt rõ ràng; không đổi model weights hiện hành ngoài phạm vi.

## 8. Bằng chứng và giới hạn
- Canonical code baseline: `07708e2be792cd44ce7a06b5abd1e42696a48530`.
- Android CI #190 và Source Guard #281 đều SUCCESS trên đúng HEAD nêu trên.
- Old A1 archive: CI artifact run #47021274553; inner source SHA-256 nêu tại Mục 5. Không phải canonical code, không được merge/overwrite.
- Kiểm toán source cũ là static inspection đối với archive và D5 audit files; không chạy lại toàn bộ tests của old archive trong tác vụ này.
- CI current main không kiểm tra việc thuật toán cũ đã được migrate; vì các module đó không có trên current main, không được lấy PASS CI hiện tại làm bằng chứng chúng đã được khôi phục.

## 9. Quy ước GitHub Task Log cho mọi tác vụ tiếp theo
Mỗi tác vụ hoàn thành phải append một entry mới vào file này, tối thiểu gồm:
- Task ID + timestamp.
- Baseline HEAD trước khi sửa.
- Phạm vi / file thay đổi / lý do.
- Commit SHA.
- Compile, unit, instrumentation và workflow run ID tương ứng.
- Số file thay đổi và Kotlin source/test counts nếu liên quan.
- PASS / FAIL / NOT RUN / BLOCKED; nêu đúng bằng chứng.
Không gom nhiều tác vụ khác mục tiêu vào một entry; không tạo nhánh hoặc baseline mới để thay thế log.

---

## TASK RECORD — AUDIT-2026-12-04-001
- Baseline: `07708e2be792cd44ce7a06b5abd1e42696a48530`.
- Tác vụ: đọc nguyên tắc, kiểm kê main, đối chiếu AI/algorithm/unfinished work từ A1 reference.
- Application source changed: 0.
- Documentation change: báo cáo audit này.
- Android CI #190: PASS trên baseline code HEAD trước thay đổi tài liệu.
- Clean Source Guard #281: PASS trên baseline code HEAD trước thay đổi tài liệu.
- AI Training / model promotion: NOT RUN / DISABLED.
- Kết luận: audit hoàn tất; implementation backlog được ghi ở Mục 7, chưa triển khai trong task này.


---

## TASK RECORD — PRIVATE-ACCESS-2026-12-04-002
- Timestamp: 04/12/2026 (Asia/Ho_Chi_Minh).
- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`.
- Baseline HEAD before this record: `f9b4949629244107c804287a253269099c053419`.
- User request: establish Private GitHub access for both ChatGPT and LOTOSI while retaining one repository and one `main` branch.
- Verified repository visibility via GitHub API: **PRIVATE**.
- Verified default branch: **main**.
- Verified ChatGPT GitHub App installation ID `187961163`; repository is included in its installation selection and accessible with `admin/maintain/pull/push/triage` permissions via current connector. Read probe of this task log PASS.
- Verified branch search returned only `main`.
- No repository, branch, credential, app registration, application source, or build configuration was created or changed by this verification.
- ChatGPT Private access: **PASS (read/write verified)**.
- LOTOSI app-specific credential/backend integration: **BLOCKED / NOT CONFIGURED**. Available GitHub connector actions cannot register a new GitHub App, generate its private key, create repository Actions secrets, or change repository visibility. Do not embed a PAT, GitHub App private key, or long-lived token in the Android APK. LOTOSI requires a separate GitHub App identity and a trusted backend/service to hold its private key and mint short-lived installation tokens, or another approved secure server-side broker.
- Android compile/unit/instrumentation: **NOT RUN** (no application source changed).
- Clean Source Guard for documentation-only commit: to be checked after commit.
- Next user-side prerequisite: register a LOTOSI GitHub App restricted to this single repository, with Contents read/write and Metadata read; grant Actions/Workflows only if the app must operate CI. Store its private key in a backend secret manager, not in the APK or repository.


---

## TASK RECORD — LOTOSI-GITHUB-APP-INSTALL-2026-12-04-003
- Timestamp: 04/12/2026 (Asia/Ho_Chi_Minh).
- Baseline HEAD before this record: `f9b69f42641824d3deab0f1d180304c8b9b2aa06`.
- GitHub App: `LOTOSI Private Connector`; App ID `6057155` (based on owner-provided screenshot).
- Installation evidence: owner-provided GitHub installation page shows app installed successfully for account `kiadrivermyhome`.
- Repository selection: **Only select repositories**; exactly one selected repository shown: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`.
- Installed permissions shown: read access to Actions and Metadata; read/write access to code and workflows.
- Repository visibility re-verified through GitHub API as **PRIVATE**; default branch remains `main`; connector read/write permissions remain available.
- Installation ID: **NOT YET CAPTURED** from the installation URL or installation details.
- Private Key: **NOT VERIFIED**. Earlier Credentials screenshot showed 0 key pairs before the installation step; user must check Credentials → Key pairs and generate a key if still absent. Never upload the PEM to chat, repository, or APK.
- ChatGPT access to Private repository: **PASS** (current connector can read and write the task log).
- LOTOSI runtime access: **BLOCKED / NOT YET INTEGRATED**. The newly registered app does not by itself give the Android application safe credentials. Requires server-side credential storage and short-lived installation-token issuance; the PEM must not be packaged in the Android APK.
- Source files changed: 0. Application code changed: 0.
- Android compile/unit/instrumentation: **NOT RUN** (no app source change).
- Next steps: (1) verify/generate App Private Key; (2) capture Installation ID from the installation page URL/details; (3) select a trusted backend/secret manager and implement short-lived token broker; (4) test read/write against this single private repository; (5) record each completed action and CI evidence here.


---

## TASK RECORD — MGMT-TOPOLOGY-2026-12-04-004
- Timestamp: 04/12/2026 (Asia/Ho_Chi_Minh).
- Baseline before code changes: `f2e6789c65c85173bc4eae775e5d7e115bf08bc7`.
- Code HEAD under Android CI: `301df040d01761f7c6b475850a8b5c622269acaf`.
- Documentation handoff update: `6e452807427f7166eff5646bfa2456fe3db7652c`.
- User scope: implement one overall LOTOSI management layer and three game managers; preserve one repository and one `main`.
- Files:
  - Added `app/src/main/java/com/lotosi/app/domain/LOTOSIManagementTopology.kt`.
  - Added `app/src/test/java/com/lotosi/app/domain/LOTOSIManagementTopologyTest.kt`.
  - Modified `app/src/main/java/com/lotosi/app/AppContainer.kt`.
  - Updated `docs/handoff/LOTOSI_MASTER_HANDOFF_NEXT_CHAT_2026-12-04.md`.
- Code routing:
  - One `LOTOSI_GLOBAL_SUPERVISOR`.
  - `SIX_NUMBER_MANAGER`: Power 6/55 + Mega 6/45; separate pools and model IDs `AI_POWER` / `AI_MEGA`.
  - `LOTTO_5_35_MANAGER`: Lotto 5/35; preserves `DAY_13` and `NIGHT_21` in the route.
  - `THREE_DIGIT_MANAGER`: Max 3D + Max 3D Pro; separate pools and model IDs `AI_MAX3D` / `AI_MAX3D_PRO`.
  - Current five catalog products must be assigned exactly once; product model IDs must be unique; pool IDs must match canonical pools. `3D_PLUS` remains unrouteable until it has a verified Product ID/schema/schedule/source contract.
- Scope boundary: deterministic management/routing layer only. It does not contain production predictors, training executors, monitor agents, forecast logic or autonomous model changes. Production neural trainer remains disabled.
- No lottery prediction algorithm, AI weight, training input, source policy, 2-of-3 quorum, schedule, historical record or pipeline stage was changed. No credentials or separate GitHub App linking were performed.
- Unit tests added: 6 topology tests. GitHub Android CI steps: Android API 30+ verification **PASS**; Kotlin compilation **PASS**; unit-test step **PASS**; Debug APK build **PASS**; KVM setup **PASS**.
- Clean Source Guard run `47330357482` on code HEAD `301df...`: **SUCCESS**. Clean Source Guard run `47330887980` on documentation commit `6e452...`: **SUCCESS**.
- Android CI run `47330357443` on exact code HEAD `301df...`: Android API 35 instrumentation step was **IN_PROGRESS** at log time; workflow overall conclusion not yet available. Do not mark full Android CI PASS until the run concludes.
- Inventory at code HEAD: 99 tracked files; 38 production Kotlin files; 24 unit-test Kotlin files; 2 instrumentation-test Kotlin files.
- Branch inventory: exactly `main`; repository remains **Private**.
- Overall status: **IMPLEMENTATION + UNIT TESTS PASS; FULL ANDROID ACCEPTANCE BLOCKED/PENDING INSTRUMENTATION RESULT**.


---

## TASK RECORD — LATEST-DRAW-DISCOVERY-DASHBOARD-2026-12-04-005
- Timestamp: 04/12/2026 (Asia/Ho_Chi_Minh).
- Baseline before this task: `14ba4d07abca524345eff5b61e7e5720a2a2f988`.
- Application code HEAD under current Android CI: `d60fe26ff364f76225965b9cda733fa8c924f3ea`.
- Repository remains Private; only branch found: `main`.
- Files changed (11):
  - Modified `app/src/main/java/com/lotosi/app/AppContainer.kt`
  - Modified `app/src/main/java/com/lotosi/app/MainActivity.kt`
  - Modified `app/src/main/java/com/lotosi/app/data/HttpPrimarySourceAdapter.kt`
  - Added `app/src/main/java/com/lotosi/app/data/LatestDrawDiscoveryCoordinator.kt`
  - Modified `app/src/main/java/com/lotosi/app/data/PrimarySourceAdapter.kt`
  - Modified `app/src/main/java/com/lotosi/app/data/PrimarySourceHtmlParser.kt`
  - Modified `app/src/main/java/com/lotosi/app/presentation/DashboardUiState.kt`
  - Modified `app/src/main/java/com/lotosi/app/presentation/DashboardViewModel.kt`
  - Modified `app/src/main/java/com/lotosi/app/presentation/DashboardViewModelFactory.kt`
  - Added `app/src/test/java/com/lotosi/app/data/LatestDrawDiscoveryCoordinatorTest.kt`
  - Modified `app/src/test/java/com/lotosi/app/data/PrimarySourceHtmlParserTest.kt`
- Discovery contract:
  - Uses date-scoped endpoints per active primary source, Product ID, date and slot.
  - Parses provider draw ID/date/slot and requires an exact draw time published in the provider page and within the configured slot window. The schedule window is never invented as an exact timestamp.
  - Probes the three active primary providers concurrently.
  - Scans older scheduled dates only when all three providers explicitly return NOT_PUBLISHED for the current date.
  - Any newer observation, invalid capture, or transport failure closes the frontier; an older 2/3 quorum cannot replace a newer uncertain draw.
  - 2-of-3 is evaluated only for one exact product/draw/date/time/slot identity.
- Dashboard:
  - Displays one row per Product ID and slot; Lotto 13:00 and 21:00 remain independent rows.
  - "Tìm kỳ quay mới nhất" invokes discovery only.
  - The separate "Xác minh lại và cập nhật lịch sử" action is visible only for a QUORUM_TRUE candidate. It invokes ManualRefreshCoordinator, which re-fetches evidence and repeats the admission checks before canonical history write.
  - Discovery does not write canonical history and does not call AI Training.
- Tests added: 2 parser discovery tests + 4 coordinator frontier/fallback tests. Existing domain discovery tests remain unchanged.
- No algorithm, model weights, training data, production trainer, source quorum, product catalog, product schedule, or 3D+ contract changed. No excluded source adapter/data/fixture/workflow was added. No training was triggered.
- Code diff from prior task baseline: 11 files changed; 2 files added; 9 files modified.
- Inventory at code HEAD: 101 tracked files; 39 Kotlin production files; 25 Kotlin unit-test files; 2 Kotlin instrumentation-test files.
- Clean Source Guard run `47332796083` on code HEAD `d60fe26...`: **SUCCESS**.
- Android CI run `47332796110` on exact code HEAD `d60fe26...`:
  - Android API 30+ verification: **PASS**.
  - Kotlin compilation: **PASS**.
  - Unit test job: **PASS**.
  - Debug APK build: **PASS**.
  - KVM setup: **PASS**.
  - Android API 35 instrumentation: **IN_PROGRESS** at log time; workflow overall conclusion not yet available.
- Overall status: **DISCOVERY + DASHBOARD IMPLEMENTED; COMPILE/UNIT/APK/SOURCE GUARD PASS; FULL ANDROID ACCEPTANCE PENDING INSTRUMENTATION**.
- Important runtime gate: providers that do not publish an exact draw time will yield INVALID/PENDING rather than an assumed 18:00 timestamp. This preserves exact identity and prevents unsafe canonical writes.


---

## TASK RECORD — SOURCE-IDENTITY-AND-TIMESTAMP-AUDIT-2026-12-04-006
- Timestamp: 04/12/2026 (Asia/Ho_Chi_Minh).
- Code baseline before this task: `2701c376f2f1d0561014a2bf4702fa17787c8791`.
- Code HEAD under current Android CI: `9f693c2667565060a0e3d430efc6f8119bd488ab`.
- Repository remains Private; only branch is `main`.
- Raw evidence independently re-verified:
  - Workflow capture run `47292014971`; artifact ID `15820540586`.
  - Downloaded archive: `LOTOSI_Historical_Raw_Capture_47.zip`.
  - ZIP SHA-256: `42f38224c51e221d338ebd8bea541ad4728abd11877664496849596cbc9d381e`.
  - ZIP CRC: PASS; 48 members (manifest + 47 response bodies).
  - Manifest: 47/47 responses HTTP 200, content-type HTML, body byte counts and SHA-256 values independently matched.
  - Capture range: 27/11–03/12/2026. Inventory: XSKT 21 responses; Minh Chính 7; Minh Ngọc 19.
- Historical source quorum evidence already documented in `docs/source-audit/HISTORICAL_PRODUCT_QUORUM_AUDIT_2026-12-04.md`:
  - Lotto 5/35: 14/14 daily slots have matching 2-of-3. Minh Chính + Minh Ngọc agree 14/14; XSKT is missing on both 29/11 sessions and remains explicitly missing.
  - Mega/Power/Max 3D/Max 3D Pro: 12/12 scheduled product draws have 2-of-3 payload quorum TRUE. Eleven are 3/3; Mega #01595 on 29/11 is 2/3 with XSKT missing.
  - Max 3D prize mapping checked across three draw identities and all three sources.
  - This remains offline historical source-quorum evidence, not Training Admission, not a live current-draw guarantee and not proof of long-term selector stability.
- Timestamp semantic correction:
  - Across the three provider DOMs, the stable shared draw identity is Product ID + canonical Draw ID + local draw date + configured slot.
  - Provider pages do not consistently publish a precise draw clock for evening products; page `dateModified` is page metadata, not the lottery draw clock.
  - Do not require an invented/assumed actual timestamp and do not treat `dateModified` as draw time.
  - `DrawIdentity.drawAt` remains for compatibility with ordering/storage/chronology, but now carries a deterministic slot anchor from the catalog's `DrawSlot.windowStart`. This is a canonical identity anchor only, not an assertion of actual broadcast time. `SourceObservation.retrievedAt` retains the actual response retrieval time.
  - Lotto 5/35 still requires the source to label the distinct `DAY_13` or `NIGHT_21` slot. The anchor equals 13:00 or 21:00 local for those explicitly identified sessions.
- Code changes (4 files):
  - Modified `app/src/main/java/com/lotosi/app/data/PrimarySourceHtmlParser.kt`: removed unsupported exact-time requirement for non-Lotto discovery; derive canonical slot anchor from catalog only after exact Product ID/date/slot/Draw ID are parsed; parser metadata now `approved-html-dom-v2`.
  - Modified `app/src/main/java/com/lotosi/app/domain/DrawVerification.kt`: documented `drawAt` as a canonical slot anchor, not source-published clock time.
  - Modified `app/src/test/java/com/lotosi/app/data/PrimarySourceHtmlParserTest.kt`: verifies XSKT, Minh Chính and Minh Ngọc resolve the same Mega identity when precise evening clock is absent; keeps Lotto sessions separate.
  - Modified `app/src/test/java/com/lotosi/app/data/PrimarySourceCapturedDomFixtureTest.kt`: parser v2 provenance and 18 date-scoped discovery cases across three providers and five products.
- No result values, draw IDs, product schedules, source quorum, historical rows, prediction algorithms, model weights, training data, or neural-training state changed.
- CI on code HEAD `9f693c2...`:
  - Clean Source Guard run `47334707352`: **SUCCESS**.
  - Android CI run `47334707372`: Android API 30+ verification **PASS**; Kotlin compilation **PASS**; unit tests **PASS**; Debug APK build **PASS**; KVM setup **PASS**; Android API 35 instrumentation was **IN_PROGRESS** at report time.
- Inventory at code HEAD remains: 101 tracked files; 39 Kotlin production; 25 Kotlin unit tests; 2 instrumentation test files.
- Overall status: **RAW CAPTURE INTEGRITY + HISTORICAL QUORUM AUDIT PASS; IDENTITY NORMALIZATION IMPLEMENTED; COMPILE/UNIT/APK PASS; FULL ANDROID ACCEPTANCE PENDING API 35 INSTRUMENTATION**.

---

## TASK RECORD — TWO-OF-THREE-ADAPTER-OPTIONALITY-2026-12-04-007
- Timestamp: 04/12/2026 (Asia/Ho_Chi_Minh).
- Baseline HEAD before code change: `48e1a6a674b98ed1face0418f2de906de57296a5`.
- Code commit on canonical `main`: `b28eba28d3fbaff55149e2397715db4c1ca8973a`.
- User decision implemented: exactly two matching observations from the fixed three-source approved set are sufficient for verification `TRUE`; a third source response is not required.
- Implementation:
  - Added shared `PrimarySource.MINIMUM_PRIMARY_QUORUM = 2`; verifier and Training Admission use this single threshold.
  - Discovery accepts any two or three unique adapters from the approved active trio. Manual Refresh uses the same rule.
  - An active source without a configured adapter is explicitly recorded as `UNAVAILABLE: adapter not configured`; it is never represented as `NOT_PUBLISHED`.
  - A missing source cannot authorize older-date fallback. With two configured sources, both must explicitly return NOT_PUBLISHED and the missing third still keeps the newest-date frontier uncertain; with two matching captures, Discovery returns `QUORUM_TRUE`.
  - Manual Refresh records the absent provider in the reconciliation audit and can save only when the two matching sources independently pass raw-evidence, payload, provenance, SHA-256 and chronology validation.
- Files changed in code commit: 8 total (5 production Kotlin, 2 Kotlin unit-test files, 1 source-policy document).
- Regression tests added: Discovery accepts two configured matching adapters; missing third adapter does not count as NOT_PUBLISHED or permit older-date fallback; Manual Refresh saves with two configured matching adapters and records the third as unavailable.
- Repository inventory after code commit: 101 tracked files; 39 Kotlin production files; 25 Kotlin unit-test files; 2 Kotlin instrumentation-test files.
- Branch inventory: only `main`. Repository remains **Private**.
- Clean Source Guard run `47337440706`: **SUCCESS** on commit `b28eba2...`.
- Android CI run `47337440503`: **IN_PROGRESS** when this record was written. Do not mark compile/unit/API 35 instrumentation PASS until the workflow reports its final result.
- Prediction algorithms, model weights, historical results, source trio, schedule, database schema and training code were not changed. Neural training was not run or enabled.
- Overall status at record time: **2/3 policy implementation committed; Source Guard PASS; Android CI PENDING**.


---

## TASK RECORD — LOCKED-2-OF-3-QUORUM-2026-12-04-008
- User instruction: hard-lock the rule that any two matching independent sources from the fixed three approved sources produce verification `TRUE`; the threshold must not be changed.
- Canonical baseline before this lock commit: `b39d901b25ea4fba56e3a962aedee2017208f6fa`.
- Lock implementation:
  - `PrimarySource.MINIMUM_PRIMARY_QUORUM` remains literal integer `2`.
  - Added a unit test asserting the threshold is exactly 2.
  - Added a release-blocking CI Source Guard step that rejects any threshold change and verifies that both Draw Verification and Training Admission consume the locked constant.
  - Updated canonical policy to prohibit changing, configuring, lowering or raising the threshold.
- 2-of-3 means two distinct approved providers agree on exact canonical draw identity and normalized result. Third provider is optional; disagreement is preserved for audit but cannot veto a matching pair.
- `TRUE` is quorum status only; schema, raw evidence/provenance, SHA-256 and chronology remain separate Training Admission gates.
- No algorithm, weights, training dataset, history schema or product schedule changed. Training was not run.
- CI for this lock commit must pass the new Source Guard and Android unit tests before acceptance.


## HANDOFF + CONTINUATION UPDATE — 04/12/2026
- Đã lưu handoff mới nhất: `HANDOFF/LOTOSI_HANDOFF_LATEST_2026-12-04.md`.
- Đã lưu báo cáo audit đầy đủ: `docs/source-audit/LOTOSI_FULL_PROJECT_AUDIT_2026-12-04.md`.
- Handoff ngày 03/12 ghi XoSo.xyz và trạng thái repository chưa có Android source là snapshot lịch sử; trạng thái hiện tại dùng active trio XSKT.com.vn, Minh Chính, Xổ Số Minh Ngọc.
- Baseline trước các commit tài liệu: `3cde0cb6601b566e47c905152d12e344a443289e`.
- Source Guard #47342079670 SUCCESS trên baseline. Android CI #47341879236 SUCCESS trên commit `358fc3c...`; app/Kotlin source không thay đổi trong commit sửa workflow tiếp theo.
- GitHub trả `main.protected=false`; chưa bật được protection qua connector trong phiên này. Chủ repo cần bật Branch Protection/Ruleset, required checks, cấm force-push và xóa nhánh.
- Không thay đổi app source, thuật toán, weights, training data hoặc production pipeline. Không kích hoạt AI Training.
- Tiếp tục G0 governance/docs, sau đó G1 raw live capture và xác minh ingestion cho 5 sản phẩm/6 slots. Test mới cho các commit tài liệu: NOT RUN.
- Số file Kotlin thay đổi: 0 production, 0 test. Chỉ thay đổi tài liệu.


## G0 DOCUMENTATION CLEANUP — 04/12/2026
- Đã đánh dấu `HANDOFF/LOTOSI_CHAT_HANDOFF_2026-12-03_TRI_SOURCE.md` là SUPERSEDED do ghi XoSo.xyz và số liệu trạng thái cũ; liên kết tới handoff mới nhất và SOURCE_POLICY.
- Handoff mới nhất đã bổ sung tham chiếu commit supersede.
- Commit supersede: `98ff1de40d6c1d16453898accdc3562ed49faec3`.
- Không sửa Kotlin/app source, workflow, algorithm, weights hoặc training data. Test ứng dụng: NOT RUN (documentation-only).
- G0 còn BLOCKED ở Branch Protection: GitHub API cho biết `main.protected=false`; connector hiện tại không có quyền/thao tác ghi admin. Chủ repository phải bật Ruleset/Branch Protection trong Settings.
- G1 chưa bắt đầu triển khai parser mới; phải có raw HTTP capture hợp lệ trước khi sửa adapter/parser.


---

## TASK RECORD — G1-RAW-CAPTURE-PROVENANCE-2026-12-04-009
- Timestamp: 04/12/2026 (Asia/Ho_Chi_Minh).
- Baseline trước capture workflow update: `3cf7b861150148f8c2c4c14da804388ddd50f90f`.
- Commits:
  - `c99d9f15bb1e3b1ba291d320916102ccc916d5c0`: cập nhật `.github/workflows/source-raw-capture.yml` và `.github/workflows/source-history-capture.yml`.
  - `13280620950072266fc96d34baccb5046bc72717`: sửa historical Lotto test để ghi nhận XSKT thiếu raw result block là missing evidence; không lấy dữ liệu từ nguồn khác hoặc artifact cũ.
- Raw capture workflow #47349372203: **SUCCESS**, artifact ID `15848292444`; 7/7 response HTTP 200. ZIP SHA-256: `494ccad20fc2f7bef0cd269039eda3a734d34a43b6b68906a766174eeeb502b4`. CRC, byte counts và body SHA-256 khớp manifest 7/7.
- Historical capture workflow #47350201649: **SUCCESS**, artifact ID `15849747385`; 47/47 response HTTP 200. ZIP SHA-256: `37ea553e580576cc6ad7e47aa08078d6c2244aed9c22dbe8a78c0922c44b2079`. CRC, byte counts và body SHA-256 khớp manifest 47/47.
- Manifest capture mới giữ: requested URL, final URL, HTTP status, content type, response headers theo allowlist không nhạy cảm, retrieved-at epoch/UTC, body byte count và SHA-256. Cookie/auth headers bị loại trừ. `parserVersion=null` và `parserStatus=NOT_APPLIED_RAW_CAPTURE_ONLY` được ghi rõ để không giả nhận parser đã chạy ở bước research capture.
- Historical Lotto: **244/244 contract checks PASS**. Hai slot 13:00/21:00 được kiểm định riêng.
- Historical product quorum: **12/12 identity PASS** với exact 2-of-3. Mega #01595 ngày 29/11 có Minh Chính + Minh Ngọc khớp; XSKT missing. Các identity còn lại đủ 3 nguồn khớp.
- Đối với 28/11, XSKT daily và direct routes trả HTTP 200 nhưng không có Lotto result block trong raw capture hiện tại. Test đã sửa để giữ trạng thái missing nếu cả hai slot đều vắng mặt; partial evidence, sai draw ID hoặc sai payload vẫn FAIL. Không thay thế dữ liệu thiếu bằng nguồn khác.
- Raw Capture Audit #47350201580: **SUCCESS** (replay reference capture artifact #15805391902): 15 observations, 6 exact-draw identities TRUE, 0 candidate; source disagreement/integrity mutation tests PASS. Đây là research replay, không phải canonical history hoặc Training Admission.
- Clean Source Guard #47350201619: **SUCCESS** trên commit `1328062...`.
- Không ghi canonical history, không tạo Training Receipt, không chạy AI Training. Không sửa kết quả lịch sử, product schedule, quorum, algorithm hoặc weights.

## TASK RECORD — G1-MANUAL-FETCH-PROVENANCE-2026-12-04-010
- Timestamp: 04/12/2026 (Asia/Ho_Chi_Minh).
- Baseline trước code change: `13280620950072266fc96d34baccb5046bc72717`.
- Code commit trên `main`: `56ce2bb5d863705e7b7945ecae725d05cfc7ca2a`.
- Phát hiện: `HttpPrimarySourceAdapter.discover()` đã chuyển HTTP provenance vào parser, nhưng `fetch()` — đường gọi của Manual Refresh — bỏ qua requested URL, response status và response headers.
- Sửa `app/src/main/java/com/lotosi/app/data/HttpPrimarySourceAdapter.kt`: cả fetch và discover đều chuyển requested URL, final URL, HTTP status, allowlisted response headers và retrieved-at đến parser.
- Test:
  - Thêm `app/src/test/java/com/lotosi/app/data/HttpPrimarySourceAdapterTest.kt`: xác minh fetch + discovery giữ đúng raw bytes, SHA-256, parser version, requested/final URL, status, headers và retrieval time.
  - Mở rộng `app/src/test/java/com/lotosi/app/data/ManualRefreshCoordinatorTest.kt`: xác minh Manual Refresh lưu metadata vào immutable evidence và đọc lại đúng giá trị.
- Diff của commit này: 3 tệp; 1 production Kotlin sửa, 2 unit-test Kotlin (1 sửa, 1 thêm). Inventory hiện tại: 137 tree entries; 39 production Kotlin; 26 unit-test Kotlin; 2 instrumentation-test Kotlin. Không tạo nhánh mới.
- Clean Source Guard #47351051943: **SUCCESS** trên exact HEAD `56ce2bb...`.
- Android CI #47351051864: API 30+ verification **PASS**; Kotlin compilation **PASS**; unit tests + captured DOM contracts **PASS**; Debug APK **PASS**; KVM **PASS**; Android API 35 SQLite instrumentation **IN_PROGRESS** tại thời điểm ghi log. Chỉ đánh dấu full Android CI PASS khi workflow kết thúc SUCCESS.
- SourceEvidence file format v2 giữ requested URL/final URL/status/headers; reader vẫn hỗ trợ v1. Không đổi SQLite canonical history schema.
- Không đổi 2-of-3, product scope/schedule, lịch sử, predictor, weights, training inputs hoặc production pipeline; AI Training không chạy.
- Repository vẫn Private, default branch `main`, chỉ có nhánh `main`; GitHub báo `main.protected=false`. Branch protection/ruleset vẫn BLOCKED chờ chủ repo bật required checks và cấm force-push/xóa nhánh.

## NEXT G1 GATE
- Chờ Android CI #47351051864 kết thúc và ghi trạng thái instrumentation cuối.
- Tiếp tục kiểm thử live end-to-end trên Android 11+ cho đủ năm sản phẩm/sáu slots; xác minh stale/missing/conflict, discovery frontier, Manual Refresh 2/3 + Training Admission và đúng một canonical row.
- Raw capture research artifact không tự cấp quyền canonical write hoặc AI Training.


---

## TASK RECORD — G1-CURRENT-DATE-AND-LOTTO-SESSION-CAPTURE-2026-12-04-011
- Timestamp: 04/12/2026 (Asia/Ho_Chi_Minh).
- Workflow changes on canonical `main`:
  - `6a6d23190a70e003db9cced6f56105bce16e5a08`: XSKT aggregate URL now follows the current Vietnam local date instead of fixed 03/12; capture manifest records `targetLocalDate` and timezone; sends `Cache-Control: no-cache` and `Pragma: no-cache`.
  - `5345a3c7dd80d7161d89443bbf950b9a6ea5dfcf`: add two dedicated XSKT Lotto routes for `DAY_13` and `NIGHT_21`.
  - `d0ad751452a86496586e79a29db6d4e4f9b5af4b`: add one bounded retry for transient GET transport errors/timeouts; HTTP 4xx is not retried.
- Capture run #47353591806: **FAIL / 8 of 9**, Minh Ngọc Lotto page timed out. Partial artifact was retained; do not count as complete capture.
- Capture retry run #47354036547: **SUCCESS / 9 of 9**; artifact ID `15851302325`.
- Raw artifact independently inspected:
  - ZIP size 198,653 bytes; ZIP CRC **PASS**; 10 members (manifest + 9 bodies).
  - ZIP SHA-256: `586a4edf3f7cb4cf6916f7db3bfba545c1b9c0cd9dcad4b2819313b03c28f31b`.
  - 9/9 responses HTTP 200; 9/9 byte counts and raw body SHA-256 match manifest.
  - Target date `2026-12-04`, timezone `Asia/Ho_Chi_Minh`.
  - XSKT current aggregate response Age=0; direct Lotto 13h Age=150; direct Lotto 21h Age=710. Preserve these headers as source freshness metadata; no claim that HTTP 200 alone proves page freshness.
- Clean Source Guard #47354036483: **SUCCESS** on `d0ad751...`.
- No parser, canonical history, training admission, prediction algorithm or model weight changed in these workflow-only commits.

## TASK RECORD — G1-LIVE-SOURCE-IDENTITY-AUDIT-2026-12-04-012
- Timestamp: 04/12/2026 (Asia/Ho_Chi_Minh).
- Audit report committed: `docs/source-audit/LOTOSI_LIVE_CAPTURE_AUDIT_2026-12-04.md`.
- Report commit: `d1b8ee9449c7e1fa16238428ac9f206a6cc91c58`.
- Raw artifact audited: run #47354036547, artifact #15851302325, ZIP SHA-256 `586a4edf3f7cb4cf6916f7db3bfba545c1b9c0cd9dcad4b2819313b03c28f31b`.
- Exact-identity research findings for 04/12/2026:
  - Lotto 5/35 `#01047`, `DAY_13`: XSKT + Minh Chính match exact draw identity and payload — **TRUE 2/3**; Minh Ngọc page has no matching 13:00 block.
  - Lotto 5/35 `#01048`, `NIGHT_21`: XSKT + Minh Chính + Minh Ngọc match — **TRUE 3/3**.
  - Mega 6/45 `#01597`: Minh Chính + Minh Ngọc match payload `13,23,30,32,33,40` — **TRUE 2/3**.
  - XSKT labels the same payload/date as separate draw ID `#01598`. That one-source identity is **PENDING**; do not merge it with `#01597` even though the payload matches. Investigate provider draw-ID sequence separately.
  - Max 3D `#01167`: all three sources match all four groups exactly — **TRUE 3/3**. Three-digit values such as `047`, `098`, `055` remain strings.
- Summary: four exact current-day identities TRUE; one additional XSKT-only Mega `#01598` remains PENDING.
- Power 6/55 and Max 3D Pro content on the category pages is dated 03/12; excluded from the 04/12 draw-identity quorum as prior-date observations.
- These are manual/raw DOM research findings from SHA-256-verified captures; not evidence of an in-app Manual Refresh write. No canonical history row was written, no Training Receipt was created, and AI Training/Promotion was not run.
- The report commit triggered Clean Source Guard #47354783825: **SUCCESS** on `d1b8ee9...`.

## TASK RECORD — G1-HTTP-CACHE-REVALIDATION-2026-12-04-013
- Timestamp: 04/12/2026 (Asia/Ho_Chi_Minh).
- Baseline before production change: `d0ad751452a86496586e79a29db6d4e4f9b5af4b`.
- Code commit on `main`: `e4715c9a1f2f4e81f49df2ce10d834a82de2238c`.
- Files changed: 2 (1 production Kotlin, 1 Kotlin unit-test file).
- `ApprovedPrimarySourceHttpClient` now sends `Cache-Control: no-cache` and `Pragma: no-cache` on every provider GET/redirect hop, in addition to `useCaches=false`.
- `ApprovedPrimarySourceHttpClientTest` asserts both request headers and that client caching is disabled.
- This is transport/cache-revalidation hardening only. No parser rules, evidence schema, SQLite history schema, quorum, algorithm, weights or training input changed.
- Clean Source Guard #47354611086: **SUCCESS** on exact code commit `e4715c9...`.
- Android CI #47354610906: Android API 30+ verification **PASS**; Kotlin compilation **PASS**; unit tests **PASS**; Debug APK **PASS**; API 35 SQLite instrumentation was **IN_PROGRESS** at the time of this log entry. Do not mark full Android CI PASS until the workflow reports final SUCCESS.
- Inventory before the documentation append: 137 tree entries; 39 production Kotlin; 26 unit-test Kotlin; 2 instrumentation-test Kotlin. One main branch only; repository Private.
- Branch protection remains **BLOCKED**: `main.protected=false`. Owner/admin action is required to enable required checks and disallow force-push/branch deletion.


## TASK RECORD — G1-ANDROID-CI-FINAL-VERIFICATION-2026-12-04-014
- Timestamp: 04/12/2026, Asia/Ho_Chi_Minh.
- Baseline `main` HEAD before documentation update: `464c81a6a553bc458326d808552705a7d272061c`.
- Verified Android CI run [#47354610906](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47354610906), run number 219; exact head commit `e4715c9a1f2f4e81f49df2ce10d834a82de2238c`; final workflow status **completed / SUCCESS**.
- Job `android-tests` (ID `145115702010`) completed successfully. All relevant stages completed successfully, including Android API 30+ verification, Kotlin compilation, unit tests, Debug APK build, KVM setup, Android API 35 SQLite instrumentation, and artifact upload.
- Artifact `LOTOSI-Android-CI-Results`: ID `15851257236`; size 2,522,502 bytes; GitHub SHA-256 digest `8fc2f3b6ae722eb96c48b63b109726f880825b6ab4cedd9d86e623afdf750995`.
- Downloaded artifact independently checked: ZIP CRC **PASS**, 94 members, computed SHA-256 exactly matches GitHub artifact digest.
- JUnit report totals:
  - Unit tests: **168 passed**, 0 failures, 0 errors, 0 skipped (26 XML suites).
  - Android API 35 instrumentation: **11 passed**, 0 failures, 0 errors, 0 skipped.
- Clean Source Guard [#47354611086](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47354611086): **SUCCESS** on exact production code commit `e4715c9...`.
- Clean Source Guard [#47355612451](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47355612451): **SUCCESS** on documentation HEAD `464c81a...`.
- Repository state rechecked: Private; exactly one branch `main`; current HEAD before this documentation entry `464c81a6a553bc458326d808552705a7d272061c`. GitHub branch protection remains **NOT ENABLED** (`main.protected=false`); owner/admin action still required.
- Scope: no additional Kotlin/source changes, no schema/parser/quorum/algorithm/weights/training-input changes. No canonical history writes, Training Receipt, AI Training or Promotion.
- Remaining G1 gate: manual Android 11+ end-to-end Manual Refresh validation across five products/six slots, including stale/missing/conflict handling, 2/3 verification + Training Admission and exactly one canonical row. The Mega `#01597` vs XSKT `#01598` draw-ID discrepancy remains unresolved and must not be merged by matching payload.
- State: Android CI and source guards **PASS**; manual live device validation **NOT RUN**; branch protection **BLOCKED**.


## TASK RECORD — G1-MEGA-DRAW-ID-RECONCILIATION-CORRECTION-2026-12-04-015
- Timestamp: 04/12/2026 (Asia/Ho_Chi_Minh).
- Baseline main HEAD: 27b9fb697e0b4d860ad73db0857a40eed755908f.
- Review type: second-pass byte-level verification of immutable raw evidence; no production code modified.
- Raw capture run #47354036547 / artifact #15851302325; ZIP SHA-256 586a4edf3f7cb4cf6916f7db3bfba545c1b9c0cd9dcad4b2819313b03c28f31b. All nine response bodies match manifest byte counts and SHA-256 (9/9 PASS).
- Exact 04/12 Mega identity from the three raw bodies:
  - XSKT xskt_aggregate.response: draw #01597, result 13 23 30 32 33 40.
  - Minh Chính minhchinh_daily.response: draw #1597, same date and result.
  - Minh Ngọc minhngoc_mega.response: draw #01597, same date and result.
  - Literal 01598 occurrences across all nine .response files: 0.
- Historical cross-check: available XSKT daily captures show Mega #01594 on 27/11 and #01596 on 02/12; #01597 on 04/12 is sequentially consistent.
- **Correction:** the initial research report incorrectly attributed XSKT draw #01598. That conclusion was an inspection error. Final Mega 6/45 04/12 identity is **TRUE 3/3**, not TRUE 2/3 plus a pending #01598. No separate #01598 candidate exists in the captured evidence.
- Corrected report: docs/source-audit/LOTOSI_LIVE_CAPTURE_AUDIT_2026-12-04.md; correction commit 9dbf1a68b2206e80e5be7a66ba39175a81d1d4c7.
- No canonical history write, Training Receipt, AI Training, Production Promotion, schema, schedule, algorithm, weight or training-input change.
- Prior task record 012 (initial raw audit) and task record 014 (initial blocker statement) remain as chronological history; this task record supersedes their pending #01598 conclusion.
- State: raw source identity audit corrected; Mega #01597 TRUE 3/3; on-device Manual Refresh acceptance remains NOT RUN; branch protection remains BLOCKED.


## TASK RECORD — G1-MANUAL-REFRESH-SQLITE-INTEGRATION-2026-12-04-016
- Timestamp: 04/12/2026 (Asia/Ho_Chi_Minh).
- Baseline main HEAD before test addition: 0b03f1987c54bfb32a89825ec2334526edb12bb3.
- Added exactly one test file: `app/src/androidTest/java/com/lotosi/app/data/ManualRefreshSqliteIntegrationTest.kt` (327 lines; 3 instrumentation tests). No production Kotlin, schema, workflow, algorithm, weight or training input changed.
- Code/test commit: `3e2a159467d6cec68e34266c52a85fda2671c385`.
- Test coverage: full ManualRefreshCoordinator -> immutable evidence -> production Training Admission -> reconciliation audit -> real Android SQLite chain using deterministic fixture adapters; success for six draw identities across five products (including separate Lotto DAY_13/NIGHT_21); three-provider conflict remains audit-only; retrieved-at timestamp before drawAt is rejected by chronology admission with no canonical write.
- Android CI [#47358281970](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47358281970): **SUCCESS** on exact code commit `3e2a159...`; all steps completed including Android API 30+ verification, Kotlin compile, unit tests, Debug APK, Android API 35 SQLite instrumentation, and report upload.
- Results from downloaded JUnit XML: **168/168 unit tests PASS** (26 XML suites); **14/14 API 35 instrumentation tests PASS** (including all 3 new integration cases); failures=0, errors=0, skipped=0.
- CI artifact `LOTOSI-Android-CI-Results`, ID `15852154547`, size 2,481,622 bytes; GitHub SHA-256 `9ddf6e6f5c6f09261c1b1add29cfbcff944b0f685d9f9f830763495dcfa0cf98`. Downloaded ZIP: CRC PASS, 98 members; computed SHA-256 exactly matches artifact digest.
- Clean Source Guard [#47358282101](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47358282101): **SUCCESS** on code commit.
- Important test boundary: the `staleAgreeingEvidence...` fixture tests chronology rejection when retrievedAt predates drawAt. It does **not** prove enforcement of a maximum HTTP Age/cache freshness threshold. HTTP client requests no-cache and preserves Age response metadata, but no maximum-age threshold is defined in SOURCE_POLICY.md; do not invent one without an approved policy decision.
- Manual on-device refresh against live sources remains **NOT RUN**. CI fixture tests are not live provider acceptance and do not authorize writing captured research rows to canonical production history. No Training Receipt, AI Training or Production Promotion occurred.
- Repository remains one branch `main`; protection remains disabled (`main.protected=false`) and requires owner/admin configuration.
- State: code CI + Source Guard PASS; six identity SQLite integration scenarios and conflict/chronology negative cases PASS; real-device/live-provider acceptance NOT RUN; stale HTTP Age threshold BLOCKED pending a defined policy.

## TASK RECORD — G0-BINARY-SAFE-SOURCE-GUARD-2026-12-04-017
- Timestamp: 04/12/2026, Asia/Ho_Chi_Minh.
- Baseline `main` HEAD: `c443ff027c38a816591cf040b46b4759505acb83`.
- Purpose: close the Source Guard coverage gap for binary fixtures and explicit data-admission paths; no changes to source roster, quorum, product schema, schedules, prediction logic, AI weights, training inputs or production history.
- Commits on the single canonical `main`:
  - `5051b821a3513c47995fb2f7c57f8e27bd99ef9c`: add `tools/source-audit/scan_operational_sources.py`.
  - `4a9a6eca9e745eb02d3d9af168838709c6590ceb`: route Clean Source Guard through the binary-safe scanner.
  - `c443ff027c38a816591cf040b46b4759505acb83`: scan the SHA-256-verified extracted provider DOM `.bin` fixture in Android CI before platform/compile/test steps.
- Changed files: exactly 3 (1 new Python scanner; 2 workflow YAML updates). Production Kotlin changed: 0. Kotlin unit-test files changed: 0. Instrumentation-test files changed: 0.
- Scanner behavior: reads operational files as bytes (including binary content); explicitly includes the extracted DOM fixture in Android CI; verifies required Manual Refresh, immutable-evidence, draw-verification and Training Admission paths exist and are non-symlink files; fails closed on missing, unsafe or unreadable paths.
- Clean Source Guard [#47363334728](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47363334728): **SUCCESS** on exact commit `c443ff0...`. Scanner reported 85 files scanned, 0 binary files in the checked-out tree; locked 2-of-3 quorum check PASS; reference-package workflow exclusion PASS.
- Android CI [#47363334577](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47363334577), exact commit `c443ff0...`: extracted-fixture binary scan PASS; API 30+ verification PASS; Kotlin compile PASS; unit tests PASS; Debug APK build PASS; KVM setup PASS. **At this log update, API 35 SQLite instrumentation remains IN_PROGRESS; full Android workflow is not yet marked PASS.**
- Repository inventory at this commit: 140 tree entries, 108 blobs, 39 production Kotlin, 26 unit-test Kotlin, 3 instrumentation-test Kotlin. Exactly one branch: `main`.
- Earlier Age-metadata test commit `6a92f048745d888a4e42b1b75f05ee113fff9912` has separate full CI evidence: Android CI #47360417917 SUCCESS (168/168 unit, 14/14 API 35 instrumentation); Source Guard #47360417870 SUCCESS. That is not a substitute for the final result of #47363334577.
- Remaining governance / acceptance gates: branch protection requires owner/admin action in GitHub Settings; maximum HTTP Age/cache-freshness threshold remains undefined and must not be invented; physical-device Android 11+ live-provider Manual Refresh acceptance remains NOT RUN. No research capture was written into canonical history; no Training Receipt, AI Training or Production Promotion occurred.
- State: binary-safe scanner and Source Guard **PASS**; extracted fixture scan and Android build/test stages listed above **PASS**; current Android workflow final instrumentation **IN_PROGRESS at handoff**; live-device G1 acceptance **NOT RUN**.
## TASK RECORD — G0-BINARY-SAFE-SOURCE-GUARD-FINAL-CI-2026-12-04-018
- Timestamp: 04/12/2026 (Asia/Ho_Chi_Minh).
- Final implementation under test: `c443ff027c38a816591cf040b46b4759505acb83`.
- Android CI [#47363334577](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47363334577): **SUCCESS**; all 24 workflow steps completed successfully, including SHA-256 verified raw-capture extraction, binary fixture/admission-path scan, Android API 30+ verification, Kotlin compile, unit tests, Debug APK, KVM and SQLite instrumentation on API 35.
- JUnit XML independently inspected from artifact: **168/168 unit tests PASS** (26 XML suites) and **14/14 Android API 35 instrumentation PASS** (1 XML suite); total **182/182 PASS**, failures=0, errors=0, skipped=0.
- Artifact `LOTOSI-Android-CI-Results`: ID `15855953253`; size 2,504,741 bytes; SHA-256 `c318f1685542698c87e8476eb1cb041a986a802a09dda5466a8064f1c389a26f`. Downloaded ZIP CRC PASS, 98 members; local SHA-256 exactly matches GitHub digest.
- Debug APK extracted from the same artifact: `outputs/apk/debug/app-debug.apk`; 6,536,604 bytes; SHA-256 `7d81ef21e9d97d3fed4c1115b22524ea29a477046cbe5ee46f829d0856bad6b6`.
- Source Guard #47363334728: SUCCESS on implementation commit `c443ff0...`; latest documentation Source Guard #47364123894: SUCCESS on handoff HEAD `321ec0d...`.
- Repository still has exactly one branch, `main`. Source inventory at implementation HEAD: 140 tree entries, 108 blobs; 39 production Kotlin, 26 unit-test Kotlin, 3 instrumentation-test Kotlin.
- This proves fixture-based emulator/SQLite integration only. It does **not** prove physical-device live-provider acceptance. User-device Android 11+ Manual Refresh remains NOT RUN.
- HTTP `Age` is preserved through HTTP client -> parser adapter -> immutable evidence and is covered by tests. No maximum-age policy exists yet; no age cutoff was guessed or added. Branch protection remains owner/admin action.
- No prediction algorithm, AI weights, production trainer, canonical training input, product schema, source roster, quorum, schedule or production history changed. No AI Training/Promotion and no research-capture canonical write.
- State: G0 binary-safe Source Guard **PASS**; Android CI **182/182 PASS**; G1 physical-device live Manual Refresh **NOT RUN**; HTTP Age maximum threshold **BLOCKED pending approved policy**; branch protection **BLOCKED pending owner/admin**.
## TASK RECORD — G1-DASHBOARD-ANDROID-INSTRUMENTATION-2026-12-04-019
- Timestamp: 04/12/2026 (Asia/Ho_Chi_Minh).
- Baseline tested: `4d2c5cecff412407f9fd000f6477f38ee5564b3f` (single canonical branch `main`).
- Added one Android instrumentation test file: `app/src/androidTest/java/com/lotosi/app/presentation/DashboardLaunchInstrumentationTest.kt` (80 lines). No production Kotlin or existing tests were changed.
- Test verifies dashboard launch, all five product labels, four evening sessions, independent Lotto `DAY_13` and `NIGHT_21` rows, six discovery buttons, initial no-check state, and absence of the history-update button before exact 2-of-3 discovery. It does not press discovery buttons, perform network calls or write canonical history.
- Clean Source Guard [#47365499605](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47365499605): **SUCCESS** on exact test commit.
- Android CI [#47365499659](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47365499659): **SUCCESS**, all workflow steps completed, including verified raw capture extraction, binary-safe fixture scan, API 30+, Kotlin compile, unit tests, APK build and SQLite/API 35 instrumentation.
- Downloaded and independently inspected CI JUnit XML: **168/168 Unit PASS**; **15/15 API 35 instrumentation PASS** (including `DashboardLaunchInstrumentationTest.dashboardLaunchesWithFiveProductsAndSixIndependentSessions`); total **183/183 PASS**; failures=0, errors=0, skipped=0.
- Artifact ID `15856832092`; name `LOTOSI-Android-CI-Results`; size 2,521,914 bytes; SHA-256 `b50be925280351c11213bf7f0949acaf7008454089fcc0cca65b18e057ef1e08`. Downloaded ZIP CRC PASS; 101 entries; local SHA-256 matches GitHub artifact digest.
- Debug APK extracted from this run: `LOTOSI-debug-4d2c5ce.apk`; size 6,536,604 bytes; SHA-256 `55bfe7338640f4387a72004cd425fcbe1632194351ff725eb1ceb1eda5955ce7`.
- Source tree inventory at tested commit: 142 tree entries, 109 blobs, 39 production Kotlin files, 26 unit-test Kotlin files, 4 instrumentation Kotlin files. Exactly one branch: `main`.
- Acceptance boundary: dashboard emulator launch test PASS does not constitute physical-device live-provider Manual Refresh acceptance. G1 real device test remains NOT RUN. HTTP maximum Age threshold remains undefined and is not guessed. No canonical research-capture write, Training Receipt, AI Training or Promotion occurred.
- Branch-protection notice: the current GitHub Private repository displays a warning that these branch rules are not enforced until the repository is moved to a GitHub Team or Enterprise organization account. Therefore `main` remains unprotected in practice; owner/admin must resolve plan/organization eligibility before claiming protection.
- Scope: one added instrumentation test only; production logic, schedules, source set, 2-of-3 quorum, algorithm, weights, training inputs and canonical history unchanged.
- State: dashboard instrumentation + Android CI **PASS 183/183**; Source Guard **PASS**; physical-device/live-provider G1 **NOT RUN**; HTTP Age maximum threshold **BLOCKED**; effective branch protection **BLOCKED by GitHub Private repo plan warning**.
## TASK RECORD — G1-HTTP-AGE-IMMUTABLE-STORAGE-CI-2026-12-04-020
- Tested implementation HEAD: `83803533d874e95f975dc52afeff66b52e8b6caf`.
- Android CI [#47372116245](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47372116245): **SUCCESS**, all 25 workflow steps completed, including SQLite instrumentation on Android API 35 and artifact upload.
- Clean Source Guard [#47372116281](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47372116281): **SUCCESS** on exact tested HEAD.
- Independently inspected artifact ID `15858384814`, size 2,490,316 bytes, SHA-256 `9078cdafd2e3d99ae95c59b783028348973595f9caca72398069c925686df53d`; downloaded ZIP passes CRC (103 entries) and local SHA-256 matches GitHub artifact digest.
- JUnit XML totals: **176/176 Unit PASS** (27 suites) + **15/15 Android API 35 instrumentation PASS** (1 suite) = **191/191 PASS**. Failures=0, errors=0, skipped=0.
- Targeted unit suites: `HttpAgeHeaderValidatorTest` 5/5; `ManualRefreshCoordinatorTest` 11/11; `FileImmutableEvidenceRepositoryTest` 9/9. This covers valid/missing/malformed/duplicate Age parsing, excluding malformed Age captures before quorum/evidence, and direct storage-boundary rejection.
- Debug APK extracted from this exact artifact: `LOTOSI-debug-8380353.apk`; 6,541,304 bytes; SHA-256 `551f660a8c4e0d91d6fcab2dfd25f27204fb7c5acfc4053ed8f37d5aaa97f90a`.
- Source inventory after this tested commit: 144 tree entries, 111 blobs, 40 production Kotlin, 27 unit-test Kotlin, 4 instrumentation Kotlin; only branch `main`.
- HTTP Age maximum freshness threshold is still not defined and was not invented. This change validates syntax only; it does not classify a syntactically valid large Age as stale.
- Physical Android 11+ live-provider Manual Refresh remains **NOT RUN**. Emulator tests use fixture adapters; they do not prove live provider round-trip or device network behavior.
- No canonical research capture write, production history mutation, Training Receipt, AI training, model promotion, prediction algorithm/weights, schedule, source roster or 2-of-3 quorum changes.
- Effective branch protection remains **NOT ACTIVE** because GitHub UI for this Private repository warned rules are not enforced unless moved to a Team/Enterprise organization account. Repository remains Private; do not claim `main` is protected.
- State: G0 binary-safe Source Guard PASS; G1 fixture/emulator pipeline PASS 191/191; G1 physical live-device/provider validation NOT RUN; Age maximum-age policy BLOCKED pending approved threshold; branch protection BLOCKED pending eligible GitHub plan/organization.
## TASK RECORD — G1 POLICY AND PHYSICAL DEVICE ACCEPTANCE CHECKLIST — 2026-12-04-021
- Policy commit: `68bdb9d12c5a5881fe03005798b7cc53d53e62db`.
- Checklist commit: `2be6f0c1b19f3f628411d2d7660a2ba68136f0c1`.
- Updated `SOURCE_POLICY.md` to define HTTP Age syntax semantics: missing is not zero; only one non-negative ASCII decimal value is valid; malformed/duplicate Age cannot contribute to quorum or be persisted; valid Age is retained without overflow/clamping; no maximum-age threshold is invented pending owner approval.
- Added `HANDOFF/G1_PHYSICAL_DEVICE_ACCEPTANCE_2026-12-04.md` with device/build identity, five-product/six-slot checklist, live source evidence fields, positive/negative cases, canonical row count checks and final evidence pack. Checklist status is explicitly **NOT RUN**, not acceptance evidence.
- Android CI #47372116245 on code commit `83803533d874e95f975dc52afeffb66b52e8b6caf`: **SUCCESS**; 176/176 Unit + 15/15 API 35 instrumentation = **191/191 PASS**. Artifact ID `15858384814`, 2,490,316 bytes, SHA-256 `9078cdafd2e3d99ae95c59b783028348973595f9caca72398069c925686df53d`, ZIP CRC PASS 103 entries.
- APK from exact tested artifact: `LOTOSI-debug-8380353.apk`, 6,541,304 bytes, SHA-256 `551f660a8c4e0d91d6fcab2dfd25f27204fb7c5acfc4053ed8f37d5aaa97f90a`.
- G1 physical-device/live-provider test remains **NOT RUN** pending actual Android 11+ device evidence. Emulator results are not substituted.
- Repo remains Private with one branch `main`. Branch protection still not enforced per screenshot warning; no visibility change made.
- No application algorithm, weights, historical rows, source roster, quorum, product scope/schedules, production training or promotion changed.
## TASK RECORD — G1-DISCOVERY-AGE-DEFENSE-IN-DEPTH-2026-12-04-022
- Current tested code HEAD: `88c7807e554aee98d5e02b5f0ffeb6e70e34b842` on single branch `main`.
- Commit `f2ade0008e28e257c97309e85b4af9e2e1970ee0`: add syntax validation at `LatestDrawDiscoveryCoordinator`; malformed Age captures are recorded `INVALID` and excluded before source quorum. Two tests cover (a) one valid + one malformed + one not-published remains PENDING, and (b) two valid matching sources remain QUORUM_TRUE when malformed third source is excluded, preserving the locked 2-of-3 rule.
- Commit `262d24b3cf140f6d4ee771ed9501bb16817a1fc0`: adds the two Discovery regression tests. Its Source Guard #47374950842 passed; Android CI was superseded/cancelled by subsequent commit before final completion.
- Commit `88c7807e554aee98d5e02b5f0ffeb6e70e34b842`: fixes present-but-empty/whitespace-only `Age` being silently dropped by the response-header collector. Empty `Age` is now preserved into validator and rejected as malformed; blank non-Age headers remain filtered. Adds transport regression test for empty, space and tab values.
- Source Guard [#47376373144](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47376373144): **SUCCESS** on exact current code HEAD.
- Android CI [#47376372982](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47376372982): at this task-log update, first 18 workflow steps PASS (fixture capture/extract/scan, API 30+, Kotlin compile, Unit Tests, Debug APK build, KVM setup); Android API 35 SQLite instrumentation is still **IN_PROGRESS**. No artifact uploaded yet. Do not label this code HEAD fully PASS until run conclusion SUCCESS and JUnit are checked.
- Latest fully verified APK remains from prior code commit `83803533d874e95f975dc52afeffb66b52e8b6caf`: SHA-256 `551f660a8c4e0d91d6fcab2dfd25f27204fb7c5acfc4053ed8f37d5aaa97f90a`, 6,541,304 bytes. It does not contain Discovery validation or blank-Age transport fix from current code HEAD.
- Earlier code baseline `8380353...` Android CI #47372116245: 176/176 Unit + 15/15 API 35 instrumentation = 191/191 PASS. This is not substituted for CI on `88c7807...`.
- Repository branch inventory: only `main`. Current Kotlin inventory: 40 production, 27 unit-test, 4 instrumentation-test. No algorithms, weights, product schema, schedule, source set, historical data, training receipt, AI training or promotion changed.
- Physical Android 11+ live-provider acceptance remains **NOT RUN**. Maximum HTTP Age threshold remains undefined; no numeric freshness cutoff is invented. GitHub Private-repository branch protection remains ineffective per UI warning.
## TASK RECORD — G1-ANDROID-CI-VERIFIED-ARTIFACT-2026-12-04-023
- Tested production-code commit: `88c7807e554aee98d5e02b5f0ffeb6e70e34b842`.
- Android CI run [#47376372982](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47376372982): **SUCCESS**, all 25 workflow steps completed successfully, including Android API 35 SQLite instrumentation and artifact upload.
- Source Guard for code commit [#47376373144](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47376373144): **SUCCESS**. Latest handoff-only commit `8b7774f...` Source Guard [#47377430184](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47377430184): **SUCCESS**.
- Independently extracted and parsed JUnit XML from artifact ID `15861008944`: 179/179 unit tests PASS across 27 XML suites; 15/15 Android API 35 instrumentation PASS; aggregate 194/194, failures 0, errors 0, skipped 0.
- Explicit regression tests present and PASS: `malformedAgeCaptureIsExcludedFromDiscoveryQuorum`, `malformedThirdSourceDoesNotVetoTwoValidMatchingDiscoverySources`, and `rejectsBlankAgeHeaderAndDisconnects`.
- CI artifact ZIP: `LOTOSI-Android-CI-Results-47376372982.zip`; 2,501,530 bytes; SHA-256 `f587be70ec7c71f435562e0ef28cec1c1b352ec349c3b3dc075093c94b0ea07f`; ZIP integrity/CRC test PASS; 103 entries.
- APK extracted from that exact artifact: `LOTOSI-debug-88c7807.apk`; 6,541,412 bytes; SHA-256 `47e6eb9769abe7ad743bc62f506481cc5f4e2d3c10e1034b2e7202e74eade555`; APK ZIP CRC PASS. This APK is built from tested commit `88c7807...`.
- Downloaded artifact digest matches GitHub Actions artifact digest `sha256:f587be70ec7c71f435562e0ef28cec1c1b352ec349c3b3dc075093c94b0ea07f`.
- Repository still has only branch `main`. Kotlin inventory: 40 production, 27 unit-test, 4 instrumentation-test files.
- The CI's 15 instrumentation tests ran on Android Emulator API 35; they do not constitute G1 live-provider physical handset acceptance.
- Physical Android 11+ G1 Manual Refresh / real-provider acceptance remains **NOT RUN**. AI Training and Promotion remain **DISABLED** until real-device acceptance and freshness policy are approved. HTTP Age max threshold remains unspecified; no threshold was introduced.
- No algorithm, AI weights, product/schedule schema, source roster, locked 2-of-3 quorum, canonical history dataset, or training state was changed.
## TASK RECORD — G1-END-TO-END-STATIC-BOUNDARY-AUDIT-2026-12-04-024
- Tested code remains `88c7807e554aee98d5e02b5f0ffeb6e70e34b842`; Android CI #47376372982 SUCCESS, independent JUnit audit 179/179 Unit + 15/15 API 35 instrumentation = 194/194 PASS; artifact and APK digests are recorded in this log.
- Re-read current production source for AppContainer, MainActivity, DashboardViewModel, ManualRefreshCoordinator, endpoint resolver, parser, Training Admission, DatasetSnapshot and SQLite writer, plus Android SQLite integration tests.
- UI path: Dashboard exposes discovery and separately gated Manual Refresh only. Manual Refresh is offered only for a single exact QUORUM_TRUE candidate and re-fetches sources before admission/write. No training action is exposed through MainActivity or DashboardViewModel.
- Training remains disabled at app composition: AppContainer wires `AdmittedNeuralTrainingPipeline` to a stub executor that returns `completed=false` with `No production trainer is wired; execution remains disabled.` No production trainer is connected. This is confirmed from current AppContainer source; it is not physical-device evidence.
- Canonical write path: raw response/header validation, exact source/draw/product/payload identity and raw SHA checks, immutable evidence append, independent 2-of-3 recomputation, durable reconciliation audit, stored-evidence Training Admission, then transactional SQLite save. SQLite identity key is `(product_id, draw_id, draw_at_epoch_ms, draw_slot)`. Identical replay is idempotent only when pool, payload, verification status and evidence hash map match exactly; conflicting replay is rejected without overwrite.
- SQLite integration test sources cover successful quorum admission and persisted audit/history, conflicting provider responses without canonical writes, failed chronology admission without writes, six separate row identities and Lotto DAY_13/NIGHT_21 isolation. These tests passed on Android Emulator API 35 in CI #47376372982.
- G1 physical test checklist now references the verified 88c7807 APK SHA-256 `47e6eb9769abe7ad743bc62f506481cc5f4e2d3c10e1034b2e7202e74eade555`, 6,541,412 bytes, artifact ID `15861008944`, not the superseded 8380353 APK.
- The prior checklist commit `e0e1b52cea0c36005d4924e0243c6a4739d1abe3` passed Source Guard #47378436974. Current documentation-only update will trigger another Source Guard.
- Main remains the sole branch. No changes to product schema, draw schedule, source set, 2-of-3 quorum, algorithm, AI weights, canonical history or training inputs.
- Still open: physical Android 11+ device acceptance for actual provider TLS/network, exact five-product/six-slot live discovery, Manual Refresh, before/after canonical row counts, evidence read-back and negative cases. Emulator PASS does not close this. AI Training/Promotion remain DISABLED; no Age max threshold is approved.

## CURRENT VERIFIED STATE — 04/12/2026 (SUPERSEDES OLDER CI STATUS)

- Canonical code commit: `1bac8e144fe55c477a031d3183ca54aa09841375` — `fix(transport): reject case-variant duplicate Age headers`.
- Android CI run [#47380365343](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47380365343): **SUCCESS**, exact code SHA above. All 20 primary workflow steps succeeded, including Android 11+/API 30+ gate, Kotlin compile, Unit Tests, Debug APK build and Android API 35 SQLite instrumentation.
- Clean Source Guard run [#47380365352](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47380365352): **SUCCESS**, exact same code SHA.
- Independent CI artifact audit: **180/180 Unit Tests + 15/15 Android Emulator API 35 Instrumentation Tests = 195/195 PASS**; failures=0, errors=0, skipped=0. Regression test `rejectsDuplicateAgeHeadersWithDifferentCasingAndDisconnects` is present and passed.
- Artifact ID `15863917487`; name `LOTOSI-Android-CI-Results`; size 2,545,454 bytes; 103 ZIP entries; ZIP CRC PASS; SHA-256 `396691d33dcecdd984ae90a434f67c85f36c866adf681e17886e426d5c4a1169`.
- APK built from the exact code commit: `LOTOSI-debug-1bac8e1.apk`; 6,543,124 bytes; SHA-256 `5f9a6a9b46c230013c68f5a45e6a040b43efe7eb25d30b0509b67c5af261c29d`.
- Repository inventory at this code HEAD: 112 tracked files; 40 Kotlin production files, 27 Kotlin unit-test files, 4 Kotlin instrumentation-test files.
- Branch inventory: only `main`; HEAD was verified as `1bac8e144fe55c477a031d3183ca54aa09841375` before this documentation-only update. No extra branch or parallel baseline created.
- Physical Android 11+ device/live-provider G1 acceptance remains **NOT RUN**. Android Emulator API 35 PASS is not physical-device evidence. AI Training and Promotion remain **DISABLED**. No maximum HTTP `Age` threshold is approved.
- No lottery product/schedule, provider roster, 2-of-3 quorum, prediction algorithm, AI weights, historical training input, or production training behavior was changed by this transport fix.

## TASK RECORD — TRANSPORT-AGE-HEADER-CASE-DUPLICATE-CI-VERIFY-2026-12-04

- Inspected transport header normalization. The collector now groups field names case-insensitively before the Age validator, so differently cased duplicate keys cannot collapse to one value.
- Added regression test: `rejectsDuplicateAgeHeadersWithDifferentCasingAndDisconnects`.
- Code commit `1bac8e144fe55c477a031d3183ca54aa09841375`; Android CI #47380365343 SUCCESS; Clean Source Guard #47380365352 SUCCESS.
- Artifact verification: 103 ZIP entries; CRC PASS; SHA-256 `396691d33dcecdd984ae90a434f67c85f36c866adf681e17886e426d5c4a1169`.
- Test verification: 180 unit + 15 API 35 instrumentation = 195/195 PASS, zero failures/errors/skipped.
- APK: 6,543,124 bytes; SHA-256 `5f9a6a9b46c230013c68f5a45e6a040b43efe7eb25d30b0509b67c5af261c29d`.
- Physical G1 remains NOT RUN; training/promotion remain DISABLED.
- No algorithm/weights, source list, quorum, product schedule/schema, canonical history or training behavior changed.


## CURRENT VERIFIED STATE — 2026-12-05 (SUPERSEDES OLDER CI AND G1 LABELS)

- Current canonical code commit: `be702c606149029cde183ae253f0cca8114a2f7c`; repository branch inventory is only `main`.
- Android CI [#47387776607](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47387776607): **SUCCESS** on that exact SHA. Kotlin compile, all unit tests, Debug APK build and SQLite instrumentation on Android Emulator API 35 all succeeded.
- Independent XML audit: **181/181 Unit Tests + 15/15 Instrumentation Tests = 196/196 PASS**; failures=0, errors=0, skipped=0. Includes the sale/first-draw date metadata test and device/emulator SQLite tests for five products, six slots, manual-refresh persistence, conflicts, stale evidence and distinct Lotto slots.
- Source Guard [#47387776543](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47387776543): **SUCCESS** on the same commit.
- CI artifact ID `15869353141`, 103 ZIP entries, CRC PASS, ZIP SHA-256 `ad86b97392d85ab6411db71576be873ed53bb28d84ff018793a866b1d4aaaf7a`.
- Exact CI APK `LOTOSI-debug-be702c6.apk`: 6,544,300 bytes; SHA-256 `32430af544ffefe0905152704d5a5278903fd75ac33d879ba085ee5967c6670a`.
- Owner supplied photographs confirming the app is installed, launched and has run discovery on a physical phone. G1 status is therefore **PARTIALLY EXECUTED**, not NOT RUN.
- Screenshots show Power 6/55 PENDING on 2026-12-05; Max 3D Pro QUORUM 2/3 on 2026-12-03; Mega 6/45 and Max 3D QUORUM 2/3 on 2026-12-04; Lotto DAY_13 and NIGHT_21 PENDING on 2026-12-05. Screenshots show XSKT INVALID for all displayed cases; Minh Chính and Minh Ngọc CAPTURED for the three 2/3 candidates; all three sources INVALID for Power/Lotto PENDING cases.
- The physical handset model/API, installed build version/hash, Manual Refresh completion, actual SQLite before/after state, immutable evidence read-back and negative-path storage outcomes are not established by the photographs. Emulator API 35 results do not replace those handset-specific gates.
- AI Training and Promotion remain **DISABLED**. Do not promote research captures or candidates to canonical history without the approved live Manual Refresh and admission path. The 2-of-3 quorum, product schedule and provider roster remain unchanged.


## ADDENDUM — LATEST PHYSICAL HANDSET CAPTURE — 2026-12-05 00:49 LOCAL (USER-PROVIDED BUILD LABEL: be702c6)

New screenshots IMG_8815.jpeg, IMG_8816.jpeg and IMG_8817.jpeg were supplied by the owner. The owner identifies the running build as `be702c6`; this is an owner-provided label and is not yet a binary SHA-256 verification of the installed package.

Observed latest outcomes:

| Product / slot | App checked date | UI status | Provider labels |
|---|---|---|---|
| Power 6/55 / EVENING | 2026-12-05 | PENDING | XSKT, Minh Chính, Minh Ngọc: INVALID |
| Max 3D Pro / EVENING | 2026-12-05 | PENDING | XSKT, Minh Chính, Minh Ngọc: INVALID |
| Mega 6/45 / EVENING | 2026-12-04 | QUORUM 2/3 — ready for explicit Manual Refresh | XSKT, Minh Chính, Minh Ngọc: CAPTURED |

This latest Mega 6/45 screen is a material improvement over the prior handset capture: XSKT changed from `INVALID` to `CAPTURED` for the displayed Mega 6/45 date while the UI retained the exact 2-of-3 matching-pair candidate status. This is product/date-specific evidence only; it does not establish XSKT parsing for Power 6/55, Max 3D Pro, Max 3D or Lotto 5/35.

The visible `XÁC MINH LẠI VÀ CẬP NHẬT LỊCH SỬ` button is still present, but the screenshots do not show a post-tap success result, database before/after state or immutable evidence read-back. Therefore G1 remains PARTIALLY EXECUTED. AI Training and Promotion remain DISABLED.


---

## TASK RECORD — DEDUPE-CLEANUP-AND-G2G3-ENTRY-2026-12-05
- Timestamp: 2026-12-05 (Asia/Ho_Chi_Minh).
- Baseline main HEAD: 637ffa0487790d83e92e4d3fb80cac22d2af31a3.
- Scope: audit repeated tasks/workflow calls and update operative acceptance status before continuing G2/G3. One canonical repository and one main; no branches created.
- Repository inventory at baseline: 215 Git tree entries / 178 blobs; 68 production Kotlin files, 48 unit-test Kotlin files, 8 Android instrumentation Kotlin files; 5 workflow files.
- Actual duplicate execution removed: tools/source-audit/test_scan_operational_sources.py was executed both in .github/workflows/source-policy.yml and .github/workflows/main.yml. The Android CI test-only path trigger and duplicate test step are removed. The regression tests remain in Clean Source Guard; Android CI still runs scan_operational_sources.py against the SHA-256-verified extracted provider fixture. Changes to the scanner implementation still trigger Android CI.
- Not duplicate / deliberately retained: CreateFeatureArtifactUseCase is Deprecated and always returns REJECTED; CreateValidatedFeatureArtifactUseCase is the sole active writer. The P0.2/P3 feature-flow audit and whole-project main-connection audit have different scope. P5 Forecast Freeze, P6 exact-target/OOS evaluation and P6 paired Champion–Challenger comparison have different responsibilities. Historical task records are append-only evidence, not duplicate work.
- G1: user explicitly declared G1 done. This acceptance supersedes older PARTIAL/NOT RUN wording in historical snapshots. G1 is not reopened and no further G1 work is placed in the active queue.
- Source candidate verified from /mnt/data/_LOTOSI_MAIN_SOURCE_EXACT.zip: SHA-256 ce4e1feeaf59cab9dffd1df51585e0111d2e65761e140d5919c9b8cee6a301b4; ZIP CRC PASS; 1,390 entries. Predictor source file hashes independently match the audited hashes: LoteSixNumberPredictionEngine.kt 260c61a1d199152d31ba3b4d30cfd1fc848acd15b52ab310cae724a258193223; LoteThreeDigitModelLearningEngine.kt e2c8840f432e9fdea82edde6f4134b9e83012563ea5b658cf459d637a838f951; LoteThreeDigitOnlineLearningEngine.kt 5bb8475f1b34a5debb04105914ad24e77530e5fec62a80b9e595cde0b28fb4d5; LoteThreeDigitProspectiveForecastUseCase.kt ae7ba546220ef3c555529761110d60aff8b801827578669347a540e66c304e26.
- Latest verified baseline CI before this cleanup: Android CI #47540059797 SUCCESS on 010495341b1374bea6ba41680e6b64159d503b4c; independently downloaded artifact 15941311823, SHA-256 71c8c47822385354fc6aa9c9ba2dce6475b6ba4a56ff4caad6c02b3712757c25, CRC PASS; 318 Unit + 23 API 35 instrumentation = 341/341 PASS, failures=0/errors=0/skips=0. APK SHA-256 264fc8a7ba25f572eea2d9316b2c5410d4359277b52341fbe1cc7a7ab20636c6, 7,224,032 bytes.
- Files changed in this cleanup commit: 6 (Android workflow, Task Log, Master Status, G1 acceptance status, P4 source audit, new duplicate-task audit). Production Kotlin changed: 0. Kotlin unit-test files changed: 0. Instrumentation-test files changed: 0.
- Clean Source Guard #47543058552: SUCCESS on exact cleanup commit fe7e740afc35a983a3bb0bcd2c9ca1d09c4578e9. Android CI #47543058550: SUCCESS on the same exact commit; 318 Unit + 23 API 35 instrumentation = 341/341 PASS, failures=0/errors=0/skipped=0. Artifact #15942900729 SHA-256 4eaec68ea8dffc93062d2bcc149ebce75b404900aafc86574d0cb0e72c8e6984, CRC PASS; APK 7,224,032 bytes SHA-256 264fc8a7ba25f572eea2d9316b2c5410d4359277b52341fbe1cc7a7ab20636c6.
- No predictor formula, AI weights, feature formula, canonical history, provider roster, 2-of-3 quorum, product schema/schedule or production pipeline changed by this cleanup.
- G2/G3 next: port isolated source-matched calculation cores only, use typed LOTOSI DatasetSnapshot inputs, produce SHADOW-only results, add exact golden/parity and no-future-leakage/product-separation tests. Max 3D and Max 3D Pro remain separate product/model tracks. Do not connect production forecasting, enable trainer/checkpoint resume or promote.

### Outcome
- Commit SHA: pending.
- Clean Source Guard: pending.
- Android CI: pending.


---

## TASK RECORD — G2-G3-SHADOW-CORE-RESTORE-2026-12-05
- Baseline main HEAD: fe7e740afc35a983a3bb0bcd2c9ca1d09c4578e9.
- Source: historical LOTOSI source archive SHA-256 ce4e1feeaf59cab9dffd1df51585e0111d2e65761e140d5919c9b8cee6a301b4; CRC PASS; 1,390 entries.
- G2 port: SixNumberOnlineLogisticShadowEngine.kt, source scorer hash 260c61a1d199152d31ba3b4d30cfd1fc848acd15b52ab310cae724a258193223. Preserved online-logistic-v1 initial weights [-1.4, 0.25, 0.15, 0.10], learning rate 0.035, L2 0.0005, feature definitions, sigmoid clamp [-20,20], last-500 replay, chronological online updates and score ordering. Typed boundary is DatasetSnapshot; products accepted: MEGA_6_45 and POWER_6_55 only. Power special value is not included in main-number scoring.
- G3 port: ThreeDigitV32ShadowEngine.kt, pure source helper hash e2c8840f432e9fdea82edde6f4134b9e83012563ea5b658cf459d637a838f951. Preserved all-prize pooling per product, chronological replay, Top-10 tie-breaks, 50-draw training prefix, 30/100/300 windows, exp(-age/60), (hits+1)/(tested+30) adaptive method weights, EB prior strength 1, 30/20/20/10/20 blend and legacy adaptive/chi-square rules. Max 3D and Max 3D Pro are separated by product/pool/snapshot.
- Both engines validate DatasetSnapshot integrity, product/pool/slot, Asian timezone schedule and cutoff before scoring. Outputs remain in memory, labeled SHADOW, and include input snapshot ID/history fingerprint/cutoff; no candidate or state is persisted.
- Golden tests added: 4 G2 tests + 5 G3 tests. They cover legacy weights/Top rank, Power special isolation, supported product boundaries, 3D V3.2 Top-10/weights, Max 3D/Max 3D Pro pool isolation, 000 zero-padding, minimum training history and future-cutoff rejection.
- Local Kotlin harness using contract stubs: 9/9 PASS. This is a focused local calculation harness, not a substitute for canonical Gradle CI.
- Application Kotlin added: 2 production files. Unit-test Kotlin added: 2 files. Instrumentation Kotlin added: 0. No existing app/algorithm/weights/schema/provider/quorum/production files were modified.
- Explicit remaining boundary: saved-forecast positional feedback, Monte Carlo random-control audit, 3D prospective special-prize algorithm, P5 candidate-to-ticket/portfolio policy and Forecast Receipt integration are not included. No four-prize prediction is fabricated from Top-10 scores. No training, checkpoint resume or promotion is activated.
- Exact commit, CI, test counts and APK digest: pending canonical commit and its GitHub workflows.



---

## TASK RECORD — G2-G3-SHADOW-CI-ACCEPTANCE-2026-12-05
- Baseline main HEAD: `8548589eb8b9528e5208608bafb8f20954b17dff`.
- Implementation scope: two isolated production SHADOW engines and two unit-test classes; 2 production Kotlin files, 2 unit-test Kotlin files, 0 instrumentation files. No existing production file, algorithm weights, provider, quorum, product schema/schedule, training input, canonical history or production pipeline changed.
- Android CI [#47544218649](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47544218649): SUCCESS on exact commit `8548589eb8b9528e5208608bafb8f20954b17dff`. API 30+ gate, Kotlin compile, unit tests, APK build, stable debug signing certificate and API 35 SQLite instrumentation all passed.
- Canonical test artifact confirms 327/327 Unit Tests PASS across 50 XML suites and 23/23 Android API 35 instrumentation tests PASS; 350/350 total, failures=0, errors=0, skipped=0. New G2/G3 golden tests: 4/4 + 5/5 PASS.
- Clean Source Guard [#47544218662](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47544218662): SUCCESS on the same exact commit.
- Artifact ID `15943620296`, 2,876,486 bytes, 162 ZIP entries, CRC PASS. Independently verified SHA-256 `7ad08b60b000810155aae51abe3de13be8cfa49e550db2b1ce731f9e8f925bed`, exact match to GitHub artifact digest.
- APK `app-debug.apk`: 7,279,984 bytes; SHA-256 `2969406ace760229e1a78e3c06afd4bc999a2e5670a2d6bd959a0546047f2859`.
- Acceptance: isolated G2/G3 SHADOW scoring cores + canonical CI = PASS. This does not accept complete production integration, ticket/portfolio policy, complete G3 prize-group output, P4 source ownership, training, checkpoint resume or Promotion. These remain disabled/not approved.
- Detailed evidence and boundaries: `HANDOFF/LOTOSI_G2_G3_SHADOW_CI_ACCEPTANCE_2026-12-05.md`.


---

## TASK RECORD — G3-PROSPECTIVE-SPECIAL-SHADOW-PORT-2026-12-05
- Baseline main HEAD: `0228eb978b3cf20b455abef9ad1ee21fee1793b6`.
- Exact historic source file SHA-256: `ae7ba546220ef3c555529761110d60aff8b801827578669347a540e66c304e26`; archive SHA-256 `ce4e1feeaf59cab9dffd1df51585e0111d2e65761e140d5919c9b8cee6a301b4`.
- Added pure `ThreeDigitProspectiveSpecialShadowEngine.kt` and `ThreeDigitProspectiveSpecialShadowEngineTest.kt`. Port uses only validated product-specific DatasetSnapshot and canonical `SPECIAL` key; preserves 100-draw minimum, overall/recent100/60-40 methods, chronological 70/30 development split, raw weight equation, normalization and tie-breaks.
- New tests: four methods and golden ranks/weights, SPECIAL-only isolation, Max 3D vs Max 3D Pro separation, non-3D / insufficient-history rejection and future cutoff rejection.
- Existing V3.2 pooled ranker remains separate; this port does not select tickets or create four-prize/20-token payloads. Position-feedback ledger and Monte Carlo control remain blocked pending their own typed product-scoped contracts.
- Current change scope: 1 production Kotlin file + 1 unit-test Kotlin file; 0 existing production files modified.
- Exact commit and canonical CI/artifact status: pending; no PASS claim until Android CI and Clean Source Guard for this exact commit complete.
- Detailed formula/source audit: `HANDOFF/LOTOSI_G3_PROSPECTIVE_SPECIAL_SOURCE_AUDIT_2026-12-05.md`.


## G3-PROSPECTIVE-SPECIAL-COMPILE-FIX-2026-12-05
- Initial Android CI run #47546758539 failed at Kotlin compilation only. Exact diagnostics: string passed where Regex was required in token filter; the development-hit test compared integer candidate codes against string actual codes.
- Corrective change: define the three-digit token matcher as a Regex and convert the validated target special-prize tokens to integer codes for the Top-10 membership comparison. Scoring equations, order, split, data selection and weights are unchanged.
- Fix baseline: `98be06655eb15046874d7f30e05fc60cadccfe35`; corrected source remains one production file. The exact follow-up CI result is pending; no PASS claim until then.


---

## G3-PROSPECTIVE-SPECIAL-CI-ACCEPTANCE-2026-12-06
- Exact source parity checked against historical archive `ce4e1feeaf59cab9dffd1df51585e0111d2e65761e140d5919c9b8cee6a301b4` and `LoteThreeDigitProspectiveForecastUseCase.kt` SHA-256 `ae7ba546220ef3c555529761110d60aff8b801827578669347a540e66c304e26`.
- Implementation/fix code commit: `4a73ddc58766897a39999c91f0d2ec74842eb5b0`. The initial implementation attempt `98be06655eb15046874d7f30e05fc60cadccfe35` had two Kotlin type compile errors. First CI #47546758539 failed at compile and correctly skipped downstream tests. Commit `4a73ddc58766897a39999c91f0d2ec74842eb5b0` corrected Regex typing and Int/String membership typing only; algorithmic formulas and data chronology were unchanged.
- Android CI [#47546984614](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47546984614): SUCCESS on exact code commit `4a73ddc58766897a39999c91f0d2ec74842eb5b0`; Clean Source Guard [#47546984632](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47546984632): SUCCESS on the same SHA.
- Artifact `15944382376`, 2,901,561 bytes; independently downloaded SHA-256 `a78922ce2915ac9b99dd5fc948e7ed168ab1f7d10152e7548de3d703e38460f4`, exact GitHub digest match; ZIP CRC PASS, 164 entries.
- XML-confirmed results: 332 Unit Tests + 23 API 35 instrumentation = **355/355 PASS**, failures=0, errors=0, skipped=0. G3 prospective golden/boundary tests = 5/5 PASS.
- APK: 7,307,688 bytes; SHA-256 `5ca60efb1228d10cc7f6e7babf7821b7d9290caafff13a97d65492eb0a3fa7a4`.
- Current tree inventory at acceptance: 225 tracked entries; 71 production Kotlin files; 51 unit-test Kotlin files; 8 instrumentation Kotlin files.
- G3 prospective SPECIAL engine is accepted as SHADOW-only. Does not assemble 20-token four-prize payload, create ticket candidates/ForecastReceipt or connect production. Position feedback and Monte Carlo control remain separate blocked/pending work. AI Training, checkpoint resume and Promotion remain DISABLED.
- Detailed CI acceptance: `HANDOFF/LOTOSI_G3_PROSPECTIVE_SPECIAL_CI_ACCEPTANCE_2026-12-06.md`.


---

## TASK RECORD — G3-MONTE-CARLO-RANDOM-CONTROL-SHADOW-PORT-2026-12-06
- Baseline main HEAD: `53bac426f6a28ed04760eed0970b8bd0738333be`.
- Exact source archive SHA-256: `ce4e1feeaf59cab9dffd1df51585e0111d2e65761e140d5919c9b8cee6a301b4`.
- Historic `LoteThreeDigitOnlineLearningEngine.kt` SHA-256: `5bb8475f1b34a5debb04105914ad24e77530e5fec62a80b9e595cde0b28fb4d5`.
- Added isolated `ThreeDigitMonteCarloRandomControlShadowEngine.kt` and five golden/boundary tests. Source behavior preserves one deterministic random Top-10 baseline and 200 deterministic unique random Top-10 samples per target, using the legacy product display-name seeds and all-prize pooled actual codes. Walk-forward evaluation starts after a strict-prior 50-draw training prefix.
- G2/G3 algorithms, predictor scores/weights, source roster/quorum, history, schema and production paths are untouched. The control emits diagnostics only; it is not training data and cannot promote a model.
- Source parity fixture golden: Max 3D 52 draws -> 400 MC trials, 67 with any hit, mean 0.1925 hits/trial, hit-trial rate 0.1675; Max 3D Pro -> 400 trials, 63 with any hit, mean 0.1725, hit-trial rate 0.1575.
- New files: 1 production Kotlin + 1 unit-test Kotlin. No existing application file modified.
- Current Android CI and Source Guard for the exact port commit: pending; no PASS claim until test artifact is reviewed.
- Audit: `HANDOFF/LOTOSI_G3_MONTE_CARLO_CONTROL_SOURCE_AUDIT_2026-12-06.md`.


---

## G3-MONTE-CARLO-RANDOM-CONTROL-CI-ACCEPTANCE-2026-12-06
- Exact code commit: `3411a03d4af1c82c5886ecb6914453cad6aa69b4`.
- Android CI [#47584691835](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47584691835): SUCCESS. 337 Unit Tests + 23 Android API 35 instrumentation = **360/360 PASS**, no failures/errors/skips. 52 Unit XML suites. All 5 new Monte Carlo golden/boundary tests passed.
- Clean Source Guard [#47584691823](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47584691823): SUCCESS on same SHA.
- Artifact ID `15959134446`; size 2,898,264 bytes; ZIP 166 entries; CRC PASS. Independent SHA-256 `718f3a0a8d69b1c8e3801480b19dad98565712a1abc77b1da27903126df4dcdc`, exact match to GitHub digest.
- APK size 7,323,396 bytes; SHA-256 `9b65287dcf21e9538a42a1aaea686367fb2077c326da04d8d2dc4193df479c61`.
- The Monte Carlo control is accepted as a deterministic SHADOW diagnostic only, not training data and not production promotion. Details in `HANDOFF/LOTOSI_G3_MONTE_CARLO_CI_ACCEPTANCE_2026-12-06.md`.


---

## TASK RECORD — FEEDBACK-LEARNING-PLAN-DEDUPLICATION-AND-PRIORITY-REVIEW-2026-12-06

- Baseline HEAD: `e8e30dc71d91cceb1f562ea3c1462ec5c3c36553`, canonical repository `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`, branch `main` only.
- Scope: read the complete owner-supplied 2026-12-04 handoff and all 26 Markdown files in `HANDOFF/` at the baseline HEAD; compare forecast self-scoring, feedback, rotation, V3.2/SPECIAL, Monte Carlo, P5/P6, OOS and Champion–Challenger work.
- Confirmed previously planned primary approach: 2026-12-05 system-level forecast feedback and error analysis plan; roadmap PHASE 8 Forecast Receipt/Evaluation, PHASE 9 Rolling Backtest/OOS/Feedback, PHASE 10 Controlled SHADOW Learning and PHASE 11 Champion/Challenger/Promotion. This is the primary approach.
- Confirmed supplemental historic approach: old 3D positional digit feedback (0.85 history + 0.15 smoothed feedback) and Top-15/two-code selector. This is not accepted as the primary learner. Keep only as an optional SHADOW Challenger after product/scope isolation and OOS proof. The owner's stated poor legacy prediction performance is not contradicted by code-parity tests; parity does not establish predictive skill.
- Duplicate classification:
  - Forecast Freeze, Evaluation, diagnostic feedback, rolling OOS and controlled learning are dependent stages, not duplicate tasks.
  - General 3D full prize-payload receipts and prospective Top-10 3D receipts have different semantic payloads; typed specialization may be necessary, but each target/scope gets only one authoritative evaluation outcome.
  - V3.2 all-prize pooled and prospective SPECIAL-only remain separate; no cross-feed.
  - Max 3D and Max 3D Pro remain separate.
  - Monte Carlo random-control is baseline validation only, not learning labels.
  - Rolling OOS null-baseline tests, paired Champion–Challenger comparison and Champion registry/promotion have different functions.
  - The legacy positional learner and new feature-attribution/candidate-bank learner are competing implementations of part of the same learning objective; do not build them as two concurrent production learners.
- Decision: prioritize immutable forecast evaluation + pre-draw factor explanation + candidate bank + same-target rolling OOS/untouched confirmation + controlled SHADOW Challenger. Treat legacy positional formula/rotation as an optional comparator only. Rotation policy is not implemented or accepted.
- No production Kotlin or tests changed. No branches or parallel source trees created. AI Training, checkpoint resume activation and Promotion remain DISABLED.
- Updated handoff records: `LOTOSI_FORECAST_FEEDBACK_LEARNING_AND_CHAMPION_SELECTION_2026-12-05.md`, `LOTOSI_G3_FEEDBACK_LEARNING_ROTATION_CONTRACT_2026-12-06.md`, `LOTOSI_DUPLICATE_TASK_AUDIT_2026-12-05.md`, and `LOTOSI_MASTER_STATUS_2026-12-05.md`.
- CI: documentation-only change; no application test PASS is claimed. Source Guard result on the new documentation commit must be checked before declaring documentation acceptance.


---

## TASK RECORD — G3-SESSION-BOUND-OOS-CI-ACCEPTANCE-2026-12-07

- Accepted code HEAD: `d922db89725296f96f46add08467f6991edc3929`.
- Android CI #47682237611: SUCCESS; 398 Unit + 23 Android API 35 instrumentation = 421/421 PASS; failures/errors/skips=0.
- Clean Source Guard #47682237610: SUCCESS on exact code HEAD.
- Artifact #16001583544: 3,131,767 bytes, 176 ZIP entries, CRC PASS, SHA-256 `75395f7b0ea3de072f3b5cfdcdc55c748ab61a532c1c9df3f65f25930f739b03`.
- APK 7,896,236 bytes, SHA-256 `8d80fa6d15949bc468f2a3d97c936cb9a64235f430fa794d05a27d210e31dcfe`.
- Implemented and CI-accepted: G3 target session key, Candidate Bank v2, Forecast Receipt v3, shared Evaluation actual identity binding, session-aware stored OOS, OOS Report v2, Inventory target-session count/labels.
- Backward compatibility: Bank v1, Forecast v2 and Report v1 retain legacy encodings; no in-place migration or mixed-format joins.
- Corrective history: #47681385275 3 test failures; #47681822157 1 fixture timing failure; fixed by `0c03175f` and `d922db89`; final exact CI accepted the latter.
- Dashboard has read-only G3 inventory and stored-OOS action. UI authoring entry points for Bank creation, Forecast freeze and post-publication Evaluation remain NOT WIRED; physical-device receipt inventory and real G3 OOS remain NOT RUN/UNKNOWN.
- No production predictor/weights/training data/source policy/canonical history changes; Training/Promotion remain DISABLED.
- Detailed acceptance: `HANDOFF/LOTOSI_G3_SESSION_OOS_REPORT_V2_CI_ACCEPTANCE_2026-12-07.md`.

---

## TASK RECORD — G3-SESSION-EVALUATION-IDEMPOTENCY-AND-CI-REPLAY-2026-12-07

- Baseline source commit: `8d54ee56d06f3d05f1d9e238b05a1c2f1fe34118`; canonical branch remains `main`.
- Failure source: Android CI #47688075499, job #146204066444, step 17 `Run unit tests including captured provider DOM contracts`. Kotlin compilation passed. Unit result: 408 tests completed, 1 failed.
- Exact failing test: `ThreeDigitCandidateBankOosComparisonTest.sessionEvaluationIsIdempotentAndPersistsTheVersionIndexedByOosInventory`, assertion at line 1030.
- Root cause confirmed from production code: `EvaluateThreeDigitTopTenForecastUseCase` accepts the scope-neutral evaluation version then persists `g3-top10-${forecast.scope.name.lowercase()}-${evaluationVersion}`. The session workflow compared the stored receipt to the unqualified input token, so a correct persisted receipt was incorrectly classified as a conflict on replay.
- Corrective commit: `90ab259eaba2017a26e6d6ae9ef804983f9f9e6f`, message `fix(g3): align persisted evaluation version with OOS lineage`.
- Correction: added `G3SessionWorkflowContract.persistedEvaluationVersion(scope)`; replay/conflict comparison now uses the exact scope-qualified persisted value; both regression assertions now expect that same value. No prediction formula, ranker, weights, candidate construction, history, schema, provider roster or training data changed.
- Source verification on `90ab259e`: evaluator persistence expression and OOS inventory scope-qualified version both match the helper contract.
- CI Android #47688582171 on exact commit `90ab259e`: Android 11+ gate PASS; Kotlin compile PASS; Unit Tests PASS; Debug APK build PASS; stable signing PASS; KVM PASS. Android API 35 SQLite instrumentation was still running at the time of this log entry. Do not mark the complete Android CI PASS until that step and artifact upload finish.
- Clean Source Guard #47688582184: SUCCESS on the same exact commit `90ab259e`.
- No PR opened; no additional branch created. Canonical main only.
- Next: complete API 35 instrumentation/artifact review, then continue G3 physical-device acceptance and real stored OOS only after inspecting app-private receipts. P7 training/resume and Promotion remain DISABLED.

### CI checkpoint update — 2026-12-07 / run #47688582171

- Rechecked exact Android CI job #146205669591 on code SHA `90ab259eaba2017a26e6d6ae9ef804983f9f9e6f`.
- Unit Tests, Android 11+ minimum platform, Kotlin compile, Debug APK build, stable signing certificate and KVM: PASS.
- Android API 35 SQLite instrumentation: IN PROGRESS at this checkpoint; artifact is not yet listed. Overall Android CI must remain IN PROGRESS / NOT ACCEPTED until API 35 and upload complete.
- Current branch HEAD is documentation commit `e3795ef730ec9d4360027244b431411d51ca5709`; Clean Source Guard #47689414849 is SUCCESS on that exact HEAD. The Android CI run above tested code SHA `90ab259e`, not the later documentation HEAD.
- No new branch, PR, algorithm or training changes.

### Final observation checkpoint — 2026-12-07

- Canonical HEAD at checkpoint: `cf2244050803ac56c71be0e1767bde148bd75b7f`.
- Clean Source Guard #47689489107: SUCCESS on this exact HEAD.
- Android CI #47688582171 remains attached to code SHA `90ab259eaba2017a26e6d6ae9ef804983f9f9e6f`; steps 15–20 PASS, step 21 Android API 35 SQLite instrumentation remains IN PROGRESS. No failures are reported, but no final result/artifact is available yet.
- Attempt to retrieve active job logs returned GitHub `404 BlobNotFound`; this is a log-download limitation while the job is running, not a test failure. Artifact list for that run is still empty.
- Do not promote the partial run to a complete CI PASS. Re-run/obtain full Android CI for the latest documentation HEAD after instrumentation outcome is known.
- Current source inventory: 260 tree entries, 223 blobs, 88 production Kotlin files, 59 unit-test Kotlin files, 8 instrumentation Kotlin files.

### Final CI acceptance — Android run #47688582171

- Exact tested code SHA: `90ab259eaba2017a26e6d6ae9ef804983f9f9e6f`; Android CI conclusion: SUCCESS.
- Steps 15–22: Android 11+ platform gate PASS; Kotlin compile PASS; Unit Tests PASS; Debug APK build PASS; signing certificate PASS; KVM PASS; Android API 35 SQLite instrumentation PASS; artifact upload PASS.
- Independently parsed test XML: 408/408 Unit Tests + 23/23 Android API 35 instrumentation = **431/431 PASS**; failures=0, errors=0, skipped=0; 59 unit XML suites.
- Artifact ID `16004034755`, name `LOTOSI-Android-CI-Results`, size 3,166,948 bytes, 180 ZIP entries, CRC PASS.
- Artifact SHA-256 `6038b7f514a57066baebcc9ae44cd6afa4bc36ee0fa28666758ac1a5149aa9cd`; independently calculated and matches GitHub artifact digest.
- APK: `app-debug.apk`, 7,994,300 bytes, SHA-256 `754a432bd14fa11e05d5112b84af7915744f27d06e54887b362c9e10aa2a483f`.
- Clean Source Guard #47689563174: SUCCESS on current documentation HEAD `dad8d690e5125b02170210d8e87adb3a1c8f1ee6`. The Android CI above tested code SHA `90ab259e`; later commits on main were documentation-only log updates.
- Current branch inventory: `main` only; open PR count 0. Tree inventory: 260 entries, 223 blobs, 88 production Kotlin, 59 unit-test Kotlin, 8 Android instrumentation Kotlin files.
- Physical-device install/update, owner app-private backup inspection, actual receipt counts and real stored G3 OOS: NOT RUN / UNKNOWN. CI fixtures do not count as production receipts. AI Training, checkpoint resume and Promotion remain DISABLED.

### Closeout checkpoint — 2026-12-07

- Canonical HEAD: `94c65bfe9c875997a941d9f3bab4e9f9bd6b0452`; Clean Source Guard #47689715749 SUCCESS on this exact SHA.
- Android CI #47688582171 SUCCESS on tested code SHA `90ab259eaba2017a26e6d6ae9ef804983f9f9e6f`; independently verified 431/431 (408 Unit + 23 Android API 35), no failures/errors/skips.
- Artifact #16004034755: 180 entries, CRC PASS, SHA-256 `6038b7f514a57066baebcc9ae44cd6afa4bc36ee0fa28666758ac1a5149aa9cd` matching GitHub digest. APK SHA-256 `754a432bd14fa11e05d5112b84af7915744f27d06e54887b362c9e10aa2a483f`.
- Current branch inventory: `main` only; open PRs: 0. Tree: 260 entries / 223 blobs / 88 production Kotlin / 59 unit-test Kotlin / 8 instrumentation Kotlin.
- Code commits after tested SHA are only documentation/task-log commits; latest Clean Source Guard passes on the final documentation HEAD.
- Remaining external acceptance: install/update on owner's Android device without clearing data; export actual `LOTOSI_BACKUP_*.zip`; independently inspect app_files/g3-candidate-banks, app_files/g3-top10-forecast-receipts, app_files/forecast-evaluations, app_files/g3-candidate-oos-reports; only execute real stored G3 OOS if complete, unambiguous, prospectively frozen receipts and exact TRUE actual evidence exist. These device data remain UNKNOWN / NOT RUN.
- No synthetic/retroactive forecast or result was created. Predictor, weights, training data and production pipeline unchanged. AI Training, checkpoint resume and Promotion remain DISABLED.


### GitHub self-test checkpoint — 2026-12-07 — G3 UI wiring audit + Source Guard

- Baseline at start: `fab24c4df8ad937048f3af703106997456c3e016`; canonical branch: `main`.
- Current source reinspection corrected stale audit wording: `DashboardUiEvent` declares G3 bank-declaration, freeze, evaluation and stored-OOS events; `DashboardViewModel` dispatches bank creation/freeze/evaluation; `MainActivity` passes all three callbacks; `DashboardScreenRenderer` exposes Candidate Bank dialog and freeze/evaluate actions. This supersedes the prior D5/G3 handoff gap statement for current source wiring only.
- Verified files and blob SHAs:
  - `DashboardUiEvent.kt`: `d9a1768a464db36a61e2befd47943931e0b7dce9`
  - `DashboardViewModel.kt`: `1e853d86b5f1e67345ae87b6fbb23e141eedc7f7`
  - `DashboardScreenRenderer.kt`: `7f07a102203f9a7c341ed303d15643655bf7a4a4`
  - `MainActivity.kt`: `cf0bbd7be642ddc4c14f1f3727bc941c8d2072ec`
  - `AppContainer.kt`: `30773a7501aa53639e05b08f4f3549db17d2da4a`
- Triggered push-only Clean Source Guard by a workflow-file no-op commit; this did not change application source. Commit: `20375af5ec0b29aa1cfb0fcd759d16f75133f661`.
- Clean Source Guard run `47690160136`: SUCCESS. Binary/nested-archive scanner PASS; operational-source policy scan PASS; 2-of-3 quorum lock PASS; reference ZIP workflow isolation PASS.
- Android CI is defined with `workflow_dispatch`, but the available GitHub connector exposes no Actions workflow-dispatch operation. A no-op workflow-file push does not satisfy Android CI's path filter; therefore no new Android compile/unit/APK/emulator run was started in this checkpoint. Previous Android CI 431/431 PASS remains the latest verified Android test result.
- Source audit disposition: G3 UI wiring is now present in current source; no new UI source change needed in this pass. Real on-device receipt counts and prospective G3 OOS remain UNKNOWN / NOT RUN pending a real LOTOSI app backup. No test fixtures are treated as device receipts.
- No algorithm, formula, weights, training inputs, provider roster/quorum, canonical history, or production pipeline changed. AI Training, checkpoint resume and Promotion remain DISABLED.
- Repository branch inventory remains `main` only; open PRs: 0.


### TASK AUDIT — 2026-12-07 — Pool/store inventory, algorithm coverage, duplicate-path and cutoff-leakage fix

**Canonical source baseline:** `main` code commit `43b845c97110c33b212094747b2b427c647bc1b8`  
**Scope:** source-level audit and fail-closed correction; no production predictor, formula/weights, historical data or training state changed.

#### 1. Data inventory, counted without conflating logical pools and storage

- Logical data pools: **5**
  - `POWER_POOL` → `POWER_6_55`
  - `MEGA_POOL` → `MEGA_6_45`
  - `LOTTO_POOL` → `LOTTO_5_35`; `DAY_13` and `NIGHT_21` remain separate snapshot/session identities
  - `THREED_SHARED_POOL` → `MAX_3D`
  - `MAX_3D_PRO_POOL` → `MAX_3D_PRO`
- Three numeric pools expose 3 A/B/C logical subsets each: **9 analysis subsets**, not separate persisted pools.
- AppContainer wires **14 durable persistence components** (12 file-backed store directories + canonical SQLite history/audit + SharedPreferences draw-sync checkpoint). The 14 consist of raw evidence, canonical history, sync checkpoints, dataset snapshots, feature semantic catalog, feature artifacts, numeric forecast receipts, shared Evaluation receipts, G3 Candidate Banks, G3 Top-10 Forecast receipts, G3 OOS reports, P6 paired reports, neural checkpoints and training receipts.
- Architecture registry now lists 14 durable components + 1 logical-view descriptor + 1 planned/unimplemented Model Registry = 16 descriptors. Physical device files/record counts remain UNKNOWN without the current app-private backup; repository code cannot prove actual stored row/file counts.

#### 2. Defects corrected

- Removed the orphan `3D_PLUS` alias from `THREED_SHARED_POOL`. It was not in the five-product catalog and did not have a management route; `MAX_3D_PRO` already has its own pool. Historical stored bytes are not migrated or deleted.
- Added a regression contract that the union of pool product IDs equals the five-product catalog exactly once, and unknown/legacy `3D_PLUS` does not route.
- Reconciled `LOTOSIArchitectureTopology` with the repositories actually instantiated in `AppContainer`. Evaluation and G3/P6 OOS report stores are now represented as implemented storage; Model Registry remains NOT_IMPLEMENTED.
- Closed a historical snapshot evidence-time leakage gap: `CreateDatasetSnapshotUseCase` already checked draw time against cutoff, but did not bound raw-source `retrievedAt` by that cutoff. It now rejects evidence retrieved after the requested snapshot cutoff; equality remains inclusive.
- Added positive/negative regression cases for evidence exactly at cutoff (accepted) and evidence after cutoff (rejected).

#### 3. Code/test commits

- `d89cf053e131b9c912123e4e2879bb27d08301a1` — remove orphan 3D alias
- `3a75d9d8be35f5a123218c7af749a32b132c1086` — enforce one pool per catalog product
- `1fd82f60c5d304edf7922f404edc17725fc5b99f` — enumerate real persistence stores
- `bef047c1fd4d631a2a1ef66a4b08c5ed1c9ebd6d` — storage topology tests
- `66ebc3399dd38f8d9e33b648a15f7422860b97aa` — reject post-cutoff source evidence
- `43b845c97110c33b212094747b2b427c647bc1b8` — cutoff-boundary regression tests

#### 4. Model/learning audit — exact disposition

- Five per-product Model IDs exist in the management route registry. These IDs are ownership/routing metadata, not five live model runtimes.
- Three predictive SHADOW engine families exist: six-number online logistic; 3D V3.2 all-prize; 3D prospective SPECIAL. The SPECIAL engine exposes four distinct method candidates (`ALL_HISTORY`, `RECENT_100`, `BLEND_60_40`, `ADAPTIVE`); V3.2 currently freezes one `ADAPTIVE_FINAL` candidate. One 3D Monte Carlo random-control engine is a validation baseline, not a predictive learner.
- No dedicated Lotto 5/35 predictor is present. Six-number and 3D engines do not cover that schema.
- The existing engines' chronological replay/adaptive calculation is not the requested end-to-end learning loop from previously issued, frozen forecasts. Evaluation receipts are persisted and include hit/miss/error diagnostics, but there is no feedback-replay learner that consumes those receipts, no production neural trainer, no true checkpoint decoder/resume, and no Model Registry/Champion activation.
- Numeric and G3 per-target outcomes intentionally share the single `forecast-evaluations/` journal. Do not create a second feedback journal. G3 forecasts use a distinct typed receipt because their scope/format differs; OOS/P6 reports are aggregate artifacts, not duplicated per-draw evaluations.
- P6 statistical diagnostics already include exact hypergeometric baseline, 10,000+ moving-block bootstrap, Newey–West/HAC DM, Ljung–Box, runs, Holm adjustment, Welford sample variance/Bessel correction and Student-t intervals. Adding another unreviewed metric or duplicated evaluation path is not the next priority.

#### 5. GitHub acceptance

- Clean Source Guard run `47691520262` on exact commit `43b845c97110c33b212094747b2b427c647bc1b8`: **SUCCESS**.
- Android CI run `47691520254` on the same exact commit: **IN PROGRESS** at log time. Android 11+ platform gate and Kotlin compile: PASS; Unit Tests were running; APK build/signing and API 35 instrumentation were not yet completed. Do not mark Android suite PASS until the workflow concludes.
- Tree inventory: 260 entries / 223 blobs / 88 production Kotlin / 59 unit-test Kotlin / 8 Android instrumentation Kotlin files.
- Branch inventory: `main` only; open PR count 0.

#### 6. Next implementation sequence — no formula invention

1. Build a **read-only Feedback Replay Dataset** derived from the existing shared Evaluation journal plus the exact frozen forecast receipt and canonical TRUE actual; validate forecast hash, product/slot/target, evidence, uniqueness and strict-prior cutoff. Do not create a second persisted feedback journal.
2. Add a product/training-stream/scope Model Registry and explicit candidate metadata with one independent stream per product. Lotto DAY_13 and NIGHT_21 share the same AI_LOTTO registry/model/checkpoint and Candidate/Champion/Challenger state; slot remains only in exact draw/forecast/evaluation identity. Max 3D and Max 3D Pro remain separate products and models. Registry is metadata first; it must not auto-select a Champion.
3. Connect current source-backed SHADOW engines to a common candidate-evaluation contract only where their prediction semantics can be represented exactly. Do not invent ticket construction for the six-number scorer or combine V3.2 with SPECIAL.
4. Add an approved Lotto 5/35 baseline/predictor family before claiming complete five-product forecast coverage.
5. Only after feedback replay and multi-candidate rolling OOS are accepted, define the actual model runtime/architecture, typed checkpoint/resume state and controlled Challenger updates. AI Training, checkpoint resume and Promotion remain DISABLED until separate approval and full gates.

No algorithm weights, training inputs, canonical history, provider/quorum policy or production forecast path were modified. 


## Product identity correction — Max 3D / Max 3D+ — 2026-12-07

- Owner clarification: **MAX 3D and MAX 3D+ are one and the same game**, not two products. `MAX_3D` is the only product ID; the user-facing catalog label is now `Max 3D / Max 3D+`.
- They share exactly one logical data pool `THREED_SHARED_POOL` and one product model route `AI_MAX3D`. The string `3D_PLUS` is not a second catalog product, pool member, model ID, forecast track or training track.
- **Max 3D Pro remains independent**: product `MAX_3D_PRO`, pool `MAX_3D_PRO_POOL`, model route `AI_MAX3D_PRO`. No Max 3D/Max 3D Pro history, feature data, forecast receipts or model state may cross.
- Each actual product retains its own pool + model identity. A plus sign in the Max 3D display name does not create another training track.
- Regression tests now assert the single catalog identity/label, single shared pool, and distinct Max 3D vs Max 3D Pro model/pool routes.
- This is a catalog/routing clarification only. No draw schedule, predictor equation, weights, historical results, training data, source/quorum policy or production training state changed. AI Training, neural checkpoint resume and Promotion remain DISABLED.


### Owner correction — Lotto 5/35 unified learning stream — 2026-12-07

- LOTTO_5_35 has exactly one training/model stream. DAY_13 and NIGHT_21 are both chronological input events to the same `LOTTO_POOL / AI_LOTTO` stream.
- A Lotto Dataset Snapshot/Feature Schema for learning uses `ALL_SESSIONS`; it is not allowed to create a new training snapshot, feature schema, model state, weight set or checkpoint for only DAY_13 or only NIGHT_21.
- Exact draw ID, draw time and session label remain on canonical draw identities and forecast targets only, so evaluation cannot compare the wrong result to a forecast.
- Implemented on `main` in `0d35f5b` / `6087ae3`. AI training execution, checkpoint resume activation and Promotion remain DISABLED pending the separate runtime/evaluation gates.

## TASK RECORD — 2026-12-07 — P3 FEATURE STORE READINESS AUDIT / G2 DASHBOARD CONNECTION

**Task ID:** P3-FEATURE-STORE-READINESS-2026-12-07  
**Canonical repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Branch:** `main` only  
**Application code HEAD:** `617a4193bbd627058a29c3b0fefae6e0bae90da6`  
**Documentation HEAD before this log append:** `fef78f994b09b7fc48a1236fddf9e48e9d846ef7`

### 1. Scope and immutable boundaries

- Connected the P3 Feature Store inventory as a read-only Archive action.
- Preserved G2 six-number diagnostic as SHADOW-only; it ranks numbers but does not construct tickets or issue Forecast/Evaluation receipts.
- No algorithm, predictor weight, formula, training input, historical record, provider roster, 2-of-3 quorum, or production Training/Promotion behavior was changed.
- No synthetic source evidence, catalog approval, feature definition, calculator, forecast receipt, evaluation receipt, or device-private data was created.
- No branch, parallel source tree, or ZIP baseline was created.

### 2. P3 implementation recorded

Code commits:
- `f4645b306b64311ec069d5776f9678c85ea6bedd` — initial P3 read-only inventory domain/UI integration.
- `617a4193bbd627058a29c3b0fefae6e0bae90da6` — loop-exit and snapshot-audit test corrections.

New/changed application paths include:
- `app/src/main/java/com/lotosi/app/domain/InspectFeatureStoreInventoryUseCase.kt`
- Dashboard event/state/reducer/ViewModel/factory/MainActivity wiring.
- `app/src/test/java/com/lotosi/app/domain/InspectFeatureStoreInventoryUseCaseTest.kt`
- Dashboard reducer tests.

The Archive audit validates artifact identity and embedded dataset, validated-reader read-back, exact source snapshot/history fingerprint/product/pool/slot/cutoff lineage, schema-bound catalogs, APPROVED evidence, and exact `formulaId + formulaVersion` calculator coverage. Catalogs without an independently discoverable matching schema remain UNRESOLVED.

Production calculator registry is deliberately empty. The audit is read-only and does not invoke the feature builder or Training.

### 3. Current connection status

- **G2:** Home → verified snapshot → existing six-number SHADOW scorer → Top-20 ranking and lineage metadata is connected. Ticket/candidate construction, Forecast Receipt and exact-target Evaluation remain unimplemented because no reviewed ticket-selection/candidate contract is approved.
- **G3:** Source audit indicates the session-bound SHADOW lifecycle is connected; it remains descriptive and does not authorize Promotion.
- **P3:** Archive → read-only Feature Store readiness inventory is connected. Production build remains BLOCKED pending approved semantic definitions, formula/version, units, lookback, cutoff/missing-value/range policy, approval evidence, and matching deterministic calculators.
- **P7:** Training executor, neural runtime, typed checkpoint decoder and resume remain DISABLED.

### 4. CI evidence — exact commits only

For application code commit `617a4193bbd627058a29c3b0fefae6e0bae90da6`:
- Android CI run [#47716497208](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47716497208): **SUCCESS** on exact code commit `617a4193bbd627058a29c3b0fefae6e0bae90da6`.
- All Android CI steps completed PASS: canonical main checkout/source-tree gate, JDK 17, Gradle 8.9, Android SDK 35, raw-capture fixture extraction and SHA-256 check, provider fixture/admission path scan, Android 11+ platform gate, Kotlin compile, unit tests, Debug APK build, signing-certificate verification, KVM setup, SQLite integration tests on Android API 35, and artifact upload.
- This PASS applies to code SHA `617a4193...` only; it is not transferred to later commits.
- Clean Source Guard [#47716497210](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47716497210): **SUCCESS** on exact code commit `617a4193...`.

For documentation HEAD `fef78f994b09b7fc48a1236fddf9e48e9d846ef7`:
- Clean Source Guard [#47716796927](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47716796927): **SUCCESS**.
- Android CI was not yet verified on the documentation-only HEAD; do not transfer the app CI result to a different SHA.

### 5. Repository inventory at documentation HEAD

- Git tree: **266 entries / 229 blobs**.
- Kotlin production files: **90**.
- Kotlin unit-test files: **61**.
- Kotlin instrumentation-test files: **8**.
- Workflow YAML files: **5**.
- Branch inventory: exactly `main`; `main.protected=false` at last branch-list check.

### 6. Next sequence

1. Verify the pending API 35 instrumentation result for run #47716497208. If failed, inspect the exact failing test/log and make a narrow correction on `main`; do not mark full Android CI PASS prematurely.
2. Continue the G2 receipt/evaluation boundary audit. A six-number score ranking is not a ticket; do not infer ticket construction, number-count policy, combination policy, or a forecast receipt from Top-20 ranks.
3. Keep P3 builder fail-closed until reviewed production feature definitions and deterministic calculators are supplied and approved. No formula or calculator may be invented to make the status green.
4. Keep one canonical source tree and one `main` branch. Append every completed task and exact CI evidence to this log.

**Disposition:** P3 read-only Dashboard integration implemented; application CI instrumentation still IN PROGRESS; P3 production feature build BLOCKED by missing approved definitions/calculators. No production prediction or training behavior changed.

## TASK RECORD — 2026-12-07 — FEEDBACK REPLAY DATASET READINESS (READ-ONLY)

**Task ID:** FEEDBACK-REPLAY-DATASET-READINESS-2026-12-07  
**Canonical repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Branch:** `main` only  
**Code commit:** `2beaa2ca96f588bae4022a7dd59d3c0cfba5506f`  
**Parent baseline:** `b6d48b3ab4e4ca3e7fa6ce53195e2b44145d12d6`

### 1. Implementation

Added `InspectFeedbackReplayDatasetUseCase` as a read-only projection over the existing:
- `ForecastReceiptStore.readAll()`
- `ForecastEvaluationStore.readAll()`
- `CanonicalDrawHistoryReader.readPoolHistory()`

The Archive UI now exposes an explicit **FEEDBACK REPLAY DATASET · READ ONLY** inspection action. It reports valid/invalid Forecast and Evaluation entries, eligible replay sample count, orphan evaluations, typed G3 evaluations kept separate, strict-cutoff exclusions, missing canonical actuals, lineage mismatches, duplicate forecast run IDs and conflicting evaluation identities.

Admission checks:
- Revalidate immutable Forecast Receipt and Evaluation Receipt content digests.
- Require exact parent `forecastRunId + forecastReceiptSha256` linkage.
- Require exact product, slot, target draw instant and optional draw ID.
- Require the evaluation local date to match the frozen target date.
- Require forecast input cutoff, forecast creation, target draw and evaluation time to be strictly earlier than the caller's cutoff.
- Resolve exactly one canonical actual from its product pool, exact millisecond target and exact draw slot.
- Require actual identity, payload and source-evidence SHA map to match the Evaluation Receipt byte-for-byte at the domain-value level, and re-run canonical `TRUE`/pool/payload/evidence integrity validation.
- Exclude duplicate Forecast run IDs and conflicting evaluations for the same forecast target; do not pick a winner.
- G3 evaluations carrying typed Top-10 diagnostics are counted separately and not folded into this generic replay dataset.

### 2. Changed files

New:
- `app/src/main/java/com/lotosi/app/domain/InspectFeedbackReplayDatasetUseCase.kt`
- `app/src/test/java/com/lotosi/app/domain/InspectFeedbackReplayDatasetUseCaseTest.kt`

Updated:
- `app/src/main/java/com/lotosi/app/AppContainer.kt`
- `app/src/main/java/com/lotosi/app/MainActivity.kt`
- `app/src/main/java/com/lotosi/app/presentation/DashboardScreenRenderer.kt`
- `app/src/main/java/com/lotosi/app/presentation/DashboardUiEvent.kt`
- `app/src/main/java/com/lotosi/app/presentation/DashboardUiState.kt`
- `app/src/main/java/com/lotosi/app/presentation/DashboardUiStateReducer.kt`
- `app/src/main/java/com/lotosi/app/presentation/DashboardViewModel.kt`
- `app/src/main/java/com/lotosi/app/presentation/DashboardViewModelFactory.kt`
- `app/src/test/java/com/lotosi/app/presentation/DashboardUiStateReducerTest.kt`

### 3. Safety boundary

- No new journal, file store, generated feedback data, or synthetic canonical row.
- No ticket selection, ranking, scoring rule, model weight, neural architecture, training, resume, or promotion change.
- This is a read-only dataset projection, not permission to start training.
- G2 SHADOW Top-20 ranking remains distinct from ticket candidates and cannot be used as a Forecast Receipt without an approved candidate/ticket contract.

### 4. Verification status at log time

- Clean Source Guard run [#47717958327](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47717958327): **SUCCESS** on exact code commit `2beaa2ca...`.
- Android CI run [#47717958304](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47717958304): **SUCCESS** on exact code commit `2beaa2ca96f588bae4022a7dd59d3c0cfba5506f`.
- All steps PASS: Android 11+ platform gate, approved-provider raw-capture fixture SHA verification and admission-path scan, Kotlin compilation, full unit tests including Feedback Replay, Debug APK build, stable debug signing-certificate verification, KVM setup, SQLite integration tests on Android API 35, and artifact upload.
- Artifact: `LOTOSI-Android-CI-Results`, artifact ID `16015743544`, SHA-256 `e4bb03ce753bc5d638edb29d4a768599202c1f9dd96de76b8069ec9a0afc3958`, expires 2026-12-20.
- Clean Source Guard [#47717958327](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47717958327): **SUCCESS** on exact code SHA `2beaa2ca...`.
- Prior P3 Android CI [#47716497208](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47716497208): **SUCCESS** on application code commit `617a4193...`; this result is not substituted for the current commit's CI.

### 5. Repository inventory at code commit

- Git tree: **268 entries / 231 blobs**.
- Kotlin production files: **91**.
- Kotlin unit-test files: **62**.
- Kotlin instrumentation-test files: **8**.
- Branch inventory: exactly `main`; no feature branch created.

**Disposition:** Read-only Feedback Replay inspection connected to Archive and tests added. Await Android CI #47717958304 for compile, unit, APK and API 35 instrumentation acceptance.

## TASK RECORD — 2026-12-07 — MODEL REGISTRY METADATA / ARCHIVE INVENTORY

**Task ID:** MODEL-REGISTRY-METADATA-2026-12-07  
**Code commit:** `edca1443e96e88229d32a90d5e2f23ce842a076b`  
**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN` · **Branch:** `main` only

### 1. Implemented

Added a code-defined, read-only metadata registry for the five product model streams and exposed it in Archive.

| Model stream | Product / pool | Current inventory |
|---|---|---|
| `AI_POWER` | Power 6/55 / POWER_POOL | Existing six-number online-logistic SHADOW per-number scorer |
| `AI_MEGA` | Mega 6/45 / MEGA_POOL | Same source-backed scorer identity, isolated product stream |
| `AI_LOTTO` | Lotto 5/35 / LOTTO_POOL | One shared `ALL_SESSIONS` stream (DAY_13 + NIGHT_21); no predictor registered |
| `AI_MAX3D` | Max 3D / THREED_SHARED_POOL | SPECIAL-only methods, V3.2 all-prize pooled method, separate random-control baseline |
| `AI_MAX3D_PRO` | Max 3D Pro / MAX_3D_PRO_POOL | Same source families but independent product/model/pool stream |

Exact source identities and method IDs are taken from the existing SHADOW engines and `ThreeDigitCandidateBankCodec.supportedMethodIds`. Random-control is explicitly a baseline diagnostic, not a prediction candidate.

### 2. Safety and scope

- Metadata-only and code-defined. No durable Model Registry files/store or model loader were introduced.
- No Champion is assigned.
- Candidate selection, Training and Promotion remain OFF.
- Lotto 5/35 retains one shared training-stream identity across both sessions.
- Max 3D and Max 3D Pro retain independent model and pool identities.
- SPECIAL-only and V3.2 all-prize pooled scopes remain separate.
- No scorer formula, weights, predictor behavior, training data, canonical history, provider/quorum policy or forecast/evaluation journal changed.

### 3. Files

New:
- `app/src/main/java/com/lotosi/app/domain/LOTOSIModelRegistry.kt`
- `app/src/test/java/com/lotosi/app/domain/LOTOSIModelRegistryTest.kt`

Updated:
- `app/src/main/java/com/lotosi/app/presentation/DashboardUiState.kt`
- `app/src/main/java/com/lotosi/app/presentation/DashboardUiStateReducer.kt`
- `app/src/main/java/com/lotosi/app/presentation/DashboardScreenRenderer.kt`
- `app/src/test/java/com/lotosi/app/presentation/DashboardUiStateReducerTest.kt`

### 4. Verification checkpoint — exact code SHA

- Clean Source Guard [#47720545813](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47720545813): **SUCCESS** on `edca1443...`.
- Android CI [#47720545835](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47720545835): **IN PROGRESS** on the same exact SHA.
- Android 11+ minimum platform: **PASS**.
- Kotlin compilation: **PASS**.
- Full unit tests, including new Model Registry and Dashboard mapping tests: **PASS**.
- Debug APK build: **PASS**.
- Stable debug signing certificate: **PASS**.
- KVM setup: **PASS**.
- Android API 35 SQLite instrumentation: **IN PROGRESS** at this log checkpoint.
- APK/report artifact upload: **PENDING**.

### 5. Source inventory at code commit

- Git tree: **270 entries / 233 blobs**.
- Kotlin production files: **92**.
- Kotlin unit-test files: **63**.
- Kotlin instrumentation-test files: **8**.
- Branch inventory: `main` only.

**Disposition at log time:** Metadata registry and Archive display implemented; compile/unit/APK/signing gates PASS. Overall Android CI is not yet accepted until API 35 instrumentation and artifact upload complete.


### 6. Final closeout — Model Registry CI

- Android CI [#47720545835](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47720545835): **SUCCESS** on exact application code SHA `edca1443e96e88229d32a90d5e2f23ce842a076b`.
- All 22 workflow steps completed successfully, including Android 11+ platform verification, Kotlin compilation, full unit tests, Debug APK build, stable signing-certificate verification, KVM setup, Android API 35 SQLite instrumentation, and artifact upload.
- Artifact: `LOTOSI-Android-CI-Results`; ID `16018115855`; size **3,229,195 bytes**; SHA-256 `b0302a8d6e3a208267aba5aba9387a3a535bb262dac81fd69e66ed56abdef71f`; expires **2026-12-21 00:17:45 UTC**.
- Clean Source Guard [#47720545813](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47720545813): **SUCCESS** on the same exact application code SHA.
- The documentation-only follow-up commit `2251413e15a9a4556e7d3c2de20117e78be80af3` also passed Clean Source Guard [#47721213229](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47721213229).
- Inventory at application code SHA: **270 tree entries / 233 blobs; 92 production Kotlin files; 63 Kotlin unit-test files; 8 instrumentation-test files**. Branch inventory: `main` only.

**Final disposition:** Model Registry metadata inventory and Archive display are accepted. This remains a code-defined read-only metadata registry, not a durable registry store or model loader. Candidate selection, Champion, Training, checkpoint resume and Promotion remain OFF.
