# Experimental source continuation plan — 161 draws

## Branch and safety boundary

- Branch: test/backfill-recovery-2026-12-12
- Base: main at 9e46d60eae8d9c3aac163af5473b8a16102c64c8
- This experiment must not write to main, alter production data, change lottery algorithms, or merge itself.
- Current active provider set in this repository: XSKT, Minh Chính, Minh Ngọc. Retired Xoso XYZ identities remain compatibility-only.

## Required outcome

For each configured product and concrete draw slot, build a set of 161 distinct, verified canonical draw identities. A source capture or a provider-index observation alone does not count as a completed draw. The canonical row must pass the existing exact-identity and 2-of-3 source verification rules.

Lotto 5/35 is evaluated separately for DAY_13 and NIGHT_21. Its two sessions must not be combined to satisfy 161 for either session.

## Continuation formula

1. Read canonical history and persisted source-evidence provenance from the existing repository. Do not create a second history store or an in-memory-only progress counter.
2. Normalize draw IDs as positive natural numbers; deduplicate by the full identity (product ID + draw ID + slot). A repeated ID with conflicting date, slot, payload, or provenance is an audit conflict, not a new draw.
3. Let C be the number of distinct canonical rows whose verification status is TRUE and whose identity/payload pass the current validators. Set remaining = max(0, 161 - C).
4. For each candidate draw identity, calculate alreadyFetchedSources from persisted raw-evidence records for that exact identity. A source counts as fetched only when a valid capture for that identity is durably stored. Do not infer successful acquisition from a page visit or a provider-index ID.
5. Calculate nextSources = [XSKT, MINH_CHINH, MINH_NGOC] minus alreadyFetchedSources, preserving this explicit deterministic order. Never request a source already represented by valid persisted evidence for that exact identity.
6. Reuse existing captures and fetch only nextSources. Stop once two distinct active sources agree on the exact product, natural draw ID, draw slot, and normalized payload. Keep the existing 2-of-3 rule; never weaken it to reach 161.
7. If a source is unavailable, invalid, or disagrees, retain the outcome in the audit and continue with the next not-yet-successfully-fetched source. Do not mark the draw complete. A failed/invalid attempt is retryable; it is not a successful fetch and must not suppress a later retry.
8. After canonical commit, re-read history from storage and recompute C and remaining. Never advance progress based only on a network response.
9. Stop at exactly 161 verified distinct draws for the product/slot. If sources are exhausted or the providers do not expose enough history, report the exact shortfall and unresolved identities; do not fabricate dates or draw IDs.

## Important limitation found in the base commit

The current discovery flow calls all configured adapters in parallel for each product-index discovery. The index parser extracts only IDs visible on the fetched page (currently the routes are named 200-ngay) and chooses the maximum ID or one requested exact ID. The coordinator's backfill batch limit is 20 missing numeric IDs, not a 161-draw history target. There is no persisted per-source continuation cursor or 161-row completion rule in the inspected baseline.

Therefore the implementation must add a source-aware history-page continuation contract (provider-specific page/cursor/older-record locator), persist source progress through the existing evidence/audit store, and integrate it with the canonical-history count. Re-fetching the same first index page repeatedly is not an acceptable substitute for pagination.

## Acceptance tests required before any merge

- Existing canonical TRUE rows are counted once; duplicate rows do not inflate 161.
- A valid source already stored for an exact draw identity is never fetched again on the next run.
- The next run resumes at the first source not yet successfully captured for that identity.
- A failed/invalid source attempt remains retryable and does not count as fetched.
- A source page overlap is deduplicated by full draw identity and does not inflate the count.
- Two matching active sources are required before canonical admission; one source never suffices.
- Conflicting source payloads remain CONFLICT and cannot count toward 161.
- Each product/slot independently reaches 161; Lotto DAY_13 and NIGHT_21 are isolated.
- Partial runs and app restarts resume from persisted provenance without repeating successful source downloads.
- Provider pagination reaches older history pages and terminates safely when no older page exists.
- No Vietlott source, endpoint, fixture, or test is introduced.
- Run Android API 30+ unit and instrumentation tests plus the repository CI workflow. Merge only after all required checks pass and the user approves.

## Status

Design/diagnosis only. Production Kotlin files and canonical data have not been changed in this branch yet.