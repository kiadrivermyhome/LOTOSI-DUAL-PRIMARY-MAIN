# LOTOSI P4 — OLD SOURCE CANDIDATE AUDIT (PRELIMINARY)

Date: 2026-12-05 (Asia/Ho_Chi_Minh)

## Scope

- Old repository: kiadrivermyhome/LOTOSI-Android-Test
- Canonical new repository: kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN
- Canonical new main HEAD at audit time: 44e636d61fc4813566db7a0b2de32b8088ce076c

## Exact source artifact inspected

Archive: LOTOSI_A1_P7_BackupRestore_Candidate.zip
GitHub Actions run: 46842434826
Artifact ID: 15586205215
Branch/head: d5/repair-01-03 / 0399999474cb605a94ad7e9fcc6a64d6af79a2b6
SHA-256: e1a2b681b208769b6e9ef9939e2ffc6d8e77ff884e2db53417aa0974f15bcf14
Size: 2,453,383 bytes
ZIP integrity: PASS
Files (excluding directory entries): 1,341
Kotlin under app/src: 512 (277 main, 86 unit tests, 144 instrumentation tests, 5 debug)

### Version caveat — current old-project main archive is different

The old repository main at commit 4783aa74ab4e476d1e68a264eba6c6948adf2aa4 stores a different archive with the same filename. Its Git tree entry is 2,467,634 bytes. Old-project Android Build and Test run 47095857551 verified SHA-256 ce4e1feeaf59cab9dffd1df51585e0111d2e65761e140d5919c9b8cee6a301b4 and passed Kotlin compilation, unit tests and Debug APK assembly. Its exact archive bytes have not yet been extracted and compared with the D5 artifact above. Do not assume the two archives contain identical predictor source.

A separate old-project CI-2 run 47095962136 failed while compiling Android instrumentation tests: LoteXsktSourceAdapterTest.kt:614:2, “Syntax error: Missing '}'”. This is a test/overlay compile failure in that PR workflow, not a predictor formula test.

## Source findings from the inspected D5 archive only

### Six-number scorer

File: app/src/main/java/vn/loteai/app/LoteSixNumberPredictionEngine.kt
SHA-256: 260c61a1d199152d31ba3b4d30cfd1fc848acd15b52ab310cae724a258193223

The old engine registry marks six.main.online_logistic.production as a production engine. The scorer itself is a calculation core with no direct network, filesystem or Android UI dependency. Its source specifies:

- Initial weights: [-1.4, 0.25, 0.15, 0.10]
- Features: bias, long-run frequency, recent-20 frequency, normalized gap
- Learning rate: 0.035; L2: 0.0005
- Sigmoid input clamped to [-20, 20]
- Last 500 valid rows; chronological per-row update; final ranking after replay

Preliminary decision: pure scorer candidate for isolated review. No direct formula-level test was found that calls scoreMainWithOnlineLearning and pins exact weights/output. Add deterministic golden tests before production acceptance.

Do not port LoteSixNumberPredictionUseCase as-is. It calls the old admission policy and sets Power 6/55 main-number count to 7 before also selecting a separate special number. Current LOTOSI contract requires six main numbers and a separate special field. Correct the product adapter, not the scorer formula.

The old predictSpecialFromHistory is a separate 1..12 frequency/gap baseline for Lotto 5/35. The old registry marks the general special path UNKNOWN / not production eligible.

### Three-digit V3.2 calculation helper

File: app/src/main/java/vn/loteai/app/LoteThreeDigitModelLearningEngine.kt
SHA-256: e2c8840f432e9fdea82edde6f4134b9e83012563ea5b658cf459d637a838f951

This file is calculation-only and provides Top-10 ordering, adaptive method-weight normalization, chi-square uniformity diagnostics and V3.2 empirical-Bayes candidate ranking. The ranking blends overall/recent-30/recent-100/recent-300/decayed scores with coefficients 0.30/0.20/0.20/0.10/0.20, combines an adaptive 60/40 method family, and uses a 50/50 blended/adaptive combination when non-uniformity is flagged. The deterministic tie-breaks are part of the source contract.

The coordinator is a thin calculation delegate. Existing direct tests cover rankTop10 tie-break and input-size rejection, but no direct golden tests were found for rankFinalCandidates, normalizeMethodWeights or evaluateUniformity.

### Three-digit learner orchestration

File: app/src/main/java/vn/loteai/app/LoteThreeDigitOnlineLearningEngine.kt
SHA-256: 5bb8475f1b34a5debb04105914ad24e77530e5fec62a80b9e595cde0b28fb4d5

This is a chronological learner/state builder: Max 3D and Max 3D Pro are separate; all prize groups are pooled within each product; it also includes 30/100/300 windows, exponential decay, scored-forecast feedback, positional digits, and random/Monte Carlo controls.

It is not portable as-is. LoteThreeDigitLearningSnapshot.capture invokes LoteVerifiedLearningAdmissionPolicy, which requires the old Vietlott + XSKT source identities. Replace only the input admission boundary with the current verified 2-of-3 contract; preserve the learner's calculations and chronological isolation.

### Prospective 3D snapshot is a different method

File: app/src/main/java/vn/loteai/app/LoteThreeDigitProspectiveForecastUseCase.kt
SHA-256: ae7ba546220ef3c555529761110d60aff8b801827578669347a540e66c304e26

It uses the Giải Đặc biệt prize group only, requires at least 100 draws, and calculates four methods including a chronological 70/30 adaptive split. It is not the all-prizes V3.2 learner. The old registry labels this prospective component RESEARCH_ENGINE / UNKNOWN / manual review, not production-approved.

## Prohibited legacy references in inspected archive

Kotlin files containing vietlott|vietlot references:

- app/src/main: 20 of 277
- app/src/test: 6 of 86
- app/src/androidTest: 17 of 144
- Total: 43 files

These include old source adapters/parsers, source-priority logic, draw schedules, receipt issuer/admission, MainActivity and test fixtures. Do not copy these files, their provenance, URLs or fixtures into the new project.

The inspected archive has no LICENSE/NOTICE file. Keep provenance/ownership evidence in the intake record.

## Compatibility with current canonical LOTOSI

Current SOURCE_POLICY.md defines five XỔ SỐ KIỂU MỸ products and the fixed approved providers XSKT.com.vn, Minh Chính and Xổ Số Minh Ngọc, with the 2-of-3 quorum. It excludes Vietlott official ingestion. Power is six main numbers plus a separate special; Lotto 5/35 DAY_13 and NIGHT_21 are separate draw identities; 3D tokens remain three-character strings.

## Decision

**SOURCE CANDIDATE FOUND / NOT ACCEPTED. P4 remains BLOCKED.**

1. Do not import the full old application or its source/admission/UI/storage modules.
2. Do not change prediction formulas, weights, training inputs or canonical data during intake.
3. First obtain and extract the exact old-project main archive with SHA-256 ce4e1feeaf59cab9dffd1df51585e0111d2e65761e140d5919c9b8cee6a301b4; compare the predictor file hashes against the D5 artifact.
4. Then port only approved calculation cores into the canonical new main, with typed LOTOSI snapshot inputs, current receipt admission and golden/temporal tests.
5. P4 cannot be marked PASS until the exact source, provenance, build, parity, schema and no-future-leakage gates pass.

No application source, algorithm, weights, training data or production pipeline were changed by this audit. No branch was created.
