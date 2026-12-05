# LOTOSI P4 — OLD SOURCE CANDIDATE AUDIT (EXACT MAIN ARCHIVE)

Date: 2026-12-05 (Asia/Ho_Chi_Minh)

## Decision

**SOURCE CANDIDATE FOUND / NOT ACCEPTED. P4 remains BLOCKED.**

The old repository's exact `main` archive has now been retrieved and inspected. The predictor and learner source files listed below are present. This resolves the earlier source-availability blocker, but does not authorize production integration. G1 physical-device acceptance remains partial; do not start G2/G3 shadow restoration until the G1 acceptance evidence is complete.

No application source, algorithm, weights, training inputs, canonical history, or production pipeline were changed by this audit.

## 1. Exact source archive identity

- Old repository: `kiadrivermyhome/LOTOSI-Android-Test`
- Old repository branch: `main`
- Old repository commit: `4783aa74ab4e476d1e68a264eba6c6948adf2aa4`
- Git tree entry: `LOTOSI_A1_P7_BackupRestore_Candidate.zip`
- Git blob SHA: `aa3b26ed8d6a9038955fbd0b1b69bd2662a5e0e7`
- ZIP bytes: **2,467,634**
- SHA-256: `ce4e1feeaf59cab9dffd1df51585e0111d2e65761e140d5919c9b8cee6a301b4`
- ZIP directory entries: **1,390**
- Files excluding directory entries: **1,344**
- ZIP CRC/integrity: **PASS**

The old repository's Android Build and Test workflow run [#47095857551](https://github.com/kiadrivermyhome/LOTOSI-Android-Test/actions/runs/47095857551) printed the same expected and actual SHA-256, then passed Kotlin compilation, unit tests and Debug APK assembly. That workflow did not run Android instrumentation tests.

The exact nested ZIP bytes were independently retrieved from old-repository Actions artifact #15720409698 (workflow run #47109106267). Its nested archive SHA-256 matched the old `main` ZIP identity above. This confirms the candidate bytes reviewed here are identical to the file stored in the old `main` tree.

### Earlier D5 candidate comparison

An earlier D5 artifact ZIP had a different whole-archive SHA-256 `e1a2b681b208769b6e9ef9939e2ffc6d8e77ff884e2db53417aa0974f15bcf14` and is not the authoritative old-main archive. Four relevant predictor/learner files were compared byte-for-byte; their SHA-256 values match the exact old-main archive, as listed below. The archive-level identity must not be confused with the individual source-file parity.

