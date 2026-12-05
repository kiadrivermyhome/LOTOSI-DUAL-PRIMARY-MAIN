# LOTOSI — G2/G3 SHADOW CI Acceptance
Date: 2026-12-05 (Asia/Ho_Chi_Minh)

## Decision
**PASS — isolated G2/G3 SHADOW calculation cores compile and pass canonical Android CI on the exact implementation commit.** This acceptance is limited to the two source-backed scoring cores and their golden/boundary tests. It does not accept or enable production forecasting, ticket construction, neural training, checkpoint resume, or Promotion.

## Canonical source
- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`
- Branch: `main`
- Implementation commit: `8548589eb8b9528e5208608bafb8f20954b17dff`
- Parent: `fe7e740afc35a983a3bb0bcd2c9ca1d09c4578e9`
- No side branch or parallel source tree was created.

## CI results on the exact commit
- Android CI run [#47544218649](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47544218649): **SUCCESS**.
  - Canonical main tree checkout and source-tree guard: PASS.
  - Android 11+ / API 30 platform gate: PASS.
  - Kotlin compilation: PASS.
  - Unit tests: **327 passed; 0 failures, 0 errors, 0 skipped** (50 XML suites).
  - Debug APK build: PASS.
  - Stable LOTOSI debug signing certificate check: PASS.
  - Android API 35 SQLite instrumentation: **23 passed; 0 failures, 0 errors, 0 skipped**.
  - Total canonical tests: **350/350 PASS**.
- Clean Source Guard run [#47544218662](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47544218662): **SUCCESS** on the same exact commit.
- The nine new golden/boundary tests passed in Gradle CI: G2 = 4/4; G3 = 5/5.

## Artifact verification
- Artifact: `LOTOSI-Android-CI-Results`
- GitHub artifact ID: `15943620296`
- Size: 2,876,486 bytes.
- GitHub artifact digest: `sha256:7ad08b60b000810155aae51abe3de13be8cfa49e550db2b1ce731f9e8f925bed`.
- Independently downloaded ZIP SHA-256: `7ad08b60b000810155aae51abe3de13be8cfa49e550db2b1ce731f9e8f925bed` (exact match); ZIP CRC check: PASS; 162 entries.
- APK: `outputs/apk/debug/app-debug.apk`; 7,279,984 bytes; SHA-256 `2969406ace760229e1a78e3c06afd4bc999a2e5670a2d6bd959a0546047f2859`.
- Instrumentation report XML: `outputs/androidTest-results/connected/debug/TEST-emulator-5554 - 15-_app-.xml`; 23 tests, zero failures/errors/skips. Test log ends with `OK (23 tests)`.

## Implemented and accepted in SHADOW
1. `SixNumberOnlineLogisticShadowEngine.kt`: pure calculation over validated LOTOSI DatasetSnapshot; accepts only Mega 6/45 and Power 6/55; scores main numbers only; Power special is excluded from main-number scoring; rejects unsupported products and future cutoff.
2. `ThreeDigitV32ShadowEngine.kt`: pure V3.2 ranking over a validated per-product snapshot; Max 3D and Max 3D Pro remain separate; preserves 3-character String tokens including `000`; rejects insufficient history and future cutoff.
3. Tests: four G2 and five G3 golden/boundary tests covering source-matched weights/ranks, product and pool separation, special-number isolation, leading zero preservation, minimum history, and temporal cutoff.

## Explicit exclusions / remaining work
- G2 emits per-number scores only. A ticket-size, combination-generation, portfolio or candidate-selection policy has not been approved; none is invented here.
- G3 emits Top-10 ranking only. It does not generate four prize-group predictions or a 20-token payload.
- Saved-forecast positional digit feedback, Monte Carlo random-control audit, prospective special-prize algorithm and P5 forecast-candidate/receipt integration remain separate work.
- No state or weights are persisted by either scorer. No production forecast caller was connected.
- AI Training, neural checkpoint resume and Promotion remain **DISABLED**.
- No existing production algorithm, weights, training inputs, canonical history, provider roster, 2-of-3 quorum, product schedule/schema or production pipeline was changed by this port.

## Acceptance boundary
This report marks the isolated G2/G3 SHADOW core implementation and its canonical build/test evidence **PASS**. It does not mean all G2/G3 product integration or P4 source-intake/ownership work is complete, and it does not authorize production operation.
