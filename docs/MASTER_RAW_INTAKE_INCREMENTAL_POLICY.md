# LOTOSI — Master Raw Intake and Incremental Collection Policy

Status: implementation in progress; this policy does not claim a populated production Data Pool.

## Target flow

1. One append-only Master Raw Evidence Lake stores all source captures and provenance.
2. A deterministic classifier routes observations to five logical product reservoirs:
   - POWER_6_55::EVENING
   - MAX_3D_PRO::EVENING
   - MEGA_6_45::EVENING
   - MAX_3D::EVENING
   - LOTTO_5_35::ALL_SESSIONS (preserving DAY_13 / NIGHT_21)
3. The existing 2-of-3 verifier is the only admission gate to Canonical History.
4. Training reads only admitted Canonical TRUE rows.

## Candidate seed and first acquisition

- XSKT.com.vn `/200-ngay`, the five product-specific Xổ Số Minh Ngọc pages, and the five product-specific Minh Chính direct-result pages are the three discovery-index sources. Their raw responses are captured, SHA-256 verified and parsed using the provider-specific DOM contract before their natural Draw IDs enter the candidate set.
- A numeric Draw ID that maps to different date/slot identities across sources is ambiguous; exclude it from the current intake pass and report it for audit. Never choose one conflicting date silently.
- For any candidate, reuse matching index captures and request exact-identity observations only from missing approved sources.
- Any two distinct sources among the three approved sources may form the quorum when both match the exact draw identity and normalized result. XSKT is not required to be one member of the matching pair. Stop only when the verifier reaches TRUE or all available approved observations have been evaluated. A single source is never sufficient for Canonical TRUE.
- If all three candidate indexes fail or are unparseable, fail closed. Do not construct candidate identities from date guesses, synthesize IDs/dates/slots, or invent pagination URLs.
- Apply the rolling input window independently to all five products: MEGA_6_45, POWER_6_55, MAX_3D, MAX_3D_PRO and LOTTO_5_35. The initial input target is the latest 200 distinct actual draw identities per product as of the current Vietnam date (up to 1,000 draw identities across all five products). These 200 are counted by distinct provider-issued Draw ID, not by page count or source-capture count. Keep each Draw ID, product, draw date/session, full result payload, source, retrieval metadata and raw-body SHA-256.
- Up to 200 is the active RAW input-window limit per product, not a minimum and not a RAW continuity/depth gate. 199, 198 or fewer available recent records remain usable; do not keep requesting or retrying only to pad the count to 200. The RAW IDs do not need to be consecutive. Any gap is evaluated only when selecting Canonical 161.
- Compare the same latest-200 product window across the three approved providers (XSKT, Minh Chính, Minh Ngọc). Match exact product + provider-issued natural Draw ID + Vietnam draw date/session + complete normalized result. Any two distinct approved providers matching all fields yield TRUE; third source absence does not block, and dissent remains audit evidence. The 2-of-3 comparison is performed within each of the five products.
- For each product, select 161 consecutive natural Draw IDs from that product's latest actual draw available near the current Vietnam date, counting backwards by each opening event's Draw ID. The RAW input window may contain up to 200 records; 199, 198 or even 161 are acceptable when present. Each of the selected 161 draws must be TRUE under the existing 2-of-3 verifier. One missing, malformed, pending, conflicting or mismatched Draw ID breaks that product's 161 chain. Do not skip the gap, substitute an older draw or borrow data from another product.
- Canonical readiness is per product and tied to the newest actual draw Draw ID observed for that product in the current-date window, not an arbitrary historical 161-row block. The 161 IDs are counted backwards from that newest ID; the matching dates/session sequence must agree with provider observations.
- When all five products pass, the Canonical output is exactly 161 verified draws × 5 products = 805 active Canonical rows. It is a rolling window: when a new draw becomes available and passes 2-of-3, add it at the newest edge and remove the oldest draw from that product's active 161-row Canonical window. Keep each product's window independent.
- LOTTO_5_35 remains one of the five products. Its 13:00 DAY_13 and 21:00 NIGHT_21 identities are both preserved and ordered in the same product window. The 200 input limit and 161 Canonical selection apply to the combined Lotto stream, not separately to each session.
- Initial loading may fetch multiple dates in one run or proceed incrementally over multiple runs, depending on provider response behavior and anti-bot throttling. Persist per-source/product/date checkpoints. Reuse every complete draw already captured; do not request or append an identical observation again. Stop when the product has up to 200 distinct recent Draw IDs, the available recent history is exhausted, or a provider cooldown requires a pause. Never send repeated requests only to force the count to 200.
- After initial loading, run the scheduled daily refresh once per day. Check the newest relevant result dates (yesterday and today for the current 07:15 Vietnam-time schedule), reuse already-complete date/source observations, and fetch only genuinely new draw results or missing evidence required for an unresolved identity. Respect provider cooldowns and throttling. Do not rescan old history or re-download discovery indexes after their verified first capture.
- On each daily update, slide the active 200-record RAW input window forward independently per product; exclude records older than that product's newest 200 from active processing. Slide the Canonical 161 window forward only when the new draw has passed 2-of-3 and the 161 consecutive-ID check remains satisfied. Older raw evidence remains immutable in the audit archive; exclusion from the active window is not permission to rewrite or mutate its capture bytes.
- Report the available count (0–200) and first/last Draw ID for each product's RAW input window, the 2-of-3 TRUE/PENDING/CONFLICT counts, the newest observed Draw ID, the first broken ID (if any) in the Canonical 161 chain, and the Canonical TRUE count per product. Do not report or enforce a separate "RAW depth reached" status.

