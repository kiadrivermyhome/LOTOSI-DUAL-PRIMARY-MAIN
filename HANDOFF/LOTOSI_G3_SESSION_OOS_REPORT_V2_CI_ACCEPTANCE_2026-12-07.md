# G3 SESSION-BOUND OOS / CI ACCEPTANCE — 2026-12-07

**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN` (Private)  
**Canonical branch:** `main` only  
**Accepted code commit:** `d922db89725296f96f46add08467f6991edc3929`  
**Timezone:** Asia/Ho_Chi_Minh

## 1. Exact CI evidence

- Android CI [#47682237611](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47682237611): **SUCCESS** on exact commit `d922db89725296f96f46add08467f6991edc3929`.
- Clean Source Guard [#47682237610](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47682237610): **SUCCESS** on the same commit.
- All main Android CI steps 14–21 passed: Android 11+ minimum platform; Kotlin compile; Unit Tests; Debug APK build; stable debug signing certificate; KVM; Android API 35 SQLite instrumentation; artifact upload.
- Independently parsed XML: **398/398 Unit Tests PASS + 23/23 Android API 35 instrumentation PASS = 421/421 PASS**. Failures=0, errors=0, skipped=0. Unit reports contain 57 XML suites.
- GitHub artifact ID: `16001583544`, name `LOTOSI-Android-CI-Results`, size **3,131,767 bytes**, 176 ZIP entries.
- Artifact SHA-256: `75395f7b0ea3de072f3b5cfdcdc55c748ab61a532c1c9df3f65f25930f739b03`; independently calculated and matches GitHub artifact digest. ZIP CRC test: PASS.
- APK extracted from that exact artifact: **7,896,236 bytes**, SHA-256 `8d80fa6d15949bc468f2a3d97c936cb9a64235f430fa794d05a27d210e31dcfe`.
- Installable file: `LOTOSI-debug-d922db8.apk`. CI signing-certificate verification passed.

## 2. Implemented G3 session-bound contracts

The target-session migration specification dated 2026-12-06 is now implemented and CI-accepted:

1. **Pre-draw identity:** `ThreeDigitTargetSessionKey` identifies product + local target date + configured draw slot + SHA-256 session digest. It does not invent the actual draw ID or exact draw timestamp.
2. **Candidate Bank v2:** predeclares an ordered, unique session set and OOS date range derived from local dates. Training freeze must precede the first publication window.
3. **Forecast Receipt v3:** stores the session key, no guessed actual draw ID/time, and a pre-window forecast creation/cutoff. SPECIAL-only and V3.2 SHADOW factories are session-aware.
4. **Evaluation:** continues to use the shared Forecast Evaluation repository. It binds the immutable Forecast v3 receipt to the canonical actual identity only after the actual result exists; actual draw timestamp must fall inside the configured publication window.
5. **Stored OOS:** Bank v2 joins Forecast v3 by exact session key and shared Evaluation receipt by forecast run ID, receipt SHA-256, product/date/slot and actual timestamp. Legacy Bank v1 continues to accept only Forecast v2 fixed-instant receipts. Mixed formats are rejected.
6. **OOS Report v2:** retains both the predeclared session key and the actual published draw ID/timestamp, plus Forecast/Evaluation/evidence lineage. Report v1 keeps its legacy byte layout.
7. **Inventory / Archive:** session-mode target count uses the number of predeclared sessions, not the empty legacy timestamp list. UI displays local date/slot labels and missing/ambiguous session coverage. The OOS action is enabled only when the exact stored receipt coverage qualifies.

Backward-compatibility boundary:
- Candidate Bank v1 remains in its original format.
- Forecast Receipt v2 remains in its original fixed-instant format.
- OOS Report v1 remains in its original format.
- No stored legacy record is rewritten or silently migrated; no mixed-format join is allowed.

## 3. Corrective test history

- Android CI #47681385275 on commit `56919dc7` identified 3 Unit Test failures. The comparator still had a redundant Bank v2 blocker; a legacy-rejection assertion depended on its exact message; the new session OOS integration test did not complete.
- Commit `0c03175fedaa4d286f790580d7b4500227962ee2` removed the redundant comparator guard and preserved the legacy rejection wording.
- The next run identified one remaining fixture problem: the fail-closed “missing Forecast” test evaluated before the bank's OOS end. Commit `d922db89725296f96f46add08467f6991edc3929` moved that fixture evaluation timestamp to after `bank.oosEndAt`, leaving production behavior unchanged.
- Final CI #47682237611 passed all 421 tests and all build/signing/instrumentation gates.

## 4. Source inventory at accepted code HEAD

- Git tree entries: **255**; blob files: **218**.
- Kotlin production files: **86**.
- Kotlin unit-test files: **57**.
- Kotlin instrumentation-test files: **8**.
- GitHub workflow YAML files: **5**.
- Handoff Markdown files before this acceptance document: **31**.
- Canonical branch list: exactly `main`.

## 5. Boundaries — what this acceptance does not claim

- This is software/CI acceptance for the G3 session-key, receipt, OOS and inventory contracts. It does **not** prove a real on-device G3 OOS has been run on the owner's private receipts.
- Device-private Bank/Forecast/Evaluation counts remain **UNKNOWN** until a real app-private backup is exported and inspected.
- Dashboard currently has a read-only G3 inventory and an explicit “Run stored OOS” action. The create-Bank, pre-draw Forecast freeze and post-publication Evaluation use cases are registered in `AppContainer`, but **their UI entry points are not yet wired into DashboardUiEvent/ViewModel/MainActivity**. Do not describe the entire authoring workflow as complete.
- No predictor equation, AI weight, training input, source quorum, provider roster, canonical history or production Training/Promotion behavior was changed or enabled.
- G3 output remains SHADOW/descriptive. OOS report status stays `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`.
- Branch protection has not been newly verified in this acceptance. The owner/admin must protect `main`, require Android CI + Clean Source Guard, and prohibit force-push/deletion.

## 6. Next non-phone work

1. Wire explicit G3 Candidate Bank declaration from approved product/scope/date/session inputs and the current source-defined method families; never invent methods or dates.
2. Wire true pre-draw snapshot + SPECIAL/V3.2 SHADOW Forecast freeze, requiring exact immutable snapshot and cutoff before publication-window open.
3. Wire post-publication Evaluation only from canonical `TRUE` actual records, reusing the shared Evaluation journal and exact evidence lineage.
4. Add read-only G3 OOS Report history to Archive, parallel to the existing P6 report history; no rerun or mutation from the history view.
5. Add end-to-end Dashboard/ViewModel and Android instrumentation acceptance for the new entry points.
6. Keep real-device receipt inspection and real G3 OOS execution as separate physical-device gates.

**Acceptance decision:** G3 session-mode storage, evaluation linkage, stored OOS and report v2 are CI-accepted on `d922db89725296f96f46add08467f6991edc3929`. Dashboard authoring entry points and physical-device validation remain OPEN.
