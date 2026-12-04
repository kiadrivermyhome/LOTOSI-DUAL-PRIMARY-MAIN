# LOTOSI — BIÊN BẢN BÀN GIAO CHAT MỚI NHẤT
**Cập nhật:** 04/12/2026 (Asia/Ho_Chi_Minh)  
**Trạng thái:** Quy tắc bắt buộc cho mọi Chat mới. Đọc toàn bộ trước khi thao tác.

> **NGUYÊN TẮC KHÔNG THỂ THAY THẾ — ƯU TIÊN CAO NHẤT.** Không tự ý diễn giải, nới lỏng, thay đổi hoặc bỏ qua. Chỉ người dùng mới có quyền yêu cầu thay đổi. Các handoff cũ có nội dung nguồn XoSo.xyz đã lỗi thời; quyết định mới ngày 04/12/2026 thay thế nội dung đó.

## I. NGUYÊN TẮC KHÔNG THỂ THAY THẾ

### 1. Một mã nguồn chuẩn duy nhất
- Repository chuẩn: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`; nhánh chuẩn: `main`.
- Chỉ một cây mã nguồn chuẩn và một Master Baseline được chấp nhận.
- Không tự ý tạo nhánh, cây mã nguồn, ZIP hoặc baseline song song; không lặp tác vụ đã hoàn tất.
- ZIP/handoff chỉ là tài liệu tham khảo, không được CI giải nén, dựng mã nguồn, sửa mã nguồn hoặc push trở lại `main`.
- Trước mỗi lần ghi GitHub phải fetch HEAD mới nhất và file hiện hành. Mọi thay đổi phải ghi commit, phạm vi, test và bằng chứng.
- Chỉ tạo nhánh tạm khi người dùng cho phép hoặc thật sự bắt buộc về kỹ thuật; phải có kế hoạch tích hợp/dọn nhánh.

### 2. Ba nguồn dữ liệu chính — cố định theo quyết định mới nhất
1. **XSKT.com.vn**
2. **Minh Chính** — `minhchinh.com`
3. **Xổ Số Minh Ngọc** — host chuẩn `xosominhngoc.net.vn`

Xổ Số Minh Ngọc đã thay XoSo.xyz theo quyết định ngày 04/12/2026. XoSo.xyz không còn là nguồn chính, không được tham gia quorum, ingestion, canonical history, Feature Store hoặc AI Training. Chỉ giữ định danh XoSo.xyz nếu cần giải mã evidence bất biến cũ; không được relabel evidence cũ thành Minh Ngọc.

### 3. Quy tắc đối chiếu 2/3
- Ít nhất **2 trong 3 nguồn chính** khớp chính xác cùng sản phẩm, draw ID, ngày, timestamp/slot và toàn bộ cấu trúc kết quả thì xác nhận `TRUE`.
- Không bắt buộc cả ba nguồn phản hồi. Một nguồn thiếu/chậm/không truy cập được không tự động tạo `CONFLICT`.
- Hai nguồn khớp, nguồn thứ ba bất đồng: vẫn áp dụng 2/3, đồng thời lưu đầy đủ dấu vết bất đồng/provenance.
- Không có cặp khớp: không được `TRUE`, không được đưa vào huấn luyện.
- `TRUE` xác nhận quorum; AI Training chỉ được nhận dữ liệu sau khi schema, provenance, raw evidence, SHA-256, parser version và chronology đều hợp lệ.
- Không ghép khác sản phẩm, kỳ, ngày hoặc slot để tạo quorum.

### 4. Phạm vi sản phẩm — chỉ 5 sản phẩm LOTOSI
- Power 6/55
- Max 3D Pro
- Mega 6/45
- Max 3D
- Lotto 5/35 — hai phiên 13:00 và 21:00 là hai kỳ riêng.
Không trộn xổ số tỉnh/thành, đài, khu vực hoặc sản phẩm ngoài danh mục. Giữ đúng schema, bonus/special và số 0 ở đầu mã 3D.

### 5. Loại trừ nguồn/dữ liệu ngoài phạm vi
- LOTOSI là dự án độc lập; không phụ thuộc, kiểm thử, nhập dữ liệu hoặc dùng nguồn Vietlott trong bất kỳ luồng vận hành nào.
- Nguồn ngoài ba nguồn chính chỉ là tham khảo/dự phòng; không được tự ý nâng thành nguồn chính hoặc thay thế quorum.
- XoSo.xyz chỉ có thể tồn tại trong vùng evidence lịch sử được cách ly.
- Khi phát hiện dấu vết nguồn bị loại trừ trong code, test, fixture, mock, workflow, cấu hình, dữ liệu hoặc provenance: truy nguyên và xử lý tận gốc; không chỉ bỏ test/thêm ngoại lệ để CI xanh.

### 6. Không tự ý thay đổi lõi AI
- Không thay thuật toán dự đoán, AI weights, production pipeline hoặc dữ liệu huấn luyện, trừ thay đổi tối thiểu cần thiết để thực thi chính sách nguồn/provenance hoặc có chỉ thị rõ của người dùng.
- Bảo toàn no-future-leakage trong backtest/OOS.
- Phân biệt dữ liệu lịch sử với model weights/checkpoints.
- Duy trì truy vết Pipeline Run ID ↔ Neural Training Receipt/checkpoint.

### 7. Nền tảng và tính trung thực
- Android tối thiểu API 30 (Android 11+); không hỗ trợ Android 10 trở xuống.
- Chỉ ghi PASS khi có log đúng commit/job/lệnh. Phân biệt PASS, FAIL, NOT RUN, BLOCKED.
- Không tuyên bố đã sửa/commit/push/merge/build/test nếu chưa xác minh bằng công cụ và bằng chứng thực tế.

## II. TRẠNG THÁI GITHUB ĐÃ XÁC MINH
- Repository Private: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`.
- HEAD `main` tại thời điểm lập biên bản: `62ecea8dc128838351597ba629071d677c6b452f`.
- Snapshot cây: **66 entries**, **18 Kotlin files ngoài đường dẫn unit-test**, **9 Kotlin test/instrumentation files** theo bộ đếm đường dẫn.
- Có Gradle project, `app/build.gradle.kts`, `app/src/main`, unit tests và instrumentation test.
- Handoff/audit liên quan: `HANDOFF/SOURCE_READINESS_2026-12-04.md`, `HANDOFF/MAINACTIVITY_RESPONSIBILITY_MAP_2026-12-04.md`, `HANDOFF/MAINACTIVITY_STATE_FIELD_AUDIT_2026-12-04.md`, `HANDOFF/MAINACTIVITY_SYMBOL_DEPENDENCY_LEDGER_2026-12-04.md`, `SOURCE_POLICY.md`.
- Các handoff 03/12 ghi XoSo.xyz là nguồn thứ ba đã lỗi thời ở nội dung nguồn chính.