## Incremental-only reuse and daily refresh

- Once an identity matches across two distinct approved sources on exact product + natural Draw ID + date + session + normalized payload, persist an immutable TRUE receipt containing the agreeing sources, evidence-record IDs and receipt SHA-256. All later runs must reuse that TRUE receipt; do not request the draw from another source and do not run the 2-of-3 comparison again. Validate only receipt integrity and its evidence references.
- Parse each immutable RAW capture once and persist its parsed observations in a SHA-256-bound parser cache inside the Raw Lake manifest. Later runs reuse the cache; do not parse the same capture body again unless a new parser version explicitly invalidates that cache. For an identity without a TRUE receipt, fetch only genuinely missing exact-source evidence; do not re-download a source observation already stored and valid.
- Persist PENDING/CONFLICT snapshots against their exact evidence fingerprint. Reuse the snapshot when the evidence set has not changed. Reconcile again only after new approved-source evidence is appended or a targeted retry is explicitly due; never recheck an immutable TRUE receipt.
- Raw evidence is append-only. Check exact identity, source, payload and SHA-256 before append; identical existing evidence is reused, never duplicated. The workflow publishes the updated Raw Lake manifest/archive after parsing so capture caches and immutable TRUE receipts survive the next scheduled run.
- Verified discovery indexes are seed inputs only. After first valid capture, reuse them from the Raw Lake instead of requesting them again. Dated result queries are limited to the latest daily refresh and still-missing records in the active up-to-200 input window. If all required identities for a date/session already have immutable TRUE receipts, skip the page request for every provider.

## Required per-run counters

Report separately for each approved source: discovery-index requests/reuse, parser-cache hits/misses, unique IDs in the active 0–200 window, immutable TRUE receipts reused/new, PENDING/CONFLICT fingerprints reused/re-evaluated, source pages requested/skipped, evidence records reused/appended, unresolved quorum counts, parser failures, Canonical TRUE rows selected, first/last Draw ID and date, and the first missing ID in the latest 161 Canonical chain.

A raw HTTP response, raw evidence record, index link, or duplicate capture is never counted as a lottery draw.

## Scope protection

Do not change the approved three providers, result payloads, canonical schema, quorum, schedules, forecast algorithms, model weights, training settings, or production pipeline. APK runtime must ultimately consume only the GitHub-published Data Pool; provider acquisition belongs upstream.


## Raw reservoir — single duplicate-filter pass

- Every raw capture is preserved with its original bytes and provenance before classification or result validation.
- Apply exactly one deterministic duplicate-filter pass to the raw intake record set. For DATED_RESULT records, the duplicate key is source + product + role + exact draw identity + raw-body SHA-256. For DISCOVERY_INDEX records, which have no DrawIdentity, the key is source + product + role + raw-body SHA-256. An identical repeat is linked to/reuses the existing record and is not appended again.
- Captures from different sources remain separate provenance records even when their raw-body SHA-256 is identical. A changed body for the same source and identity is retained as a new version; never overwrite the prior capture. Each committed UNPARSED record must persist source, product, capture role and (for DATED_RESULT only) exact DrawIdentity.
- Do not deduplicate or delete lottery numbers, three-digit lots, or result rows based on numeric equality. Raw-record deduplication and game-result validity are separate checks.

## Per-game result structure validation

- Six-number games: exactly six main numbers; all six must be distinct and within the configured range.
- LOTTO_5_35: exactly five distinct main numbers in range 1–35. The special number must be in range 1–12 and is explicitly allowed to equal any of the five main numbers.
- MAX_3D and MAX_3D_PRO: exactly twenty lots per draw, represented by the configured groups SPECIAL=2, FIRST=4, SECOND=6, THIRD=8. Repeated three-digit values are valid and must not be removed or rejected solely for duplication. Every lot remains a three-character string, including leading zeroes.
- These structural checks do not establish source truth. The existing independent-source 2-of-3 quorum remains the only Canonical TRUE admission gate.
