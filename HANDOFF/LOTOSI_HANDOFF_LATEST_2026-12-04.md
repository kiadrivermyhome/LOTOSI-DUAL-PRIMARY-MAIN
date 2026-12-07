# LOTOSI — HANDOFF MỚI NHẤT
**Ngày cập nhật:** 05/12/2026 (Asia/Ho_Chi_Minh)  
**Repository chuẩn:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Nhánh duy nhất:** `main`  
**HEAD mã nguồn đã kiểm định:** `c9e9924e8e215e78d5cfba05d2402b021d86efa5`

> **Thứ tự ưu tiên trạng thái:** tài liệu này có các snapshot lịch sử. Addendum CURRENT VERIFIED STATE — 2026-12-05 / commit c9e9924 ở cuối file là trạng thái mới nhất và supersede mọi số liệu CI/HEAD cũ hơn.


## 1. NGUYÊN TẮC KHÔNG ĐƯỢC THAY ĐỔI
1. Một repository, một cây mã nguồn chuẩn, một nhánh `main`. Không tự tạo nhánh, baseline hoặc ZIP mã nguồn song song.
2. Dự án độc lập mang tên **LOTOSI — XỔ SỐ KIỂU MỸ**. Không đưa Vietlott vào bất kỳ mã vận hành, dữ liệu, test, fixture, workflow, UI hoặc AI pipeline nào.
3. Năm sản phẩm: Power 6/55, Max 3D Pro, Mega 6/45, Max 3D, Lotto 5/35. Lotto 5/35 có hai slot riêng 13:00 và 21:00.
4. Ba nguồn chính hiện hành: XSKT.com.vn, Minh Chính, Xổ Số Minh Ngọc (`xosominhngoc.net.vn`). XoSo.xyz chỉ là định danh/evidence lịch sử cách ly, không được tham gia quorum.
5. Khóa cứng `MINIMUM_PRIMARY_QUORUM = 2`: hai nguồn độc lập khớp đúng product + draw identity + date/slot + normalized payload là `TRUE`; nguồn thứ ba optional. Bất đồng phải lưu audit. `TRUE` không thay thế các kiểm tra Training Admission.
6. Android API 30+ (Android 11+).
7. Không tự ý thay thuật toán dự báo, AI weights, training inputs, lịch sử hoặc production pipeline. AI Training/Promotion vẫn DISABLED cho đến khi được phê duyệt riêng.
8. Không báo PASS nếu không có log CI đúng commit.

## 2. TRẠNG THÁI GITHUB ĐÃ KIỂM TRA
- Repository Private; default branch `main`.
- HEAD trước khi ghi handoff: `3cde0cb6601b566e47c905152d12e344a443289e`.
- Tree snapshot: 134 entries, 102 blob files; 39 Kotlin production, 25 Kotlin unit-test, 2 Kotlin instrumentation-test; 5 workflow files.
- Clean Source Guard run [47342079670](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47342079670): SUCCESS trên HEAD `3cde0cb...`.
- Android CI run [47341879236](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47341879236): SUCCESS trên commit `358fc3c...`; Kotlin compile, unit tests, Debug APK và SQLite instrumentation Android API 35 đều PASS. Commit sau đó chỉ thay source-policy workflow/script, không đổi app/Kotlin source.
- Branch protection hiện `false`. Mã nguồn + unit test + CI guard khóa quorum, nhưng bảo vệ ở tầng GitHub Ruleset/Branch Protection CHƯA BẬT. Cần chủ repo bật required checks, cấm force-push và xóa main trong Settings.

## 3. KIẾN TRÚC THỰC TẾ
Đã có: product catalog, source adapters/discovery, parser contracts, 2/3 verification, Training Admission, immutable evidence, SQLite canonical history, dataset snapshots/fingerprint, checkpoint/receipt storage, P9 read-only audit, dashboard cơ bản và LOTOSI Global Supervisor/3 Game Manager descriptors.
Chưa hoàn tất: UI quản trị đầy đủ; predictor 6 số và 3D production; neural architecture/model runtime/trainer production. Trainer hiện disabled stub; checkpoint payload opaque bytes. Không tuyên bố AI đã huấn luyện hoặc đang tự dự báo.
**Lưu ý về ingestion:** CI xác nhận compile/test và captured DOM contracts; không đồng nghĩa mọi provider đã được xác minh live end-to-end. Minh Ngọc raw response/parser contract còn phải qua capture trực tiếp, fixture bất biến và kiểm thử.

## 4. THUẬT TOÁN VÀ KIỂM ĐỊNH
Archive lịch sử có candidate logistic scorer, long-frequency, recent-20, adaptive blend, special-number path, random baseline, exact hypergeometric baseline; 3D occurrence rank, special-prize blend, positional feedback, Online Learner V3.2; P7 Neural Shadow và ABC descriptors. Đây không phải engine đang chạy trên `main`. Archive có dấu vết nguồn bị loại trừ; tuyệt đối không merge/extract nguyên gói. Chỉ phục hồi module thuần, cách ly nguồn, sau dependency/security/schema review.
Các kiểm định cần triển khai riêng: exact hypergeometric/joint bonus distribution; Welford variance + Bessel correction; Student-t; bootstrap MBB/Stationary tối thiểu 10.000; Chi-square calibrated; Runs/Ljung–Box; Holm/Bonferroni/BH; Diebold–Mariano với Newey–West HAC. Không dùng các kiểm định này để tự đổi predictor/weights.

## 5. BACKLOG VÀ THỨ TỰ TIẾP TỤC
**G0 — Governance & docs**
- [ ] Bật Branch Protection/Ruleset trên main; yêu cầu Android CI + Clean Source Guard; cấm force-push/xóa nhánh.
- [ ] Đánh dấu handoff 03/12 ghi XoSo.xyz và repository chưa có Android source là tài liệu lịch sử/superseded.
- [ ] Source Guard cần có kiểm tra nội dung binary fixture/fixture extracted và các đường dẫn data admission, không chỉ file text.
**G1 — Live ingestion / canonical history**
- [ ] Thu raw HTTP responses từ ba provider cho đủ 5 sản phẩm và 6 draw slots; lưu status, headers, final URL, retrieval time, parser version, SHA-256.
- [ ] Kiểm parser contract, exact draw identity, stale/missing/conflict, Lotto 13:00/21:00, 3D leading zeros.
- [ ] Manual Refresh phải ghi đúng một canonical record sau 2/3 + admission; discovery không tự ghi history.
- [ ] Kiểm thử live trên Android 11+; không lấy search snippets/rendered text thay raw response.
**G2 — Restore 6-number candidates in SHADOW**: parity tests, deterministic output, no-future-leakage, exact/random baselines.
**G3 — Restore 3D candidates in SHADOW**: giữ token 3 ký tự dạng String; Max 3D và Max 3D Pro tách model/state.
**G4 — D5 Feature Store / Prospective / Backtest-OOS**: D5-01 migration boundary; D5-02 canonical repository; D5-03 semantic validators; D5-04 shared verified-receipt gate; D5-05 source-history fingerprint.
**G5 — Statistical validation suite**.
**G6 — P7 Neural Shadow, model registry/runtime, UI quản trị**.
**G7 — Production Training/Promotion** chỉ sau tất cả gates PASS và có phê duyệt riêng.

## 6. VIỆC ĐANG LÀM / ĐIỂM TIẾP NỐI
- Hoàn tất ghi báo cáo audit và handoff vào GitHub `main`.
- Tiếp tục G0: chuẩn hóa tài liệu hiện hành và kiểm tra khả năng bật protection. Connector hiện chỉ cung cấp đọc branch-protection/ruleset; nếu không có quyền ghi admin, chủ repo phải thao tác trong GitHub Settings.
- Sau đó bắt đầu G1 theo raw capture evidence, không viết parser dựa trên phỏng đoán.
- Không tạo nhánh mới. Mọi commit ghi trực tiếp lên main theo quy trình hiện tại.

## 7. BẰNG CHỨNG / LIÊN KẾT
- [Repository](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN)
- [SOURCE_POLICY.md](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/blob/main/SOURCE_POLICY.md)
- [Latest Source Guard](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47342079670)
- [Latest successful Android CI for unchanged app source](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47341879236)
- [Full project audit](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/blob/main/docs/source-audit/LOTOSI_FULL_PROJECT_AUDIT_2026-12-04.md)

## 8. CHECKLIST CHO CHAT MỚI
- [ ] Đọc toàn bộ mục 1 trước khi làm việc.
- [ ] Fetch HEAD mới nhất của `main` và Actions mới nhất.
- [ ] Xác nhận 3 nguồn, 2/3, 5 sản phẩm, 6 slots, Android 11+.
- [ ] Không khôi phục nguồn bị loại trừ; không thay đổi thuật toán/weights.
- [ ] Tiếp tục đúng backlog, không lặp tác vụ PASS.
- [ ] Ghi commit SHA, file count, CI run và trạng thái PASS/NOT RUN/BLOCKED.

**Lệnh tiếp nối:** Tiếp tục LOTOSI từ HEAD mới nhất của repository chuẩn trên `main`; hoàn thiện G0 rồi G1, giữ nguyên mọi nguyên tắc bất biến nêu trên.


## TÀI LIỆU LỊCH SỬ ĐÃ ĐÁNH DẤU
- Handoff cũ `HANDOFF/LOTOSI_CHAT_HANDOFF_2026-12-03_TRI_SOURCE.md` đã được gắn nhãn SUPERSEDED; không còn là chỉ dẫn trạng thái hiện hành do ghi XoSo.xyz và số liệu CI cũ.
- Handoff hiện hành: `HANDOFF/LOTOSI_HANDOFF_LATEST_2026-12-04.md`; chính sách nguồn hiện hành: `SOURCE_POLICY.md`.
- Commit đánh dấu tài liệu cũ: `98ff1de40d6c1d16453898accdc3562ed49faec3`.


---

# LATEST STATUS ADDENDUM — 04/12/2026

## Canonical main
- HEAD: `56ce2bb5d863705e7b7945ecae725d05cfc7ca2a`.
- Repository: **PRIVATE**; default branch `main`; chỉ có nhánh `main`.
- Tree inventory: 137 entries; 39 production Kotlin files; 26 unit-test Kotlin files; 2 instrumentation-test Kotlin files.
- Branch protection: **BLOCKED / NOT ENABLED** (`main.protected=false`). Chủ repo phải bật Ruleset/Branch Protection trong GitHub Settings, require Android CI + Clean Source Guard, cấm force-push và xóa nhánh.

## G1 raw capture — evidence only
- Raw Capture #47349372203: **SUCCESS**, 7/7 HTTP 200, artifact #15848292444, ZIP SHA-256 `494ccad20fc2f7bef0cd269039eda3a734d34a43b6b68906a766174eeeb502b4`.
- Historical Capture #47350201649: **SUCCESS**, 47/47 HTTP 200, artifact #15849747385, ZIP SHA-256 `37ea553e580576cc6ad7e47aa08078d6c2244aed9c22dbe8a78c0922c44b2079`.
- Both raw capture manifests include requested/final URL, HTTP status, response headers from a non-sensitive allowlist, retrieval time (epoch + UTC), body byte count and SHA-256. Cookie/auth headers are excluded. Research capture explicitly sets parser version null and parser status NOT APPLIED.
- Historical validation: **244/244 Lotto slot contract checks PASS** and **12/12 scheduled product draw identities PASS exact 2-of-3**.
- XSKT 28/11 returned HTTP 200 without Lotto result blocks in current daily/direct raw bodies. Both 13:00 and 21:00 remain missing XSKT evidence; Minh Chính + Minh Ngọc still supply an independent matching pair. No result is inferred or borrowed from another source.
- Raw Capture Audit #47350201580: **SUCCESS** on pinned reference capture; 15 observations, six exact-draw identities TRUE, zero candidate; source disagreement/integrity mutation tests PASS. Research-only, no history write or Training Admission.

