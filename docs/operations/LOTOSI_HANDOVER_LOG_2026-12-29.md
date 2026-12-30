# LOTOSI – Nhật ký công tác và kế hoạch thống nhất luồng dữ liệu

- Ngày lập: 2026-12-29
- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`
- PR đang làm việc: [#52](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/pull/52)
- Branch: `fix/draw-sequence-main-six-only`
- HEAD tại thời điểm lập: `31b58a6fe8ffbc4117de83dbb9a809e85045634a`
- Trạng thái PR: OPEN, chưa merge.
- Phạm vi: kiểm toán và thống nhất luồng dữ liệu từ ingestion đến Training; không thay đổi thuật toán dự báo/AI weights.

> Nhật ký này ghi nhận các kết quả đã quan sát trong mã nguồn và GitHub Actions tại thời điểm lập. Các mục được đánh dấu “chưa xác minh” không được xem là PASS hoặc đã hoàn thành.

---

## 1. Mục tiêu và nguyên tắc bất biến

Mục tiêu là có **một luồng dữ liệu duy nhất, có lineage rõ ràng cho từng sản phẩm**, từ nguồn đầu vào đến Training:

`Approved Sources → RAW → Parse/Normalize → Quorum → Canonical → 161 Draw IDs → Snapshot → Feature → Training Admission → Neural Trainer → Checkpoint/Receipt`

Nguyên tắc bắt buộc:

1. Tách riêng luồng của 5 sản phẩm: `MEGA_6_45`, `POWER_6_55`, `LOTTO_5_35`, `MAX_3D`, `MAX_3D_PRO`.
2. Thu thập và lưu toàn bộ phản hồi RAW của cả 5 sản phẩm trước khi bắt đầu xác minh/quorum hoặc ghi Canonical.
3. RAW giữ tối đa 200 mã kỳ tự nhiên mới nhất liên tiếp cho mỗi product stream; phải giữ capture gốc, provenance và SHA-256.
4. Chỉ dữ liệu vượt quorum 2/4 và validation đúng schema mới được ghi vào Canonical History.
5. Training input là đúng 161 natural Draw IDs liên tiếp mới nhất đã verified và hợp lệ schema cho từng sản phẩm.
6. Lotto 5/35 là một stream `ALL_SESSIONS`; mỗi kỳ giữ metadata phiên `DAY_13`/`NIGHT_21`, không tách thành hai model stream.
7. Draw ID là mã kỳ chính thức (mã kỳ), product-scoped. Ngày/phiên là metadata độc lập, không được dùng để thay thế mã kỳ.
8. Không có universal 365-calendar-day coverage gate.
9. Không fetch lặp gây anti-bot. Giữ cooldown, checkpoint, giới hạn tần suất và tái sử dụng capture đã lưu.
10. Không thay đổi nguồn dữ liệu đã duyệt, quy tắc quorum, thuật toán dự báo, AI weights, training algorithm hoặc production pipeline trái với phạm vi được duyệt.
11. Không xóa raw evidence, immutable captures, Canonical History hoặc legacy source trước khi có migration/backup/read-back audit được duyệt.
12. Không merge PR #52 hoặc thay đổi main khi chưa có chỉ thị rõ.

## 2. Trạng thái Git và các commit đã ghi nhận

PR #52 vẫn OPEN, chưa merge. Main không được thay đổi trong phạm vi thao tác này.

Các commit đã được ghi nhận trong lịch sử công việc:
- `11cf95ffd4ccf79266887cda83e84d52a3f9637a` – tạo 5 product RAW reservoirs.
- `0e9585dcc918ea369015285da8b6e20245a3910a` – bổ sung migration RAW capture cũ vào product reservoirs.
- `5790897632d0a6eef9a2b29d027800dc4b05699a` – migration legacy capture qua router theo product.
- `c593fe5ae44655857b11374469f3b36ce5dcfc4d` – chuyển các thành phần đồng bộ/restore/export sang hợp đồng RAW store chung và bổ sung thống kê/import/export tổng hợp.
- `da0b800bd45596bf7d3d71dea56e630290fb3b76` – duy trì tương thích với test adapter cũ bằng default interface operations.
- `c76b1809fff7a37852261740bdc946a608d62819` – thêm test cho định tuyến 5 bể và archive round-trip; sửa cách đếm body blob duy nhất.
- `31b58a6fe8ffbc4117de83dbb9a809e85045634a` – cập nhật test migration để xác nhận legacy RAW source vẫn được giữ lại.

HEAD phải được kiểm tra lại trước mọi lần ghi code tiếp theo; không mặc định SHA trong tài liệu này vẫn là HEAD mới nhất.

## 3. Hiện trạng kho dữ liệu – phân biệt bể RAW và kho logic

### 3.1 Năm bể RAW vật lý

Mã nguồn `MasterRawLakeStorage.kt` tạo 5 thư mục RAW:
- `master-raw-lake/unparsed-captures/MEGA_6_45`
- `master-raw-lake/unparsed-captures/POWER_6_55`
- `master-raw-lake/unparsed-captures/LOTTO_5_35`
- `master-raw-lake/unparsed-captures/MAX_3D`
- `master-raw-lake/unparsed-captures/MAX_3D_PRO`

Router: `FiveProductRawReservoirStore`. Việc tách bể ở cấp lưu trữ đã có trong code. Điều này không đồng nghĩa mỗi sản phẩm đã có pipeline độc lập hoàn chỉnh.

### 3.2 Các kho logic trong chuỗi đang rà soát

Có thể nhận diện 12 kho logic/tầng lưu trữ:
1. Năm RAW product reservoirs.
2. Immutable Source Evidence repository (một repository dùng chung, phân vùng logic qua product/draw identity).
3. Canonical Draw History (SQLite dùng chung, product-scoped).
4. Dataset Snapshot repository.
5. Feature Artifact repository.
6. Feature Semantic Catalog repository.
7. Neural Checkpoint repository.
8. Training Receipt repository.

Tổng đếm: 5 RAW + 7 kho logic dùng chung = 12 kho logic theo cách phân loại này. Đây không phải số bảng SQLite hoặc số file thực tế. Không cộng các tầng xử lý không phải kho thành “bể dữ liệu”.

### 3.3 Các repository khác cần phân loại riêng

Có thêm các kho audit, checkpoint đồng bộ, backup, forecast/OOS, candidate bank và các báo cáo. Chúng không tự động là một phần của chuỗi đầu vào Training 161 kỳ. Phải kiểm kê riêng và không gộp vào con số 12 trên.

## 4. Các phát hiện đã xác nhận từ mã nguồn

### 4.1 Coordinator đang trộn intake và verification

Trong `BulkSourceReservoirCoordinator.run()`, danh sách 5 tasks được xử lý lần lượt. Mỗi task gọi `collectProduct()`. Bên trong `collectProduct()` thực hiện nhiều giai đoạn:
- Đọc/replay RAW discovery captures.
- Fetch discovery indexes.
- Parse candidate observations.
- Ghi `StoredSourceEvidence`.
- Chuẩn hóa và nhóm Draw IDs.
- Xử lý metadata quorum.
- Tạo candidate identities.
- Chạy verifier và exact-ID lookup.
- Gọi `manualRefresh.refresh()`, là đường ghi Canonical chính.

Do đó, hiện tại sản phẩm thứ nhất có thể bước sang Evidence/Quorum/Canonical trước khi intake của cả 5 sản phẩm hoàn tất. Điều này **không đáp ứng** yêu cầu “lấy toàn bộ dữ liệu về trước, xác minh sau”.

### 4.2 VietVuDanh chưa dùng cùng RAW capture path

Các nguồn HTML được fetch qua `fetchSource()`, sử dụng `RawWebsiteCaptureClient` nếu được inject và lưu vào RAW store trước khi parse.

Riêng `VIETVUDANH_GITHUB` đang được tải trực tiếp bằng `httpFetcher.fetch(source, url)` rồi parse NDJSON. Không đi qua `RawWebsiteCaptureClient`, nên chưa có capture UNPARSED đồng nhất với ba nguồn HTML còn lại. Đây là lỗ hổng intake/provenance cần xử lý.

Lưu ý: VietVuDanh NDJSON không có session cho Lotto; code hiện bind record vào session chỉ khi match chính xác product + Draw ID + date + result với quan sát có metadata phiên. Không được tự suy đoán session.

### 4.3 Evidence được ghi trước quorum, nhưng trong cùng coordinator

Các parsed captures được append vào Immutable Evidence trước bước 2-of-4 để giữ lại bằng chứng chưa verified. Nguyên tắc lưu evidence chưa verified là hợp lý; vấn đề là thao tác này đang nằm trong cùng phương thức thực hiện cả intake lẫn verification và được chạy theo từng sản phẩm. Cần định nghĩa lại rõ ranh giới:
- RAW capture: trước parse.
- Parsed/unverified evidence: chỉ sau khi giai đoạn RAW intake toàn hệ thống hoàn tất và parser pass.
- Canonical: chỉ sau quorum + schema + identity/metadata checks.

Không được đưa unverified evidence vào Canonical hoặc Training.

### 4.4 RAW inventory và cách tính 200

`RawWebsiteCaptureInventory` đọc các capture đã lưu, parse discovery bodies bằng production parser và tính:
- capture count,
- parsed candidate count,
- distinct natural Draw ID count,
- ambiguous IDs,
- payload conflicts,
- contiguous count từ Draw ID mới nhất.

Hàm `contiguousLatestCount` hiện giả định natural Draw IDs là số dương liên tiếp từng đơn vị: từ mã kỳ lớn nhất lùi từng 1 đến khi gặp gap. Đây chỉ đúng nếu hợp đồng mã kỳ chính thức của từng product stream đảm bảo tính liên tiếp đó. Giả định này phải được đối chiếu với dữ liệu nhà cung cấp và test thực tế cho cả 5 sản phẩm; không tự động coi ngày tháng hoặc số lượng capture là số kỳ.

RAW target hiện định nghĩa min/max là 200. 200 capture files, 200 parsed candidates hoặc 200 mã kỳ rời rạc không đồng nghĩa 200 mã kỳ liên tiếp.

### 4.5 Lựa chọn 161 kỳ

`TrainingHistoryWindowPolicy.kt` xác định:
- `INPUT_WINDOW_DRAW_COUNT = 161` cho cả 5 sản phẩm.
- Chọn từ natural Draw ID lớn nhất, lùi theo mã kỳ tự nhiên.
- Không dùng timestamp hoặc số ngày lịch để chọn cửa sổ.
- Nếu cửa sổ 161 mã kỳ mới nhất có gap thì chặn, không dùng kỳ cũ để lấp gap.
- Lotto dùng một `ALL_SESSIONS` stream, giữ session ở từng draw row.

Cần kiểm toán thêm xử lý duplicate IDs và 2 session của Lotto: 161 phải là 161 natural mã kỳ, không được đếm một mã kỳ thành hai kỳ do hai phiên hoặc loại nhầm vì metadata session.

### 4.6 Snapshot/Feature/Training

Mã nguồn có:
- `CreateDatasetSnapshotUseCase` kiểm tra Canonical/evidence và gọi TrainingHistoryWindowPolicy.
- `CreateSnapshotAndBuildFeatureDatasetUseCase` điều phối Snapshot → Feature dataset.
- `AdmittedNeuralTrainingPipeline` kiểm tra snapshot identity/integrity, admission, feature lineage, target identity, checkpoint và receipt.

Đây là các lớp kiểm soát có thật trong source code, nhưng chưa có bằng chứng kiểm thử xuyên suốt đủ cho 5 product streams trên cùng một hợp đồng.

### 4.7 Production Neural Trainer chưa được kết nối

Trong `AppContainer.kt`, executor hiện tại trả về `completed=false` với thông báo không có production trainer được wiring. Vì vậy pipeline chưa thực thi huấn luyện production; chỉ có boundary/admission/persistence contract. Không được báo cáo LOTOSI đã huấn luyện thành công cho đến khi adapter thực tế được kết nối và có checkpoint + receipt được xác minh.

## 5. Kết quả GitHub Actions đã kiểm tra

### Workflow run 52530754154
Job Android:
- Source fixture SHA-256 extraction: PASS.
- Operational archive-aware source scan: PASS.
- Minimum Android platform check: PASS.
- Kotlin compile: FAIL do constructor type mismatch sau khi AppContainer chuyển sang FiveProductRawReservoirStore trong khi một số consumers còn yêu cầu concrete FileRawWebsiteCaptureRepository.
- Unit tests/build/instrumentation sau compile: SKIPPED.

Lỗi type mismatch đã được xử lý trong các commit interface/store contract sau đó, nhưng phải kiểm chứng lại trên CI mới.

### Workflow run 52533264358
Job `android-tests`, job ID `162533305604`:
- Source checkout/fixture extraction/scans: PASS.
- Android 11+ platform check: PASS.
- `:app:compileDebugKotlin`: PASS.
- `:app:testDebugUnitTest`: FAIL – 766 tests, 1 failed, 2 skipped.
- Failure: `MasterRawLakeStorageTest.migratesLegacyEvidenceAndUnparsedCapturesLosslesslyIntoTypedNamespaces`, assertion at line 89.
- Nguyên nhân: test cũ yêu cầu xóa legacy RAW capture directory, trong khi chính sách migration copy + read-back yêu cầu giữ nguyên RAW source.
- APK build, SQLite instrumentation và Release tasks: SKIPPED do unit test fail.

Test đã được cập nhật ở commit `31b58a6` để xác nhận legacy source directory/capture còn tồn tại và đọc được. **Chưa có CI run mới xác nhận test này PASS.**

Không được dùng kết quả compile PASS của run 52533264358 để kết luận toàn bộ CI PASS.

## 6. Kế hoạch sửa chữa thống nhất – không vá rời rạc

### Giai đoạn A – Freeze và baseline
1. Fetch PR #52 info và xác nhận HEAD trước mỗi lần cập nhật.
2. Đóng băng main; không merge PR.
3. Lập baseline danh sách source files, repository classes, test counts, workflows và commit SHA.
4. Không thực hiện fetch nguồn xổ số trong quá trình code audit.

Acceptance: có baseline file tree/HEAD chính xác, không có thay đổi ngoài phạm vi.

### Giai đoạn B – Data-flow inventory (read/write map)
Lập bảng cho từng thành phần:
- Input sources và transport.
- RAW store writer/reader.
- Parser entry point.
- Evidence store writer/reader.
- Quorum/metadata verifier.
- Canonical writer/reader.
- Snapshot creator/store.
- Feature builder/store/reader.
- Training admission.
- Trainer/checkpoint/receipt.

Mỗi read/write phải ghi file, class, method, product scope, validation gates và test phủ tương ứng.

Acceptance: không còn đường ghi RAW/Evidence/Canonical ngoài đường đã định nghĩa; không có đường bypass.

### Giai đoạn C – Chuẩn hóa RAW intake 5 sản phẩm
1. Thiết kế một intake contract dùng chung, mỗi product có state/checkpoint độc lập.
2. Bảo đảm 4 approved sources, gồm VietVuDanh, được lưu RAW với provenance phù hợp trước parse. Với NDJSON phải lưu đúng raw bytes, URL, headers, retrieval time, source, product ID, role, HTTP status, SHA-256.
3. Không thay source list/domain/route, không fetch lặp. Tái sử dụng RAW capture đã lưu; giữ cooldown/anti-bot.
4. Thu thập toàn bộ 5 sản phẩm trước bước parser/quorum/Evidence/Canonical.
5. RAW pool giới hạn latest 200 natural mã kỳ liên tiếp/product, nhưng không xóa raw archive cũ nếu chưa có chính sách retention/backup rõ. Phân biệt archive capture với bounded 200-draw view.

Acceptance: test xác nhận cả 5 bể có intake result/state trước khi verification được gọi; VietVuDanh RAW bytes được persist/read-back; SHA-256/provenance hợp lệ; retry idempotent.

### Giai đoạn D – Tách intake khỏi verification/admission
1. Tách chức năng hiện nằm trong `collectProduct()` thành:
   - RAW intake stage – không ghi Evidence hoặc Canonical.
   - Parse/replay stage – offline parse từ RAW.
   - Verification/admission stage – chỉ chạy khi intake toàn bộ 5 sản phẩm đã kết thúc.
2. Persist parsed observations/unverified Evidence sau intake, trước quorum nếu cần giữ bằng chứng.
3. Chạy result quorum 2/4 và metadata quorum riêng; một source tối đa một vote cho mã kỳ.
4. Exact-ID lookup chỉ thực hiện theo source-proven date/slot/Draw ID và cooldown, không crawl history một trang/kỳ.
5. `ManualRefresh` chỉ là đường ghi Canonical duy nhất sau mọi gates.

Acceptance: orchestration test có event barrier/state chứng minh không có bất kỳ quorum hoặc Canonical write trước RAW_INTAKE_COMPLETE cho cả 5 sản phẩm.

### Giai đoạn E – Draw ID, 200 và 161
1. Xác minh Draw ID continuity theo mã kỳ chính thức từ nguồn; không dùng lịch ngày để suy ra số kỳ.
2. Test riêng từng product bằng real source fixtures đã duyệt; test missing ID, duplicate numeric IDs/leading zero, conflicting date/session, invalid codes, Lotto dual sessions.
3. Tách số capture, candidate count, distinct natural IDs, contiguous ID count, verified canonical count thành metrics độc lập.
4. Chỉ RAW 200/200 nếu chính xác 200 natural Draw IDs liên tiếp trong bounded window.
5. Canonical/Training 161/161 chỉ khi 161 ID mới nhất liên tiếp, từng payload đúng schema, Canonical TRUE và evidence lineage hợp lệ.
6. Không áp dụng 365-day gate.

Acceptance: report cho từng product hiển thị oldest/newest Draw ID, missing IDs, duplicate IDs, ambiguity, parse failures, source coverage, verified count và training readiness; không dùng tổng record count để mở khóa.

### Giai đoạn F – Snapshot → Feature → Training
1. Kiểm tra productId/drawSlot/poolId và source lineage xuyên suốt.
2. Đảm bảo Snapshot chỉ nhận 161 Canonical verified IDs theo đúng stream.
3. Đảm bảo Feature Artifact gắn đúng snapshot ID + history fingerprint + schema + catalog.
4. Training Admission kiểm tra payload, quorum evidence, snapshot và feature target trước khi gọi trainer.
5. Kết nối production NeuralTrainingExecutor riêng, giữ nguyên thuật toán và weights contract. Không tạo fake success.
6. Checkpoint phải được read-back/hash verify; receipt gắn runId/productId/snapshot/history fingerprint/model version/feature lineage.

Acceptance: không có trainer call khi bất kỳ điều kiện admission nào fail; khi production trainer chưa nối thì UI/report ghi rõ DISABLED/BLOCKED, không ghi SUCCEEDED.

### Giai đoạn G – Verification và CI cuối
1. Viết unit và integration tests trước khi bật CI cuối.
2. Kiểm thử từng product stream và cross-product isolation.
3. Kiểm thử end-to-end bằng fixtures đã được phê duyệt, không tạo network fetch lặp.
4. Chạy CI đúng một lượt sau khi hoàn tất mọi thay đổi và test liên quan theo yêu cầu công việc.
5. Rà soát tất cả jobs: compile, unit, APK build, SQLite instrumentation, release hardening, source guard, CodeQL (nếu workflow yêu cầu).
6. Lưu build artifacts/test reports và SHA-256 của baseline/ZIP bàn giao nếu có.
7. Chỉ báo PASS khi tất cả acceptance criteria tương ứng có kết quả thực tế.

## 7. Những việc tuyệt đối không tự ý làm

- Không merge PR #52 hoặc sửa main.
- Không thay đổi bốn approved primary sources hoặc fallback policy đã duyệt.
- Không đổi quorum 2/4.
- Không đổi mã kỳ thành date/time key; ngày/phiên chỉ là metadata.
- Không thay đổi thuật toán dự báo, neural model, weights, training configuration.
- Không thay đổi schema/result rules cho Mega 6/45, Power 6/55, Lotto 5/35, Max 3D và Max 3D Pro nếu chưa có audit.
- Không xóa legacy RAW/evidence/canonical/backups.
- Không tải lại dữ liệu nguồn đã capture nếu chưa qua cooldown/anti-bot gate.
- Không đánh dấu 200/200 hoặc 161/161 chỉ dựa trên số bản ghi tổng.
- Không tự tuyên bố production trainer hoạt động khi executor vẫn disabled.

## 8. Việc tiếp theo ngay sau khi mở chat mới

1. Đọc file nhật ký này từ branch `fix/draw-sequence-main-six-only`.
2. Fetch PR #52 để lấy HEAD mới nhất; không dựa mã SHA cũ trong log.
3. Bắt đầu Giai đoạn B: tạo bảng mapping read/write đầy đủ từ AppContainer xuống từng repository và từ ingestion đến Training.
4. Tiếp tục lần lượt Giai đoạn C → D → E → F.
5. Không chạy CI giữa các sửa đổi; chỉ chạy một lượt CI cuối sau khi toàn bộ thay đổi và tests hoàn tất.
6. Báo cáo rõ mỗi phần: CONFIRMED / FAIL / NOT VERIFIED; nêu file, class, method và test evidence.

---

## 9. Trạng thái nghiệm thu tại thời điểm lập

| Hạng mục | Trạng thái |
|---|---|
| 5 RAW product directories | IMPLEMENTED – cần kiểm thử đầy đủ |
| RAW import/export/router contract | IMPLEMENTED – CI sau commit mới chưa xác nhận |
| Legacy RAW migration preservation test | UPDATED – CI mới chưa xác nhận |
| VietVuDanh persisted as UNPARSED RAW | NOT IMPLEMENTED / NOT VERIFIED |
| All-five RAW intake barrier before verification | NOT IMPLEMENTED |
| Intake/verification coordinator separation | NOT IMPLEMENTED |
| 200 consecutive RAW IDs for every product | NOT VERIFIED |
| 2-of-4 result quorum | IMPLEMENTED IN CURRENT COORDINATOR – cần end-to-end audit |
| 161 verified natural Draw IDs per product | POLICY EXISTS – end-to-end readiness NOT VERIFIED |
| Snapshot/Feature lineage | CONTRACTS EXIST – end-to-end NOT VERIFIED |
| Production Neural Trainer | NOT CONNECTED |
| Final CI after planned architecture changes | NOT RUN |
| PR #52 merge | NOT AUTHORIZED |

**Kết luận:** Đây là nhật ký bàn giao và kế hoạch chuẩn hóa, không phải báo cáo nghiệm thu PASS. Ưu tiên số một là thống nhất một đường đi dữ liệu duy nhất cho từng trò chơi và chứng minh được lineage từ RAW đến 161 kỳ trước khi huấn luyện.

## 10. Làm rõ định nghĩa Draw ID – xác nhận của chủ dự án (2026-12-29)

**Draw ID chính là mã kỳ chính thức của trò chơi.** Đây là định danh kỳ quay dùng xuyên suốt hệ thống LOTOSI, không phải ngày quay, timestamp, session ID hay số thứ tự tự sinh.

Quy tắc áp dụng bắt buộc:
- Mỗi product stream sử dụng mã kỳ chính thức của chính trò chơi đó.
- RAW inventory, 200-ID continuity, distinct-ID count, duplicate detection, quorum grouping, Canonical History, cửa sổ 161 kỳ, Snapshot, Feature Store và Training lineage đều phải tham chiếu cùng định nghĩa mã kỳ.
- Ngày quay, giờ quay và session (đặc biệt Lotto 5/35 DAY_13/NIGHT_21) là metadata gắn với mã kỳ; không được thay thế hoặc ghép vào Draw ID để tạo định danh khác.
- Không tự tạo Draw ID từ ngày tháng, timestamp, thứ tự record hoặc số lần xuất hiện.
- Chuẩn hóa định dạng mã kỳ (ví dụ leading zeros) chỉ được thực hiện theo quy tắc canonicalization chính thức đã được xác minh; phải giữ raw/original value để audit.
- Kiểm tra liên tục 200/161 phải dựa trên hợp đồng mã kỳ thực tế của từng product stream. Chỉ dùng phép tăng/giảm số học từng 1 nếu đã xác minh mã kỳ của trò chơi đó thực sự tuần tự; không suy luận từ ngày quay hoặc tổng số record.
- Nếu cùng một mã kỳ có nhiều observation/session, phải xử lý theo product-specific contract; tuyệt đối không đếm trùng thành nhiều natural Draw IDs.

Đây là clarification có thẩm quyền từ chủ dự án và được ưu tiên khi rà soát/sửa Draw ID, parser, inventory, quorum, Canonical và Training policy. Không thay đổi nguồn dữ liệu, quorum, thuật toán dự báo hoặc model weights.


---

## 10. Nhật ký thực hiện tiếp theo – Giai đoạn B: bản đồ read/write (29/12/2026)

**Trạng thái: MAPPING BASELINE ĐÃ LẬP MỘT PHẦN – chưa phải acceptance hoàn chỉnh.** Việc rà soát dưới đây dựa trên source tree tại HEAD `98dac213909eaf8abc11e712d2455276fba898d2`. Không có code runtime nào được thay đổi trong bước lập bản đồ này.

### 10.1 Composition root và kho dữ liệu

File: `app/src/main/java/com/lotosi/app/AppContainer.kt`

| Thành phần | Khởi tạo/đường dẫn | Vai trò và quan hệ |
|---|---|---|
| MasterRawLakeStorage | `MasterRawLakeStorage(context.filesDir)` | Composition root cho RAW + Evidence |
| RAW router | `masterRawLakeStorage.rawWebsiteCaptureRepository` | `FiveProductRawReservoirStore`, định tuyến 5 product reservoirs |
| Immutable Evidence | `masterRawLakeStorage.immutableEvidenceRepository` | `FileImmutableEvidenceRepository`, lưu parsed source evidence |
| Canonical History | `SqliteCanonicalDrawHistoryRepository(context)` | SQLite dùng chung, phân vùng bằng product/draw identity |
| Dataset Snapshot | `filesDir/dataset-snapshots` | `FileDatasetSnapshotRepository` |
| Feature Semantic Catalog | `filesDir/feature-catalog` | `FileFeatureSemanticCatalogRepository` |
| Feature Artifact | `filesDir/feature-store` | `FileFeatureArtifactRepository` |
| Neural Checkpoint | `filesDir/neural-checkpoints` | `FileNeuralCheckpointRepository` |
| Training Receipt | `filesDir/training-receipts` | `FileTrainingReceiptRepository` |

AppContainer cũng wiring GitHub Data Pool bootstrap/sync, source reservoir coordinator, snapshot, feature, admission, neural pipeline và P9 audit. Cần đọc tiếp từng constructor và method call để hoàn thiện consumer-level mapping; bảng trên chỉ ghi nhận storage root đã quan sát.

### 10.2 RAW capture

Files:
- `data/MasterRawLakeStorage.kt`
- `data/ProductRawReservoirStore.kt`
- `data/RawWebsiteCaptureStore.kt`
- `data/RawWebsiteCaptureClient.kt`
- `data/RawWebsiteCaptureInventory.kt`

Đường ghi:
- `RawWebsiteCaptureClient.fetch(...)` → tạo `RawWebsiteCapture` có source/product/role/URL/status/headers/body/SHA-256 → `captureStore.append(capture)`.
- `FiveProductRawReservoirStore.append(capture)` định tuyến theo `capture.productId` tới một trong 5 `FileRawWebsiteCaptureRepository`.
- `readDiscoveryCaptures(productId)` đọc lại captures, lọc đúng product, role DISCOVERY_INDEX và identity null.
- `RawWebsiteCaptureInventory` đọc captures đã lưu và parse offline để lập thống kê coverage.

Đường migration:
- `MasterRawLakeStorage.init` gọi migration legacy shared capture/evidence vào namespace mới.
- Chính sách migration hiện là copy + read-back; không xóa legacy source.

### 10.3 Source ingestion và điểm ghi RAW/Evidence/Canonical

File chính: `data/BulkSourceReservoirCoordinator.kt`

Đường orchestration:
- `run()` tạo task list theo product catalog, kiểm tra đủ 5 product scopes, sau đó duyệt tasks.
- Mỗi task gọi `collectProduct()`.
- `collectProduct()` đọc/replay RAW discovery captures; nếu cần thì fetch các source index; parse candidates; xử lý VietVuDanh; append parsed records vào Evidence; thực hiện quorum/exact lookup; cuối cùng gọi `manualRefresh.refresh()`.

Các điểm ghi/đọc đã xác nhận:
- RAW: các fetch HTML đi qua `fetchSource(...)` và RawWebsiteCaptureClient nếu client được inject.
- VietVuDanh: hiện fetch bằng `httpFetcher.fetch(source, url)` trong `collectProduct()`, sau đó parse NDJSON; không đi qua RawWebsiteCaptureClient nên không có capture UNPARSED cùng hợp đồng như các nguồn HTML.
- Evidence: append trong `collectProduct()` sau parse, trước quorum.
- Canonical: `manualRefresh.refresh()` là đường ghi được coordinator chú thích là sole Canonical History write path.

**Ranh giới hiện tại bị sai so với yêu cầu:** `run()` gọi `collectProduct()` cho từng sản phẩm; `collectProduct()` vừa intake vừa Evidence/quorum/Canonical. Do đó chưa có global barrier “RAW intake complete cho cả 5 sản phẩm” trước khi verification bắt đầu.

### 10.4 Canonical → Snapshot → Feature → Training

Files đã xác định:
- `data/SqliteCanonicalDrawHistoryRepository.kt`
- `domain/TrainingHistoryWindowPolicy.kt`
- `domain/DatasetSnapshot.kt`
- `data/FileDatasetSnapshotRepository.kt`
- `domain/CreateSnapshotAndBuildFeatureDatasetUseCase.kt`
- `domain/BuildPersistFeatureDatasetUseCase.kt`
- `data/FileFeatureArtifactRepository.kt`
- `data/FileFeatureSemanticCatalogRepository.kt`
- `domain/EvaluateStoredTrainingAdmissionUseCase.kt`
- `domain/AdmittedNeuralTrainingPipeline.kt`
- `data/FileNeuralCheckpointRepository.kt`
- `data/FileTrainingReceiptRepository.kt`

Đường lưu trữ:
- Canonical: SQLite table `canonical_draws`, có `product_id` và `draw_id` trong khóa định danh; repository đồng thời triển khai reader/writer và các audit interfaces.
- Snapshot: append-only file repository, validate codec và fingerprint khi save/read.
- Feature artifact: append-only file repository, kiểm tra payload FeatureDataset và lineage snapshot.
- Feature semantic catalog: append-only catalog repository, tách khỏi generated feature vectors.
- Checkpoint: append-only, content-addressed, hash + read-back.
- Receipt: append-only journal keyed by run ID.
- Admission/Pipeline: `AdmittedNeuralTrainingPipeline` kiểm tra admission và liên hệ snapshot/feature/checkpoint/receipt; AppContainer wiring hiện phải được xem cùng executor implementation để kết luận có trainer thật hay không.
### 10.5 Các đường chưa được chứng minh – bắt buộc truy vết tiếp

1. Mọi caller của `RawWebsiteCaptureClient` và mọi đường fetch thay thế.
2. GitHub Data Pool archive → RAW router: xác nhận archive import không ghi thẳng Canonical/Evidence ngoài contract.
3. VietVuDanh NDJSON raw persistence và replay offline.
4. Product-level 200 natural mã kỳ: nguồn mã kỳ, quy tắc continuity, gap/duplicate/ambiguous handling.
5. Mọi caller của `manualRefresh.refresh()` và bảo đảm đây là đường Canonical writer duy nhất trong production.
6. Product isolation trong tất cả query Snapshot/Feature/Training và mọi report.
7. Lotto 5/35 ALL_SESSIONS: 161 natural mã kỳ không bị nhân đôi theo 2 sessions.
8. Trainer executor production: trạng thái thực tế, không chấp nhận completed=false giả thành success.

### 10.6 Kết luận Giai đoạn B

- Đã lập được storage-root map và source-level data-flow map ban đầu.
- Đã xác nhận intake/verification đang trộn trong `collectProduct()`.
- Đã xác nhận VietVuDanh không được persist vào RAW UNPARSED qua RawWebsiteCaptureClient.
- Chưa hoàn thành toàn bộ caller/read/write map; chưa sửa code.
- Không chạy CI trong bước audit.
- Không thay đổi nguồn, quorum, Draw ID, thuật toán hoặc dữ liệu.
- Bước kế tiếp: hoàn thiện các điểm chưa chứng minh ở §10.5, sau đó thiết kế và triển khai Giai đoạn C (RAW intake thống nhất) trước Giai đoạn D (verification barrier).

**Quy tắc Draw ID đã xác nhận:** Draw ID chính là mã kỳ chính thức của trò chơi. Product ID xác định namespace; ngày/giờ/session là metadata. Không sinh mã kỳ từ ngày hoặc số thứ tự bản ghi.


---

## 11. Giai đoạn C – sửa lần 1: VietVuDanh phải lưu RAW trước parse (29/12/2026)

**Trạng thái: CODE UPDATED – chưa có CI xác nhận.**

### Vấn đề
Trong `BulkSourceReservoirCoordinator.collectProduct()`, VietVuDanh NDJSON trước đây gọi trực tiếp `httpFetcher.fetch(source, url)`. Dữ liệu được parse từ HTTP response nhưng không đi qua `RawWebsiteCaptureClient`, vì vậy không được lưu thành UNPARSED RAW capture có provenance và SHA-256 như các nguồn khác.

### Thay đổi
- Thay đường gọi trực tiếp bằng `fetchSource(source, productId, url, DISCOVERY_INDEX, identity=null)`.
- Khi production `RawWebsiteCaptureClient` được inject, phản hồi NDJSON được capture và append vào đúng product RAW reservoir trước khi parser đọc body.
- Capture giữ source = `VIETVUDANH_GITHUB`, productId, role DISCOVERY_INDEX, requested/final URL, retrieval time, HTTP status, content type, response headers, raw body và SHA-256.
- Không thay đổi URL/provider, parser NDJSON, logic đối chiếu product + Draw ID + date + result, hoặc cách gán session Lotto.
- Đường fallback `httpFetcher` vẫn tồn tại trong helper khi RawWebsiteCaptureClient không được inject để giữ khả năng chạy test/compatibility; production wiring phải được xác minh trong AppContainer.

### Phạm vi chưa tuyên bố hoàn tất
- Đã xác nhận AppContainer tạo `RawWebsiteCaptureClient(captureStore = rawWebsiteCaptureRepository)` và inject chính client đó vào `BulkSourceReservoirCoordinator`; production wiring hiện có.
- Chưa có test end-to-end kiểm tra VietVuDanh capture được lưu rồi replay offline.
- Chưa tách intake khỏi quorum/Canonical; global five-product RAW barrier vẫn là công việc kế tiếp.
- Chưa chạy CI.

### Acceptance cho lần sửa này
1. Production coordinator phải có RawWebsiteCaptureClient được inject.
2. VietVuDanh NDJSON phải xuất hiện trong đúng product RAW store với role DISCOVERY_INDEX.
3. RAW bytes/SHA-256 phải read-back đúng.
4. Parse lại từ capture đã lưu không cần network (chưa có test tích hợp riêng).
5. Test phải xác nhận không ghi Evidence/Canonical trong pha RAW intake (sẽ hoàn thành ở Giai đoạn D).



---

## 12. Giai đoạn C – rà soát lần 2: hợp nhất đường fetch production (29/12/2026)

**Trạng thái: SOURCE AUDIT PASS cho điểm vào fetch – RAW persistence integration test còn thiếu.**

### Kết quả rà soát
Đã quét toàn bộ `BulkSourceReservoirCoordinator.kt` tại HEAD sau commit VietVuDanh:
- Discovery của XSKT, Minh Chính và Minh Ngọc gọi `fetchSource(..., DISCOVERY_INDEX, null)`.
- Discovery của VietVuDanh gọi cùng helper `fetchSource(..., DISCOVERY_INDEX, null)` sau sửa lần 1.
- Exact-result lookup gọi `fetchSource(..., DATED_RESULT, identity)`.
- Không còn lời gọi trực tiếp `httpFetcher.fetch()` trong nhánh nghiệp vụ của coordinator; chỉ còn một lời gọi fallback bên trong helper `fetchSource()` khi `rawCaptureClient == null`.
- `AppContainer` tạo `RawWebsiteCaptureClient(captureStore = rawWebsiteCaptureRepository)` và inject vào `BulkSourceReservoirCoordinator`; vì vậy production wiring hiện đi qua RAW store.

### Giới hạn kết luận
- Đây là xác nhận source-level cho coordinator và AppContainer, không phải runtime proof.
- Unit test coordinator hiện dùng fake `PrimarySourceHttpFetcher`; chưa chứng minh bytes của từng approved source được persist/read-back qua RAW store.
- Chưa có replay test parse offline từ persisted captures cho cả 4 nguồn.
- Các coordinator/test instances không inject RawWebsiteCaptureClient vẫn dùng fallback fetcher; đây là compatibility path, không được dùng trong production wiring.
- Chưa tách global RAW intake barrier khỏi Evidence/quorum/Canonical.

### Việc tiếp theo
1. Thêm integration/unit coverage cho RAW capture client/store với bốn approved sources, không gọi mạng thật; dùng response fixtures và transport test seam.
2. Xác nhận source/product/role/url/body/SHA-256 và read-back cho mỗi product route.
3. Xác nhận VietVuDanh NDJSON parse offline từ capture.
4. Sau đó chuyển sang Giai đoạn D: tách intake và verification thành hai pha, có global barrier cho đủ 5 sản phẩm.
5. Không chạy CI cho đến khi hoàn tất toàn bộ sửa đổi liên quan theo yêu cầu một lượt CI cuối.


---

## 13. Giai đoạn C – sửa lần 3: kiểm thử RAW persistence/replay 4 nguồn × 5 sản phẩm (29/12/2026)

**Trạng thái: TEST CODE ADDED – chưa chạy CI.**

### Thay đổi
Bổ sung test `persistsAndReplaysDiscoveryRawForEveryApprovedSourceAndProduct` trong `RawWebsiteCaptureClientTest.kt`.

Test dùng file-backed `FileRawWebsiteCaptureRepository` tạm thời, không gọi website thật:
- 4 approved sources: XSKT, Minh Chính, Minh Ngọc, VietVuDanh.
- 5 product streams: Mega 6/45, Power 6/55, Lotto 5/35, Max 3D, Max 3D Pro.
- Tổng 20 capture fixtures, mỗi fixture có productId/source/role/URL/HTTP metadata/body/SHA-256.
- Append → read-back → xác nhận body bytes, SHA-256, source, productId, role.
- Gọi `readDiscoveryCaptures(source, productId)` để xác nhận replay offline tìm được đúng capture.
- Xác nhận store có đúng 20 capture IDs.
- Không thực hiện network fetch; không thay đổi nguồn, parser, quorum hoặc dữ liệu production.

### Giới hạn
Đây là test persistence + offline replay ở cấp RAW repository/client. Nó chưa mô phỏng OkHttp transport thực tế và chưa parse HTML/NDJSON bằng production parser. Cần bổ sung parser replay test riêng ở bước tiếp theo nếu chưa có fixture tương ứng.

### Acceptance
- Mỗi cặp source/product có capture provenance đầy đủ.
- Mọi capture đọc lại được và SHA-256/body khớp.
- Replay theo source + product không gọi mạng.
- CI cuối chưa chạy theo quy tắc chỉ chạy một lượt sau khi hoàn tất toàn bộ sửa đổi.


---

## 14. Giai đoạn D – kiểm kê dữ liệu trung gian trước khi tách coordinator (29/12/2026)

**Trạng thái: DATA CONTRACT DISCOVERY – chưa thay đổi code, chưa chạy CI.**

Đã truy vết lại `collectProduct()` tại HEAD `d6e5e0e5c033b88a01ece04ddcbc2f78011b8f3a`.

### 14.1 Dữ liệu/biến trung gian cần bàn giao

| Dữ liệu hiện tại | Nguồn | Consumer | Rủi ro khi tách |
|---|---|---|---|
| `UpdateAllGamesTask` | Product catalog | Intake + event reporting | Phải giữ đúng productId và slot scope |
| `LatestDrawDiscoveryQuery` | Task/product | Endpoint resolver | Lotto phải giữ ALL_SESSIONS |
| `indexCaptures` | RAW replay + discovery fetch/parser | Candidate selection | Không được chỉ giữ parsed objects; RAW vẫn là nguồn replay chuẩn |
| `indexOutcomes` | Source polling/fetch/parser | Summary/report | Phải giữ cooldown và trạng thái từng source/product |
| `indexPagesRequested/Parsed` | Fetch/parser | Session outcome | Metrics phải phân biệt fetch và parse |
| `identitiesByNumericDrawId` | Parsed captures | Quorum preparation | Key phải là official mã kỳ (Draw ID), không phải date/session |
| `eligibleCapturesByNumericDrawId` | Source-vote filtering | Evidence/quorum | Một nguồn tối đa một vote/mã kỳ; loại provider conflict |
| `resolvedIdentityByNumericDrawId` | Metadata quorum | Canonical admission | Date/session là metadata, không thay Draw ID |
| `selectedNumericDrawIdsLatestFirst` | Sorted distinct natural Draw IDs | RAW 200 inventory + history plan | Phải audit continuity; không coi count đơn thuần là 200 |
| `rawSequenceAudit/rawReservoirComplete` | DrawIdSequenceAuditor | Readiness/diagnostics | Không để completeness flag bị nhầm với verification readiness |
| `capturesByIdentity` | Eligible captures + resolved identity | Per-draw verification | Phải được tái tạo deterministic từ RAW/Evidence |
| `records` | Canonical history read | Incremental duplicate check + planner | Đây là dependency của verification, không nên cần trong pure RAW intake |
| `initialPlan` | SyncDatePlanner(Canonical) | Event/summary/backfill | Không dùng để quyết định có lưu RAW capture hay không |
| `aggregate/latestVerifiedDrawId/lastReport` | Verification loop | Session outcome | Thuộc pha verification, không thuộc intake result |

### 14.2 Phát hiện quan trọng bổ sung

Ngay đầu `collectProduct()`, trước khi RAW bootstrap chạy, code đang:
1. Đọc `Canonical History` qua `readProductHistory(product)`.
2. Tạo `SyncDatePlanner().plan(query, records, clock.instant())`.
3. Phát `PlanResolved`.

Điều này chứng minh `collectProduct()` không phải pure RAW intake ngay cả trước khi xét các đoạn Evidence/quorum/ManualRefresh phía sau. Intake mới phải độc lập Canonical; Canonical chỉ được đọc ở verification/daily incremental planning stage nếu cần.

### 14.3 Ranh giới hàm đề xuất (chưa triển khai)

- `collectRawIntake(task): RawIntakeResult`
  - Product/task scope.
  - Replay existing product RAW captures.
  - Fetch only missing/eligible source indexes subject to existing cooldown.
  - Persist raw captures through RawWebsiteCaptureClient.
  - Return capture IDs, per-source outcomes, request/parse-independent metrics, and intake completeness audit.
  - Không đọc Canonical, không append Evidence, không quorum, không gọi ManualRefresh.
- `verifyProductIntake(result): UpdateAllGamesSessionOutcome`
  - Đọc lại RAW captures theo capture IDs/product.
  - Parse deterministically từ persisted RAW.
  - Append unverified parsed Evidence.
  - Resolve mã kỳ + metadata quorum.
  - Validate result quorum 2/4.
  - Gọi ManualRefresh/Canonical path duy nhất.
- `run()`
  - Pha 1: gọi `collectRawIntake` cho cả 5 product tasks.
  - Chỉ khi có intake completion marker cho tất cả 5 products mới phát `RAW_INTAKE_COMPLETE`.
  - Pha 2: gọi `verifyProductIntake` cho từng product.
  - Nếu intake product nào incomplete: không chạy verification/Canonical cho bất kỳ product nào trong lượt đó.

### 14.4 Điều kiện không được làm mất khi tái cấu trúc

- Source cooldown và bootstrap checkpoint theo source + product.
- Replay persisted captures trước khi network polling.
- HTTP challenge/throttle capture phải được giữ RAW nhưng không được tính là history index hợp lệ.
- HTTP Age metadata validation.
- VietVuDanh NDJSON phải đi qua RAW capture.
- Exact-result lookup chỉ sau discovery và theo cooldown.
- Một source chỉ có một result vote cho một mã kỳ.
- Quorum kết quả và metadata là hai điều kiện khác nhau.
- Lotto ALL_SESSIONS/session metadata.
- Canonical existing-row + immutable evidence fast path.
- Một end-of-run device-sync signal, không schedule sync từng kỳ.

### 14.5 Acceptance cho Giai đoạn D

1. Unit test chứng minh intake không gọi `readProductHistory`, EvidenceStore, ManualRefresh hoặc Canonical writer.
2. Orchestration test chứng minh tất cả 5 intake outcomes được tạo trước event `RAW_INTAKE_COMPLETE`.
3. Nếu bất kỳ product intake nào thiếu/failed/incomplete, verification call count = 0 cho toàn run.
4. Verification chỉ đọc capture IDs đã được commit và read-back.
5. Không fetch lặp khi capture đã tồn tại hoặc source đang cooldown.
6. Không thay đổi kết quả quorum/Canonical hiện có đối với cùng một bộ RAW fixture (regression parity).
7. Lotto 5/35 giữ một task ALL_SESSIONS.
8. CI cuối chỉ chạy một lần sau khi hoàn tất toàn bộ sửa đổi và test.

**Kết luận:** chưa triển khai code Giai đoạn D vì phải chuyển phần bootstrap/fetch ra khỏi method hiện tại mà vẫn bảo toàn checkpoint/cooldown và replay. Data contract đã được liệt kê đủ để bắt đầu tái cấu trúc có kiểm soát. Không thay đổi nguồn, thuật toán, quorum, Draw ID hoặc dữ liệu.


---

## 15. Giai đoạn D – phân tích daily/exact-result lookup (29/12/2026)

**Trạng thái: FLOW ANALYSIS COMPLETE – chưa thay đổi code.**

### 15.1 Luồng daily
- Daily mode được chọn khi không còn initial bootstrap và `DailySourcePollPlanner.resolve(...)` trả về một target kỳ/phiên.
- Các approved HTML providers được hỏi tối đa một lần theo product + source + session + date qua `sourceIndexPollingGate.tryAcquire`.
- VietVuDanh NDJSON được fetch khi initial bootstrap hoặc khi daily có ít nhất một discovery request.
- Exact lookup bị suppress trong daily mode (`DAILY_PAGE_ALREADY_ATTEMPTED`) để tránh request lần hai cùng ngày/phiên.

### 15.2 Exact-result lookup
Trong vòng `identities.forEachIndexed`, code:
1. Khởi tạo `captures` từ bulk-index observations.
2. Chạy `TwoOfThreeVerifier` để xem đã đạt result quorum chưa.
3. Nếu thiếu quorum/metadata, thử exact-ID lookup với các nguồn chưa có capture.
4. Exact lookup chỉ cho identity gần hiện tại (không cũ hơn hôm qua), dùng `exactDrawLookupGate.tryAcquire(identity, source)`.
5. Resolve URL theo product + date + slot + official Draw ID.
6. Fetch qua `fetchSource(..., DATED_RESULT, identity)`, do đó RAW capture được lưu trước parser.
7. Parse và bổ sung capture vào map; verifier chạy lại sau từng source.

### 15.3 Hệ quả đối với hai pha
Exact lookup không thể được giữ nguyên bên trong verification phase nếu yêu cầu là “mọi network fetch phải hoàn tất trước khi xác minh”. Nhưng cũng không thể chuyển mù toàn bộ block ra trước verifier, vì quyết định exact lookup hiện phụ thuộc vào kết quả verifier ban đầu và metadata quorum. Làm vậy có thể tăng request, thay đổi cooldown/request counts và anti-bot behavior.

### 15.4 Thiết kế an toàn cần áp dụng
- Pha Intake-A: replay RAW, fetch discovery indexes và VietVuDanh, parse index để tạo danh sách candidate identities (chỉ dùng để lập kế hoạch lookup, chưa ghi Evidence/Canonical).
- Pha Intake-B: chạy preliminary quorum thuần trên candidate observations trong bộ nhớ, chỉ để quyết định chính xác nguồn/identity nào cần exact lookup; không ghi Evidence/Canonical.
- Pha Intake-C: fetch exact-result pages theo đúng điều kiện/gates hiện có, lưu RAW; parse capture để bổ sung candidate set.
- Barrier `RAW_INTAKE_COMPLETE`: chỉ phát sau khi hoàn tất mọi lookup được policy cho phép hoặc đã ghi nhận cooldown/skip/failure cho từng cặp identity/source.
- Pha Verification: đọc lại các RAW capture đã commit, parse deterministic, ghi Evidence, chạy quorum chính thức và gọi Canonical writer.

Preliminary quorum phải là pure/deterministic và regression-equivalent với verifier hiện tại; nó không được ghi Evidence, Canonical, audit receipts hoặc làm thay đổi source cooldown. Nếu cần chạy verifier trước exact lookup thì đây chỉ là bước lập kế hoạch fetch, không phải verification/admission.

### 15.5 Acceptance bổ sung
1. Network fetch count trước barrier khớp đúng legacy policy cho cùng fixture/state.
2. Preliminary quorum không ghi Evidence/Canonical và không phát event “verified”.
3. Exact lookup vẫn giữ suppression lịch sử, daily suppression, per-identity/source gate và throttle cooldown.
4. Sau barrier, không có bất kỳ network fetch nào trong verification.
5. Replay từ RAW tạo ra cùng identities, outcomes và Canonical decisions như legacy flow cho fixture tương đương.
6. Unit tests chứng minh không tăng request count khi source đã có capture/cooldown.


---

## 16. Giai đoạn D – xác minh composition root và phát hiện coordinator legacy (29/12/2026)

**Trạng thái: WIRING AUDIT COMPLETE – chưa thay đổi code.**

### 16.1 AppContainer chỉ wire một bulk updater làm entry point
Đã đọc trực tiếp `AppContainer.kt` tại branch hiện tại:
- `RawWebsiteCaptureClient(captureStore = rawWebsiteCaptureRepository)` dùng router 5 bể.
- `ManualRefreshCoordinator` nhận 4 source adapters, Evidence repository, verified-pool admission, Canonical repository và reconciliation audit store.
- `BulkSourceReservoirCoordinator` được khởi tạo với RAW client, parser, Evidence store, ManualRefresh runner, Canonical history reader và hai polling gates.
- Property `updateAllGamesCoordinator` trỏ tới `BulkSourceReservoirCoordinator`.
- Trong phần wiring được kiểm tra, không thấy `UpdateAllGamesCoordinator` (class legacy trong `UpdateAllGamesCoordinator.kt`) được khởi tạo làm updater production.

### 16.2 Ý nghĩa
- Không có bằng chứng hiện tại rằng hai updater đang cùng được wire và chạy song song trong AppContainer.
- Tuy nhiên class `UpdateAllGamesCoordinator` vẫn tồn tại như implementation legacy; phải tìm toàn bộ references/test/alternate composition roots trước khi xóa hoặc loại bỏ.
- `ManualRefreshCoordinator` là Canonical admission/writer được BulkSourceReservoirCoordinator gọi; không được hiểu nhầm là một updater độc lập chỉ vì nó có các source adapters.
- AppContainer comment hiện nói “all six sessions” trong khi catalog hiện được kiểm tra theo 5 product tasks (Lotto là ALL_SESSIONS). Cần sửa comment/documentation sau khi xác nhận toàn bộ UI task semantics; không được dùng comment làm số luồng thực tế.

### 16.3 Ranh giới wiring cần giữ
Production entry point hiện tại:
`AppContainer.updateAllGamesCoordinator → BulkSourceReservoirCoordinator`.

Đường phía sau:
`BulkSourceReservoirCoordinator → ManualRefreshCoordinator → verified admission → Canonical History`.

RAW:
`BulkSourceReservoirCoordinator → RawWebsiteCaptureClient → FiveProductRawReservoirStore`.

### 16.4 Việc tiếp theo
1. Kiểm tra tất cả references của legacy `UpdateAllGamesCoordinator`, bao gồm DI, tests, alternate app container, workers và Android entry points.
2. Kiểm tra `ManualRefreshCoordinator` có bị gọi trực tiếp từ UI/worker nào khác ngoài Bulk coordinator không.
3. Chỉ sau khi chứng minh không có caller production khác mới quyết định deprecate/remove legacy path.
4. Sau đó triển khai `RawIntakeResult` và two-phase orchestration; không tạo DTO cho tới khi toàn bộ ownership/call graph rõ.
5. Không chạy CI giữa các sửa đổi.

**Kết luận:** AppContainer đang wire một bulk updater production. Class UpdateAllGamesCoordinator là legacy candidate, chưa được chứng minh dead-code toàn repository. Chưa xóa hoặc sửa class nào trong lần audit này.


---

## 17. Giai đoạn D – caller audit: ManualRefresh và legacy updater (29/12/2026)

**Trạng thái: PRODUCTION CALLER PATH CONFIRMED – repository-wide deletion clearance chưa cấp.**

### 17.1 Production caller đã xác nhận
- `AppContainer` khởi tạo một `ManualRefreshCoordinator` và inject instance đó vào `BulkSourceReservoirCoordinator` dưới interface `ManualRefreshRunner`.
- `BulkSourceReservoirCoordinator` gọi `manualRefresh.refresh(identity, preFetchedCaptures, preFetchedOutcomes)` sau khi discovery/lookup thu thập capture.
- `ManualRefreshCoordinator` có public overload `refresh(identity)`, nhưng trong production wiring được kiểm tra không thấy được expose trực tiếp từ AppContainer.
- `DashboardViewModel` và `LOTOSIAutomaticDrawSyncWorker` sử dụng `container.updateAllGamesCoordinator.run()`; worker không tự gọi ManualRefresh.
- `ManualRefreshCoordinatorTest` và `BulkSourceReservoirCoordinatorTest` là test consumers dự kiến; chúng không phải production entry points.

### 17.2 Legacy updater
- `UpdateAllGamesCoordinator` class vẫn tồn tại và có logic riêng: đọc Canonical History, chạy SyncDatePlanner, discover và gọi ManualRefresh trong từng session.
- AppContainer production hiện khởi tạo `BulkSourceReservoirCoordinator`, không khởi tạo `UpdateAllGamesCoordinator`.
- Trong các production entry points đã kiểm tra (DashboardViewModel + automatic draw sync worker), call đi qua `container.updateAllGamesCoordinator`, không trực tiếp khởi tạo legacy updater.
- Không xóa legacy class ở bước này: cần hoàn tất reference scan cả Java/Kotlin, factories, test utilities, WorkManager factories và các module/source set khác trước khi kết luận dead code.

### 17.3 Kết luận call graph hiện tại
`DashboardViewModel / LOTOSIAutomaticDrawSyncWorker → AppContainer.updateAllGamesCoordinator → BulkSourceReservoirCoordinator → ManualRefreshRunner → ManualRefreshCoordinator → verified Canonical admission`.

Không thấy production caller khác của `ManualRefreshCoordinator` trong các entry points đã mở. Đây chưa phải bằng chứng toàn repo không còn caller reflection/alternate source set.

### 17.4 Việc tiếp theo
1. Hoàn tất reference scan bằng source tree toàn bộ main/java, androidTest, test và manifest/worker registration.
2. Xác nhận `UpdateAllGamesCoordinator` chỉ còn legacy/test usage; nếu không có production usage, đánh dấu deprecated hoặc loại bỏ trong một thay đổi riêng sau khi test consumers được xử lý.
3. Tách Bulk coordinator thành RAW intake phase và verification phase; giữ ManualRefreshCoordinator làm verifier/admission/Canonical boundary.
4. Bổ sung orchestration tests: mọi 5 intake outcomes phải hoàn tất trước bất kỳ lời gọi ManualRefresh nào.
5. Không chạy CI giữa các thay đổi; CI chỉ một lượt sau toàn bộ refactor.

Không có code thay đổi trong hạng mục caller audit này. Không thay đổi Draw ID, source list, quorum, algorithm hoặc data.


---

## 18. Giai đoạn D – triển khai hợp đồng Five-Product RAW Intake Barrier (29/12/2026)

**Trạng thái: CONTRACT + UNIT TEST ADDED – CHƯA WIRE VÀO PRODUCTION COORDINATOR, CHƯA CHẠY CI.**

### Code mới
- `app/src/main/java/com/lotosi/app/data/RawIntakeResult.kt`
  - `RawIntakeResult`: productId, terminal state, capture IDs, per-source outcomes, optional failure reason.
  - `FiveProductRawIntakeBarrier`: chỉ mở khi có đúng 5 kết quả terminal, đủ 5 product IDs bắt buộc, không thiếu/trùng/unknown product.
  - Tách rõ terminal intake completion khỏi 200 natural Draw ID continuity. Barrier không suy diễn coverage từ capture count.
- `app/src/test/java/com/lotosi/app/data/FiveProductRawIntakeBarrierTest.kt`
  - Kiểm thử mở barrier với đủ 5 sản phẩm distinct/terminal.
  - Chặn khi một product chưa terminal.
  - Chặn thiếu, duplicate và unknown product.
  - Xác nhận terminal completion không đòi hỏi hoặc tự suy diễn 200 draw coverage.

### Commit
`a21a5dda94f029c77cd846bf4454b9e1a70354cb`

### Phạm vi và giới hạn
- Đây là hợp đồng dữ liệu + barrier thuần, chưa được nối vào `BulkSourceReservoirCoordinator.run()`.
- Production vẫn chạy luồng cũ; chưa thể tuyên bố RAW_INTAKE_COMPLETE được enforce runtime.
- Chưa tách fetch/exact lookup ra khỏi `collectProduct()`.
- Chưa có orchestration test chứng minh ManualRefresh call count = 0 trước barrier.
- Không đổi source list, polling gates, cooldown, Draw ID, quorum, Canonical writer hoặc thuật toán.
- Không chạy CI; giữ yêu cầu chỉ chạy một lượt CI cuối sau khi hoàn tất refactor và tests.

### Bước tiếp theo
1. Tạo immutable result builder từ kết quả fetch/replay hiện có trong collectProduct.
2. Tách discovery + VietVuDanh + exact lookup thành RAW intake phase mà không đọc Canonical/ghi Evidence.
3. Wire `run()` thành intake pass cho đủ 5 products, kiểm tra barrier, rồi mới verification pass.
4. Chuyển `ManualRefresh` hoàn toàn sang verification pass.
5. Thêm orchestration tests chứng minh barrier ordering và regression parity.


---

## 19. Giai đoạn D – sửa lần 2: hợp nhất logic ghi Immutable Evidence (29/12/2026)

**Trạng thái: REFACTOR COMMITTED – chưa chạy CI.**

### Thay đổi
- Trích xuất logic append Evidence lặp tại hai nhánh thành helper duy nhất `persistSourceEvidence(captures)`.
- Helper áp dụng cùng một khóa dedup: source + exact scheduled identity (product + mã kỳ + schedule metadata) + SHA-256 + normalized result.
- Giữ nguyên các trường persisted: observation, sourceUrl, rawEvidence, requestedUrl, HTTP status và response headers.
- Hai call sites cũ được giữ nguyên vị trí và thời điểm gọi; chỉ thay phần implementation lặp bằng helper dùng chung.
- `onDataChanged()` vẫn chỉ phát khi có evidence record mới được append.

### Ý nghĩa và giới hạn
- Giảm nguy cơ hai nhánh ghi Evidence áp dụng hai quy tắc dedup khác nhau.
- Chưa chuyển Evidence append ra khỏi RAW intake; call site đầu tiên vẫn đang nằm trước quorum trong `collectProduct()`.
- Chưa enforce global five-product barrier; đây là bước refactor trung gian, không được hiểu là đã hoàn thành tách hai pha.
- Không thay đổi quorum, source list, Draw ID, Canonical path hoặc thuật toán.
- CI chưa chạy.

### Kiểm thử cần có
- Cùng capture gọi helper nhiều lần chỉ tạo một record.
- Hai source khác nhau cùng identity vẫn được giữ riêng.
- Cùng source/identity/result nhưng SHA khác nhau được giữ thành evidence version khác.
- Cùng SHA nhưng normalized result khác nhau không bị gộp nhầm.
- Regression parity cho nhánh existing Canonical và ManualRefresh.


---

## 20. Kiểm thử theo giai đoạn – lần 1: sửa test fixture barrier (29/12/2026)

**Kết quả kiểm thử có sẵn trên HEAD `5a29fa3fc09023aa82b8482a4611d35f485c957f`: FAIL.**

- LOTOSI Clean Source Guard: PASS.
- LOTOSI CodeQL: PASS.
- Android CI: FAIL ở `FiveProductRawIntakeBarrierTest.remainsClosedForMissingDuplicateOrUnknownProduct`.
- Unit tests: 771 completed, 1 failed, 2 skipped.
- Compile đã qua; failure xảy ra khi chạy unit test.

### Nguyên nhân
Test dùng `required.drop(1)` trên `Set`, sau đó giả định phần tử bị loại luôn là `MEGA_6_45`. Set iteration order không phải contract được test đảm bảo, khiến duplicate fixture đôi khi thực chất là đủ năm product ID distinct.

### Sửa
- Dùng `productIds: List<String>` có thứ tự cố định làm fixture.
- Dùng `productIds.toSet()` riêng cho expected membership.
- Tạo duplicate case bằng cách bỏ MEGA khỏi list rồi thêm MEGA hai lần.
- Giữ nguyên production barrier implementation.
**Trạng thái sau sửa:** code test đã cập nhật; chưa chạy lại targeted test. Chưa tuyên bố PASS. Giai đoạn này chưa chứng minh barrier được wire vào production.


---

## 21. Giai đoạn A – Freeze/Baseline và CI baseline hoàn tất (29/12/2026)

**Trạng thái: PASS – baseline được đóng băng tại HEAD `1c354e724db907d5eaf4ab91b5b40cf9dfedc75e`.**

### Git baseline
- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`
- PR: #52, branch `fix/draw-sequence-main-six-only`
- Base SHA: `f59d98ec681d0c3afb22c7dc6279d79e6640c859`
- HEAD tại thời điểm baseline: `1c354e724db907d5eaf4ab91b5b40cf9dfedc75e`
- PR state: OPEN, merged=false.
- Source tree: 441 entries; 265 Kotlin files (141 main, 112 unit-test, 12 androidTest).
- Main branch không được sửa; không merge PR.

