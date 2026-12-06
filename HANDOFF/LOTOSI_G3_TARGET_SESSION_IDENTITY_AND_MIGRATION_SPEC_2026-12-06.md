# LOTOSI G3 — Target Session Identity and Backward-Compatible Migration Specification

**Date:** 2026-12-06 (Asia/Ho_Chi_Minh)  
**Canonical repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Branch:** `main` only  
**Status:** DESIGN SPECIFICATION — implementation must pass the versioned migration test matrix before new G3 Banks or Forecasts are created.

## 1. Problem statement

The canonical product policy explicitly says that the 18:00–18:30 entry for Power 6/55, Max 3D Pro, Mega 6/45 and Max 3D is a publication/draw window, not proof of an exact draw timestamp. The source-published actual draw timestamp must be retained when available.

The current G3 implementation instead treats the slot `windowStart` as the exact target instant in four connected areas:

1. `ThreeDigitCandidateBankCodec` stores `expectedTargetDrawAts` and requires every instant to equal `slot.windowStart`.
2. `ThreeDigitTopTenForecastReceiptCodec` requires `targetDrawAt` to equal local target date at `slot.windowStart`.
3. `EvaluateThreeDigitTopTenForecastUseCase` requires the canonical actual `drawAt` to equal the frozen `targetDrawAt`.
4. `ThreeDigitCandidateBankOosInventory`, stored runner and OOS report codec index/validate targets using that same exact instant.

This is an incorrect identity boundary: before a draw, the app knows the intended product/date/slot; the exact timestamp and possibly source draw ID belong to the actual result after publication. The implementation must not manufacture an exact timestamp from the start of a window.

## 2. Canonical identity model

Introduce one typed domain value:

`ThreeDigitTargetSessionKey(productId, targetLocalDate, drawSlot)`

Its canonical serialization is UTF-8:

`LOTOSI-G3-SESSION-V1\n<productId>\n<YYYY-MM-DD>\n<drawSlot>`

Its `sessionKeySha256` is lowercase SHA-256 of those bytes. The human-readable fields remain present in the typed receipt; SHA-256 is the deterministic index/deduplication key, not a replacement for the identity fields.

**Pre-draw identity fields:**
- product ID;
- target local date in `Asia/Ho_Chi_Minh`;
- explicit configured draw slot;
- publication-window start and end copied from the approved product/slot catalog;
- session-key digest.

