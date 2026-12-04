# LOTOSI Primary Source Readiness — 2026-12-04

## Scope
This assessment covers only the five approved XỔ SỐ KIỂU MỸ products:
- Power 6/55
- Max 3D Pro
- Mega 6/45
- Max 3D
- Lotto 5/35 (13:00 and 21:00 are separate draws)

The fixed primary trio remains XSKT.com.vn, Minh Chính and XoSo.xyz. This assessment does not promote or substitute any source.

## Public page inspection

### XSKT.com.vn
- Observed page: https://xskt.com.vn/ngay/3-12-2026
- Page title identifies the five LOTOSI product results and lists Mega 6/45, Power 6/55, Max 3D, Max 3D Pro, Lotto 13h and Lotto 21h.
- Retrieved content includes draw identifiers and results for multiple product types, and separately labels Lotto 13h and Lotto 21h.
- This is sufficient to define a candidate page boundary for parser research, not sufficient by itself to certify a production adapter.
- Inspection reference: observed daily result page https://xskt.com.vn/ngay/3-12-2026, accessed 2026-12-04.

### Minh Chính
- Observed dated page pattern: https://www.minhchinh.com/xo-so-dien-toan/01-12-2026.html
- Retrieved content shows dated draw results with draw IDs for Power 6/55 and Max 3D Pro; other inspected dates show Lotto 5/35 with an explicit 13:00 session, Mega 6/45 and Max 3D.
- Candidate page boundary is the dated xo-so-dien-toan page. The 21:00 Lotto session and all five products must be separately confirmed across representative dates before parser acceptance.
- Inspection references:
  - https://www.minhchinh.com/xo-so-dien-toan/01-12-2026.html
  - https://www.minhchinh.com/xo-so-dien-toan/11-09-2026.html
  - https://www.minhchinh.com/xo-so-dien-toan/15-09-2026.html

### XoSo.xyz
- Observed product pages:
  - https://xoso.xyz/ket-qua-xo-so-mega-645-kqxs-mega
  - https://xoso.xyz/ket-qua-xo-so-power-655-kqxs-power
  - https://xoso.xyz/ket-qua-xo-so-max3d-kqxs-max3d
  - https://xoso.xyz/ket-qua-xo-so-max3d-pro-kqxs-max3dpro
  - https://xoso.xyz/ket-qua-xo-so-lotto-535-kqxs-lotto535
- The accessible Mega and Max3D Pro pages exposed historical entries from 2025 in the inspected extraction. The homepage extraction showed a Lotto 5/35 13:00 draw but did not establish fresh results for every approved product or the distinct 21:00 Lotto session.
- Freshness and complete five-product coverage are NOT established. Treat XoSo.xyz as configured primary identity but its observation as unavailable/insufficient until live, current, same-draw content is verified. Do not lower the 2-of-3 threshold or silently replace this source.

## Acceptance gate before production ingestion
For each of the five products, capture the exact same draw identity from all three sources, including:
- product;
- draw number/ID;
- local draw date;
- draw slot (Lotto 13:00 versus 21:00);
- full winning result, preserving leading zeroes and special/bonus number distinction;
- source URL, retrieval timestamp, parser version and SHA-256 of raw evidence.

Create sanitized, immutable fixtures only after the same draw has been independently inspected on each site. Parser tests must include leading-zero cases, bonus-number separation, partial/unpublished results, wrong product/date/session, duplicate/conflicting source observations and stale pages.

No source adapter is production-ready based on page discovery alone. No result may enter canonical history, Feature Store or AI Training until exact-identity 2-of-3 verification returns TRUE and provenance/schema/chronology checks pass.

## Current decision
- XSKT.com.vn: candidate page identified; parser validation pending.
- Minh Chính: dated page pattern identified; per-product/session parser validation pending.
- XoSo.xyz: freshness/coverage not established; fail closed for any draw lacking current same-draw evidence.
- Production adapters: NOT IMPLEMENTED.
- AI-training admission: unchanged; strict 2-of-3 primary-source quorum.


## Supplemental evidence update — XoSo.xyz user screenshots and URL recheck

Date: 2026-12-04

The user supplied Safari screenshots from xoso.xyz. The screenshots are visual evidence supplied by the user, not a direct HTTP capture by LOTOSI. The following observations were transcribed without promoting them into canonical history or training:

| Product | Draw ID | Local date | Displayed draw time | Result shown | Evidence |
|---|---:|---|---|---|---|
| Power 6/55 | 01432 | 2026-12-03 | 18:00 | 02, 08, 09, 11, 28, 37; special 19 | User screenshot IMG_8774.png |
| Mega 6/45 | 01596 | 2026-12-02 | 18:00 | 04, 15, 29, 36, 39, 40 | User screenshot IMG_8773.png |
| Lotto 5/35 | 01046 | 2026-12-03 | 21:00 | 18, 19, 20, 29, 30; special 07 | User screenshot IMG_8772.png |
| Lotto 5/35 | 01045 | 2026-12-03 | 13:00 | 02, 06, 11, 17, 19; special 04 | User screenshot IMG_8772.png |

Screenshot integrity (SHA-256, calculated from the uploaded original PNG files):
- IMG_8774.png: `f0aaa9233c7203f4033c88172f11284f514194b89b5c55550ec0af7e7392e619`
- IMG_8773.png: `df69126b375c3d8933e746a7530cf0ffb0300e944a0b55f3d0218e840869282f`
- IMG_8772.png: `76869f871bac9b4add6186206083b13b41160d6cf658494c8c788e92616c54c1`

User-confirmed product page URLs:
- Max 3D: https://xoso.xyz/ket-qua-xo-so-max3d-kqxs-max3d
- Lotto 5/35: https://xoso.xyz/ket-qua-xo-so-lotto-535-kqxs-lotto535
- Mega 6/45: https://xoso.xyz/ket-qua-xo-so-mega-645-kqxs-mega
- Max 3D Pro: https://xoso.xyz/ket-qua-xo-so-max3d-pro-kqxs-max3dpro
- Power 6/55: https://xoso.xyz/ket-qua-xo-so-power-655-kqxs-power

Recheck outcome: public extraction can read the Lotto, Mega and Max 3D Pro pages, but the returned content is stale (2025). Max 3D and Power page fetches are inaccessible to the web retrieval layer in this inspection. This is a retrieval-layer limitation, not proof that the source site lacks current data. The user's Safari screenshots demonstrate current visible data for Power, Mega and both Lotto sessions.

Important limits:
- No raw HTTP response body, final redirect URL, HTTP status, response headers, server timestamp, or live page payload was captured from XoSo.xyz.
- Max 3D and Max 3D Pro current draw data are not evidenced by the supplied screenshots.
- Screenshot-derived records are audit observations only. They are not independently verified source observations and do not satisfy the 2-of-3 training-admission gate by themselves.
- Do not implement or mark a production XoSo.xyz adapter ready until live page/API payloads are captured and parser fixtures validate product, draw ID, date/time/session, result structure and freshness.

Current decision remains: XoSo.xyz is a configured primary source; current live automated retrieval and production parser remain NOT VERIFIED / NOT IMPLEMENTED.


## Primary source change — 2026-12-04

User-approved source change: replace XoSo.xyz with Xổ Số Minh Ngọc, canonical host `xosominhngoc.net.vn`. The website navigation lists all five LOTOSI products. Candidate product URLs:
- https://xosominhngoc.net.vn/lotto535
- https://xosominhngoc.net.vn/mega
- https://xosominhngoc.net.vn/power
- https://xosominhngoc.net.vn/max3d
- https://xosominhngoc.net.vn/max3dpro

The public pages were inspected through web retrieval, but returned content is several months old. This verifies page existence and product routing only, not current-data freshness or parser correctness. The active third primary source is now `MINH_NGOC_NET_VN`. Historical `XOSO_XYZ` evidence identity is retained as archived-only for immutable-store decoding and is explicitly excluded from active quorum. No source adapter is marked implemented or PASS. No screenshot-derived observations are admitted as source evidence.


## Authoritative correction — active source set and current implementation state (2026-12-04)

This section supersedes the earlier historical paragraphs in this file that describe XoSo.xyz as an active/configured primary source. The current, user-approved primary trio is:
1. XSKT.com.vn (`XSKT_COM_VN`)
2. Minh Chính (`MINH_CHINH`)
3. Xổ Số Minh Ngọc, host `xosominhngoc.net.vn` (`MINH_NGOC_NET_VN`)

XoSo.xyz is retired. Its enum literals may remain solely for decoding immutable historical records; they are not active sources and cannot contribute to verification or training. Historical screenshots/observations from that source must not be relabeled as Minh Ngọc evidence.

