# LOTOSI — Live Source Capture Audit — 2026-12-04

**Status: RESEARCH AUDIT ONLY — NOT CANONICAL HISTORY / NOT TRAINING ADMISSION**

## 1. Capture provenance

- Repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`
- Canonical branch: `main`
- Raw capture workflow: [#47354036547](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47354036547) — **SUCCESS**
- Artifact ID: `15851302325` (`LOTOSI-Approved-Provider-Raw-Capture`)
- Code/workflow HEAD used by capture: `d0ad751452a86496586e79a29db6d4e4f9b5af4b`
- Artifact ZIP SHA-256: `586a4edf3f7cb4cf6916f7db3bfba545c1b9c0cd9dcad4b2819313b03c28f31b`
- ZIP CRC: **PASS**, 10 members (manifest + 9 raw response bodies).
- Manifest target date: `2026-12-04`, timezone: `Asia/Ho_Chi_Minh`.
- HTTP capture: **9/9** responses HTTP 200.
- Raw body integrity: **9/9** byte counts and SHA-256 values match the manifest.
- Manifest includes requested URL, final URL, HTTP status, safe response headers, retrieval epoch/UTC, body byte count and SHA-256. Cookies/auth headers are not retained. The parser is not run by the capture workflow; `parserVersion=null` and `parserStatus=NOT_APPLIED_RAW_CAPTURE_ONLY`.

### Captured response routes

| Provider | Capture | Result |
|---|---|---|
| XSKT | `/ngay/4-12-2026` | HTTP 200; Age 0 |
| XSKT | `/xslotto-13h/ngay-4-12-2026` | HTTP 200; Age 150 |
| XSKT | `/xslotto-21h/ngay-4-12-2026` | HTTP 200; Age 710 |
| Minh Chính | daily results page | HTTP 200 |
| Minh Ngọc | Lotto 5/35 page | HTTP 200 |
| Minh Ngọc | Mega 6/45 page | HTTP 200 |
| Minh Ngọc | Power 6/55 page | HTTP 200 |
| Minh Ngọc | Max 3D page | HTTP 200 |
| Minh Ngọc | Max 3D Pro page | HTTP 200 |

XSKT's response `Age` values are retained as evidence. A no-cache request is now sent by the raw-capture workflow and by the Android HTTP client; the provider/CDN may still return an `Age` header. Do not treat retrieval time alone as proof that the source content was freshly generated.

## 2. Same-day exact-identity reconciliation

The following was obtained by inspecting the nine SHA-256-verified raw bodies. Identity key is exact `Product ID + Draw ID + local date + slot`. Equal number payloads do not merge different draw IDs.

| Product / draw identity | XSKT | Minh Chính | Minh Ngọc | Research quorum |
|---|---|---|---|---|
| Lotto 5/35 `01047`, 04/12, 13:00 | `01 05 13 19 32 + 09` | Same | No matching 13:00 block in the current Minh Ngọc page | **TRUE 2/3** |
| Lotto 5/35 `01048`, 04/12, 21:00 | `08 10 15 27 34 + 09` | Same | Same | **TRUE 3/3** |
| Mega 6/45 `01597`, 04/12, evening | `13 23 30 32 33 40`, exact draw `01597` | Same | Same `01597` and payload | **TRUE 3/3** |
| Mega 6/45 `01598`, 04/12 | No `01598` occurrence in any captured body | No observation | No observation | **NOT OBSERVED — no candidate record** |
| Max 3D `01167`, 04/12, evening | Same four prize groups | Same four prize groups | Same four prize groups | **TRUE 3/3** |

### 3D group payload for Max 3D #01167

All three providers expose the same values and grouping. Tokens remain strings so leading zeroes are preserved.

- SPECIAL: `769, 865`
- FIRST: `428, 557, 047, 662`
- SECOND: `574, 429, 098, 854, 383, 483`
- THIRD: `957, 413, 428, 055, 358, 397, 991, 782`

### Mega draw identity — corrected interpretation

All three approved providers label the 04/12 Mega result as draw `01597`, with payload `13 23 30 32 33 40`. The exact identity is **TRUE 3/3**. The earlier interpretation that XSKT exposed a separate `01598` was an inspection error and is superseded by the correction record at the end of this report. No `01598` token occurs in any of the nine captured `.response` bodies.

## 3. Schedule scope

The 04/12/2026 Friday capture produced current-day identities for:
- Mega 6/45;
- Max 3D;
- Lotto 5/35 13:00;
- Lotto 5/35 21:00.

Power 6/55 and Max 3D Pro content visible on provider category pages is dated 03/12/2026. Those are prior scheduled draws, not 04/12 identities, and are excluded from today's quorum.

## 4. Acceptance boundary

- The four exact current-day identities shown as TRUE are **source-quorum research findings only**.
- No separate Mega `01598` record is supported by this raw capture; do not create one.
- No canonical-history write was made.
- No Training Receipt or production training admission was created.
- No AI Training or model promotion was run.
- This audit does not prove that an on-device Manual Refresh has completed end-to-end. Android HTTP, parser, evidence-storage and SQLite unit/instrumentation tests are separate code acceptance gates.
- Do not modify algorithms, model weights, historical rows, product schedule, source quorum or training inputs based on this research capture.

## 5. Related implementation and CI

- Live raw capture date now follows `Asia/Ho_Chi_Minh`, rather than a hard-coded 03/12 date.
- Two dedicated XSKT Lotto routes are captured independently so 13:00 and 21:00 are not conflated.
- Raw capture uses bounded retry for transient GET timeouts.
- Android source HTTP requests now send `Cache-Control: no-cache` and `Pragma: no-cache`, in addition to `useCaches=false`.
- Clean Source Guard for the no-cache code commit: [#47354611086](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47354611086) — **SUCCESS**.
- Android CI for the no-cache code commit: [#47354610906](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47354610906) — **SUCCESS**, with 168/168 Unit and 11/11 API 35 instrumentation tests passing.



---

## CORRECTION RECORD — 04/12/2026 21:43:41 (Asia/Ho_Chi_Minh)

A byte-level re-review of the same raw capture resolved the apparent Mega draw-ID discrepancy.

- Capture artifact: run [#47354036547](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47354036547), artifact `15851302325`.
- ZIP SHA-256: `586a4edf3f7cb4cf6916f7db3bfba545c1b9c0cd9dcad4b2819313b03c28f31b`; ZIP CRC PASS.
- All nine raw response bodies independently rechecked against manifest byte counts and SHA-256: **9/9 PASS**.
- XSKT `xskt_aggregate.response`: 04/12/2026 Mega draw `#01597`, payload `13 23 30 32 33 40`; body SHA-256 `9f5620a05b9faef807885be07b2da8263ffc8361a164387b961fe68a6cd859f0`.
- Minh Chính `minhchinh_daily.response`: Mega draw `#1597`, same date and payload; body SHA-256 `25fe571810c382322ff655a151387bbdf5549bab56037b195c710a64c9558ac2`.
- Minh Ngọc `minhngoc_mega.response`: Mega draw `#01597`, same date and payload; body SHA-256 `1e3dfafb164ecab0ac7c4f6036ba81c7a81f3963d1a14630123205412a7d3005`.
- Literal `01598` occurrences across all nine `.response` bodies: **0**.
- Historical XSKT daily captures independently show Mega `#01594` on 27/11 and `#01596` on 02/12; the 04/12 `#01597` identity is consistent with the visible sequence.
- **Supersedes** the initial table interpretation and the earlier statement of a pending XSKT-only `01598`. Final result: Mega 6/45 04/12 draw `#01597` = **TRUE 3/3**; no separate `#01598` candidate is evidenced.
- This corrects only the research report interpretation. No app code, canonical history, schedule, schema, algorithm, weights, training inputs, Training Receipt or model promotion changed.
