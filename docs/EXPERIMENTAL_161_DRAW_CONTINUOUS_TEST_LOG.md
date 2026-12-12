# LOTOSI experimental branch — continuous test log

## Control record

- Repository: kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN
- Experiment branch: test/backfill-recovery-2026-12-12
- Baseline commit: 9e46d60eae8d9c3aac163af5473b8a16102c64c8
- Scope: source-aware continuation until 161 verified consecutive canonical draws per product; Lotto sessions are pooled
- Main branch: protected from experimental edits; no merge authorized by this log

## Non-negotiable data controls

- Do not modify source definitions, provider priority, source endpoints, parser contracts, or historical raw evidence without a separately reviewed requirement.
- Do not fetch a source again when valid persisted evidence already exists for the exact product + draw ID + draw slot.
- Continue with the next source not yet successfully captured for that exact identity.
- Failed, unavailable, invalid, or conflicting attempts remain auditable and retryable; they do not count as successful source captures.
- Only the existing two-of-three active-provider agreement can admit a canonical TRUE record.
- Count exactly 161 consecutive canonical TRUE natural Draw IDs independently for each of the five products. Lotto DAY_13 and NIGHT_21 form one chronological product stream, preserving each row's actual slot.
- Never fabricate draw IDs or dates to fill a shortfall.

## Continuous reporting protocol

Each implementation commit and each CI run must be recorded below with UTC timestamp, commit SHA, changed files, test suite, result, failure summary, and artifact/run URL. CI reports are authoritative for PASS/FAIL; a successful compile alone is not a complete PASS.

## CI execution

The repository's existing LOTOSI Android CI workflow is configured for pull requests targeting main. It runs on GitHub-hosted ubuntu-latest runners, installs JDK 17 / Gradle 8.9 / Android SDK, runs Android 11+ minimum-platform verification, Kotlin compilation, unit tests, debug APK build and Android emulator instrumentation tests on API 35, then uploads APK and test reports as workflow artifacts.

An experimental pull request must remain draft until all acceptance tests pass. Do not enable auto-merge. Do not merge automatically. Merge requires a human-approved final review after a green required CI run and data-integrity checks.

## Run ledger

| UTC | Commit | Change | CI run | Result | Notes |
|---|---|---|---|---|---|
| 2026-12-12 | 512c4d7ee5219bfebf1e4d770ca51e71409cbdab | Added 161-draw continuation design and acceptance criteria | Pending PR CI | NOT TESTED | No production Kotlin or canonical data changed |

## Acceptance gate before merge

- [ ] Source-aware pagination/older-page continuation implemented for each active provider without changing source policy.
- [ ] Persisted source evidence is consulted per exact draw identity; already captured valid sources are skipped on subsequent runs.
- [ ] Continuation resumes at the next source after process restart.
- [ ] Failed attempts are retryable; valid captures are not downloaded again.
- [ ] Duplicate/overlapping provider pages do not inflate draw counts.
- [ ] Two independent matching active sources are required for canonical TRUE.
- [ ] Conflicts and unverified evidence never count toward 161.
- [ ] The model window selects exactly the latest 161 consecutive verified draws for each product; retained canonical history may exceed 161. Lotto's window contains 161 total across both daily sessions, not 161 per session.
- [ ] Each retrieval batch contains at most 20 IDs and continuation resumes from the first unresolved ID.
- [ ] No Vietlott source, endpoint, fixture, or test is introduced.
- [ ] Android API 30+ minimum-platform verification, Kotlin compile, unit tests, APK build, emulator instrumentation and repository policy checks all PASS.
- [ ] Final diff and raw-data integrity reviewed; user approval obtained.
- [ ] Only then merge the reviewed PR into main.

## Data Pool bootstrap implementation — 2026-12-12

Current experimental HEAD: `1a84908d8146301be8e0b8f6bb75c0bd0c8a4f9b`.

Implemented on the experiment branch:
- Python package builder validates the SQLite v3 schema, five product-wide streams with at least 161 TRUE records; latest 161 must be gap-free, Lotto DAY_13 + NIGHT_21 pooled, source quorum evidence, each referenced raw-body SHA-256, payload structures and archive safety limits.
- Python test suite covers a complete five-product fixture, a 160/161 shortfall, and tampered raw evidence.
- A GitHub-hosted validation workflow runs those tests on PR/push.
- A main-only GitHub Release publisher accepts a successful main-branch staging artifact, validates it, uploads a hash-versioned ZIP first and advances the stable manifest last.
- Android first-install WorkManager bootstrap reads the GitHub Release manifest, validates five product stream counts and source policy, downloads the allowlisted asset, verifies byte count/SHA-256 and imports through the existing empty-store-only restore path.
- Existing history/evidence causes bootstrap to skip. No local data is overwritten.
- The bootstrap worker itself does not access provider websites.

### CI at HEAD 1a84908

| Workflow | Run ID | Status |
|---|---:|---|
| LOTOSI Data Pool Validation | 48951882050 | SUCCESS |
| LOTOSI Clean Source Guard | 48951882063 | SUCCESS |
| LOTOSI Android CI | 48951882073 | IN_PROGRESS |
| LOTOSI CodeQL | 48951882049 | PENDING |

Data Pool Validation includes three Python tests: full five-product/161-draw fixture PASS; shortfall rejection PASS; raw-evidence hash tamper rejection PASS.

### Data publication gate

**NOT PUBLISHED / BLOCKED:** No staging artifact containing a real canonical SQLite database plus immutable evidence has been supplied. The last reviewed project handoff showed only five canonical records and did not prove at least 161 canonical records and a gap-free latest 161 for each of the five products. Therefore no GitHub Release asset or seed database is being fabricated or published. APK bootstrap is wired but will retry until a valid Release manifest exists.

The staging artifact required by `.github/workflows/publish-data-pool.yml` must contain exactly one `lotosi-canonical-history.db` and one `immutable-source-evidence/` directory. Its source workflow must have completed successfully on `main` (not a pull request). Publication is blocked unless every product stream meets the latest-161-consecutive-row/2-of-3 gates.

### Changed-file inventory for this experiment

13 files changed relative to main. Production Kotlin change is limited to the first-install data-pool client, WorkManager scheduler, AppContainer wiring, Application schedule hook and a shared restore entry point for a verified public bundle. No prediction algorithm, AI weights, training pipeline, provider set or existing canonical data was changed.
