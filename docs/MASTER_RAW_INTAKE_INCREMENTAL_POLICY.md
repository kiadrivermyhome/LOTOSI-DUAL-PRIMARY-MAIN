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
- The XSKT 200-day indexes and the current product-specific Minh Ngọc and Minh Chính pages are observed candidate windows, not proof of an all-time archive. Extend further back only through provider navigation/routes that are actually observed and tested.
- Reuse immutable source evidence by exact source + identity + normalized payload + SHA-256. Do not append duplicate evidence or overwrite existing records.

## Continuous 161-draw window

- The readiness target is 161 natural draw identities in chronological continuity, counted backwards from the current local date using each product's configured draw calendar.
- Do not select 161 arbitrary available records, skip a missing/conflicting scheduled draw, or replace a gap with an older draw.
- For LOTTO_5_35, preserve DAY_13 and NIGHT_21 as distinct identities and evaluate continuity in the configured session sequence.
- If any required scheduled identity is missing, pending, conflicting, or lacks two independent matching evidence records, report the gap and remain BLOCKED. Do not report the 161-draw gate as passed.
- 161 is a readiness threshold, not a retention cap. Preserve all older valid history. The separate 365-day training coverage gate remains unchanged.

## Incremental-only reuse

- A Canonical TRUE identity may skip dated result-page requests only when at least two distinct approved sources already have persisted immutable evidence matching the exact canonical normalized payload.
- For an identity with incomplete evidence, fetch only the missing exact-source observation(s); do not re-download a source observation already stored and valid.
- Pending/conflicting identities remain eligible for targeted retry. Do not re-fetch unrelated completed identities.
- Raw evidence is append-only. Check exact identity, source, payload and SHA-256 before append; identical existing evidence is reused, never duplicated.
- Current implementation still requests all three candidate indexes on each bulk run. This is a known remaining repeat-read: a persistent source-specific seed/cursor checkpoint must be designed and tested before claiming that *all* source bytes are fetched only once across runs. Do not claim full one-time collection until those checkpoints exist.

## Required per-run counters

Report separately for each approved source: discovery-index requested/parsed, parsed candidate identities and index failures; then exact identities deduplicated, ambiguous Draw IDs excluded by source/date/slot, completed identities skipped, exact pages requested by source, evidence records reused/appended, pending quorum, conflicts, parser failures, Canonical TRUE inserted, continuous-window count, first missing scheduled identity, and remaining backfill IDs.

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