### CI baseline tại HEAD
- Run 52554517628 – LOTOSI Clean Source Guard: SUCCESS.
- Run 52554517633 – LOTOSI CodeQL: SUCCESS.
- Run 52554517656 – LOTOSI Android CI: SUCCESS.
  - `find-live-provider-capture`: SUCCESS.
  - `android-tests`: SUCCESS.
  - `capture-live-provider-index`: SKIPPED (workflow policy/condition; không tính là test failure).
  - `publish-production-release`: SKIPPED (không phát hành trong PR).
- Android CI đã hoàn tất thành công; không có job failure.

### Freeze rules
- Không fetch lottery providers trong audit/code changes.
- Không đổi source providers/domains/routes, official Draw ID (mã kỳ), quorum 2/4, forecast algorithm, AI weights hoặc training policy.
- Không xóa/ghi đè RAW, immutable Evidence hoặc Canonical History.
- Không merge PR #52 hoặc sửa main nếu chưa có chỉ thị rõ.
- Mọi sửa đổi tiếp theo phải commit trên PR branch, kèm test và log bàn giao.

### Gate
Giai đoạn A được nghiệm thu PASS. Chuyển sang Giai đoạn B – full read/write data-flow inventory. CI baseline không thay thế CI cuối sau các thay đổi tiếp theo.


