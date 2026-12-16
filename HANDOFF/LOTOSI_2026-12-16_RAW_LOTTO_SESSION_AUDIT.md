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


## 7. Verified parser-depth snapshot — 15 live index pages

Source: PR validation run `49679036140`, exact checked-out PR head `08b25219bfa3685c7fefc90113a17c48bf96f56d`, using immutable source-capture artifact `16851632813`. This is a parser fixture snapshot from the 15 verified index pages; it is not a current full-history Raw Lake crawl.

| Approved provider | MEGA 6/45 | POWER 6/55 | MAX 3D | MAX 3D PRO | LOTTO 5/35 |
|---|---:|---:|---:|---:|---:|
| XSKT.com.vn | 200 | 200 | 200 | 200 | 199 |
| Xổ Số Minh Ngọc | 1 | 1 | 1 | 1 | 1 |
| Minh Chính | 1 | 1 | 1 | 1 | 1 |

Interpretation:
- The counts are parser-produced source observations from those index pages, not Canonical TRUE rows.
- XSKT supplied 999 parsed observations across five products. Each other provider supplied only one parser observation per product in this snapshot.
- One additional XSKT Lotto card, Draw ID `00964`, was rejected because the payload did not contain exactly five main numbers plus one special number. It remains rejected; no values were inferred or truncated.
- This disproves any claim that all three providers already supplied 199–200 parsed Draw IDs per product. The two secondary providers need deeper evidence from direct product/date result-page queries, not link-following. Do not synthesize URL pagination or Draw IDs.

The same validation produced 1,009 observations, 999 distinct identity keys, 5 exact 3-of-3 TRUE identities, 994 PENDING and 0 CONFLICT. The five TRUE identities were:
- LOTTO_5_35 — `01069`, 2026-12-15, `DAY_13`.
- MAX_3D — `01171`, 2026-12-14.
- MAX_3D_PRO — `00817`, 2026-12-12.
- MEGA_6_45 — `01601`, 2026-12-13.
- POWER_6_55 — `01436`, 2026-12-12.

For each of these five identities, all three approved providers agreed in that captured-index fixture. This is only one verified identity per product, not a 161-draw contiguous window. The run explicitly reported `canonicalRowsCreated=0`; it did not create production Canonical History or enable AI Training.

## 8. Validation after requested-slot contract correction

On PR head `b4d6361b20bf9f32955bad891b756b8894832986`:
- LOTOSI Data Pool Validation run `49693036028`: SUCCESS.
- Data Pool builder tests: 36/36 PASS.
- Server ingestion tests: 46 executed, 44 PASS + 2 fixture-dependent SKIPPED because the optional live fixture was not supplied to this suite.
- The earlier failing Data Pool run `49692842796` was caused by a legacy assertion expecting the old warning substring `No parsing, 2-of-3 result`; the raw-capture warning was restored to the compatible phrase, and the contract test was extended to verify `requestedSlot` and prevent `drawSlot` misclassification.
- CodeQL run `49693036063` was still pending at the time of this report. Clean Source Guard most recently passed on ancestor head `9e068ec9607bd2e7af106793e19262af62297bcb`; Android CI also has a prior successful run on older head `08b25219bfa3685c7fefc90113a17c48bf96f56d`. Do not describe all four checks as passing on `b4d6361...`.

The PR is still OPEN/DRAFT and unmerged. Canonical `main` remains `bbb37b0b353aeaef0bc822b36c24ac276d2dafb7`. No production Release or `data-pool-current` has been published.

## 9. Direct result-search live audit — first PR-only run

**Run:** [49712755282 — LOTOSI Server-Side Data Ingestion](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/49712755282)  
**Checked-out source commit:** `f905927cfc3a410bcdfad0f75ded9c3db92384e3`  
**Artifact:** `LOTOSI-PR-Live-Result-Search-49712755282` (artifact ID `16959847493`)  
**Outer artifact SHA-256:** `4990150ce83865fc9b329766b90b73674b97044a7b2a2c2592766665fc4abe71`  
**Inner RAW archive SHA-256:** `346e7379979988ef5fabca71309cb669621d02c16110f2116626f8423a89720d`

This PR-only run captured 15 discovery indexes and made 29 direct date-page requests, yielding 44 immutable captures and 40 raw bodies. It parsed results from every complete card in index pages and dated result pages. It did not follow any HTML `href`.