### Commit thay nguồn đã ghi nhận trên main
- `3886b09408ee654370bc386a65182df93c09c87c` — thêm Minh Ngọc và active source set.
- `4e017b8609461e0b803567a707dfc48f1b54c103` — verifier chỉ xét nguồn chính hoạt động.
- `2e276062d7310455f6a2a1bd648666e15c47ae1c` — host Minh Ngọc trong Training Admission.
- `5f5444c59c76858e3ea3baa1cf79d6de6cbd179f` — test loại evidence XoSo.xyz khỏi quorum.
- `62ecea8dc128838351597ba629071d677c6b452f` — cập nhật SOURCE_POLICY, README, SOURCE_READINESS.
Các thay đổi được ghi trực tiếp trên `main`; không tạo nhánh mới.

## III. TRẠNG THÁI NGUỒN MINH NGỌC
Các trang đã xác định:
- Lotto 5/35: https://xosominhngoc.net.vn/lotto535
- Mega 6/45: https://xosominhngoc.net.vn/mega
- Power 6/55: https://xosominhngoc.net.vn/power
- Max 3D: https://xosominhngoc.net.vn/max3d
- Max 3D Pro: https://xosominhngoc.net.vn/max3dpro

Giới hạn: đã xác minh đường dẫn/điều hướng năm sản phẩm qua lớp truy xuất web; nội dung trả về cũ vài tháng nên không chứng minh dữ liệu hiện tại, freshness hoặc cấu trúc API/HTML. Chưa có raw HTTP/API payload đầy đủ kèm status, headers, final URL, retrieval timestamp và SHA-256. Chưa có adapter/parser production hoặc fixture trực tiếp đạt kiểm định. **Minh Ngọc adapter = NOT IMPLEMENTED / NOT VERIFIED.** Không tuyên bố ingestion/source PASS.