---

## 22. Giai đoạn B1 – kiểm kê RAW read/write và các đường nạp dữ liệu (30/12/2026)

**Trạng thái: INITIAL INVENTORY COMPLETE – chưa sửa code, chưa nghiệm thu toàn bộ Giai đoạn B.**

### 22.1 Composition root và production RAW store
- `AppContainer` tạo một `MasterRawLakeStorage(context.filesDir)`.
- `MasterRawLakeStorage.rawWebsiteCaptureRepository` là `FiveProductRawReservoirStore`.
- `RawWebsiteCaptureClient(captureStore = rawWebsiteCaptureRepository)` là HTTP capture client production.
- `RawWebsiteCaptureInventory(store = rawWebsiteCaptureRepository)` đọc inventory/audit; không fetch và không ghi Evidence/Canonical.
- `BulkSourceReservoirCoordinator` là updater được wire vào `AppContainer.updateAllGamesCoordinator`; nhận RAW client và Evidence/ManualRefresh/Canonical dependencies.
- AppContainer cũng inject cùng router vào `GitHubDataPoolBootstrapper` và `LOTOSIDeviceSyncSnapshotExporter`.

### 22.2 RAW store contract
- `RawWebsiteCaptureStore`: append/read/listCaptureIds/bodyBlobCount/export/import.
- `FileRawWebsiteCaptureRepository`: file-backed namespace, append/read-back capable, body content-addressed, metadata carries source/productId/role/identity.
- `FiveProductRawReservoirStore`: routes append by immutable `capture.productId`; read/list aggregate five child stores; body count aggregates five product directories.
- `migrateLegacySharedDirectory`: imports legacy captures through router, verifies read-back; legacy source is not deleted by the inspected method.
- `RawWebsiteCaptureClient.fetch`: persists successful HTTP response capture before parser; RAW capture records include source, productId, role and optional official DrawIdentity.
- `readDiscoveryCaptures(source, productId)`: offline replay filtered by source + productId.

