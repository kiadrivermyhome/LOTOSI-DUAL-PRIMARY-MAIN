# LOTOSI Historical Lotto 5/35 Slot Audit — 2026-12-04

## Scope and evidence

Inspected artifact `LOTOSI-Approved-Provider-Historical-Capture`, Actions run [47260186708](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47260186708), artifact ID `15804944411`.

- 17 dated raw HTTP responses across XSKT, Minh Chính and Xổ Số Minh Ngọc.
- All 17 responses returned HTTP 200.
- Every body byte count and SHA-256 in `manifest.json` was independently rechecked against the ZIP contents.
- ZIP SHA-256: `3b1dd65b06f50bf3d8129be92ee20cf298483e4f1cbf5bd65d1619e424db96f8`.
- Capture remains research evidence only; no production parser, canonical history write or AI training admission is authorized.

## Cross-provider draw reconciliation

Main numbers are shown as five values followed by the special value.

| Date | Slot | Draw ID (normalized) | Result | XSKT | Minh Chính | Minh Ngọc |
|---|---|---|---|---|---|---|
| 29/11/2026 | 13:00 | 01037 | 08 13 15 16 34 + 04 | Missing in aggregate response | Match (#1037) | Match (#01037) |
| 29/11/2026 | 21:00 | 01038 | 01 04 08 09 10 + 11 | Missing in aggregate response | Match (#1038) | Match (#01038) |
| 30/11/2026 | 13:00 | 01039 | 01 02 04 30 33 + 05 | Match | Match (#1039) | Match (#01039) |
| 30/11/2026 | 21:00 | 01040 | 03 06 11 21 25 + 12 | Match | Match (#1040) | Match (#01040) |
| 01/12/2026 | 13:00 | 01041 | 11 13 15 18 34 + 06 | Match | Match (#1041) | Match (#01041) |
| 01/12/2026 | 21:00 | 01042 | 04 06 26 28 32 + 09 | Match | Match (#1042) | Match (#01042) |
| 02/12/2026 | 13:00 | 01043 | 12 13 20 21 24 + 01 | Match | Match (#1043) | Match (#01043) |
| 02/12/2026 | 21:00 | 01044 | 05 19 20 24 35 + 01 | Match | Match (#1044) | Match (#01044) |
| 03/12/2026 | 13:00 | 01045 | 02 06 11 17 19 + 04 | Match | Match (#1045) | Match (#01045) |
| 03/12/2026 | 21:00 | 01046 | 18 19 20 29 30 + 07 | Match | Match (#1046) | Match (#01046) |

For 29/11, the XSKT daily response returned HTTP 200 but contained no `.result` Lotto blocks. The two other providers independently agree, but the XSKT observation is missing; do not represent it as a three-provider match. For 30/11 through 03/12, all three providers agree on both slots and all six values.

## Important DOM findings

### Xổ Số Minh Ngọc

Each dated Lotto page contains **two** product articles with the same product class `.vkt-lotto`, one explicitly labeled 21:00 and one 13:00. Each article contains its own draw ID, six tokens and prize summary. The 03/12 capture confirms:
- 21:00, draw `#01046`: `18 19 20 29 30 + 07`
- 13:00, draw `#01045`: `02 06 11 17 19 + 04`

This establishes that the dated page can expose both sessions; it does not establish a separate 13:00 URL.

### Minh Chính

Each dated daily page contains two distinct Lotto blocks. The enclosing block binds the product heading, draw ID, date, exact time and adjacent prize table. The observed IDs are rendered without leading zeroes (for example `#1045`), so normalization to canonical five-digit identity must be explicit and tested; retain the original source token as provenance.

### XSKT

The daily page exposes two separate `.result` blocks with explicit session markers and IDs on 30/11–03/12. The two dedicated 03/12 routes independently return one result each:
- `/xslotto-13h/ngay-3-12-2026` → `#01045`
- `/xslotto-21h/ngay-3-12-2026` → `#01046`

The 29/11 daily page did not expose a Lotto `.result` block in this capture despite HTTP 200. Treat this as missing evidence, not a negative draw or a parser success.

## Gate decision

**PASS — research-level cross-source agreement:** 8 of 10 slots have matching evidence from all three providers; the remaining 2 slots (29/11) match between Minh Chính and Minh Ngọc, with XSKT evidence absent.

**PASS — Minh Ngọc historical two-slot discovery:** dated Lotto page has both 13:00 and 21:00 article blocks for all five captured dates.

**NOT PASSED — production parser readiness:** these five dates are a bounded sample, not a long-range stability proof. The current workflow must be expanded only after this audit to capture more historical days and more than one draw per product. Selector ancestry, date normalization and missing-page handling still require offline contract tests.

**Training admission:** NOT AUTHORIZED by this audit. The capture is not yet a canonical verified history record or a training receipt. Existing 2-of-3, schema, provenance, chronology and admission controls remain mandatory.

## Follow-up offline slot contract

Added `tools/source-audit/test_historical_lotto_slots.py` to verify the five captured dates against the raw artifact. Local execution of the same checks against artifact `15804944411` produced **49/49 PASS**:

- Minh Ngọc: exact two article blocks per date, explicit time, five-digit draw ID, six result tokens, and per-body manifest SHA-256.
- Minh Chính: both observed source draw IDs and two Lotto prize tables per date, with source-specific four-digit display IDs normalized only for comparison.
- XSKT: per-body manifest SHA-256; exact 13h/21h draw IDs and six result tokens for 30/11–03/12; 29/11 missing Lotto blocks explicitly retained as missing evidence.
- The harness remains offline/read-only. Minh Chính's result table binding is not claimed by this test: it verifies the two source draw anchors and the presence of two prize tables, while the draw/result cross-source reconciliation remains the separately documented manual DOM audit.

The 49/49 result was a local execution against the downloaded Actions artifact. The GitHub Clean Source Guard for the new test file is tracked separately by commit SHA and run status. No production parser or training admission is enabled.

## New observation — 7-day recapture (04/12/2026)

The expanded raw capture (run 47262802893, artifact 15806728413) returned HTTP 200 for all 35 requested pages. Unlike the earlier five-day evidence snapshot, the newly fetched XSKT daily page and dedicated session pages now contain Lotto 5/35 records for 29/11/2026:

- 13:00, draw #01037: 08 13 15 16 34 + 04
- 21:00, draw #01038: 01 04 08 09 10 + 11

This is **new raw evidence**, not an authorized correction to the prior audit state. The previously recorded XSKT missing-evidence status for 29/11 remains unchanged and must not be auto-filled or silently overwritten. The new observations are quarantined pending independent review of exact URL, raw response, draw identity, source chronology and comparison against the two other providers. They do not alter canonical history, quorum receipts or AI Training.

The offline contract now explicitly quarantines 29/11 XSKT observations rather than treating their presence in a later capture as permission to rewrite the earlier missing-evidence record.

## Reconciliation of transient XSKT cache observations — 04/12/2026

A previous capture artifact returned XSKT 01/12 Lotto blocks repeating 29/11 IDs `#01037` and `#01038`; the discrepancy was initially quarantined. A later raw capture artifact (`47264021155`, artifact `15807263689`) returned the expected 01/12 identities on the daily page and both dedicated session URLs: 13h `#01041` (`11 13 15 18 34 + 06`) and 21h `#01042` (`04 06 26 28 32 + 09`). Therefore, do not classify 01/12 as a persistent stale-ID error. Retain the earlier response and its SHA-256 as transient cache/response-drift evidence; use the latest capture only as a new observation pending normal 2-of-3 reconciliation, not as an automatic canonical-history write.

The same latest capture returned no Lotto blocks on the XSKT daily or dedicated session pages for 29/11, while an earlier artifact had transiently returned `#01037/#01038` values. Keep 29/11 XSKT status as `MISSING / RESPONSE_DRIFT_QUARANTINED` until an independently reproducible source response and cross-provider reconciliation resolve the discrepancy. Never overwrite or promote either conflicting raw capture silently.

The earlier seven-day capture attempt failed because its audit contract incorrectly assumed XSKT had no Lotto blocks for 28/11. Inspection of the retained raw artifact from run `47263595796` shows the daily page and both dedicated session pages do contain 28/11 Lotto results: 13h draw `#01035` (`01 09 12 26 34 + 10`) and 21h draw `#01036` (`01 16 25 28 31 + 12`). These are newly observed raw evidence and must be independently reconciled before any canonical-history update; do not retain the obsolete `MISSING_EVIDENCE` conclusion.


## Independent reinspection of the 35-response artifact — 04/12/2026

Artifact: `LOTOSI-Approved-Provider-Historical-Capture`  
Workflow run: [47264288875](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47264288875)  
Artifact ID: `15808091828`  
Downloaded ZIP SHA-256: `4bb0f26c31bc9201b5dc6a51712b2592f7d683f1cad208629f30a94cdebedc28`

An independent local reinspection of the downloaded 35-response archive confirmed:
- 35/35 manifest entries have a body file and SHA-256; all body hashes and byte counts are present in the manifest.
- Across 27/11–03/12/2026, Minh Chính and Minh Ngọc independently expose both Lotto slots, with exact draw identity, date and six-token result matching the audit table for **14/14 slots**.
- XSKT daily pages expose matching identities and six-token results for **12/14 slots**.
- XSKT daily page for 29/11/2026 has no Lotto result blocks. The two 29/11 slots remain **MISSING / RESPONSE_DRIFT_QUARANTINED** for XSKT; do not infer or backfill XSKT evidence from other providers.
- No cross-provider result disagreement was observed in the 14 slots. The 29/11 slots have a 2-of-3 match from Minh Chính and Minh Ngọc; the missing XSKT observations remain explicit.
- This is still a bounded research audit. It does not create canonical history records, training receipts, or authorize Production Ingestion / AI Training.
