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

- XSKT.com.vn `/200-ngay` is the sole discovery seed for candidate identities. Only natural Draw IDs and exact product + Draw ID + local date + slot identities parsed from this index may enter the candidate set.
- Minh Chính and Xổ Số Minh Ngọc are corroboration sources only. Never poll their discovery indexes to create candidates and never union their index identities into the seed.
- For each XSKT-seeded identity, reuse its XSKT capture and request exact-identity observations from the secondary sources only as needed.
- Any two distinct sources among the three approved sources may form the quorum when both match the exact draw identity and normalized result. XSKT is not required to be one member of the matching pair; Minh Chính + Xổ Số Minh Ngọc may establish TRUE even when XSKT disagrees. Stop only when the verifier reaches TRUE or all available approved observations have been evaluated. A single source is never sufficient for Canonical TRUE.
- A failed/unparseable XSKT seed fails closed. Do not construct candidate identities from secondary sources, synthesize IDs/dates/slots, or invent pagination URLs.
- The 200-day index is only the observed seed window, not proof of an all-time archive. Extend further back only through provider navigation/routes that are actually observed and tested.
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
- Current implementation still requests the XSKT discovery seed index on each bulk run. This is a known remaining repeat-read: a persistent seed/cursor checkpoint must be designed and tested before claiming that *all* source bytes are fetched only once across runs. Do not claim full one-time collection until that checkpoint exists. This limitation does not authorize polling secondary indexes or re-fetching completed exact result pages.

## Required per-run counters

Report separately: XSKT seed index requested/parsed, candidate identities from XSKT, exact identities deduplicated, completed identities skipped, exact secondary pages requested by source, evidence records reused/appended, pending quorum, conflicts, parser failures, Canonical TRUE inserted, continuous-window count, first missing scheduled identity, and remaining backfill IDs.

A raw HTTP response, raw evidence record, index link, or duplicate capture is never counted as a lottery draw.

## Scope protection

Do not change the approved three providers, result payloads, canonical schema, quorum, schedules, forecast algorithms, model weights, training settings, or production pipeline. APK runtime must ultimately consume only the GitHub-published Data Pool; provider acquisition belongs upstream.