A separate old-repository CI-2 run [#47109106267](https://github.com/kiadrivermyhome/LOTOSI-Android-Test/actions/runs/47109106267) failed at instrumentation-test compilation with `LoteXsktSourceAdapterTest.kt:614:2 — Syntax error: Missing '}'`. This is a test/overlay compilation failure; it is not a failure of the four predictor source files and is not evidence that those formula outputs passed tests.

## 2. Archive inventory and prohibited-source scan

The exact old-main ZIP contains:

| Area | Kotlin files | Files matching `vietlott` / `vietlot` |
|---|---:|---:|
| `app/src/main` | 277 | 20 |
| `app/src/test` | 86 | 6 |
| `app/src/androidTest` | 144 | 18 |
| `app/src/debug` | 5 | 0 |
| Historical root MainActivity snapshots | 2 | 2 |
| **Total** | **514** | **46** |

The two additional root-level snapshots are `MainActivity_Pass15B.kt` and `MainActivity_Pass15D1.kt`; they are not part of `app/src` production sources.

The 46 matching files include old source adapters/parsers, source-priority and schedule code, receipt issuer/admission, MainActivity, tests and test fixtures. Do not import those files, fixtures, URLs, or provenance into the new canonical repository.

No `LICENSE`, `NOTICE`, or `COPYING` file was found in the archive. Source ownership/licensing provenance is therefore **NOT ESTABLISHED** and must be resolved before copying or redistributing code.

## 3. Predictor and learner source findings

### 3.1 Six-number online logistic scorer

Source:
`app/src/main/java/vn/loteai/app/LoteSixNumberPredictionEngine.kt`

SHA-256:
`260c61a1d199152d31ba3b4d30cfd1fc848acd15b52ab310cae724a258193223`

The old engine registry identifies `six.main.online_logistic.production` as a production engine. The scorer is separable from network, UI and persistence orchestration, but it is not a fully pure typed interface as-is: it accepts old `JSONObject`-shaped history and has optional persistence/time-dependent behavior.

Formula/configuration observed in source:

- Initial weights: `[-1.4, 0.25, 0.15, 0.10]`
- Features: bias, long-run frequency, recent-20 frequency, normalized gap
- Learning rate: `0.035`
- L2: `0.0005`
- Sigmoid input clamp: `[-20, 20]`
- Up to the last 500 valid rows, replayed chronologically with per-row online updates; ranking is produced after replay.

No exact formula-level golden test was found that calls the scorer and pins the complete deterministic output/weight evolution. This must be added before any SHADOW acceptance.

**Do not port the old six-number UseCase unchanged.** It selects 7 main numbers for Power 6/55 and also handles a separate special number. The current LOTOSI contract requires six main numbers plus a distinct special-number field. Keep the scorer's equations/weights intact; only a future product adapter may map canonical typed records into the scorer.

The old `predictSpecialFromHistory` is a separate 1..12 frequency/gap baseline for Lotto 5/35. The old registry marks the general special path UNKNOWN / not production eligible. It is not authority to enable a special-number predictor in LOTOSI.

### 3.2 Three-digit V3.2 calculation helper

Source:
`app/src/main/java/vn/loteai/app/LoteThreeDigitModelLearningEngine.kt`

SHA-256:
`e2c8840f432e9fdea82edde6f4134b9e83012563ea5b658cf459d637a838f951`

This file provides Top-10 ranking, adaptive method-weight normalization, chi-square uniformity diagnostics and V3.2 empirical-Bayes candidate ranking.

The ranking blends:

- Overall score: 0.30
- Recent-30 score: 0.20
- Recent-100 score: 0.20
- Recent-300 score: 0.10
- Decayed score: 0.20

It also combines an adaptive 60/40 method family and, when non-uniformity is flagged, a 50/50 blend of the standard blended and adaptive values. Deterministic tie-break order is part of the original source behavior.

Existing direct tests cover basic `rankTop10` tie-breaking and input-size rejection. No exact golden coverage was found for `rankFinalCandidates`, `normalizeMethodWeights` or `evaluateUniformity`.

### 3.3 Three-digit chronological learner

Source:
`app/src/main/java/vn/loteai/app/LoteThreeDigitOnlineLearningEngine.kt`

SHA-256:
`5bb8475f1b34a5debb04105914ad24e77530e5fec62a80b9e595cde0b28fb4d5`

The source contains chronological learning/state orchestration, distinct Max 3D and Max 3D Pro handling, pooled prize-group observations within a product, 30/100/300 windows, exponential decay, scored-forecast feedback, positional digits and random/Monte Carlo controls.

It is **not portable as-is**. `LoteThreeDigitLearningSnapshot.capture` invokes the old `LoteVerifiedLearningAdmissionPolicy`, which relies on the old Vietlott + XSKT source identities. A future adapter must consume only the new LOTOSI typed snapshot after current 2-of-3 verification, immutable raw-evidence, exact identity and chronology gates. Preserve the learner's temporal ordering and do not merge the separate Max 3D and Max 3D Pro model/state boundaries.

The old snapshot also contains legacy product/group concepts outside the present five-product scope. Those must not be propagated into the canonical LOTOSI schema.

### 3.4 Prospective 3D method is separate from V3.2

Source:
`app/src/main/java/vn/loteai/app/LoteThreeDigitProspectiveForecastUseCase.kt`

SHA-256:
`ae7ba546220ef3c555529761110d60aff8b801827578669347a540e66c304e26`

This method uses the Special prize group only, requires at least 100 draws and calculates four methods including a chronological 70/30 adaptive split. It is not the all-prize V3.2 learner. The old registry labels it RESEARCH_ENGINE / UNKNOWN / manual review, not production-approved. Do not merge it with V3.2 or infer that it is a production predictor.

## 4. Compatibility with canonical LOTOSI

The current canonical policy requires five XỔ SỐ KIỂU MỸ products, three independent approved sources (XSKT.com.vn, Minh Chính, Xổ Số Minh Ngọc), fixed quorum 2-of-3, Android API 30+, exact product/draw/date/slot identity, raw-response SHA-256 evidence and no future-data leakage.

Specific incompatibilities to preserve as hard blockers:

1. Old six-number UseCase selects seven Power main numbers; current schema is six main + separate special.
2. Old learning admission depends on prohibited Vietlott and old source identities; it cannot authorize LOTOSI training.
3. Old 3D snapshot/product concepts include legacy categories outside current five-product scope.
4. No complete formula-level golden parity suite exists for the key scorers/helpers.
5. No license/ownership evidence is present in the archive.
6. No production feature semantics or forecast input adapter has yet been approved in the new repo.

The current new repository's Feature Store and Forecast Receipt infrastructure does not itself generate predictor candidates; it remains an infrastructure boundary, not a substitute for the old predictor source.

## 5. Required intake and port sequence

Do not import the full old app, UI, source adapters, source admission, persistence layer, scheduler, MainActivity or test fixtures.

Before any G2/G3 source port:

1. G1 is marked DONE by explicit owner acceptance on 2026-12-05; do not reopen it as a prerequisite for G2/G3. UI `SAVED` alone is not the full device-level acceptance proof.
2. Obtain license/ownership/provenance evidence for the exact archived source.
3. Create a typed adapter from current canonical LOTOSI snapshot/payload types to the isolated scorer inputs. No old source classes, `JSONObject` data admission, filesystem or network code may cross into the domain core.
4. Add exact deterministic golden tests for the old source's score outputs, weights and tie-break ordering. Compare old-source outputs with the isolated port on a fixed, source-approved fixture set.
5. Add temporal/no-future-leakage tests, product schema tests (6 main + separate special; exact 3D 20-token groups), slot isolation and current verified-admission tests.
6. Register candidates as SHADOW only. Do not connect to the production forecast path or activate training, checkpoint resume, Champion selection or promotion.
7. Run Android 11+ platform verification, Kotlin compile, all unit tests, Debug APK/signature verification, API 35 SQLite instrumentation and Clean Source Guard on the exact commit. Preserve one canonical `main`; no side branch or parallel ZIP baseline.

## 6. Final disposition

**P4 source intake: SOURCE CANDIDATE FOUND / NOT ACCEPTED.** Exact old-main archive identity and four candidate module hashes are verified. Static source analysis is complete for the named scorer/learner files and the prohibited-reference inventory. License/provenance, formula-golden parity, typed-snapshot adaptation, temporal tests and production acceptance remain open.

**G2/G3: READY FOR SHADOW IMPLEMENTATION.** G1 is DONE by owner acceptance. The predictor source is a source-matched historical candidate; port only isolated calculations. Preserve original formula/weights, use current typed LOTOSI snapshots, and keep SHADOW separate from production. Source attribution remains attached to the code record; no redistribution/license claim is made.

No application code, formula, weights, training data, canonical history, provider roster, quorum or production pipeline was changed by this audit.


---

## G2/G3 SHADOW SOURCE PORT — 2026-12-05

Two isolated calculation cores have now been ported into the canonical domain package:
- G2 six-number online-logistic scorer, source version online-logistic-v1; supports only MEGA_6_45 and POWER_6_55, and never passes Power's separate special number into the main-number model.
- G3 3D V3.2 all-prizes-pooled ranker; supports only MAX_3D and MAX_3D_PRO, with separate pool/product snapshot identities and preserved 000–999 strings.

The exact historic source archive and the individual source-file hashes are included in the Kotlin KDoc and the dedicated G2/G3 source-port audit. Both engines accept only immutable, integrity-validated LOTOSI DatasetSnapshot inputs, enforce the product calendar/slot and cutoff, return SHADOW-only outputs with snapshot ID and history fingerprint, and do not persist model state.

The six-number candidate is a per-number score list, not a generated ticket. The 3D candidate is a ranked Top-10 list, not a fabricated four-prize 20-token prediction. No new ticket/portfolio-selection policy or Forecast Receipt is invented. Positional scored-forecast feedback, Monte Carlo control and the separate 3D prospective method remain later G3 integration work. No production path, neural trainer, checkpoint resume or promotion is enabled.

The first source-port commit is an implementation candidate until the exact commit passes Android CI and Clean Source Guard. A shadow core PASS does not mark the full G2/G3 production phases complete.
