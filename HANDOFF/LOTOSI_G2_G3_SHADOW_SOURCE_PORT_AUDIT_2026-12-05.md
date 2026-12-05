# LOTOSI — G2/G3 SHADOW SOURCE-PORT AUDIT

Date: 2026-12-05 (Asia/Ho_Chi_Minh)  
Repository: kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN  
Branch: main only  
Baseline: fe7e740afc35a983a3bb0bcd2c9ca1d09c4578e9

## Source identity

Historical candidate archive:
- ZIP SHA-256: ce4e1feeaf59cab9dffd1df51585e0111d2e65761e140d5919c9b8cee6a301b4
- ZIP CRC: PASS
- Entries: 1,390
- Source repository commit: 4783aa74ab4e476d1e68a264eba6c6948adf2aa4

Original files:
- Six-number scorer: LoteSixNumberPredictionEngine.kt — 260c61a1d199152d31ba3b4d30cfd1fc848acd15b52ab310cae724a258193223
- 3D V3.2 pure helper: LoteThreeDigitModelLearningEngine.kt — e2c8840f432e9fdea82edde6f4134b9e83012563ea5b658cf459d637a838f951
- 3D chronological learning orchestrator (reviewed but not ported wholesale): LoteThreeDigitOnlineLearningEngine.kt — 5bb8475f1b34a5debb04105914ad24e77530e5fec62a80b9e595cde0b28fb4d5
- 3D prospective special-prize research method (separate, not ported in this step): LoteThreeDigitProspectiveForecastUseCase.kt — ae7ba546220ef3c555529761110d60aff8b801827578669347a540e66c304e26

## G2 — six-number online-logistic SHADOW

New file: app/src/main/java/com/lotosi/app/domain/SixNumberOnlineLogisticShadowEngine.kt

Scope:
- Only MEGA_6_45 and POWER_6_55.
- Power's Jackpot 2 special number is excluded from the six-main-number scorer.
- Input is a validated LOTOSI DatasetSnapshot; product, pool, slot, source cutoff and scheduled draw days are checked.
- Output is a SHADOW-only per-number score list, final replay weights, input snapshot ID and history fingerprint. No ticket combination or ticket count is invented.

Preserved source equations and values:
- Initial weights [-1.4, 0.25, 0.15, 0.10].
- Features: bias, all-history frequency, recent-20 frequency, normalized gap.
- Learning rate 0.035; L2 0.0005.
- Sigmoid input clamp [-20,20].
- Chronological replay on last 500 draws; current draw is evaluated before it is added to the history used for that update.
- Output score ordering uses descending score, ascending number for ties.

## G3 — 3D V3.2 all-prizes-pooled SHADOW

New file: app/src/main/java/com/lotosi/app/domain/ThreeDigitV32ShadowEngine.kt

Scope:
- Only MAX_3D and MAX_3D_PRO.
- Each engine invocation receives one exact product/pool/slot snapshot. Their products, pools, snapshot IDs and history fingerprints cannot be mixed.
- All valid prize-group code values are pooled within each draw; duplicate token occurrences inside the same draw are counted once, matching the legacy learner preparation.
- Codes remain exact three-character Strings from 000 through 999.
- Output is a SHADOW Top-10 ranking with source snapshot identity and no persistence.

Preserved source rules:
- Minimum history 52 draws (50 prefix + at least two chronological evaluation draws).
- Three source backtest methods: overall frequency, recent-100 frequency, and their 60/40 blend.
- Adaptive method raw weight: (hits + 1.0) / (tested + 30.0), normalized across three methods.
- Final empirical-Bayes prior strength 1.0.
- Window blend: 30% all-history, 20% recent-30, 20% recent-100, 10% recent-300, 20% exponential decay.
- Decay: exp(-age / 60.0) by draw count.
- Adaptive blend: methodWeight[0] × overall + methodWeight[1] × recent100 + methodWeight[2] × (0.60 × overall + 0.40 × recent100).
- When the source chi-square diagnostic is applicable and non-uniform at 0.05, final score is the 50/50 blended/adaptive value. The source Wilson-Hilferty critical-value approximation and applicability threshold expectedPerCode >= 5 are preserved.
- Candidate tie-break: score descending, recent-30 count descending, all-history count descending, three-digit code ascending.

## Golden and boundary tests

New files:
- app/src/test/java/com/lotosi/app/domain/SixNumberOnlineLogisticShadowEngineTest.kt — 4 tests
- app/src/test/java/com/lotosi/app/domain/ThreeDigitV32ShadowEngineTest.kt — 5 tests

Coverage:
1. G2 golden learned weights and Top-10 rank from fixed chronological draws.
2. Power special-number changes cannot alter main-number scores.
3. G2 rejects Lotto 5/35 and rejects a future draw beyond the frozen cutoff.
4. G3 golden Top-10, adaptive weights, backtest counts and uniformity applicability.
5. Max 3D and Max 3D Pro preserve separate product/pool/state lineage.
6. G3 rejects non-3D products, insufficient history and future cutoff leakage.
7. 000 and all other output tokens remain three-character Strings.

Local focused Kotlin harness: **9/9 PASS**. This is not canonical Gradle/Android CI and must not be reported as such.

## Explicitly not completed in this source-port step

- 3D scored-forecast positional feedback.
- Monte Carlo random-control execution and its retained report.
- Separate prospective Special-prize 3D method.
- Persistent shadow-run journal/receipt and UI entry point.
- P5 ticket/portfolio construction from per-number scores.
- Conversion of a Top-10 3D score list into a four-prize/20-token candidate payload.
- Production forecast routing, neural training, checkpoint resume or promotion.

These items are not silently replaced with new formulas. ForecastReceipt remains a freeze boundary only and will not be called until an approved candidate-to-ticket policy exists. G2/G3 here mean source-matched calculation cores are restored in SHADOW, not full production forecast delivery.

## Acceptance

- G1: DONE by owner acceptance.
- G2/G3 core source port: implementation added; exact canonical Android CI and Source Guard pending for the commit containing these files.
- Production forecast, training, checkpoint resume and promotion: DISABLED.
- No changes to the five-product catalog, six draw slots, three primary providers, 2-of-3 quorum, canonical history or production ingestion.