### Parsed depth by source × product

| Source | MEGA 6/45 | POWER 6/55 | MAX 3D | MAX 3D PRO | LOTTO 5/35 |
|---|---:|---:|---:|---:|---:|
| XSKT — parsed / contiguous | 204 / 4 | 203 / 200 | 200 / 200 | 202 / 200 | 199 / 106 |
| Minh Ngọc — parsed / contiguous | 10 / 10 | 10 / 10 | 10 / 10 | 10 / 10 | 10 / 10 |
| Minh Chính — parsed / contiguous | 5 / 5 | 5 / 5 | 5 / 5 | 5 / 5 | 6 / 6 |

The 199–200 target was reached by XSKT Power, Max 3D and Max 3D Pro in this sample only. The remaining 12 streams did not reach the 199 target. These are parser result-card counts, not URL/page counts and not Canonical TRUE counts.

### Reconciliation and admission

- Source observations: `1,123`.
- Distinct identities: `1,012`.
- Exact 2-of-3 TRUE: `50`.
- PENDING: `962`.
- CONFLICT: `0`.
- Invalid capture/card count: `1` — XSKT Lotto Draw ID `00964`.
- 161-consecutive-TRUE source window: `false`.
- Canonical rows created: `0`.
- Canonical database ready: `false`.
- Data Pool ready: `false`.
- AI Training admission: `false`.

### Outstanding identities requiring direct dated queries

1. **XSKT Mega:** 204 parsed observations, but only 4 consecutive from latest Draw ID `01601`. The first gap is `01597`. Direct date-page backfill is required to establish the provider-issued identity/result; do not infer it from another provider or from a link.
2. **XSKT Lotto:** 199 parsed observations, but only 106 consecutive from latest Draw ID `01070`. Draw ID `00964` remains rejected because the captured XSKT result card contains seven numeric tokens, not the required five main numbers plus one special number. No token was removed or rewritten.
3. **Minh Ngọc:** visible `a.vlitem` history cards are now parsed from the same HTML response. The parser reads card text/Draw ID/date/slot/result and never requests `href`. This raised the parsed depth from 1 to 10 per product in the sample.
4. **Minh Chính:** the dated result pages are product-specific; the Lotto page can return both 13h and 21h cards. The first one-day direct search found 5–6 parsed IDs per stream.

This one-day run is a live parser/capture validation, not a completed 20-day historical backfill. A later PR-only run is configured to search 20 calendar dates per stream. That run remains RAW-only and uploads a PR artifact; it does not publish a Release, Canonical SQLite or Data Pool.

At this audit point PR #31 is still OPEN/DRAFT and unmerged. `main` remains `bbb37b0b353aeaef0bc822b36c24ac276d2dafb7`.

## 10. Direct result search — 20-calendar-day PR-only backfill audit

**Workflow run:** [49713333936 — LOTOSI Server-Side Data Ingestion](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/49713333936) — SUCCESS  
**PR branch head at run start:** `0cb8ba5852992ea0548d9c4fb52cbe74e410b544`  
**GitHub pull-request merge ref checked out by the workflow:** `7a987beb1dc7ad90c18dd588f435a0ced18a7ca6` (merge of PR head into unchanged main)  
**Current main at audit:** `bbb37b0b353aeaef0bc822b36c24ac276d2dafb7`  
**Artifact:** `LOTOSI-PR-Live-Result-Search-49713333936` (artifact ID `16960957709`, ZIP size 15,492,509 bytes)  
**Outer artifact SHA-256:** `a14336c0463457f2331cfb06678eae126e0851df9872fde6aa85dda6e8525832`  
**Inner RAW archive:** `LOTOSI_RAW_EVIDENCE_LAKE_c45f5e0790c48b35.zip`  
**Inner RAW archive SHA-256:** `c45f5e0790c48b35554c4971150e6c7678b7a5c932155e3b339f8b1f69eaa446`  
**Reconciliation staging archive SHA-256:** `c0cd0881ea5279598c47e4aab6100195baa7a2b0bc16f8ee807b06def67ab2a7`

### Search execution

