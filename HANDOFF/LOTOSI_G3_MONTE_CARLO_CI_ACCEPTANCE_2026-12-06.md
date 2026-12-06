# LOTOSI — G3 Monte Carlo Random-Control CI Acceptance

Date: 2026-12-06 (Asia/Ho_Chi_Minh)

## Decision
**PASS — deterministic Monte Carlo random-control SHADOW engine and golden/boundary tests pass canonical CI on the exact implementation commit.** This accepts only a validation/control diagnostic, not predictor training or promotion.

## Canonical source
- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`
- Branch: `main` only
- Exact implementation commit: `3411a03d4af1c82c5886ecb6914453cad6aa69b4`
- No side branch or parallel source tree.

## Workflow results
- Android CI [#47584691835](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47584691835): **SUCCESS** on the exact commit.
  - Approved-source immutable raw-capture acquisition, SHA-256-verified DOM fixture extraction and scan: PASS.
  - Android 11+ / API 30+ gate: PASS.
  - Kotlin compilation: PASS.
  - Unit Tests: **337 passed, 0 failures, 0 errors, 0 skipped**, across 52 XML suites.
  - Debug APK build: PASS.
  - Stable LOTOSI debug signing certificate: PASS.
  - Android API 35 SQLite instrumentation: **23 passed, 0 failures, 0 errors, 0 skipped**.
  - Total canonical tests: **360/360 PASS**.
- Clean Source Guard [#47584691823](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47584691823): **SUCCESS** on the same commit.
- Five Monte Carlo random-control golden/boundary tests are present in Gradle XML and passed.

## Artifact verification
- Artifact: `LOTOSI-Android-CI-Results`
- GitHub artifact ID: `15959134446`
- Size: 2,898,264 bytes; 166 ZIP entries; CRC: PASS.
- GitHub artifact digest: `sha256:718f3a0a8d69b1c8e3801480b19dad98565712a1abc77b1da27903126df4dcdc`.
- Independently downloaded SHA-256: `718f3a0a8d69b1c8e3801480b19dad98565712a1abc77b1da27903126df4dcdc` (exact digest match).
- Debug APK: `outputs/apk/debug/app-debug.apk`; 7,323,396 bytes; SHA-256 `9b65287dcf21e9538a42a1aaea686367fb2077c326da04d8d2dc4193df479c61`.
- Unit XML includes `ThreeDigitMonteCarloRandomControlShadowEngineTest`: five tests, zero failures/errors/skips.
- Instrumentation XML: 23 tests, zero failures/errors/skips.

## Source-matched behavior
- Historical archive SHA-256: `ce4e1feeaf59cab9dffd1df51585e0111d2e65761e140d5919c9b8cee6a301b4`.
- Historical `LoteThreeDigitOnlineLearningEngine.kt` SHA-256: `5bb8475f1b34a5debb04105914ad24e77530e5fec62a80b9e595cde0b28fb4d5`.
- One deterministic random unique Top-10 baseline per walk-forward target.
- 200 independently seeded, unique random Top-10 trials per target.
- Java `Random` and `Collections.shuffle` behavior and product display-name seed are preserved.
- Actual target set uses all distinct valid three-digit codes pooled across prize groups for the same product.
- Walk-forward begins after the strict-prior 50-draw training prefix.
- Max 3D and Max 3D Pro remain product/pool isolated.

## Golden fixture
On a deterministic 52-draw test snapshot (2 target draws):
- Max 3D: 400 Monte Carlo trials; 67 trials with at least one hit; 0.1675 any-hit trial rate; mean 0.1925 hits/trial.
- Max 3D Pro: 400 trials; 63 trials with at least one hit; 0.1575 any-hit trial rate; mean 0.1725 hits/trial.
These values prove deterministic implementation parity only; they do not measure real-world predictive quality.

## Acceptance boundary
The random-control diagnostic is **PASS in SHADOW**. It is not training data, does not modify predictor scores/weights, and does not authorize production integration, AI Training, checkpoint resume or Promotion.
