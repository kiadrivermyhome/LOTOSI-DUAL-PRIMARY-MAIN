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

## First acquisition

- Read the XSKT `/200-ngay` discovery index once per product for the initial seed; do not download the other providers' index pages in this flow.
- Extract natural provider-issued Draw IDs and exact date/session identities.
- Fetch only exact source pages required to establish raw evidence and 2-of-3 agreement.
- Never synthesize IDs, dates, results, or pagination URLs.
- The current verified endpoint contract exposes XSKT `/200-ngay` indexes and product indexes for Minh Ngọc/Minh Chính. It does not yet establish a verified cursor/page-number contract for complete all-time provider history. Therefore the current 200-day XSKT index must not be represented as a complete lifetime archive. Extend historical pagination only after observing and testing actual provider navigation links.

## Daily incremental mode

- Poll the XSKT discovery index once per product to discover newly published natural Draw IDs. Use Minh Chính and Minh Ngọc only for exact-identity corroboration, stopping when any independent pair reaches the existing 2-of-3 quorum.
- Do not re-fetch dated result pages for an identity already present as Canonical TRUE with at least two distinct, matching approved-source immutable evidence records.
- Keep retrying identities that are pending, conflicting, missing a second source, or missing valid raw evidence.
- Preserve raw captures and all old Canonical records. No overwrite or deletion.
- Lotto 5/35 is one combined sequence; retain each session identity.

## Required per-run counters

Report separately: index pages requested, index pages parsed, natural IDs discovered, new identities, already-complete identities skipped, exact pages requested, raw evidence records appended, pending quorum, conflicts, parser failures, Canonical TRUE inserted, and remaining backfill IDs.

A raw HTTP response, raw evidence record, index link, or duplicate capture is never counted as a lottery draw.

## Scope protection

Do not change the approved three providers, result payloads, canonical schema, source priorities, quorum, forecast algorithms, model weights, or training settings. APK runtime must ultimately consume only the GitHub-published Data Pool; provider acquisition belongs upstream.