- Initial provider/product index pages captured: 15.
- Direct dated result-page requests: 256.
- Result pages with parsed cards: 201.
- Explicit no-result dates: 55.
- Provider failures: 0.
- Access challenges: 0.
- RAW captures: 271.
- Raw response bodies: 266.
- Each stream's current date was checked. Backfill cursors for streams below target searched 20 completed calendar dates, 2026-11-27 through 2026-12-16 inclusive.
- Four XSKT streams already had 200 contiguous parsed IDs from their index HTML and therefore correctly performed zero historical backfill dates. XSKT Lotto remained below target and searched two session endpoints for each date.
- PR-only workflow job `collect-and-persist-raw`: **SKIPPED**. No GitHub Release was published and no production RAW/Canonical Data Pool was modified.

### Verified result depth by source × product

Numbers below are parser-confirmed complete result-card Draw IDs from all RAW captures in this audit. “Contiguous” is the consecutive natural-ID window ending at the newest observed ID; it is not the count of pages or links.

| Source | MEGA 6/45 | POWER 6/55 | MAX 3D | MAX 3D PRO | LOTTO 5/35 |
|---|---:|---:|---:|---:|---:|
| XSKT — parsed / contiguous | 200 / **200** | 203 / **200** | 200 / **200** | 202 / **200** | 199 / **106** |
| Minh Ngọc — parsed / contiguous | 10 / 10 | 10 / 10 | 10 / 10 | 10 / 10 | 40 / 40 |
| Minh Chính — parsed / contiguous | 12 / 12 | 13 / 13 | 12 / 12 | 13 / 13 | 44 / 44 |

- Source-depth targets reached: **4/15** streams — XSKT Mega 6/45, Power 6/55, Max 3D and Max 3D Pro.
- XSKT Mega's earlier reported gap at `01597` was caused by the former depth counter excluding complete result cards parsed from `DISCOVERY_INDEX` captures. In this 20-day audit the fixed counter includes all complete parsed result cards from index and dated pages; it reports 200 contiguous IDs, with no rejected Mega card. The workflow did not need to backfill this stream because its current index evidence already met the source-depth target.
- XSKT Lotto still has 199 parsed IDs but only 106 contiguous from latest observed `01070`. The sole rejected card is `00964` (21h, 2026-10-23), whose RAW payload contains seven numeric tokens. Required schema is exactly five main numbers plus one special number. No token was removed or inferred.
- Minh Ngọc's visible history cards raised depth to 10 per product from one index response; direct date-page searches added further Lotto observations to 40. The other four Minh Ngọc products remained at 10 in this search window.
- Minh Chính direct product/date pages raised Lotto to 44 and the other products to 12–13 in this search window.

### Reconciliation — separate gate from source depth

- Parser source observations: **1,677**.
- Distinct draw identities: **1,004**.
- Exact 2-of-3 TRUE identities: **94**.
- PENDING identities: **910**.
- CONFLICT identities: **0**.
- Canonical rows created: **0**.
- Canonical database ready: **false**.
- Data Pool ready: **false**.
- Source quorum window ready (161 consecutive TRUE): **false**.
- AI Training admission: **false**.

TRUE counts by canonical stream:
- LOTTO_5_35 / ALL_SESSIONS: 44.
- MAX_3D / EVENING: 12.
- MAX_3D_PRO / EVENING: 13.
- MEGA_6_45 / EVENING: 12.
- POWER_6_55 / EVENING: 13.

No stream meets 161 consecutive TRUE. Source depth (199–200 parsed IDs) and quorum depth (161 TRUE) remain separate acceptance gates.

### Audit decision

The 20-day PR-only run is successful as a collection/parser/reconciliation experiment. It demonstrates the direct date-search method can extend source evidence and produce a reproducible per-stream depth report. It does **not** meet the 15-stream depth target, does not meet the 161-TRUE gate, and does not authorize Canonical Data Pool, Release or AI Training.

PR #31 remains OPEN/DRAFT and unmerged. Current main is still `bbb37b0b353aeaef0bc822b36c24ac276d2dafb7`. Keep the 20-day result artifact as audit evidence only; do not publish it as the production `raw-evidence-lake-current` Release.

## 10. PR-only 20-day direct dated result backfill — completed RAW snapshot

