# LOTOSI — Raw Lotto Session Audit
**Audit date:** 2026-12-16 (Asia/Ho_Chi_Minh)  
**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Reference main SHA:** `bbb37b0b353aeaef0bc822b36c24ac276d2dafb7`  
**Source run:** [49531049069 — LOTOSI Lotto 5/35 Scheduled Raw Capture](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/49531049069)  
**Artifact ID:** `16871824430` — `LOTOSI-Lotto-Session-Raw-Capture-49531049069`

## 1. Integrity and capture scope

- GitHub Actions artifact ZIP: 80,021 bytes; SHA-256 `715ad18a2824b24989af8c4f0fa7e88a7206dab78fc378e5e637ed169cbe2195`.
- Inner capture ZIP: 79,835 bytes; SHA-256 `9dd4cd86c06ae24c47d6df306d8d1e18991e72a058992e744096f87363b620d2`.
- Inner manifest: product `LOTTO_5_35`, local date `2026-12-15`, manifest slot `NIGHT_21`, capture timestamp `2026-12-15T18:37:00.978546+07:00`.
- Three HTTP 200 responses were captured. Their exact raw-body SHA-256 values are retained in the manifest and reproduced below.
- All three capture entries had `parserStatus=NOT_APPLIED_RAW_CAPTURE_ONLY`. This workflow did not parse results or perform 2-of-3 reconciliation.

## 2. Per-provider evidence

| Provider | Requested page | HTTP/body size | Content observed |
|---|---|---:|---|
| XSKT | `/xslotto-21h/ngay-15-12-2026` | 200 / 20,471 bytes | The 21h result page states “Không có kết quả nào được tìm thấy!”. No valid draw observation was extracted. |
| Minh Chính | `/xo-so-dien-toan/15-12-2026.html` | 200 / 245,103 bytes | Daily page contains Lotto 5/35 issue `#1069`, 15/12/2026 at 13:00; main `01 05 10 14 35`, special `09`. |
| Xổ Số Minh Ngọc | `/kqxs-lotto-535-ngay-15-12-2026` | 200 / 120,160 bytes | Daily page contains Lotto 5/35 issue `#01069 (13h)`, 15/12/2026; main `01 05 10 14 35`, special `09`. |

Raw SHA-256:
- XSKT: `97b7be34ed494d514323991475da9eb2c0e0cf818bcc241f925107699749bfac`
- Minh Chính: `b6a9e098b4b0724980f98c82ea7fb49bf2452d76378ef477d3e40505aa611f50`
- Minh Ngọc: `c2a694b167266e8e1fc29d285ce5acd82b7e97c815263d3d9a588551f6728b7b`

## 3. Audit finding — requested slot was incorrectly copied into source metadata

The workflow wrote `drawSlot=NIGHT_21` to all three items and the top-level manifest based on the scheduled/requested slot. This is not valid evidence of the actual draw slot on date-wide Minh Chính and Minh Ngọc pages.

The captured content shows:
- Minh Chính and Minh Ngọc both expose the same Lotto 5/35 product, natural Draw ID 1069, date 15/12/2026, 13:00 slot and complete result payload.
- Their source-provided ID strings differ only by zero-padding (`1069` versus `01069`); the natural numeric ID is 1069. Canonical display normalization remains the existing five-digit convention.
- These two pages therefore contain a **manual-review candidate pair for DAY_13**, not NIGHT_21.
- XSKT's requested NIGHT_21 page did not expose a draw result in this capture.
- The two 13:00 pages are still raw-only evidence. They have not been replayed through the production evidence admission path for this artifact and must not be declared Canonical TRUE from this manual inspection.

**Conclusion:** `capturedSourceCount=3` means three HTTP pages were downloaded. It does not mean three draw observations, three matching sources, or a verified NIGHT_21 draw. Do not turn the XSKT “no result found” page into `NOT_PUBLISHED` without the parser's exact negative-page validation. Do not carry the requested NIGHT_21 value onto date-wide page observations.

The Minh Ngọc page also shows five previous Lotto issues (`01068` to `01064`). They are one provider's history summary, not a multi-source 200-ID audit; slot identity and independent matching evidence are not established for those summary rows by this artifact alone.

## 4. Corrective change on the existing PR #31 branch

The raw-capture manifest contract is being corrected without changing provider URLs, schedules, result data, product scope, canonical schema, quorum or prediction logic:

- Store `requestedSlot` and `requestedSessionHourVietnam` as request context.
- Add `slotEvidencePolicy=REQUESTED_SLOT_IS_NOT_RESULT_EVIDENCE`.
- Do not write a `drawSlot` field at capture time.
- State explicitly that the parser must extract product, natural Draw ID, date, actual slot and result from each provider response.
- Add a CI regression requiring requested-slot metadata and rejecting assignment of the request slot as observed draw identity.

Existing raw artifact bytes are immutable and have not been edited.

## 5. Schedule timestamp discrepancy to investigate

The same manifest contains `scheduleExpressionUtc=30 14 * * *`, while its capture timestamp is `2026-12-15T18:37:00+07:00` (11:37 UTC). Those values do not align with a 14:30 UTC scheduled firing. Do not infer that a scheduled capture ran at its intended draw time until the workflow event timestamp and runner timestamp are reconciled. This is a separate timing audit; no schedule change is made here.

## 6. Readiness decision and next step

- Raw artifact integrity: PASS.
- HTTP page availability: 3/3.
- Parsed draw observations from this artifact: not run.
- Manually inspected exact DAY_13 result candidate: two matching third-party pages.
- Verified Canonical TRUE from this artifact: 0 (not admitted).
- Verified NIGHT_21 observation: 0.
- 199–200 parser-confirmed natural IDs per source/product: not demonstrated.
- 161 consecutive Canonical TRUE rows per stream / 805 total: not demonstrated.
- Production Data Pool / AI Training: remains blocked.

Next safe action is to validate the corrected workflow contract, then run the approved parser over immutable captures. The parser must assign the slot from each result card/page, retain rejected/unavailable observations separately, and only the existing exact-identity + exact-payload 2-of-3 verifier may admit Canonical TRUE.

No provider membership, source priority, source payload, schedule, canonical schema, quorum, forecast algorithm, model weights or training inputs are changed by this audit.