## IV. ĐIỂM KỸ THUẬT PHẢI KIỂM TRA
1. `PrimarySource.kt` hiện đặt tên định danh cũ là `XOSO_XYZ_ARCHIVED`. Kiểm tra serializer/deserializer và dữ liệu lưu cũ có dùng literal `XOSO_XYZ` không; đổi tên enum có thể phá khả năng đọc evidence lịch sử. Không sửa trước khi hiểu schema/migration.
2. Quét mọi tham chiếu `XOSO_XYZ`, `XOSO_XYZ_ARCHIVED` và host XoSo.xyz; xác nhận chỉ còn trong vùng lịch sử cách ly.
3. Kiểm tra verifier: nguồn lịch sử không thể tham gia quorum. Kiểm tra Admission: host, exact identity, raw evidence, SHA-256 và chronology.
4. Kiểm tra `PrimarySourceAdapter`, `AppContainer` và wiring thực tế; enum/policy không đồng nghĩa adapter đã hoàn thành.
5. Truy vấn workflow runs mới nhất và đối chiếu SHA. CI của commit `62ecea8...` chưa được xác nhận PASS trong snapshot này.

## V. CÔNG VIỆC CÒN DANG DỞ — THỨ TỰ BẮT BUỘC
1. Fetch lại HEAD `main`; xác nhận có/không commit mới hơn.
2. Rà serializer/schema để bảo toàn định danh evidence cũ.
3. Quét code/test/fixture/config/workflow/data/provenance: không có nguồn bị loại trừ trong vận hành.
4. Đọc adapter contract/wiring; thu thập raw HTML/API thật của Minh Ngọc cho đủ năm sản phẩm. Không viết parser dựa trên crawl cũ hoặc phỏng đoán.
5. Tạo immutable fixtures có provenance, retrieval time, parser version, SHA-256; test số 0 đầu, bonus/special, Lotto 13:00/21:00, thiếu dữ liệu, trang cũ, sai kỳ/sản phẩm, duplicate và conflict.
6. Hoàn thiện adapter + AppContainer wiring; không đổi thuật toán AI.
7. Test 2/3: cặp khớp, chỉ một nguồn, nguồn thứ ba vắng mặt, nguồn thứ ba bất đồng, không có cặp khớp, duplicate, sai identity.
8. Truy vết provenance tới canonical history, Feature Store, AI Training, Neural receipt/checkpoint, backtest/OOS.
9. Chạy policy scan, compile, unit tests, instrumentation, APK build, secret scan; lưu log và URL run.
10. Cập nhật handoff sau khi trạng thái thực tế thay đổi.

## VI. LỊCH SẢN PHẨM
| Sản phẩm | Ngày | Khung giờ/phiên |
|---|---|---|
| Power 6/55 | Thứ Ba, Năm, Bảy | 18:00–18:30 |
| Max 3D Pro | Thứ Ba, Năm, Bảy | 18:00–18:30 |
| Mega 6/45 | Thứ Tư, Sáu, Chủ Nhật | 18:00–18:30 |
| Max 3D | Thứ Hai, Tư, Sáu | 18:00–18:30 |
| Lotto 5/35 | Hằng ngày | 13:00 và 21:00, hai kỳ riêng |

18:00–18:30 là khung giờ công bố/quay, không phải timestamp chính xác. Lưu timestamp thực tế nếu nguồn cung cấp.

