# LOTOSI — CHAT HANDOFF / MASTER WORK STATE
Date: 2026-12-03 (Asia/Ho_Chi_Minh)
Handoff revision: TRI-SOURCE UPDATE

## 1. Current user-confirmed decisions (mandatory)

- Continue autonomously in the agreed sequential workflow. Do not ask for routine approvals.
- Maintain ONE canonical source tree and ONE accepted Master Baseline. Do not create unnecessary branches, duplicate projects, or parallel ZIP packages.
- Canonical GitHub repository: `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`, default branch `main`, currently Private. This is the correct new project repository per the user's explicit confirmation. Do not modify the old repository.
- The ZIP `LOTOSI_MAIN_UPLOAD_PACKAGE_2026-12-03.zip` is only a temporary project-confirmation/reference package. It is NOT the canonical source of truth and must be replaced later. Do not extract it to populate or overwrite application source.
- Vietlott is prohibited as a data source in any form. Remove its operational logic and reject legacy Vietlott provenance. Preserve historical records only where needed for audit, quarantined/excluded from canonical history and all model inputs.
- Latest source policy is THREE sources:
  1. `XSKT.com.vn`
  2. `Minh Chính`
  3. `XoSo.xyz`
- User-confirmed tri-source behavior: `TRI_SOURCE_INTERCHANGEABLE=true`. The three sources may substitute for one another when a source is down or missing data; all three are NOT required for every draw. Normalize to a canonical schema and retain source provenance plus SHA-256 evidence. If source results disagree, set `CONFLICT`; never silently choose one result.
- Do not silently add a fourth source. Do not revive Vietlott.
- Important unresolved precision: the latest explicit instruction establishes interchangeable sources and conflict handling, but does not fully specify the minimum matching-source quorum required to mark a draw `VERIFIED` / `learningEligible`. Do not invent a quorum. Preserve fail-closed admission until the exact quorum is documented and tested. A missing source is not itself a conflict; disagreement is.
- Do not change prediction algorithms, AI weights, production pipeline, or training data except the minimum changes required for source-policy enforcement, provenance isolation, and source integration.
- Android minimum API 30 (Android 11)+ only.
- Preserve future-leakage safeguards, source evidence, provenance, persistent neural checkpoints, and training receipts.

## 2. Verified GitHub state at handoff

Repository: `https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`
- Default branch: `main`
- Repository visibility at latest check: Private
- Previous observed HEAD before this tri-source handoff update: `387063e4f47e24f2b3f3ea27f575f533c4ce3252`
- Prior files added: `README.md`, `SOURCE_POLICY.md`, `.github/workflows/source-policy.yml`.
- This handoff update replaces `SOURCE_POLICY.md` with the three-source policy and adds this handoff file under `HANDOFF/`.
- Existing files still present at last tree inspection:
  - `.github/workflows/main.yml` (legacy workflow; NOT yet disabled or replaced)
  - `.github/workflows/source-policy.yml` (created; successful run not yet verified)
  - `LOTOSI_CI_TRIGGER.txt`
  - `LOTOSI_MAIN_UPLOAD_PACKAGE_2026-12-03.zip` (reference only; must be replaced later)
- The repository does NOT yet contain the clean Android application source tree. Do not claim an Android build or test PASS.
- The old `main.yml` workflow extracts/builds the ZIP and attempts source edits/repackaging. This conflicts with the user's instruction that the ZIP is only for confirmation. Disable or replace this workflow before triggering it again. Do not run it against the ZIP.
- Audit `.github/workflows/source-policy.yml` for scan scope and self-matching before relying on it.

## 3. Uploaded confirmation ZIP audit (not canonical source)

Uploaded file: `LOTOSI_MAIN_UPLOAD_PACKAGE_2026-12-03.zip`
- Size: 2,454,949 bytes
- SHA-256: `0fa79b05eb62c64f71bdb21ee70370fdad20b6b35eab19d8cadab3c9b121b35c`
- ZIP integrity test: PASS (`testzip()` returned no corrupt member)
- Entries: 1,405
- Kotlin files: 521
- Kotlin test files: 231
- 11 paths contain Vietlott-related traces.
- 99 files contain Vietlott-related text matches in the scanned text formats.
- At least 12 production-source files and 21 test files contain Vietlott-related traces.
- Therefore this ZIP is NOT a clean source package and must not be published/extracted as the new source tree.
- Earlier baseline path `/mnt/data/lotosi_base/LOTOSI_FINAL_REPAIR_PACKAGE` was not present in the runtime when checked. Do not assume it exists.

