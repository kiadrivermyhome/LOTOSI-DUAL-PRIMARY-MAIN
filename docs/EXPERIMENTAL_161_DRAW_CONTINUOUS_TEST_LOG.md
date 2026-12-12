# LOTOSI experimental branch — continuous test log

## Control record

- Repository: kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN
- Pull request: #30 — https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/pull/30
- Experiment branch: test/backfill-recovery-2026-12-12
- Baseline commit: 9e46d60eae8d9c3aac163af5473b8a16102c64c8
- Audited HEAD: b7416ffbe0b101b2f1bad2130c400e95122e92ac (before this documentation correction)
- Scope: data-pool bootstrap plus source-aware continuation toward 161 verified consecutive canonical draws per product; Lotto sessions are pooled
- PR state: OPEN / DRAFT / NOT MERGED
- Main branch: protected from experimental edits; no merge authorized by this log

## Non-negotiable data controls

- Do not modify source definitions, provider priority, source endpoints, parser contracts, or historical raw evidence without a separately reviewed requirement.
- Do not fetch a source again when valid persisted evidence already exists for the exact product + draw ID + draw slot.
- Continue with the next source not yet successfully captured for that exact identity.
- Failed, unavailable, invalid, or conflicting attempts remain auditable and retryable; they do not count as successful source captures.
- Only the existing two-of-three active-provider agreement can admit a canonical TRUE record.
- Count exactly 161 consecutive canonical TRUE natural Draw IDs independently for each of the five products. Lotto DAY_13 and NIGHT_21 form one chronological product stream, preserving each row's actual slot.
- Never fabricate draw IDs or dates to fill a shortfall.
- Do not change prediction algorithms, AI weights, feature definitions, or the production training pipeline.

## Continuous reporting protocol

Each implementation commit and each CI run must be recorded below with commit SHA, changed scope, test suite, result, and failure summary. CI reports are authoritative for PASS/FAIL; a successful compile alone is not a complete PASS. A green fixture pipeline does not establish real-history completeness.

## Run ledger

| Date | Commit / Run | Change or test | Result | Notes |
|---|---|---|---|---|
| 2026-12-12 | 512c4d7ee5219bfebf1e4d770ca51e71409cbdab | Added 161-draw continuation design and acceptance criteria | DOCUMENTED | Initial design/diagnosis record. |
| 2026-12-12 | 1a84908d8146301be8e0b8f6bb75c0bd0c8a4f9b | Data-pool builder, validation workflow, main-only publisher, first-install bootstrap | IMPLEMENTED | Builder/fixture validation only; no real data-pool publication. |
| 2026-12-12 | f0c67eee7170cd7399f92acd95350070b005ba28 | Made product-index reason assertion case-insensitive in SyncDatePlannerTest | TEST-ONLY | No provider or canonical data change. |
| 2026-12-12 | 3799ff18acbe4a0c593d057a29789b4fd11e4c0e | Corrected missingDrawIdCount expectation to internal gap count; remaining IDs remain separately represented | TEST-ONLY | Run 48968199302 passed unit tests and debug APK but failed an emulator assertion (expected 6 product scopes; actual 5). |
| 2026-12-12 | b7416ffbe0b101b2f1bad2130c400e95122e92ac | Corrected DashboardArchiveRefreshInstrumentationTest to expect five product scopes | TEST-ONLY | Latest full PR CI passed on this HEAD. |
| 2026-12-12 | 48969121405 | LOTOSI Android CI | PASS | Android 11+ check, Kotlin compile, unit tests (651; 0 failures/errors/skipped), debug APK, APK signature checks, API 35 instrumentation (36; 0 failures/errors/skipped), and PR-only hardened Release APK/signature checks passed. Production Release publication was skipped as expected for a Draft PR. |
| 2026-12-12 | 48969121328 | LOTOSI Data Pool Validation | PASS | Builder validation and Python fixture tests passed. This is not evidence of a real canonical pool. |
| 2026-12-12 | 48969121325 | LOTOSI Clean Source Guard | PASS | Source-policy, binary/nested archive scanner, platform baseline and quorum checks passed. |
| 2026-12-12 | 48969121333 | LOTOSI CodeQL | PASS | Java/Kotlin analysis completed successfully. |

The four latest workflow runs are linked to PR HEAD `b7416ffbe0b101b2f1bad2130c400e95122e92ac`. Android CI used the pull-request test merge commit `75503ff21d856ebfe13db3d587ef0283f1ce38dd` for its checkout.

## Data Pool bootstrap implementation — 2026-12-12