## VII. CHECKLIST BẮT BUỘC CHO CHAT MỚI
- [ ] Đọc và tuân thủ tuyệt đối Mục I.
- [ ] Fetch HEAD mới nhất của đúng repository và nhánh `main`.
- [ ] Kiểm tra commit và CI thực tế; không dùng trạng thái cũ làm hiện trạng.
- [ ] Xác nhận nguồn chính: XSKT.com.vn, Minh Chính, Xổ Số Minh Ngọc.
- [ ] XoSo.xyz chỉ là evidence lịch sử cách ly.
- [ ] Xác nhận 2/3 và kiểm tra provenance/schema trước Training.
- [ ] Chỉ năm sản phẩm LOTOSI; Lotto 13:00/21:00 tách riêng.
- [ ] Không dùng Vietlott hoặc nguồn ngoài phạm vi trong vận hành.
- [ ] Không tạo nhánh/ZIP/baseline song song khi chưa được phép.
- [ ] Tiếp tục Mục V, không lặp tác vụ đã hoàn tất nếu không có lý do hồi quy.

### Lệnh tiếp nối
“Tiếp tục LOTOSI từ HEAD mới nhất của `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN` trên `main`. Trước hết đọc và tuân thủ tuyệt đối Mục I — NGUYÊN TẮC KHÔNG THỂ THAY THẾ; kiểm tra GitHub/CI thực tế, sau đó làm đúng thứ tự Mục V. Không tự tạo nhánh, không đổi nguồn/quy tắc, không thay thuật toán AI, không báo PASS khi chưa có bằng chứng.”


## VIII. CẬP NHẬT TIẾN ĐỘ SAU KHI TIẾP TỤC DỰ ÁN (04/12/2026)
- Phát hiện tương thích lịch sử: phiên bản trước dùng enum literal `XOSO_XYZ`; bộ đọc evidence dùng `PrimarySource.valueOf()`, vì vậy chỉ giữ `XOSO_XYZ_ARCHIVED` là chưa đủ để đọc record cũ.
- Đã sửa `PrimarySource.kt`: giữ cả `XOSO_XYZ` và `XOSO_XYZ_ARCHIVED` ở trạng thái deprecated/historical; cả hai đều bị loại khỏi `ACTIVE_PRIMARY_SOURCES`.
- Đã mở rộng `TwoOfThreeVerifierTest`: xác nhận cả hai định danh lịch sử không thể tham gia quorum.
- Đã thêm kiểm thử fixture binary theo đúng format evidence v1: xác nhận record lưu bằng cả hai literal cũ vẫn đọc được, giữ nguyên raw evidence.
- Code commit: `b169250a9e6a13bd5b33e402ca07d73215f1be03` (enum compatibility); `8a457716d3a37e8944120d558e3f606b77880e99` (quorum regression test); `0fb9f42d67a5281fb3c7dc4902ab2b7e803b57f1` (persisted evidence compatibility test).
- Source Guard: SUCCESS trên commit `8a457716d3a37e8944120d558e3f606b77880e99` và trên commit `0fb9f42d67a5281fb3c7dc4902ab2b7e803b57f1`.
- Android CI cho commit `0fb9f42d67a5281fb3c7dc4902ab2b7e803b57f1`: đang chạy tại thời điểm cập nhật biên bản; chưa được ghi PASS. Workflow run: https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47246756085
- Adapter Minh Ngọc: vẫn **NOT IMPLEMENTED / NOT VERIFIED**. Năm trang sản phẩm đã mở được nhưng kết quả web crawl cũ 3–4 tháng, không đủ điều kiện tạo parser fixture hoặc tuyên bố ingestion hoạt động.
- Không thay đổi thuật toán, AI weights, production pipeline hoặc dữ liệu huấn luyện.

**Việc tiếp theo:** chờ Android CI trên đúng code SHA kết luận; sau đó tiếp tục thu thập raw payload mới cho đủ năm sản phẩm Minh Ngọc, kiểm tra schema/draw identity và chỉ triển khai adapter khi có evidence trực tiếp có thể xác minh.


## IX. ĐỐI CHIẾU NGUỒN HIỆN TẠI — 04/12/2026
**Phân biệt:** Đây là kết quả tra cứu công khai để xác định tình trạng nguồn; không phải raw HTTP payload, không phải immutable evidence và không được tự động nhập vào canonical history/AI Training.

