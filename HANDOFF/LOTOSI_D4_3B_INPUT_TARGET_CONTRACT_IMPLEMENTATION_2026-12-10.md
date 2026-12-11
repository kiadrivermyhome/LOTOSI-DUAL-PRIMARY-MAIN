# LOTOSI D4.3-B — Input/Tensor/Target Contract Implementation

**Ngày:** 10/12/2026  
**Integration source branch:** `work/d-ai-learning`  
**Source commit:** `089d9c9d4ae79b59616d6db9d9c9f30cb3c6decb`  
**PR:** #25 — Draft, chưa merge  
**Phạm vi:** hợp đồng dữ liệu trong bộ nhớ và kiểm thử domain; không triển khai trainer/model inference.

## 1. Phần đã triển khai

Mã nguồn mới:
- `app/src/main/java/com/lotosi/app/domain/LotteryModelTrainingDataContract.kt`
- `app/src/test/java/com/lotosi/app/domain/LotteryModelTrainingDataContractTest.kt`

### 1.1 Number-draw target encoder

`LotteryModelTrainingTargetEncoder.encodeNumber()` chuyển payload đã qua `LotteryResultPayloadValidator` thành binary candidate-hit vector:

| Product | MAIN vector | Vector phụ | Quy tắc |
|---|---:|---:|---|
| MEGA 6/45 | 45 phần tử, đúng 6 hit | Không có | MAIN unique |
| POWER 6/55 | 55 phần tử, đúng 6 hit | SPECIAL 55 phần tử, đúng 1 hit | Jackpot 2 phải khác toàn bộ MAIN |
| LOTTO 5/35 | 35 phần tử, đúng 5 hit | BONUS 12 phần tử, đúng 1 hit | BONUS độc lập, được phép trùng MAIN |

Candidate 1 nằm ở index 0. Vector chỉ chứa 0/1 và kiểm tra đúng số lượng hit.

### 1.2 Three-digit target encoder

`encodeThreeDigit()` tạo count vector 1.000 phần tử cho từng scope:
- ALL_PRIZES: thứ tự group SPECIAL/FIRST/SECOND/THIRD; số phần tử lần lượt 2/4/6/8.
- SPECIAL_ONLY: chỉ SPECIAL, đúng 2 token.

Mỗi token được giữ dạng 3 chữ số trong payload; count vector dùng index 000..999 và giữ multiplicity. Không tự loại token lặp và không trộn 3D với 3D PRO.

### 1.3 LSTM sequence input tensor adapter

`LotteryFeatureSequenceTensorBuilder` xếp các FeatureSample đã được validate thành tensor **một mẫu** có shape `[windowLength, featureCount]`; batch dimension do runtime/batcher tương lai quản lý.

Adapter kiểm tra:
- Model ID phải khớp đúng một trong năm stream.
- Product ID và pool ID phải khớp Model Registry.
- Slot/scope phải khớp, bao gồm LOTTO ALL_SESSIONS.
- Exact Schema ID và Catalog ID phải khớp request.
- FeatureDataset phải có content-addressed identity và qua `FeatureDatasetCodec.encode` validation.
- Target phải hiện diện và đủ sequence window; thứ tự mẫu là chronology.
- Field order giữ nguyên theo FeatureSchema; source lineage theo từng step được mang theo.
- Cutoff phải strictly-before target; dataset vi phạm future-leakage gate bị từ chối.

Đây là adapter dữ liệu, **không gọi LSTM, không huấn luyện và không tạo checkpoint**.

## 2. Kiểm thử mới

JUnit class `LotteryModelTrainingDataContractTest` có **9 test cases**:

1. Number target cho MEGA/POWER/LOTTO giữ channel và overlap semantics.
2. Payload number sai không tạo được target.
3. 3D ALL_PRIZES giữ group, duplicate multiplicity và zero padding.
4. 3D SPECIAL_ONLY loại các prize group khác.
5. LSTM tensor giữ ordered schema và chỉ dùng pre-target rows.
6. LOTTO tensor giữ ALL_SESSIONS và thứ tự DAY_13/NIGHT_21.
7. Từ chối model/schema/catalog sai và window không đầy đủ.
8. MAX 3D không được nạp vào AI_MAX3D_PRO.
9. Từ chối cutoff chạm target với diagnostic future leakage.

## 3. CI evidence theo exact source commit

Source commit `089d9c9d4ae79b59616d6db9d9c9f30cb3c6decb`:

| Workflow / check | Run | Trạng thái tại thời điểm ghi |
|---|---:|---|
| Android CI | [48451411729](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48451411729) | SUCCESS |
| CodeQL | [48451411719](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48451411719) | SUCCESS |
| Clean Source Guard | [48451411657](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48451411657) | SUCCESS |

Android CI step evidence đã quan sát trên exact commit:
- Android 11+ platform gate: SUCCESS.
- Kotlin compilation: SUCCESS.
- Unit-test step, gồm 9 test cases mới: SUCCESS.
- Debug APK build: SUCCESS.
- Rotated Debug signing-certificate verification: SUCCESS.
- KVM enable: SUCCESS.
- SQLite instrumentation API 35: SUCCESS (28/28).
- PR-only hardened Release build/signature/checksum/key-separation steps: SUCCESS.
- Production Release không phải mục tiêu của PR workflow; không được tuyên bố đã phát hành.

