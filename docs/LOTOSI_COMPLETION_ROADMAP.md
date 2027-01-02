# LOTOSI Completion Roadmap

**Document status:** Active integration and acceptance plan  
**Integration PR:** [#54](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/pull/54)  
**Integration branch:** `b17-datapool-main-integration`  
**Authoritative contract:** B1.7, with the user's 2027-01-02 explicit simplification of the admission rule applied to all five products  
**Scope:** Complete Data Pool first, then finish the Android APK, then run end-to-end acceptance.

## 1. Governance and non-negotiable constraints

1. PR #54 is the single integration branch and source of truth for this completion effort.
2. Do not merge PR #51, #52 or #53 independently. Do not close them until their required changes have been integrated into #54 and #54 has passed final acceptance.
3. Do not merge #54, change production `main`, publish a production Data Pool release, or overwrite production data without explicit user approval.
4. Do not change lottery prediction algorithms, AI weights, model configuration, or training logic beyond contract/compatibility fixes unless explicitly approved.
5. Do not fabricate lottery results or backfill missing Draw IDs with synthetic data.
6. Do not repeatedly fetch providers when valid persisted RAW captures can be replayed. Respect approved-provider and anti-bot safeguards.
7. Report PASS only when all mandatory checks for the exact current HEAD have completed successfully. Skipped live-provider jobs in PR CI are intentional safety controls, not evidence of production ingestion success.
8. Every implementation step must retain evidence: commit SHA, exact HEAD, workflow/run IDs, test results, and relevant artifact hashes.

## 2. Authoritative B1.7 data contracts

- Five isolated product streams: `MEGA_6_45`, `POWER_6_55`, `LOTTO_5_35`, `MAX_3D`, `MAX_3D_PRO`.
- `LOTTO_5_35` is one `ALL_SESSIONS` product stream; `DAY_13` and `NIGHT_21` are draw metadata, not stream identity.
- Draw ID is the official natural provider draw code (mã kỳ), normalized to digits-only and padded to the agreed minimum width. Date/session are metadata, not identity.
- Canonical identity is `(product_id, draw_id)`.
- RAW retention: latest 200 natural Draw IDs per product, with provenance and immutable evidence.
- Server Canonical History is full verified append-only history.
- Distribution Data Pool is a bounded snapshot of latest 200 Draw IDs per product; creating the snapshot must not truncate server Canonical History.
- Training input: latest 161 consecutive verified natural Draw IDs per product, with valid product payloads.
- Admission rule for all five products: the official product-scoped natural Draw ID is present, the product result has the exact required count/shape, and at least two distinct approved sources (2-of-4) provide the same normalized result. No separate date/session metadata quorum is required. Preserve source provenance and immutable evidence.
- No universal 365-calendar-day gate.
- Android support: API 30 (Android 11) and newer only.

## 3. Phase A — Complete and accept Data Pool

### A1. Server builder and distribution packaging
- [ ] B1.7 schema and product-only stream identity are consistent across builder, manifest, validator, merge and Android reader.
- [ ] Server Canonical remains append-only and complete.
- [ ] Distribution snapshot contains no more than the latest 200 natural Draw IDs per product.
- [ ] RAW capture/evidence packaging is bounded and deterministic, includes only evidence referenced by the snapshot, and stays within Android restore limits.
- [ ] Manifest records separate Canonical and Distribution policies, schema/catalog identity, snapshot identity and integrity hashes.
- [ ] Validator rejects malformed identities, excess records, missing/extra evidence, invalid hashes and incompatible payloads.
- [ ] Power 6/55 and 3D/3D Pro payloads conform exactly to B1.7 (including 3D prize-group wrapper, duplicate-value preservation and ordering rules).

### A2. Android database and restore contract
- [ ] SQLite schema v5 identity and evidence foreign keys use product + natural Draw ID.
- [ ] v3 → v4 → v5 migration is tested with legacy duplicates, normalized Draw ID collisions, evidence preservation and rollback/fail-closed behavior.
- [ ] Backup/restore expected schema, manifest schema and SQLite `user_version` are deliberately distinguished or aligned with explicit contract tests; never change a version number without verifying the producer/consumer contract.
- [ ] Android Bootstrapper accepts the B1.7 manifest and exactly the five product-only stream keys.
- [ ] Restore size, file-count, hash, path and non-empty-store safeguards pass.

### A3. Data Pool acceptance
- [ ] Builder unit/contract tests PASS.
- [ ] Server ingestion offline tests PASS.
- [ ] Android compile, unit tests and instrumentation/migration tests PASS.
- [ ] Source policy and CodeQL PASS.
- [ ] Fixture tests prove append-only Canonical and bounded Distribution independently, and prove the same simple 2-of-4 admission rule across all five products.
- [ ] No production provider fetch or production release is performed by PR validation.
- [ ] Record exact release/snapshot SHA-256 and file inventory before any separately authorized production publication.

**Phase A exit:** Data Pool contracts, Android bootstrap/restore and all mandatory offline CI checks pass on the same exact PR #54 HEAD. No production publication is implied by this exit.

## 4. Phase B — Finish the Android APK

This phase starts after Phase A exit, while continuing on PR #54.

### B1. RAW acquisition and reconciliation
- [ ] Port the required PR #53 functionality selectively; do not copy whole files where they conflict with B1.7.
- [ ] Replay persisted `DISCOVERY_INDEX` and `DATED_RESULT` captures on subsequent runs, not only initial bootstrap.
- [ ] Local RAW replay must work without a network request and must not be hidden by provider cooldown state.
- [ ] Validate capture provenance, age/header constraints, source, product, role and natural Draw ID before parsing.
- [ ] One canonical result-key implementation is used consistently by parser, quorum, admission, replay, Canonical, snapshot and Training consumers.
- [ ] Apply one admission rule to all five products: exact natural Draw ID, exact product-specific result count/shape, and matching normalized result from at least two distinct approved sources (2-of-4). Date/session remain metadata and do not create a second quorum or block an otherwise valid result.
- [ ] Pending/conflicting results with fewer than two matching approved sources never enter Canonical or Training; matching 2-of-4 results with valid Draw ID and exact product result count/shape are admitted without a separate metadata quorum.
- [ ] Add regression tests for replay, malformed captures, duplicate IDs, conflicting payloads, stale capture, throttle/cooldown and anti-bot behavior.

### B2. Device authentication and Data Pool sync
- [ ] Integrate required PR #51 GitHub App Device Flow functionality without merging PR #51 wholesale.
- [ ] Secure token handling; no token or secret in logs, source or artifacts.
- [ ] First install can download and validate the approved Data Pool snapshot.
- [ ] Subsequent sync is incremental and idempotent; local and remote snapshot identity/hash are checked.
- [ ] Retry, offline, cancellation, partial download, restore failure and stale snapshot states are visible and recoverable.
- [ ] Never overwrite verified local data with an invalid or older snapshot.

### B3. Manual Refresh and scheduled collection
- [ ] Manual Refresh immediately attempts the latest eligible official result regardless of scheduled sync time.
- [ ] Fetch only what is needed; reuse persisted captures and avoid redundant provider calls.
- [ ] Provider failure/rejection follows the approved fallback, provenance and verification policy; secondary/unverified evidence cannot overwrite official verified Canonical data.
- [ ] Daily polling respects each product's actual schedule and Lotto sessions.
- [ ] UI state clearly distinguishes verified, pending, conflict, unavailable and stale.

### B4. APK features and UX
- [ ] Prediction screen and product selection work for all five products.
- [ ] History displays correct natural Draw IDs, date and session metadata.
- [ ] Backtest and OOS screens use frozen, leakage-safe evaluation contracts.
- [ ] AI Training admission uses exactly the latest 161 consecutive verified draws per product.
- [ ] Neural training receipts/checkpoints and pipeline lineage remain auditable; do not silently claim a production trainer is connected if it is not.
- [ ] Apply approved LOTOSI dark navy + cyan visual baseline consistently.
- [ ] Android 11/API 30+ compile and runtime behavior; verify navigation, process recreation, network loss, storage pressure and ANR/performance.

### B5. APK acceptance
- [ ] Unit tests and instrumentation tests cover the above flows.
- [ ] Device Flow and sync tests use safe test credentials/environment.
- [ ] No production provider access from PR CI unless explicitly authorized.
- [ ] APK artifact is reproducible, versioned and SHA-256 recorded.
- [ ] Test on supported Android 11+ devices/emulators; report device/API and exact artifact hash.

**Phase B exit:** Required APK functionality is implemented and verified; no unresolved critical data integrity, authentication, restore, sync, ANR or training admission defects remain.

## 5. Phase C — End-to-end system acceptance

- [ ] Verify Provider → immutable RAW → replay/parser → reconciliation/quorum → Canonical → Data Pool snapshot → Android restore/sync.
- [ ] Verify product isolation and natural Draw ID continuity for all five products.
- [ ] Verify no duplicates, fabricated results, look-ahead leakage or unverified admission.
- [ ] Verify Canonical append-only and Distribution latest-200 independently.
- [ ] Verify Feature Store lineage and latest-161 Training window.
- [ ] Verify frozen forecast receipts, matured-target handling and OOS statistical contracts.
- [ ] Verify Neural Training receipt/checkpoint lineage where production functionality exists.
- [ ] Run all mandatory workflows on the exact final HEAD: Android compile/unit/instrumentation, server offline, builder, source policy and CodeQL.
- [ ] Record final test matrix, workflow URLs, commit SHA, artifact hashes and known limitations.

**Phase C exit:** All mandatory checks pass on the same exact HEAD and user reviews the final acceptance report.

## 6. PR disposition

| PR | Role | Disposition |
|---|---|---|
| #51 | Device Flow / sync / UX source changes | Port required functionality into #54; close only after final #54 acceptance |
| #52 | Natural Draw ID / identity contract | Preserve B1.7-compatible contract in #54; close only after final #54 acceptance |
| #53 | APK RAW replay / reconciliation / canonical result key | Port and test required functionality in #54; close only after final #54 acceptance |
| #54 | Single integration branch | Continue Phase A → B → C; do not merge or publish production without explicit approval |

Closing #51–#53 means closing the PRs after their required changes are accounted for; it does not mean deleting their branches or discarding their history.

## 7. Progress log

Update this section after each verified milestone. Never mark a task complete based only on a commit existing.

| Date | Phase / item | Result | Evidence (commit / workflow / artifact) | Notes |
|---|---|---|---|---|
| 2027-01-01 | Integration branch / PR #54 | IN PROGRESS | PR #54; branch `b17-datapool-main-integration` | Single integration branch established |
| 2027-01-01 | B1.7 manifest schema and product stream alignment | IMPLEMENTED; CI pending | Commit `4319c2db5143cb0640d1341b24bcba625c34d391` | Android manifest reader/test aligned to schema v5 and five product-only streams |
| 2027-01-01 | Builder / server offline / source policy / CodeQL | PASS | PR #54 HEAD `d03d83150025de89d01be1153f1c90342250b076`; workflow runs `53165604035`, `53165603999`, `53165604008`, `53165604009` | Exact-head checks completed successfully |
| 2027-01-01 | Android compile / unit / SQLite instrumentation / Debug and PR Release APK | PASS | PR #54 HEAD `d03d83150025de89d01be1153f1c90342250b076`; Android workflow `53165604046`, job `164638918968` | API 35 emulator SQLite integration passed; production signing/build intentionally skipped |
| 2027-01-01 | Phase A CI gate | PASS (CI only) | Exact HEAD `d03d83150025de89d01be1153f1c90342250b076` | Does not by itself certify production Data Pool publication or every A1–A3 acceptance item |
| 2027-01-02 | PR #53 RAW capture reader and offline inventory | PARTIALLY PORTED; CI PENDING | Commits `f129f663686dee3a5fe5fcc9f39f01bb678a3458`, `f855009be1c87a6044f0fdbadfff70dbace09c41`, `4d58f3848161840e47a022d0fdc7dc6a7b01c201` | Ported persisted DISCOVERY_INDEX + DATED_RESULT reader, client tests and offline inventory parser. Coordinator replay wiring and regression tests remain outstanding. |
| 2027-01-02 | Coordinator persisted RAW replay | IMPLEMENTED; CI PENDING | Commits `4d079dc2b4eef9020da3ba031fa365bfbc8c48ec`, `3ce2312fc4b8f442f61953a919369ba497c43019` | Added all-run replay of persisted DISCOVERY_INDEX and DATED_RESULT captures with provenance/age/throttle validation. Follow-up prevents duplicate replay during initial bootstrap. Exact-HEAD Android regression tests still required. |
| 2027-01-02 | APK completion | IN PROGRESS | Phase B checklist | Begin with persisted RAW replay, then reconciliation/canonical result key, Device Flow and sync |
| 2027-01-02 | B2.2 Offline Data Pool sync retry contract | TEST ADDED; CI PENDING | Commit `452900ba6dd684bdeb3261087fbbfacc40239bf8`; `GitHubDataPoolBootstrapperIntegrityTest.offlineGitHubFailurePropagatesWithoutMutatingCanonicalOrAdvancingCheckpoint` | Simulates unavailable GitHub network; verifies the IOException propagates for WorkManager retry handling, Canonical/evidence/RAW remain unchanged, and the applied-archive checkpoint is not advanced. Worker-level retry/cancellation and lock-release instrumentation remain outstanding. |
| 2027-01-02 | B2.1 Canonical merge failure / append-only evidence recovery regression | TEST ADDED; CI PENDING | Commit `8b85f2bc15d5d8db52a50c485b0cf704742840da`; `LOTOSIBackupRestoreCoordinatorTest.appendsVerifiedFiveStreamDataPoolArchiveToDeviceAndIsIdempotent` | Injects a SQLite Canonical insert failure after evidence import; asserts Canonical/evidence links remain unchanged while verified evidence is retained; removes fault and replays the same archive to prove idempotent recovery. Checkpoint atomicity through the bootstrapper remains a separate test gap. |
| 2027-01-02 | B2 Device Flow / Data Pool sync implementation review | IMPLEMENTED; FAILURE-CASE ACCEPTANCE PENDING | PR #54 HEAD `9ac7830015dcd8b673914e5036278c976da2e269`; `GitHubDataPoolBootstrapper.kt`, `LOTOSIDeviceSyncWorker.kt`, `LOTOSIDataPoolBootstrapWorker.kt`, `GitHubDataPoolBootstrapperIntegrityTest.kt` | Confirmed Device Flow token retrieval, pull→append-merge→push ordering, SHA-256/asset-size preflight, WorkManager network constraints and retry propagation. Existing instrumentation tests cover corrupt SHA and asset-size mismatch. Still required: stale snapshot/non-overwrite, restore/merge failure and checkpoint atomicity, offline/retry/cancellation worker tests, plus physical Android 11+ acceptance. No production Data Pool release is present/authorized. |


## 8. Change control

Any change to this roadmap must state:
- exact contract/task being changed;
- reason and evidence;
- affected producer/consumer/schema/tests;
- migration and backward-compatibility impact;
- whether production data or release is affected;
- exact commit and validation results.

B1.7 takes precedence over conflicting 2026-12-30 specifications where the user has explicitly authorized that precedence. Preserve all unrelated invariants.