### Kết quả 2 nguồn hiện hành khớp
| Sản phẩm | Kỳ/ngày/slot | XSKT.com.vn | Minh Chính | Kết luận tra cứu |
|---|---|---|---|---|
| Mega 6/45 | #01596 · 02/12/2026 | 04 15 29 36 39 40 | 04 15 29 36 39 40 | Match |
| Power 6/55 | #01432 · 03/12/2026 | 02 08 09 11 28 37 + 19 | 02 08 09 11 28 37 + 19 | Match |
| Lotto 5/35 | #01045 · 03/12/2026 · 13:00 | 02 06 11 17 19 + 04 | 02 06 11 17 19 + 04 | Match |
| Lotto 5/35 | #01046 · 03/12/2026 · 21:00 | 18 19 20 29 30 + 07 | 18 19 20 29 30 + 07 | Match |
| Max 3D | #01166 · 02/12/2026 | 20 bộ số theo giải; kết quả ĐB 871 254 | 20 bộ số theo giải; kết quả ĐB 871 254 | Match |
| Max 3D Pro | #00813 · 03/12/2026 | ĐB 505 379; các giải tiếp theo khớp | ĐB 505 379; các giải tiếp theo khớp | Match |

Nguồn tham chiếu:
- XSKT 03/12/2026: https://xskt.com.vn/ngay/3-12-2026
- XSKT 02/12/2026: https://xskt.com.vn/ngay/2-12-2026
- XSKT Max 3D Pro 03/12/2026: https://xskt.com.vn/xsmax3dpro/ngay-3-12-2026
- Minh Chính Lotto 5/35: https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-lotto-535.html
- Minh Chính Power 6/55: https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-power-655.html
- Minh Chính Mega 6/45: https://www.minhchinh.com/xs-mega-645-ket-qua-mega-645-ngay-02-12-2026.html
- Minh Chính Max 3D: https://www.minhchinh.com/xs-max-3d-ket-qua-max-3d-ngay-02-12-2026.html
- Minh Chính Max 3D Pro: https://www.minhchinh.com/xs-max3d-pro-ket-qua-max3d-pro-ngay-03-12-2026.html

### Minh Ngọc — chưa đủ điều kiện xác nhận nguồn thứ ba
Các trang Minh Ngọc được trình duyệt lập chỉ mục với kết quả tháng 07–08/2026, không phải kỳ mới nhất 02–03/12/2026. Vì vậy trạng thái hiện tại là `STALE / NOT VERIFIED FOR CURRENT DRAWS`; không dùng các kết quả cũ để tạo quorum hoặc fixture hiện hành.

### Kết luận và giới hạn
- Với các kỳ trong bảng, XSKT + Minh Chính cung cấp cặp kết quả công khai khớp nhau; theo quy tắc 2/3, đây là **quorum tra cứu 2 nguồn**. Nguồn thứ ba không được xem là bất đồng chỉ vì dữ liệu chưa cập nhật.
- Chưa đủ điều kiện đánh dấu bất kỳ bản ghi nào là `TRAINING_ELIGIBLE`: cần raw payload trực tiếp, HTTP status/headers/final URL, retrieval timestamp, parser version, SHA-256 và lưu trữ bất biến.
- Không tạo fixture từ kết quả search snippet hoặc bản crawl đã render.
- Một số trang nguồn bên ngoài gắn nhãn danh mục riêng của họ. LOTOSI không được sao chép taxonomy/brand đó vào code, tên module, test, workflow hoặc UI. Chỉ trích xuất dữ liệu sản phẩm theo schema LOTOSI và kiểm soát host/path theo SOURCE_POLICY.
- **Không thay đổi code parser trong bước này** vì chưa có raw payload và cấu trúc HTML/API gốc đủ để viết adapter an toàn.

## X. CI ĐANG CHỜ
- Android CI run `47246756085`, commit `0fb9f42d67a5281fb3c7dc4902ab2b7e803b57f1`, tiếp tục trả trạng thái `in_progress` tại lần kiểm tra cuối; chưa có kết luận. Không được gắn PASS cho commit này.
- Source Guard run `47246828466`, commit `065b5e227f8cd653da187c4cde7b4ceec9927602`: `success`.


