# LOTOSI — G3 Prospective Special-Prize Source Audit & SHADOW Port
Date: 2026-12-05 (Asia/Ho_Chi_Minh)
Canonical repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`
Canonical branch: `main` only

## 1. Exact historical source and provenance
- Historical source archive SHA-256: `ce4e1feeaf59cab9dffd1df51585e0111d2e65761e140d5919c9b8cee6a301b4`; ZIP CRC PASS; 1,390 entries.
- Historic commit: `4783aa74ab4e476d1e68a264eba6c6948adf2aa4`.
- Source file: `app/src/main/java/vn/loteai/app/LoteThreeDigitProspectiveForecastUseCase.kt`.
- Exact source SHA-256: `ae7ba546220ef3c555529761110d60aff8b801827578669347a540e66c304e26`.
- Related learner source: `LoteThreeDigitOnlineLearningEngine.kt`, SHA-256 `5bb8475f1b34a5debb04105914ad24e77530e5fec62a80b9e595cde0b28fb4d5`.
- Source archive contains no LICENSE/NOTICE/COPYING file. This is an internal source-candidate restoration with provenance recorded; this audit does not claim external licensing or ownership rights. Do not port legacy network/provider/UI/persistence adapters.

## 2. Prospective special-prize algorithm — exact semantics retained
The historic use case accepts only Max 3D / Max 3D Pro, requires at least 100 chronologically ordered rows, and uses only the “Giải Đặc biệt” codes in each draw, filtered to three-character numeric strings and deduplicated within the draw.

For (N) draws:
1. Overall rank: (count(code)/N).
2. Recent rank: (recent100(code)/min(100,N)).
3. Blend rank: (0.60 	imes overallRate + 0.40 	imes recentRate).
4. Adaptive rank: weighted sum of the three score methods above.

For each ranking, tie-break order remains score descending, all-history count descending, numeric code ascending. Output tokens are zero-padded three-character strings.

Development weighting is calculated only on earlier chronological rows:
- (split = min(max(floor(0.7N),100),N-1)).
- Targets iterate from index 100 up to (exclusive) split.
- Each target is ranked only from its strict-prior prefix.
- A method receives one hit when any of its Top-10 codes occurs in the target draw's SPECIAL group.
- (rawWeight_m = 0.5 + 10 	imes hits_m/max(1,developmentTargetCount)), then the three weights are normalized.
- When N is 100–144, this source formula has no development targets; raw weights are each 0.5 and normalize to one third. That edge behavior is intentionally preserved.

## 3. Canonical LOTOSI adaptation
New pure domain engine:
- `app/src/main/java/com/lotosi/app/domain/ThreeDigitProspectiveSpecialShadowEngine.kt`
- New unit tests:
  `app/src/test/java/com/lotosi/app/domain/ThreeDigitProspectiveSpecialShadowEngineTest.kt`

Adaptation rules:
- Uses only typed `DatasetSnapshot` after `DatasetSnapshotCodec.validate`.
- Uses canonical prize key `SPECIAL`; no display-name parsing or legacy JSON rows are introduced.
- Product acceptance limited to `MAX_3D` and `MAX_3D_PRO`; each must use its own existing pool, product ID, snapshot and fingerprint.
- Uses product schedule in Asia/Ho_Chi_Minh and the exact immutable snapshot cutoff.
- Returns four method-specific Top-10 SHADOW rankings and development weights, with source snapshot ID, fingerprint, cutoff and latest source-draw identity.
- No persistence, forecast-candidate conversion, ticket construction or production caller is added.

## 4. Exact scope boundary
This ranker is different from the pooled V3.2 Top-10 scorer:
- V3.2 all-prize learner pools all valid prize groups and has a 50-draw training prefix, adaptive method replay and separate diagnostics.
- Prospective special-prize scorer reads only SPECIAL, requires 100 draws and returns four Top-10 methods with a 70/30 development split and different adaptive weights.
- The older single special-prize 60/40 ranking use case is also not identical end-to-end: it emits a standalone frequency/gap ranking, while this prospective use case emits four independent methods and a development-weighted adaptive list. Preserve separate output semantics; shared helpers may be considered only after equivalence proof.

## 5. Other learner paths intentionally blocked
- The historical online learner's position-feedback path reads scored forecast JSON rows and consumes only feedback events whose target date is strictly earlier than the current walk-forward target. Current canonical `DatasetSnapshot` intentionally contains verified draws/evidence only; it has no typed scored-forecast feedback ledger. Do not inject guessed JSON fields into DatasetSnapshot.
- The historic position-based selection call accepts generic 3D rows and a feedback ledger without a product key. The historical caller passed combined 3D rows; ledger events were not product-scoped in the selected loop. This can mix Max 3D and Max 3D Pro state, contrary to LOTOSI's product separation rule. Keep this selector blocked until an approved typed ledger includes product ID, target identity and strict-prior chronology, and the caller scopes each product independently.
- Monte Carlo random-control in the online learner is a validation subsystem, not forecast training. It requires its own deterministic replay/evaluation contract and must not be approximated from the prospective special-prize routine.

## 6. CI acceptance boundary
At this code commit:
- New source: 1 production Kotlin file; new tests: 1 unit Kotlin file.
- Tests cover source-golden four rankings/weights, isolation from non-SPECIAL groups, Max 3D vs Max 3D Pro separation, non-3D/minimum-history rejection, and future-cutoff rejection.
- Canonical Android CI and Clean Source Guard results are pending for the exact commit. Do not label this port PASS until those exact commit workflows complete and the test artifact is inspected.
- No existing production algorithm/weights, training inputs, canonical history, providers, source quorum, product schedule/schema, production forecast path, AI Training, checkpoint resume or Promotion are changed/enabled.

## 7. Explicit acceptance rule
PASS, if and only if, the exact implementation commit succeeds on canonical Android CI (API 30+ gate, Kotlin compile, complete unit suite, Debug APK/signature, Android API 35 integration) and Clean Source Guard, with G3 golden and leakage/product-separation tests included in the uploaded artifacts. Otherwise keep this task pending or failed; do not bypass any failed checks.


## Compile correction note
The first canonical Android CI attempt reported two Kotlin type errors: Regex constant type and Int-vs-String membership test in development-hit counting. The correction uses a Regex-typed matcher and parses validated three-digit target tokens to Int for membership comparison. No algorithmic formula, source pool, development split or tie-break changed. Follow-up CI on the fix commit is required before acceptance.


---

## 8. Exact CI acceptance — 2026-12-06

The prospective SPECIAL-only SHADOW ranker is **CI-ACCEPTED** on code commit `4a73ddc58766897a39999c91f0d2ec74842eb5b0`.

- Android CI [#47546984614](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47546984614): SUCCESS on exact code SHA. API 30+ gate, source fixture verification/scan, Kotlin compilation, all unit tests, APK build/signature check and API 35 SQLite instrumentation completed successfully.
- Clean Source Guard [#47546984632](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47546984632): SUCCESS on same exact code SHA.
- Tests: 332 unit + 23 instrumentation = 355/355 PASS; no failures/errors/skips. Five prospective-specific tests PASS.
- Artifact ID `15944382376`; digest `a78922ce2915ac9b99dd5fc948e7ed168ab1f7d10152e7548de3d703e38460f4`; 164 entries; CRC PASS. APK SHA-256 `5ca60efb1228d10cc7f6e7babf7821b7d9290caafff13a97d65492eb0a3fa7a4`.
- The first build attempt exposed two Kotlin typing errors and failed compile. The correction on `4a73ddc58766897a39999c91f0d2ec74842eb5b0` fixed only the matcher and membership comparison types; no scoring formula was changed. The corrected run is the one accepted.
- Scope is strictly SHADOW: four Top-10 SPECIAL methods only. No 20-token/four-prize output, candidate tickets, persistence, ForecastReceipt, production caller, training, checkpoint resume or Promotion.
- Position-feedback and Monte Carlo control are not included; they require separately approved typed contracts. The position-feedback legacy path has unproven product scoping, so it remains blocked.
- Full evidence: `HANDOFF/LOTOSI_G3_PROSPECTIVE_SPECIAL_CI_ACCEPTANCE_2026-12-06.md`.