### 22.3 GitHub Data Pool import path
`GitHubDataPoolBootstrapper → LOTOSIBackupRestoreCoordinator.appendPublicDataPoolFrom → staged UNPARSED capture directory → RawWebsiteCaptureStore.importVerifiedFilesFrom`.

- Archive staging first validates expected capture/body counts and capture metadata.
- Production destination is `FiveProductRawReservoirStore`, whose import routes each capture by embedded productId and read-back verifies.
- GitHub Data Pool import therefore lands in product RAW reservoirs through the router; no direct bypass to a single flat production RAW directory was found in this inspected path.
- The import operation also merges staged immutable Evidence and Canonical snapshot/history through separate typed paths; these are not RAW intake operations and must be considered separately in B2/B3.

### 22.4 Device sync export path
- AppContainer passes the same five-product router to `LOTOSIDeviceSyncSnapshotExporter`.
- Export uses the store interface's `exportVerifiedFilesTo`; router aggregates child stores into export directory.
- Need inspect exact exporter file and worker trigger semantics in next B1 substep to establish snapshot atomicity, concurrency and whether export includes all five products.

### 22.5 Preliminary bypass audit
Inspected: AppContainer, BulkSourceReservoirCoordinator, RawWebsiteCaptureClient, RawWebsiteCaptureStore, ProductRawReservoirStore, MasterRawLakeStorage, GitHubDataPoolBootstrapper, LOTOSIBackupRestoreCoordinator, RawWebsiteCaptureInventory, Data Pool/Device Sync workers.
- No alternate production RAW store is instantiated in the inspected AppContainer path.
- This is not yet a repository-wide proof that no direct `FileRawWebsiteCaptureRepository` or `RawWebsiteCaptureStore` construction exists in other source sets, test helpers, or migration tools.
- Need complete reference scan for constructors, append/import/export calls, workers and any direct source adapters that write immutable Evidence outside the Bulk flow.