## XI. VERIFIED UPDATE — 04/12/2026 (supersedes older snapshot status)
- Live `main` HEAD at review: `3d85a852385470f27bd6810585bf5808d17f77b2`.
- Branch inventory: exactly one branch, `main`; no additional branches found.
- Tree inventory: 67 entries; 18 Kotlin production files and 9 Kotlin test/instrumentation files by path-based count.
- Commit `3d85a852385470f27bd6810585bf5808d17f77b2` changes one test file only: `FileImmutableEvidenceRepositoryTest.kt` (missing `StoredSourceEvidence` import correction). No production source changed in that commit.
- Android CI run [47247161447](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47247161447): job `android-tests` completed `success`.
- Source Guard run [47247161453](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47247161453): job `source-policy` completed `success`.
- Active primary sources are XSKT.com.vn, Minh Chính and Xổ Số Minh Ngọc (`xosominhngoc.net.vn`). XoSo.xyz is historical-only. The older Source Readiness paragraphs naming XoSo.xyz as current are superseded by its final correction section.
- `PrimarySourceAdapter` remains an interface only; no concrete production adapters/live ingestion were found. Source ingestion is **NOT IMPLEMENTED / NOT VERIFIED**. Training admission is not established by CI green or public page matches alone.
- No algorithm, AI weights, production pipeline or training inputs were changed in this review.

## XII. NEXT ENGINEERING GATE
1. Obtain direct raw HTTP/API payloads for each of the five products from the active sources, with response status/headers/final URL/retrieval timestamp and SHA-256.
2. Validate one source adapter at a time with immutable fixtures and parser tests before wiring it into `AppContainer`.
3. Preserve exact draw identity and Lotto 13:00/21:00 separation; retain 2-of-3 quorum and training admission gates.
4. Do not create a branch or change AI/pipeline behavior for this source investigation.

## XIII. VERIFIED CONTINUATION — HISTORICAL CAPTURE AND SLOT AUDIT (04/12/2026)

