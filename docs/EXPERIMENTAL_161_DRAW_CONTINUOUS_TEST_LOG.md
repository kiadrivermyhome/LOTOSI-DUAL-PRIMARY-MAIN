# LOTOSI experimental branch — continuous test log

## Control record

- Repository: kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN
- Experiment branch: test/backfill-recovery-2026-12-12
- Baseline commit: 9e46d60eae8d9c3aac163af5473b8a16102c64c8
- Scope: source-aware continuation until 161 verified canonical draws per product/concrete slot
- Main branch: protected from experimental edits; no merge authorized by this log

## Non-negotiable data controls

- Do not modify source definitions, provider priority, source endpoints, parser contracts, or historical raw evidence without a separately reviewed requirement.
- Do not fetch a source again when valid persisted evidence already exists for the exact product + draw ID + draw slot.
- Continue with the next source not yet successfully captured for that exact identity.
- Failed, unavailable, invalid, or conflicting attempts remain auditable and retryable; they do not count as successful source captures.
- Only the existing two-of-three active-provider agreement can admit a canonical TRUE record.
- Count 161 distinct canonical TRUE identities independently for every product and concrete draw slot. Lotto DAY_13 and NIGHT_21 are separate scopes.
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
- [ ] Every product and concrete slot reaches 161 independently, or reports a precise shortfall without fabrication.
- [ ] No Vietlott source, endpoint, fixture, or test is introduced.
- [ ] Android API 30+ minimum-platform verification, Kotlin compile, unit tests, APK build, emulator instrumentation and repository policy checks all PASS.
- [ ] Final diff and raw-data integrity reviewed; user approval obtained.
- [ ] Only then merge the reviewed PR into main.