### 22.6 Key architecture risks to resolve
1. `RawWebsiteCaptureStore.bodyBlobCount()` has default value 0; router overrides it, but any alternate/mock store relying on default may silently report zero. Audit all implementations.
2. GitHub restore currently stages a flat unparsed namespace then routes into product reservoirs. Validate collision handling and idempotency for same capture ID across products; product-specific isolation must hold.
3. `RawWebsiteCaptureClient` is optional-store capable; production wiring supplies store, but tests/alternate construction can fetch without persistence. Confirm no production caller constructs it without store.
4. `PrimarySourceAdapters` used by ManualRefresh are also passed the Evidence repository. This is a distinct exact-refresh path and must not be confused with RAW client path; inspect whether adapters perform direct network fetch and Evidence append outside the five-product RAW reservoir.
5. `LOTOSIDeviceSyncSnapshotExporter` and worker concurrency must not export partial intake state as a completed pool snapshot.

### 22.7 Next actions
- B1.2 inspect device exporter and sync worker end-to-end; establish file manifests and transaction boundary.
- B1.3 inspect all PrimarySourceAdapter/ManualRefresh fetches for RAW bypass.
- B1.4 complete repository-wide reference scan of all RAW/Evidence/Canonical write entry points.
- B1.5 produce one per-product data-flow diagram and read/write matrix before modifying production code.

