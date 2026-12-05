# LOTOSI — G3 Prospective SPECIAL Shadow CI Acceptance

Date: 2026-12-06 (Asia/Ho_Chi_Minh)

## Decision
**PASS — source-matched prospective SPECIAL-prize ranker is accepted as an isolated G3 SHADOW calculation engine on exact code commit `4a73ddc58766897a39999c91f0d2ec74842eb5b0`.** This does not accept production integration, activate training, or authorize Promotion.

## Canonical source and implementation
- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`
- Branch: `main` only
- Code commit: `4a73ddc58766897a39999c91f0d2ec74842eb5b0`
- Commit message: `fix(g3): correct special shadow token typing`
- Added: one production Kotlin engine and one Kotlin unit-test file. Existing production files were not edited.
- Current tree inventory at acceptance: 225 tracked tree entries; 71 production Kotlin files; 51 unit-test Kotlin files; 8 instrumentation Kotlin files.

## CI results on exact code commit
- Android CI [#47546984614](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47546984614): **SUCCESS**; all workflow steps completed.
  - Android 11+ / API 30+ platform gate: PASS.
  - Approved-source raw capture acquisition, SHA-256-verified DOM fixture extraction and operational source scan: PASS.
  - Kotlin compilation: PASS.
  - Unit tests: **332 passed, 0 failures, 0 errors, 0 skipped** across 51 XML suite files.
  - Debug APK build: PASS.
  - Stable LOTOSI debug signing certificate: PASS.
  - Android API 35 SQLite instrumentation: **23 passed, 0 failures, 0 errors, 0 skipped**.
  - Total: **355/355 PASS**.
- Clean Source Guard [#47546984632](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47546984632): **SUCCESS** on the same exact code commit.
- G3 prospective SPECIAL golden/boundary tests in Gradle: **5/5 PASS**.

## Artifact verification
- GitHub artifact: `LOTOSI-Android-CI-Results`
- Artifact ID: `15944382376`
- Size: 2,901,561 bytes.
- GitHub digest: `sha256:a78922ce2915ac9b99dd5fc948e7ed168ab1f7d10152e7548de3d703e38460f4`.
- Independent download SHA-256: `a78922ce2915ac9b99dd5fc948e7ed168ab1f7d10152e7548de3d703e38460f4` (exact digest match).
- ZIP integrity: CRC PASS; 164 entries.
- Debug APK: `outputs/apk/debug/app-debug.apk`; 7,307,688 bytes; SHA-256 `5ca60efb1228d10cc7f6e7babf7821b7d9290caafff13a97d65492eb0a3fa7a4`.
- Unit report includes `ThreeDigitProspectiveSpecialShadowEngineTest` with five tests. Instrumentation XML reports 23 tests, zero failures/errors/skips.

## Source parity and scope
The implementation was compared against the exact historic source file:
- Archive SHA-256: `ce4e1feeaf59cab9dffd1df51585e0111d2e65761e140d5919c9b8cee6a301b4`.
- Source `LoteThreeDigitProspectiveForecastUseCase.kt` SHA-256: `ae7ba546220ef3c555529761110d60aff8b801827578669347a540e66c304e26`.

Preserved: 100-draw minimum; SPECIAL-only occurrence counts; all-history, recent-100 and 60/40 rankings; chronological development split `clamp(floor(0.7*N), 100, N-1)`; strict-prior prefixes; development hit definition; raw weight equation `0.5 + 10*hits/max(1, devN)`; normalized weights; score/count/numeric-code tie-break order; three-character zero padding.

The adaptation reads validated LOTOSI `DatasetSnapshot` and canonical prize-group key `SPECIAL`; records product, pool, slot, snapshot ID, fingerprint, cutoff and latest source draw. Max 3D and Max 3D Pro remain separate.

## Compile-fix traceability
The first attempt [#47546758539](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47546758539) failed at Kotlin compilation and skipped tests/build. The diagnostics were a String-vs-Regex matcher type and Int-vs-String membership comparison in development-hit counting. Commit `4a73ddc` corrected those types only; formulas, chronology, split, pool, weights and ranking order were not changed. The corrected exact commit then passed all canonical checks listed above.

## Explicit exclusions
- Output remains four separate Top-10 SHADOW rankings, not a 20-token four-prize result payload.
- No candidate ticket construction, ticket budget, ForecastReceipt, persistence, or production caller was added.
- Position-feedback ledger remains blocked: current typed LOTOSI snapshot has no product-scoped scored-forecast feedback contract. Historic selector was not ported because its product scoping is not proven safe.
- Monte Carlo random-control validation remains a separate pending subsystem with its own deterministic contract.
- No AI Training, neural checkpoint resume, learner-state persistence or Promotion is enabled.
- No existing production algorithms/weights, canonical history, approved provider roster, 2-of-3 quorum, product schedule/schema or production pipeline was changed.

## Acceptance boundary
The prospective SPECIAL-prize calculation engine plus its exact source-golden/boundary tests are **PASS in SHADOW**. Complete G3 integration, output assembly and production readiness remain unaccepted. AI Training and Promotion remain disabled.
