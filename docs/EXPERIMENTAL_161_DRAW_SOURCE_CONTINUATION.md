# Experimental source continuation plan — 161 draws

## Branch and safety boundary

- Repository: kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN
- PR: #30 — https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/pull/30
- Branch: test/backfill-recovery-2026-12-12
- Base: main at 9e46d60eae8d9c3aac163af5473b8a16102c64c8
- Audited PR head: b7416ffbe0b101b2f1bad2130c400e95122e92ac
- This experiment must not write to main, alter production data, change lottery algorithms, or merge itself.
- Current active provider set in this repository: XSKT, Minh Chính, Minh Ngọc. Retired Xoso XYZ identities remain compatibility-only.
- Do not change provider membership, priority, configured endpoints, raw captures, canonical history, parser contracts, or source policy as part of this diagnosis.

## Required outcome

For each of the five configured products, build exactly 161 distinct, verified canonical draw identities in one product-wide chronological stream. A source capture or a provider-index observation alone does not count as a completed draw. Every canonical row must pass the existing exact-identity and 2-of-3 source verification rules.

Lotto 5/35 is one combined 161-draw stream. DAY_13 and NIGHT_21 remain attached to each individual row, but both sessions count together toward the single 161 target. Do not require 161 per session or 322 total.

## Continuation formula

1. Read canonical history and persisted source-evidence provenance from the existing repository. Do not create a second history store or an in-memory-only progress counter.
2. Normalize draw IDs as positive natural numbers; maintain one ordered sequence per product. Preserve the concrete slot on every Lotto row. Deduplicate by the canonical identity (product ID + natural draw ID + draw timestamp + slot); a repeated product Draw ID across Lotto slots, or a conflict in date, slot, payload, or provenance, is an audit conflict and cannot count twice.
3. Let C be the number of distinct canonical TRUE rows in the product-wide stream whose identity/payload/evidence pass the current validators. Set remaining = max(0, 161 - C).
4. For each candidate draw identity, calculate alreadyFetchedSources from persisted raw-evidence records for that exact identity. A source counts as fetched only when a valid capture for that identity is durably stored. Do not infer successful acquisition from a page visit or a provider-index ID.
5. Calculate nextSources = [XSKT, MINH_CHINH, MINH_NGOC] minus alreadyFetchedSources, preserving this explicit deterministic order. Never request a source already represented by valid persisted evidence for that exact identity.
6. Reuse existing captures and fetch only nextSources. Stop once two distinct active sources agree on the exact product, natural draw ID, draw slot, and normalized payload. Keep the existing 2-of-3 rule; never weaken it to reach 161.
7. If a source is unavailable, invalid, or disagrees, retain the outcome in the audit and continue with the next not-yet-successfully-fetched source. Do not mark the draw complete. A failed/invalid attempt is retryable; it is not a successful fetch and must not suppress a later retry.
8. After canonical commit, re-read history from storage and recompute C and remaining. Never advance progress based only on a network response.
9. Backfill from the latest provider-issued natural Draw ID backward in strict descending order, without skipping any ID. Run each retrieval batch with at most 20 draw IDs; persist the cursor/checkpoint so the next run resumes at the first uncompleted ID. Re-read canonical storage after each admitted batch and recompute remaining = 161 - C.
10. Stop backfilling the current product window when its latest 161 verified natural Draw IDs are consecutive and complete. Calendar time is an estimate only: products drawing around three times weekly may span approximately one year (roughly 376 days at exactly 3/week); Lotto 5/35, with two sessions daily, spans about 81 days for 161 consecutive draws. The configured draw schedule and provider-issued IDs—not a fixed 365-day or 81-day cutoff—determine the actual boundary. If sources are exhausted or older history is unavailable, report the exact shortfall and unresolved IDs; never fabricate data.

## Implementation gap verified at PR30 head

The current branch still does not implement source-aware older-page continuation:

- `PrimarySourceEndpointResolver.resolveDiscovery(..., localDate = null, targetDrawId = ...)` resolves the same product-index route; the target ID is validated but does not select an older provider page.
- `LatestDrawDiscoveryCoordinator.discoverByDrawId` sends that target ID to the configured adapters. It does not hold or advance a source-specific page cursor.
- `PrimarySourceHtmlParser.discoverIdentity` selects IDs from the response page already fetched. If the requested ID is absent from that page, there is no verified older-page traversal fallback.
- `UpdateAllGamesCoordinator` caps a batch at 20 missing IDs. That is a processing limit, not a pagination mechanism.
- `DrawSyncCheckpointStore` persists date-attempt and confirmed-NOT_PUBLISHED TTL state. It is not a provider-history page cursor and does not persist the next older-page locator.

The currently inspected source code therefore cannot prove that repeated targeted requests will reach older pages. Do not invent page URLs, query parameters, selectors, or cursor tokens. A provider's visible “load more” control or historical navigation must be traced to its actual request/DOM behavior before any implementation is proposed.

## Acceptance tests required before any merge

- Existing canonical TRUE rows are counted once; duplicate rows do not inflate 161.
- A valid source already stored for an exact draw identity is never fetched again on the next run.
- The next run resumes at the first source not yet successfully captured for that identity.
- A failed/invalid source attempt remains retryable and does not count as fetched.
- A source page overlap is deduplicated by full draw identity and does not inflate the count.
- Two matching active sources are required before canonical admission; one source never suffices.
- Conflicting source payloads remain CONFLICT and cannot count toward 161.
- Each of the five products has exactly 161 verified consecutive natural Draw IDs; Lotto DAY_13 and NIGHT_21 are combined chronologically while preserving row-level slot identity.
- Every execution fetches at most 20 IDs and persists continuation so retries/restarts neither skip IDs nor repeat successful source evidence.
- Partial runs and app restarts resume from persisted provenance without repeating successful source downloads.
- Provider pagination reaches older history pages and terminates safely when no older page exists.
- No unapproved provider/source, endpoint, fixture, or test is introduced.
- Run Android API 30+ unit and instrumentation tests plus the repository CI workflow. Merge only after all required checks pass and the user approves.

## Current status — 2026-12-12

- PR #30 remains open and Draft; no merge or auto-merge is authorized.
- The current HEAD `b7416ffbe0b101b2f1bad2130c400e95122e92ac` has green Android CI, Data Pool Validation, Clean Source Guard, and CodeQL workflows (run IDs 48969121405, 48969121328, 48969121325, and 48969121333 respectively).
- These CI results validate code/build/fixture checks. They do not prove the presence of 161 real canonical verified rows per product.
- `data-pool/README.md` still reports the real Data Pool as NOT PUBLISHED because no qualifying real SQLite + immutable-evidence staging artifact has been supplied.
- The branch contains other production Kotlin changes related to the GitHub data-pool/bootstrap and device-sync work. The statement that no production Kotlin files have changed anywhere in the branch would be incorrect. The source-pagination continuation itself remains unimplemented.
- The current PR diff contains 34 files relative to main. This is the whole PR inventory, not the number of files changed only for source pagination.
- No canonical result history or provider raw evidence was modified by this audit. No provider roster, endpoint, priority, or quorum change is authorized.
- Status: CI PASS; real 161-draw history gate NOT MET; source-aware continuation NOT IMPLEMENTED; PR NOT READY TO MERGE.
