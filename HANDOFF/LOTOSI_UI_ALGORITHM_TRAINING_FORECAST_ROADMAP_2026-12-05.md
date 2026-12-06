# LATEST ACCEPTANCE — FAIL-CLOSED RAW EVIDENCE TEST PASS / D5 PREFLIGHT AUDIT — 2026-12-05

**Current code commit:** `ab526720c236608d6e29efaecb00f5a9080e7031` on the single canonical branch `main`.

## Exact CI acceptance
- Android CI [#47497180717](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47497180717): **SUCCESS** on exact commit `ab526720c236608d6e29efaecb00f5a9080e7031`.
- Source Guard [#47497180684](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47497180684): **SUCCESS** on the same exact commit.
- XML report from artifact #15923391706: **258 unit tests + 19 Android API 35 instrumentation tests = 277/277 PASS**; failures=0, errors=0, skipped=0.
- New regression test `evidenceStorageFailureExcludesSourceAndBlocksCanonicalHistoryAdmission`: PASS. When immutable evidence append fails for the two matching sources, both are excluded from quorum, the run remains PENDING, no evidence ID is admitted, audit records no evidence reference and canonical history writer receives zero calls.
- Existing ManualRefresh negative tests also cover conflict, one-source pending, dissent, missing adapter, malformed Age, chronology/admission rejection, audit persistence failure, wrong draw identity and canonical storage conflict.
- Artifact `LOTOSI-Android-CI-Results`, ID **15923391706**, size **2,672,476 bytes**, SHA-256 `8e8473c1d0f098f3802c928860dbe3ff5eca78987e272b970ba220d90d1fcc10` (matches GitHub artifact digest).
- APK in artifact: **6,844,888 bytes**, SHA-256 `ad34b6f9d46650be950542386910e08bdbe07523ed2f82eac5a470fa3a2f98ca`. It is byte-identical to the previously released backup-export APK; this commit changes only test source.

## G1 status
- Physical backup export and full ZIP/manifest/per-file SHA-256/SQLite/evidence-reference verification: **PASS** (owner file `LOTOSI_BACKUP_20261205_145552.zip`; details are the preceding top-level backup record).
- Automated fail-closed negative-path coverage on this code commit: **PASS**.
- Physical handset is confirmed Samsung Galaxy A12, Android 13 / API 33. The owner-supplied backup manifest reports app version 1.0.1 / versionCode 2, matching the CI APK metadata.
- **G1 remains PARTIAL only for exact installed APK binary identity.** The backup ZIP manifest does not contain the installed APK SHA-256. Do not infer exact binary identity from version metadata alone.
- Windows/ADB identity check:
  1. Enable USB debugging, connect the Galaxy A12 to the Windows PC and approve the computer.
  2. Run `adb devices`, then `adb shell pm path com.lotosi.app`.
  3. Copy the returned path after `package:` (normally the `base.apk` path), then run `adb pull "<returned-path>" LOTOSI-installed.apk`.
  4. Run `certutil -hashfile LOTOSI-installed.apk SHA256`.
  5. Compare the result to `ad34b6f9d46650be950542386910e08bdbe07523ed2f82eac5a470fa3a2f98ca`.
  If it differs, preserve the pulled APK and investigate before claiming device-build identity; do not uninstall or clear app data.
- Physical invalid-provider and injected evidence-store failure cannot be induced safely on the live user's data store without a dedicated test harness. Those negative conditions are currently proved by isolated unit tests and emulator instrumentation, not by destructive handset experiments.

## D5 preflight source audit — no production code changed
The source tree was inspected before any D5 implementation. Current state:
- **Already present:** canonical `DatasetSnapshot` codec and `CreateDatasetSnapshotUseCase`; product/pool/slot-bound, chronologically ordered snapshot; verified canonical rows and raw evidence are re-read and the exact 2-of-3 quorum is independently recomputed.
- **Already present:** append-only content-addressed `FileDatasetSnapshotRepository` and `FileFeatureArtifactRepository`, each with atomic write/read-back integrity validation.
- **Already present:** `FeatureSchemaCodec`, `FeatureDatasetCodec`, schema-bound `FeatureArtifact`, `CreateValidatedFeatureArtifactUseCase` and fail-closed `ReadValidatedFeatureDatasetUseCase`.
- **Temporal gate already present:** target must exist in the source snapshot; feature cutoff is strictly before target draw; every source draw is at/before feature cutoff and before target; sample values must be finite; product, pool and slot must match.
- **Semantic gap confirmed:** `FeatureFieldDefinition` currently contains only `fieldId`; there is no catalog contract yet for business name, mathematical definition/formula, feature version, unit, value type, source, lookback, cutoff policy and null handling. There is also no production deterministic Feature Builder that independently recomputes feature values. The validator currently validates lineage/shape/time, not truthfulness of calculations.
- **Feature Store contents in the owner backup:** no snapshot or feature artifact file existed at export time; no existing feature data is to be assumed.
- **Prospective / Backtest / OOS:** no production app source implementation appeared in the current application tree; the roadmap identifies their read/write-path and validator work as not complete.
- `AppContainer` wires storage and validation use cases but does not connect a feature calculator or active trainer. Neural production training, checkpoint resume and model promotion remain **DISABLED**.

## D5 implementation entry conditions
1. Close G1 exact APK identity by comparing the pulled installed binary SHA-256, or record the mismatch and replace it with an explicitly tested install.
2. Define and review the Feature Catalog semantics before adding any feature formula. Do not infer semantics from field IDs or old forecasts.
3. Implement a deterministic builder only against approved catalog entries; the same snapshot + schema version must yield identical ordered values and fingerprint.
4. Add independent recomputation, missing/invalid/out-of-range, product/slot separation, 3D leading-zero, cutoff/no-future-leakage and corruption/migration tests.
5. Then audit prospective/backtest/OOS schema and read/write paths before adding new repositories or any prediction algorithm.

No predictor algorithm, AI weights, historical/training data, schedule, provider roster, quorum or production pipeline changed. No new branch was created.

---

# PHYSICAL BACKUP EXPORT — VERIFIED FROM OWNER DEVICE — 2026-12-05

**Status:** BACKUP EXPORT PASS / ARCHIVE CONTENT AND DATABASE INTEGRITY VERIFIED. G1 overall remains PARTIALLY ACCEPTED; the remaining negative-path and installed-binary identity checks are not inferred from this ZIP.

## Archive identity
- Owner-supplied file: `LOTOSI_BACKUP_20261205_145552.zip`.
- Size: **497,699 bytes**.
- SHA-256: `27543aeb8d6e2fae3bb3130bbcd838c6be666e9135ece5600b3b70345fab7d7a`.
- ZIP central-directory CRC test: PASS; **21 entries** total.
- Manifest: `backup-manifest.json`, format `LOTOSI_BACKUP`, version 1.
- Manifest creation time: `2026-12-05T07:56:21.146306Z`.
- Application metadata in manifest: version `1.0.1`, versionCode `2`.
- Manifest records **20 content files**, total **2,461,830 bytes**. All 20 entries exist; byte sizes and SHA-256 values all match. No extra/unmanifested files, missing files or unsafe paths.
- Content roots: 18 `app_files` entries, 1 SQLite database, 1 draw-sync SharedPreferences file.

## SQLite and evidence integrity
- Database: `database/lotosi-canonical-history.db`.
- `PRAGMA integrity_check`: **ok**.
- `PRAGMA foreign_key_check`: **no violations**.
- `canonical_draws`: **6 rows**, all status `TRUE`, no duplicate canonical identity.
- Rows by product: LOTTO_5_35 2; MAX_3D 1; MAX_3D_PRO 1; MEGA_6_45 1; POWER_6_55 1.
- `canonical_draw_evidence`: **17 links**.
- `source_reconciliation_audits`: **6 audit attempts**.
- `source_reconciliation_source_audits`: **18 source outcome rows**.
- Evidence files in ZIP: **17**. Every filename's content-address SHA-256 matches its bytes. All 17 canonical evidence references and all 17 audit evidence references resolve to included files; no dangling reference and no unreferenced evidence file.
- Source outcomes: 17 `CAPTURED`; 1 source marked unavailable with publication not confirmed. No missing evidence invented.
- `saved_at_epoch_ms` is NULL for **2 legacy rows**. This preserves the original unknown save time; backup does not fabricate timestamps. The two rows are consistent with the earlier Archive display warning for older Mega/Power history.
- Only `immutable-source-evidence` and `profileInstalled` files existed under app files at backup time. Dataset snapshots, Feature Store artifacts, neural checkpoints and training receipts had no file entries in this archive; this means none were present in `filesDir` at export time, not that empty folders or data were silently represented as populated.
- The APK artifact's accepted SHA-256 remains `ad34b6f9d46650be950542386910e08bdbe07523ed2f82eac5a470fa3a2f98ca`; backup manifest version metadata matches that release's `1.0.1 (2)`. The ZIP itself does not contain the installed APK hash, so exact bit-for-bit identity of the handset's installed binary remains unverified.

## G1 decision
- Physical backup export to a user-provided ZIP: **PASS**.
- ZIP CRC, manifest, all per-file sizes and SHA-256: **PASS**.
- SQLite canonical history, evidence links, audits, foreign keys: **PASS**.
- Overall G1: **PARTIAL** until the required negative-path checks and exact installed APK identity are independently evidenced.
- Do not rewrite the two legacy NULL save timestamps.
- Keep AI production training, checkpoint resume and model promotion DISABLED.
- Next order: G1 negative-path/storage behavior → exact device APK identity if available → then semantic D5 Feature Store and prospective/backtest/OOS audits.

# OPERATIVE STATUS — BACKUP EXPORT IMPLEMENTED / CI ACCEPTED — 2026-12-05

**This block is the current top-priority release record.** Historical phase records below remain preserved. The physical-device export of a backup ZIP is still pending; CI acceptance does not mean the owner's handset has already exported a backup.

## Canonical repository and exact accepted commit
- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN` (Private).
- Branch inventory: one branch only, `main`.
- Backup-export code commit: `c3860af7f8a54df51683fcc062edd94e8d11997e`.
- Android CI [#47494930823](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47494930823): **SUCCESS** on exact commit `c3860af7f8a54df51683fcc062edd94e8d11997e`.
- Source Guard [#47494930805](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47494930805): **SUCCESS** on the same exact commit.
- Substantive Android CI gates: Android API 30+ check, Kotlin compilation, unit tests, Debug APK build, stable LOTOSI debug certificate, emulator KVM, Android API 35 instrumentation, artifact upload — all **PASS**.
- XML test evidence from artifact #15922251687: **257 unit tests + 19 Android API 35 instrumentation tests = 276 PASS; 0 failures, 0 errors, 0 skipped**.
- The 19 instrumentation tests include `sqliteBackupSnapshotContainsCommittedCanonicalRowsEvidenceLinksAndPassesIntegrityCheck`. It verifies the exported SQLite snapshot contains the committed canonical row, its two evidence links, and `PRAGMA integrity_check = ok`.
- Artifact: `LOTOSI-Android-CI-Results`, ID `15922251687`, size **2,707,769 bytes**; ZIP SHA-256 `28944114b57215a74919cb9289c58a31f9beba7a53d474ef3797311929869514`, matching GitHub's artifact digest.
- APK: `outputs/apk/debug/app-debug.apk`; size **6,844,888 bytes**; SHA-256 `ad34b6f9d46650be950542386910e08bdbe07523ed2f82eac5a470fa3a2f98ca`; application version `1.0.1`, versionCode `2`; Debug-signed with the repository-managed LOTOSI debug certificate.
- Source tree at accepted commit: **180 entries**, **53 production Kotlin**, **37 unit-test Kotlin**, **6 Android instrumentation Kotlin**.

## Backup implementation
- Added a single user-initiated `SAO LƯU DỮ LIỆU VÀO ĐIỆN THOẠI` action on the Archive screen.
- Android Storage Access Framework (`CreateDocument`) lets the user select `Download` or another local destination. No broad storage permission and no cloud upload are required.
- Output name: `LOTOSI_BACKUP_yyyyMMdd_HHmmss.zip`.
- Backup contains a consistent SQLite snapshot plus persistent app files (including immutable source evidence, dataset snapshots, Feature Store artifacts, neural checkpoints and training receipts) and the LOTOSI draw-sync checkpoint SharedPreferences file when present.
- `backup-manifest.json` records backup format/version, app version, UTC creation time, file paths, byte sizes and SHA-256 for each content file.
- SQLite snapshot is created from the live database with committed WAL content materialized; it is checked for SQLite integrity before packaging. Original database and persistent files are not modified or deleted.
- Unit tests verify ZIP layout, manifest digests, duplicate/traversal path rejection. Android instrumentation verifies the SQLite snapshot and read-back integrity.
- **Restore/import is not implemented in this change.** The ZIP is an export/backup copy only. Preserve it outside the app's private data area.
- No predictor algorithm/weights, canonical schema meaning, history/training input, provider roster/quorum, draw schedules, production sync admission or AI activation/promotion state changed. Neural production training, checkpoint resume and model promotion remain **DISABLED**.

## Next — physical handset backup verification
The supplied handset screenshots establish a Samsung Galaxy A12 (SM-A127F/DS) running Android 13 / API 33, which meets LOTOSI's API 30+ floor. They also show the earlier installed app's Archive inventory (6 canonical rows, 17 raw evidence files, 6 audit attempts). **They do not establish that the newly built APK above has been installed or that a ZIP backup has been exported.**

1. Install the exact APK identified above without clearing app data or uninstalling the current app first. Confirm the in-app version and use the provided SHA-256 to identify the APK file.
2. Open **Kho dữ liệu** and select **SAO LƯU DỮ LIỆU VÀO ĐIỆN THOẠI**.
3. In Android's save dialog, choose internal storage `Download` and save `LOTOSI_BACKUP_....zip`.
4. Confirm the ZIP appears in `My Files → Downloads` and has a non-zero file size.
5. Verify the ZIP opens, `backup-manifest.json` is present, and every listed content file matches its recorded size and SHA-256. Preserve the archive; do not delete app data.
6. Record a redacted screenshot of the success toast and the saved ZIP in Downloads. Do not include IMEI, phone number or serial number.

After that physical export is verified, continue G1 storage/negative-path acceptance, then the separately sequenced D5 Feature Store and prospective/backtest/OOS audits. Do not activate training/checkpoint resume/model promotion.

**No new branch.** Continue on canonical `main` with expected-HEAD protection.

---

# OPERATIVE STATUS — P1.1 THROUGH P1.5 ACCEPTED / NEXT G1 PHYSICAL ACCEPTANCE — 2026-12-05

**This block is the highest-priority current status.** Older inventory/phase entries below remain historical records where their captured HEADs or statuses are stale. Use this current acceptance ledger whenever they conflict.

## Canonical repository and source tree
- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN` (Private).
- Branch inventory: exactly one branch, `main`; no side branches created.
- Accepted application source HEAD: `6646b60dc24c0603e1886f8848f4eb7c8eb1b73d`.
- Git tree at accepted source HEAD: **177 entries**, **51 production Kotlin**, **36 unit-test Kotlin**, **6 Android instrumentation Kotlin**; tree not truncated.
- Platform gate: Android 11+ / API 30+ only.

## Phase 1 acceptance ledger
| Step | Result | Evidence |
|---|---|---|
| P1.1 | PASS / ACCEPTED | Code `4b7d19107e2ba68f40907b01afb6bc38e8a9d57b`; Android CI #47484732906; Source Guard #47484732890; artifact #15918600965 |
| P1.2 | PASS / ACCEPTED | Code `d4292f769769a065d120a3451726e1625f545003`; Android CI #47488235173; Source Guard #47488235203; artifact #15919148865 |
| P1.3 | PASS / ACCEPTED | Code `c9895f2d6fc2382158c29fa9b63f201ed955583e`; Android CI #47489579501; Source Guard #47489579502; artifact #15920376435 |
| P1.4 | PASS / ACCEPTED | Code `29ffe2de061ac2c1a3e834fe625ec8364f45c65e`; Android CI #47491002026; Source Guard #47491002118; artifact #15920950590 |
| P1.5 | **PASS / ACCEPTED** | Code `6646b60dc24c0603e1886f8848f4eb7c8eb1b73d`; Android CI #47492342225; Source Guard #47492342236; artifact #15921238243 |

### P1.5 exact-commit evidence
- Android CI run [#47492342225](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47492342225): **SUCCESS** on exact source SHA `6646b60...`; all 21 substantive steps passed, including Android API 30+ gate, Kotlin compile, unit tests, Debug APK build, stable LOTOSI signing-certificate check, KVM, Android API 35 SQLite instrumentation and artifact upload.
- Source Guard run [#47492342236](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47492342236): **SUCCESS** on the same exact source SHA. Operational-path exclusion, 2-of-3 quorum and reference-ZIP workflow checks passed.
- Test XML from artifact #15921238243: **255 unit tests PASS + 18 Android API 35 instrumentation tests PASS = 273 PASS; 0 failures, 0 errors, 0 skipped**. This includes the dashboard launch/navigation instrumentation test.
- Artifact: `LOTOSI-Android-CI-Results`, ID `15921238243`, size **2,664,984 bytes**; ZIP SHA-256 `1ab9facc892da793904371467ecb374bea1d3f0d7722f946e2f08a83fdc75119`, matching GitHub artifact digest.
- APK: `outputs/apk/debug/app-debug.apk`, size **6,809,592 bytes**, SHA-256 `8efc8c80a34b493afda9431fbc127f5e84ab1838858449fb0b92f4e6b3ccc968`.
- P1.5 implementation added `DashboardScreenRenderer.kt` and refactored `MainActivity.kt` into a thin lifecycle/ViewModel host. The Deep Navy/Sapphire/Cyan shell includes a Home destination, an Archive destination, one all-games update action, live six-session progress/status mapping, product/session cards and recent canonical archive rows. Displayed metrics/history come from `DashboardUiState`; no prediction/sample numbers were fabricated.
- Updated `DashboardLaunchInstrumentationTest` verifies five products, six independent sessions, one global update action and Home ↔ Archive navigation. It does not invoke live update/refresh actions.
- The initial UI commit had a Kotlin layout-parameter compile failure. The exact repair is included in accepted commit `6646b60...`; the final run above is the only acceptance evidence for P1.5.
- No predictor algorithm, AI weights, canonical schema meaning, historic/training inputs, primary provider roster/quorum, draw schedule, production sync pipeline or AI activation/promotion state changed. Neural production training, checkpoint resume and model promotion remain **DISABLED**.
- **P1.5 is PASS / ACCEPTED.** Phase 1 UI shell gate is closed.

## Next phase — G1 physical-device / live-source acceptance
Proceed with G1; do not treat API 35 emulator CI as a substitute for physical-device acceptance:
1. Install the accepted APK above on an actual Android 11+ device. Record device model, OS/API, app version, APK SHA-256 and install outcome.
2. On-device, exercise the Home/Archive navigation, six separate session rows, archive read/refresh, and the single all-games action.
3. Observe one complete synchronization pass for five products/six sessions. Capture each session's identity, slot, provider outcomes, verification decision, and saved/already-current/pending/conflict/error result.
4. For each admitted result, independently read back the SQLite canonical row, savedAt, immutable evidence references and reconciliation audit. Confirm no pending/conflicting/unverified data entered canonical history.
5. Exercise negative paths where feasible: unavailable provider, dissent, stale/invalid capture, duplicate refresh, storage rejection and retry/cooldown. Preserve fail-closed behavior.
6. Attach redacted screenshots/logs and record evidence hashes. Do not change the freshness cutoff until an explicit policy is approved.
7. Only after G1 is accepted should the project proceed to semantic Feature Store (D5), prospective/backtest/OOS path audit, predictor provenance intake and statistical validation in their documented dependency order. Training/checkpoint resume/promotion remain disabled.

**No branch creation.** Continue only on canonical `main` using expected-HEAD protection. Do not combine G1 with Feature Store, predictor, OOS or trainer changes.


---

# LOTOSI — MASTER PROJECT ROADMAP / LIVE HANDOFF
**Cập nhật:** 05/12/2026 — Asia/Ho_Chi_Minh  
**Tài liệu roadmap chuẩn:** `HANDOFF/LOTOSI_UI_ALGORITHM_TRAINING_FORECAST_ROADMAP_2026-12-05.md`  
**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN` (Private)  
**Canonical branch:** `main` duy nhất  
**HEAD mã ứng dụng tại thời điểm cập nhật:** `9e5dd22722db67c5dc8e8d89c6c279d93338bd04`  
**Nguyên tắc:** Mọi trạng thái phải bám theo commit/CI thực tế; các phần cũ bên dưới được giữ làm lịch sử và chỉ bị thay thế khi addendum này nói rõ.

> Đây là phần điều hành mới nhất và được ưu tiên khi có mâu thuẫn với các ghi chú lịch sử bên dưới. Các handoff tải lên ngày 03/12 là tài liệu lịch sử; không dùng chúng để suy ra cấu hình nguồn/lịch quay hiện hành.

---

## A. Khóa bất biến hiện hành

1. **Một mã nguồn chuẩn:** một repository, một cây ứng dụng, một nhánh `main`; không tạo nhánh hoặc ZIP song song nếu không có yêu cầu/điều kiện kỹ thuật thực sự.
2. **Dự án độc lập LOTOSI — XỔ SỐ KIỂU MỸ:** không có Vietlott ở source, data, fixture, test, URL, CI, canonical history, Feature Store, Backtest/OOS, forecast, training hoặc provenance.
3. **Ba nguồn chính hiện hành:** XSKT.com.vn, Minh Chính, Xổ Số Minh Ngọc (`xosominhngoc.net.vn`). XoSo.xyz đã nghỉ, chỉ còn enum nhận diện lịch sử để đọc dữ liệu cũ; không được tham gia quorum hoặc dữ liệu vận hành.
4. **Quorum khóa 2/3:** đúng hai nguồn độc lập khớp cùng product/draw/date/slot và payload là đủ điều kiện `TRUE`; nguồn thứ ba bất đồng phải được giữ trong audit nhưng không phủ quyết cặp khớp. `TRUE` không tự động đồng nghĩa Training Admission.
5. **Năm sản phẩm / sáu phiên:**

| Product ID | Lịch | Phiên |
|---|---|---|
| `POWER_6_55` | Thứ Ba / Năm / Bảy | EVENING |
| `MAX_3D_PRO` | Thứ Ba / Năm / Bảy | EVENING |
| `MEGA_6_45` | Thứ Tư / Sáu / Chủ Nhật | EVENING |
| `MAX_3D` | Thứ Hai / Tư / Sáu | EVENING |
| `LOTTO_5_35` | Hằng ngày | DAY_13 và NIGHT_21 |

6. **Danh tính kỳ:** product + draw ID + local draw date + draw slot; Lotto DAY_13 và NIGHT_21 là hai kỳ riêng. Giá trị 3D luôn là chuỗi đúng ba ký tự, không bỏ số 0 đầu.
7. **Android API 30+ (Android 11+).** Không đưa Android 10 hoặc thấp hơn vào acceptance.
8. **Không tự ý đổi** thuật toán dự báo, AI weights, canonical schema meaning, dữ liệu lịch sử/training, lịch quay, quorum, nguồn chính hoặc production pipeline.
9. **DISABLED:** Neural/AI production training, checkpoint resume activation và production model promotion. Không thay trạng thái chỉ vì CI hoặc artifact PASS.

Nguồn chính sách bắt buộc: [SOURCE_POLICY.md](../SOURCE_POLICY.md). Những handoff 03/12 ghi XoSo.xyz là nguồn chính đã lỗi thời và bị thay thế bởi chính sách này. Lịch Mega 6/45 hiện hành là Thứ Tư / Sáu / Chủ Nhật; không dùng lịch cũ ở tài liệu 03/12.

## B. Trạng thái repository và CI

### B.1 Inventory được kiểm tra tại HEAD `25d0bd23c40cdc6afd5f790b1614552d2c971d00`

- Git tree: **171 entries**, **134 blobs**.
- Kotlin production: **47**.
- Kotlin unit tests: **34**.
- Kotlin Android instrumentation tests: **6**.
- Branch inventory: chỉ `main`; HEAD `25d0bd23c40cdc6afd5f790b1614552d2c971d00`.
- Đây là inventory tree tại commit P1.2 hiện tại, không phải số lượng của ZIP handoff năm 2023/2024 hoặc bản ZIP tham khảo.

### B.2 P1.1 — đã nghiệm thu

- Commit: `4b7d19107e2ba68f40907b01afb6bc38e8a9d57b`.
- Thực hiện archive overview read UseCase và repository read interfaces; giữ nguyên sort/savedAt/fallback/top-50, catalog counts và storage/audit metrics.
- Source Guard [47484732890](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47484732890): SUCCESS.
- Android CI [47484732906](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47484732906): SUCCESS; Android API 35 SQLite instrumentation và artifact upload đều SUCCESS.
- Artifact `LOTOSI-Android-CI-Results`: ID `15918600965`, **2,655,087 bytes**, chưa hết hạn.
- **Kết luận: P1.1 PASS / ACCEPTED.**

### B.3 P1.2 — sửa lỗi CI; đang chạy xác minh lại

- Commit P1.2 Clock injection: `25d0bd23c40cdc6afd5f790b1614552d2c971d00`.
- Lần Android CI đầu [47485700908](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47485700908): **FAILURE** ở `:app:compileDebugAndroidTestKotlin`; log xác nhận `Unresolved reference 'assertFalse'` trong `DashboardViewModelLifecycleInstrumentationTest.kt:102`.
- Các bước của lần đầu đã PASS: Android API 30+, Kotlin main compile, unit tests, Debug APK và signing certificate. AndroidTest compile/instrumentation chưa chạy được do lỗi import.
- Artifact báo cáo của lần đầu: ID `15917868336`, 2,528,760 bytes; artifact tồn tại nhưng không được coi là build/test acceptance.
- Sửa tối thiểu trực tiếp trên `main`: commit `9e5dd22722db67c5dc8e8d89c6c279d93338bd04`, thêm duy nhất `import org.junit.Assert.assertFalse` vào một file instrumentation; 1 insertion, không đổi logic.
- Clean Source Guard [47486236990](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47486236990): **SUCCESS** trên commit fix `9e5dd227...`.
- Android CI [47486236960](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47486236960): **IN PROGRESS** trên đúng commit fix trong lần cập nhật này; Gradle setup mới bắt đầu, chưa có kết quả compile/unit/APK/API35/artifact.
- Clock injection giữ nguyên: một Clock từ AppContainer → MainActivity → Factory → ViewModel; một instant/phiên dùng lại cho planner + checkpoint; schedule, planner algorithm, 31-day lookback, cooldown 60 phút và NOT_PUBLISHED không đổi.
- Các test mới P1.2 vẫn gồm ba unit tests ranh giới 18:30/cùng instant và lifecycle instrumentation với Clock cố định.
- **Kết luận: P1.2 NOT ACCEPTED** đến khi run `47486236960` PASS toàn bộ, gồm AndroidTest instrumentation API 35 và artifact upload.

### B.4 Kỷ luật CI

- Không commit vào `app/**` khi Android workflow có concurrency `cancel-in-progress: true` đang chạy.
- Tài liệu handoff có thể cập nhật riêng, nhưng không được làm nhiễu mốc code SHA đang được kiểm thử; mọi tài liệu phải chỉ rõ app SHA và documentation SHA.
- Không đánh dấu PASS từ trạng thái in-progress, không lấy PASS của commit cha thay cho commit mới.
- Khi workflow kết thúc: đọc jobs/steps/artifacts; khi fail đọc log và XML test report, sửa nhỏ nhất rồi chạy lại.
- Mỗi hạng mục accepted phải có commit SHA, run IDs, artifact ID/size, số file và số test thay đổi.

## C. Kiến trúc tổng thể

Dùng một kiến trúc thống nhất:
- **L0 Governance / LOTOSI Global Supervisor:** một control plane duy nhất.
- **Bốn peer domains:** DATA_FOUNDATION, FEATURE_ANALYSIS, AI_TRAINING, VALIDATION.
- **L1–L8 là các lớp workflow**, không phải tám Gradle module và không phải tám cấp quản lý:
  - L1 Source Ingestion & Verification.
  - L2 Canonical Data & Snapshots.
  - L3 Semantic Feature Engineering.
  - L4 Prediction Engines.
  - L5 Ensemble / Ranking / Selection.
  - L6 Forecast Freeze / Publication.
  - L7 Evaluation / OOS / diagnostic feedback.
  - L8 Controlled Learning / Model Lifecycle.

Hiện data foundation đã có parser/adapters, 2-of-3 verifier, immutable raw evidence, canonical SQLite, reconciliation audit, product pools, snapshots và admission boundaries. Feature Store, AI Training và Validation vẫn là các domain PARTIAL; không được tuyên bố toàn bộ pipeline AI đã hoàn tất chỉ vì có interface, validator, snapshot, checkpoint hoặc receipt.

## D. Lộ trình thực thi theo thứ tự — cổng nghiệm thu bắt buộc

### PHASE 0 — Governance / Single Source of Truth
**Trạng thái: nền tảng đã có; tiếp tục là gate bắt buộc.**

- Chỉ `main` là canonical.
- Clean Source Guard phải scan operational code/test/config/fixtures/workflows và khóa quorum 2.
- ZIP tham khảo/handoff không được dùng để bootstrap hoặc ghi đè source tree.
- Không cho nguồn đã nghỉ hoặc nguồn bị cấm đi vào runtime/training.
- Giữ cấu trúc một Supervisor + bốn peer domains; L0–L8 chỉ là workflow.
- Mỗi lần sửa phải khóa expected HEAD và kiểm tra lại HEAD trước khi ref update.

**Exit:** source guard PASS; exact branch/HEAD verified; không có nguồn cấm ở operational paths.

### PHASE 1 — P1 Architecture / MainActivity responsibility reduction
**Trạng thái: P1.1 PASS; P1.2 đang kiểm thử; P1.3–P1.5 chưa mở.**

| Step | Scope | Không được thay đổi | Exit criteria |
|---|---|---|---|
| P1.1 | Archive overview UseCase + read interfaces | schema/write behavior/sort/savedAt/storage meaning | PASS trên exact-head CI — đã đạt |
| P1.2 | Explicit Clock injection cho sync-date planner | date-selection algorithm, schedules, 31-day lookback, cooldown, checkpoints | unit + API 35 instrumentation + Source Guard + artifact PASS |
| P1.3 | Tách tuần tự sáu session updater thành app-scoped coordinator/UseCase; explicit progress/cancel/recovery | discovery frontier, 2/3, retry, source captures reuse, persistence ordering | coordinator unit/instrumentation tests chứng minh 6 session, cancellation, recovery, no duplicate work |
| P1.4 | Giảm DashboardViewModel thành state observation/event dispatch; MainActivity vẫn là UI host | UI state semantics và hành vi đã nghiệm thu | constructor/call graph/test seams rõ ràng; full regression PASS |
| P1.5 | Deep Navy/Sapphire UI shell theo mockup đã duyệt | không dùng dữ liệu giả; không đưa nghiệp vụ vào UI | screen shell responsive; mọi số liệu từ state/repository thật; instrumentation UI PASS |

**Thứ tự:** không bắt đầu P1.3 trước khi P1.2 accepted; không bắt đầu P1.4 trước P1.3; không mở UI polish P1.5 trước khi trách nhiệm state/event đã ổn định.

### PHASE 2 — G1 Physical-device / Live source acceptance
**Trạng thái: PARTIALLY EXECUTED theo handoff vật lý ngày 05/12; chưa nghiệm thu đầy đủ.**

- Cài đúng APK CI đã chấp nhận trên thiết bị Android 11+; ghi model, Android API, version và APK SHA-256.
- Thực hiện một lần cập nhật quan sát đủ năm sản phẩm/sáu phiên; ghi draw identity/date/slot và outcome từng nguồn.
- Cho từng capture: exact URL, HTTP status, response metadata (Age/Date/ETag/Last-Modified nếu có), retrieval time, parser version, raw-body SHA-256.
- Kiểm tra các ca positive: hai nguồn khớp + nguồn thứ ba unavailable; hai nguồn khớp + nguồn thứ ba dissent.
- Kiểm tra negative: không đủ cặp, payload/identity/slot sai, stale/invalid, malformed Age, chronology fail, duplicate refresh, existing-row conflict, storage failure.
- Đọc lại canonical SQLite row, savedAt, evidence record, audit record và count trước/sau. Không lấy screenshot UI thay thế read-back.
- Chưa có ngưỡng Age tối đa được phê duyệt; không tự đặt cutoff. Missing Age là missing metadata, không phải Age=0.
- Emulator API 35 PASS không thay thế nghiệm thu vật lý.

**Exit:** toàn bộ sáu phiên có bằng chứng vật lý, persistence/read-back và negative-path fail-closed; không có dữ liệu chưa xác minh lọt vào canonical history.

### PHASE 3 — D5 Semantic Feature Store
**Trạng thái: PARTIAL; validator/boundary có, semantic builder còn thiếu.**

- Chốt Feature Catalog: ID, tên nghiệp vụ, định nghĩa toán học, version, unit, type, source, lookback, cutoff và null handling.
- Tách feature semantics theo product; không trộn sample space/payload giữa các trò. Riêng Lotto 5/35, một Feature Dataset/schema thống nhất phải kết hợp cả DAY_13 và NIGHT_21 theo chronology; không chia feature/model state theo phiên. Mỗi sample vẫn giữ drawSlot gốc trong target/source identity để ngăn leakage và chấm đúng kỳ.
- Xây deterministic Feature Builder từ snapshot bất biến; cùng snapshot + schema version phải tạo đúng cùng vector và fingerprint.
- Các candidate như frequency, recency, gap, density, heavy/light chỉ là feature/hypothesis cần kiểm định, không được coi là quy luật dự báo đã chứng minh.
- Mọi sample phải giữ source draw lineage, target identity, feature cutoff và time ordering; tuyệt đối không đọc draw sau target.
- Thêm independent recomputation tests và tests cho missing/invalid/out-of-range/leading-zero 3D values.
- Snapshot không phải checkpoint; Feature Store không được trộn với model weights.

**Exit:** semantic catalog/version + builder + deterministic values + lineage/cutoff + schema migration/read-back tests PASS.

### PHASE 4 — D5 Data path: Prospective / Backtest / OOS
**Trạng thái: NOT COMPLETE / cần triển khai có kiểm soát.**

- Kiểm tra schema/data path hiện hữu của Prospective Forecast, Backtest Audit và OOS trước khi thêm repository mới.
- Lập read/write matrix giữa MainActivity, ViewModel, UseCase, Repository, SQLite và các file stores.
- Xác định một canonical writer cho từng loại record; không tạo hai nơi cùng ghi một meaning.
- Tách rõ Forecast Receipt, Evaluation Receipt, Training Receipt, P9 Audit, Dataset Snapshot, Feature Artifact và Neural Checkpoint.
- Mỗi loại có identity/idempotency, append-only/correction semantics, version, digest, lineage và recovery behavior.
- Nếu cần migration, phải chứng minh mapping cũ → mới, giữ bản gốc, backup, rollback và kiểm thử không mất dữ liệu.

**Exit:** một read/write path; schema/version contract rõ; duplicate/conflict/corruption/migration/no-future-leakage tests PASS.

### PHASE 5 — ALG-01 Historical predictor source intake
**Trạng thái: BLOCKED / NOT RUN.**

- Hai ZIP handoff 03/12 mà người dùng tải lên chỉ chứa Markdown; không chứa source Kotlin của predictor.
- Gói Android CI chứa APK/report, không phải source archive thuật toán.
- Git tree hiện không có production predictor/forecast engine/backtest evaluator đủ để phục hồi formulas.
- Phải nhận đúng source archive lịch sử hoặc exact Git commit có source và provenance. Không suy ra công thức từ tên candidate, không viết lại theo trí nhớ, không merge archive nguyên gói.
- Khi có source: inventory module/file, license/provenance, dependencies, prohibited-source scan, test/data fixtures; xác minh formula và semantics độc lập.

**Exit:** source provenance + dependency audit + exclusion scan + manifest; không có module chưa kiểm chứng đi vào production.

### PHASE 6 — ALG-02 / ALG-03 SHADOW predictors
**Trạng thái: BLOCKED theo PHASE 5.**

- 6 số: Power 6/55, Mega 6/45; Lotto 5/35 có 5 số chính + bonus tách riêng.
- 3D: Max 3D và Max 3D Pro là hai model/data track riêng; mọi số 3 chữ số là String, giữ số 0 đầu.
- Candidate chỉ chạy SHADOW, không ghi đè weights hoặc production output.
- Golden parity/replay: kết quả trên cùng input/parameters phải tái lập.
- So sánh với exact null/random baseline với cùng ticket budget.
- Không kết luận tốt hơn random chỉ từ tần suất hoặc vài kỳ trúng.

**Exit:** parity, deterministic replay, source exclusion, no leakage, independent baseline PASS trên cùng tập target.

### PHASE 7 — STAT-01 Statistical validation toolkit
**Trạng thái: TODO / chưa được coi là đã chạy.**

Bắt buộc triển khai và kiểm thử riêng:
1. Exact hypergeometric distribution cho 6/45, 6/55, 5/35; multivariate/joint null cho bonus/special đúng sample space.
2. Monte Carlo/Welford online mean-variance với Bessel correction (n-1).
3. Student-t critical values và confidence intervals.
4. Bootstrap tối thiểu **10.000 iterations**; ưu tiên Moving Block hoặc Stationary Bootstrap khi phụ thuộc chuỗi thời gian.
5. Chi-square Goodness-of-Fit với expected-cell assumptions/combining rules hợp lệ.
6. Runs test hoặc Ljung–Box cho autocorrelation.
7. Multiple-testing correction: Holm/Bonferroni và/hoặc Benjamini–Hochberg tùy hypothesis family đã khai báo.
8. Diebold–Mariano với HAC/Newey–West variance cho so sánh forecast loss.
9. Stability theo cửa sổ, product, slot và time regime; report sample size, null, assumptions, uncertainty, effect size.

Các phép kiểm định này chỉ đánh giá; không tự động cập nhật predictor weights.

**Exit:** independent tests, calibrated null, known-case fixtures, reproducible reports và no-look-ahead PASS.

### PHASE 8 — Forecast Receipt + Forecast Evaluation
**Trạng thái: CONTRACT DOCUMENTED / production NOT IMPLEMENTED.**

- Trước giờ quay, phát hành immutable Forecast Receipt với forecastRunId, product/slot, exact next target identity, createdAt, input cutoff, snapshot/fingerprint, feature schema, predictor/model version, ordered candidates, ticket budget, seed/config và content hash.
- Bắt buộc `inputCutoffAt <= forecastCreatedAt < targetDrawAt`; sau khi target đã quay không được sửa nội dung forecast.
- Chỉ chấm khi actual result đúng target đã qua 2/3, evidence, chronology và canonical admission/read-back.
- Power/Mega: số chính 0–6 hit; Power special riêng. Lotto: số chính 0–5; bonus riêng. 3D: exact token/prize group và leading-zero integrity.
- Baseline công bằng phải dùng cùng target set, ticket budget và quy tắc; so sánh hypergeometric/uniform exact.
- Forecast Evaluation và historical pairwise A/B/C/SPECIAL là hai subsystem riêng; không dùng nhãn A/B/C để chấm forecast.
- Evaluation Receipt append-only; rerun identical idempotent; corrected actual result tạo correction/audit mới, không sửa forecast cũ.

**Exit:** freeze-before-draw, correct next target, idempotency, exact score recomputation, baseline and no-future-leakage tests PASS.

### PHASE 9 — Rolling Backtest / OOS / Feedback
**Trạng thái: CONTRACT DOCUMENTED / production NOT IMPLEMENTED.**

- Walk-forward/rolling-origin; mỗi fold chỉ dùng dữ liệu đã có trước target.
- Train/validation/OOS chia theo thời gian; untouched OOS không được dùng điều chỉnh feature/weight/cửa sổ rồi tiếp tục gọi là OOS.
- Tất cả candidate so sánh trên cùng target dates và budget.
- Self-score từng forecast đã freeze; lưu hit, false positive, missed actual, rank, budget, feature vector at cutoff và baseline delta.
- Phân tích frequency/density/heavy-light/gap như giả thuyết được kiểm tra qua nhiều kỳ; không kết luận nhân quả từ một kỳ.
- Báo cáo coverage, missing/invalid targets, confidence interval, corrected p-values, stability và baseline delta.

**Exit:** independent replay, untouched OOS, fair baseline, uncertainty and multiple-test reporting PASS.

### PHASE 10 — TRAIN-01 / TRAIN-02 Controlled SHADOW Learning
**Trạng thái: BLOCKED / production trainer DISABLED.**

Chỉ mở sau PHASE 2, 3, 7, 8 và 9 đạt cổng liên quan:
- Admission chỉ lấy verified canonical history + valid raw evidence + immutable snapshot.
- Feature builder versioned và no-leakage.
- Temporal train/validation/OOS splits.
- Trainer chạy SHADOW; log model/version, hyperparameters, seed, dataset/fingerprint, feature schema, metrics và run ID.
- Neural Checkpoint read-back digest + model compatibility + deterministic resume test.
- Training Receipt liên kết chính xác Pipeline Run ID, checkpoint, snapshot, feature artifact và model version.
- P9 chỉ audit/read; không tự train/activate.
- Model Registry phải versioned và có rollback metadata.
- Không gọi executor stub hiện tại là trainer production.

**Exit:** shadow run repeatable, receipt/ checkpoint lineage, exact resume, corruption/conflict rejection và OOS quality gates PASS; vẫn cần phê duyệt riêng trước production activation.

### PHASE 11 — Champion / Challenger / Promotion / Release
**Trạng thái: SPECIFIED / production promotion DISABLED.**

- Một Champion cho mỗi product training stream; Lotto 5/35 có một Champion/Challenger stream duy nhất cho cả hai phiên. Challengers chạy SHADOW.
- Chỉ thay Champion sau rolling validation + untouched OOS + baseline comparison + uncertainty/multiple-testing + minimum evidence thresholds và phê duyệt riêng.
- Nếu không có ứng viên vượt baseline robust: `BASELINE ONLY / NO QUALIFIED CHAMPION`.
- Giữ champion version/config/weights/snapshot/OOS receipt/approval/rollback.
- Release chỉ dùng artifact ký đúng certificate, Android API 30+, full CI, source guard, APK hash và physical acceptance tương ứng.
- Không tự promote model vì điểm lịch sử cao hoặc một vài kỳ trúng.

**Exit:** all quality/integrity/OOS gates PASS, rollback tested, explicit owner approval. Cho đến lúc đó Training activation, checkpoint resume activation và Promotion vẫn DISABLED.

## E. UI / màn hình nghiệp vụ — roadmap giao diện

1. **Home / Dashboard:** một nút cập nhật tất cả, tiến độ 6 phiên, trạng thái từng nguồn, lưu mới/đã có/chờ/conflict/lỗi; tất cả từ data thật.
2. **Data Archive:** Tổng quan, canonical history, raw evidence inventory, reconciliation/audit; lịch sử sort theo savedAt với fallback lịch sử đã khóa.
3. **Historical Match Analytics:** A/B/C/SPECIAL là so sánh cặp lịch sử, không phải forecast. Theo correction hiện hành: A=đúng 3 common main numbers; B=4; C=5; SPECIAL=6 cho Mega/Power; Lotto 5/35 exact 5/5 nằm C. Main-only comparison; bonus tách riêng. Tuy nhiên pair enumeration, canonical reference identity và SPECIAL query/UI còn backlog; không được tuyên bố full feature đã hoàn tất.
4. **Max 3D / Max 3D Pro:** hai vùng độc lập, giữ token ba ký tự, prize group và model/state riêng.
5. **Forecast:** màn hình phát hành forecast đã freeze, target next draw, ticket budget, model version; không hiển thị nếu engine chưa triển khai.
6. **Forecast Evaluation:** bảng tự chấm, hits/misses, baseline delta, history, WAITING/BLOCKED; không gộp chung A/B/C.
7. **Design system:** Deep Navy/Sapphire/Cyan, typography rõ, trạng thái màu có ý nghĩa; không dùng mock data.

UI shell P1.5 không được đi trước state/business layer. Các màn hình Forecast/Evaluation không hiển thị số liệu giả khi subsystem chưa hoạt động.

## F. Nghiệm thu / bàn giao chuẩn

Mỗi phase:
- Xác nhận canonical HEAD và branch inventory trước khi sửa.
- Ghi baseline, mục tiêu, file list và invariants bị khóa.
- Chỉ sửa phần đúng scope; không gộp file nếu semantic chưa chứng minh tương đương.
- Thống kê tracked files, Kotlin production, unit tests, AndroidTest.
- Chạy Source Guard, API30+ check, Kotlin compile, unit tests, Debug APK/signing, API35 instrumentation và artifact upload theo workflow.
- Lưu commit SHA, run IDs, artifact ID/size, ZIP CRC/SHA nếu thực sự tạo gói.
- Không dùng PASS của commit cha cho commit mới.
- Mỗi phase phải được chấp nhận riêng trước phase sau; không tạo tác vụ/nhánh trùng.
- Handoff mới phải mở đầu bằng current quick state, active blocker, exact next action.

## G. Tình trạng các nguồn bàn giao tải lên 03/12

- `LOTOSI_GITHUB_AUDIT_HANDOFF_2026-12-03(1).md` và ZIP đồng tên: một báo cáo Markdown kiểm toán repository thời điểm 03/12; nội dung XoSo.xyz là nguồn chính và trạng thái “chưa có Android source tree” là historical state, đã superseded.
- `LOTOSI_CHAT_HANDOFF_IMMUTABLE_3_SOURCE_2_OF_3_2026-12-03(1).md` và ZIP đồng tên: một Markdown handoff, không có algorithm Kotlin source. Các quy tắc một source tree, 2/3, cấm Vietlott tiếp tục đúng; tên nguồn thứ ba và một số lịch quay bị thay thế bởi SOURCE_POLICY hiện hành.
- Hai ZIP chỉ chứa một Markdown file mỗi gói; không chứa source archive, predictor modules hoặc APK. Không trích xuất chúng làm source code.

## H. Công việc kế tiếp ngay tại thời điểm cập nhật

1. Theo dõi Android CI run `47486236960` trên commit sửa lỗi `9e5dd227...`; kiểm tra API 35 instrumentation, tổng kết run và artifact.
2. Nếu run PASS: ghi artifact ID/size và chấp nhận P1.2. Nếu FAIL: đọc log cụ thể, chỉ sửa nguyên nhân đã xác minh rồi chạy lại.
3. Chỉ sau P1.2 accepted mới bắt đầu P1.3 coordinator extraction; trước khi sửa phải hoàn thiện call graph/write-path inventory, rồi chuyển orchestration mà không đổi behavior/checkpoint.
4. Giữ các phase sau blocked đúng dependency; không bật training/promotion.

---

# HISTORICAL ROADMAP CONTENT (PRESERVED)
The prior detailed design/audit notes follow unchanged below this heading. Their older HEADs, run states, and provider notes are historical; use the current master snapshot above wherever they differ.

---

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
- Store one Champion per independent product training stream, including code/model/version, features, parameters/weights, input snapshot/fingerprint, validation evidence, approval and rollback pointer. Lotto 5/35 uses one shared Champion/Challenger stream across DAY_13 and NIGHT_21; each forecast target still carries its exact slot identity. Use the qualified Champion for subsequent forecasts until a Challenger passes all predeclared gates.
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

