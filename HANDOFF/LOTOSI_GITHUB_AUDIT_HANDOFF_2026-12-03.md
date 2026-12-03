# LOTOSI — VERIFIED HANDOFF AFTER SOURCE-POLICY REPAIR
Date: 2026-12-03 (Asia/Ho_Chi_Minh)

## IMMUTABLE RULES
1. ONE canonical source tree and one accepted Master Baseline. No parallel source trees, duplicate baselines or unnecessary branches.
2. Three primary data sources only: XSKT.com.vn, Minh Chính, XoSo.xyz.
3. At least 2/3 primary sources matching for the exact same product, draw identity, date/time and draw slot = TRUE; eligible for AI training after schema, provenance, SHA-256 and chronology validation. All three are not required.
4. Other sources are backup/reference only; they do not replace the 2/3 primary quorum.
5. No excluded legacy lottery provider/data in operational code, tests, fixtures, source adapters, URLs, history, Feature Store, AI training, backtest/OOS, workflows or provenance.
6. Android minimum API 30 (Android 11+) only.
7. Do not change prediction algorithms, AI weights or production pipeline beyond minimal source-policy/provenance enforcement.

## Repository
- Repository: kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN
- Private; default branch main.
- Latest verified main HEAD: a20f93691c850446e27510acbad6e8764414095c.

## Audit findings and applied changes
Before repair:
- Repository had workflow/policy/readme/handoff/trigger/reference ZIP only; no actual Android Gradle project.
- Old Android workflow extracted the reference ZIP, patched Kotlin/test files, repackaged it and pushed changes back to main. This violated the single canonical source and reference-only ZIP rules.
- Old source guard scanned prose and its own workflow text and failed because of those matches.

Files updated directly on main:
1. SOURCE_POLICY.md — states exact 2-of-3 = TRUE and eligible for AI training, with schema/provenance/chronology checks.
2. .github/workflows/main.yml — removed ZIP extraction, ZIP bootstrap, source patching, repackaging and workflow self-push. Requires actual Gradle app on main and safely stops when missing. Uses read-only repository permission.
3. .github/workflows/source-policy.yml — scans operational source/test/config/data directories and checks that workflows do not use the reference ZIP as source/build input.
4. README.md — documents canonical main, three sources, 2/3 admission and reference-only ZIP.

## Actual CI evidence
- Clean Source Guard PASS: https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47152265392
  - Operational-path source scan: success.
  - Reference ZIP workflow-use check: success.
- Clean Source Guard PASS: https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47152258708
  - Both checks: success.
- Android Build and Test: https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47152249201
  - Checkout succeeded.
  - Precondition check stopped because no Gradle settings file, Gradle wrapper or app/src/main exists on main.
  - Compile, unit tests, instrumentation tests and APK build were skipped.
  - These are NOT PASS; Android build is blocked pending clean app source.

## Current tree at verified snapshot
- .github/workflows/main.yml
- .github/workflows/source-policy.yml
- HANDOFF/LOTOSI_CHAT_HANDOFF_2026-12-03_TRI_SOURCE.md (historical)
- LOTOSI_CI_TRIGGER.txt
- LOTOSI_MAIN_UPLOAD_PACKAGE_2026-12-03.zip (reference-only; not extracted or built)
- README.md
- SOURCE_POLICY.md

No settings.gradle(.kts), gradlew, gradle/wrapper/gradle-wrapper.jar or app/src/main was present.
The reference ZIP remains untouched and is not an application source or build input.

## Next steps
1. Fetch latest main HEAD before each write.
2. Obtain/prepare clean application source and review it before adding to canonical main; do not bootstrap from the old reference ZIP.
3. Implement XSKT.com.vn, Minh Chính and XoSo.xyz adapters only after verifying actual pages/endpoints and formats.
4. Implement deterministic exact-identity 2-of-3 reconciliation with tests:
   - matching pair => TRUE and learning eligible;
   - only one source => pending/unverified and not eligible;
   - unavailable/missing source alone is not conflict;
   - no matching pair => conflict/pending and not eligible;
   - preserve third-source dissent as audit evidence even when pair quorum passes.
5. Trace provenance/receipts through canonical history, Feature Store, training, backtest/OOS and forecast.
6. Run full source/secret scan and Android API 30+, compile, unit, instrumentation, APK only after real app source is present.
7. Report PASS only when actual logs show PASS.
8. Keep one source tree; no unnecessary branches.

## Verified status
- Clean Source Guard: PASS.
- Android compile/unit/instrumentation/APK: NOT RUN — blocked at project-presence precondition.
- Source adapter implementation and runtime 2-of-3 reconciliation: NOT IMPLEMENTED/NOT VERIFIED in current repository snapshot.