## Production metadata provenance
- Evidence chain commits:
  - `375c1d2c75ba2fd19d1d1ded86edbfd8c48ad0ea`: persist response metadata in immutable evidence v2 while reading v1.
  - `3cf7b861150148f8c2c4c14da804388ddd50f90f`: parser signature fix; Android CI and Source Guard both SUCCESS (#47347431711, #47347431806).
  - `56ce2bb5d863705e7b7945ecae725d05cfc7ca2a`: fix fetch path so Manual Refresh carries HTTP provenance as well as discovery; add adapter + Manual Refresh persistence tests.
- Source Guard #47351051943: **SUCCESS** on current HEAD.
- Android CI #47351051864: compile **PASS**, unit tests **PASS**, Debug APK **PASS**, API 30+ **PASS**; API 35 SQLite instrumentation was **IN PROGRESS** when this addendum was prepared. Verify the final run before accepting.
- No database schema migration, no prediction algorithm/weight/training input change, no canonical history write, no AI Training/Promotion.

## Next gate
Continue G1 live tests on Android 11+ for all five products and six draw slots. Verify stale/missing/conflict handling, discovery frontier, manual refresh 2/3 + Admission, and exactly one canonical write. Do not treat research raw-capture artifacts as canonical history or training evidence.

Task details and CI run references are recorded in `HANDOFF/LOTOSI_TASK_LOG_2026-12-04.md`.


---

# LATEST G1 ADDENDUM — 04/12/2026

## Current code and CI
- Latest production code commit: `e4715c9a1f2f4e81f49df2ce10d834a82de2238c`.
- Android CI [#47354610906](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47354610906): Android API 30+ verification, Kotlin compile, unit tests and Debug APK **PASS**; Android API 35 instrumentation must be checked for its final conclusion.
- Clean Source Guard [#47354611086](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47354611086): **SUCCESS** on code commit.
- Latest audit-document commit: `d1b8ee9449c7e1fa16238428ac9f206a6cc91c58`; document guard [#47354783825](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47354783825): **SUCCESS**.

## Live capture and identity audit
- Current-date raw capture now resolves XSKT date using `Asia/Ho_Chi_Minh`, includes separate XSKT Lotto 13h/21h routes and uses a bounded transient GET retry.
- Raw capture [#47354036547](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47354036547): **SUCCESS 9/9**, artifact #15851302325; ZIP CRC PASS; SHA-256 `586a4edf3f7cb4cf6916f7db3bfba545c1b9c0cd9dcad4b2819313b03c28f31b`; all body sizes and SHA-256 values match the manifest.
- Audit report: [LOTOSI_LIVE_CAPTURE_AUDIT_2026-12-04.md](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/blob/main/docs/source-audit/LOTOSI_LIVE_CAPTURE_AUDIT_2026-12-04.md).
- 04/12 exact-draw identities: Lotto #01047 DAY_13 TRUE 2/3; Lotto #01048 NIGHT_21 TRUE 3/3; Mega #01597 TRUE 2/3 (Minh Chính + Minh Ngọc); Max 3D #01167 TRUE 3/3. XSKT's Mega #01598 with the same numeric payload is a separate identity and remains PENDING; never merge different draw IDs.
- No canonical history write, no Training Receipt, no AI Training/Promotion. These are research raw-capture findings.
- Prior raw capture failure #47353591806 was 8/9 due to a Minh Ngọc Lotto timeout. Bounded retry was added; the next run #47354036547 succeeded 9/9.

## Transport freshness hardening
- Commit `e4715c9...` adds `Cache-Control: no-cache` and `Pragma: no-cache` to every approved-provider GET hop, while keeping `useCaches=false`.
- Test asserts both request headers. Android CI #47354610906 verifies the change; final API 35 instrumentation conclusion remains to be checked.
- No database schema, parser contract, quorum, algorithm, weight or training data changes.

## Fixed project governance state
- Repository Private; canonical branch `main` only.
- Branch protection remains NOT ENABLED (`main.protected=false`); owner/admin must configure required Android CI + Clean Source Guard checks, disable force-push and branch deletion.
- No excluded historical source is reactivated.


---

# VERIFIED STATUS UPDATE — 04/12/2026 21:xx (Asia/Ho_Chi_Minh)

## Canonical repository
- Canonical repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN` (Private).
- Exactly one branch: `main`; HEAD before this documentation update: `464c81a6a553bc458326d808552705a7d272061c`.
- Branch protection remains **NOT ENABLED** (`main.protected=false`). Repository owner/admin must enable required Android CI + Clean Source Guard checks and prohibit force-push/deletion.

## Final Android CI verification
- Production commit: `e4715c9a1f2f4e81f49df2ce10d834a82de2238c`.
- Android CI [#47354610906](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47354610906): **SUCCESS**; all workflow stages completed, including API 35 SQLite instrumentation and artifact upload.
- Test evidence from downloaded JUnit XML:
  - Unit: **168/168 PASS**, failures/errors/skips = 0.
  - Android API 35 instrumentation: **11/11 PASS**, failures/errors/skips = 0.
- Artifact [LOTOSI-Android-CI-Results](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47354610906): ID `15851257236`; 2,522,502 bytes; SHA-256 `8fc2f3b6ae722eb96c48b63b109726f880825b6ab4cedd9d86e623afdf750995`. Downloaded ZIP CRC PASS, 94 members, digest independently matches GitHub.
- Clean Source Guard [#47354611086](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47354611086): SUCCESS on production commit.
- Clean Source Guard [#47355612451](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47355612451): SUCCESS on documentation HEAD `464c81a...`.

## G1 status — remaining work
- Transport revalidation hardening is tested: every approved-provider GET hop sends `Cache-Control: no-cache` and `Pragma: no-cache`, with client cache disabled.
- The 04/12/2026 raw research audit remains evidence-only: four exact identities TRUE and one XSKT-only Mega identity PENDING. Mega #01597 (Minh Chính + Minh Ngọc) and XSKT #01598 have same payload/date but different Draw IDs; **never merge these identities** until provider sequence discrepancy is independently resolved.
- **NOT RUN:** manual on-device Android 11+ end-to-end Manual Refresh for all five products/six slots; stale/missing/conflict cases; final 2/3 + Training Admission; exact one canonical row after successful admission.
- No research capture has been written to canonical history. No Training Receipt, AI Training or Production Promotion was run.
- Do not change algorithm, weights, schema, draw schedules or canonical data for this investigation.

## Next execution order
1. Resolve the Mega #01597/#01598 Draw-ID sequence using a later provider capture/history, with exact identity matching only.
2. Complete instrumented/on-device Manual Refresh acceptance cases on Android 11+; preserve provenance and reject stale/conflicting identities.
3. Only then evaluate whether G1 can be closed. Do not claim G1 complete from CI-only success.

Detailed execution evidence: `HANDOFF/LOTOSI_TASK_LOG_2026-12-04.md`.


---

# CORRECTED SOURCE IDENTITY STATUS — 04/12/2026

## Mega 6/45 draw-ID correction
The earlier handoff addendum described an XSKT-only Mega #01598 as pending. **That conclusion was incorrect and is superseded here.** A second byte-level review of the 9/9 verified raw capture found that all three approved sources report the 04/12/2026 Mega draw as #01597, with result 13 23 30 32 33 40:
- XSKT aggregate: #01597.
- Minh Chính: #1597.
- Minh Ngọc: #01597.
- String 01598 occurs zero times across all nine captured raw response bodies.
- All nine body lengths and SHA-256 values match the capture manifest; ZIP CRC PASS.

**Final research identity: Mega 6/45 #01597 = TRUE 3/3. No separate #01598 candidate is evidenced.** The report was corrected in docs/source-audit/LOTOSI_LIVE_CAPTURE_AUDIT_2026-12-04.md; see its Correction Record. This is a documentation/reconciliation correction only; no canonical history or training data was changed.

## Current project gates
- Android CI #47354610906: **SUCCESS** — 168/168 unit tests and 11/11 Android API 35 instrumentation tests; zero failures/errors/skips.
- Clean Source Guard #47354611086: **SUCCESS** on production code commit.
- Latest documentation Source Guard #47357010768: **SUCCESS** on pre-correction handoff commit; correction commits will trigger a fresh guard.
- G1 still open: manual on-device Android 11+ Manual Refresh acceptance across five products/six slots, including stale/missing/conflict, 2/3 plus Training Admission, and exactly one canonical row.
- No canonical write from the raw research capture; no Training Receipt, AI Training or Production Promotion.
- Branch protection remains disabled; owner/admin action is still required.
- Next: do not spend effort investigating #01597/#01598; that apparent mismatch is resolved. Continue the on-device Manual Refresh acceptance gate only after inspecting the exact production flow and test hooks.


---

# G1 MANUAL REFRESH INTEGRATION TEST UPDATE — 04/12/2026

## Verified CI
- Test code commit: `3e2a159467d6cec68e34266c52a85fda2671c385` (one added instrumentation test file only).
- Android CI [#47358281970](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47358281970): **SUCCESS**; Android API 30+, Kotlin compile, 168 unit tests, Debug APK, API 35 SQLite instrumentation and report upload all PASS.
- JUnit report: 168/168 Unit PASS; 14/14 API 35 instrumentation PASS; zero failures/errors/skips. The three new `ManualRefreshSqliteIntegrationTest` cases all passed.
- Artifact ID `15852154547`, size 2,481,622 bytes, SHA-256 `9ddf6e6f5c6f09261c1b1add29cfbcff944b0f685d9f9f830763495dcfa0cf98`; downloaded archive CRC PASS, 98 members, digest match.
- Clean Source Guard [#47358282101](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47358282101): SUCCESS.

## What the new instrumentation proves
- Six deterministic exact draw identities across five product IDs, including separate LOTTO_5_35 DAY_13 and NIGHT_21 identities, passed the actual Coordinator -> immutable evidence -> Training Admission -> SQLite write path.
- Third provider unavailable with two matching distinct sources: admitted.
- Three providers disagree: conflict audit persists and canonical history remains empty.
- Evidence retrieved before the draw timestamp: admission rejects; canonical history remains empty.

## Explicit remaining gates
- **NOT RUN:** physical-device Android 11+ Manual Refresh against the live three providers. The emulator uses deterministic fake adapters; it does not certify current live pages, network behavior or all app navigation paths.
- **Not yet defined:** maximum provider HTTP Age/cache freshness threshold. The app sends Cache-Control/Pragma no-cache and preserves the provider Age header. SOURCE_POLICY.md does not define a maximum-age threshold. The new chronology test is not an HTTP Age test; do not state that stale CDN responses are fully blocked or invent a threshold.
- Branch protection on main remains disabled; owner/admin action needed.
- AI Training/Promotion remains disabled. No canonical history write from research captures and no Training Receipt has been created.

Detailed test evidence and boundaries: `HANDOFF/LOTOSI_TASK_LOG_2026-12-04.md`, Task 016.

---

# G0 SOURCE-GUARD HARDENING UPDATE — 04/12/2026

- Baseline before this documentation update: `c443ff027c38a816591cf040b46b4759505acb83`.
- Latest implementation commit: `c443ff027c38a816591cf040b46b4759505acb83`.
- Added binary-safe operational source scanner: `tools/source-audit/scan_operational_sources.py`.
- Clean Source Guard now uses the scanner and verifies critical admission-path files; Android CI scans the SHA-256-verified extracted provider DOM binary fixture before compile/tests.
- Clean Source Guard #47363334728: **SUCCESS**; 85 tracked operational files scanned, 0 binary files in the checked-out repository; locked 2/3 quorum and reference-package workflow checks PASS.
- Android CI #47363334577 on `c443ff0...`: extracted-fixture scan PASS; Android 11+/API 30 gate PASS; Kotlin compile PASS; unit tests PASS; Debug APK PASS; KVM setup PASS. API 35 SQLite instrumentation was still IN_PROGRESS when this handoff update was recorded; do not mark the full run PASS until its final conclusion is SUCCESS.
- Inventory: 140 tree entries, 108 blobs, 39 production Kotlin, 26 unit-test Kotlin, 3 instrumentation-test Kotlin; only branch is `main`.
- Scope: 3 files changed (1 Python scanner + 2 workflow files); no Kotlin source/tests, product schema, source roster, quorum, prediction algorithm, weights, training inputs or canonical history changed.
- Remaining: owner/admin must enable branch protection; maximum HTTP Age/cache freshness threshold is not defined; physical-device Android 11+ live-provider Manual Refresh remains NOT RUN. AI Training/Promotion remains disabled.

## Immediate continuation
1. Check the final conclusion and JUnit artifact for Android CI #47363334577 on exact commit `c443ff0...`.
2. If API 35 instrumentation is SUCCESS, record the JUnit totals and artifact digest in the task log. If it fails, fix only the reported failure on `main`, then re-run relevant CI.
3. Continue G1 physical-device Manual Refresh acceptance only with actual Android 11+ device evidence and live-provider raw-response/provenance checks. Do not promote research captures to canonical history or training.
---

# G0 ANDROID CI FINAL ACCEPTANCE — 04/12/2026

- Implementation commit under test: `c443ff027c38a816591cf040b46b4759505acb83`.
- Android CI [#47363334577](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47363334577): **SUCCESS**; all workflow steps, including fixture scanning and Android API 35 SQLite instrumentation, completed successfully.
- Independently parsed JUnit reports: **168/168 unit tests PASS** and **14/14 API 35 instrumentation PASS**; total **182/182 PASS**, with 0 failures/errors/skips.
- Artifact ID `15855953253`; 2,504,741 bytes; SHA-256 `c318f1685542698c87e8476eb1cb041a986a802a09dda5466a8064f1c389a26f`; downloaded ZIP CRC PASS (98 members), digest matches GitHub.
- Debug APK from the same artifact: 6,536,604 bytes; SHA-256 `7d81ef21e9d97d3fed4c1115b22524ea29a477046cbe5ee46f829d0856bad6b6`.
- Clean Source Guard #47363334728: SUCCESS on implementation commit; documentation guard #47364123894: SUCCESS on the then-current handoff commit `321ec0d...`.
- This does not close G1 live-device validation: physical Android 11+ Manual Refresh against current live providers remains NOT RUN. A fixture/emulator PASS is not live-source acceptance.
- HTTP `Age` response metadata is retained and tested, but the maximum-age threshold is still undefined. Do not invent a cutoff; define policy before implementing age-based rejection.
- Branch protection is still disabled / owner-admin action required. AI Training/Promotion remains disabled.

## Immediate G1 continuation
1. Use the verified Debug APK for a physical Android 11+ acceptance run, without writing research captures as canonical history.
2. Test all five product cards and six draw slots; record each provider outcome, exact identity, 2/3 result, refresh status, and canonical row count.
3. Test no matching pair, one source unavailable, third-source dissent, stale/uncertain HTTP Age, duplicate refresh, and existing-history conflict; confirm failed cases create audit only and never overwrite history.
4. Hold age-based admission decisions until the maximum HTTP Age policy is approved. Keep AI Training/Promotion disabled.
---

# G1 DASHBOARD INSTRUMENTATION ACCEPTANCE — 04/12/2026

- Test commit: `4d2c5cecff412407f9fd000f6477f38ee5564b3f`.
- Added `DashboardLaunchInstrumentationTest.kt`; one file, no production source change.
- The test passed on Android Emulator API 35: dashboard displays five products and six independent draw sessions (four EVENING, one DAY_13, one NIGHT_21), six discovery controls, and no update-history control before quorum discovery.
- Clean Source Guard #47365499605: **SUCCESS**. Android CI #47365499659: **SUCCESS**.
- JUnit totals: 168/168 Unit PASS + 15/15 API 35 instrumentation PASS = **183/183 PASS**, zero failure/error/skipped.
- Artifact ID `15856832092`, size 2,521,914 bytes, SHA-256 `b50be925280351c11213bf7f0949acaf7008454089fcc0cca65b18e057ef1e08`; ZIP CRC PASS, 101 members, digest matches GitHub.
- Debug APK from this run: `LOTOSI-debug-4d2c5ce.apk`, 6,536,604 bytes, SHA-256 `55bfe7338640f4387a72004cd425fcbe1632194351ff725eb1ceb1eda5955ce7`.
- This closes emulator dashboard visibility only. Physical Android 11+ Manual Refresh against live sources remains **NOT RUN**; deterministic fixture/emulator testing is not live-source/device proof.
- Current Private repository branch-rule screen states rules will not be enforced until moved to a GitHub Team or Enterprise organization account. Do not claim branch protection is active. Keep `main` the only branch and do not change repository visibility to Public just to obtain protection.
- HTTP Age metadata is retained; maximum permissible Age/freshness remains undefined and must not be guessed. AI Training/Promotion remains disabled.

## Immediate continuation
1. Run the verified APK on a physical Android 11+ device and capture evidence for dashboard display and six discovery rows.
2. Perform G1 live Manual Refresh only for a date/slot with current provider publication. Record raw response metadata and Age; require exact identity agreement from two distinct active sources before canonical write.
3. Verify negative cases: no pair, provider unavailable, third-provider dissent, identity/slot conflict, duplicate refresh, existing-history conflict, and rejected chronology; verify audit-only/no-write outcomes.
4. Do not create Training Receipt, start AI training or promote a model until the live/device data path and freshness policy are approved.
---

# G1 HTTP AGE STORAGE GUARD — FINAL ANDROID CI ACCEPTANCE — 04/12/2026

- Tested code HEAD: `83803533d874e95f975dc52afeff66b52e8b6caf`.
- Android CI [#47372116245](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47372116245): **SUCCESS**, all 25 workflow steps, including API 35 SQLite instrumentation and artifact upload.
- Clean Source Guard [#47372116281](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47372116281): **SUCCESS**.
- JUnit reports: **176/176 Unit PASS** + **15/15 API 35 instrumentation PASS** = **191/191 PASS**; zero failures/errors/skips.
- Targeted suites: HTTP Age validator 5/5; Manual Refresh coordinator 11/11; immutable evidence repository 9/9. Malformed Age is rejected at transport, coordinator/quorum and immutable storage boundaries. Missing Age is distinct from Age 0; valid decimal metadata is preserved as text. No maximum-age cutoff is asserted.
- Artifact ID `15858384814`; 2,490,316 bytes; SHA-256 `9078cdafd2e3d99ae95c59b783028348973595f9caca72398069c925686df53d`. Downloaded ZIP CRC PASS, 103 entries; digest matches GitHub.
- Debug APK: `LOTOSI-debug-8380353.apk`; 6,541,304 bytes; SHA-256 `551f660a8c4e0d91d6fcab2dfd25f27204fb7c5acfc4053ed8f37d5aaa97f90a`.
- Source tree inventory: 144 entries, 111 blobs, 40 production Kotlin, 27 unit-test Kotlin, 4 instrumentation Kotlin. One branch only: `main`.
- Live Android 11+ provider Manual Refresh is still **NOT RUN**; fixture/emulator pass does not establish real phone/live-provider acceptance.
- Maximum HTTP Age policy remains undefined; no policy threshold is inferred. Branch protection remains ineffective per GitHub Private repository warning (Team/Enterprise organization eligibility required).
- No canonical research data/history write, training receipt, AI Training/Promotion, algorithm/weights, schedule, source roster or quorum change.

## G1 next actions
1. Install and run this APK on a physical Android 11+ device. Capture dashboard screen and six discovery rows.
2. Run Manual Refresh for only a published product/date/slot; capture each provider outcome, exact draw identity, HTTP metadata including Age, raw SHA-256 and result.
3. Verify only two distinct matching approved sources can yield quorum TRUE; no-pair, identity mismatch, malformed Age, chronology failure, duplicate write or history conflict must not mutate canonical history.
4. Keep AI Training/Promotion disabled until physical-device/live-source acceptance and approved Age freshness policy are complete.
---

# G1 POLICY AND PHYSICAL DEVICE ACCEPTANCE CHECKLIST — 04/12/2026

- `SOURCE_POLICY.md` now records the approved HTTP `Age` validation semantics. Missing Age is not zero; one non-negative ASCII decimal is valid; malformed/duplicate values invalidate the source for quorum and immutable storage. No maximum Age cutoff is defined; do not invent one.
- Added `HANDOFF/G1_PHYSICAL_DEVICE_ACCEPTANCE_2026-12-04.md`. It contains the device/build identity, five products/six slots, live capture metadata, positive and negative 2-of-3 scenarios, before/after canonical history verification and evidence-pack requirements.
- Checklist status is **NOT RUN** and is explicitly a procedure, not test evidence.
- Tested code commit remains `83803533d874e95f975dc52afeffb66b52e8b6caf`; Android CI #47372116245 **SUCCESS**, 176 Unit + 15 API 35 instrumentation = **191/191 PASS**, zero failures/errors/skips.
- Verified APK: `LOTOSI-debug-8380353.apk`, 6,541,304 bytes, SHA-256 `551f660a8c4e0d91d6fcab2dfd25f27204fb7c5acfc4053ed8f37d5aaa97f90a`.
- Remaining G1 gate: actual Android 11+ phone + live approved-provider Manual Refresh. No emulator substitution, no research-to-canonical write, no Training Receipt or AI Promotion.
- GitHub Private repository warning means branch protection is not effectively enforced on current plan. Keep Private and main-only.
---

# G1 DISCOVERY AND BLANK-AGE DEFENSE-IN-DEPTH — 04/12/2026

- Code HEAD under current validation: `88c7807e554aee98d5e02b5f0ffeb6e70e34b842`.
- Added validation to `LatestDrawDiscoveryCoordinator`; malformed-Age captures cannot be counted in discovery quorum. Tests verify one valid source plus malformed source plus not-published remains pending; two valid matching sources still yield quorum TRUE if the third is malformed.
- Fixed HTTP header collection so a present-but-empty/space/tab `Age` is not discarded as if the header were missing. A blank `Age` now reaches the validator and is rejected. Blank non-Age headers are still omitted.
- Clean Source Guard #47376373144: **SUCCESS**.
- Android CI #47376372982: first 18 steps PASS, including Android API 30+, Kotlin compilation, unit tests and APK build; API 35 SQLite instrumentation remains **IN_PROGRESS** as of this update. No final JUnit/artifact acceptance yet.
- The previous fully accepted APK is still the `8380353` artifact and does not include the new code. Do not issue a replacement APK until #47376372982 ends SUCCESS and its artifact/JUnit digest are verified.
- Main-only invariant preserved. No changes to the 2-of-3 threshold, source roster, product schedule, algorithm, AI weights, canonical history or training.
- G1 physical Android 11+ live-provider Manual Refresh remains NOT RUN; maximum HTTP Age threshold remains unapproved/undefined; branch protection is not effective under the current Private repository plan warning.
---

# G1 AUTOMATED ANDROID CI ACCEPTANCE — 04/12/2026

- Tested code commit: `88c7807e554aee98d5e02b5f0ffeb6e70e34b842`.
- Android CI [#47376372982](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47376372982): **SUCCESS**, all 25 steps PASS, including Android API 35 SQLite instrumentation and artifact upload.
- Source Guard #47376373144 for code commit: **SUCCESS**. Source Guard #47377430184 for this handoff update: **SUCCESS**.
- Independent JUnit audit: 179/179 Unit Tests PASS across 27 suites, 15/15 API 35 instrumentation PASS; total 194/194, zero failures/errors/skipped.
- CI artifact ID `15861008944`, ZIP size 2,501,530 bytes, SHA-256 `f587be70ec7c71f435562e0ef28cec1c1b352ec349c3b3dc075093c94b0ea07f`; integrity PASS.
- APK from exact tested commit: `LOTOSI-debug-88c7807.apk`, size 6,541,412 bytes, SHA-256 `47e6eb9769abe7ad743bc62f506481cc5f4e2d3c10e1034b2e7202e74eade555`.
- Regression cases confirmed PASS: malformed `Age` capture excluded from discovery quorum; malformed third source does not veto two valid matching sources; blank/whitespace `Age` rejected by HTTP transport.
- Branch inventory remains one branch: `main`. Kotlin inventory: 40 production, 27 unit test, 4 instrumentation test.
- Scope remained bounded: no changes to algorithm, AI weights, products/schedules, approved source roster, quorum 2/3, canonical history or training state.
- IMPORTANT: the 15 instrumentation tests used Android Emulator API 35. They are not physical-device/live-provider acceptance. G1 physical handset Manual Refresh remains NOT RUN; AI Training and Promotion remain DISABLED. The maximum Age freshness threshold is still undefined and requires an approved owner policy.
---

# G1 END-TO-END STATIC BOUNDARY AUDIT — 04/12/2026

- Production path re-reviewed: `AppContainer`, `MainActivity`, `DashboardViewModel`, `ManualRefreshCoordinator`, HTTP client/adapter, endpoint resolver, parser, stored Training Admission, dataset snapshot checks and transactional SQLite repository.
- Dashboard provides only discovery and a separate Manual Refresh action. The refresh action is available only after one exact `QUORUM_TRUE` candidate and re-fetches source results before evidence admission and canonical write. No training action exists in the current Dashboard/MainActivity path.
- `AppContainer` wires the neural pipeline to a stub executor returning `completed=false` and the explicit disabled reason that no production trainer is wired. AI training/promotion remain **DISABLED**.
- Canonical write is fail-closed: source capture and raw SHA/schema/identity validation, immutable evidence persistence, independent 2-of-3 verification, durable reconciliation audit, stored-evidence admission, then a transactional SQLite insert. Identity key includes product, draw ID, timestamp and slot. Exact replay is idempotent only with matching payload/pool/evidence; conflicting replay is rejected.
- API 35 integration tests passed on the tested code commit and cover canonical history and separate Lotto slots; they do not replace physical live-provider testing.
- Physical acceptance checklist now points to the current CI-verified APK (`88c7807…`, SHA-256 `47e6eb9769abe7ad743bc62f506481cc5f4e2d3c10e1034b2e7202e74eade555`). Checklist status remains **NOT RUN** until device evidence is supplied.
- Latest checklist version before this documentation update passed Source Guard #47378436974. This docs-only update must pass its newly triggered Source Guard.
- Next gate is physical Android 11+ live-provider acceptance: all five products/six sessions, source metadata/raw SHA, exact quorum, manual re-fetch and canonical history before/after, plus negative cases. No algorithm, weights, source roster, schedules, quorum or training inputs changed.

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

# CURRENT VERIFIED STATE — 2026-12-05 · COMMIT c880015 (AUTHORITATIVE)

## Canonical repository / governance
- Repository: kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN, Private.
- Canonical branch: main only. Current HEAD: c880015e488d69bf2ed5926948f3aba5c604587a.
- Branch protection: main.protected=false; do not claim required checks or force-push protection are active.
- Current tracked inventory: 113 files; 71 Kotlin files total = 40 production, 27 unit-test source files, 4 Android instrumentation source files; 5 GitHub workflow files.
- No secondary branch, parallel baseline, or alternate source tree was created.

## Exact CI acceptance
- Android CI run #47446395440: SUCCESS on exact HEAD c880015e488d69bf2ed5926948f3aba5c604587a.
- Clean Source Guard run #47446395452: SUCCESS on the same commit.
- Independent JUnit XML audit of artifact 15901371298:
  - Unit Tests: 191/191 PASS across 27 suites.
  - Android Emulator API 35 instrumentation: 15/15 PASS.
  - Total: 206/206 PASS, failures=0, errors=0, skipped=0.
- Artifact LOTOSI-Android-CI-Results, ID 15901371298: 2,530,673 bytes; 103 ZIP entries; CRC PASS; ZIP SHA-256 d2e9e5789029fd14e3199e89a1f2f6ef74f45f5b359c10f764878e378a197adc.
- Exact Debug APK from that artifact: 6,553,792 bytes; SHA-256 46a96334e554ad4b47b74a77b102536e9fabf2d2ac1cd9e29b4fc94462087d40. It is a Debug APK, not a signed production release.
- Acceptance covers Android API 30+ gate, Kotlin compile, captured-provider fixture extraction and binary-safe scan, unit tests, APK build and SQLite integration on Android Emulator API 35.

## Source-ingestion parser change on this commit
- XSKT exact-date empty result pages are classified NOT_PUBLISHED only when product/date/path/slot match and capture time is before the configured draw-slot start.
- XSKT exact-date empty result pages at/after the configured slot start are UNAVAILABLE, not NOT_PUBLISHED; therefore the coordinator does not silently move to an older draw when publication is uncertain.
- Lotto 5/35 DAY_13 and NIGHT_21 are evaluated separately with their own endpoint and publication windows.
- Minh Ngoc explicit product/date no-result message is treated as NOT_PUBLISHED only when route, title, date and content all match.
- Minh Chinh redirect from the requested date to the immediately preceding date is recognized as NOT_PUBLISHED only after checking both approved-host URLs and the final page date.
- Wrong product route, wrong date, unexpected redirect and malformed response remain invalid/uncertain. NOT_PUBLISHED is not inferred from a generic parse failure.
- No change to provider roster, MINIMUM_PRIMARY_QUORUM=2, product schedule, prediction algorithm, AI weights, historical inputs or production training state.

## G1 physical-phone acceptance — still open
- Previous physical screenshots and owner-provided build label be702c6 refer to an older build. They are not evidence that commit c880015 is installed.
- Android Emulator API 35 PASS does not replace physical Android 11+ testing or real-provider Manual Refresh.
- Still required on a physical Android 11+ phone: install the exact APK above; record device/API and installed APK SHA-256; verify live source details; tap Manual Refresh only for an exact QUORUM_TRUE candidate; record canonical-history count/identity before and after; read back immutable evidence; verify idempotent repeat and negative cases.
- Do not clear existing app data as a test shortcut. Do not promote research captures into canonical history.
- AI Training, Neural Training and Promotion remain DISABLED pending their independent gates and owner approval.
- No numeric maximum HTTP Age threshold is approved; do not invent one.

## Next gate
1. Owner installs the exact c880015 Debug APK on an Android 11+ handset and records its SHA-256/build identity.
2. Run physical-device live discovery and Manual Refresh for one exact QUORUM_TRUE candidate.
3. Export before/after canonical-history identity/count, source provenance and immutable evidence read-back; prove no duplicate, overwrite or unauthorized write.
4. Keep all unresolved product/slot/source outcomes PENDING, UNAVAILABLE or INVALID according to evidence; do not mark them TRUE by inference.

---

# CURRENT VERIFIED STATE — 2026-12-05 · COMMIT c9e9924 (AUTHORITATIVE)

## Canonical source and governance
- Repository: kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN (Private).
- Current application-source HEAD: c9e9924e8e215e78d5cfba05d2402b021d86efa5.
- Canonical branch: main only. Branch protection remains disabled (main.protected=false); do not claim enforced required checks.
- Tracked source inventory: 113 files; 71 Kotlin files (40 production, 27 unit-test sources, 4 Android instrumentation sources); 5 GitHub workflow files.
- No extra branch or parallel source tree was created.

## CI acceptance for exact commit c9e9924
- Android CI run #47450322076: SUCCESS on exact HEAD.
- Clean Source Guard run #47450322057: SUCCESS on exact HEAD.
- Unit JUnit XML: 192/192 PASS across 27 suites; failures=0, errors=0, skipped=0.
- Android Emulator API 35 instrumentation XML: 16/16 PASS; failures=0, errors=0, skipped=0.
- Total: 208/208 PASS.
- Instrumentation explicitly includes sameCanonicalResultWithFreshEvidenceIsIdempotentAndPreservesOriginalEvidenceLinks: fresh evidence hashes do not overwrite the first-admitted canonical evidence links; canonical draw identity/payload remains singular; fresh captures remain in the immutable evidence store.
- Other passing instrumentation covers Manual Refresh admission, dissent/conflict, stale-evidence rejection, SQLite read/write, separate Lotto DAY_13/NIGHT_21, dashboard and 3D leading-zero preservation.

## Exact CI artifact and APK
- Artifact ID: 15901953014 (LOTOSI-Android-CI-Results).
- Artifact ZIP: 2,552,074 bytes; 104 entries; ZIP CRC PASS; SHA-256 0b934b547cc19524499e57c41f4a587ecf9e87f26895508d5d2500410144d4b5.
- Debug APK: 6,556,576 bytes; SHA-256 940d8dab9415d233aab10325443d261560cdbfe8df57b04848760df39d889ba7.
- This is a Debug APK, not a signed production release.
- APK must be matched cryptographically on the physical handset before associating handset observations with this commit.

## Source fixes in c9e9924 (cumulative source history)
- XSKT Lotto tables now bind to the correct product and nearest result-card/section heading; document title is not used to infer an unrelated Lotto table's slot.
- XSKT empty-date-page detection checks for a result belonging to the exact requested product/date/slot; an unrelated result card on the same daily page no longer makes the requested product INVALID.
- Canonical replay with the same draw identity, pool and normalized payload is idempotent when new captures produce different raw-evidence hashes. Existing canonical row and original evidence links remain unchanged; new raw captures and their reconciliation audit remain append-only.
- A genuinely different payload or pool remains CONFLICT_REJECTED; no overwrite or silent replacement is allowed.
- Coordinator reports an identical already-stored draw as ALREADY_CURRENT, including the replay-with-new-evidence path.
- The earlier failing CI commit 72ba0c8 is superseded; its failed run was caused by the Lotto DOM fixture associating a Mega table with the Lotto section. The exact failure was corrected and the new CI run passed.

## Physical-device evidence received 2026-12-05 — separate from CI
- Owner supplied photographs of the real handset showing:
  - Mega 6/45 / 2026-12-04: three sources CAPTURED, quorum 2/3; after tapping Manual Refresh the UI reports STORAGE_REJECTED with “An existing canonical draw identity differs; immutable history was not overwritten.”
  - Power 6/55 / 2026-12-05: PENDING; XSKT INVALID because the parser requires exactly one matching product/date result card; Minh Chính and Minh Ngọc NOT_PUBLISHED.
  - Lotto 5/35 / DAY_13 and NIGHT_21 / 2026-12-05: PENDING; XSKT INVALID because it requires exactly one matching Lotto table for requested date/slot; Minh Chính and Minh Ngọc NOT_PUBLISHED.
  - Max 3D and Max 3D Pro are shown as not checked in the supplied screenshots.
- These screenshots prove a physical-device Manual Refresh attempt and a safe rejection, not a successful canonical write. The rejection message explicitly says immutable history was not overwritten.
- The screenshots do not identify installed APK SHA-256, device model or Android API level. Do not attribute this screen capture to c9e9924 until the installed APK hash is matched.
- Exact canonical row identity, prior payload/pool/evidence links, audit record ID, and before/after SQLite counts are still required to determine why the Mega 6/45 identity conflicted.
- AI Training, Neural Training and Promotion remain DISABLED.
- Do not clear user data, rewrite history, lower quorum, substitute older draws, or enable training to bypass this gate.

## Next controlled gate
1. Install the exact c9e9924 Debug APK and record installed APK SHA-256, device model and Android API.
2. Inspect/export the existing Mega 6/45 canonical key (product_id, draw_id, draw_at_epoch_ms, draw_slot), pool, normalized payload and original evidence hashes; also export the corresponding reconciliation audit.
3. Reconcile the source draw identity/date/payload against that exact stored row without changing it. Only same identity + same pool + same normalized payload may be reported ALREADY_CURRENT; a true mismatch remains rejected pending review.
4. Re-run Power 6/55 and both Lotto slots with the corrected parser and record raw response hashes/final URLs; unresolved source pages remain PENDING/INVALID/NOT_PUBLISHED as evidenced.
5. Capture SQLite before/after counts and immutable-evidence read-back on the physical device. No AI training or promotion.


---

# CURRENT VERIFIED STATE — 2026-12-05 · COMMIT 561e473 (AUTHORITATIVE)

## Canonical repository and governance
- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN` (Private).
- Canonical branch: `main` only; current HEAD: `561e47334b490685f7b475059ccfa6edfa7789a7`.
- Branch inventory: exactly one branch, `main`.
- `main.protected=false`. Required checks, force-push restriction and branch-deletion protection are **NOT ACTIVE**. The connected GitHub capability in this session is read-only for branch-protection administration; repository owner must enable the Ruleset/Branch Protection in GitHub Settings if supported.
- Tracked files: 121; Kotlin files: 78 total = 44 production, 30 unit-test sources, 4 Android instrumentation sources.

## Exact CI acceptance for commit 561e473
- Android CI run [#47466425790](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47466425790): **SUCCESS** on exact SHA `561e47334b490685f7b475059ccfa6edfa7789a7`.
- Clean Source Guard run [#47466425630](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47466425630): **SUCCESS** on the same SHA.
- Android CI steps passed: approved-provider raw-capture discovery/download, SHA-256-verified DOM fixture extraction, binary-safe fixture/admission-path scan, Android API 30+ gate, Kotlin compile, unit tests, Debug APK build, and SQLite Android Emulator API 35 instrumentation.
- JUnit XML from artifact 15909991512: **244/244 Unit Tests PASS** across 31 suites; **16/16 Android Emulator API 35 Instrumentation PASS**; failures=0, errors=0, skipped=0.
- Artifact ID: `15909991512`; ZIP 2,583,027 bytes; 110 entries; CRC PASS; SHA-256 `716ed9037329f43706ce3bc2dffb7bb5a453867fd34c6329c6d1fc25766db005`.
- Exact Debug APK: `LOTOSI-debug-561e473.apk`; 6,643,536 bytes; SHA-256 `47683ad3069dd650d0e9f4b0369869df64d2b61a2c50e324e00de5267a8430a1`.
- This is a Debug APK, not a signed production release.

## Feature-to-training lineage update
- New training attempts require Feature Artifact ID and Feature Schema ID in `NeuralTrainingCommand`.
- Training Admission reads the Feature Artifact through `ReadValidatedFeatureDatasetUseCase`; it checks exact product/schema, source snapshot/history fingerprint and presence of the exact admitted draw target before executor invocation.
- The executor receives only the validated `FeatureDataset`.
- New Receipt v4 and Checkpoint v2 persist Feature Artifact/Schema IDs; older Receipt v1–v3 and Checkpoint v1 remain readable without rewriting historical files.
- P9 verifies Feature Store lineage for new records and reports historical records as lacking feature lineage instead of claiming feature verification.
- Production executor remains a disabled stub. AI Training, checkpoint resume activation and Promotion remain **DISABLED**. No prediction algorithm, model weights, canonical history or training input was changed.

## G1 physical-device gate — still open
- The uploaded handset photos are not cryptographically matched to commit 561e473; some screens identify an older owner-reported build label. Do not attribute those observations to the current APK.
- The 2026-12-05 raw-capture bundle contains exact XSKT Lotto 13:00 and 21:00 response pages for 05/12, retrieved at 2026-12-04 17:17 UTC (00:17 local). Each exact page contains its product/session/date heading and the provider's explicit no-result message. Current parser logic classifies a valid exact empty page as `NOT_PUBLISHED` before that slot's configured publication window, and as `UNAVAILABLE` at/after the window; the corresponding unit test passed in the CI above. This is distinct from the older screenshot showing `INVALID: XSKT must expose exactly one Lotto table`.
- A prior handset screenshot shows Mega 6/45 Manual Refresh rejected with `STORAGE_REJECTED` because an existing canonical draw identity differs. The database row, existing payload/pool/evidence references and its reconciliation audit have not been exported in this session; the conflict cause is therefore **NOT YET DETERMINED**. The fail-closed behavior is preserved: do not overwrite or clear app data.
- Required physical acceptance must use the exact APK above and record: device model, Android API, installed APK SHA-256, source statuses/raw hashes/final URLs, Manual Refresh outcome, exact canonical row (product/draw ID/timestamp/slot/pool/payload/evidence references), audit record, and before/after history counts. Emulator PASS is not physical-device PASS.

## Next controlled steps
1. Install `LOTOSI-debug-561e473.apk` on an Android 11+ handset as an in-place update; do not clear application data. Verify the installed APK SHA-256 against the value above.
2. Re-run discovery for the five products and six slots. In particular, check whether Lotto DAY_13 and NIGHT_21 now show evidence-based `NOT_PUBLISHED` before their publication windows rather than the older invalid-table message.
3. Do not tap Manual Refresh on the already-conflicting Mega candidate until the existing canonical row and audit have been exported and compared against the three source observations. If the exact identity and payload match, it may be reported as already current; a genuine mismatch remains rejected for review.
4. Keep AI Training and Promotion disabled. Do not clear app data, overwrite history, infer a result from a schedule, substitute an older draw, or weaken the 2-of-3 quorum.
5. Repository owner action remains outstanding: enable main branch protection/required checks if the private repository plan and permissions allow it.



---

# APK SIGNATURE CONFLICT + STABLE DEBUG SIGNER — 05/12/2026

## Root cause verified from the two APK binaries
The installed APK `LOTOSI-debug-c880015.apk` and newer `LOTOSI-debug-561e473.apk` both use package ID `com.lotosi.app`, but their APK v2 signing certificates differ:
- Installed `c880015`: SHA-256 `c98d7b103d658df4b7cf7dfd203c818cc39089dac2c9a815b842b3e0a332f7a6`.
- Rejected `561e473`: SHA-256 `049309d75d7310b69eed6c548191d5be7d06210a6d4b77044e4fdb5d39ec50e1`.
This fully explains Android's “package conflicts with an existing package” installation rejection. It is not a time-scheduler defect and not a database conflict.

The old CI build was signed with an ephemeral runner-generated Android Debug certificate. Its private key was not included in the workflow artifact or repository. The public certificate embedded in the APK cannot be used to reconstruct that private key. Therefore a new APK cannot be signed as an in-place update to c880015 unless that exact old private key is separately recovered. Do not claim otherwise.

## Stable debug signing now committed
- Debug APKs use a single repository-managed, development-only JKS key at `.ci/signing/lotosi-debug.keystore.b64`.
- Stable signer SHA-256: `ec2f5ba8ff2286606a0a242253d1d4c4dc7032a1e7da4153eb6de0996d5d346c`.
- Workflow verifies the exact signer fingerprint after `:app:assembleDebug`; mismatch fails CI.
- Debug version incremented to `versionCode=2`, `versionName=1.0.1`.
- `applicationId=com.lotosi.app`, namespace, algorithms, weights, training inputs and data schemas are unchanged.
- The shared key is for this PRIVATE repository's development/debug APKs only. It is not a production release key and must not be used for Play Store/production publishing.

## Mandatory device data migration before changing signer
The currently installed c880015 APK is a Gradle Debug build, so its merged manifest is expected to be debuggable. Android `run-as` is available only if the installed package passes that check. Before any uninstall:
1. Connect the phone to the Windows PC by USB, enable USB debugging, authorize the PC, and verify `adb devices` shows exactly one device.
2. Run `adb shell run-as com.lotosi.app id`. If this fails, STOP: do not uninstall or clear app data.
3. Force-stop LOTOSI: `adb shell am force-stop com.lotosi.app`.
4. In Windows Command Prompt (not a text-processing pipeline), export the entire app sandbox as a binary-safe archive:
   `adb exec-out run-as com.lotosi.app tar cf - . > LOTOSI-c880015-data.tar`
5. Verify the archive is non-empty and listable with `tar -tf LOTOSI-c880015-data.tar`; compute and retain its SHA-256. Make a second copy of the archive on a separate drive. Do not proceed if archive creation or listing fails.
6. Only after the archive is verified may the old package be uninstalled and the new stable-signed Debug APK installed. Do not open the new app before restoring data.
7. Restore the archive into the newly installed debuggable package with `adb exec-in run-as com.lotosi.app tar xf - < LOTOSI-c880015-data.tar`, then launch LOTOSI and verify canonical history, evidence files, snapshots and audit records.
8. Keep the original archive untouched until the restored app has been inspected and accepted.

`adb exec-out`/ `run-as` are binary-safe app-sandbox transfer mechanisms for debuggable builds; Android's Debug build variant is debuggable by default. Reference: Android Debug Bridge documentation and ADB source implementation.


---

# CURRENT VERIFIED STATE — 2026-12-05 · COMMIT 27b9ed2 (AUTHORITATIVE)

## Canonical repository and inventory
- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN` (Private).
- Application-source commit: `27b9ed2c2f15b2c20b990c6481c70a0793584037`.
- Canonical branch: `main` only; branch search returned exactly one branch.
- Commit tree inventory: 158 tree entries, 122 blobs; 78 Kotlin files = 44 production, 30 unit-test sources, 4 Android instrumentation sources; 5 GitHub Actions workflows.
- No parallel source tree or extra branch was created.

## Exact CI acceptance for commit 27b9ed2
- Android CI run [47469267574](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47469267574): **SUCCESS** on exact HEAD `27b9ed2c2f15b2c20b990c6481c70a0793584037`.
- Clean Source Guard run [47469267655](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47469267655): **SUCCESS** on the same SHA.
- Android CI completed the Android API 30+ gate, approved-provider raw-capture discovery/download, SHA-256 fixture extraction, source/admission scan, Kotlin compile, unit tests, Debug APK build, signer-fingerprint verification, and Android Emulator API 35 SQLite instrumentation.
- Unit JUnit XML: **228/228 PASS** across 30 test suites; failures=0, errors=0, skipped=0.
- Android Emulator API 35 instrumentation XML: **16/16 PASS**; failures=0, errors=0, skipped=0.
- Combined test total: **244/244 PASS**. This is CI/emulator acceptance, not physical-device acceptance.

## Exact artifact and APK
- Actions artifact ID: `15911069179`, name `LOTOSI-Android-CI-Results`.
- Artifact ZIP: 2,556,663 bytes; 110 entries; ZIP integrity **PASS**; SHA-256 `ea33d50ee51fef2dc8f29a3687f579df4cbabe2bae0cf863814417f25ec87919`.
- Debug APK: 6,643,536 bytes; SHA-256 `20c1f1266d46117df2f26377624a8703b5e706a58fff6c63eb4062d93fbbe89a`.
- APK v2 signing certificate fingerprint independently extracted from the APK binary: `ec2f5ba8ff2286606a0a242253d1d4c4dc7032a1e7da4153eb6de0996d5d346c`; it matches the CI-expected shared Debug certificate.
- APK identity: `com.lotosi.app`, `versionCode=2`, `versionName=1.0.1`, minimum Android API 30.
- This is a Debug APK for development/testing, not a production release.

## Signing-material security follow-up
- The shared development Debug keystore is currently tracked as Base64 at `.ci/signing/lotosi-debug.keystore.b64`; its development passwords are declared in Gradle. It is not a production signing key and must not be reused for production release signing.
- This is a repository-access/security-hardening item. A future migration to secret-backed CI/local signing material must preserve the current certificate fingerprint while existing test installations depend on it. Do not rotate the key or change the fingerprint without a verified migration plan and owner acceptance.
- No signing secret was changed by this CI run.

## Physical-device acceptance — still NOT RUN
- CI/emulator success does not prove installation or data migration on the owner's handset.
- Before replacing the previously installed APK signed with the old certificate, prove `adb shell run-as com.lotosi.app id` succeeds, export the complete app sandbox, verify the archive is non-empty/listable, record its SHA-256, and create a second copy on a separate drive.
- If `run-as` or archive verification fails, STOP. Do not uninstall, clear app data, or overwrite history.
- Only after verified backup may the old package be removed and this exact Debug APK installed; restore data before first launch, then verify canonical history, immutable evidence, snapshots and audit records.
- Record handset model, Android API, installed APK SHA-256, restored row identities/counts and evidence read-back. Physical acceptance remains pending.
- AI Training, Neural Training and Promotion remain **DISABLED**.

## Next controlled gate
1. Owner performs and verifies the app-sandbox backup on the physical Android 11+ handset.
2. Install the exact Debug APK above only after backup validation; restore before first launch.
3. Verify existing canonical history and immutable evidence without clearing, rewriting or substituting records.
4. Continue G1 physical-device live discovery/Manual Refresh acceptance for the five LOTOSI products and six draw slots under the current three-primary-source 2-of-3 policy.
5. Keep training disabled until its separate gates and owner approval pass.


---

# PHYSICAL DEVICE SCREENSHOT EVIDENCE — 2026-12-05 (PARTIAL)

## Owner-confirmed install/data context
- Owner confirmed the old installation was removed and the new Debug APK was installed successfully after the signature conflict.
- Owner clarified that the old installation contained only raw/unadmitted data and had not saved canonical history. No ADB backup was made. Therefore no old admitted canonical-history dataset was reported lost; the old raw in-app state was not migrated.
- The new installation is running and presenting the LOTOSI dashboard. This is owner-provided physical-device evidence, but the screenshots do not show device model, Android API level, installed APK SHA-256, or a package-manager certificate read-back.

## Visible physical-device outcomes in supplied screenshots
- Power 6/55, inspected date 2026-12-03: UI displays `CẬP NHẬT: SAVED` and states exact-draw 2-of-3 quorum, raw evidence, schema and chronology passed; canonical history updated.
- Mega 6/45, inspected date 2026-12-04: UI displays `CẬP NHẬT: SAVED` and the same successful canonical-history update detail.
- Lotto 5/35 DAY_13, inspected date 2026-12-04: UI displays `QUORUM 2/3 — SẴN SÀNG XÁC MINH LẠI`; not shown as saved.
- Lotto 5/35 NIGHT_21, inspected date 2026-12-04: UI displays `QUORUM 2/3 — SẴN SÀNG XÁC MINH LẠI`; not shown as saved.
- Max 3D Pro, inspected date 2026-12-03: UI displays `QUORUM 2/3 — SẴN SÀNG XÁC MINH LẠI`; not shown as saved.
- Max 3D, inspected date 2026-12-04: UI displays `QUORUM 2/3 — SẴN SÀNG XÁC MINH LẠI`; not shown as saved.
- All displayed source status lines show XSKT_COM_VN, MINH_CHINH and MINH_NGOC_NET_VN as `CAPTURED` for the shown candidate cards. This status alone is not proof that all three normalized payloads agree; the coordinator applies the exact 2-of-3 verifier.

## Source-code interpretation verified on canonical main
- `MainActivity` renders `CẬP NHẬT: SAVED` from the last Manual Refresh status; it renders `QUORUM 2/3 — SẴN SÀNG XÁC MINH LẠI` from discovery status when no refresh result supersedes it.
- `ManualRefreshCoordinator` returns `SAVED` only after it has validated the source identity, raw-evidence SHA-256, HTTP response, payload schema and normalized result; persisted the reconciliation audit; received `TRUE` from the 2-of-3 verifier; passed Training Admission checks; and received `INSERTED` from the canonical history writer.
- A matching result already present is reported as `ALREADY_CURRENT`; a true storage mismatch is rejected without overwriting history.
- Thus the supplied screenshots support a **partial physical Manual Refresh acceptance** for Power 6/55 and Mega 6/45. They are not a substitute for SQLite row/evidence read-back or exact installed-APK identification.

## Current G1 status and remaining evidence
- Physical install + dashboard display: **OBSERVED**.
- Power 6/55 Manual Refresh: UI reports **SAVED**; physical database/evidence read-back **NOT YET VERIFIED**.
- Mega 6/45 Manual Refresh: UI reports **SAVED**; physical database/evidence read-back **NOT YET VERIFIED**.
- Lotto DAY_13, Lotto NIGHT_21, Max 3D and Max 3D Pro: discovery shows quorum-ready; Manual Refresh/save outcome remains **NOT YET SHOWN**.
- Installed APK SHA-256/device/API identity: **NOT RECORDED**.
- Physical-device G1: **PARTIAL — NOT COMPLETE**.
- The lack of ADB backup from the removed installation is recorded. Owner confirms the old unadmitted raw data had not been saved to canonical history; do not invent a lost canonical-history count or claim it was restored.

## Next controlled action
1. On the currently installed app, run Manual Refresh for exactly one quorum-ready product/slot at a time, starting with Lotto 5/35 DAY_13. Wait for the final status and retain a screenshot.
2. Accept only `SAVED` or `ALREADY_CURRENT` as successful history outcomes. `QUORUM 2/3` alone is not a save; PENDING, CONFLICT, INVALID or STORAGE_REJECTED must remain unaccepted and must not be bypassed.
3. Repeat for Lotto NIGHT_21, Max 3D Pro and Max 3D, recording each product/date/slot independently.
4. Before declaring G1 complete, capture installed APK SHA-256 + device/API details and export/read back canonical SQLite row identity/counts, immutable evidence IDs/hashes and reconciliation audit. Do not clear app data.
5. Keep AI Training, Neural Training and Promotion **DISABLED**.


---

# G1 CONTROLLED ACCEPTANCE PLAN — 2026-12-05 (MAIN)

## Execution boundary
- Work remains on the single canonical `main` branch. No additional branch, parallel baseline or second source tree is authorized.
- Current physical-device evidence remains partial. GitHub CI PASS and UI screenshots do not prove physical SQLite/evidence read-back.
- The old app installation was removed without ADB backup. Owner confirmed its data was raw/unadmitted only; do not claim canonical history was lost or restored.
- Current installed LOTOSI app must not be uninstalled, cleared, downgraded or overwritten during this gate.

## Exact six-slot acceptance ledger
| Product | Slot | Latest screenshot inspection date | UI state | Acceptance |
|---|---|---|---|---|
| Power 6/55 | EVENING | 2026-12-03 | SAVED | UI-reported save; DB/evidence read-back pending |
| Mega 6/45 | EVENING | 2026-12-04 | SAVED | UI-reported save; DB/evidence read-back pending |
| Lotto 5/35 | DAY_13 | 2026-12-04 | QUORUM 2/3 ready | Manual Refresh result not shown |
| Lotto 5/35 | NIGHT_21 | 2026-12-04 | QUORUM 2/3 ready | Manual Refresh result not shown |
| Max 3D | EVENING | 2026-12-04 | QUORUM 2/3 ready | Manual Refresh result not shown |
| Max 3D Pro | EVENING | 2026-12-03 | QUORUM 2/3 ready | Manual Refresh result not shown |

## Mandatory per-slot procedure
1. Run discovery for the exact product and slot; retain inspected date, draw ID/date/time and source outcomes.
2. Proceed only when the candidate is bound to the exact product + draw identity + date/slot and the verifier reports the locked 2-of-3 quorum.
3. Trigger Manual Refresh for that one slot only.
4. Accept only `SAVED` or `ALREADY_CURRENT`. `QUORUM 2/3` is discovery readiness, not a database save.
5. Preserve `PENDING`, `CONFLICT`, `INVALID`, `ADMISSION_REJECTED`, and `STORAGE_REJECTED` as non-success outcomes. Do not retry by weakening evidence, using a different date/slot, changing quorum, clearing history or replacing data.
6. Capture a screenshot of the final status and keep the source/raw evidence hashes, final URLs, reconciliation audit ID and canonical record identity.
7. Repeat independently for all six slots. Never merge Lotto DAY_13 and NIGHT_21.

## Required device-level proof to close G1
- Record handset model, Android API level, installed package version and installed APK SHA-256.
- Read back SQLite canonical rows and report before/after counts plus exact product/draw ID/timestamp/slot/pool/payload.
- Read back immutable source evidence records and verify their SHA-256 hashes against the reconciliation audit.
- Confirm idempotent re-refresh does not create duplicate canonical rows or rewrite original evidence links.
- Export backup of the currently installed app sandbox before any future package replacement; verify archive listing, SHA-256 and a second copy.
- G1 closes only when each of the six slots has an evidenced final outcome and required SQLite/evidence read-back is complete. UI-only states are not sufficient.

## Locked controls
- Three primary providers remain XSKT.com.vn, Minh Chính and Xổ Số Minh Ngọc; `MINIMUM_PRIMARY_QUORUM = 2` stays immutable.
- Scope remains five LOTOSI products and six slots. Android minimum remains API 30.
- No prohibited legacy source, provider substitution, older-draw fallback, inferred result, history overwrite or future-data leakage.
- Prediction algorithms, model weights, training inputs and production pipeline remain unchanged.
- AI Training, Neural Training, checkpoint resume activation and Promotion remain **DISABLED**.
- No GitHub code or workflow change is needed to perform the handset's pending Manual Refresh taps. Do not fabricate device results in CI.


---

# DASHBOARD SOURCE-QUORUM TRANSPARENCY — 2026-12-05

## User-visible verification breakdown
- Dashboard now displays the actual `VerificationDecision` behind each product/slot row:
  - verification status (`TRUE`, `PENDING`, or `CONFLICT`);
  - exact agreeing primary sources;
  - dissenting primary sources;
  - unusable primary sources.
- Source labels are rendered in the configured primary-source order: XSKT.com.vn, Minh Chính, Xổ Số Minh Ngọc.
- The summary is populated after both latest-draw discovery and explicit Manual Refresh. It does not itself write canonical history.
- `QUORUM 2/3` remains only a discovery candidate. Manual Refresh still re-fetches the exact draw and repeats raw SHA-256, schema, exact-identity, chronology, evidence, admission and transactional SQLite checks before `SAVED`.
- No change to `TwoOfThreeVerifier`, `MINIMUM_PRIMARY_QUORUM=2`, primary-provider roster, product schedules, canonical schema, prediction algorithms, AI weights, training inputs or training enablement.
- Added `DashboardVerificationSummaryTest.kt` with three tests: matching pair + third-source dissent, pending + unusable source, and all three sources agreeing.

## Exact GitHub validation for the UI change
- App-source commit: `24400ecce15b55828444069e99b9fb7f3b15bdb1` (directly on the single `main` branch).
- Clean Source Guard run [47471987822](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47471987822): **SUCCESS** on exact commit `24400ecce15b55828444069e99b9fb7f3b15bdb1`.
- Android CI run [47471987861](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47471987861): **IN PROGRESS** when this addendum was written. Android API 30+ platform gate completed successfully; Kotlin compilation, unit tests, APK build/signature and emulator instrumentation had not yet returned results. Do not infer PASS from earlier commits.
- Source tree inventory at app-source commit: 160 tree entries, 123 blobs; 79 Kotlin files = 44 production, 31 unit-test sources, 4 Android instrumentation sources.
- Physical-device acceptance remains separate: the updated APK must be installed and its displayed agreeing/dissenting-source breakdown observed on the handset. Do not attribute screenshots from an earlier APK to this UI change until its exact APK SHA-256 is matched.

## Next gate
1. Record the final conclusion and test totals from Android CI run `47471987861` against its exact head SHA.
2. Install the APK produced by that run on the Android 11+ handset only after any needed backup is verified.
3. For each product/slot, compare the displayed agreeing/dissenting sources with the final Manual Refresh result and accept only `SAVED` or `ALREADY_CURRENT`.
4. Read back canonical SQLite rows, evidence hashes and reconciliation audit before closing physical G1.
5. Keep AI Training, Neural Training and Promotion **DISABLED**.



---

# CURRENT UI ARCHIVE / SAVE CONTROLS ADDENDUM — 2026-12-05

## Application source commit
- Current application-source HEAD: `045ab70525ea8c7ad18f8a270ef6ce6e90d03b5f` (direct commit on the canonical `main` branch).
- Repository inventory at this commit: 160 tree entries, 123 blobs, 79 Kotlin files = 44 production, 31 unit-test, 4 Android instrumentation sources.
- Exactly one branch remains: `main`.

## User-visible archive and save controls now implemented
- Dashboard section: **KHO LỊCH SỬ VÀ BẰNG CHỨNG**.
- Displays actual canonical SQLite count, count by each product, draw-date range, latest recorded save timestamp, raw evidence-file count and byte size, reconciliation-audit count/latest timestamp, SQLite size and combined storage size.
- **MỞ KHO LỊCH SỬ · XEM 50 BẢN GHI GẦN NHẤT** opens the 50 newest (or fewer) saved canonical entries, showing product, draw slot, draw ID, draw date, actual save timestamp, normalized result and linked evidence count.
- **KIỂM TRA LẠI KHO ĐÃ LƯU** re-reads SQLite and the immutable evidence-file inventory without querying providers.
- Every product/session row always shows a save control. Before exact 2-of-3 discovery it remains disabled with **LƯU ĐANG KHÓA · CẦN XÁC MINH 2/3**. Once eligible it enables **LƯU VÀO KHO LỊCH SỬ · XÁC MINH 2/3** and still re-fetches/re-validates through the existing fail-closed Manual Refresh path.
- Final statuses are explained in Vietnamese: newly inserted, already stored/idempotent, pending, conflict, admission rejection, invalid source/capture or storage rejection.
- Retention disclosure states the app does not automatically expire or delete canonical history/evidence. Data is local to the application sandbox and can be lost when app data is cleared or the app is uninstalled. This change does **not** add an in-app export/backup/restore feature.

## Additive canonical save-time tracking
- SQLite schema version increases from 2 to 3 through an additive migration; canonical rows and their evidence links are not replaced.
- New canonical inserts record `saved_at_epoch_ms` at actual insert time.
- An idempotent replay does not rewrite the original saved timestamp or create a duplicate row.
- Existing rows migrated from schema v2 retain NULL save time because their original insertion time was never stored. UI explicitly displays **Không rõ — bản ghi cũ chưa có dấu thời gian lưu** and does not infer a timestamp from the draw date or audit date.
- Archive inventory reads actual SQLite rows after each Manual Refresh outcome; it does not use a transient UI status as a substitute for database read-back.

## Test coverage added
- Android SQLite instrumentation verifies a new row has a real save timestamp, an identical replay preserves that timestamp, archive count remains one, product count is correct, evidence references are counted and database bytes are nonzero.
- Dashboard instrumentation asserts archive controls are visible and the save control is visible-but-locked before quorum discovery.
- Existing exact source identity, 2-of-3 quorum, chronology, evidence SHA-256, Android API 30+ and training-disabled gates remain unchanged.

## Exact CI state at handoff time
- Android CI [#47472997171](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47472997171) is running on exact application commit `045ab70525ea8c7ad18f8a270ef6ce6e90d03b5f`.
- Confirmed PASS in that run: Android 11+ minimum platform gate, Kotlin compilation, unit tests, Debug APK build and stable LOTOSI debug-signing fingerprint verification.
- Android API 35 SQLite integration instrumentation was **IN PROGRESS** when this addendum was written. Do not report overall Android CI success or use an APK artifact until the run completes and artifact/test reports are inspected.
- Clean Source Guard [#47472997142](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47472997142): **SUCCESS** on application commit `045ab70525ea8c7ad18f8a270ef6ce6e90d03b5f`.
- The artifact was not yet available at handoff time.

## Not yet accepted
- No physical handset installation or screen verification has been performed for this UI change.
- Existing screenshots and the currently installed older APK do not prove these new archive/save controls are present.
- No physical SQLite/evidence read-back, no app export/backup/restore acceptance, and no six-slot Manual Refresh acceptance is claimed here.
- AI Training, Neural Training, checkpoint resume activation and Promotion remain **DISABLED**.
- No prediction algorithm, model weights, training input, production pipeline, primary-source roster, quorum threshold, draw schedule or product scope was changed.

## Next acceptance gate
1. Record the final result and exact unit/instrumentation counts from Android CI run `47472997171`; inspect the generated APK and artifact SHA-256 only after upload completes.
2. Install only the exact CI-approved APK on Android 11+ and confirm the archive summary, recent-record list and always-visible save controls on the handset.
3. Check that a newly admitted row displays its actual saved date/time and that an identical re-refresh reports already-current without duplicate history.
4. Keep physical G1 acceptance separate from emulator CI. Do not clear app data, overwrite canonical rows or enable AI training.




---

# ONE-BUTTON ALL-GAMES UPDATE — 2026-12-05

## Canonical source
- Application commit: `19ee44a7148e5de6c50fc16d14667faa944fb32b`, committed directly to the only branch, `main`.
- Repository inventory: 160 tree entries, 123 blobs, 79 Kotlin files = 44 production, 31 unit-test, 4 Android instrumentation files.
- No new branch, alternate source tree or parallel baseline was created.

## User workflow
- Dashboard has one operational action: **CẬP NHẬT TẤT CẢ TRÒ CHƠI**.
- Per-product discovery and save buttons were removed from the dashboard and the obsolete single-slot ViewModel entry points were removed.
- One tap processes all five products / six configured draw sessions sequentially:
  1. Find the newest published draw for the exact product and session.
  2. Retain the provider's actual draw ID, draw date/time and slot.
  3. If the discovery frontier has an exact 2-of-3 candidate, re-fetch the same identity through Manual Refresh.
  4. Run the existing raw-evidence SHA-256, HTTP/schema, exact-identity, chronology, source-quorum and Training Admission checks.
  5. Automatically write only after admission succeeds; existing identical rows are reported as already current and are not duplicated.
- A pending, conflicting, ambiguous, unavailable, invalid or unpublished draw is not written. The batch continues with the other sessions rather than stopping after one failed session.
- The global progress area reports completed sessions, current product/session, start/finish time and counts for new saves, already-current rows, pending verification, not-yet-published draws, conflicts and failures.
- Each product/session row displays the actual inspected draw date and draw ID, source outcomes, verification summary and final save outcome.
- The archive screen remains available for reviewing saved rows and checking SQLite/evidence inventory. Its read/inspect controls are not additional game-update actions.

## Exact daily identity and Lotto 5/35
- A canonical record remains identified by `product_id + draw_id + draw_at_epoch_ms + draw_slot`; each accepted draw is stored as its own row.
- Lotto 5/35 continues to have two separate daily slots: `DAY_13` and `NIGHT_21`.
- Both Lotto sessions are processed independently on a date. Their official draw IDs must be distinct; the database must not combine the two results or substitute one slot's ID for the other.
- Added Android SQLite instrumentation assertions that DAY_13 and NIGHT_21 can be stored on the same local calendar date with different draw IDs and remain independently readable.
- Important scope: this one-tap action refreshes the newest eligible published draw for every configured product/session. It is not a bulk import of every historical draw date. The canonical store retains multiple days and draws without overwriting earlier identities.

## CI status on exact source commit
- Clean Source Guard [#47474617248](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47474617248): **SUCCESS** on `19ee44a7148e5de6c50fc16d14667faa944fb32b`.
- Android CI [#47474617257](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47474617257): **PENDING** when this addendum was written. Do not claim compile, unit, APK or Android API 35 instrumentation PASS until this exact run completes.
- A prior Android CI run on an intermediate app commit was cancelled by the subsequent source update. It does not validate the current HEAD.

## Locked boundaries
- Five products, six draw slots, three active primary sources and quorum `2/3` are unchanged.
- No change to prediction algorithms, weights, training inputs, canonical result payload meaning or schedules.
- AI Training, Neural Training, checkpoint resume activation and Promotion remain **DISABLED**.
- Physical handset installation and one-tap acceptance remain **NOT YET VERIFIED**. The currently installed APK does not acquire this new interface until the exact CI-approved APK is installed.

## Acceptance after CI
1. Inspect final unit and Android API 35 instrumentation totals on the exact CI run and identify the generated APK SHA-256.
2. Install that exact APK on Android 11+.
3. Tap the one global update button once. Verify all six sessions receive separate statuses, draw dates and actual draw codes.
4. For Lotto 5/35, verify DAY_13 and NIGHT_21 show different draw IDs for the same date and are separately visible in the archive.
5. Verify each accepted draw is either newly saved or already current; a quorum-only candidate is never counted as saved.
6. Confirm SQLite row counts and evidence/audit read-back before accepting physical-device completion.



---

# INCREMENTAL DATA SYNC / ANTI-REPEAT SCAN POLICY — 2026-12-05

## Required behavior
- A single dashboard action still updates all five products / six sessions, but the fetch plan is incremental rather than a repeated multi-day crawl.
- Read the canonical SQLite archive first. If the newest eligible draw is already stored and there are no known missing scheduled dates inside the stored coverage range, do not contact any provider for that product/session.
- If the archive contains a scheduled-date gap inside its known coverage range, inspect the oldest unresolved gap first. After the gap is admitted and stored, the next update advances to the next missing date.
- For an empty product/session archive, inspect only its newest eligible scheduled date. Do not infer a historical start range and do not launch a full historical backfill.
- After the newest stored date, only the next scheduled date is inspected per update. Older stored rows are never re-scanned merely because the global update button is pressed.
- Production discovery is restricted to the exact date selected by the incremental planner (maxLookbackDays = 1).
- A date that every active primary source explicitly reports as NOT_PUBLISHED is checkpointed and not queried again. A pending/unavailable/ambiguous/conflicting attempt is retried only after the 60-minute cooldown.
- Checkpoints are persisted in app-private SharedPreferences and keyed independently by product, draw slot and local date. Canonical SQLite remains the source of truth for whether a draw was saved.
- Discovery raw captures are passed directly into Manual Refresh. The second identical three-source download has been removed; the same digest, payload/schema, exact identity, 2-of-3 quorum, immutable evidence, chronology and Training Admission checks still run before a canonical write.
- Lotto 5/35 DAY_13 and NIGHT_21 use independent checkpoint keys and independent date/draw identities.

## Changed implementation
- DrawSyncCheckpointStore.kt: durable SharedPreferences checkpoint implementation plus in-memory test implementation.
- LatestDrawDiscoveryCoordinator.kt: exposes the exact raw captures obtained by discovery for reuse.
- ManualRefreshCoordinator.kt: accepts already-captured raw evidence without re-fetching provider pages.
- DashboardViewModel.kt: reads stored product/slot history, chooses a known gap or the next eligible scheduled date, skips complete dates and enforces retry cooldown.
- AppContainer.kt, DashboardViewModelFactory.kt, MainActivity.kt: wire persistent checkpoints and exact-date production discovery.
- Unit tests cover cooldown expiry, confirmed-not-published suppression, independent product/slot/date keys, capture retention and admission without a second provider fetch.

## Source and CI
- Latest application source commit: 553b4fbe8bb620be595f284f3891105703fe7ef4.
- Clean Source Guard #47475304700: SUCCESS on the application source commit.
- Android CI #47475304690: was IN PROGRESS at handoff preparation. Kotlin compile, unit tests, APK, signing and API 35 instrumentation must be checked on this exact run before marking this change accepted.
- No source roster, quorum, draw schedule, canonical schema meaning, algorithm, weights or training input was changed. AI Training/Promotion remain DISABLED.


---

# UI / ALGORITHM / TRAINING / FORECAST ROADMAP — 2026-12-05

- Current roadmap and static algorithm-gap audit: [LOTOSI_UI_ALGORITHM_TRAINING_FORECAST_ROADMAP_2026-12-05.md](LOTOSI_UI_ALGORITHM_TRAINING_FORECAST_ROADMAP_2026-12-05.md).
- UI design direction recorded from the user's supplied mockups: Deep Navy/Sapphire, dashboard + archive + historical A/B/C result matching + separate 3D analytics.
- A/B/C is historical result matching only: A = exactly 3 matches, B = exactly 4, C = exactly 5. It is **not a forecasting category**. The bonus/special-number matching rule must be locked separately per product before implementation.
- Static review confirms that production predictor engines are not yet wired; Feature Store has schema/lineage/cutoff validation but no semantic feature builder; the production neural executor remains a disabled stub; model-specific checkpoint restore/resume and backtest/OOS/statistical evaluation remain incomplete.
- No algorithm, weights, training data, schema meaning or production app code was changed by this roadmap commit. Training, checkpoint resume activation and Promotion remain **DISABLED**.
- Audit baseline: app source commit `553b4fbe8bb620be595f284f3891105703fe7ef4`; roadmap documentation commit follows directly on the one canonical `main` branch.
- Validation baseline: Android CI #47475304690 SUCCESS; latest Source Guard #47475363055 SUCCESS. Branch protection remains disabled and requires owner/admin settings action.


---

# CURRENT EXECUTION UPDATE — 2026-12-05

## 1. Exact A/B/C overlap semantics corrected
- The previous `AbcOverlapGroup` implementation was cumulative. Example: four matching main numbers were returned in both A and B; five/six were returned in A, B and C.
- The user-defined business meaning is exact and mutually exclusive: **A = exactly 3 matching main numbers; B = exactly 4; C = exactly 5**.
- Updated the domain classifier, canonical history query contract documentation, unit tests for Power/Mega/Lotto-compatible group logic, and Android SQLite instrumentation.
- A full six-number match is excluded from A/B/C. Bonus/special numbers remain excluded from overlap, as before. Lotto 5/35 continues to compare only its five main numbers; its bonus remains a separate field.
- This changes the history classification/query semantics only. It does not alter prediction models, model weights, canonical history rows, or training data.

## 2. Neural pipeline run-ID guard
- `AdmittedNeuralTrainingPipeline` previously used `require(execution.runId == command.runId)`, which threw on a malformed or mismatched executor result.
- It now returns a typed `NeuralTrainingPipelineResult.ReceiptRejected` and writes no checkpoint or receipt.
- Regression test asserts the non-throwing rejection and absence of any persisted training artefact.
- Production trainer is still deliberately disabled; this is boundary hardening, not activation.

## 3. Historical algorithm source intake status
- Reviewed available uploaded files in the active session:
  - `LOTOSI_GITHUB_AUDIT_HANDOFF_2026-12-03_IPHONE(1).zip`: one Markdown handoff only.
  - `LOTOSI_CHAT_HANDOFF_ARCHIVE_2026-12-03(1).zip`: one Markdown handoff only.
  - `LOTOSI-Android-CI-Results-27b9ed2.zip`: APK and CI test reports; no Kotlin source archive.
- The current Git tree contains no production predictor/forecast/backtest implementation files. Existing audit docs list historical 6-number and 3D candidate names, but source modules are not present in the inspected uploaded archives or current production tree.
- Therefore candidate-source dependency, parity and provenance review is **BLOCKED / NOT RUN**. No candidate implementation was reconstructed from names or guessed formulas. The actual algorithm source archive is required before source-level restoration can be verified.
- Current Feature Store code validates schema, numeric vectors, snapshot lineage and temporal cutoffs; it does not provide a semantic feature builder with approved formulas. Production predictors, OOS evaluator and a real neural trainer remain incomplete.
- Training, checkpoint resume activation and Promotion remain **DISABLED**.

## 4. Current source and validation
- Canonical branch remains only `main`; no branch created.
- Code commit `d9efb89d7151ad9a5ebacf495290d8e0374ed477`: mismatched training executor run ID now returns typed rejection; regression test added.
- Code commit `8a5678f38dc51df6de3e5a87eea73d478d97571a`: exact A/B/C result groups and regression/instrumentation expectations.
- Source Guard #47478413174: SUCCESS on `8a5678f...`.
- Android CI #47478413234: launched on `8a5678f...`; final conclusion and test totals are pending until the workflow finishes.


---

# BUSINESS RULE CORRECTION — STORED-RESULT OVERLAP GROUPS — 2026-12-05

Use the correction in [LOTOSI_UI_ALGORITHM_TRAINING_FORECAST_ROADMAP_2026-12-05.md](LOTOSI_UI_ALGORITHM_TRAINING_FORECAST_ROADMAP_2026-12-05.md) as the current authority:
- A = exactly 3 common main numbers between two stored verified results in the same product pool.
- B = exactly 4 common main numbers.
- C = exactly 5 common main numbers.
- SPECIAL = exactly 6 common main numbers, only for Mega 6/45 and Power 6/55.
- Lotto 5/35 exact 5/5 stays in C; no 6/6 category exists for it.
- Compare main-number sets only; exclude separate bonus/special fields. One unordered pair is counted once and retains both draw identities.
- Existing exact A/B/C classification handles a supplied reference list, but does not yet enforce canonical-reference identity or enumerate all stored-result pairs. Separate SPECIAL 6/6 query/UI reporting is also not yet implemented. These remain implementation tasks, not completed features.
- No prediction algorithm, weights, training data or enablement changed.
- This supersedes any earlier wording that described A/B/C as comparisons to a candidate/forecast group or left the six-match category unspecified.
- Current branch at time of this correction: `main`; inspected source code commit: `8a5678f38dc51df6de3e5a87eea73d478d97571a`; latest documentation HEAD before this update: `d5bf6adef00609fda9cc1806a3fc10a612e54ed2`.


---

# FORECAST SELF-SCORING REQUIREMENT — 2026-12-05

- New contract: [LOTOSI_FORECAST_EVALUATION_CONTRACT_2026-12-05.md](LOTOSI_FORECAST_EVALUATION_CONTRACT_2026-12-05.md).
- Forecast must be frozen before the exact next product/slot draw, then automatically scored against that verified canonical result.
- The scorecard must show main-number hit count/rate, separate bonus metrics, 3D exact/prize-group metrics, and fair hypergeometric/uniform baseline comparison. Multiple-ticket aggregation is fixed before the result; no cherry-picking.
- Forecast evaluation is a separate subsystem from historical stored-result A/B/C/SPECIAL comparison. It must not use the A/B/C labels.
- Evaluation requires exact target identity and verified 2-of-3 canonical actual result; pending/conflict remains unscored. Store immutable Forecast Receipt and Evaluation Receipt; provide rolling-origin/OOS and leakage tests.
- This is a documented requirement only. Production forecast engine/evaluator/UI remain NOT IMPLEMENTED. No algorithm, weights, training data or model activation changed; Training and Promotion remain DISABLED.


---

# CLOSED-LOOP FORECAST LEARNING — CURRENT REQUIREMENT — 2026-12-05

- Detailed design: [LOTOSI_FORECAST_FEEDBACK_LEARNING_AND_CHAMPION_SELECTION_2026-12-05.md](LOTOSI_FORECAST_FEEDBACK_LEARNING_AND_CHAMPION_SELECTION_2026-12-05.md).
- Forecast must be issued and frozen before the next draw; after its exact actual result is verified and admitted, LOTOSI must automatically self-score every locked candidate.
- The self-analysis must show hits, predicted-but-missed numbers, actual-but-not-predicted numbers, rank/score and baseline delta; diagnose frequency, density, heavy/light and gap features using only values that existed at forecast cutoff.
- Across many draws, maintain Champion/Challenger per product training stream. Lotto 5/35 has one shared AI_LOTTO track across DAY_13 and NIGHT_21; compare the same chronological target stream and fixed ticket budget with exact probability baselines, rolling-origin validation, untouched OOS, uncertainty and multiple-testing controls. Each forecast/evaluation still binds to its exact drawId and drawSlot.
- Retain the best **qualified** method with its full code/model version, feature schema, config/weights, snapshot/fingerprint, evaluation evidence and rollback pointer; use it for subsequent forecasts until a challenger passes all gates.
- No candidate is promoted just for scoring highly on one draw. If no candidate beats baseline robustly, report BASELINE ONLY / NO QUALIFIED CHAMPION. Heavy/light and density remain testable hypotheses, not proven causes.
- This requirement is separate from historical pairwise A/B/C/SPECIAL analytics. It does not authorize changing current prediction weights or activating training.
- New specification is documentation-only. Production forecast algorithms, semantic Feature Builder, evaluator, trainer, checkpoint resume and Champion Registry remain incomplete. AI Training, checkpoint resume activation and Promotion remain **DISABLED**.

---

# VERIFIED CONTINUATION — PAIRWISE A/B/C + SPECIAL SIX UI WIRING — 2026-12-05

## Canonical source and scope
- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`, private; canonical branch: `main`.
- Application source commit audited: `2d6d2eec6ed12fb8dbfae736e9e9b3644a55677d` — “Register pairwise history use case in app container”.
- Branch inventory at audit time: exactly one branch, `main`. No side branch or alternate source tree was created.
- This update records verification only. It does not alter prediction algorithms, model weights, training data, canonical history, provider roster or production pipeline.

## Implemented behavior verified in source
- `MainActivity` supplies `readCanonicalPairwiseOverlapHistory` to `DashboardViewModelFactory`.
- The Archive screen exposes the user-triggered `PHÂN TÍCH LỊCH SỬ A/B/C` button. Analysis is not automatically started when the app opens.
- The click event reaches `DashboardViewModel.AnalyzePairwiseOverlap`; the ViewModel reads all three ABC-enabled product pools and publishes results through `DashboardUiState`.
- The domain query is read-only. It compares unordered pairs of stored canonical draws in the same product pool, accepts only `TRUE` rows with valid payload/evidence integrity and preserves both draw identities.
- Exact categories are mutually exclusive: A = 3 matching main numbers; B = 4; C = 5. SPECIAL 6/6 is displayed separately for Mega 6/45 and Power 6/55 only.
- Lotto 5/35 compares DAY_13 and NIGHT_21 in one pool; each pair retains its original draw slot/identity. A 5/5 match belongs to C. Bonus/special values are excluded from main-number overlap.
- The UI shows per-product A/B/C counts and the separate SPECIAL count where applicable.

## Verified CI evidence on the exact application source commit
- Android CI #47502662240: **SUCCESS** on `2d6d2eec6ed12fb8dbfae736e9e9b3644a55677d`.
  - Android 11+ / API 30+ check: PASS.
  - Kotlin compilation: PASS.
  - Unit tests: PASS.
  - Debug APK build: PASS.
  - Stable LOTOSI debug certificate verification: PASS.
  - Android API 35 SQLite instrumentation: PASS.
  - Artifact upload: PASS.
- Test XML from artifact #15925876731: **268 unit tests + 19 Android API 35 instrumentation tests = 287/287 PASS; 0 failures, 0 errors, 0 skipped**.
- `CanonicalPairwiseOverlapHistoryTest`: **9/9 PASS**, covering exact 3/4/5 categories, separate 6/6 for Mega/Power, Lotto 5/5 as C, cross-slot comparison with retained slot IDs, no reverse duplicate, valid-evidence/TRUE gating and rejection cases.
- Clean Source Guard #47502662268: **SUCCESS** on the same commit; operational-source exclusion scan, immutable 2-of-3 lock and reference-ZIP workflow guard all passed.
- Historical Domain Pairwise CI #47501681783: SUCCESS on its own earlier commit; it is not substituted for the full Android CI above.

## Exact build identity
- Application ID: `com.lotosi.app`.
- `versionName=1.0.1`, `versionCode=2`; `minSdk=30`, `targetSdk=35`.
- APK: 6,879,228 bytes; SHA-256: `19e887f70f7a9dd62023f27a905b1d23bed1c9f9dab6f8d0cd0f1bd5ef6de293`.
- Signing certificate SHA-256: `ec2f5ba8ff2286606a0a242253d1d4c4dc7032a1e7da4153eb6de0996d5d346c`.
- GitHub CI artifact #15925876731: 2,687,973 bytes; ZIP SHA-256: `212785a51a56ea066126b0e2ad3c255e2fa5e22ff78d573545cc72abe64803dd`; 132 entries; ZIP integrity check PASS.
- Source tree at the application commit: 182 entries, 145 blobs, 54 production Kotlin, 38 unit-test Kotlin and 6 Android instrumentation Kotlin files.

## Acceptance boundary and remaining work
- Source wiring, compile, unit tests, API 35 instrumentation and APK build are accepted for the application source commit above.
- The current 19-test instrumentation suite does not contain a dedicated test that taps the A/B/C button and asserts its rendered text. The UI event/render wiring was verified by source inspection; a dedicated UI-click instrumentation assertion remains a test-coverage improvement.
- Physical-device acceptance for this exact APK remains pending. Install this APK as an update without uninstalling or clearing app data, then extract the installed `base.apk` with ADB and compare its SHA-256 to the APK hash above. Also verify the Archive screen's A/B/C analysis on the actual handset. Until then, physical G1 acceptance remains **PARTIAL**, not PASS.
- AI production training, checkpoint-resume activation and model promotion remain **DISABLED**.

## Source-roster reconciliation note
- The uploaded 2026-12-03 immutable handoff names XoSo.xyz as the third primary source.
- The current repository `SOURCE_POLICY.md` and `PrimarySource.kt` instead list Xổ Số Minh Ngọc as the active third primary source and retain the XoSo.xyz enum identity only for deprecated historical records.
- No source roster change was made in this continuation. Reconcile this document-level difference explicitly before any further source-adapter or source-policy modification.


---

# CURRENT VERIFIED CONTINUATION — 2026-12-06 — G3 OOS INVENTORY

## Canonical source and inventory
- Canonical repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN` (Private); canonical branch: `main` only.
- Latest inspected application source HEAD: `faaa986f4daa3ef6f345dbc051a0373602bb1e96` — `feat(g3): add read-only on-device OOS receipt inventory`.
- Branch search returned exactly one branch: `main`.
- Recursive Git tree at that source HEAD: 245 tree entries, 208 blobs, 81 production Kotlin files, 55 unit-test Kotlin files, 8 Android instrumentation Kotlin files, 5 GitHub Actions workflows, 28 HANDOFF Markdown files, and no ZIP/APK/JAR/GZIP/TAR files committed in the tree.

## Exact CI acceptance on latest application source HEAD
- Android CI [#47617853471](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47617853471): **SUCCESS** on exact HEAD `faaa986f4daa3ef6f345dbc051a0373602bb1e96`.
- All 21 primary Android CI steps completed successfully: approved-provider raw-capture acquisition and SHA-256-verified fixture extraction/scan, Android API 30+ gate, Kotlin compilation, unit tests, Debug APK, signing certificate, Android API 35 SQLite instrumentation and artifact upload.
- Test XML independently read from artifact #15973574558: **363 unit + 23 instrumentation = 386/386 PASS**, with 0 failures, 0 errors and 0 skipped.
- Clean Source Guard [#47617853476](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47617853476): **SUCCESS** on the same exact HEAD. Binary/nested-archive scanner, excluded-source operational scan, immutable 2-of-3 quorum lock and reference-ZIP workflow guard passed.
- CI artifact #15973574558: 3,039,121 bytes; 172 ZIP entries; CRC PASS; GitHub SHA-256 `cc0969394064a516d206118718553d8e23bb638b4b6e68e7aa8af36cff70558e`; independently downloaded archive digest matched.
- APK `outputs/apk/debug/app-debug.apk`: 7,692,968 bytes; SHA-256 `96c1fc1dd41eec262e86288687ad12bd165836718748cee849b464ae8bcb7501`.

## G3 implementation status
- The stored Candidate OOS runner remains CI-accepted in SHADOW; it consumes only predeclared Candidate Bank, frozen Forecast and exact linked Evaluation receipts. It does not synthesize forecasts/actuals, fetch providers, train or promote.
- G3 deterministic Monte Carlo random-control and prospective SPECIAL-only ranker have separate source audits and exact-commit CI acceptance records. Both remain SHADOW diagnostics.
- Latest source commit `faaa986...` adds `ReadThreeDigitCandidateBankOosInventoryUseCase` and connects a **read-only** inventory to the Archive screen. It reports valid/invalid bank, forecast and evaluation counts, missing/ambiguous target coverage, orphan evaluations and evaluation-version coverage. Refreshing the inventory does not create or modify receipts.
- The Dashboard event set still has no action invoking Candidate Bank creation, G3 forecast freeze, G3 evaluation or stored OOS execution. Instantiated AppContainer use cases are not equivalent to a user-operable workflow.

## Real-device data gate — BLOCKED, not zero
- Repository tree contains no persisted `.bank`, `.g3forecast`, `.evaluation` or `.oos-report` data files. This says nothing about app-private Android storage.
- Actual device-side receipt counts, IDs, expected targets and evidence lineage remain **UNKNOWN** because app-private `context.filesDir` has not been received for audit.
- The required evidence is a real LOTOSI backup ZIP created on the installed Android app via **Kho dữ liệu → SAO LƯU DỮ LIỆU VÀO ĐIỆN THOẠI**. Its `app_files/` content includes the Candidate Bank, G3 Forecast, shared Evaluation and OOS report stores.
- The latest CI-results ZIP/APK is not a substitute for that app backup. Keep the provided backup immutable and audit a separate extraction. Do not fabricate or retroactively freeze forecasts.
- Run a real OOS report only after one predeclared bank has complete, unique, exact-target stored Forecast and Evaluation receipts for every expected target and one consistent evaluation version. Report remains `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`.

## Latest-device handoff package
- APK from exact source HEAD above: `LOTOSI-debug-faaa986.apk`, SHA-256 `96c1fc1dd41eec262e86288687ad12bd165836718748cee849b464ae8bcb7501`.
- Install as an update on the actual Android 11+ device; do not uninstall or clear app data. Then open Archive to read the inventory and export the app backup ZIP. Verify the installed build identity before treating device results as acceptance evidence.

## Governance and immutable scope
- No new branch; only `main`.
- Branch-protection endpoint re-check returned HTTP 403 (integration permission limitation). The last verified repository state remains `main.protected=false`; owner/admin confirmation and required-check ruleset remain unresolved.
- No product/source roster, schedule, 2-of-3 quorum, canonical history, forecast algorithm, weights, training data or production pipeline was changed by the inventory update.
- AI Training, checkpoint-resume activation and Promotion remain **DISABLED**.
- Do not begin a real OOS run or mark G3 closed until the immutable device backup is inspected. Do not skip this gate to start the next phase.


---

# CURRENT VERIFIED STATE — 2026-12-06 — G3 STORED OOS UI / CI ACCEPTANCE

## Canonical source and branch
- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN` (Private); branch inventory confirms exactly `main`.
- Current application source HEAD: `3543567a30cb7575fcab9aff6a3e4e3ffe28d45b` — `feat(g3): expose gated stored candidate OOS runner in archive`.
- The previous G3 inventory-only finding that the Dashboard did not invoke the stored OOS runner is superseded by this commit. The UI now routes `RunStoredG3Oos` through MainActivity → DashboardUiEvent → DashboardViewModel → `RunStoredThreeDigitCandidateBankOosUseCase`.

## Exact CI evidence on this HEAD
- Android CI [#47642916260](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47642916260): **SUCCESS** on exact HEAD `3543567a30cb7575fcab9aff6a3e4e3ffe28d45b`.
- Clean Source Guard [#47642916198](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47642916198): **SUCCESS** on the same exact HEAD.
- Android CI steps 1–21 all completed successfully: canonical Android tree check; JDK/Gradle/SDK; approved-provider raw capture download, SHA-256-verified fixture extraction and operational source scan; Android API 30+ gate; Kotlin compile; unit tests; Debug APK; stable signing certificate assertion; Android API 35 SQLite instrumentation; artifact upload.
- Independently parsed test XML from artifact `15984559708`: **365 unit + 23 instrumentation = 388/388 PASS**, failures=0, errors=0, skipped=0. This includes the two new Dashboard G3 OOS state/rejection tests.
- CI artifact: `LOTOSI-Android-CI-Results`, ID `15984559708`, 3,077,811 bytes, 172 entries, CRC PASS; GitHub and independent SHA-256 both `04d01de24b421e95da5de23977101f0bc926f0d0fadf44a02859a9068366981d`.
- APK from the exact HEAD: `outputs/apk/debug/app-debug.apk`, 7,712,224 bytes, SHA-256 `8c42a47ecb544d2b5d2ea34d954de20c7b0d3ba6fd99ac037ff40026f3144d31`. CI's stable LOTOSI debug signing-certificate verification step passed.
- Tree inventory at this HEAD: 245 entries, 208 blobs, 81 production Kotlin files, 55 unit-test Kotlin files, 8 Android instrumentation Kotlin files, 5 workflow YAML files, 28 HANDOFF Markdown files; no ZIP/APK/JAR/GZIP/TAR stored in the canonical tree.

## G3 run path — implemented, CI accepted, device data still gated
- Archive shows a `CHẠY OOS SHADOW` action only for a valid Candidate Bank with one complete Evaluation version covering its declared targets.
- The ViewModel rechecks current inventory eligibility and passes a deterministic SHA-256-derived seed and 10,000 bootstrap iterations. The domain runner independently reloads and validates the immutable Candidate Bank, frozen Forecast and exact shared Evaluation journal before any report write.
- On rejection, the UI does not claim a report exists. On success, the UI shows immutable report ID, persistence disposition, target count, per-candidate mean hits/baseline/delta and statistical sample status.
- Report certification remains `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`. No predictor formulas/weights, canonical history, provider quorum, training inputs or production pipeline were changed. Training/checkpoint resume/Promotion remain DISABLED.
- Still not exposed by the Dashboard: explicit Candidate Bank declaration, per-target pre-draw forecast generation/freeze and exact-target G3 evaluation creation. Those are separate missing workflow links; do not pretend the OOS action can create missing receipts.
- A real OOS execution remains BLOCKED until actual device backup receipts are inventoried and every target has one unique frozen Forecast plus one exact matching Evaluation at a consistent version. Repository/test fixtures are not device evidence.

## Governance and remaining work
- Branch endpoint confirms `main.protected=false`; GitHub protection write is unavailable through the current repository connection (administration permission limitation). Owner/admin must enable required Android CI + Clean Source Guard checks, block force-push and block deletion of `main`.
- All work not requiring the physical phone must continue in sequence on the same `main`: finish missing G3 creation/freeze/evaluation workflow links; D5 schema/read/write/migration reconciliation; G5 statistical calibration and validation coverage; P6 immutable paired-comparison report storage; and P7 model-runtime/checkpoint design/audits. Do not implement unspecified feature formulas, invent receipt data, alter forecast methods/weights or activate Training/Promotion.
- Physical-only items remain explicit gates: confirm the current APK is installed without clearing data; export the app-private backup; inspect device receipt counts and provenance; run a real G3 OOS only after exact receipts qualify.

## Installable artifact from the accepted commit
- `LOTOSI-debug-3543567.apk` — 7,712,224 bytes; SHA-256 `8c42a47ecb544d2b5d2ea34d954de20c7b0d3ba6fd99ac037ff40026f3144d31`.
- Install as an update only; do not uninstall or clear application data.


---

# CURRENT VERIFIED STATE — 2026-12-06 — P6 PAIRED STATISTICS EXTENSION

## Exact source commit and CI acceptance
- Code HEAD: `171ccfbcac8ea6c0e025fed85c4c6edb2796f3be`.
- Android CI [#47644700068](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47644700068): **SUCCESS** on the exact code HEAD.
- Clean Source Guard [#47644700059](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47644700059): **SUCCESS** on the same exact code HEAD.
- All Android CI steps 1–21 completed successfully: source-tree gate; JDK/Gradle/SDK; current approved-provider capture retrieval and SHA-256 parser-fixture verification; operational source scan; Android API 30+ minimum; Kotlin compilation; Unit Tests; Debug APK; signing certificate; Android API 35 SQLite instrumentation; artifact upload.
- Independently parsed artifact XML: **372 Unit Tests + 23 Android API 35 instrumentation = 395/395 PASS**; failures=0, errors=0, skipped=0; 56 JUnit suites.
- Focused suite counts: P6OosStatisticalDiagnosticsTest 5/5; P6PairedChampionChallengerComparisonTest 7/7; P6StudentTStatisticalAuditTest 6/6. The new paired-comparison Student-t interval is descriptive and does not select or promote a Champion.
- Artifact ID `15985837350`, 3,069,097 bytes, 174 archive entries, CRC PASS; SHA-256 `2c0a5431ccd4f9a7b8eb4b9aa7c07beee49138ab21747252e1fa9a5917939f75`, matching GitHub artifact digest.
- APK from this exact commit: 7,724,108 bytes; SHA-256 `bdfd3f0f820a40a512ef48670c620ba614557b21f8d3bbc6de87a0899fe54df9`; extracted as `LOTOSI-debug-171ccfb.apk`. CI stable debug signing-certificate verification passed.
- Current tree at code commit: 247 entries, 210 blobs, 82 production Kotlin source files, 56 unit-test Kotlin files, 8 Android instrumentation Kotlin files, 5 workflow YAML files.

## Statistical extension
- Added `P6OnlineSampleMoments` using Welford's online recurrence. Inferential sample variance uses Bessel correction (n−1); population variance is exposed separately.
- Added Student-t two-sided critical values via regularized incomplete beta evaluation and a 95% paired-mean interval.
- The paired Champion–Challenger report now contains the optional Student-t interval over same-target per-draw differences, independently from the existing Newey–West/HAC and Moving Block Bootstrap outputs.
- Reference critical-value tests cover df=1,2,10,30,100; numerical stability test uses a large-offset low-variance sample; invalid/non-finite input and single-sample conditions are covered.
- This is a diagnostic addition only. It does not change forecast scoring, candidate ranking, model weights, production history, training inputs, or promotion decisions. CI acceptance establishes software implementation and test parity, not statistical independence assumptions or model predictive skill.

## G3 target-time identity audit — OPEN DESIGN GATE
- `SOURCE_POLICY.md` states that 18:00–18:30 is a published draw window, not proof of an exact draw timestamp, and requires preservation of the source-published actual timestamp when available.
- Current G3 bank, forecast-receipt, evaluator, inventory, OOS runner and report validators use the slot `windowStart` (18:00) as though it were the actual immutable target timestamp. That can reject a valid source result published at another time inside the window or silently encode a false exact time.
- Do not create new live Candidate Banks or freeze new G3 forecasts until a versioned target-session identity contract is reviewed. It must distinguish: (a) pre-draw session key = product + local target date + slot; (b) configured publication window; and (c) actual source-published draw timestamp/ID, bound only after the result exists. Preserve backward decode/migration for existing immutable bank/forecast/report files; do not rewrite existing records.
- G3 stored OOS execution UI remains CI-accepted but real OOS execution remains blocked pending actual device backup receipt inventory and a fully covered, unambiguous qualifying bank.

## Non-phone work still open
1. Versioned G3 target-session identity and backward-compatible receipt/bank/report migration tests.
2. Connect missing explicit G3 bank declaration, pre-draw forecast freeze and post-result exact TRUE evaluation entry points only after the time-identity contract is approved.
3. Complete D5 semantic catalog/read-write/schema/migration audits without inventing feature formulas.
4. Complete P6 immutable paired Champion–Challenger report storage and deterministic read-back/tamper tests.
5. Complete P7 model-runtime/checkpoint format and resume architecture audit without enabling training or promotion.
6. Repository branch remains unprotected (`main.protected=false` at last verified query). Owner/admin must enable required CI checks, prohibit force-push and branch deletion; no administrative permission is available in the current connection.

## Explicit state boundary
- G3 real OOS: NOT RUN; device-private receipt counts remain UNKNOWN.
- G5 statistical extension: Student-t/Welford added and CI accepted; broader calibration and multiplicity review remain open.
- P6 paired comparison: in-memory descriptive report; immutable aggregate journal not yet implemented.
- AI Training, checkpoint resume activation and Promotion remain DISABLED.


---

# CURRENT VERIFIED STATE — 2026-12-06 — P6 PAIRED JOURNAL AND G3 SESSION DESIGN

## Canonical source / repository
- Private repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`; exactly one branch, `main`.
- Current HEAD is documentation commit `48cf83170273609d2a25a2cd1ef447b4e9d80f55`.
- Current tree: 251 entries / 214 blobs; 84 production Kotlin files, 56 unit-test Kotlin files, 8 instrumentation Kotlin files; 30 HANDOFF Markdown files.
- No extra branch, alternate source tree or parallel baseline was created.
- Code under validation remains commit `fbc80627d9a9a2f49730b2d000053f390f9a1406`; subsequent commits `ef9d7634...` and `48cf831...` add audit/specification documents only.

## P6 immutable paired Champion–Challenger report journal

### Implementation
- Added `P6PairedChampionChallengerReportCodec`, with SHA-256 content identity, typed binary format v1, strict product/slot/chronology/target-set/budget/aggregate/statistical validation and round-trip validation.
- Added `FileP6PairedChampionChallengerReportRepository` under `p6-paired-champion-reports/`: append-only atomic write, fsync, content-address lookup, semantic-duplicate rejection, corrupt-journal fail-closed behavior, deterministic read-back.
- Added `CompareAndPersistP6PairedChampionChallengerUseCase`: runs the existing paired comparator first and persists only a validated descriptive report.
- Registered the repository and use case in `AppContainer`. It is passive; no automatic comparison runs and no Champion, predictor, weight or Training state is changed.
- Added tests for immutable write/read-back, replay idempotency, codec round-trip and tamper detection, and semantic duplicate rejection.

### Exact CI acceptance still pending
- First attempt on commit `2aa54373b81ad490e44a52428a573530ae3331f6`: Android CI #47647663221 failed only at test compilation because the new test class had not declared a JUnit `TemporaryFolder` rule. Production Kotlin compilation had passed; APK/instrumentation were skipped by fail-fast CI.
- Correction on code commit `fbc80627d9a9a2f49730b2d000053f390f9a1406`: added the missing JUnit rule and corrected the semantic-conflict fixture. The corrected commit then passed Android 11+ verification, Kotlin compile, Unit Tests, Debug APK build and stable signing-certificate verification.
- Android API 35 SQLite instrumentation in run [#47647939087](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47647939087) was still **IN PROGRESS** at the latest check; artifact upload and full CI SUCCESS are not yet confirmed.
- Clean Source Guard #47647939073 on exact code commit `fbc8062...`: SUCCESS.
- Clean Source Guard #47648368879 on D5 audit doc commit `ef9d7634...`: SUCCESS.
- Clean Source Guard for latest G3 session specification commit `48cf831...`, run #47648778393: IN PROGRESS at latest check.
- Do not call P6 aggregate persistence CI-ACCEPTED or issue a new APK until Android CI #47647939087 concludes SUCCESS and its XML / APK artifact are independently checked.

### P6 follow-up before broad acceptance
- The current report stores paired draw ID/time, input snapshot ID/fingerprint, scores and diagnostics, but not yet the exact Champion/Challenger Forecast run IDs, forecast receipt SHA-256s, Evaluation IDs and per-target actual evidence SHA-256 map. Add these links before relying on the aggregate report as a full independent replay manifest.
- The paired request currently accepts bootstrap iterations as low as 100 and a test fixture uses 1,000, although the project statistical requirement is a minimum 10,000 iterations for MBB/Stationary Bootstrap. Tighten paired OOS request/report validation to 10,000–100,000 and add rejection coverage below 10,000. The low-iteration direct statistical calculator test is a numerical unit test and is not a production OOS acceptance configuration.
- Report remains `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`; no Champion selection, training or promotion is authorized.

## D5 storage / read-write / migration audit
- Full audit: [LOTOSI_D5_STORAGE_READ_WRITE_MIGRATION_AUDIT_2026-12-06.md](LOTOSI_D5_STORAGE_READ_WRITE_MIGRATION_AUDIT_2026-12-06.md).
- Confirms the typed stores and their `filesDir` paths, AppContainer registrations, Dashboard caller gaps, single authoritative shared Evaluation journal, disabled legacy untyped Feature Artifact writer, backup coverage and restore-to-empty protection.
- Feature Catalog / builder infrastructure exists, but no production semantic formulas/calculators are approved. Do not invent frequency/density/heavy-light/gap feature formulas.
- No device backup was available for this audit; app-private receipt counts and lineage remain UNKNOWN, not zero.
- No in-place migration is implemented or approved. Future migrations require a version-specific decoder/encoder, staging, cross-store reference verification, read-back and retained original backup.

## G3 target-session identity / migration specification
- Specification: [LOTOSI_G3_TARGET_SESSION_IDENTITY_AND_MIGRATION_SPEC_2026-12-06.md](LOTOSI_G3_TARGET_SESSION_IDENTITY_AND_MIGRATION_SPEC_2026-12-06.md).
- It separates pre-draw session identity (product + local date + slot) from actual source draw ID and source-published timestamp.
- Defines versioned Candidate Bank v2, Forecast v3 and OOS Report v2 concepts while preserving Bank v1 / Forecast legacy / Report v1 as immutable legacy fixed-instant records.
- Requires mixed-format rejection, exact session/evidence links, source timestamp inside the policy window and no retroactive freeze.
- This is a design specification only; implementation and tests have not been completed. Do not create new G3 Banks or session-mode Forecasts until the full versioned codec/migration test matrix and exact CI gates pass. Existing legacy receipt inventory and stored OOS action remain available.
- A real G3 OOS run is still blocked on actual device backup receipt inspection and complete, unambiguous, predeclared Forecast/Evaluation coverage.

## Governance and remaining non-phone work
1. Finish P6 report receipt/evidence lineage links and enforce minimum 10,000 bootstrap iterations; test replay, tamper, duplicate and old-format compatibility; pass exact Android CI and Clean Source Guard.
2. Implement the G3 session key and format-specific decoders/encoders, then update Bank creation, pre-draw freeze, Evaluation, Inventory, stored OOS and Report under strict legacy/session format separation.
3. Finish P6 immutable report integration caller and UI only after the repository and lineage contract are accepted; do not fabricate Forecast/Evaluation tracks.
4. Continue D5 semantic catalog and feature-flow audits without registering unapproved production formulas.
5. Complete P7 model-runtime/checkpoint format audit; keep trainer/checkpoint resume disabled.
6. Repository branch protection last verified false. Owner/admin must require Android CI and Clean Source Guard, prohibit force-push and deletion of `main`; current GitHub integration does not expose repository-admin write permission.

## Physical-device-only gates (not performed by repository CI)
- Confirm the accepted APK is installed on Android 11+ without clearing existing data.
- Export the app-private LOTOSI backup and inspect real device receipts, SQLite and evidence references.
- Only then run a real qualifying stored G3 OOS.


---

# CURRENT EXECUTION ADDENDUM — 2026-12-06 — P6 REPORT V2 / P7 AUDIT

## P6 exact receipt lineage and format migration — implementation under CI
- Code commit: `20c3d1a184b572498ce7020cc07d885322ae7c2a`.
- Clean Source Guard #47649178811: SUCCESS on exact code commit.
- Android CI #47649178930: Android 11+ gate and Kotlin Compile PASS; full Unit Tests PASS; Debug APK build and stable signature PASS; Android API 35 SQLite instrumentation still IN PROGRESS at latest check.
- P6 report format v2 stores exact Champion and Challenger Forecast run IDs, Forecast receipt SHA-256s, per-target Evaluation IDs, actual evidence SHA-256 map, evaluation timestamp and deterministic seed.
- P6 report v1 remains decodable and re-encodable using its original byte layout. V2 uses explicit extension bytes; no in-place file rewrite or silent version conversion.
- Paired OOS now rejects bootstrap iteration counts below 10,000 and above 100,000. V1 report validation keeps its legacy minimum; v2 enforces the new production minimum.
- New tests cover v1 byte-stable compatibility, v2 lineage round-trip, exact evaluation/seed references and under-10,000 rejection.
- Do not mark this code accepted or distribute its APK until #47649178930 concludes SUCCESS and its artifact XML/APK are independently checked.

## P7 neural runtime and resume audit
- Audit: [LOTOSI_P7_NEURAL_RUNTIME_CHECKPOINT_RESUME_AUDIT_2026-12-06.md](LOTOSI_P7_NEURAL_RUNTIME_CHECKPOINT_RESUME_AUDIT_2026-12-06.md).
- Confirms the current checkpoint stores opaque bytes, epoch/step, payload hash and dataset/feature lineage; it does not carry a reviewed model decoder, architecture hash or optimizer/scheduler/RNG state.
- The AppContainer trainer is deliberately a stub returning `completed=false`; Dashboard only calls the read-only P9 audit, not `AdmittedNeuralTrainingPipeline.run()`.
- True resume is NOT IMPLEMENTED. The audit lists required architecture, model-specific envelope, explicit resume request, lineage checks and negative-path tests. No training, resume, weight update or Promotion was enabled.
- Clean Source Guard #47649764598: SUCCESS on the P7 audit document commit `320ac41d463078bc55b242eca8379be73292cbc6`.

## Next non-phone tasks
1. Complete Android API 35 instrumentation for P6 v2 and inspect the exact artifact.
2. Add a read-only P6 paired-report inventory panel to Archive so persisted aggregate reports can be reviewed without invoking comparisons or selecting Champion.
3. Add cross-Challenger report validation that requires common per-target snapshot/fingerprint, Champion receipt/evaluation IDs and actual evidence hashes; ensure each Challenger has unique target Forecast/Evaluation IDs.
4. Implement the G3 target-session versioned migration specification under its golden v1/v2/v3 fixtures, then connect Bank creation, pre-draw freeze and exact TRUE Evaluation entry points.
5. Continue P7 only after a model architecture, approved semantic Feature Catalog and trainer implementation exist; keep the executor disabled meanwhile.


---

# EXACT CI ACCEPTANCE — P6 PAIRED REPORT V2 — 2026-12-06

## Code baseline
- Exact code commit: `20c3d1a184b572498ce7020cc07d885322ae7c2a`.
- Android CI [#47649178930](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47649178930): **SUCCESS** on this exact commit.
- Clean Source Guard [#47649178811](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47649178811): **SUCCESS** on the same exact commit.
- All 21 Android CI steps passed, including Android API 30+ minimum platform, approved provider raw-capture/DOM fixture SHA verification, operational source scan, Kotlin Compile, Unit Tests, APK build, stable LOTOSI signing certificate, Android API 35 SQLite instrumentation and artifact upload.

## Independent test/artifact verification
- JUnit XML: **377 Unit Tests + 23 Android API 35 instrumentation = 400/400 PASS**; failures=0, errors=0, skipped=0.
- 56 unit-test XML suites; P6 paired comparison suite: 12/12; Student-t audit suite: 6/6; P6 OOS diagnostics suite: 5/5.
- Artifact: `LOTOSI-Android-CI-Results`, ID `15987982364`, 3,134,282 bytes, 174 ZIP entries, CRC PASS.
- Artifact SHA-256: `4f0851972ce8f31187b475604fa385adeeaf727c54a77b7d2c6db94c44f96601`, independently computed and equal to GitHub artifact digest.
- APK from the exact code commit: 7,778,092 bytes; SHA-256 `afaf17079a1bea4f60c10fc18d671ba0a3c45f2b9e555a3d3c55ab382f9ee373`. CI's stable LOTOSI signing certificate check passed.
- Downloaded artifact ZIP and extracted APK were saved to the working session as `LOTOSI-CI-47649178930.zip` and `LOTOSI-debug-20c3d1a.apk` respectively. The latter is the installable artifact for this accepted code commit.

## P6 report v2 accepted behavior
- Aggregate P6 paired reports are content-addressed and appended atomically, with immutable read-back and semantic duplicate rejection.
- Format v2 binds each target's Champion/Challenger Forecast run ID, Forecast receipt SHA-256, Evaluation receipt ID, actual source-evidence digest map, evaluation timestamp and deterministic seed.
- Format v1 reports remain decodable and re-encodable with the exact legacy byte layout; no existing stored file is rewritten or silently migrated.
- Paired OOS requests require 10,000–100,000 Moving Block Bootstrap iterations. V2 report validation independently enforces the same minimum.
- New tests cover legacy v1 byte stability, v2 reference round-trip, tamper detection, semantic duplicate conflict and below-10,000 rejection.
- This remains a diagnostic/SHADOW comparison; no Champion selection, predictor changes, training, checkpoint resume or Promotion is performed.

## Remaining P6 report hardening
- A further report-level cross-Challenger validator is still required to assert that every Challenger uses exactly the same Champion Forecast/Evaluation reference, actual evidence map, snapshot ID and history fingerprint per target, and that each track has unique Forecast/Evaluation references across target draws. The individual comparator already validates paired source tracks before report creation; the additional report codec check will protect externally decoded or manually constructed report objects.
- Read-only P6 report inventory UI is still not wired. The report repository and compare-and-persist use case are registered in AppContainer but passive.

## Repository and branch state
- Private repository; exactly one branch `main`.
- Current `main` HEAD at the time of this acceptance addendum is documentation-only; code remains at the exact CI-accepted commit above.
- The latest repository tree inventory was 251 entries / 214 blobs, 84 production Kotlin files, 56 unit-test Kotlin files and 8 instrumentation Kotlin files before the new P7/handoff document append.
- Branch protection remains unconfigured at last verified query; repository owner/admin action is still required.


---

# CURRENT VERIFIED ACCEPTANCE — 2026-12-06 — P6 REPORT V2 + ARCHIVE INVENTORY

## Canonical source
- Current code HEAD: `b4509e72aac207372c1efa2f3b1ec8d009320597` — `feat(p6): add read-only paired report inventory to Archive`.
- Repository: private `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`; exactly one branch, `main`.
- Tree inventory at this exact code HEAD: 253 entries / 216 blobs; 85 production Kotlin files, 56 unit-test Kotlin files, 8 Android instrumentation Kotlin files, 31 HANDOFF Markdown files.
- No alternate source tree, side branch or parallel baseline was created.

## Exact CI acceptance on current HEAD
- Android CI [#47651423154](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47651423154): **SUCCESS** on exact HEAD `b4509e72aac207372c1efa2f3b1ec8d009320597`; all 21 main workflow steps passed, including Android API 30+, verified provider capture fixtures, Kotlin compile, Unit Tests, Debug APK, stable signing certificate and Android API 35 SQLite instrumentation.
- Clean Source Guard [#47651423072](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47651423072): **SUCCESS** on the same exact HEAD.
- Independently parsed test XML from artifact `15989155161`: **382 Unit Tests + 23 API 35 instrumentation = 405/405 PASS**; failures=0, errors=0, skipped=0; 56 Unit Test XML suites.
- Focused P6 suites: OOS diagnostics 5/5; paired Champion–Challenger 15/15; Welford/Student-t 6/6.
- Artifact: `LOTOSI-Android-CI-Results`, 3,108,039 bytes, 174 ZIP entries, CRC PASS. Artifact SHA-256 `0e2ac8e7a5394be1c2be85cbdc6387ff6aec828ae5560094c88ed2e014fded63`, matching the GitHub artifact digest.
- APK from this exact HEAD: `outputs/apk/debug/app-debug.apk`, 7,827,008 bytes, SHA-256 `e59b869c64aeb5a967345a8ca5884f5c3743ae5f41a6c2c5f16c4b467bca2bca`. CI's stable LOTOSI signing-certificate verification step passed.
- The downloaded installable artifact is `LOTOSI-debug-b4509e7.apk`; its bytes match the APK extracted from the exact CI artifact.

## P6 paired report v2 — accepted implementation
- Format v2 stores exact per-target Champion/Challenger Forecast run IDs, Forecast receipt SHA-256 values, Evaluation IDs, actual evidence SHA-256 map, evaluation timestamp and deterministic seed.
- Format v1 remains byte-stable and decodable/re-encodable; no in-place rewrite or silent migration is performed.
- Production paired OOS requires 10,000–100,000 Moving Block Bootstrap iterations; v2 report validation independently enforces the minimum.
- Cross-Challenger report validation now requires the same per-target Champion Forecast/Evaluation references, actual evidence map, snapshot ID and history fingerprint; each Challenger has unique per-target Forecast/Evaluation references.
- Archive now has a **read-only P6 paired report inventory**: counts valid/invalid files and displays saved reports/diagnostics. It does not launch a comparison, choose Champion, change weights or start Training/Promotion.
- The exact accepted report remains `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`.

## P7 neural runtime/checkpoint audit
- Full audit: `HANDOFF/LOTOSI_P7_NEURAL_RUNTIME_CHECKPOINT_RESUME_AUDIT_2026-12-06.md`.
- Storage currently holds opaque checkpoint payload bytes, epoch/step, payload hash and feature/snapshot lineage; there is no reviewed model architecture hash, model-specific decoder, optimizer/scheduler/RNG state or executable resume implementation.
- Dashboard calls only the read-only P9 audit. AppContainer training executor deliberately returns `completed=false`.
- True resume is NOT IMPLEMENTED. The trainer, resume, weight updates and Promotion remain DISABLED until a reviewed model architecture, approved semantic Feature Catalog, trainer and complete checkpoint envelope exist.

## Superseded P6 / D5 / G3 status notes
- Earlier portions of this handoff stating P6 report lineage was missing, bootstrap under 10,000 was allowed, cross-Challenger validation was missing, or the Archive inventory was not wired are historical. The implementation and acceptance above supersede those statements.
- D5 storage/read/write/migration audit remains at `HANDOFF/LOTOSI_D5_STORAGE_READ_WRITE_MIGRATION_AUDIT_2026-12-06.md`.
- G3 target-session identity document remains a design specification, not implementation: `HANDOFF/LOTOSI_G3_TARGET_SESSION_IDENTITY_AND_MIGRATION_SPEC_2026-12-06.md`. Current G3 codecs still bind the exact target instant to the configured slot window start. Do not create new session-mode G3 Banks/Forecasts until versioned legacy-compatible implementation and golden tests pass.
- G3 real OOS remains NOT RUN until actual device-private backup receipts can be inspected and complete, unambiguous coverage is present.
- Production feature formulas remain unapproved; no feature formula was invented.
- Branch protection remains an owner/admin task; current integration does not expose repository-admin write permission.

## Next non-phone sequence
1. Implement and test G3 session-key domain contract, then versioned Candidate Bank/Forecast/Evaluation/Inventory/Report codecs with strict v1 legacy preservation and v2/v3 session handling. Do not make mixed-format joins.
2. Add Dashboard actions for explicit G3 Bank declaration, genuinely pre-draw forecast freeze and post-publication exact TRUE Evaluation. All entry points must reuse the existing immutable stores; no second Evaluation journal.
3. Complete migration golden fixtures and fail-closed tests before creating new v2/v3 G3 records.
4. Keep P7 executor disabled until source-backed model architecture, approved Feature Catalog and trainer are supplied.
5. Owner/admin: protect `main`, require Android CI + Clean Source Guard, disable force-push and branch deletion.

## Physical-only gates
- Install the current APK as an update on Android 11+ without clearing app data.
- Export the actual app-private LOTOSI backup, inspect receipts/history/evidence lineage, and verify counts.
- Only then execute a real G3 OOS report from qualifying stored data.


---

# G3 SESSION-BOUND OOS / CI ACCEPTANCE — 2026-12-07

# G3 SESSION-BOUND OOS / CI ACCEPTANCE — 2026-12-07

**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN` (Private)  
**Canonical branch:** `main` only  
**Accepted code commit:** `d922db89725296f96f46add08467f6991edc3929`  
**Timezone:** Asia/Ho_Chi_Minh

## 1. Exact CI evidence

- Android CI [#47682237611](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47682237611): **SUCCESS** on exact commit `d922db89725296f96f46add08467f6991edc3929`.
- Clean Source Guard [#47682237610](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47682237610): **SUCCESS** on the same commit.
- All main Android CI steps 14–21 passed: Android 11+ minimum platform; Kotlin compile; Unit Tests; Debug APK build; stable debug signing certificate; KVM; Android API 35 SQLite instrumentation; artifact upload.
- Independently parsed XML: **398/398 Unit Tests PASS + 23/23 Android API 35 instrumentation PASS = 421/421 PASS**. Failures=0, errors=0, skipped=0. Unit reports contain 57 XML suites.
- GitHub artifact ID: `16001583544`, name `LOTOSI-Android-CI-Results`, size **3,131,767 bytes**, 176 ZIP entries.
- Artifact SHA-256: `75395f7b0ea3de072f3b5cfdcdc55c748ab61a532c1c9df3f65f25930f739b03`; independently calculated and matches GitHub artifact digest. ZIP CRC test: PASS.
- APK extracted from that exact artifact: **7,896,236 bytes**, SHA-256 `8d80fa6d15949bc468f2a3d97c936cb9a64235f430fa794d05a27d210e31dcfe`.
- Installable file: `LOTOSI-debug-d922db8.apk`. CI signing-certificate verification passed.

## 2. Implemented G3 session-bound contracts

The target-session migration specification dated 2026-12-06 is now implemented and CI-accepted:

1. **Pre-draw identity:** `ThreeDigitTargetSessionKey` identifies product + local target date + configured draw slot + SHA-256 session digest. It does not invent the actual draw ID or exact draw timestamp.
2. **Candidate Bank v2:** predeclares an ordered, unique session set and OOS date range derived from local dates. Training freeze must precede the first publication window.
3. **Forecast Receipt v3:** stores the session key, no guessed actual draw ID/time, and a pre-window forecast creation/cutoff. SPECIAL-only and V3.2 SHADOW factories are session-aware.
4. **Evaluation:** continues to use the shared Forecast Evaluation repository. It binds the immutable Forecast v3 receipt to the canonical actual identity only after the actual result exists; actual draw timestamp must fall inside the configured publication window.
5. **Stored OOS:** Bank v2 joins Forecast v3 by exact session key and shared Evaluation receipt by forecast run ID, receipt SHA-256, product/date/slot and actual timestamp. Legacy Bank v1 continues to accept only Forecast v2 fixed-instant receipts. Mixed formats are rejected.
6. **OOS Report v2:** retains both the predeclared session key and the actual published draw ID/timestamp, plus Forecast/Evaluation/evidence lineage. Report v1 keeps its legacy byte layout.
7. **Inventory / Archive:** session-mode target count uses the number of predeclared sessions, not the empty legacy timestamp list. UI displays local date/slot labels and missing/ambiguous session coverage. The OOS action is enabled only when the exact stored receipt coverage qualifies.

Backward-compatibility boundary:
- Candidate Bank v1 remains in its original format.
- Forecast Receipt v2 remains in its original fixed-instant format.
- OOS Report v1 remains in its original format.
- No stored legacy record is rewritten or silently migrated; no mixed-format join is allowed.

## 3. Corrective test history

- Android CI #47681385275 on commit `56919dc7` identified 3 Unit Test failures. The comparator still had a redundant Bank v2 blocker; a legacy-rejection assertion depended on its exact message; the new session OOS integration test did not complete.
- Commit `0c03175fedaa4d286f790580d7b4500227962ee2` removed the redundant comparator guard and preserved the legacy rejection wording.
- The next run identified one remaining fixture problem: the fail-closed “missing Forecast” test evaluated before the bank's OOS end. Commit `d922db89725296f96f46add08467f6991edc3929` moved that fixture evaluation timestamp to after `bank.oosEndAt`, leaving production behavior unchanged.
- Final CI #47682237611 passed all 421 tests and all build/signing/instrumentation gates.

## 4. Source inventory at accepted code HEAD

- Git tree entries: **255**; blob files: **218**.
- Kotlin production files: **86**.
- Kotlin unit-test files: **57**.
- Kotlin instrumentation-test files: **8**.
- GitHub workflow YAML files: **5**.
- Handoff Markdown files before this acceptance document: **31**.
- Canonical branch list: exactly `main`.

## 5. Boundaries — what this acceptance does not claim

- This is software/CI acceptance for the G3 session-key, receipt, OOS and inventory contracts. It does **not** prove a real on-device G3 OOS has been run on the owner's private receipts.
- Device-private Bank/Forecast/Evaluation counts remain **UNKNOWN** until a real app-private backup is exported and inspected.
- Dashboard currently has a read-only G3 inventory and an explicit “Run stored OOS” action. The create-Bank, pre-draw Forecast freeze and post-publication Evaluation use cases are registered in `AppContainer`, but **their UI entry points are not yet wired into DashboardUiEvent/ViewModel/MainActivity**. Do not describe the entire authoring workflow as complete.
- No predictor equation, AI weight, training input, source quorum, provider roster, canonical history or production Training/Promotion behavior was changed or enabled.
- G3 output remains SHADOW/descriptive. OOS report status stays `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`.
- Branch protection has not been newly verified in this acceptance. The owner/admin must protect `main`, require Android CI + Clean Source Guard, and prohibit force-push/deletion.

## 6. Next non-phone work

1. Wire explicit G3 Candidate Bank declaration from approved product/scope/date/session inputs and the current source-defined method families; never invent methods or dates.
2. Wire true pre-draw snapshot + SPECIAL/V3.2 SHADOW Forecast freeze, requiring exact immutable snapshot and cutoff before publication-window open.
3. Wire post-publication Evaluation only from canonical `TRUE` actual records, reusing the shared Evaluation journal and exact evidence lineage.
4. Add read-only G3 OOS Report history to Archive, parallel to the existing P6 report history; no rerun or mutation from the history view.
5. Add end-to-end Dashboard/ViewModel and Android instrumentation acceptance for the new entry points.
6. Keep real-device receipt inspection and real G3 OOS execution as separate physical-device gates.

**Acceptance decision:** G3 session-mode storage, evaluation linkage, stored OOS and report v2 are CI-accepted on `d922db89725296f96f46add08467f6991edc3929`. Dashboard authoring entry points and physical-device validation remain OPEN.

---

# G3 SESSION EVALUATION IDEMPOTENCY — CURRENT STATUS 2026-12-07

- Current source commit: `90ab259eaba2017a26e6d6ae9ef804983f9f9e6f` on canonical `main`.
- Corrected the session Evaluation replay version mismatch: writer persists a scope-qualified version and the G3 session workflow now compares against that exact representation via `G3SessionWorkflowContract.persistedEvaluationVersion(scope)`.
- Regression assertions now verify the stored version and the read-only OOS inventory coverage against the same contract.
- Android CI #47688582171 on the exact commit: Android 11+ gate PASS, Kotlin compile PASS, Unit Tests PASS, Debug APK build PASS, stable debug signing PASS, KVM PASS. Android API 35 SQLite instrumentation was IN PROGRESS at the last check. Do not mark complete until instrumentation and artifact upload PASS.
- Clean Source Guard #47688582184: SUCCESS on exact commit.
- No PR or additional branch. `main` remains the only source tree.
- No predictor, algorithm, weights, training data, provider/quorum, canonical history or production-pipeline changes. AI Training, checkpoint resume and Promotion remain DISABLED.
- Remaining physical gates: install/update on Android 11+ without clearing app data; export and inspect the actual app-private backup/Forecast/Evaluation/evidence receipts; only then run and accept real stored G3 OOS. Current status: NOT RUN / UNKNOWN.

---

# G3 SESSION EVALUATION IDEMPOTENCY — FINAL CI ACCEPTANCE 2026-12-07

- Tested code SHA: `90ab259eaba2017a26e6d6ae9ef804983f9f9e6f`.
- Android CI #47688582171: SUCCESS; all acceptance steps 15–22 PASS.
- XML independently verified: 408 Unit Tests + 23 Android API 35 instrumentation = **431/431 PASS**; failures=0, errors=0, skipped=0; 59 JUnit XML suites.
- Artifact #16004034755: 3,166,948 bytes, 180 ZIP entries, CRC PASS; SHA-256 `6038b7f514a57066baebcc9ae44cd6afa4bc36ee0fa28666758ac1a5149aa9cd`, exact GitHub digest match.
- APK `app-debug.apk`: 7,994,300 bytes; SHA-256 `754a432bd14fa11e05d5112b84af7915744f27d06e54887b362c9e10aa2a483f`.
- Current main HEAD: `dad8d690e5125b02170210d8e87adb3a1c8f1ee6`; Clean Source Guard #47689563174 SUCCESS on this exact HEAD. The Android CI run tests code SHA `90ab259e`; later commits in between are documentation/task-log updates only.
- One branch only (`main`); zero open PRs.
- App-private device backup, actual G3 receipt inventory, install/update acceptance on owner's Android device and real stored G3 OOS remain NOT RUN / UNKNOWN. Do not synthesize or backdate forecasts/actuals. AI Training, checkpoint resume and Promotion remain DISABLED.

### Closeout checkpoint — 2026-12-07

- Canonical HEAD: `94c65bfe9c875997a941d9f3bab4e9f9bd6b0452`; Clean Source Guard #47689715749 SUCCESS on this exact SHA.
- Android CI #47688582171 SUCCESS on tested code SHA `90ab259eaba2017a26e6d6ae9ef804983f9f9e6f`; independently verified 431/431 (408 Unit + 23 Android API 35), no failures/errors/skips.
- Artifact #16004034755: 180 entries, CRC PASS, SHA-256 `6038b7f514a57066baebcc9ae44cd6afa4bc36ee0fa28666758ac1a5149aa9cd` matching GitHub digest. APK SHA-256 `754a432bd14fa11e05d5112b84af7915744f27d06e54887b362c9e10aa2a483f`.
- Current branch inventory: `main` only; open PRs: 0. Tree: 260 entries / 223 blobs / 88 production Kotlin / 59 unit-test Kotlin / 8 instrumentation Kotlin.
- Code commits after tested SHA are only documentation/task-log commits; latest Clean Source Guard passes on the final documentation HEAD.
- Remaining external acceptance: install/update on owner's Android device without clearing data; export actual `LOTOSI_BACKUP_*.zip`; independently inspect app_files/g3-candidate-banks, app_files/g3-top10-forecast-receipts, app_files/forecast-evaluations, app_files/g3-candidate-oos-reports; only execute real stored G3 OOS if complete, unambiguous, prospectively frozen receipts and exact TRUE actual evidence exist. These device data remain UNKNOWN / NOT RUN.
- No synthetic/retroactive forecast or result was created. Predictor, weights, training data and production pipeline unchanged. AI Training, checkpoint resume and Promotion remain DISABLED.


---

## CURRENT VERIFIED UPDATE — 2026-12-07 — GitHub G3 UI/CI audit

- Canonical branch remains `main` only; no open PRs. Latest source-policy run `47690160136` on commit `20375af5ec0b29aa1cfb0fcd759d16f75133f661` completed SUCCESS.
- The earlier G3 handoff gap statement that the dashboard did not invoke Candidate Bank creation, Forecast freeze and Evaluation is superseded by current source: `DashboardScreenRenderer` exposes the workflow controls; `MainActivity` wires callbacks; `DashboardUiEvent` declares intents; `DashboardViewModel` dispatches to existing use cases; `AppContainer` supplies the use cases. This verifies code-level wiring, not real-device execution or receipt presence.
- Android workflow `.github/workflows/main.yml` has a `workflow_dispatch` trigger, but the available GitHub action connection in this session exposes no workflow-dispatch operation. The push-only Clean Source Guard succeeded; Android CI path filters do not run on a change confined to that workflow file. Therefore latest Android CI evidence remains run `47688582171` on code SHA `90ab259eaba2017a26e6d6ae9ef804983f9f9e6f`, independently verified 431/431 PASS (408 unit + 23 API 35 instrumentation).
- Latest logging commit: `2cb91b291b1477644984ff2c9c5b4716a198a8cf` (task log append). No application source changed during this audit.
- Physical device install/update, real app-private backup, actual G3 receipts and real OOS remain UNKNOWN / NOT RUN. No synthetic or retroactive receipt is permitted. AI Training, checkpoint resume and Promotion remain DISABLED.


---

## CURRENT VERIFIED UPDATE — 2026-12-07 — Data pools, algorithm coverage and leakage guard

### Data inventory

- **5 logical pools**, all views over one canonical history; no duplicate draw tables:
  - POWER_POOL / POWER_6_55
  - MEGA_POOL / MEGA_6_45
  - LOTTO_POOL / LOTTO_5_35 (DAY_13 and NIGHT_21 remain separate sessions)
  - THREED_SHARED_POOL / MAX_3D
  - MAX_3D_PRO_POOL / MAX_3D_PRO
- Three A/B/C-enabled pools × three logical subsets = **9 ABC analysis subsets**; these are not separate persisted pools.
- AppContainer wires **14 durable persistence components**, plus one logical pool view and one planned Model Registry. The architecture registry has 16 descriptors total. Actual on-device record/file counts remain UNKNOWN until a fresh app-private backup is inspected.
- Removed unsupported `3D_PLUS` pool alias. It was not a catalog product or valid management route; historical records were not migrated or deleted.

### Corrections accepted into source

- Pool registry/test now requires every catalog product to appear in exactly one pool.
- Architecture topology/test now represents the 14 current durable stores (including the shared Evaluation journal and G3/P6 report stores) and correctly leaves Model Registry unimplemented.
- Snapshot creation now rejects source evidence whose raw observation `retrievedAt` is later than the declared snapshot cutoff. Evidence exactly at cutoff remains valid.
- Regression coverage added for post-cutoff evidence rejection and inclusive cutoff equality.

### Actual algorithm/model state

- Five product-level model IDs are routing metadata, not five active model runtimes.
- Three predictive SHADOW engine families exist: six-number online logistic; 3D V3.2 all-prize; 3D prospective SPECIAL. SPECIAL exposes four candidates (`ALL_HISTORY`, `RECENT_100`, `BLEND_60_40`, `ADAPTIVE`); V3.2 freezes one `ADAPTIVE_FINAL`. Monte Carlo is a random-control baseline, not a predictive learner.
- No dedicated Lotto 5/35 predictor is present. There is no complete production forecast path for all five products.
- Existing chronological replay/adaptive weights are not an end-to-end learner consuming prior immutable Forecast Evaluation receipts. Per-draw evaluation is persisted, but no feedback-replay learner, production neural trainer, actual checkpoint decoder/resume, or Model Registry/Champion activation exists.
- Numeric and G3 per-draw outcomes share one authoritative `forecast-evaluations/` journal. Do not create a second feedback journal; G3 forecast receipts remain a separate typed format because their target/method semantics differ.
- Statistical OOS foundations already include hypergeometric baselines, Moving Block Bootstrap, Newey–West/HAC, Ljung–Box, runs, Holm, Welford/Bessel correction and Student-t diagnostics.

### Exact GitHub validation

- Clean Source Guard #47691520262: **SUCCESS** on code SHA `43b845c97110c33b212094747b2b427c647bc1b8`.
- Android CI #47691520254 on that exact SHA was **IN PROGRESS** at the time of this update: Android 11+ minimum-platform gate PASS; Kotlin compile PASS; Unit Tests running; APK/signing/API 35 instrumentation not yet completed. No overall PASS claim until completed.
- Source tree: 260 entries / 223 blobs / 88 production Kotlin / 59 unit-test Kotlin / 8 instrumentation Kotlin.
- Canonical branch remains `main` only; 0 open PRs.

### Next work sequence

1. Build a read-only feedback replay dataset from the existing shared Evaluation journal joined to exact frozen Forecast receipts and canonical TRUE actuals; enforce hash, identity, provenance, uniqueness and strict-prior cutoff. No duplicate feedback database.
2. Implement a per-product/slot/scope Model Registry and explicit Candidate metadata; keep Lotto's two slots and Max 3D / Max 3D Pro separate.
3. Connect source-backed SHADOW engines to a common evaluation contract only where output semantics match; do not invent six-number ticket construction or mix V3.2 and SPECIAL.
4. Add an approved Lotto 5/35 predictor/baseline before claiming five-product forecast coverage.
5. Define model-specific runtime, typed checkpoint/resume state and controlled Challenger updates only after evaluation gates. AI Training, checkpoint resume and Promotion stay DISABLED.

No predictor formula/weights, training inputs, canonical history, source roster/quorum or production forecast behavior were changed by this update.


## Product identity correction — Max 3D / Max 3D+ — 2026-12-07

- Owner clarification: **MAX 3D and MAX 3D+ are one and the same game**, not two products. `MAX_3D` is the only product ID; the user-facing catalog label is now `Max 3D / Max 3D+`.
- They share exactly one logical data pool `THREED_SHARED_POOL` and one product model route `AI_MAX3D`. The string `3D_PLUS` is not a second catalog product, pool member, model ID, forecast track or training track.
- **Max 3D Pro remains independent**: product `MAX_3D_PRO`, pool `MAX_3D_PRO_POOL`, model route `AI_MAX3D_PRO`. No Max 3D/Max 3D Pro history, feature data, forecast receipts or model state may cross.
- Each actual product retains its own pool + model identity. A plus sign in the Max 3D display name does not create another training track.
- Regression tests now assert the single catalog identity/label, single shared pool, and distinct Max 3D vs Max 3D Pro model/pool routes.
- This is a catalog/routing clarification only. No draw schedule, predictor equation, weights, historical results, training data, source/quorum policy or production training state changed. AI Training, neural checkpoint resume and Promotion remain DISABLED.


## OWNER CORRECTION — LOTTO 5/35 TRAINING SCOPE — 2026-12-07

Lotto 5/35 has one model and one learning stream only: `AI_LOTTO`. The training snapshot and feature schema combine verified DAY_13 and NIGHT_21 results into one chronological stream (`ALL_SESSIONS`). No DAY/NIGHT model, feature partition, weights, checkpoint, Champion or Challenger is permitted. Session labels remain attached to canonical draw identities and forecast targets solely for exact source verification and correct evaluation. See the primary feedback-learning contract and current master status for the authoritative rule.


---

## CURRENT VERIFIED STATE — 2026-12-07 — EXACT MAIN CI #456

**Ngày kiểm tra:** 07/12/2026 (Asia/Ho_Chi_Minh)  
**Repository chuẩn:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Nhánh duy nhất:** `main`  
**Application source HEAD đã kiểm thử:** `0e0343010a03721d6061562b57b5f7a0ec4330bd`  
**Commit message:** `Fix G3 replay fixture nullable count and method label`

### 1. GitHub và CI — bằng chứng mới nhất

- Branch inventory: đúng **01 nhánh `main`**, không có nhánh phụ.
- Open pull requests: **0**.
- `main.protected=false`: Branch Protection/Ruleset **CHƯA BẬT**. Kết nối GitHub hiện tại không có quyền administration để bật hoặc đọc đầy đủ ruleset; cần chủ repository thực hiện trong Settings.
- Android CI [#47723426285 / run #456](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47723426285): **SUCCESS** trên đúng HEAD `0e0343010a03721d6061562b57b5f7a0ec4330bd`.
- Clean Source Guard [#47723426283 / run #698](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47723426283): **SUCCESS** trên cùng HEAD.
- Android CI #456 hoàn tất các cổng: API 30+; Kotlin compile; unit tests; Debug APK; kiểm tra chứng thư ký APK; Android Emulator API 35 SQLite instrumentation; upload artifact.
- Kiểm tra độc lập artifact CI #456: **444/444 unit tests + 23/23 Android API 35 instrumentation = 467/467 PASS**; failures=0, errors=0, skipped=0.
- Artifact ID `16017839448`, 188 ZIP entries, 3,265,779 bytes; ZIP CRC **PASS**; SHA-256 `95b18be247f4f0dd27b69558b1f3343975a04ba441f923bf6a27a16693b56e51`.
- Debug APK: 8,180,092 bytes; SHA-256 `d97ac5c0ca411029a109fa7b33451aaea1bb51d51cb0e76c517e5c511217ee52`. CI step xác minh chứng thư ký ổn định đã SUCCESS.
- Tree tại HEAD được kiểm tra: **270 entries / 233 blobs / 92 Kotlin production / 63 Kotlin unit-test / 8 Kotlin instrumentation / 5 workflow YAML**.
- Clean Source Guard xác nhận khóa quorum chính xác **2/3 trên ba nguồn được duyệt**; standalone scanner quét 181 file; Android CI scan 182 file gồm fixture được trích xuất, kiểm tra 12 archive members. Android CI ghi nhận 11 DOM excerpts từ raw capture đã xác minh SHA-256.

### 2. Lỗi log gần nhất — đã sửa và được CI xác nhận

Android CI #455 trên commit `4ec3f3136496b6b079243f47060cecf0744ea01a` FAILED ở bước biên dịch unit-test do hai lỗi trong `InspectFeedbackReplayDatasetUseCaseTest.kt`:
- Truyền `Int?` vào tham số `Int`.
- Tham chiếu `legacyLabel` không tồn tại.

Commit `0e0343010a03721d6061562b57b5f7a0ec4330bd` sửa fixture nullable count và method label. Android CI #456 chạy lại toàn bộ và PASS 467/467. Không có bằng chứng cho thấy lỗi này đòi hỏi thay đổi predictor hoặc AI weights.

### 3. Đối chiếu tiến độ thật theo P0.2 → P7

| Hạng mục | Trạng thái hiện hành | Ranh giới còn thiếu |
|---|---|---|
| P0.2 — Connection map / duplicate writer | **AUDITED** | Không tìm thấy duplicate active Feature Artifact writer. Writer typed duy nhất là `CreateValidatedFeatureArtifactUseCase`; legacy untyped writer bị vô hiệu hóa. Shared Evaluation journal vẫn là nguồn outcome duy nhất. |
| G1 — Source ingestion / canonical history | **OWNER ACCEPTED DONE** theo hồ sơ 05/12 | Raw capture workflow là bằng chứng nghiên cứu, không phải canonical write. Số lượng dữ liệu app-private chỉ biết sau khi có backup thực tế. |
| P3.1 — Semantic Feature Catalog | **INFRASTRUCTURE PASS / PRODUCTION BLOCKED** | Codec và repository đã có; chưa có semantic definitions/formulas production được duyệt. |
| P3.2 — Deterministic Feature Builder | **ENGINE PASS / PRODUCTION BLOCKED** | Builder, lookback/cutoff, replay determinism và lineage checks đã có; production calculator registry cố ý để trống. |
| P3.3 — Snapshot → Builder → Artifact → Reader | **ORCHESTRATION REGISTERED / FAIL-CLOSED** | Có đường xử lý và read-only inventory trên Archive; không chạy production build khi thiếu catalog/calculators được duyệt. |
| G2 — Six-number | **SHADOW DIAGNOSTIC CONNECTED** cho Mega 6/45 và Power 6/55 | Hiển thị rank điểm số; chưa có ticket-selection policy, Forecast Receipt và exact-target Evaluation caller. Điểm số từng số không phải vé dự báo. |
| G3 — 3D | **SHADOW LIFECYCLE CONNECTED** | Candidate Bank → pre-draw freeze → exact-target evaluation → stored OOS/report. V3.2 và SPECIAL-only là hai scope riêng; Max 3D và Max 3D Pro giữ model/state riêng. OOS vẫn descriptive, không chứng nhận promotion. |
| P4 / ALG-01 | **SOURCE CANDIDATES PORTED TO SHADOW / NOT PRODUCTION-ACCEPTED** | Còn thiếu chứng cứ license/ownership, golden parity đầy đủ và phê duyệt predictor/selection. Chưa có predictor Lotto 5/35. Không được suy diễn công thức từ tên module. |
| P5 — Numeric Forecast / Freeze | **PARTIAL** | Receipt store/freeze contract có; chưa có predictor production và policy tạo/rank/chọn ticket đã được duyệt để cấp receipt. |
| P6 — Evaluation / OOS | **STATISTICAL + EVALUATION FOUNDATION PASS / APP FLOW PARTIAL** | Rolling numeric OOS, baseline và paired comparator có nền tảng; paired comparison chưa có Dashboard execution caller; diagnostics descriptive-only, chưa đủ điều kiện promotion. |
| P7 — Neural Training | **STORAGE + ADMISSION FOUNDATION ONLY** | Executor production vẫn trả `completed=false`; chưa có model runtime, typed checkpoint decoder, resume thực sự, Model Registry/champion approval/rollback. Training/Resume/Promotion vẫn DISABLED. |

### 4. Các điều chỉnh phạm vi phải giữ nguyên

- Năm sản phẩm hiện hành: Power 6/55, Mega 6/45, Lotto 5/35, Max 3D / Max 3D+ (một product ID `MAX_3D`) và Max 3D Pro.
- Lotto 5/35 có hai slot DAY_13 và NIGHT_21 cho identity/evaluation; chỉ **một** model/training stream `AI_LOTTO` và một `LOTTO_POOL` với `ALL_SESSIONS`.
- Max 3D và Max 3D Pro vẫn là hai product/pool/model riêng biệt.
- Ba nguồn và quorum 2/3 không thay đổi. XoSo.xyz chỉ là lịch sử cách ly; không có nguồn bị loại trừ nào được đưa vào vận hành.
- Không có thay đổi predictor formulas, weights, training inputs, canonical history hoặc production training behavior trong lần sửa test G3 này.
- G1 được ghi nhận OWNER ACCEPTED DONE theo audit lịch sử 05/12. Raw capture mới nhất hiện tìm được trong lượt kiểm tra này có ngày 04/12 và được đánh dấu `NOT_APPLIED_RAW_CAPTURE_ONLY`; không dùng nó để tuyên bố có live raw capture mới ngày 07/12.

### 5. Thứ tự hoàn thiện tiếp theo — không lặp việc đã PASS

1. **Governance:** chủ repository bật Branch Protection/Ruleset cho `main`; yêu cầu Android CI và Clean Source Guard; cấm force-push và xóa nhánh.
2. **P4/ALG-01:** hoàn tất source ownership/provenance và golden parity; chỉ duy trì SHADOW cho đến khi predictor và policy được phê duyệt.
3. **P3 activation:** chủ sở hữu/reviewer phải duyệt từng feature definition (formula/version/unit/source/lookback/cutoff/missing-value/bounds); sau đó mới đăng ký calculator đúng formula ID/version và kích hoạt build có read-back. Không tự tạo công thức.
4. **P5/P6 numeric flow:** nối predictor đã duyệt với Forecast Receipt, exact-target evaluation và paired/OOS runner; không tạo journal thứ hai.
5. **G2 ticket contract và Lotto 5/35 predictor:** chỉ triển khai khi có source-backed method/policy được chấp nhận; không biến per-number rank thành ticket bằng phỏng đoán.
6. **P7:** chỉ thiết kế runtime/checkpoint-resume sau khi đã có model architecture, tensor/optimizer/scheduler/RNG state và compatibility contract được duyệt. Giữ executor disabled.
7. **Device data:** khi cần xác nhận dữ liệu thật, xuất backup app-private từ thiết bị và kiểm tra SHA/manifest/SQLite; không suy ra số record từ CI hoặc Git tree.

### 6. Tình trạng thay đổi trong lần cập nhật này

Đây là **handoff/documentation update** sau khi kiểm tra logs và artifacts. Không thay đổi Kotlin, thuật toán, weights, schemas, provider roster, quorum, lịch quay, canonical history hoặc cài đặt Training/Promotion. Android CI #456 là bằng chứng cho application HEAD nêu trên; Clean Source Guard sẽ chạy lại trên commit tài liệu mới. Không tuyên bố toàn dự án production-complete.


---

# CURRENT HANDOFF — P3 CANDIDATE FEATURE IMPLEMENTATION — 2026-12-07

## Exact source and repository state

- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`.
- Canonical branch: `main` only; no side branch was created.
- Exact application source SHA: `e9c4b8e7d48878f83c33873ae0235c3c355af4d9`.
- Tree at that source SHA: **274 entries**; **94 production Kotlin**, **65 unit-test Kotlin**, **8 instrumentation Kotlin**, **5 workflow YAML**.
- Clean Source Guard **#47732788418: SUCCESS** on the exact application source SHA.
- Android CI **#47732788448** is running on that same SHA. Android 11+ gate, Kotlin compile, unit-test step, Debug APK build, stable debug signing verification and KVM setup have passed. API 35 SQLite instrumentation is still running; artifact upload has not completed. Do not reuse the previous CI run's status as acceptance for this SHA.

## P3 implementation

The previous P3 state already contained the schema/snapshot/artifact contracts, deterministic builder, validated artifact read/write and read-only inventory. The gap was the missing standard semantic catalog and candidate calculators. That gap has now been implemented:

1. Five product model streams are represented by seven catalog scopes and **18,612 field definitions**.
2. Numeric feature families are Frequency, adjacent-number Density, Heavy/Light baseline z-score and Gap/Recency, with distinct channel semantics for main numbers, Power special and Lotto bonus.
3. Mega/Power candidates use 3/6/9-month lookbacks; Lotto uses 15/30/60/90-day lookbacks in one ALL_SESSIONS stream.
4. Max 3D and Max 3D Pro have independent product/pool data. Each has separate ALL_PRIZES (20 values per draw) and SPECIAL_ONLY (2 values per draw) schemas/catalogs. Codes retain three-character formatting, including 000.
5. Eight deterministic calculator identities are registered. The builder caches one context per distinct lookback, preserves exact source lineage and rejects future leakage.
6. Semantic catalog codec v2 supports the 3D expanding-prior-history window while preserving v1 read compatibility.
7. Feature dataset/artifact payload limits are aligned at 64 MiB.
8. The first P3 inventory invocation idempotently seeds the seven DRAFT catalogs and inspects them on Dispatchers.IO. Application startup performs no catalog generation or file writes.
9. Tests cover the five product streams, all 3D scopes, feature arithmetic, zero padding, lookback/replay, DRAFT approval boundaries, lazy/idempotent bootstrap and schema/artifact inventory.

## Acceptance boundary

- P3 implementation is complete at **DRAFT / deterministic SHADOW** readiness. The catalog definitions are not owner-approved; each remains DRAFT and BUILD-READY remains false until the owner/reviewer supplies valid approval reference, reviewer and timestamp.
- No predictor algorithm, ensemble weight, canonical draw, training input, source roster, 2-of-3 quorum, schedule or production behavior changed.
- AI training, checkpoint resume, neural promotion and production ranking remain disabled.
- API 35 instrumentation and artifact integrity must still be confirmed from Android CI #47732788448 before recording full CI acceptance.

## Next action

After Android CI #47732788448 completes, inspect the test XML and artifact digest, record the exact unit/instrumentation counts and final result, then preserve the owner/reviewer approval boundary. Do not invent approval evidence or silently promote the candidate catalog.



---

# P4 SOURCE-PARITY CONTINUATION — 2026-12-07

## Current canonical main

- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`.
- Main SHA at this handoff update: `b64e632a27c0d277818993cc9f0a18440bb70b2e`.
- Branch inventory: **main only**.
- Clean Source Guard **#47736179407: SUCCESS** on the exact test commit.
- Android CI **#47736179480** on the exact same SHA: API 30+ platform gate, Kotlin compilation, unit tests, Debug APK build, stable debug signing verification and KVM all PASS. API 35 SQLite instrumentation is still IN PROGRESS at the time of this addendum; artifact XML/counts are not yet accepted.

## P4 work performed

Only two unit-test files changed in `b64e632`; no production scorer or model formula was edited.

- G2 now checks that a 520-draw snapshot gives exactly the same learned weights and number scores as its last 500 draws, enforcing the source-documented replay cap.
- G3 V3.2 now verifies per-draw token de-duplication independent of which token has the duplicate occurrence.
- V3.2 now has direct tests for add-one / +30 adaptive smoothing, the expected-occurrence applicability threshold for Chi-square, the non-uniformity branch and the final empirical-Bayes weighted score.
- SHADOW test inventory: 24 focused methods — G2=5, V3.2=9, prospective SPECIAL=5, Monte Carlo random-control=5.

## P3 final CI closure

P3 source commit `e9c4b8e7d48878f83c33873ae0235c3c355af4d9` completed Android CI **#47732788448: SUCCESS** and Clean Source Guard **#47732788418: SUCCESS**.

Independently inspected Android CI artifact #16022509359:
- **454 unit + 23 Android API 35 instrumentation = 477/477 PASS**.
- Failures 0, errors 0, skipped 0.
- 65 unit XML suites + one instrumentation XML.
- ZIP: 3,266,679 bytes, 192 entries, CRC PASS, SHA-256 `286f789a97e9afc5f629ba673aedc343897d0bb728de169bac9d9d0f32d40fd9`.
- Debug APK: 8,229,872 bytes, SHA-256 `5833e6e063300a46695f448e56cc40be1354368ef06e42faf075283db15bcdd4`.
- These counts belong to P3 source commit `e9c4b8e`, not the newer P4 test-only commit `b64e632`.

## P4 acceptance boundary

P4 remains **SOURCE CANDIDATES PORTED TO SHADOW / NOT PRODUCTION-ACCEPTED**:
- Historical candidate archive SHA and individual source-file SHA values are recorded in P4/G2/G3 audits and in source KDoc.
- The archive audit found no LICENSE/NOTICE/COPYING; source ownership/licensing authorization is therefore NOT ESTABLISHED. Hashes prove source identity, not legal rights. Obtain owner evidence before treating source provenance as cleared for production redistribution.
- G2 emits per-number ranking only; no approved ticket/combination selection policy.
- G3 V3.2 and SPECIAL-only emit distinct Top-10 scopes; neither invents a four-prize/20-token candidate.
- Monte Carlo is a random-control baseline only, not a predictive learner.
- No dedicated source-backed Lotto 5/35 predictor is accepted.
- Historical positional feedback remains blocked until a typed immutable receipt carries exact product, forecast scope, target draw identity and strict-prior chronology.
- Predictor production routing, AI Training, neural checkpoint resume and Promotion remain DISABLED.

The exact P4 test commit must still complete Android API 35 instrumentation and artifact verification. Do not reuse the earlier P3 artifact as evidence for the newer P4 test commit.


---

# P4 SCOPE CLARIFICATION AND CONTINUATION — 2026-12-07

## Owner clarification

LOTOSI is an entertainment/game prediction application. P4 is internal SHADOW engine research and parity verification, not a commercial redistribution release. **Ownership or licensing evidence is not required as a P4 engineering acceptance gate**, and no owner attestation is pending. Historical archive and source-file hashes remain recorded only for reproducibility and provenance.

## Canonical code and test status

- Canonical application branch: `main` only; no side branch created.
- P4 test-only commit: `b64e632a27c0d277818993cc9f0a18440bb70b2e`.
- P4 test scope: 24 focused methods — G2 online logistic 5, G3 V3.2 9, prospective SPECIAL-only 5, Monte Carlo random-control 5.
- Clean Source Guard #47736179407: SUCCESS on the exact P4 test commit.
- Android CI #47736179480: same exact P4 test commit. Android 11+ platform gate, Kotlin compilation, unit-test task, Debug APK build, signing verification and KVM setup: PASS.
- Android API 35 SQLite instrumentation: **PASS**. The workflow and artifact upload completed successfully; the artifact was independently inspected.
- P4 scope audit correction is recorded in docs commits `af5b924974364d93e18d5d42639ccc946cfca183` and `ee11d3dafb6d50493a07fbc1eb7e2f14871f1158`. They remove ownership/licensing as an engineering acceptance gate and separate P4 SHADOW parity from production promotion.

## P4 technical acceptance boundary

P4 is accepted when the four scoped SHADOW engines are deterministic, their 24 targeted source-parity tests pass, Clean Source Guard passes, and Android CI—including API 35 SQLite instrumentation—passes on the exact same source/test commit with reports and artifact integrity verified.

The current P4 code remains SHADOW:
- G2 provides per-number scores, not ticket combinations.
- G3 V3.2 and SPECIAL-only remain separate Top-10 scopes; do not fabricate a four-prize/20-token result.
- Monte Carlo is a random-control baseline, not a predictive learner.
- Lotto 5/35 does not receive the six-number engine; a dedicated Lotto predictor is a separate model scope.
- Positional feedback, ticket selection, production forecast routing, AI Training, checkpoint resume and Promotion are separate milestones and remain disabled/not connected by this P4 test-only commit.

## P4 final CI acceptance — 2026-12-07

- Android CI #47736179480: **SUCCESS** on exact P4 test commit `b64e632a27c0d277818993cc9f0a18440bb70b2e`.
- Clean Source Guard #47736179407: **SUCCESS** on that exact commit.
- Independently verified reports: **459 unit + 23 API 35 instrumentation = 482/482 PASS**; 0 failures, 0 errors, 0 skipped.
- Report inventory: 65 unit XML suites and 1 instrumentation XML.
- All 24 focused source-parity methods passed: G2=5, V3.2=9, SPECIAL-only=5, Monte Carlo random-control=5.
- Artifact ID `16023962250`; ZIP 3,291,365 bytes; 192 entries; CRC PASS; SHA-256 `0382f6acc2a89601e702cfcd349e8e6704ec8eb50406cfbe1a35c2223ed94273`.
- Debug APK 8,229,872 bytes; SHA-256 `6937365511efdf85cf9561c6598b0331de54045c3e419927da9eec1451513b04`.
- GitHub's artifact SHA-256 digest matches the independently calculated ZIP digest.

**P4 is DONE for the SHADOW engine/source-parity milestone.** This is not production predictor activation. The following remain separate scopes: ticket selection/combination, a dedicated Lotto 5/35 predictor, typed positional feedback, production routing, AI Training, checkpoint resume and Promotion. No predictor formula or weight was changed by this P4 test/documentation closure.

The P4 closeout is recorded in the source-port audit and this handoff. No new branch was created.

---

# G2 HOT/COLD WEIGHTED TICKET SELECTOR — 2026-12-07

## Implementation

- Added `app/src/main/java/com/lotosi/app/domain/SixNumberHotColdWeightedTicketSelector.kt`.
- Supports **MEGA_6_45** and **POWER_6_55** only. Power Jackpot 2 special number is not part of the six-main-number ticket selector.
- Existing `SixNumberOnlineLogisticShadowEngine.kt` was not modified. The source-matched G2 model equations, learning rate, L2 term and trained weights are unchanged.
- Heat profile is calculated from the exact validated snapshot (up to its most recent 500 draws):
  - 35% all-history frequency percentile.
  - 45% last-20-draw frequency percentile.
  - 20% recency percentile (shorter gap = hotter).
- Mid-rank percentiles preserve equal signals; a fully tied signal does not create artificial hot/cold ranks.
- Relative heat bands: HOT above 2/3, COLD below 1/3, otherwise NEUTRAL.
- Each generated ticket selects one candidate from each band that exists in the current profile, weighted by the unchanged G2 model score. Remaining positions are sampled from all unselected candidates with the same score-weighted probability. This is **not** a fixed 2-2-2 split.
- Sampling is without replacement within a ticket; identical six-number combinations are not repeated within one generated batch. Different tickets may share individual numbers.
- Random seed is stored in the returned SHADOW result for exact reproduction. The dashboard generates five tickets by default; explicit requests can choose 1–100 tickets.
- The result remains SHADOW-only. It does not freeze a Forecast Receipt, write a production ticket, append Evaluation feedback, persist learned weights or activate AI Training/Promotion.

## Dashboard integration

The existing G2 action now:
1. Creates the same evidence-validated canonical DatasetSnapshot.
2. Runs the unchanged online-logistic scorer.
3. Builds hot/neutral/cold profiles from that snapshot.
4. Generates five reproducible-by-seed weighted six-number tickets.
5. Displays the Top-20 score list, candidate band counts, each ticket's N/T/L labels and score sum, plus the seed/selector version.

## Tests and CI status

- Added 8 selector tests covering Mega/Power schemas, six unique in-range numbers, heat-band representation, deterministic seed replay, different-seed variation, distinct combinations, snapshot identity and invalid score/count rejection.
- Extended the use-case tests with 2 tests for explicit-seed replay and invalid ticket-count rejection; existing checks now verify the five generated six-number tickets for both products.
- Exact current code/test commit: `8c288812bd2fb38923ce26e457d19f611af1b082`.
- Clean Source Guard #47739637155: **SUCCESS** on that exact commit.
- Android CI #47739637113: Android 11+ gate, Kotlin compilation, unit-test task, Debug APK build and stable signing verification: **PASS**. Android API 35 SQLite instrumentation was **IN PROGRESS** when this handoff addendum was written; do not claim complete Android CI or invent final report counts until the workflow and artifact finish.
- Repository remains **one branch: `main`**.

## Acceptance boundary

The selector is an implemented **SHADOW candidate**, not a statistically optimized or production-approved ticket policy. The 35/45/20 heat blend is a versioned initial configuration to evaluate using rolling/OOS evidence. Do not represent HOT as a guarantee of future appearance or COLD as a guarantee of being due. No claim of improved lottery odds is made.


---

# P3.3 CATALOG LOCATION AND CONNECTION CLOSEOUT — 2026-12-07

## Where the catalog lives

The semantic catalog is **not checked in as a static folder in GitHub**. Its deterministic source templates are defined in:

`app/src/main/java/com/lotosi/app/domain/StandardFeatureModelCatalogRegistry.kt`

At runtime, `AppContainer` constructs `FileFeatureSemanticCatalogRepository` with this Android-private directory:

`context.filesDir/feature-catalog/`

Each catalog is stored as an immutable content-addressed file:

`{catalogId SHA-256}.catalog`

The seven catalog scopes contain 18,612 semantic field definitions in total. They are generated and persisted by `SeedStandardFeatureCatalogsUseCase` only when the user invokes **Archive → KIỂM TRA FEATURE STORE (P3)**. This is deliberate: no large catalog generation or disk write runs in Application startup. The action then reads the same repository through `InspectFeatureStoreInventoryUseCase` and displays every catalog, field count, approval count and build readiness.

## P3.3 connection contract

The exact registered orchestration in `AppContainer` is:

`CreateDatasetSnapshotUseCase → CreateSnapshotAndBuildFeatureDatasetUseCase → BuildPersistFeatureDatasetUseCase → DeterministicFeatureDatasetBuilder → CreateValidatedFeatureArtifactUseCase → FileFeatureArtifactRepository → ReadValidatedFeatureDatasetUseCase`

The P3.3 orchestration now depends on the `DatasetSnapshotCreator` contract rather than the concrete snapshot implementation, and has a dedicated end-to-end test for:
- canonical immutable snapshot input;
- deterministic builder execution and same-input replay;
- schema/catalog/calculator matching;
- typed Feature Artifact persistence;
- validated reader read-back of the exact dataset and snapshot lineage;
- DRAFT catalog rejection before artifact persistence.

The seed test now persists and reads back all seven production catalog templates from a real temporary `feature-catalog/` directory, verifies 18,612 definitions and verifies idempotent second seeding (0 new files, 7 identical files).

## Status interpretation

- **P3.3 CONNECTION = PASS** when the device inventory reports 7/7 readable catalogs, 0 unresolved catalog schemas, 8 unique calculator identities, 0 duplicate calculator identities and 0 invalid Feature Artifacts. The dashboard displays the catalog directory and the end-to-end path.
- **P3.1 APPROVAL / production BUILD-READY remains separate.** The seven standard catalog templates remain DRAFT. No owner approval metadata is fabricated. The deterministic end-to-end test uses an isolated test-only approved catalog; production builds continue to fail closed until the catalog definitions receive genuine approval evidence.

This closeout does not activate AI Training, checkpoint resume or Promotion.

---

# P5 G2 SHADOW → FORECAST RECEIPT — FINAL CI ACCEPTANCE — 2026-12-07

- P5 adapter commit ancestry: `0220beb0a00c988916df06132419b35ef1b833dc`, missing-import fix and bounded-fixture test fix culminated in tested commit `cf6da3d59397e90430c6d135d815febb62fb19d8`.
- Android CI #47752110147: **SUCCESS** on exact commit `cf6da3d...`.
- Clean Source Guard #47752110158: **SUCCESS** on the same exact commit.
- Android 11+ gate, Kotlin compilation, unit tests, Debug APK, stable signing, KVM and Android API 35 SQLite instrumentation: all PASS.
- Independently inspected artifact #16029824169: **476 unit + 23 instrumentation = 499/499 PASS**; failures=0, errors=0, skipped=0.
- Test XML inventory: 68 unit suites + 1 instrumentation suite.
- ZIP size: **3,276,265 bytes**; 198 entries; CRC PASS.
- ZIP SHA-256: `e70ea3d0931dca616c1ef1ef007686ab3cc40bc6897f193219bf86eacf7a6e1a`, matching GitHub's artifact digest.
- Debug APK: **8,299,772 bytes**; SHA-256 `90def5df10327345400f19af63ad8588740a1b81244e5827e6cf9876653c95bb`.

P5 is **PASS as a SHADOW forecast-freeze path**. Five G2 hot/cold tickets are bound to an exact pre-draw snapshot/fingerprint and next scheduled target, then written to the existing immutable `forecast-receipts` store. Power 6/55 receipts intentionally predict six main numbers only; Jackpot 2 is null/unpredicted. Canonical actual validation remains strict and still requires the real Jackpot 2. This does not activate production routing.


---

# P6 MATURED FORECAST → CANONICAL TRUE EVALUATION RECONCILIATION — 2026-12-07

## Implemented P6 path

- New `EvaluateMaturedForecastReceiptsUseCase` scans the existing immutable Forecast Receipt journal.
- A receipt is evaluated only after its exact frozen target instant is earlier than the evaluation time.
- It queries the existing canonical pool history using exact pool, product, slot and target instant. Canonical history read rejects non-TRUE or evidence/identity-invalid records.
- It invokes the existing `EvaluateForecastAgainstCanonicalDrawUseCase`, then appends to the existing `forecast-evaluations` journal and verifies read-back.
- It does not create or mutate canonical draw history, reselect tickets, rewrite forecasts, add a second evaluation store, train, tune, or promote.
- Replays detect the same forecast + exact target + evaluation version; the append-only Evaluation repository also independently enforces semantic target uniqueness.
- Future forecasts are skipped; missing actuals remain pending; ambiguous actual rows, non-TRUE/integrity failures and corrupt Evaluation journals are surfaced without scoring.
- Version: `p6-canonical-true-v1`.

## Application trigger and visibility

The ViewModel invokes reconciliation on Archive refresh (including app startup and post-sync archive refresh), serializes concurrent execution, then refreshes the existing read-only Feedback Replay projection. The Archive screen displays the latest counts and marks the reconciliation healthy only when no invalid forecasts, duplicate run IDs, missing actuals, ambiguous actuals, canonical-history rejection or Evaluation-journal/write errors remain. Future targets are counted but are not treated as errors.

## Tests added

- Matured exact canonical TRUE forecast is evaluated and persisted.
- Replaying the same forecast/target/version does not create a second Evaluation.
- Missing canonical actual remains pending and writes nothing.
- Future target is skipped without reading history.
- PENDING/non-TRUE actual is rejected and never scored.

P6 evaluation reconciliation is implemented in this commit. Rolling OOS and paired Champion–Challenger still require sufficient matured evaluation samples and a genuinely distinct, predeclared challenger track. No model promotion is performed.


---

# G0 GOVERNANCE / CURRENT P STATUS — 2026-12-07

## Exact baseline before this update
- Canonical repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`; canonical branch: `main` only.
- Source baseline: `365da2d85b2cd3244859c8dfae4ae4a4e87ba1da` — `feat(p6): inventory persisted numeric forecast tracks`.
- Android CI #47757216977 and Clean Source Guard #47757216961 both report **SUCCESS** on that exact source SHA.
- Branch inventory returned exactly one branch: `main`.

## G0 — changes and remaining administrator action
- Android CI workflow now adds `pull_request: branches: [main]` with no PR path filter, so the check can run for every PR that targets main.
- PR builds check out `github.sha` (the event's exact tested merge SHA), not the moving `main` branch. A shell assertion verifies `git rev-parse HEAD == GITHUB_SHA`.
- Android CI concurrency is scoped by PR number/ref so a PR build does not cancel the main-branch build.
- Clean Source Guard already runs on both `push` and `pull_request`; stable job check names are `android-tests` and `source-policy`.
- Existing Ruleset ID `28757321` is ACTIVE, but its inspected rule set contains only `deletion`, `non_fast_forward` and `update`; no `required_status_checks` rule is present. Its ref include/exclude lists are empty and bypass actors are empty.
- The connected GitHub integration has no administration write/read capability for branch protection/ruleset configuration (the branch-protection endpoint returns HTTP 403); no ruleset mutation endpoint is available through the current connection. Therefore required checks cannot honestly be marked configured by this update.
- **G0 status: PARTIAL.** Workflow prerequisites are prepared; repository owner/admin must update the existing Ruleset to target `refs/heads/main`, require `android-tests` and `source-policy`, and verify a failed check blocks merging. Do not create a second ruleset or branch.

## P0.2 — connection map / duplicate writer audit
- One canonical `ForecastReceiptStore` and one shared `ForecastEvaluationStore` remain registered in `AppContainer`.
- G2/P5 freezes into the existing Forecast Receipt journal; P6/G3 outcomes use the shared Evaluation journal; P6 aggregate comparisons use the separate immutable paired-report journal.
- P6 model-track inventory is read-only and independently revalidates Forecast Receipt, Evaluation Receipt, exact target identity and canonical TRUE evidence before listing a track.
- No second active Feature Artifact writer or duplicate active Evaluation journal was introduced by commit `365da2d85b2cd3244859c8dfae4ae4a4e87ba1da`.
- **P0.2 disposition: AUDITED / no duplicate writer found.** This is a connection audit, not an assertion that every product has production-ready predictors.

## P3 — feature pipeline
- **P3.1:** seven semantic catalog scopes / 18,612 definitions are present. The catalog definitions remain DRAFT; no reviewer approval reference, reviewer identity or approval timestamp has been supplied. Production build readiness stays fail-closed.
- **P3.2:** deterministic feature builder, lookback/cutoff, snapshot lineage and replay tests are implemented. Candidate calculator definitions do not become approved production semantics merely because tests pass.
- **P3.3:** Snapshot → Builder → Artifact Repository → Validated Reader orchestration is registered and has end-to-end test coverage. Runtime catalog seeding remains an explicit Archive action; it does not enable AI Training.
- **P3 status: ENGINE / CONNECTION IMPLEMENTED; PRODUCTION FEATURE BUILD BLOCKED on genuine semantic approval.**

## P4 / ALG-01 — predictor restoration
- Existing source-parity candidate work is accepted for SHADOW engineering only; do not promote it to production.
- The supplied evidence does not establish a production-approved predictor for every product. In particular, no dedicated Lotto 5/35 predictor is accepted.
- No formula, model behavior or weight may be reconstructed from a module name. Keep production predictor routing disabled pending exact source-backed method/policy and acceptance evidence.

## P5–P7
- **P5:** G2 hot/cold SHADOW tickets freeze into the one immutable Forecast Receipt journal. CI acceptance is recorded for #47752110147 / #47752110158; this does not activate production prediction.
- **P6:** matured receipts reconcile only against exact canonical TRUE outcomes. Paired comparison, statistical diagnostics, immutable aggregate report storage and read-only numeric track inventory exist. Commit `365da2d85b2cd3244859c8dfae4ae4a4e87ba1da` added the track inventory; Android CI and Source Guard both PASS. The dashboard currently inventories tracks and reports but does not yet expose an explicit Champion / predeclared Challenger execution action.
- **P7:** checkpoint and training-receipt storage plus admission foundation exist. Production neural runtime, typed checkpoint decoder, optimizer/scheduler/RNG restore and real resume execution are not implemented. Keep training, resume and promotion disabled.

## Next implementation sequence
1. Complete P6 dashboard execution using explicit user-selected Champion and predeclared Challenger track IDs, exact common targets/budget/snapshot/evidence, minimum-sample labeling and immutable report read-back. No automatic model selection.
2. Add focused tests for track selection, mismatched track rejection, incomplete evaluation coverage, OOS chronology and report idempotency; run Android API 30+, unit tests, API 35 instrumentation and Clean Source Guard on the exact commit.
3. Continue P3 only when genuine catalog approval metadata is supplied; continue P4 only with the exact approved source/policy; continue P7 only with a reviewed model-runtime and typed checkpoint-state contract.
4. Owner/admin completes the Ruleset required-check configuration in GitHub Settings. This is the only G0 operation blocked by administration rights.


---

# P6 STORED PAIRED COMPARISON — DASHBOARD EXECUTION — 2026-12-07

## Exact source and CI state
- Canonical source commit: `8811de90180e5a1de8d6d613e5f5c9188acd3ee9`.
- Commit message: `feat(p6): run explicit stored Champion Challenger comparisons`.
- Android CI run [#47758869509](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47758869509): Android 11+ gate, Kotlin compile, unit tests, Debug APK build and stable signing verification **PASS**. Android API 35 SQLite instrumentation was **IN PROGRESS** at this handoff snapshot; full Android CI is not yet accepted.
- Clean Source Guard [#47758869523](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47758869523): **SUCCESS** on the same exact SHA.
- No side branch was created; all application changes are on canonical `main`.

## P6 implementation added
- The Archive now offers explicit Champion selection followed by a multi-select predeclared Challenger family. It does not assign roles or choose a model automatically.
- `InspectP6PairedTrackInventoryUseCase` now exposes exact persisted forecast/evaluation pairs with an evaluation-version-qualified selection identity. It reads the existing immutable Forecast Receipt and shared Evaluation journals only.
- `RunStoredP6PairedOosComparisonUseCase` reloads the inventory at execution time and fails closed on invalid journal entries, absent or incomplete selected tracks, duplicate selections, mixed evaluation versions, product/slot/policy/ticket-budget mismatch, missing pair coverage or OOS chronology violation.
- The existing paired comparator remains responsible for exact target-set, snapshot ID/fingerprint, cutoff, source evidence, canonical TRUE actual, ticket-budget and reproducible-score parity across all selected tracks.
- Successful comparison writes one immutable aggregate paired report to the existing P6 report journal and verifies read-back. Replaying identical bytes is idempotent; a conflicting second report for the same semantic comparison is rejected.
- Report status is always `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`. Fewer than 10 paired target draws remain `INSUFFICIENT_SAMPLE`; no confidence interval/p-value is fabricated. No automatic Champion selection, tuning, weight update, training, checkpoint resume or promotion is performed.

## Focused tests added
- Explicit Champion + Challenger selection persists one descriptive report.
- Replay of the same selection is idempotent.
- Different pre-draw snapshot lineage rejects before report persistence.
- Empty and duplicate Challenger families reject.
- Existing paired comparator tests continue to cover exact target equality, common snapshots/evidence, budgets, score reproduction, family correction and immutable report encoding/read-back.

## G0 current disposition
- Android CI workflow has a Pull Request trigger for every PR targeting `main`, checks out exact `${{ github.sha }}`, asserts checkout SHA equals `GITHUB_SHA`, and isolates concurrency by PR number/ref.
- Source Guard already runs on push and pull_request. Stable checks to configure are `android-tests` and `source-policy`.
- Existing Ruleset ID `28757321` remains ACTIVE but still has only `deletion`, `non_fast_forward`, `update`; there is no `required_status_checks` rule. It has no explicit ref include pattern and no bypass actors.
- The current GitHub connection returns HTTP 403 for branch-protection administration reads and has no ruleset write action. **G0 remains PARTIAL pending repository owner/admin**: edit the existing ruleset to explicitly target `main`, require `android-tests` and `source-policy`, and verify a failing check blocks merge. Do not create another ruleset or branch.


---

# P6 STORED PAIRED COMPARISON — FINAL EXACT-COMMIT CI ACCEPTANCE — 2026-12-07

## Exact code commit and full CI
- Application source commit: `8811de90180e5a1de8d6d613e5f5c9188acd3ee9` — `feat(p6): run explicit stored Champion Challenger comparisons`.
- Android CI [#47758869509](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47758869509): **SUCCESS** on the exact code commit.
- Clean Source Guard [#47758869523](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47758869523): **SUCCESS** on the same exact code commit.
- Android API 30+ verification, Kotlin compile, unit tests, Debug APK, stable debug signing-certificate check, KVM setup, Android API 35 SQLite instrumentation and artifact upload: all **PASS**.
- Independently inspected JUnit XML: **491 unit + 23 Android API 35 instrumentation = 514/514 PASS**; failures=0, errors=0, skipped=0.
- XML inventory: 71 unit XML files + 1 instrumentation XML file (72 XML files total).
- Artifact ID `16033143318`; ZIP size **3,339,777 bytes**; 204 entries; ZIP CRC **PASS**.
- Independently calculated ZIP SHA-256: `a68dfaeaa9469e22f5e758b5804b8abbf8714fccb9647dd4489cc9efc69ccbf0`; matches GitHub artifact digest exactly.
- Debug APK: **8,414,512 bytes**; SHA-256 `c00a00810625af3f03d9639b7e38c8fe18b1e4a0009c3946afb17c0e611116e2`; stable signing-certificate verification **PASS**.

## P6 acceptance boundary
P6 explicit stored-track execution is accepted as an **engineering / SHADOW evaluation path**: the user explicitly selects Champion and predeclared Challenger tracks; persisted forecast/evaluation receipts are reloaded and revalidated; paired reports are immutable and read-back verified; sample insufficiency is surfaced. Reports remain `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`. This does not certify predictive advantage or authorize model promotion.

## Final repository governance snapshot
- Canonical repository remains `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`; exactly one branch: `main`.
- Android CI now runs on PRs targeting `main`, checks out the exact `${{ github.sha }}`, asserts `HEAD == GITHUB_SHA`, and has PR-scoped concurrency.
- Source Guard runs on push and pull_request. Exact stable check names: `android-tests`, `source-policy`.
- Existing Ruleset `28757321` remains ACTIVE but still lacks `required_status_checks`; rules are `deletion`, `non_fast_forward`, `update`. Ref include is not explicitly scoped to `main`; bypass actors empty.
- The current GitHub connection cannot administer the Ruleset (branch-protection administration API returns 403; no Ruleset write action is available). Required checks and explicit `main` scope remain **OWNER/ADMIN ACTION — G0 PARTIAL**. Do not create another ruleset/branch.

---

# CURRENT VERIFIED BASELINE — 2026-12-07 — AFTER G0 AND P3 PARITY MERGE

This addendum is the controlling current-state record. It supersedes earlier statements in this file that G0 is PARTIAL, that G3 session workflow actions are absent from Dashboard, or that session identity uses a guessed exact draw time. Earlier material remains historical context only.

## 1. Canonical source and merge

- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`.
- Canonical branch: `main`.
- Current HEAD: `10910bc2b04d3b5eff4709f52acc549e0c56bbbd`.
- PR #2: [P3 calculator parity and CodeQL gate](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/pull/2) — merged by squash on 2026-12-07 at 07:40:33Z.
- The PR added three independent numerical hand-computed calculator parity tests and `.github/workflows/codeql.yml`. It did not change production calculators, predictor algorithms, scoring weights, training data, canonical draw history, source admission or the training pipeline.
- Repository tree at this HEAD: 288 tree entries / 251 blobs; 179 Kotlin files (99 production, 72 unit-test, 8 Android instrumentation); six workflow files.

## 2. G0 — GOVERNANCE DONE

Existing Ruleset ID `28757321`, name `main`:
- Enforcement: **ACTIVE**.
- Exact target: `refs/heads/main`.
- Required status checks: `android-tests` and `source-policy`.
- Code scanning: CodeQL, high-or-higher security alert threshold and errors alert threshold.
- Deletion and non-fast-forward protection remain active.
- The former `update` / Restrict updates rule was removed so compliant PR merges can update main.
- Bypass actors: empty; current user bypass: never.
- Branch inventory showed `main` protected. A short-lived validation branch remained after PR #2; it is not an accepted baseline and must be deleted after the related maintenance PR is closed.

## 3. Exact post-merge CI evidence

All runs below validate exact main HEAD `10910bc2b04d3b5eff4709f52acc549e0c56bbbd`:
- Android CI [#47773756854](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47773756854): **SUCCESS** — Android 11+ platform gate, Kotlin compile, full unit suite, Debug APK build, signing check, KVM, Android API 35 SQLite instrumentation and artifact upload.
- Clean Source Guard [#47773756820](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47773756820): **SUCCESS** — G0 workflow contract, binary/nested-archive scanner, operational source scan, 2-of-3 quorum lock and reference-ZIP isolation.
- CodeQL [#47773756922](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47773756922): **SUCCESS** — Java/Kotlin advanced analysis, Android Gradle build extraction and upload.

Independent CI artifact inspection:
- Artifact ID: `16040115885`, ZIP size **3,326,336 bytes**, 206 entries, ZIP CRC **PASS**.
- Independently calculated ZIP SHA-256: `a8efbe61659c67126a66c0d33d4f5021bff0d0d50ab1b969207cfbfcf59ed853`.
- Parsed test reports: **495 unit + 23 Android API 35 instrumentation = 518/518 PASS**; failures=0, errors=0, skipped=0.
- JUnit inventory: 72 unit XML suites + 1 instrumentation XML.
- Debug APK: **8,415,984 bytes**. APK build and stable signing-certificate workflow verification passed.

## 4. G3 target-session identity — implementation and Dashboard flow are connected

The 2026-12-06 D5 audit's statements that G3 Candidate Bank declaration, forecast freeze and canonical evaluation had no Dashboard event are **SUPERSEDED** by the current source state.

Current contract:
- `ThreeDigitTargetSessionKey` identifies product + local target date + configured slot only. It deliberately contains no guessed actual draw ID or exact draw timestamp.
- `ThreeDigitTargetSessionKeyCodec` derives the configured publication window and validates forecast freeze strictly before the window opens. Actual source timestamp is accepted only inside that exact local date/slot window.
- Candidate Bank format v2 stores predeclared session keys rather than assumed draw instants.
- G3 Forecast Receipt format v3 stores the session key without invented target draw ID/time. The actual identity and source-published timestamp enter later through canonical TRUE evaluation.
- Stored session-mode OOS requires exact Bank v2 / Forecast v3 session coverage, matching shared Evaluation evidence, valid actual timestamp inside the publication window and immutable report read-back. Session report format v2 is covered by parity tests.
- AppContainer registers create-bank, freeze-session-forecast, evaluate-session-forecast, stored OOS runner and read-only inventories.
- Dashboard event → ViewModel → Archive renderer callbacks are connected for declaration, freeze, canonical TRUE evaluation and stored OOS.
- This is still a **SHADOW evaluation path**. It does not promote G3, enable production routing, train a model or change weights.

Current focused test coverage includes:
- `ThreeDigitTargetSessionKeyTest`: stable product/date/slot identity, 13:00 and 21:00 LOTTO slots, exact publication-window boundaries, strict pre-window freeze, schedule rejection, tamper rejection and millisecond precision.
- `CreateG3SessionCandidateBankUseCaseTest`: configured schedule, scope-specific method families, invalid products/ranges and retroactive declaration rejection.
- `ThreeDigitTopTenForecastUseCaseTest`: Forecast v3 round-trip, no guessed actual identity, valid in-window evaluation and outside-window rejection.
- `ThreeDigitCandidateBankOosComparisonTest`: session Bank v2 → Forecast v3 → shared Evaluation → OOS report v2, exact actual identity, idempotency and missing/ambiguous/corrupt receipt rejection.
- All tests above are included in the successful exact-HEAD Android CI suite.

## 5. P3 disposition — parity tests accepted; production catalog still DRAFT

- Seven product/scope catalogs contain 18,612 definitions and eight calculator identities.
- The three new independent numerical tests in PR #2 cover numeric main channels, Power SPECIAL vs MAIN, Lotto BONUS vs MAIN, 3D ALL_PRIZES vs SPECIAL_ONLY, and zero-padded token `000`.
- Current source and CI establish deterministic implementation/test coverage only.
- All seven catalogs remain **DRAFT**. No reviewer reference, reviewer identity or approval timestamp was supplied. Do not self-approve and do not turn a passing test into production semantic approval.
- Production Feature Store build and AI Training remain blocked until real owner/reviewer approval evidence exists for each catalog scope.

## 6. Other phase disposition

- **G1:** owner-accepted DONE, as recorded in the source-parity audit.
- **P4 / ALG-01:** accepted for source-parity SHADOW calculation only. This does not establish a production predictor for every product; in particular, no dedicated Lotto 5/35 predictor is accepted.
- **P5:** immutable forecast receipt/freeze infrastructure is present for the approved SHADOW scope; no unapproved forecast policy is activated.
- **P6:** explicit stored Champion / predeclared Challenger comparison and immutable descriptive report path exist. Results remain `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`; no automatic Champion, training, weight change or Promotion.
- **P7:** checkpoint/receipt storage, admission boundary and read-only P9 audit exist. There is still no production neural model runtime, typed model-specific checkpoint decoder, optimizer/scheduler/RNG state restore or true resume execution. The AppContainer trainer remains a disabled stub. Training, resume and promotion remain **DISABLED**.

## 7. Next safe work and explicit blockers

1. P3 production readiness requires genuine owner/reviewer approval evidence; engineering must not fabricate it.
2. P7 implementation requires an approved model architecture/runtime and versioned serialization contract, including tensor/state definitions and optimizer/scheduler/RNG requirements. Do not invent those details or reinterpret opaque legacy checkpoint bytes.
3. Maintain G3 session-mode SHADOW evaluation only; do not activate production forecasts or model promotion.
4. Preserve one canonical source baseline: `main`. Keep any validation ref temporary and remove it after merge; never create parallel permanent baselines.

## 8. Invariants preserved by this closeout

No lottery catalog/schedule, source roster, 2-of-3 quorum, canonical history, predictor formula, AI weight, training input, production training runtime or Champion state was changed. No Vietlott source or legacy dependency was added. Android support remains Android 11 / API 30+ only.


# 9. Addendum — P7 storage failure hardening and PR #4 (2026-12-07)

## 9.1 Merge record
- PR #4: [P7 checkpoint/receipt persistence failure regression tests](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/pull/4) — squash-merged on 2026-12-07 at 08:12:03Z.
- Exact main commit: `0de0e160e5d5ca9a6b473d785a7ec21d694dd872`.
- The PR changed one test file only: `app/src/test/java/com/lotosi/app/domain/AdmittedNeuralTrainingPipelineTest.kt`. No production source was changed.

## 9.2 New fail-closed coverage
- `checkpointPersistenceFailureNeverWritesSuccessReceipt`: injected checkpoint append rejection results in `ReceiptRejected`; no Training Receipt is written.
- `receiptPersistenceFailurePreservesVerifiedCheckpointWithoutSuccessReceipt`: injected receipt append rejection results in `ReceiptRejected`; the verified checkpoint is retained with exact run/snapshot/fingerprint/payload lineage, and no receipt is reported.
- These tests complement existing checks for a success response without checkpoint bytes, executor run-ID mismatch, duplicate run IDs, exact snapshot/evidence identity and pre-trainer admission rejection.

## 9.3 Exact PR CI
All three checks passed on exact PR head `e53d2e3a5bce959c983bb0c9ad922f2895a78d5f`:
- Android CI [#47776906627](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47776906627): **SUCCESS**, including Android API 35 SQLite instrumentation and artifact upload.
- Clean Source Guard [#47776906498](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47776906498): **SUCCESS**.
- CodeQL [#47776906532](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47776906532): **SUCCESS**.

Post-merge verification on exact main commit `0de0e160e5d5ca9a6b473d785a7ec21d694dd872` is **complete — all gates PASS**:
- Android CI [#47778181360](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47778181360): **SUCCESS**, including API 30+ platform, Kotlin compile, 497 unit tests, Debug APK, signing, KVM, 23 Android API 35 SQLite instrumentation tests and artifact upload.
- Clean Source Guard [#47778181183](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47778181183): **SUCCESS**.
- CodeQL [#47778181247](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47778181247): **SUCCESS**.

Exact artifact verification:
- Artifact ID `16042161343`, ZIP size **3,341,537 bytes**, 206 members, CRC **PASS**.
- SHA-256 `0560758d3646bd2e33b71487f1d13f4b16ef162c1c1c056fc6eacbd8564e278b`, matching GitHub's digest.
- Unit tests **497/497 PASS** (72 JUnit XML suites); API 35 instrumentation **23/23 PASS**; combined **520/520 PASS**, zero failures/errors/skips.
- Debug APK **8,415,984 bytes**, SHA-256 `f0c3a2dbaaa572e3e50e2afe01d0f23ce845f093789e2272e9016ca1368a82d0`; workflow signing-certificate verification **PASS**.

## 9.4 P7 boundary unchanged
The PR is test-only. It does not implement a neural architecture/runtime, model-specific checkpoint decoder, optimizer/scheduler/RNG restoration, true checkpoint resume or a production training trigger. Opaque checkpoint payloads remain opaque. AppContainer's production trainer remains disabled. AI Training, resume activation and Promotion remain **DISABLED**.

## 9.5 Branch inventory
At this closeout, `main` is the only protected canonical source branch. One unprotected temporary validation ref, `p3/calculator-parity-codeql-gate`, remains at the same commit as `main`; it is not a second baseline and contains no divergent source. No additional branch was created.


# 10. USER DECISION — MANUAL FORECAST / AUTOMATIC LEARNING (2026-12-07)

## 10.1 Required operating behavior
- The user presses **YÊU CẦU DỰ BÁO** only when requesting a forecast before a specific upcoming draw. The request is exact product + slot + target date/draw and must pass the pre-draw cutoff. It creates an immutable, read-back-verified Forecast Receipt.
- LOTOSI must not generate forecasts automatically by schedule, timer, background worker or after training. No request means no forecast receipt and no forecast score for that target.
- After results arrive, all subsequent work must be automatic with no separate manual Evaluate, Analyze, Train, Save Checkpoint or Resume button.

## 10.2 Automatic event chain
Verified canonical actual result (exact product/drawId/drawAt/slot; 2-of-3 TRUE; raw-evidence SHA-256; schema; chronology; reconciliation; admission; canonical read-back)
→ automatic exact-target evaluation when a matching immutable pre-draw Forecast Receipt exists
→ immutable Evaluation Receipt + read-back
→ automatic feedback diagnostics / replay sample
→ automatic approved training-snapshot and Feature Dataset preparation
→ automatic SHADOW Challenger training + immutable Training Receipt/checkpoint, only after approved runtime/catalog/codec gates
→ automatic OOS/baseline validation
→ no automatic Champion promotion and no automatic next forecast. Next forecast still requires the user's explicit request.

A verified actual with no matching Forecast Receipt may enter approved historical training data, but must not be assigned a made-up forecast or evaluation score. Invalid, pending, conflicting, unverified or non-admitted results must never reach the training queue.

## 10.3 Product isolation
- Independent training stream by product.
- LOTTO_5_35 uses one shared `AI_LOTTO` stream across DAY_13 and NIGHT_21, chronologically; exact slot remains attached to each forecast/evaluation.
- MAX_3D and MAX_3D_PRO remain separate streams.
- No cross-product/cross-slot substitution.

## 10.4 Exact source audit — current main (supersedes the historical snapshot below)

At `main` commit `882d9799b24541bba583530566baf98a0588a0b2`:

- PR #7 has added persistent AndroidX WorkManager draw sync and automatic post-sync evaluation. The worker invokes the existing sequential `UpdateAllGamesCoordinator`, then evaluates matured generic Forecast Receipts against exact canonical TRUE results and stored G3 v2 candidate-bank sessions. It does not require the Dashboard to be open.
- PR #8 removed the manual G3 Evaluation event, button and Activity/ViewModel wiring. G3 post-draw evaluation is performed by WorkManager; the evaluation use case remains registered for the worker.
- PR #9 added a manual `RequestForecast(productId, drawSlot)` event and Dashboard action for the two products with an existing G2 six-number SHADOW engine: MEGA_6_45 and POWER_6_55.
- The request captures a millisecond-precision `requestedAt`, resolves the next configured product/slot target in Asia/Ho_Chi_Minh before snapshot creation, and uses that exact request instant as the snapshot cutoff. The immutable target carries product, slot, local target date, scheduled target instant and original request time.
- G2 freeze revalidates the exact target and the scorer/selector/snapshot lineage. If scoring completes at or after the locked target draw instant, the freeze rejects and writes no Forecast Receipt. It never silently moves the request to the following draw.
- The G2 Forecast Receipt remains explicitly SHADOW. The existing G2 scorer and weighted selector were not changed. For Power 6/55, this G2 model supplies six main numbers only and does not invent Jackpot 2.
- MAX_3D and MAX_3D_PRO retain their separate G3 candidate-bank/session SHADOW path. Candidate-bank declaration and pre-draw freeze remain bank/session operations; the manual post-draw Evaluation action was removed. Automatic G3 evaluation is performed after sync by WorkManager.
- LOTTO_5_35 still has no registered predictor. It must not be presented as forecast-capable until an independently approved predictor and matching receipt path exist.
- `InspectFeedbackReplayDatasetUseCase` remains a read-only projection. It does not train a model or alter a forecast.
- `AdmittedNeuralTrainingPipeline` still uses the AppContainer disabled executor stub returning `completed=false`. There is no production neural architecture/runtime, typed model checkpoint decoder, optimizer/scheduler/RNG restoration or true resume execution.
- P3 candidate catalogs remain DRAFT pending genuine owner/reviewer approval and production semantic calculator readiness. Passing deterministic tests does not approve feature semantics.
- No automatic Champion selection/promotion, checkpoint resume or neural training has been enabled.

## 10.5 Current remaining sequence

1. Keep the existing G2 manual request limited to MEGA_6_45 and POWER_6_55 until product-specific forecast engines are source-backed and approved. Do not route LOTTO_5_35, MAX_3D or MAX_3D_PRO into G2.
2. Complete a unified exact-target manual request workflow for the G3 candidate-bank/session path only after its predeclared bank, predictor scope and receipt semantics are reconciled. Preserve the rule that no forecast is generated without explicit user intent.
3. Continue to run automatic result synchronization and exact-target evaluation only behind existing provider provenance, 2-of-3 TRUE, SHA-256, schema, chronology, admission, canonical write/read-back and idempotency gates.
4. Complete automatic feedback diagnostics and approved Feature Dataset preparation as read-only/SHADOW steps first. Do not reinterpret evaluation projection as training.
5. Keep production Feature Store building blocked until semantic catalogs have genuine per-product owner/reviewer approval evidence and exact formula calculators.
6. Keep neural training, checkpoint resume and promotion disabled until a model architecture/runtime, typed tensor/checkpoint envelope, optimizer/scheduler/RNG state contract, lineage validation and complete OOS acceptance suite are approved.
7. Keep Champion replacement approval-gated; never auto-promote and never auto-generate the next forecast after a training cycle.

**Current operating state:** manual G2 forecast request for Mega/Power SHADOW is implemented with immutable request-time target locking; G3 remains a separate candidate-bank SHADOW flow; post-draw sync/evaluation is automatic; neural training/resume/promotion remain DISABLED. No predictor formula, G2 algorithm, model weight, training input, source roster, 2-of-3 quorum, canonical history or production Champion state was changed by PRs #7–#9.

# 11. AUTOMATIC DRAW SYNC + EVALUATION WORKER — IMPLEMENTED IN PR #7 (2026-12-07)

- Added AndroidX WorkManager periodic job `lotosi-automatic-draw-sync-v1`, scheduled once at Application startup with unique-work policy `KEEP`.
- Worker interval: 15 minutes, the WorkManager minimum; actual execution may be deferred by Android battery optimizations and network constraints. It requires a connected network. WorkManager persists its schedule across app restarts and device reboots.
- Each cycle calls the existing app-scoped sequential `UpdateAllGamesCoordinator`; no provider, source, quorum, parser or canonical write path was replaced.
- After a completed sync cycle, the worker automatically evaluates matured generic Forecast Receipts against exact canonical TRUE results and evaluates all stored G3 v2 candidate-bank sessions. It does not require Dashboard to be open or a manual Evaluate action.
- Critical retry fix: a scheduled draw reported `NOT_PUBLISHED` is treated as a point-in-time response. The updater retains the attempt timestamp and existing 60-minute per-target cooldown instead of marking the scheduled date permanently `confirmedNotPublished`. Late publication remains discoverable on a later periodic cycle.
- Duplicate work is controlled by one unique periodic work name; the updater's existing app-scoped Mutex, per-date checkpoint cooldown, immutable receipt identities and evaluator idempotency remain in force.
- Worker does **not** generate forecasts, alter predictor algorithms/weights, start neural training, resume checkpoints or promote a Champion. The next forecast still requires explicit user action.
- Automatic neural training remains disabled: AppContainer still uses the disabled `completed=false` trainer stub, and feature catalogs / model runtime / typed checkpoint-resume contract are not yet approved.
- The 15-minute interval is a best-effort background cadence, not an exact-time guarantee. Android WorkManager defers work according to constraints and system optimizations.


# 12. MANUAL FORECAST REQUEST + IMMUTABLE TARGET LOCK — PR #9 (2026-12-07)

## 12.1 Merge record
- PR #9: [manual G2 forecast request with locked draw target](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/pull/9) — squash-merged on 2026-12-07 at 10:22:02Z.
- Exact PR head: `8b9b54db173179e946ba10dc803e51204d01fbae`.
- Exact main merge commit: `882d9799b24541bba583530566baf98a0588a0b2`.
- Changed 10 files: request event, ViewModel, renderer, Activity wiring, target/freeze adapter, UI target state, domain tests and Dashboard instrumentation. No new source tree or permanent branch was created.

## 12.2 Request-time target contract
- Dashboard exposes **YÊU CẦU DỰ BÁO (SHADOW)** for MEGA_6_45 and POWER_6_55 only.
- The request resolves the next configured draw for the exact product/slot at the original request instant in Asia/Ho_Chi_Minh. That identity is carried unchanged through snapshot creation, scoring and receipt freeze.
- Snapshot cutoff equals the original request time. The freeze validates request time, forecast creation time, target draw time, product/slot schedule, and scorer/selector/snapshot identity.
- Completion at or after the locked draw time is fail-closed: no Forecast Receipt is written and no later target is substituted. The user must make a new explicit request for a later draw.
- The existing G2 scoring and weighted ticket selection logic, versions and weights were not modified. Forecast Receipts created by this path remain G2 SHADOW, not an approved Champion/production forecast.
- Jackpot 2 is not predicted by this six-main-number G2 model. No bonus value is fabricated.

## 12.3 Exact PR validation
All required gates passed on exact PR head `8b9b54db173179e946ba10dc803e51204d01fbae`:
- Android CI [#47798203583](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47798203583): **SUCCESS** — Android 11/API 30+ gate, Kotlin compile, 500 unit tests, Debug APK, stable signing certificate, and Android API 35 instrumentation.
- Clean Source Guard [#47798203732](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47798203732): **SUCCESS**.
- CodeQL [#47798203792](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47798203792): **SUCCESS**.

Exact Android CI artifact:
- Artifact ID `16051050156`, ZIP size **4,110,528 bytes**, **206** entries, ZIP CRC **PASS**.
- ZIP SHA-256 `e090d512bc416164e671a932a5d0d20e0fe06d198f501f23e3010f0dc7d51f4c`, matching GitHub's uploaded artifact digest.
- Unit reports: **500/500 PASS** across 72 JUnit XML suites; failures=0, errors=0, skipped=0.
- API 35 instrumentation: **23/23 PASS**, failures=0, errors=0, skipped=0.
- Debug APK: **10,988,024 bytes**, SHA-256 `16fd9abae7b0a7e3a0228ee890170ed4c7f8e834f23d73e40f94e29240df58de`.
- Shared debug signing certificate verification: **PASS**; actual SHA-256 matched the expected LOTOSI certificate `ec2f5ba8ff2286606a0a242253d1d4c4dc7032a1e7da4153eb6de0996d5d346c`.

## 12.4 Post-merge verification — exact main commit

Main merge commit `882d9799b24541bba583530566baf98a0588a0b2` has now passed all three gates on the exact commit:
- Android CI [#47799420746](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47799420746): **SUCCESS**, including Kotlin compile, **500/500 unit tests**, Debug APK, shared signing certificate verification and **23/23 Android API 35 instrumentation tests**.
- Clean Source Guard [#47799420575](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47799420575): **SUCCESS**.
- CodeQL [#47799420627](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47799420627): **SUCCESS**.

Exact post-merge Android artifact:
- Artifact ID `16049194730`, ZIP size **4,109,976 bytes**, **206** entries, ZIP CRC **PASS**.
- ZIP SHA-256 `62815e5e7a356f7e2f54807f0d54b94bd8e93b68849ecc16ac02b85e7006cfd2`, matching GitHub's upload digest.
- Unit reports: **500/500 PASS** across 72 JUnit XML suites; failures=0, errors=0, skipped=0.
- API 35 instrumentation: **23/23 PASS**, failures=0, errors=0, skipped=0.
- Debug APK: **10,988,024 bytes**, SHA-256 `89de915416d449b7a912ad676e8ab26ca946e82ad375ecb88bd55b118aeedd87`.
- Shared debug signing certificate verification: **PASS**; actual SHA-256 matched `ec2f5ba8ff2286606a0a242253d1d4c4dc7032a1e7da4153eb6de0996d5d346c`.

This closes PR #9's exact-main verification. The PR-head suite and post-merge main suite both passed. No production algorithm, weights, sources, quorum or training input changed.

## 12.5 Remaining no-go boundaries
- G2 manual RequestForecast currently supports only Mega 6/45 and Power 6/55 SHADOW.
- Lotto 5/35 has no registered predictor; G3 Max 3D/Max 3D Pro remain in their separate candidate-bank/session SHADOW flow.
- WorkManager handles result sync and post-sync exact-target evaluation; it does not generate forecasts or start neural training.
- Neural training, checkpoint resume and Champion promotion remain **DISABLED**.
- Android support remains Android 11/API 30+ only. No Vietlott source or legacy dependency was introduced.