No production code changed in this substep. No external provider fetch was made. Draw ID remains official mã kỳ. Source list, quorum, algorithms and stored data unchanged.


---

## 23. Giai đoạn B1.2 – Device Sync snapshot/export audit (30/12/2026)

**Trạng thái: FINDINGS RECORDED – phát hiện thiếu transaction barrier; chưa sửa code.**

### 23.1 Snapshot creation
Class `LOTOSIDeviceSyncSnapshotExporter` is in `app/src/main/java/com/lotosi/app/data/GitHubDeviceSyncUploader.kt`.
- Reads Canonical stats first.
- Exports SQLite backup snapshot.
- Exports immutable Evidence files and checks exported count is at least the Canonical evidence reference count.
- Exports all RAW capture files via `RawWebsiteCaptureStore.exportVerifiedFilesTo`.
- Checks exported RAW count equals `rawCaptureRepository.listCaptureIds().size`.
- Builds archive and fingerprint from database + Evidence + RAW files.
- The router's export aggregates five product child stores.

### 23.2 Worker and serialization
`LOTOSIDeviceSyncWorker.doWork()`:
- Acquires `LOTOSIGitHubDataSyncLock.mutex`.
- Pulls GitHub Data Pool, reads local Canonical stats, creates snapshot, uploads it.
- Scheduler uses unique periodic work with KEEP and unique immediate work with REPLACE.
- This mutex serializes device sync operations; inspected code does not show Bulk RAW intake acquiring the same mutex.

### 23.3 Critical consistency gap
Snapshot creation reads/copies three independently mutable stores (Canonical SQLite, immutable Evidence, five RAW reservoirs) without a shared cross-store read/write lock or transaction token.
- The RAW count equality check only compares two inventory reads during RAW export; it does not prove Canonical/Evidence/RAW all represent the same logical intake epoch.
- Device sync mutex does not, in inspected wiring, block BulkSourceReservoirCoordinator from appending RAW or Evidence / ManualRefresh from writing Canonical.
- Therefore snapshot can be internally valid file-by-file yet cross-store inconsistent if intake/verification mutates stores during export.
- Current code has no explicit `RAW_INTAKE_COMPLETE` epoch marker in snapshot manifest (verify manifest fields before proposing schema change).

