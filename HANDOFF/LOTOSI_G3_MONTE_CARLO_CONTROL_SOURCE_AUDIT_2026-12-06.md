# LOTOSI — G3 Monte Carlo Random-Control Source Audit
Date: 2026-12-06 (Asia/Ho_Chi_Minh)
Canonical repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`
Canonical branch: `main` only

## 1. Historical source
- Archive SHA-256: `ce4e1feeaf59cab9dffd1df51585e0111d2e65761e140d5919c9b8cee6a301b4`.
- Historical source: `LoteThreeDigitOnlineLearningEngine.kt`.
- Source SHA-256: `5bb8475f1b34a5debb04105914ad24e77530e5fec62a80b9e595cde0b28fb4d5`.

## 2. Source behavior preserved
The old learner executes one chronological walk-forward evaluation from target index 50 to the last draw. At each target:
1. It builds the actual set from all valid 3-character codes pooled across prize groups for that same product.
2. It creates one unique random Top-10 list by shuffling integers 000–999 with Java `Collections.shuffle` and seed `targetIndex * 1,000,003 XOR game.hashCode()`.
3. It runs 200 additional independent trials. Each trial samples exactly 10 unique integers with `java.util.Random.nextInt(1000)`, seed `targetIndex * 9,176,321 XOR game.hashCode() XOR 20,261,029`.
4. It records draws with any random hit, total trials with at least one hit, total matched codes across all trials, and the mean hits per trial.
5. It uses the legacy display names `Max 3D` / `Max 3D Pro` in the seed so each product has a deterministic, separate random stream.

## 3. LOTOSI typed adaptation
Added pure calculation-only engine:
- `app/src/main/java/com/lotosi/app/domain/ThreeDigitMonteCarloRandomControlShadowEngine.kt`
- Golden/boundary tests:
  `app/src/test/java/com/lotosi/app/domain/ThreeDigitMonteCarloRandomControlShadowEngineTest.kt`

The engine accepts only a validated single-product `DatasetSnapshot`, enforces that product's configured draw schedule and pool, preserves leading-zero string tokens, and rejects future-cutoff snapshots. It returns descriptive random-control diagnostics in SHADOW mode. It does not change V3.2 ranking scores or adaptive method weights.

## 4. Golden source parity
The fixture has 52 draws and 20 pooled unique three-digit codes per draw. The legacy Java seed/shuffle sequence yields:
- Max 3D: 2 targets; one-shot random Top-10 = 0 hit draws / 0 matched codes; 400 Monte Carlo trials; 67 trials with any hit; 2 draws with any Monte Carlo hit; mean hits/trial = 0.1925; any-hit trial rate = 0.1675.
- Max 3D Pro: 2 targets; 400 Monte Carlo trials; 63 trials with any hit; mean hits/trial = 0.1725; any-hit trial rate = 0.1575.

The test fixtures calculate a known result set with deterministic Java-compatible PRNG seeds; a repeated evaluation of the same snapshot must produce exactly the same output.

## 5. Explicit scope boundary
- This is a baseline/control audit only, not a forecaster and not a source of training labels.
- It does not change adaptive weights, model selection, model state, history or receipts.
- It is deliberately separate from G3 prospective SPECIAL Top-10 scoring; the V3.2 control uses all-prize pooled draw codes.
- Saved-forecast positional feedback remains separate. The historical feedback event is scoped by the surrounding per-product learner loop and saved forecast product field; LOTOSI still needs a typed immutable Top-10 prospective receipt/evaluation journal before that event can safely be fed to walk-forward learning.
- AI Training, checkpoint resume, production forecast integration and Promotion remain disabled.
- No 3D ticket-size or 20-token prize-group payload is invented.

## 6. CI acceptance rule
The exact commit must pass Android 11+ gate, Kotlin compile, full unit suite, APK build/signature, API 35 instrumentation, and Clean Source Guard. The output test XML must include all five Monte Carlo golden/boundary tests. Until then this audit is a candidate port only.


---

## 7. Exact CI acceptance — 2026-12-06

The source-matched Monte Carlo random-control SHADOW engine is **CI-ACCEPTED** on exact code commit `3411a03d4af1c82c5886ecb6914453cad6aa69b4`.

- Android CI [#47584691835](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47584691835): SUCCESS.
- Clean Source Guard [#47584691823](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47584691823): SUCCESS on the same commit.
- 337 unit + 23 API 35 instrumentation = 360/360 PASS; no failures/errors/skips; all five Monte Carlo-specific tests passed.
- Artifact `15959134446`: SHA-256 `718f3a0a8d69b1c8e3801480b19dad98565712a1abc77b1da27903126df4dcdc`; ZIP CRC PASS; 166 entries.
- APK SHA-256 `9b65287dcf21e9538a42a1aaea686367fb2077c326da04d8d2dc4193df479c61`.
- This control is descriptive validation only, not predictor training. Full feedback learning/rotation remains a separate pending integration. Its correct scope and test gates are recorded in `HANDOFF/LOTOSI_G3_FEEDBACK_LEARNING_ROTATION_CONTRACT_2026-12-06.md`.