- Canonical repository remains `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`, branch `main`; branch inventory contains only `main`.
- Current HEAD at this handoff update: `7b419925f666032fa436000d2acc9f6801efdd68`.
- Current tracked tree: 51 files; 17 Kotlin production files and 9 Kotlin test/instrumentation files by path-based count.
- Source Guard run `47263621177` on commit `7b419925f666032fa436000d2acc9f6801efdd68`: SUCCESS.
- Historical capture was expanded to 7 dates (27/11–03/12/2026), 35 requested raw responses (21 dated pages + 14 dedicated sessions), with HTTPS/domain/redirect/2 MiB response limits and SHA-256 manifest. The 35/35 capture completed in run `47262802893`; its first integrated contract attempt failed on a real identity issue and was not marked PASS.
- Offline contract covers seven dates, checks every captured body's byte count and SHA-256, binds product/date/slot/draw ID/result for the three provider pages, and preserves source-specific display IDs. Integrated GitHub run `47263595796` FAILED because the test incorrectly asserted that XSKT 28/11 had no Lotto blocks. The retained artifact disproves that assumption; the contract was corrected in commit `061c7fd5facb61cfc76449beae22737b03ea4f86`, and a fresh run is required.
- Observed data dispositions:
  1. 28/11 XSKT: the latest retained raw artifact contains daily and dedicated 13h/21h records (#01035/#01036) matching expected results. This supersedes the earlier missing-evidence assumption; treat as newly observed raw evidence pending independent reconciliation, not an automatic canonical-history write.
  2. 29/11 XSKT: responses drift across captures. One earlier artifact exposed #01037/#01038; the latest artifact returned no Lotto blocks on the daily or dedicated pages. Keep `MISSING / RESPONSE_DRIFT_QUARANTINED`; preserve both raw artifacts and do not auto-fill canonical history.
  3. 01/12 XSKT: an earlier artifact repeated 29/11 IDs, but the latest artifact returned expected #01041/#01042 on daily and dedicated URLs. Treat the earlier response as transient cache/response-drift evidence; latest observation still requires normal 2-of-3 reconciliation.
  4. 27/11 and 30/11–03/12 XSKT daily Lotto blocks match the expected identities/results in the captured sample. 28/11 and 29/11 remain as above.
- Audit changes are limited to capture route, offline audit tests, Source Guard coverage, and audit documentation. No production parser, canonical history, Feature Store, AI Training, algorithm, AI weights or production pipeline were changed.
- Raw capture artifact `15806728413` from run `47262802893` was retained for audit; it contains 35 response bodies and `manifest.json`. It is research evidence only.
- Latest integrated historical capture workflow run `47263595796` on commit `f3df15446737444bdf54a3c643ee0400b9717258` is pending behind the prior capture run; do not report it PASS until completed. Android CI was not triggered because no Android production source changed.
- Repository visibility is currently reported by GitHub API as `public`, conflicting with the Private requirement in this handoff. No supported repository-visibility write action was available in this session; owner must set repository visibility to Private in GitHub settings.
- Next gate: obtain final result of run `47263595796`; inspect its logs/artifact and reconcile any new provider DOM drift. Keep 29/11 quarantined, keep 01/12 stale mismatch quarantined, and do not enable parser/production ingestion or AI Training.

---

## SOURCE QUORUM IMPLEMENTATION UPDATE — 04/12/2026

The fixed active provider list remains three sources: XSKT.com.vn, Minh Chính and Xổ Số Minh Ngọc. The quorum threshold is **two matching sources**, not three successful responses.

- Any two unique active-source adapters may run Discovery and Manual Refresh.
- Two matching source observations for the same product, draw ID, date and slot produce `TRUE`.
- A missing/unconfigured third adapter is audited as `UNAVAILABLE: adapter not configured`. It is never treated as `NOT_PUBLISHED`.
- A missing third adapter does not block a valid 2-source quorum, and it cannot authorize fallback to an older draw.
- Manual Refresh still re-fetches both quorum sources and rechecks the immutable raw evidence, schema, provenance, SHA-256 and chronology before canonical history write.
- Implementation commit: `b28eba28d3fbaff55149e2397715db4c1ca8973a`.
- CI: Clean Source Guard PASS; Android CI pending final result at the time of this handoff update.
- No prediction algorithm, model weights, historical data or training behavior was changed; training remains disabled.


## LOCKED SOURCE QUORUM — 04/12/2026

The 2-of-3 threshold is now a non-negotiable project invariant: `MINIMUM_PRIMARY_QUORUM = 2`. The unit test asserts the exact value, and the CI Source Guard fails if the constant changes or if Verification / Training Admission stop using it. Do not change this threshold, expose it as a setting, or introduce a secondary override. Two matching independent providers are sufficient for `TRUE`; the third provider is optional and audit-only.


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


## PHYSICAL DEVICE EVIDENCE RECEIVED — 2026-12-05

Owner explicitly confirmed that the APK is installed on a physical phone and supplied photographs of the running LOTOSI app. This supersedes the previous blanket `NOT RUN` wording: G1 is now **PARTIALLY EXECUTED**.

Observed on-device screens:

| Product / slot | Date displayed | State displayed | Provider state visible |
|---|---|---|---|
| Power 6/55 / EVENING | 2026-12-05 | PENDING | All three INVALID |
| Max 3D Pro / EVENING | 2026-12-03 | QUORUM 2/3 candidate | XSKT INVALID; Minh Chính and Minh Ngọc CAPTURED |
| Mega 6/45 / EVENING | 2026-12-04 | QUORUM 2/3 candidate | XSKT INVALID; Minh Chính and Minh Ngọc CAPTURED |
| Max 3D / EVENING | 2026-12-04 | QUORUM 2/3 candidate | XSKT INVALID; Minh Chính and Minh Ngọc CAPTURED |
| Lotto 5/35 / DAY_13 | 2026-12-05 | PENDING | All three INVALID |
| Lotto 5/35 / NIGHT_21 | 2026-12-05 | PENDING | All three INVALID |

The app's `QUORUM 2/3 — ready for explicit Manual Refresh validation` text is not a completed Manual Refresh or a canonical-history write. The supplied photographs do not identify handset make/model, Android API level, app build version or installed APK hash. Consequently, the photographed build cannot yet be mapped to the currently CI-tested APK.

Do not mark Manual Refresh, handset SQLite persistence, evidence read-back, or negative-path tests as passed until their own on-device evidence is supplied. The latest CI-tested artifact is separately identified above.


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
