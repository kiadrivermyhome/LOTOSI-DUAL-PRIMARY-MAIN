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
| Mega 6/45 `01597`, 04/12, evening | XSKT shows a separate ID `01598` | `13 23 30 32 33 40` | Same `01597` and payload | **TRUE 2/3** for `01597` |
| Mega 6/45 `01598`, 04/12, evening | `13 23 30 32 33 40` | No `01598` observation | No `01598` observation | **PENDING**, XSKT only |
| Max 3D `01167`, 04/12, evening | Same four prize groups | Same four prize groups | Same four prize groups | **TRUE 3/3** |

### 3D group payload for Max 3D #01167

All three providers expose the same values and grouping. Tokens remain strings so leading zeroes are preserved.

- SPECIAL: `769, 865`
- FIRST: `428, 557, 047, 662`
- SECOND: `574, 429, 098, 854, 383, 483`
- THIRD: `957, 413, 428, 055, 358, 397, 991, 782`

### Draw-ID mismatch requiring follow-up

For Mega on 04/12, XSKT labels the matching number payload as draw `01598`; Minh Chính and Minh Ngọc label it `01597`. This is not normalized away. The `01597` pair satisfies 2/3 for its exact identity; the XSKT-only `01598` remains pending until separately corroborated. A later capture and independent dated history should be used to investigate the provider's draw-ID sequence. No history row should be written for `01598` based on this capture alone.

## 3. Schedule scope

The 04/12/2026 Friday capture produced current-day identities for:
- Mega 6/45;
- Max 3D;
- Lotto 5/35 13:00;
- Lotto 5/35 21:00.

Power 6/55 and Max 3D Pro content visible on provider category pages is dated 03/12/2026. Those are prior scheduled draws, not 04/12 identities, and are excluded from today's quorum.

## 4. Acceptance boundary

- The four exact current-day identities shown as TRUE are **source-quorum research findings only**.
- The Mega `01598` record remains PENDING and separate from `01597`.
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
- Clean Source Guard for the no-cache code commit: [#47354611086](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47354611086) — check final result before declaring current HEAD accepted.
- Android CI for the no-cache code commit: [#47354610906](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47354610906) — pending when this audit report was prepared.

