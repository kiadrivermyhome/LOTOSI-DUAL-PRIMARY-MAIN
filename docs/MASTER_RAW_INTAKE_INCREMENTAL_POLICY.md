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
- Intake scope is a bounded latest-200 natural Draw ID window per product stream: 161 consecutive IDs is the minimum accepted RAW depth; 200 is the hard acquisition ceiling. If a provider index exposes 161 continuous natural IDs, accept that RAW depth and do not make extra requests solely to force additional rows. Only use another already-approved provider when its response is available under the existing per-source throttle/cooldown and contributes independent evidence. Do not crawl older pages, invoke guessed older-history cursors, or attempt all-time discovery. The same 200-draw ceiling applies to exact-identity corroboration; no candidate outside the latest 200 is eligible for this intake run.
- Reuse immutable source evidence by exact source + identity + normalized payload + SHA-256. Do not append duplicate evidence or overwrite existing records.

## Latest-200 window and readiness

- The acquisition ceiling is 200 natural draw identities per product stream, ordered newest-first by provider-issued Draw ID after identity ambiguity checks. RAW acceptance requires at least 161 consecutive natural Draw IDs at the latest edge. The latest-200 acquisition ceiling remains in force; 161 is the minimum depth, not permission to fetch older history. Do not fetch or backfill older than this window.
- The Canonical/feature readiness gate remains at least 161 independently verified identities in chronological continuity. The Canonical 161-TRUE requirement is separate from the RAW 161-observation depth requirement: the first measures complete source observations, while the second requires independent exact-identity 2-of-3 verification. Do not select 161 arbitrary records, skip a missing/conflicting scheduled draw, or replace a gap with an older draw.
- For LOTTO_5_35, preserve DAY_13 and NIGHT_21 as distinct identities and evaluate continuity in the configured session sequence; the 200 cap applies to the combined stream, not 200 per session.
- For RAW readiness, report the first missing/ambiguous natural ID and continuous count; 161 consecutive IDs meets the RAW depth target within the latest-200 acquisition window. For Canonical readiness, any of the selected 161 identities that is missing, pending, conflicting, or lacks two independent matching evidence records remains BLOCKED. Never let RAW readiness imply Canonical TRUE or the 161-draw gate.
- Keep any older records already present in Canonical History and backup; this scope change is not permission to delete or truncate existing databases. It only prevents new intake from crawling beyond the latest 200.
- LOTTO_5_35 Training and OOS do not have a 365-calendar-day minimum. Its two daily sessions produce a dense draw sequence; readiness is measured in natural Draw IDs, not elapsed calendar days. Use up to 200 RAW candidate draws (minimum 161 consecutive) as the reservoir and the existing 161-consecutive-TRUE Canonical input window for training, retaining DAY_13 and NIGHT_21 as distinct slots in the unified stream. OOS uses matured forecast/evaluation receipts and actual Canonical TRUE outcomes; do not impose a 365-day calendar gate. Do not fetch older history merely to satisfy an elapsed-time threshold.

## Incremental-only reuse

- A Canonical TRUE identity may skip dated result-page requests only when at least two distinct approved sources already have persisted immutable evidence matching the exact canonical normalized payload.
- For an identity with incomplete evidence, fetch only the missing exact-source observation(s); do not re-download a source observation already stored and valid.
- Pending/conflicting identities remain eligible for targeted retry. Do not re-fetch unrelated completed identities.
- Raw evidence is append-only. Check exact identity, source, payload and SHA-256 before append; identical existing evidence is reused, never duplicated.
- Current implementation still requests the approved candidate indexes on each bulk run. This is a known remaining repeat-read: a persistent source-specific index checkpoint must be designed and tested before claiming that index bytes are fetched only once across runs. Keep that checkpoint within the latest-200 scope; it must never advance into older-history backfill.

## Required per-run counters

Report separately for each approved source: discovery-index requested/parsed, parsed candidate identities and index failures; then exact identities deduplicated, ambiguous Draw IDs excluded by source/date/slot, completed identities skipped, exact pages requested by source, evidence records reused/appended, pending quorum, conflicts, parser failures, Canonical TRUE inserted, latest-200 count, first/last Draw ID and draw date, continuous-window count, first missing scheduled identity, and the oldest date included in the bounded window.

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