**Actual identity fields (bound only after publication):**
- actual source-confirmed draw ID (or the policy's deterministic product/date/slot identity only when the source supplies no draw ID);
- exact source-published actual draw timestamp;
- source provider identities, immutable raw evidence references/digests and canonical verification receipt;
- canonical actual status `TRUE`.

These are different data phases. Never fill the actual draw ID or actual timestamp with the session key, window start or an inferred time.

## 3. Source-policy schedule binding

All session validation must use the existing `LotteryProduct` / `DrawSlot` catalog and `Asia/Ho_Chi_Minh`. Do not copy a second handwritten schedule into the G3 codecs.

| Product | Allowed days | Slot | Allowed actual publication time |
|---|---|---|---|
| Power 6/55 | Tuesday, Thursday, Saturday | EVENING | 18:00–18:30 inclusive |
| Max 3D Pro | Tuesday, Thursday, Saturday | EVENING | 18:00–18:30 inclusive |
| Mega 6/45 | Wednesday, Friday, Sunday | EVENING | 18:00–18:30 inclusive |
| Max 3D | Monday, Wednesday, Friday | EVENING | 18:00–18:30 inclusive |
| Lotto 5/35 | Every day | DAY_13 | 13:00 only |
| Lotto 5/35 | Every day | NIGHT_21 | 21:00 only |

The Lotto 13:00 and 21:00 sessions are different session keys even on the same date. Never merge them or treat one as a fallback for the other.

For current LOTOSI G3 only Max 3D and Max 3D Pro are accepted by the existing Candidate Bank domain. The other table rows are stated to define the canonical schedule boundary, not to authorize G3 for other products.

## 4. Versioned write/read contract

Do not mutate the semantics of a released codec format in place. New writes must carry explicit version markers and old records must retain their existing interpretation.

### 4.1 Candidate Bank

- Candidate Bank codec v1 remains readable as `LEGACY_FIXED_INSTANT`.
- Candidate Bank codec v2 stores an ordered list of unique, chronological `ThreeDigitTargetSessionKey` values instead of `expectedTargetDrawAts`.
- The OOS start/end range is derived from the first and last session keys in the predeclared target list; it must not be an inferred actual timestamp.
- Validate each session's product, local date, configured slot and scheduled weekday against the catalog.
- Require declaration and training-freeze chronology to precede the first target session's publication-window start.
- The bank digest is calculated from its exact format-specific bytes. Do not recompute a v1 bank ID using v2 semantics.
- New v2 Candidate Banks must be rejected if target session keys are duplicate, out of chronological order, off schedule, cross-product, cross-slot or outside the declared OOS session range.

### 4.2 G3 Forecast Receipt

- Existing G3 Forecast receipt formats remain readable in their legacy fixed-instant mode and preserve exact encoded bytes, receipt SHA-256 and `forecastRunId`.
- New Forecast receipt codec v3 carries the session key, target local date, slot and configured window bounds.
- An optional pre-known target draw ID may be recorded only when an approved source has genuinely published it before the freeze. Otherwise it remains absent; do not synthesize it.
- Forecast creation time must precede the publication-window start. Input cutoff must not be after forecast creation, and every input draw remains strictly before the target session and no later than the snapshot cutoff.
- The frozen candidate ranking, model/predictor identifiers, score-policy version, full ranking, input snapshot ID and history fingerprint remain immutable and unchanged in meaning.
- Do not create/freeze a session Forecast retroactively after its publication-window start. The receipt must prove that the forecast was actually frozen in advance.

### 4.3 Exact-target Evaluation

For a session-mode Forecast, the evaluator must:
1. Re-read the exact canonical actual row from the canonical history reader.
2. Require `TRUE`, valid schema, source-evidence integrity and exact product/pool.
3. Derive the actual local date in `Asia/Ho_Chi_Minh` and create the same `ThreeDigitTargetSessionKey` using actual product/date/slot.
4. Require this actual session key to equal the frozen Forecast session key.
5. Require the source-published actual timestamp to fall inside the configured window (inclusive bounds for the 18:00–18:30 session; the two Lotto slots have a single configured time).
6. If the Forecast froze a genuinely pre-known draw ID, require exact equality with the actual draw ID. If not, bind the actual source-confirmed draw ID now.
7. Persist the existing shared `ForecastEvaluationStore` receipt with the exact actual identity, timestamp, payload and source evidence digests.

Do not use `actual.drawAt == windowStart` for session-mode receipts. Keep the exact timestamp in the Evaluation receipt for audit and downstream chronology. Legacy Forecasts must continue to use their old exact-instant matching path.

### 4.4 Candidate OOS runner and inventory

- V2 Candidate Banks select Forecast receipts by session key, not by timestamp guessed from the slot.
- Every expected session must resolve to exactly one valid Forecast receipt.
- Every Forecast must resolve to exactly one Evaluation receipt with the same forecast run ID, receipt digest, session key, scope, product, pool and slot.
- Evaluation's actual draw ID and source-published timestamp remain distinct fields, and the actual timestamp must be inside the session window.
- Missing, duplicate, ambiguous, orphan, corrupt or mixed-format records fail closed.
- A legacy v1 Bank may be compared only with legacy fixed-instant Forecast receipts and matching legacy Evaluation records. Do not silently pair v1 and v2 formats.
- Inventory coverage must be indexed by session key and Evaluation version. UI should show the local target date and slot; show actual draw ID/time separately after evaluation.

### 4.5 OOS Report

- Existing OOS report v1 remains readable and is validated with its legacy fixed-instant rules.
- New report v2 stores both `targetSessionKey` and the actual `targetDrawId` / exact `targetDrawAt`, alongside the Forecast receipt digest, Evaluation ID, snapshot ID, history fingerprint and actual source-evidence SHA-256 map.
- Report v2 revalidates its target session and actual timestamp against the same product/slot window rules. It must not require the actual timestamp to equal the window start.
- Keep the existing `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED` status. The migration does not authorize AI Training, checkpoint resume, Champion promotion or production weights.

## 5. Backward-compatible migration policy

Immutable files must not be rewritten in place or silently normalized.

1. Keep the original device backup ZIP unchanged and retain its archive SHA-256.
2. Decode each record with its own stored codec version. Unknown or malformed versions reject the inventory.
3. A v1 Bank/Forecast/Report is represented internally as `LEGACY_FIXED_INSTANT`; preserve original IDs and bytes.
4. A v2 Bank can be introduced only with new session keys. Do not mutate a persisted v1 Bank's expected-target instants in place.
5. A v3 session Forecast is linked only to a v2 session Bank. A v1 fixed-instant Forecast is linked only to a v1 legacy Bank unless a separately reviewed compatibility adapter proves an exact lossless relation.
6. Evaluation records remain in the one shared authoritative Evaluation journal. Do not create a duplicate G3 outcome journal.
7. If any record cannot be mapped without guessing a draw ID/time or target session, mark it `MIGRATION_REVIEW_REQUIRED` and exclude it from OOS/Training.
8. Any export/migration copy is staged separately; verify record counts, digests, all cross-store references, semantic equality and read-back before it can be selected by runtime.
9. Preserve original stores as rollback evidence. No delete, overwrite or automatic downgrade.

## 6. Mandatory regression matrix

### Session key and schedule
- Same product/date/slot always yields the same session key.
- Different product, date or slot yields a different key.
- Lotto DAY_13 and NIGHT_21 never collide.
- Correct day/slot accepted; off-schedule date, wrong product and wrong slot rejected.
- No assumption that 18:00 is the actual draw timestamp.

### Actual timestamp binding
- 18:00:00, 18:03:00 and 18:30:00 in-window timestamps accepted for a 18:00–18:30 session.
- 17:59:59 and 18:30:01 rejected.
- The actual timestamp is preserved unchanged in canonical history, Evaluation, OOS target references and reports.
- Actual source draw ID matches a pre-known ID when present; otherwise the exact actual ID is recorded at evaluation.
- Two provider pages with mismatched identity/evidence never create a `TRUE` row; session key alone is not verification.

### Pre-draw/no-future-leakage
- Forecast created before the window with input cutoff before target session accepted.
- Forecast created at/after window start rejected.
- Input draw at/after the target session rejected.
- Evaluation before actual draw time rejected.
- Evaluation for the next date or other slot rejected, even if the product ID is the same.

### Cross-version and migration
- Golden v1 Bank/Forecast/Report decode fixtures retain original IDs and exact bytes.
- Golden v2 Bank / v3 Forecast / v2 Report encode-decode-encode is byte-identical.
- v1 Bank + v3 Forecast is rejected unless an explicit lossless compatibility case is proven.
- v2 Bank + v1 Forecast is rejected by default.
- Corrupt file, unknown codec version, duplicate session, ambiguous Forecast, orphan Evaluation, tampered evidence hash and mixed Evaluation version all fail closed.
- Migration staging leaves all original store files byte-identical.

## 7. Implementation gate

This specification is derived from the current LOTOSI source-policy window semantics and the current G3 code paths. It is not an assertion that the current app already supports session identity.

**Before implementation is accepted:**
- add the typed session-key codec and tests;
- add versioned v1/v2 Bank, v2/v3 Forecast and v1/v2 OOS Report codecs with exact legacy decoding;
- update evaluator, runner and inventory to support strict format separation;
- test all matrix cases above;
- pass Android 11+ gate, full Unit Tests, Debug APK/signature, API 35 SQLite instrumentation and Clean Source Guard on the exact same source commit;
- verify no existing immutable files or training/model semantics were changed.

Until that gate passes, do not create new G3 candidate banks or freeze new session-mode forecasts. The current read-only inventory and stored OOS action remain available for existing legacy receipts; real OOS stays blocked until the physical backup's real receipts are inspected.