Repository inspection at HEAD `3d85a852385470f27bd6810585bf5808d17f77b2` confirms:
- `PrimarySourceAdapter` is only an interface contract; no concrete live-fetch adapters were found in the canonical source tree.
- `PrimarySource.ACTIVE_PRIMARY_SOURCES` contains exactly XSKT, Minh Chính and Minh Ngọc.
- Training admission restricts evidence URLs to the three corresponding HTTPS hosts and validates exact identity, parser metadata, raw evidence SHA-256 and chronology.
- Public page/search observations are not raw payloads and are not eligible immutable evidence.
- Source ingestion/production adapters remain **NOT IMPLEMENTED / NOT VERIFIED**. Do not claim source integration or training readiness.

Current product scope remains five LOTOSI products only. Lotto 5/35 sessions 13:00 and 21:00 remain distinct. Android minimum remains API 30.


## Current verified implementation state — correction, 04/12/2026

This addendum supersedes older statements earlier in this file that said adapters were not implemented or Manual Refresh was not wired. It does not claim every future live response has been verified or that AI training is enabled.

### Active source set
1. XSKT.com.vn
2. Minh Chính
3. Xổ Số Minh Ngọc — `xosominhngoc.net.vn`

XoSo.xyz remains archived-only. No legacy source can contribute to active quorum.

### Historical capture evidence
- Workflow run `47292014971`, artifact ID `15820540586`.
- Raw capture ZIP SHA-256: `42f38224c51e221d338ebd8bea541ad4728abd11877664496849596cbc9d381e`.
- ZIP CRC PASS; all 47/47 raw HTML responses returned HTTP 200 and passed manifest body size + SHA-256 verification.
- Capture range 27/11–03/12/2026.
- 12/12 scheduled Mega/Power/Max 3D/Max 3D Pro draw identities reached exact 2-of-3 source quorum TRUE.
- 14/14 Lotto 5/35 slots across seven days reached 2-of-3. Minh Chính + Minh Ngọc agreed 14/14; XSKT was missing only for 29/11 day and night sessions.
- The evidence is bounded historical capture; it is not a guarantee for all live dates or admission to AI training.

### Implemented source/runtime components on current main
- Allowlisted HTTPS HTTP client with bounded response bytes, redirect-hop host checks and explicit status handling.
- Concrete source adapters for XSKT, Minh Chính and Minh Ngọc.
- Date-scoped endpoint resolver and parser.
- Latest-draw discovery coordinator probes all three primary providers for the same Product ID/date/slot.
- Dashboard exposes per-product/slot discovery and explicit Manual Refresh. History write is gated on QUORUM_TRUE and the Manual Refresh coordinator re-fetches/revalidates raw evidence, schema, chronology and admission before a canonical write.
- Discovery itself does not write canonical history or trigger AI Training.

### Canonical identity and timestamp rule
- Stable cross-provider identity: Product ID + canonical Draw ID + local draw date + draw slot.
- Evening provider pages do not consistently publish the exact draw clock. Page modification metadata is not a substitute for actual draw time.
- `DrawIdentity.drawAt` uses the product catalog's `DrawSlot.windowStart` as a deterministic slot anchor solely for compatibility with current persistence/order/chronology contracts. It is not presented as the exact broadcast time. Actual capture time is `SourceObservation.retrievedAt`.
- Lotto 5/35 still requires an explicit source-labeled 13:00 or 21:00 slot; the sessions must not be merged.
- Parser version is `approved-html-dom-v2`.
- When any provider is unavailable, invalid, conflicting, stale, or missing required identity/payload evidence, discovery remains PENDING/CONFLICT/AMBIGUOUS as appropriate. An older quorum may only be considered after all three providers explicitly return NOT_PUBLISHED for the more recent scheduled date.

### Current CI verification
- Code HEAD: `9f693c2667565060a0e3d430efc6f8119bd488ab`.
- Clean Source Guard run `47334707352`: SUCCESS.
- Android CI run `47334707372`: API 30+ verification, Kotlin compilation, unit tests, Debug APK and KVM setup PASS; Android API 35 instrumentation was IN_PROGRESS at the time of this addendum. Confirm final workflow conclusion before claiming complete Android acceptance.

### Remaining gates
- Verify final Android API 35 instrumentation.
- Exercise live network discovery/Manual Refresh on an Android 11+ device for all five products and both Lotto sessions.
- Capture additional future dates and DOM variants; confirm actual product/draw/date/slot and result payloads before canonical writes.
- Neural production trainer remains disabled; no training receipt/promotion is implied by raw capture quorum.
