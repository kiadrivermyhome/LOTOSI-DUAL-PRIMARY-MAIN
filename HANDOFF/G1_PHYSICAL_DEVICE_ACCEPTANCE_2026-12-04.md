# LOTOSI G1 — PHYSICAL ANDROID DEVICE ACCEPTANCE

**Status:** PARTIALLY EXECUTED — physical-device discovery and one Manual Refresh attempt are evidenced. Mega 6/45 refresh was safely rejected as STORAGE_REJECTED; successful canonical-history reconciliation remains unproven.
**Latest CI-tested APK:** code commit `c9e9924e8e215e78d5cfba05d2402b021d86efa5`; Debug APK size 6,556,576 bytes; SHA-256 `940d8dab9415d233aab10325443d261560cdbfe8df57b04848760df39d889ba7`. This APK has not yet been confirmed installed on the physical handset.
**Minimum platform:** Android 11 / API 30.
**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`, branch `main`.

## A. Device and build identity

- [x] Owner confirmed LOTOSI is installed and launched on a physical phone; photographs show the live app screen, not an emulator.
- [ ] Record device manufacturer/model.
- [ ] Record Android version and API level (must be API 30+).
- [x] Owner identified the build shown in the earlier handset photographs as `be702c6` (historical handset evidence only; not evidence that the newer `c880015` APK is installed).
- [ ] Cryptographically compare the installed APK SHA-256 with the current CI APK `940d8dab9415d233aab10325443d261560cdbfe8df57b04848760df39d889ba7`; the photographed app build has not yet been proven to be `c9e9924`.
- [ ] Confirm fresh install or record whether app data was retained. Do not clear production user data without approval.
- [ ] Record local timezone is `Asia/Ho_Chi_Minh` and capture device date/time.

## B. Dashboard — five products and six draw slots

| Product | Slot | Display present | Discovery evidence | Status/date visible in handset photos |
|---|---|---|---|---|
| Power 6/55 | EVENING | [x] | [x] | PENDING · 2026-12-05 · three providers INVALID |
| Max 3D Pro | EVENING | [x] | [x] | QUORUM 2/3 · 2026-12-03 · XSKT INVALID; Minh Chính + Minh Ngọc CAPTURED |
| Mega 6/45 | EVENING | [x] | [x] | QUORUM 2/3 · 2026-12-04 · XSKT INVALID; Minh Chính + Minh Ngọc CAPTURED |
| Max 3D | EVENING | [x] | [x] | QUORUM 2/3 · 2026-12-04 · XSKT INVALID; Minh Chính + Minh Ngọc CAPTURED |
| Lotto 5/35 | DAY_13 | [x] | [x] | PENDING · 2026-12-05 · three providers INVALID |
| Lotto 5/35 | NIGHT_21 | [x] | [x] | PENDING · 2026-12-05 · three providers INVALID |

All six product/slot rows are visible across the supplied physical-phone photographs. The Lotto 13:00 and 21:00 labels are visibly independent. SQLite identity separation is additionally covered by API 35 emulator instrumentation, but the handset's own persisted rows have not yet been read back.

**Interpretation:** the screenshots prove the app displayed discovery outcomes on a physical device. They do not prove that the displayed `QUORUM 2/3` candidates were committed to canonical history or that the button `XÁC MINH LẠI VÀ CẬP NHẬT LỊCH SỬ` was tapped.

## C. Live discovery and refresh evidence

**Received physical-device evidence (owner photographs; screen dates are local app values):**

- Power 6/55 / EVENING: `PENDING`, checked `2026-12-05`; XSKT, Minh Chính and Minh Ngọc displayed `INVALID`.
- Max 3D Pro / EVENING: latest image `PENDING`, checked `2026-12-05`; all three providers displayed `INVALID`. Earlier image had a 2/3 candidate on `2026-12-03`; the new scheduled date is a separate discovery state.
- Mega 6/45 / EVENING: `QUORUM 2/3`, checked `2026-12-04`; the newest image shows **XSKT, Minh Chính and Minh Ngọc all `CAPTURED`**. This is the first received handset image showing XSKT successfully captured on this product after the `be702c6` build was reported.
- Max 3D / EVENING: an earlier physical-device image showed `QUORUM 2/3`, checked `2026-12-04`, with XSKT `INVALID` and Minh Chính / Minh Ngọc `CAPTURED`; the newest images do not show enough of this card to update its outcome.
- Lotto 5/35 / DAY_13 and NIGHT_21: the earlier physical-device images show `PENDING`, checked `2026-12-05`; three-provider parser/structure failures were displayed for the visible slots.

These screenshots are evidence of physical-device discovery execution. They do not include provider raw-response SHA-256, result payloads, source draw IDs, full URLs, or the APK version/hash running on the handset. Also, the `QUORUM 2/3 — ready for explicit Manual Refresh validation` wording is a candidate state, not proof of a completed Manual Refresh or history write.

For each published product/date/slot, record:

- Product ID, source-confirmed draw ID, local draw date, published draw time and slot.
- Result payload exactly as published; keep 3D tokens as three-character strings with leading zeroes.
- For each of the three approved providers (XSKT, Minh Chính, Xổ Số Minh Ngọc): requested URL, final URL, HTTP status, retrieved-at timestamp, `Age`, `Date`, `ETag`, `Last-Modified` where present, parser version, raw response SHA-256 and normalized parsed result.
- Mark unavailable/not-published/invalid separately. Missing adapter or network failure is never `NOT_PUBLISHED`.
- Exact two-source matching pair, any third-source disagreement, and final discovery status.
- Only tap Manual Refresh when discovery returns one exact `QUORUM_TRUE` candidate. Confirm it re-fetches sources and re-evaluates evidence/chronology/admission.
- Record canonical history row count before and after. Verify no duplicate row, no overwrite and exact identity preservation.

## D. Required negative tests

| Scenario | Expected result | Canonical history mutation |
|---|---|---|
| Two valid independent sources match; third unavailable | `TRUE` / eligible for separate Admission | Exactly one insert only after re-fetch and Admission pass |
| Two valid sources match; third dissents | `TRUE` plus dissent audit | One insert only for agreeing pair after Admission |
| Only one valid source | `PENDING` | None |
| Three sources all disagree / no matching pair | `CONFLICT` or pending per report | None |
| Malformed or duplicate `Age` header | That source invalid and excluded from quorum/evidence | None from that source |
| Missing `Age` header | Record metadata as missing; do not invent zero | No age-only rejection; require other gates |
| Valid large `Age` value | Preserve exact numeric text; do not invent threshold | Follow approved policy only; no unspecified cutoff |
| Wrong product/draw ID/date/slot | Invalid or pending | None |
| Chronology/Admission rejected | `ADMISSION_REJECTED` | None |
| Duplicate refresh / existing identity | Idempotent or storage conflict as defined | No duplicate or overwrite |
| Evidence/audit persistence failure | `STORAGE_REJECTED` | None |

## E. Final evidence pack

- [x] Physical-phone screenshots showing all five product cards and six product/slot rows across the supplied images.
- [x] Physical-phone screenshots showing discovery state, checked date and provider outcome labels for the visible products, including the new Mega 6/45 capture where XSKT is `CAPTURED`.
- [ ] Export of each tested source outcome with exact draw ID, payload, raw evidence hash and final URLs.
- [ ] App log/export containing redacted provider metadata and SHA-256; never include cookies, authorization headers or private credentials.
- [ ] Before/after canonical history counts and exact stored identity keys.
- [ ] Immutable evidence record IDs and successful read-back/integrity verification for admitted captures.
- [ ] Audit IDs for rejected/conflicting attempts and proof canonical history did not change.
- [ ] Device/API details and tester timestamp.

## F. Release gates

- Android CI on code commit `be702c606149029cde183ae253f0cca8114a2f7c`, run [#47387776607](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47387776607): **SUCCESS**; 181/181 Unit Tests + 15/15 Android Emulator API 35 Instrumentation Tests = **196/196 PASS**, failures=0, errors=0, skipped=0.
- CI artifact ID `15869353141`; 103 ZIP entries; CRC PASS; ZIP SHA-256 `ad86b97392d85ab6411db71576be873ed53bb28d84ff018793a866b1d4aaaf7a`.
- Exact tested APK: `LOTOSI-debug-be702c6.apk`; 6,544,300 bytes; SHA-256 `32430af544ffefe0905152704d5a5278903fd75ac33d879ba085ee5967c6670a`.
- Unit test `catalogRetainsSaleStartAndFirstDrawDatesFromReference` passed. Instrumentation includes dashboard launch with five products/six slots, SQLite independent Lotto slots, admitted Manual Refresh persistence, stale/conflict rejection and canonical-history integrity.
- Source Guard for exact code commit [#47387776543](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47387776543): **PASS**.
- Emulator/API 35 PASS is CI evidence, not handset live-provider or handset SQLite evidence.
- Physical-device installation, launch and discovery: **PARTIALLY EXECUTED — photograph evidence received**. Physical-device Manual Refresh, canonical-history write/read-back, before/after row counts, installed APK SHA match and negative-path storage checks: **NOT YET EVIDENCED**.
- Maximum HTTP `Age` threshold: **NOT APPROVED**. No numeric cutoff may be inferred.
- Branch protection: **not effective** while GitHub warns rules will not be enforced for this Private repository under the current plan.
- No research capture may be promoted to canonical history without the live Manual Refresh acceptance path. No Training Receipt, AI training or model promotion until separate owner approval.
- Do not change source roster, 2-of-3 invariant, schedules, algorithm, AI weights or historical training inputs during this acceptance.

## PHYSICAL DEVICE EVIDENCE RECEIVED — 2026-12-05

Owner explicitly confirmed that the APK is installed on a physical phone and supplied photographs of the running LOTOSI app. This supersedes the previous blanket `NOT RUN` wording: G1 is now **PARTIALLY EXECUTED**.

Observed on-device screens:

| Product / slot | Date displayed | State displayed | Provider state visible |
|---|---|---|---|
| Power 6/55 / EVENING | 2026-12-05 | PENDING | XSKT, Minh Chính and Minh Ngọc INVALID |
| Max 3D Pro / EVENING | 2026-12-05 | PENDING | XSKT, Minh Chính and Minh Ngọc INVALID |
| Mega 6/45 / EVENING | 2026-12-04 | QUORUM 2/3 candidate | **XSKT, Minh Chính and Minh Ngọc CAPTURED** (newer handset photo) |
| Max 3D / EVENING | 2026-12-04 | QUORUM 2/3 candidate (earlier photo) | XSKT INVALID; Minh Chính and Minh Ngọc CAPTURED (not re-confirmed in latest photo) |
| Lotto 5/35 / DAY_13 | 2026-12-05 | PENDING | All three INVALID |
| Lotto 5/35 / NIGHT_21 | 2026-12-05 | PENDING | All three INVALID |

The app's `QUORUM 2/3 — ready for explicit Manual Refresh validation` text is not a completed Manual Refresh or a canonical-history write. The supplied photographs do not identify handset make/model, Android API level, app build version or installed APK hash. Consequently, the photographed build cannot yet be mapped to the currently CI-tested APK.

Do not mark Manual Refresh, handset SQLite persistence, evidence read-back, or negative-path tests as passed until their own on-device evidence is supplied. The latest CI-tested artifact is separately identified above.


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

## ADDENDUM — CURRENT CI BUILD c880015 — 2026-12-05

Current tested source commit: c880015e488d69bf2ed5926948f3aba5c604587a.

- Android CI #47446395440: SUCCESS on the exact commit. Android API 30+ gate, Kotlin compile, unit tests, Debug APK, and SQLite Instrumentation API 35 all passed.
- Clean Source Guard #47446395452: SUCCESS on the same commit.
- JUnit totals from artifact 15901371298: 191/191 unit tests + 15/15 Android API 35 instrumentation = 206/206 PASS; failures=0, errors=0, skipped=0.
- Artifact ZIP: 2,530,673 bytes; 103 entries; CRC PASS; SHA-256 d2e9e5789029fd14e3199e89a1f2f6ef74f45f5b359c10f764878e378a197adc.
- Exact APK: 6,553,792 bytes; SHA-256 46a96334e554ad4b47b74a77b102536e9fabf2d2ac1cd9e29b4fc94462087d40.
- This API 35 result is emulator evidence only. It does not prove that c880015 is installed on the owner's physical handset or that live-provider Manual Refresh has succeeded.
- Earlier photographs show build label be702c6; do not reuse them as evidence for the current binary.
- Keep Manual Refresh, SQLite before/after read-back, immutable-evidence read-back and negative-path handset checks open until new device evidence is supplied.
- Do not clear user data. Do not enable AI Training/Promotion. Do not change algorithm, weights, training inputs, product schedule, source roster or the 2-of-3 quorum during this acceptance.

---

## ADDENDUM — CURRENT CI c9e9924 AND NEW PHYSICAL REFRESH ATTEMPT — 2026-12-05

### CI result on exact source commit
- Android CI #47450322076: SUCCESS on c9e9924e8e215e78d5cfba05d2402b021d86efa5.
- Clean Source Guard #47450322057: SUCCESS on the same commit.
- Unit tests: 192/192 PASS; failures=0, errors=0, skipped=0.
- Android Emulator API 35 instrumentation: 16/16 PASS; failures=0, errors=0, skipped=0.
- Total: 208/208 PASS.
- Artifact ID 15901953014, 104 ZIP entries, 2,552,074 bytes; CRC PASS; SHA-256 0b934b547cc19524499e57c41f4a587ecf9e87f26895508d5d2500410144d4b5.
- Exact c9e9924 Debug APK: 6,556,576 bytes; SHA-256 940d8dab9415d233aab10325443d261560cdbfe8df57b04848760df39d889ba7.
- The API 35 tests include a same-result/new-evidence replay case; it passes while preserving first-admitted canonical evidence links. Emulator evidence is not physical-handset evidence.

### New physical-device photographs
The owner supplied four further screen photographs on 2026-12-05. The images show:

| Product / slot | Checked date | Current observed state |
|---|---|---|
| Mega 6/45 / EVENING | 2026-12-04 | Three sources CAPTURED; quorum 2/3; Manual Refresh attempted and returned STORAGE_REJECTED |
| Power 6/55 / EVENING | 2026-12-05 | PENDING; XSKT INVALID; Minh Chính and Minh Ngọc NOT_PUBLISHED |
| Lotto 5/35 / DAY_13 | 2026-12-05 | PENDING; XSKT INVALID; Minh Chính and Minh Ngọc NOT_PUBLISHED |
| Lotto 5/35 / NIGHT_21 | 2026-12-05 | PENDING; XSKT INVALID; Minh Chính and Minh Ngọc NOT_PUBLISHED |
| Max 3D / EVENING | — | CHƯA KIỂM TRA in supplied image |
| Max 3D Pro / EVENING | — | CHƯA KIỂM TRA in supplied image |

For Mega 6/45 the app displayed: “An existing canonical draw identity differs; immutable history was not overwritten.” Treat this as a safe rejection, not a successful save. No row before/after export, canonical key, prior payload, pool, evidence links or reconciliation audit ID has yet been supplied. The exact reason for the identity conflict is therefore not yet established.

The XSKT error messages shown on the handset are:
- Daily product: XSKT must expose exactly one result card for the requested product and date.
- Lotto: XSKT must expose exactly one Lotto table for the requested date and slot.

The physical screenshot set does not display device model/API level or the installed APK SHA-256. Do not attribute this observed build to c9e9924 until binary identity is verified.

### Remaining acceptance
- [ ] Install c9e9924 and verify installed APK SHA-256.
- [ ] Export the pre-existing Mega canonical identity, pool, normalized payload and source evidence references; correlate the corresponding reconciliation audit.
- [ ] Determine why the requested Mega identity differs without modifying the immutable row.
- [ ] Retest Power 6/55 and Lotto 5/35 DAY_13/NIGHT_21 on c9e9924, saving redacted URLs, raw response hashes and provider results.
- [ ] Record physical SQLite before/after counts and immutable evidence read-back.
- [ ] Keep AI Training, Neural Training and Promotion DISABLED.

Do not clear user data, overwrite history, lower the 2-of-3 quorum, or use an older draw to satisfy a current scheduled query.


## PHYSICAL BACKUP ARCHIVE RECEIVED AND VERIFIED — 2026-12-05

The owner supplied `LOTOSI_BACKUP_20261205_145552.zip`. The archive has been read and independently checked without modifying its contents.

- ZIP size **497,699 bytes**, SHA-256 `27543aeb8d6e2fae3bb3130bbcd838c6be666e9135ece5600b3b70345fab7d7a`; CRC test PASS; 21 entries.
- Manifest `LOTOSI_BACKUP` v1: app version 1.0.1 / versionCode 2; creation `2026-12-05T07:56:21.146306Z`; 20 content files, 2,461,830 bytes. All manifest file sizes/SHA-256 match; no missing, extra, unsafe or unmanifested entries.
- SQLite `PRAGMA integrity_check=ok`; no foreign-key violations.
- Canonical history: 6 records (LOTTO_5_35=2, MAX_3D=1, MAX_3D_PRO=1, MEGA_6_45=1, POWER_6_55=1), all TRUE; 17 canonical evidence links; 6 audit attempts; 18 provider audit rows.
- 17 evidence files are included. Every content-address filename hash matches the file bytes. All canonical/audit evidence references resolve; no dangling or unreferenced evidence records.
- Two legacy canonical rows retain NULL `saved_at_epoch_ms`; no synthetic save timestamps were introduced.
- No dataset snapshot, Feature Store artifact, neural checkpoint or training receipt files were present in app files at this export. This is recorded as an empty/not-yet-populated store state, not as evidence those stores contain data.
- Backup export gate: **PASS**. G1 overall remains **PARTIAL** pending remaining negative-path checks and proof of exact installed APK binary identity (the ZIP manifest only confirms app version metadata).
- Full verification record is at the top of `HANDOFF/LOTOSI_UI_ALGORITHM_TRAINING_FORECAST_ROADMAP_2026-12-05.md`.



## LATEST AUTOMATED NEGATIVE-PATH ACCEPTANCE — 2026-12-05

- Android CI #47497180717: **SUCCESS** on code commit `ab526720c236608d6e29efaecb00f5a9080e7031`.
- Source Guard #47497180684: **SUCCESS** on the same commit.
- Test XML artifact #15923391706: **258 unit + 19 Android API 35 instrumentation = 277/277 PASS**, 0 failures/errors/skips.
- New test `evidenceStorageFailureExcludesSourceAndBlocksCanonicalHistoryAdmission` passes. Simulated immutable-evidence append failure excludes both agreeing sources, remains PENDING, records an audit with no evidence references and performs zero canonical-history writes.
- Existing automated negative tests pass for 2-of-3 dissent/unavailable handling, one-source pending, three-way conflict, invalid adapter set, malformed Age, failed chronology/admission, wrong draw identity, audit persistence failure and canonical identity conflict.
- APK generated by this test-only commit is byte-identical to the accepted backup APK: 6,844,888 bytes; SHA-256 `ad34b6f9d46650be950542386910e08bdbe07523ed2f82eac5a470fa3a2f98ca`.
- Physical backup archive: PASS (verified in the previous addendum). Automated negative-path suite: PASS. Exact installed APK binary hash on handset: **not yet independently verified**; backup manifest only confirms version 1.0.1 / versionCode 2. Overall G1 therefore remains **PARTIAL**.
- To close binary identity, use Windows ADB: `adb devices`; `adb shell pm path com.lotosi.app`; pull the returned base.apk with `adb pull "<path>" LOTOSI-installed.apk`; compute `certutil -hashfile LOTOSI-installed.apk SHA256` and compare with `ad34b6f9d46650be950542386910e08bdbe07523ed2f82eac5a470fa3a2f98ca`. Do not uninstall or clear user data.



---

# OWNER ACCEPTANCE OVERRIDE — 2026-12-05

Current status: G1 — DONE.

The project owner explicitly confirmed "G1 done" and instructed transition to G2/G3. This acceptance controls project sequencing and supersedes earlier historical PARTIALLY EXECUTED / PARTIAL / NOT RUN wording in this file. Those older records are retained as historical evidence; they are not active blockers and must not be used to reopen G1 or delay G2/G3.

Next active work is G2 six-number SHADOW (Mega 6/45 and Power 6/55) and G3 3D SHADOW (Max 3D and Max 3D Pro, separate model/state). G1 receives no further tasks unless the owner explicitly reopens it.