### 23.4 Safety requirements for future fix
1. Introduce a shared MasterRawLake/LOTOSI data-plane read/write gate used by Bulk intake, Evidence/Canonical admission, GitHub Data Pool import and Device Sync snapshot.
2. Snapshot must take a consistent read boundary across all three namespaces, or record a monotonic generation/epoch and retry if any store changes during export.
3. Do not use the Device Sync mutex alone as a substitute; it only serializes sync workers.
4. Ensure no deadlock: define lock order and cancellation-safe release.
5. Test concurrent append during snapshot; snapshot must either block or detect generation change and retry/fail closed.
6. Keep product reservoir isolation and export all five streams.
7. Do not block normal reads longer than required; consider read/write lock with snapshot read lock and intake/admission write lock.

### 23.5 Scope
No provider fetch made. No source, Draw ID, quorum, algorithm or stored records changed. No production code changed in this audit step. No CI run. Next: inspect ManualRefresh direct provider/Evidence writes (B1.3), then complete all write callers before implementing shared lock.


---

## 24. Giai đoạn B1.3 – audit PrimarySourceAdapter / ManualRefresh RAW bypass (30/12/2026)

**Trạng thái: BYPASS CONFIRMED – cần hợp nhất network capture path trước khi refactor hai pha.**

### 24.1 Production adapters
- `AppContainer` tạo bốn `HttpPrimarySourceAdapter` từ `PrimarySource.ACTIVE_PRIMARY_SOURCES`.
- Mỗi adapter nhận `ApprovedPrimarySourceHttpClient`, parser và `immutableEvidenceRepository`; không nhận `RawWebsiteCaptureStore` hoặc `RawWebsiteCaptureClient`.
- `HttpPrimarySourceAdapter.discover()` gọi trực tiếp `http.fetch(source, endpoint)` khi không có persisted exact evidence.
- `HttpPrimarySourceAdapter.fetch(identity)` cũng gọi trực tiếp `http.fetch`.
- Hai đường này parse response và trả `PrimarySourceCapture`, không ghi UNPARSED RAW reservoir.

### 24.2 Evidence lookup/reuse and write
- `persistedTargetCapture()` đọc từ `SourceEvidenceStore` (immutable verified Evidence), lọc theo source + productId + natural Draw ID + slot/date; re-parse raw evidence và kiểm tra normalized payload + SHA-256.
- `ManualRefreshCoordinator.refreshInternal()` có thể gọi adapter.fetch khi preFetched capture chưa có.
- ManualRefresh validates source, exact identity, payload schema and digest, then calls `evidenceStore.append()` before TwoOfThreeVerifier and Canonical admission.
- Do đó direct ManualRefresh path có thể network-fetch và persist Evidence mà không có UNPARSED RAW capture trước đó.
- Khi Bulk cung cấp preFetchedCaptures đủ, adapter.fetch có thể được bỏ qua cho các source đã prefetched; nhưng adapter path vẫn tồn tại khi thiếu capture / direct refresh call.

### 24.3 Architecture consequence
Đây là bypass thực tế so với mục tiêu “mọi provider response trước hết phải được lưu vào đúng product RAW reservoir; verification chỉ đọc/replay RAW”.
- Không thể chỉ sửa Bulk coordinator; phải đưa shared capture writer xuống HTTP fetch boundary.
- Cần refactor `PrimarySourceHttpFetcher` / `ApprovedPrimarySourceHttpClient` hoặc decorator để mọi successful HTTP response được persist trước parser.
- Capture metadata phải giữ source, productId, role, requested/final URL, status, headers, retrievedAt, body digest và exact DrawIdentity khi known.
- Discovery index captures và exact-draw captures phải phân biệt role, không để exact response bị tính nhầm thành discovery index.
- ManualRefresh phải nhận capture từ RAW replay; không được gọi provider trực tiếp ở verification phase.
- Existing Evidence reuse remains an immutable verification cache; it must not substitute for raw intake storage.

### 24.4 Guardrails
- Không đổi active source list (4 sources), endpoint resolver, anti-bot cooldown, request budget, Draw ID mã kỳ, quorum 2/4, parser/schema or Canonical rules.
- Không xóa/ghi đè existing Evidence.
- Before change, enumerate every production call to `PrimarySourceHttpFetcher.fetch`, `PrimarySourceAdapter.fetch`, and `PrimarySourceDiscoveryAdapter.discover`.
- Tests must prove every successful provider HTTP response is persisted to product RAW before parsing/admission, and that replay causes no network request.
- No provider network fetch was made during this audit. No code changed. No CI run.

### 24.5 Next
B1.4 repository-wide caller scan for HTTP fetch, RAW append/import/export, Evidence append, ManualRefresh refresh and Canonical writes. Then publish complete read/write matrix and one-flow-per-product design before implementing shared capture boundary.


---

## 25. Giai đoạn B1.3 – sửa RAW bypass tại PrimarySourceAdapter (30/12/2026)

**Trạng thái: CODE COMMITTED – targeted CI chưa có kết quả tại thời điểm ghi log.**

### Thay đổi production
- `HttpPrimarySourceAdapter` nhận thêm `RawWebsiteCaptureStore`.
- Khi `discover()` nhận HTTP 2xx, response được append vào RAW với role `DISCOVERY_INDEX`, productId, requested/final URL, retrievedAt, status, content type, headers, body và SHA-256 trước khi parser chạy.
- Khi `fetch(identity)` nhận HTTP 2xx, response được append vào RAW với role `DATED_RESULT` và official DrawIdentity (mã kỳ) trước parser.
- Append được read-back xác minh digest và body; lỗi append/read-back trả `Invalid`, không tiếp tục parser/admission.
- `AppContainer` truyền cùng `FiveProductRawReservoirStore` đang dùng bởi Bulk RAW client. Không tạo bể mới.
- Persisted Evidence reuse path vẫn được giữ nguyên; không phát sinh network request khi exact evidence hợp lệ đã tồn tại.

### Tests added
- `successfulAdapterResponsesArePersistedToRawBeforeParserAdmission`: discovery và exact fetch ghi đúng role/product/identity.
- `rawPersistenceFailurePreventsParserAdmission`: RAW write failure fail-closed.
- Test file: `HttpPrimarySourceAdapterTest.kt`.

### Commit
`9ab492651bcd38f618121e82a6838e456643275c`

### Phạm vi chưa hoàn tất
- Optional constructor store remains for compatibility/tests; production AppContainer explicitly supplies router.
- This does not yet prove every HTTP fetcher/caller in every source set uses this adapter.
- VietVuDanh NDJSON and BulkSourceReservoirCoordinator's separate `httpFetcher.fetch` path still require audit to prove RAW-first persistence.
- No source list, endpoint, request policy, Draw ID, quorum, parser or forecast algorithm changed.
- Run targeted adapter unit tests and Kotlin compilation next; record exact CI result before accepting B1.3.


---

## 26. B1.4 – fail-closed RAW persistence guard (30/12/2026)

**Status: CODE COMMITTED; targeted tests pending.**

### Changes
- `RawWebsiteCaptureClient.fetch()` now rejects requests when no `RawWebsiteCaptureStore` is configured. A successful HTTP response can no longer be returned as RAW success without persistence.
- After append, the client reads the capture back and verifies SHA-256, body bytes, productId, source, role and DrawIdentity.
- `BulkSourceReservoirCoordinator.fetchSource()` no longer falls back to `httpFetcher.fetch()` when the RAW client is absent. It returns `Unavailable` and fails closed.
- The existing HTTP transport remains in the class for constructor compatibility but is not invoked by the missing-RAW-client fallback.

### Commit
`4a05007300257d80747e8e54f06498bf575c9e33`

### Validation pending
- Run `BulkSourceReservoirCoordinatorTest` and `RawWebsiteCaptureClientTest` targeted suites.
- Run Kotlin compilation.
- Check legacy tests/fixtures that intentionally construct a client without a store; update fixtures to provide an in-memory store where necessary.
- Confirm production AppContainer supplies the five-product router.
- This change does not yet introduce the proposed `RawWebsiteCaptureRunner` interface; that abstraction remains deferred until caller/test migration is proven.
- No provider fetch was made. No source, Draw ID, quorum, algorithm, or stored data changed.


---

## 27. B1.5 – Nối Five-Product RAW Intake Barrier vào production coordinator (30/12/2026)

**Trạng thái: CODE COMMITTED – CHƯA CHẠY TEST THEO CHỈ ĐẠO.**

### Thay đổi
- `BulkSourceReservoirCoordinator.run()` có hai pha điều phối rõ:
  1. `collectRawIntake()` cho đủ năm product streams; chỉ đọc RAW hiện có hoặc fetch + persist response vào product RAW reservoir.
  2. Chỉ sau khi `FiveProductRawIntakeBarrier.isOpen()` mới gọi `collectProduct()` để parse/replay, ghi immutable Evidence, chạy quorum và ManualRefresh/Canonical admission.
- Intake receipt phân biệt trạng thái từng source: RAW_CAPTURED, REUSED_RAW, cooldown, route rejection hoặc unavailable.
- Nếu RAW store không đọc được, receipt ghi failure và coordinator fail-closed; không vào verification.
- VietVuDanh NDJSON được lấy qua cùng `RawWebsiteCaptureRunner`, giữ RAW trước parse.
- Giai đoạn verification replay persisted VietVuDanh NDJSON thay vì fetch lại lần hai nếu RAW capture đã tồn tại.
- Không thay đổi source list, provider routes, quorum 2/4, Draw ID contract hoặc thuật toán dự báo.

### Commits
- `ad2359d30ccdbb13c3fbcc96558d0c04d7eea411` – wire five-product barrier and two-phase coordinator flow.
- `24419f0c9d13097b1267792fa25ee331e302463f` – correct intake receipt handling.
- `0d5d95fc40540689cfcdf6e7ae703b450879fa6d` – keep capture ID semantics accurate.
- `4b1f05c93a91ee2635a67a9c7637177520f61e20` – replay VietVuDanh RAW instead of refetching during verification.

### Giới hạn cần rà soát tiếp
- Barrier hiện chứng minh mọi product đã có terminal RAW intake receipt; terminal receipt có thể ghi nhận source cooldown/unavailable, không có nghĩa 4/4 source đã capture thành công.
- Cần tiếp tục kiểm tra daily dated-result intake: hiện discovery RAW barrier được nối trước verification, nhưng exact dated-result fetch có thể vẫn xảy ra trong `collectProduct()` theo từng product. Muốn bảo đảm tuyệt đối mọi HTTP response của lượt daily cũng intake đủ 5 product trước quorum, phải tách tiếp exact-ID fetch thành pha RAW riêng.
- Cần rà soát cooldown scope product/source và concurrency để bảo đảm một source failure của product này không vô tình khóa source đó cho product khác.
- Chưa xác nhận compile hoặc test; không được đánh dấu PASS.


## 28. B1.3 – HttpPrimarySourceAdapter fail-closed khi thiếu RAW store (30/12/2026)

**Trạng thái: CODE COMMITTED – CHƯA CHẠY TEST/CI.**

- Phát hiện persistRawResponse() vẫn có nhánh compatibility tạo RawWebsiteCapture trực tiếp khi rawCaptureStore == null. Nhánh này cho phép parser tiếp tục dù response chưa được lưu vào RAW reservoir, trái với nguyên tắc RAW-first.
- Đã sửa: thiếu RawWebsiteCaptureStore thì trả null; caller trả SourceFetchResult.Invalid và dừng trước parser/admission.
- Production AppContainer vẫn phải inject FiveProductRawReservoirStore; thay đổi này không tạo store mới và không ảnh hưởng dữ liệu đã lưu.
- Commit: 5caf85256ed3e36d3adcd556045a702a82fd4df3.
- Chưa chạy test/CI theo chỉ đạo. Cần kiểm tra các test/fixture khởi tạo adapter không có store và xác nhận production wiring; không đánh dấu PASS.
- Không thay đổi provider, endpoint, Draw ID, quorum, thuật toán, AI weights hoặc Canonical data.