## 4. Required next work sequence

1. Re-fetch repository `main` tree and HEAD before writing; preserve one mainline and avoid creating extra branches.
2. Keep `SOURCE_POLICY.md` aligned with the three-source policy and verify this handoff file is present.
3. Explicitly document and test the minimum independent-source quorum for `VERIFIED` and `learningEligible` before allowing any record into canonical history or model inputs. Until specified, fail closed.
4. Disable/replace `.github/workflows/main.yml`; it must never extract, build from, or republish the confirmation ZIP.
5. Audit and repair `.github/workflows/source-policy.yml` so it scans application/runtime/test/config files without self-matching the policy text. The guard must fail on prohibited-source traces in executable or data-admission paths.
6. Build the clean Android project directly in the canonical repository `main`, not by copying the old ZIP. Preserve useful architecture, neural training, receipts, audit and statistical components only after individual review and provenance scrub.
7. Perform a repository-wide case-insensitive source scan across Kotlin/Java, tests, resources, manifests, Gradle, workflows, SQL/DB migrations, bundled datasets, caches, backups, checkpoint metadata and docs. Explicitly reject legacy prohibited provenance.
8. Inspect and verify actual XSKT.com.vn, Minh Chính, and XoSo.xyz ownership/identity, endpoints, formats, supported game coverage, draw IDs/dates/times, cadence, and capture evidence. Never invent endpoints or parser contracts.
9. Implement independent adapters and deterministic normalization/reconciliation. Retain raw capture hashes, parser versions, retrieval timestamps, source identity, draw identity, and chronology guards. Disagreement => `CONFLICT`; missing source => pending/unverified as appropriate, not silent acceptance.
10. Trace source provenance through canonical history, receipt issuance, learning admission, Feature Store, training, backtest/OOS, and prospective forecast. Add negative tests for legacy and prohibited provenance.
11. Run Android API 30+ minimum-platform check, Kotlin compile, unit tests, instrumentation tests where available, APK build, secret scan, source scans. Report only observed results; no unsupported PASS claims.
12. Only after clean scans and test evidence, replace the temporary confirmation ZIP with a newly built clean Master package. Record SHA-256, ZIP CRC, file counts, Kotlin source/test counts, commit SHA and CI run.
13. Maintain one accepted Master Baseline and provide a new handoff with verified status and remaining blockers.

## 5. Product and data requirements to preserve

- Products: Mega 6/45, Power 6/55, Lotto 5/35 (bonus 1–12; two daily draws at 13:00 and 21:00), and 3D / Max 3D products.
- Mega schedule: Monday/Wednesday/Friday/Sunday.
- Power schedule: Tuesday/Thursday/Saturday.
- Lotto 5/35: daily 13:00 and 21:00; keep the two draw slots distinct.
- Experimental horizons: Mega/Power 3, 6, 9 months (~39/78/117 draws); Lotto 5/35 15/30/60/90 days (~30/60/120/180 draws). Experimental only.
- Existing statistical requirements remain unchanged unless explicitly scoped: Student-t critical values and at least 10,000 bootstrap iterations; closed-form hypergeometric baseline; Welford variance with Bessel correction; Chi-square GOF; Runs/Ljung-Box; multiple-testing correction; block/stationary bootstrap; Diebold-Mariano with HAC/Newey-West.
- Preserve 3D zero-padding and exact product/result schema; do not normalize away leading zeros or collapse draw slots.

## 6. Acceptance/reporting rules

Every completed handoff must report:
- One canonical branch/repository and exact commit SHA.
- Baseline identity and whether it is accepted or provisional.
- Changelog.
- ZIP CRC and SHA-256 for a generated package.
- Total file count, Kotlin source count, Kotlin test count.
- Source-scan results and secret-scan results.
- Compile, unit, instrumentation and APK-build evidence with CI run links.
- Verified items separately from pending items and blockers.
- No claim that tri-source ingestion, clean Android source, or test PASS exists until actually implemented and verified.

## 7. Immediate state

Current state is a policy/documentation scaffold on `main`, not a completed clean Android application. Continue from this repository and this handoff. The latest policy is tri-source: XSKT.com.vn, Minh Chính, XoSo.xyz; do not revert to the earlier two-source policy.