Implemented on the experiment branch:
- Python package builder validates the SQLite v3 schema, five product-wide streams with at least 161 TRUE records; latest 161 must be gap-free, Lotto DAY_13 + NIGHT_21 pooled, source quorum evidence, each referenced raw-body SHA-256, payload structures and archive safety limits.
- Python tests cover a complete five-product fixture, a 160/161 shortfall, and tampered raw evidence.
- A GitHub-hosted validation workflow runs those tests on PR/push.
- A main-only GitHub Release publisher accepts a successful main-branch staging artifact, validates it, uploads a hash-versioned ZIP first and advances the stable manifest last.
- Android first-install WorkManager bootstrap reads the GitHub Release manifest, validates five product stream counts and source policy, downloads the allowlisted asset, verifies byte count/SHA-256 and imports through the existing empty-store-only restore path.
- Existing history/evidence causes bootstrap to skip. No local data is overwritten.
- The bootstrap worker itself does not access provider websites.

### Real data-pool publication gate

**NOT PUBLISHED / BLOCKED:** No staging artifact containing a real canonical SQLite database plus immutable evidence has been supplied. The repository README still reports the real data pool as NOT PUBLISHED. No GitHub Release asset or seed database is fabricated or published from fixtures, test data, raw captures, or provider-index observations alone.

The staging artifact required by `.github/workflows/publish-data-pool.yml` must contain exactly one `lotosi-canonical-history.db` and one `immutable-source-evidence/` directory. Its source workflow must have completed successfully on `main` (not a pull request). Publication is blocked unless every product stream meets the latest-161-consecutive-row/2-of-3 gates.

## Source-aware continuation status

**NOT IMPLEMENTED.** Current source-code inspection at PR HEAD confirms:
- The discovery resolver chooses the configured product-index URL when `localDate == null`; `targetDrawId` does not select an older page.
- The HTML parser can only select identities present in the fetched page; it does not follow or persist a verified older-page locator.
- The targeted discovery coordinator re-invokes the adapters without a provider-page cursor.
- The coordinator's maximum 20-ID batch is a processing cap, not proof of older-page traversal.
- `DrawSyncCheckpointStore` stores date attempts and confirmed-NOT_PUBLISHED TTL state, not a durable provider-history cursor.
- No current test proves that all five products can traverse older provider pages, resume after process restart, and avoid repeating successful per-source evidence.

Do not guess pagination URLs, query parameters, selectors, or cursor tokens. Inspect actual provider DOM/network continuation behavior before proposing implementation. Preserve the current approved three-provider set, source policy, quorum and stored source evidence.

## Changed-file accounting

The current PR diff at HEAD `b7416ff` contains **34 changed files relative to main**. The earlier figure of 13 files is stale and must not be used as the total PR inventory. The 34-file scope includes workflow, Android bootstrap/device-sync, tests, data-pool tooling, and documentation changes; it is not 34 source-pagination implementation files.

## Acceptance gate before merge

- [ ] Source-aware pagination/older-page continuation implemented for each active provider without changing approved source policy or existing provider endpoints without separate approval.
- [ ] Persisted source evidence is consulted per exact draw identity; already captured valid sources are skipped on subsequent runs.
- [ ] Continuation resumes at the next source not yet successfully captured after process restart.
- [ ] Failed attempts are retryable; valid captures are not downloaded again.
- [ ] Duplicate/overlapping provider pages do not inflate draw counts.
- [ ] Two independent matching active sources are required for canonical TRUE.
- [ ] Conflicts and unverified evidence never count toward 161.
- [ ] The model window selects exactly the latest 161 consecutive verified draws for each product; retained canonical history may exceed 161. Lotto's window contains 161 total across both daily sessions, not 161 per session.
- [ ] Each retrieval batch contains at most 20 IDs and continuation resumes from the first unresolved ID.
- [ ] No unapproved provider/source, endpoint, fixture, or test is introduced.
- [ ] Android API 30+ minimum-platform verification, Kotlin compile, unit tests, APK build, emulator instrumentation and repository policy checks all PASS on the same final HEAD.
- [ ] Real canonical history and immutable raw evidence prove all five 161-draw windows, with exact 2-of-3 quorum and no sequence gaps.
- [ ] Final diff and raw-data integrity reviewed; user approval obtained.
- [ ] Only then merge the reviewed PR into main.

## Current disposition

CI is green on the last audited HEAD, but the source-aware continuation and the real 161-draw data gate are still incomplete. PR #30 remains Draft and is **NOT READY TO MERGE**. No source roster, source endpoint, source priority, raw evidence, canonical history, quorum, AI algorithm, or training pipeline change is authorized by this log.