**Run:** [49713333936 — LOTOSI Server-Side Data Ingestion](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/49713333936)  
**GitHub Actions PR head:** `0cb8ba5852992ea0548d9c4fb52cbe74e410b544`  
**Recorded evidence sourceCommitSha:** `7a987beb1dc7ad90c18dd588f435a0ced18a7ca6` (GitHub PR merge ref; this is not the exact PR-head SHA and is a provenance defect being corrected separately)  
**Outer artifact:** `LOTOSI-PR-Live-Result-Search-49713333936.zip`, SHA-256 `a14336c0463457f2331cfb06678eae126e0851df9872fde6aa85dda6e8525832`  
**RAW archive:** `LOTOSI_RAW_EVIDENCE_LAKE_c45f5e0790c48b35.zip`, SHA-256 `c45f5e0790c48b35554c4971150e6c7678b7a5c932155e3b339f8b1f69eaa446`  
**Reconciliation staging archive:** `LOTOSI_SOURCE_RECONCILIATION_STAGING_c0cd0881ea527959.zip`, SHA-256 `c0cd0881ea5279598c47e4aab6100195baa7a2b0bc16f8ee807b06def67ab2a7`

### Live search execution

- 15 discovery index pages captured.
- 256 direct dated-result requests made across the 15 source × product cursors.
- 201 dated pages contained result cards; 55 dates returned no result cards.
- Provider failures: 0.
- Access challenges: 0.
- Captures in final RAW Lake: 271 (15 discovery indexes + 256 dated result pages).
- RAW bodies: 266.
- Every request was made against the provider's approved product/date URL. The crawler did not follow HTML `href` values or invent Draw IDs.

### Result depth by source × product

Counts below are parsed Draw IDs / latest contiguous parsed Draw IDs. The target is 199–200 contiguous, not simply 199 total records.

| Provider | Mega 6/45 | Power 6/55 | Max 3D | Max 3D Pro | Lotto 5/35 |
|---|---:|---:|---:|---:|---:|
| XSKT.com.vn | 200 / 200 | 203 / 200 | 200 / 200 | 202 / 200 | 199 / 106 |
| Minh Ngọc | 10 / 10 | 10 / 10 | 10 / 10 | 10 / 10 | 40 / 40 |
| Minh Chính | 12 / 12 | 13 / 13 | 12 / 12 | 13 / 13 | 44 / 44 |

**Target reached:** 4 of 15 streams — XSKT Mega 6/45, Power 6/55, Max 3D and Max 3D Pro. The remaining 11 streams did not meet the 199-contiguous target.

The previous XSKT Mega gap at Draw ID `01597` is resolved in this snapshot: IDs `01402` through `01601` form a complete 200-ID sequence. The Lotto 5/35 obstruction remains: XSKT has 199 parsed IDs, but only 106 contiguous from the latest `01070`; Draw ID `00964` is still rejected because its captured card does not satisfy the exact five-main-plus-one-bonus schema. It remains quarantined and is not silently corrected.

### Reconciliation and admission result

| Metric | Result |
|---|---:|
| Source observations | 1,677 |
| Distinct draw identities | 1,004 |
| TRUE (2-of-3 exact payload agreement) | 94 |
| PENDING | 910 |
| CONFLICT | 0 |
| Rejected capture/card | 1 |
| Canonical rows created | 0 |
| Canonical database ready | false |
| Data Pool ready | false |
| 161-consecutive-TRUE window ready | false |
| AI Training eligible | false |

The 94 TRUE identities reconcile as Lotto 44, Max 3D 12, Max 3D Pro 13, Mega 12 and Power 13. These are not 161 consecutive TRUE rows in any stream. The RAW evidence and reconciliation staging files are PR artifacts only; no Release, Canonical SQLite, `data-pool-current`, APK runtime store or AI Training input was modified.

### Provenance correction required

The artifact's source commit field is `7a987...`, which is the synthetic pull-request merge commit whose parents are `main=`bbb37b0...`` and PR head `0cb8ba...`. The workflow run itself checked out PR head `0cb8ba...`. Because the evidence metadata must identify the exact checked-out source commit rather than the merge ref, the PR workflow is being changed to export `LOTOSI_SOURCE_COMMIT_SHA` from `git rev-parse HEAD`, prefer that custom variable in all three ingestion/parser stages, and hard-fail unless both the RAW manifest and reconciliation manifest match it. Do not use the above artifact's recorded sourceCommitSha as exact-head provenance.

### PR status at this checkpoint

PR #31 remains OPEN/DRAFT and unmerged. Canonical `main` remains `bbb37b0b353aeaef0bc822b36c24ac276d2dafb7`. The latest provenance-fix head is being validated independently; do not backdate its CI status onto this 20-day artifact.

