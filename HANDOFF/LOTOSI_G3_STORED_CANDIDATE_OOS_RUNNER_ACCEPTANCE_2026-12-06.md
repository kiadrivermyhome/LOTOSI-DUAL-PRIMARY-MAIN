# LOTOSI G3 Stored Candidate OOS Runner — CI Acceptance
Date: 2026-12-06
Status: **CODE AND CI ACCEPTED — SHADOW ONLY**

## Canonical baseline
- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`
- Branch: `main` only
- Accepted source commit: `656d54a8d21ece4d4f304d9a49ea72bcf7fe2e44`
- Parent commit: `07f877ba06ed05f8f531ca7ab4f87bd63819d074`
- Branch Protection remains `main.protected=false`; repository owner must enable the required ruleset/branch protection manually.

## Delivered changes
1. Added `RunStoredThreeDigitCandidateBankOosUseCase` and wired it through `AppContainer.runStoredG3CandidateBankOos`.
2. Runner reads the predeclared Candidate Bank, immutable G3 Forecast journal and shared Forecast Evaluation journal. It does not generate forecasts, synthesize actual results, fetch providers, evaluate a draw, alter model weights or start training.
3. Runner fails closed on corrupt journal entries, missing target forecasts, ambiguous forecasts, missing/ambiguous linked Evaluation receipts, orphan G3 outcomes, mismatched parent forecast digest or mismatched exact target identity.
4. The runner passes only the exact ordered stored receipts to the existing compare-and-persist use case. Reports remain append-only, content-addressed, replay-idempotent and read-back verified.
5. Candidate OOS bootstrap gate is now **10,000–100,000 iterations** in the runner, comparator and report codec. The shared generic statistical calculator retains its existing broader contract; this stricter minimum applies to Candidate Bank OOS.
6. OOS report validation now recomputes the exact 1,000-population / Top-10 hypergeometric expected hits, checks candidate hits against actual-code count, recomputes the Holm family adjustment and prevents inferential fields on insufficient samples.
7. Added four runner tests covering persisted success/replay, missing Forecast/Evaluation, ambiguous Forecast, orphan Evaluation, corrupt journal and rejection of 9,999 bootstrap iterations.

## Exact CI evidence on accepted source commit
- Android CI run: https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47614422755 — **SUCCESS**
- Clean Source Guard run: https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47614422781 — **SUCCESS**
- Android minimum platform/API 30 check: PASS
- Kotlin compile: PASS
- Unit tests: **358 passed; 0 failures; 0 errors; 0 skipped**
- Android API 35 Instrumentation: **23 passed; 0 failures; 0 errors; 0 skipped**
- Debug APK build: PASS
- Stable LOTOSI debug signing certificate check: PASS
- OOS runner test class: **11 tests; 0 failures; 0 errors; 0 skipped**

## CI artifact and APK integrity
- GitHub artifact: `LOTOSI-Android-CI-Results`
- Artifact ID: `15973052318`
- Artifact URL: https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47614422755/artifacts/15973052318
- Artifact archive SHA-256: `cef4982fc4de9f16a2b15394c5c22ef41b3a91ac687c883e4e4c8bd54c415bc4`
- APK: `app-debug.apk`
- APK size: `7,643,720` bytes
- APK SHA-256: `83fd926e7ee831caa7e302b1cdfd9201069d0721402e67c3e2be36a948039961`
- APK CRC32: `c9a382ce`
- The uploaded artifact ZIP contains 172 entries. Artifact retention shown by GitHub: expires 2026-12-20.

## Source tree inventory at accepted source commit
- Tracked files: 205
- Kotlin production files: 80
- Kotlin unit-test files: 55
- Kotlin instrumentation-test files: 8
- GitHub Actions workflows: 5
- Handoff documents before this acceptance note: 26
- With this note, HANDOFF contains 27 Markdown documents.

## Acceptance boundary and remaining work
- This acceptance covers the stored OOS runner code path, its tests, Android build and CI. It does **not** claim that a real qualifying OOS history has already been run or that any candidate has outperformed the baseline.
- The report certification remains `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`.
- G2/G3 remain isolated SHADOW diagnostics. No AI trainer, checkpoint resume, Champion selection or production promotion is enabled by this change.
- A real OOS run still requires a persisted predeclared bank plus complete, verified, exact-target Forecast and Evaluation receipts for every expected target. Missing or corrupt evidence blocks the run.
- No branch was created. Continue from canonical `main`; do not fork parallel source trees.