**Unit test count tổng:** artifact report trên commit mã nguồn trước đó `d8efa8eb` ghi 585/585 PASS, trong đó class mới 9/9. Bản cuối `089d9c9d` có chỉnh assertion test leakage và unit-test step SUCCESS; chưa gán tổng 585 cho exact final SHA cho tới khi artifact final được xác nhận.

## 4. Chưa triển khai / không được hiểu nhầm

- ARIMA fit/forecast adapter: NOT IMPLEMENTED.
- RF/XGBoost candidate-row adapter và fitted-model serialization: NOT IMPLEMENTED.
- Monte Carlo engine/config execution: NOT IMPLEMENTED; vẫn là simulation baseline, không phải Neural training.
- LSTM runtime/forward/backward/optimizer: NOT IMPLEMENTED.
- Typed checkpoint decoder, resume và parent receipt lineage: NOT IMPLEMENTED.
- Không có weights mới, model đã train hoặc OOS evidence được tạo bởi commit này.

**Boundary:** không thay predictor SHADOW, scoring formula, model weights, training data, Feature Catalog definitions/status, D3.2, production pipeline hoặc runtime enablement. D1/D2 gates còn mở; Training/Resume/Promotion tiếp tục DISABLED.


## 5. Supervised sample assembly addendum — D4.3-C (2026-12-10)

A new builder now binds the LSTM sequence tensor to the exact target payload in the same immutable DatasetSnapshot. It requires FeatureDataset snapshot validation, exact model/product/pool/slot/schema/Catalog lineage, the registered standard Catalog semantic crosswalk, explicit Catalog APPROVED metadata and target identity presence in both snapshot and FeatureDataset. The target is extracted from the immutable snapshot rather than accepted as an independent caller payload.

A new JUnit class adds five tests: MEGA exact target pairing, LOTTO session + BONUS overlap, 3D ALL_PRIZES/SPECIAL_ONLY target binding, DRAFT Catalog rejection and mismatched snapshot rejection. Full detail is recorded in `HANDOFF/LOTOSI_D4_3C_SUPERVISED_TRAINING_EXAMPLE_BUILDER_2026-12-10.md`.

**Exact source SHA:** `50f6b48a52d6327158f69509dc73f526cd913f81`. At this documentation point, Android compile/unit tests and Debug APK build had passed; Android API 35 instrumentation was still running. CodeQL and Clean Source Guard had passed. This run's exact aggregate test artifact is pending; do not carry forward test totals from a previous SHA.

**No trainer or model state was created.** No optimizer, weights, model checkpoint, Training Receipt or Resume code was added. D1/D2 gates remain open and Training/Resume/Promotion remain disabled.


## 7. Final verification addendum — source SHA 089d9c9d (2026-12-10)

The in-progress statuses recorded in Section 3 were resolved successfully on exact source SHA `089d9c9d4ae79b59616d6db9d9c9f30cb3c6decb`.

- Android CI run 48451411729: SUCCESS.
- CodeQL run 48451411719: SUCCESS.
- Clean Source Guard run 48451411657: SUCCESS.
- Unit tests: 585 passed; 0 failures, 0 errors, 0 skipped.
- Android Emulator API 35 instrumentation: 28 passed; 0 failures, 0 errors, 0 skipped.
- `LotteryModelTrainingDataContractTest`: 9/9 PASS.
- CI artifact ID 16356832849; SHA-256 `dbc13b607000879ebc3c1e9f4480b5204a45e2daf1ee732ef5c77c90ba2f8f35`.

This closes the earlier run-status uncertainty for D4.3-B only. It does not cover the later D4.3-C supervised-example builder commit `50f6b48a`, whose own Android instrumentation run remains separately tracked.


## Final integrated validation addendum — PR #25 exact source HEAD 831efc8d (2026-12-11)

The following implementation is present in PR #25 and was exercised by the completed exact-head CI run. This validates the data-contract/adapter tests only; it does not approve a production model architecture or enable training.

- Android CI RUN #740: SUCCESS — https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48659700766
- LotteryModelTrainingDataContractTest: **9/9 PASS** in the exact-head unit-test report.
- Aggregate unit suite: **635 PASS / 0 failures / 0 errors / 0 skipped** (94 XML suite reports).
- Android API 35 instrumentation: **30/30 PASS / 0 failures / 0 errors / 0 skipped**.
- CodeQL RUN #256: SUCCESS; Clean Source Guard RUN #993: SUCCESS.
- PR-only hardened Release validation passed using ephemeral PR signing material. Production signing/publication was skipped; no production Release is claimed.

Seven production Feature Catalogs remain DRAFT. D1 live-device DB evidence and D2 formal Catalog approvals remain OPEN. No production trainer, optimizer execution, model weights, typed checkpoint decoder or Resume path is enabled. Training/Resume/Promotion remain DISABLED.