---

## 29. PR52 – xác minh RAW wiring và phân tích barrier exact-result (30/12/2026)

**Trạng thái: AUDIT CONFIRMED – sequencing defect còn mở; chưa có code runtime mới trong mục này.**

### 29.1 Production RAW store wiring

Đã đọc `app/src/main/java/com/lotosi/app/AppContainer.kt` tại branch `fix/draw-sequence-main-six-only`.

- `masterRawLakeStorage.rawWebsiteCaptureRepository` là RAW repository dùng chung.
- `RawWebsiteCaptureClient(captureStore = rawWebsiteCaptureRepository)` được tạo từ repository này.
- `HttpPrimarySourceAdapter(..., rawCaptureStore = rawWebsiteCaptureRepository)` nhận cùng repository.
- `BulkSourceReservoirCoordinator` nhận `RawWebsiteCaptureClientRunner(rawWebsiteCaptureClient)`.

Kết luận giới hạn: **production wiring có inject RAW store vào các đường trên**. Điều này không chứng minh mọi caller/fetch đều đã đi qua RAW-first; từng call path vẫn phải audit riêng.

### 29.2 Barrier hiện tại chưa bao phủ exact dated-result fetch

Đã đọc `BulkSourceReservoirCoordinator.kt` tại HEAD `4672b142db8b3a76fea3bce37906a2e7f3831875`.

- `run()` thực hiện discovery RAW intake cho 5 product tasks và kiểm tra `FiveProductRawIntakeBarrier`.
- Sau barrier, `run()` gọi `collectProduct()` tuần tự theo từng sản phẩm.
- Bên trong `collectProduct()`, discovery RAW được replay/parse; sau đó từng identity được đưa vào `TwoOfThreeVerifier().verify(...)`.
- Nếu chưa đạt quorum, exact dated-result request có thể được thực hiện ngay trong vòng identity của sản phẩm hiện tại qua `fetchSource(..., DATED_RESULT, identity)`.
- Vì thế, quorum của sản phẩm trước có thể chạy trước khi exact RAW fetch của sản phẩm sau hoàn tất. Barrier hiện tại chỉ chứng minh terminal discovery-intake outcomes cho 5 product streams, không chứng minh global exact-RAW completion.

### 29.3 Thiết kế sửa bắt buộc trước khi triển khai

Không thêm một barrier giả hoặc chỉ đổi tên Phase 2. Cần tách state/stage có dữ liệu rõ ràng:

1. `DiscoveryIntakeStage`: chỉ persist/reuse discovery RAW cho cả 5 product streams.
2. `DiscoveryReplayPlanStage`: replay RAW offline, xác định candidate natural Draw IDs và source-proven date/slot; không gọi Quorum, Evidence admission hoặc Canonical.
3. `ExactRawIntakeStage`: gom các exact lookup requests hợp lệ từ toàn bộ 5 sản phẩm; áp dụng nguyên vẹn `ExactDrawLookupGate`, source cooldown, historical suppression và daily limit; persist mọi response vào RAW trước parser.
4. `VerificationAdmissionStage`: chỉ sau khi exact RAW stage terminal cho toàn bộ 5 sản phẩm mới parse exact responses, chạy result quorum và metadata quorum, persist Evidence và gọi ManualRefresh.

Mỗi stage cần receipt theo product/source/request identity, phân biệt:
- fetched and persisted;
- reused persisted RAW;
- intentionally suppressed by policy/cooldown;
- route rejected;
- unavailable/invalid;
- stage failure.

Không được coi cooldown/unavailable là một capture thành công; barrier chỉ xác nhận stage đã có terminal receipt, còn completeness/eligibility phải báo cáo riêng.

### 29.4 Guardrails

- Không đổi 4 approved sources, quorum 2/4, endpoint policy, Draw ID contract hoặc payload schema.
- Không refetch RAW đã tồn tại; giữ anti-bot/cooldown và exact lookup one-shot semantics.
- Không ghi Evidence/Canonical trong Discovery Replay hoặc Exact RAW intake stages.
- Không chạy test/CI theo chỉ đạo hiện tại; không merge PR52; không sửa main.
- Sau refactor, bổ sung test chứng minh không có Quorum/ManualRefresh call trước global exact-RAW barrier; chỉ chạy khi chủ dự án cho phép.

**Kết luận:** AppContainer RAW store wiring đã được xác nhận. Global exact-RAW-before-quorum chưa đạt. Đây là blocker kế tiếp của PR52 và phải được sửa bằng staged orchestration thực, không được báo PASS dựa trên discovery barrier hiện tại.

---

## 30. PR52 – replay exact dated-result RAW đã persist (30/12/2026)

**Trạng thái: CODE UPDATED – chưa chạy test/CI theo chỉ đạo.**

### Vấn đề được xử lý

Exact dated-result response đã được lưu vào RAW với role `DATED_RESULT`, nhưng `RawWebsiteCaptureRunner` trước đây chỉ công khai `readDiscoveryCaptures()`. Ở lượt đồng bộ sau, `ExactDrawLookupGate` có thể từ chối request lặp, trong khi coordinator không đọc lại được exact RAW đã lưu để dựng source evidence. Điều này làm mất khả năng replay offline sau one-shot lookup/process restart.

### Thay đổi

- `RawWebsiteCaptureRunner` bổ sung `readDatedResultCaptures(productId)` với default empty list để giữ tương thích các fake/legacy runner chưa triển khai API.
- `RawWebsiteCaptureClientRunner` delegate sang `RawWebsiteCaptureClient`.
- `RawWebsiteCaptureClient.readDatedResultCaptures()` chỉ đọc captures có đúng productId, role `DATED_RESULT` và identity khác null từ RAW store; không gọi network.
- `BulkSourceReservoirCoordinator` đọc exact RAW đã persist, nhóm theo canonicalized `DrawIdentity`, kiểm tra source thuộc active approved sources và kiểm tra HTTP Age metadata; sau đó parse offline bằng exact product/date/slot/Draw ID và chỉ thêm capture khi parsed identity khớp scheduled identity.
- Exact RAW replay diễn ra trước vòng `TwoOfThreeVerifier` và trước khi kiểm tra/cấp phép exact lookup mới; provider request one-shot/cooldown hiện hữu không bị nới lỏng.

### Giới hạn còn lại

Đây là sửa lỗi replay/persistence visibility, **không hoàn tất global exact-RAW barrier**. `collectProduct()` vẫn có thể chạy Quorum của một product trước khi exact fetch của product tiếp theo được thực hiện. Cần refactor stage toàn cục riêng cho Discovery Replay Plan và Exact RAW Intake trước khi kết luận RAW-before-Quorum đã đạt đầy đủ.

### Guardrails và xác minh

- Không thay đổi nguồn, endpoint policy, quorum, Draw ID, payload schema, thuật toán, weights hoặc Canonical policy.
- Không refetch capture đã lưu; không thay đổi cooldown/one-shot gate.
- Không chạy test/CI; không merge PR52; không sửa main.
- Chưa có bằng chứng runtime/test xác nhận hành vi mới; trạng thái là CODE UPDATED / NOT TESTED.

---

## 31. PR52 – audit sequencing exact RAW và trạng thái Git (30/12/2026)

**Trạng thái: BLOCKER CONFIRMED – chưa sửa runtime; không chạy test/CI.**

### 31.1 Trạng thái PR tại lần kiểm tra này
- PR #52: OPEN, `merged=false`.
- HEAD: `93af10857ba1a2eca4beff05109c0dcae26a22af`.
- GitHub hiện báo `mergeable=true`; trạng thái trước đó `mergeable=false` đã thay đổi. Đây chỉ là metadata mergeability của GitHub, không phải nghiệm thu kỹ thuật.
- Main không được sửa; PR không được merge.

### 31.2 Vị trí sequencing defect đã xác nhận
Đọc lại `BulkSourceReservoirCoordinator.kt` tại HEAD trên:
- `run()` chỉ có global barrier cho `collectRawIntake()` discovery captures.
- Sau barrier, `collectProduct()` được gọi lần lượt từng product.
- Trong `collectProduct()`, candidate identity được tạo từ discovery captures và persisted exact RAW được replay offline trước vòng identity.
- Tuy nhiên, bên trong vòng `identities.forEachIndexed`, code gọi `TwoOfThreeVerifier().verify(...)` trước; nếu chưa đủ quorum mới chạy vòng exact lookup và `fetchSource(..., DATED_RESULT, identity)`.
- Do đó, product hiện tại có thể vào result quorum trong khi exact dated-result RAW của product tiếp theo chưa được intake. Exact response vẫn được persist trước parser nhờ RAW runner, nhưng thứ tự toàn cục RAW-before-Quorum chưa được bảo đảm.

### 31.3 Điều kiện kỹ thuật trước khi sửa
Không chuyển nguyên vòng exact lookup lên đầu một cách máy móc: danh sách exact lookup phụ thuộc vào identity đã được chuẩn hóa từ discovery captures và metadata date/slot đã chọn duy nhất. Cần tách logic hiện có thành hàm thuần/plan builder dùng chung để tránh hai implementation metadata-resolution khác nhau.

Thiết kế triển khai:
1. Tách bước discovery replay + candidate normalization + source vote + unique date/slot selection thành `buildExactRawLookupPlan(task, persistedDiscoveryRaw)`; bước này chỉ parse RAW cục bộ, không ghi Evidence, không gọi verifier, không gọi ManualRefresh.
2. Tạo request plan toàn cục cho đủ 5 product streams. Mỗi item phải giữ productId, canonical natural Draw ID, resolved date/slot, source và lý do eligibility.
3. Chạy exact RAW intake toàn cục trên plan, dùng lại persisted DATED_RESULT RAW trước; giữ nguyên exact one-shot gate, cooldown, daily limit, historical suppression và endpoint resolver. Mọi network response phải đi qua `RawWebsiteCaptureRunner.fetch(..., DATED_RESULT, identity)`.
4. Ghi terminal receipt cho mọi planned request, phân biệt `PERSISTED`, `REUSED`, `SUPPRESSED`, `COOLDOWN`, `ROUTE_REJECTED`, `UNAVAILABLE`, `INVALID`, `FAILED`. Không coi trạng thái terminal là capture thành công.
5. Chỉ khi cả 5 product có exact-stage terminal receipts mới gọi `collectProduct()` ở chế độ replay-only. Tắt network exact lookup bên trong `collectProduct()`; mọi verifier và Evidence/Canonical admission chỉ chạy sau barrier.
6. Không thay đổi logic metadata vote, source independence, result quorum 2/4, session handling Lotto hoặc Canonical admission.

### 31.4 Rủi ro và kiểm soát
- Phải giữ nguyên semantics của `ExactDrawLookupGate`: không mở lại request đã attempted.
- Phải xử lý product không có candidate identity như stage terminal với 0 planned exact requests; không để barrier treo.
- Exact RAW parse/replay phải xác nhận product + natural Draw ID + date + slot; không bind metadata bằng phỏng đoán.
- VietVuDanh NDJSON hiện được replay từ DISCOVERY_INDEX; không tạo exact request cho nguồn này nếu logic hiện tại quy định nó đã được kiểm tra.
- Không append parsed Evidence trong plan/intake stage.
- Không gọi `TwoOfThreeVerifier` hoặc `ManualRefreshRunner.refresh()` trước global exact barrier.
- Không chạy test/CI, không fetch provider data, không merge PR52, không sửa main.

**Kết luận:** đã xác nhận chính xác điểm gọi verifier nằm trước exact lookup trong mỗi product loop. Đây là sequencing defect còn mở; mục 31 chỉ ghi nhận audit và thiết kế refactor, không tuyên bố đã sửa hoặc PASS.
