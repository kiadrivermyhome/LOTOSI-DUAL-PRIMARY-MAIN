# LOTOSI — Master Status and Acceptance Record

Date: 2026-12-05 (Asia/Ho_Chi_Minh)  
Repository: kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN  
Canonical branch: main only  
Minimum Android: API 30 (Android 11+)

## Verified baseline

HEAD before the current P5 Freeze Gate change: `fe4fc7a38ce53fad7029369f60a7ec4522bc70e1`.

Android CI run `47527894515` and Clean Source Guard run `47527894502` both completed SUCCESS on that exact baseline. Android CI included API 30+ verification, Kotlin compilation, Unit Tests, Debug APK build, signing verification and API 35 SQLite instrumentation.

The P5 Freeze Gate commit must pass the same applicable checks on its own HEAD before this added work is marked PASS.

## Phase disposition

| Phase | Implemented infrastructure | Remaining production gate |
|---|---|---|
| P0.2 | MainActivity/ViewModel/repository boundary, app-scoped backup/restore, shared canonical pool reader, duplicate writer controls | Continue source-level duplicate-writer audit as flows expand |
| P3.1 | Schema-bound semantic catalog codec and append-only repository | No approved production formulas/catalog |
| P3.2 | Deterministic snapshot/schema/catalog/calculator builder | No reviewed production calculators |
| P3.3 | Snapshot → Builder → validated Artifact → validated Reader | Connected; fail-closed without approved feature definitions |
| P4 / ALG-01 | Exact old-main predictor/learner source located and attributed; selected G2/G3 calculation cores ported to isolated SHADOW | Production acceptance remains gated by complete source-family audit, typed/parity/temporal tests and separate policy approval |
| G2 | Six-number online-logistic source-matched SHADOW scorer for Mega 6/45 and Power 6/55 | Core added; source golden tests added; no ticket selection or production caller |
| G3 | 3D V3.2 source-matched SHADOW ranker for Max 3D and Max 3D Pro, separate pools | Core added; source golden tests added; positional feedback/Monte Carlo/prospective remain separate work |
| P5 | Immutable Forecast Receipt plus persisted-snapshot Freeze Gate | No forecast generation without P4 |
| P6 | Exact-target TRUE-result evaluator, hypergeometric baseline and rolling descriptive OOS | Not promotion-certified; statistical acceptance gates remain |
| P7 | Neural checkpoint/receipt storage and read-only P9 audit | Production trainer remains disabled; no real resume or promotion |

## P5 Freeze Gate

The new `FreezeForecastReceiptUseCase`:
- reads the exact persisted snapshot and revalidates its ID/fingerprint;
- requires product, slot and cutoff equality;
- rejects source draws after cutoff or at/after the target draw;
- validates optional Feature Artifact lineage through the Validated Reader;
- only then creates, appends and reads back the immutable receipt.

Missing/corrupt snapshot, fingerprint/cutoff mismatch, future-data leakage or invalid feature lineage must reject before receipt persistence.

## P4 / ALG-01 source intake — BLOCKED / CANDIDATE FOUND, NOT ACCEPTED

At the earlier audit HEAD `51d4c3a07d1fba5dff2b1bbcbe47a2aa6e7dfa9a`, the canonical `main` tree contained no source-backed production predictor or forecast generator. The exact old-project `main` source archive was subsequently located and audited; see the CURRENT EXECUTION ADDENDUM below. Forecast Receipt, Freeze Gate, exact-draw Evaluation, rolling OOS and paired Champion–Challenger classes remain admission/evaluation infrastructure, not predictors.

### Source candidates audited

1. The two available 2026-12-03 handoff ZIPs were inspected directly. `LOTOSI_CHAT_HANDOFF_ARCHIVE_2026-12-03.zip` contains exactly one Markdown file (`LOTOSI_CHAT_HANDOFF_IMMUTABLE_3_SOURCE_2_OF_3_2026-12-03.md`, 16,096 bytes). `LOTOSI_GITHUB_AUDIT_HANDOFF_2026-12-03_IPHONE.zip` contains exactly one Markdown file (`LOTOSI_GITHUB_AUDIT_HANDOFF_2026-12-03.md`, 6,232 bytes). Neither contains Kotlin/source code.
2. `LOTOSI_MAIN_UPLOAD_PACKAGE_2026-12-03.zip` is expressly classified as a confirmation/reference attachment by `SOURCE_POLICY.md`; it is not an accepted application source tree and must not be extracted, built, repackaged or merged.
3. The Library contains `lottoforecast-v0.1.21.zip`, matching the public release asset in `nlkcodenew/lottoforecast-release`. Release `v0.1.21` was published at `2026-10-26T05:07:10Z`. The public `manifest.json` declares the release asset as 7,152,539 bytes with SHA-256 `3aae24f3e33abee35646b1888d28b85d31725baaa97ef1314e87b8b9895bae69`; its file manifest lists `bin/lottoforecast` as a 5,324,568-byte executable, not Kotlin source. The repository README says this is a TrimUI Brick Pro / AArch64 Stock OS runtime release, requires a server for prediction, and that source code is managed in a separate private repository. This release ZIP is therefore not a source archive and is not eligible for LOTOSI Android integration. The published checksum is recorded as manifest evidence; the ZIP bytes were not independently re-hashed in this workspace.
4. The current GitHub connection exposes no repositories under owner `nlkcodenew`; the separate private source repository described by the release README is not readable through this connection. Its existence is not disproved; its source and provenance are simply unavailable for this audit.

References: [release v0.1.21](https://github.com/nlkcodenew/lottoforecast-release/releases/tag/v0.1.21), [README](https://github.com/nlkcodenew/lottoforecast-release/blob/main/README.md), [manifest](https://github.com/nlkcodenew/lottoforecast-release/blob/main/manifest.json), and [canonical SOURCE_POLICY](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/blob/main/SOURCE_POLICY.md).

### P4 disposition and remaining intake

P4 is now **SOURCE CANDIDATE FOUND / NOT ACCEPTED**. The exact old-main source archive has been inspected; named predictor/learner modules and their hashes are recorded in the current P4 audit. No predictor has been integrated or enabled, and no formula/weight is inferred from release binaries or output history.

The remaining P4 intake requirements are: complete G1 physical-device acceptance; obtain source ownership/license evidence for the exact archive; isolate scorer/learner calculations behind typed LOTOSI snapshot inputs; add golden parity tests for exact scores, weights and tie-breaks; test product/slot boundaries and no-future-leakage; then register candidates in SHADOW only. Do not connect production forecast paths or activate training, checkpoint resume or promotion.

No app code, algorithm, weights, training inputs, canonical history or production pipeline were changed by this audit.

## P7 blocker

AppContainer's neural executor deliberately returns `completed=false`. No production trainer adapter, model-specific checkpoint decoder/resume implementation, Champion promotion or training activation is present.

## Preservation rules

- One repository, one main branch; no side branches.
- Do not alter product catalog/schedules, source roster, quorum, canonical history, training data or production weights.
- Never invent predictor/feature/ranking formulas or model behavior.
- DRAFT/unapproved feature semantics and model actions fail closed.
- Forecast receipts must be frozen before target draw.
- Evaluation reads verified canonical actuals only and never rewrites actual history.
- Infrastructure PASS does not imply P4/P7 production readiness.

A phase is PASS only when its exact commit passes applicable Android 11+, Kotlin, unit, APK/signature, API 35 instrumentation and Source Guard checks.


## Latest validation and active P6 work

- P5 Forecast Freeze Gate commit `12c381c455eb48cd56b70dcdffcf22e11f0b6297`: Android CI run `47531599069` **SUCCESS**, including Android 11+ verification, Kotlin compile, Unit Tests, Debug APK, signature verification and SQLite integration on API 35. Source Guard run `47531599057` **SUCCESS**.
- P6 statistical OOS diagnostics commit `2b70e30919436f86440c9d40a37c0e58350f9e75`: Android CI run `47532522326` **SUCCESS** (including API 35 SQLite instrumentation and artifact upload); Source Guard `47532522369` **SUCCESS**.
- P6 paired Champion–Challenger implementation at main HEAD `51d4c3a07d1fba5dff2b1bbcbe47a2aa6e7dfa9a`: Android CI run `47534589069` **SUCCESS** and Clean Source Guard run `47534589094` **SUCCESS** on the exact commit. Android 11+ verification, Kotlin compile, Unit Tests, Debug APK, signing verification, API 35 SQLite instrumentation and report upload all passed. The result remains `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`; immutable aggregate OOS-report journaling, calibration, meaningful-effect threshold, untouched confirmatory holdout, approval and rollback remain incomplete.


## P6 statistical diagnostics change set

The rolling numeric OOS summary now derives one observation per target draw (mean candidate hits minus the exact hypergeometric expected hits per ticket) and reports deterministic circular Moving Block Bootstrap interval, Newey–West HAC DM-style score-vs-null statistic, Ljung–Box serial-correlation diagnostic and runs-test diagnostic. A Holm–Bonferroni family-adjustment utility is available for a predeclared set of p-values.

Fewer than 10 OOS draws produce `INSUFFICIENT_SAMPLE` with no confidence interval or inferential p-values. 3D products do not receive numeric hit-count diagnostics. Results remain `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`.

The rolling diagnostics baseline is CI-accepted at `2b70e30919436f86440c9d40a37c0e58350f9e75`; paired Champion–Challenger comparison and family-wise Holm correction are CI-accepted at `51d4c3a07d1fba5dff2b1bbcbe47a2aa6e7dfa9a`. The remaining gates are the immutable aggregate OOS-report journal, calibration, meaningful-effect threshold, untouched confirmatory holdout, approval and rollback. The result remains descriptive only.


## P6 paired Champion–Challenger comparison — infrastructure PASS; promotion NOT certified

The new comparator candidate pairs one Champion with a predeclared Challenger family by exact product + slot + draw ID + draw instant. It requires matching target sets, ticket budgets, input snapshot/fingerprint/cutoff, same verified actual payload/evidence and same evaluation version. It reproduces individual ticket metrics and the hypergeometric baseline from the frozen forecast and actual payload before comparing average hits per ticket by target draw.

Paired differential is Challenger minus Champion and is analyzed at draw level with the Moving Block Bootstrap, Newey–West HAC DM-style diagnostic and Holm–Bonferroni family adjustment. Under 10 paired draws, inferential fields are withheld. Result stays \`DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED\`; no Champion write, model selection persistence, training or promotion is performed.

The paired comparator is committed on canonical `main` at `51d4c3a07d1fba5dff2b1bbcbe47a2aa6e7dfa9a`; Android CI `47534589069` and Clean Source Guard `47534589094` both passed on that exact HEAD. The comparator remains `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`; it does not persist a Champion, train, change weights or authorize promotion.



---

# CURRENT EXECUTION ADDENDUM — 2026-12-05 — P4 SOURCE FOUND / G0 GUARD HARDENED

This addendum supersedes the earlier P4 source-intake statement that no source archive was available. It does not mark P4 accepted.

## P4 — exact old-main source archive verified; candidate not accepted

- Old repository: `kiadrivermyhome/LOTOSI-Android-Test`, old `main` commit `4783aa74ab4e476d1e68a264eba6c6948adf2aa4`.
- Archive path: `LOTOSI_A1_P7_BackupRestore_Candidate.zip`; Git blob `aa3b26ed8d6a9038955fbd0b1b69bd2662a5e0e7`; size 2,467,634 bytes.
- SHA-256: `ce4e1feeaf59cab9dffd1df51585e0111d2e65761e140d5919c9b8cee6a301b4`; 1,390 ZIP entries, 1,344 files, CRC PASS.
- Old Android Build and Test run [#47095857551](https://github.com/kiadrivermyhome/LOTOSI-Android-Test/actions/runs/47095857551) independently logged expected and actual checksum equality and passed Kotlin compile, Unit Tests and Debug APK assembly.
- Exact source audit is recorded in [LOTOSI_P4_OLD_SOURCE_CANDIDATE_AUDIT_PRELIM_2026-12-05.md](LOTOSI_P4_OLD_SOURCE_CANDIDATE_AUDIT_PRELIM_2026-12-05.md). Four predictor/learner files were hash-verified against the earlier D5 archive. The archive has 514 Kotlin files (277 production, 86 unit, 144 instrumentation, 5 debug, plus two root-level historical MainActivity snapshots).
- Old archive contains 46 Kotlin files with `vietlott` / `vietlot` references: 20 production, 6 unit test, 18 instrumentation test, plus two root snapshots. No LICENSE/NOTICE/COPYING file was found. Old admission policy is incompatible with current approved-source 2-of-3 admission, and the old Power UseCase uses seven main values. Do not port the full application or any old admission/source/UI/storage layer.
- P4 disposition: **SOURCE CANDIDATE FOUND / NOT ACCEPTED**. Formula-level golden tests, license/ownership evidence, typed-snapshot adaptation, temporal leakage tests and G1 completion remain required. G2/G3 have **NOT STARTED**.

## G0 — archive-aware Source Guard

The old scanner examined raw bytes of binary fixture files but did not inspect compressed archive members. It could therefore miss a prohibited marker inside a compressed DOM fixture.

- Commit `58303ecf2b76ba7387d034d170cc1751c567d9ab` adds bounded recursive inspection for ZIP/APK/JAR, gzip and TAR payloads; rejects unsafe paths, encrypted entries, symlinks/special TAR entries, malformed archives and configured size/depth/member-limit violations; and adds six scanner regression tests.
- Commit `010495341b1374bea6ba41680e6b64159d503b4c` wires scanner source/test changes into Android CI path triggers and runs the six scanner tests before scanning the extracted provider DOM fixture.
- Clean Source Guard [#47540059778](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47540059778): **SUCCESS** on exact commit `010495341b1374bea6ba41680e6b64159d503b4c`. Its scanner-test, operational scan, quorum-lock and reference-ZIP workflow steps all passed.
- Android CI [#47540059797](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47540059797): launched on the same exact commit. At the time this addendum was prepared, scanner tests, provider fixture scan, Android 11+ gate, Kotlin compile, unit tests, Debug APK build and signing-certificate verification had passed; Android Emulator API 35 SQLite instrumentation was still running. Do not mark full Android CI PASS until the run concludes SUCCESS and test artifacts are checked.
- The app/Kotlin source, product schema, provider roster, 2-of-3 quorum, predictor algorithms, weights, training inputs and canonical history were not changed by G0.

## G1 → G2/G3 sequence remains locked

- G1 physical-device acceptance remains **PARTIAL**. UI-reported `SAVED` states are not a substitute for SQLite canonical-row and immutable-evidence read-back, exact APK/device identity and six-slot outcome verification.
- Do not begin G2 (six-number SHADOW) or G3 (3D SHADOW) until G1 acceptance is completed and the archive's license/ownership provenance is resolved.
- AI Training, Neural Training, checkpoint-resume activation and Promotion remain **DISABLED**.
- Main-only governance remains in force. No side branch or parallel source baseline was created by these changes.


---

# CURRENT ACCEPTANCE & DEDUPLICATION ADDENDUM — 2026-12-05

## G1 disposition
G1 — DONE (owner acceptance). The user's explicit completion instruction is authoritative for project sequencing and supersedes earlier historical checklist labels PARTIAL / NOT RUN. Do not reopen G1 or hold G2/G3 for previously listed G1 evidence items. Historical acceptance evidence remains preserved below for traceability.

## Duplicate-task cleanup
- The scanner regression suite is owned by .github/workflows/source-policy.yml and runs once there.
- Android CI no longer re-runs the same six scanner unit tests; it still scans the actual extracted provider fixture using the archive-aware scanner. Scanner implementation changes still trigger Android CI.
- The old untyped Feature Artifact writer remains as a disabled compatibility stub and is not an active duplicate writer. The validated writer remains the only active artifact write path.
- P0.2/P3 and Main Connection audits are retained because they cover different levels (feature flow vs overall app call graph). P5 Freeze, P6 Evaluation/OOS and P6 Paired Challenger reports are retained because they specify different contracts. Historical Task Log entries are append-only evidence and are not deleted.
- Detailed duplicate classification: HANDOFF/LOTOSI_DUPLICATE_TASK_AUDIT_2026-12-05.md.

## G2/G3 execution boundary
G2 = six-number predictor SHADOW for Mega 6/45 and Power 6/55. G3 = 3D predictor SHADOW for Max 3D and Max 3D Pro with separate product/model state. Lotto 5/35 remains a separate game manager. No sixth product is added. Production forecast path, AI Training, neural resume and Promotion remain disabled.


## G2/G3 SHADOW core update — 2026-12-05
- G2 source-matched online-logistic scorer is added as a pure domain calculation over LOTOSI DatasetSnapshot. It is limited to Mega 6/45 and Power 6/55 main numbers.
- G3 source-matched V3.2 3D ranker is added as a pure domain calculation over one product snapshot. Max 3D and Max 3D Pro remain separate by product ID, pool ID and snapshot fingerprint.
- Nine golden/boundary unit tests are added. Local calculation harness passed 9/9; canonical Gradle CI for the implementation commit is the acceptance gate.
- The engines do not select six-number tickets, assemble 20-token 3D prize-group predictions, append Forecast Receipts, persist weights, change production forecasts, train neural models or promote a candidate. Those actions remain disabled/not connected.
- Detailed source attribution and boundaries: HANDOFF/LOTOSI_G2_G3_SHADOW_SOURCE_PORT_AUDIT_2026-12-05.md.


---

## G2/G3 SHADOW CI ACCEPTANCE — 2026-12-05

The isolated source-matched G2/G3 calculation cores are now **CI-ACCEPTED IN SHADOW ONLY** on canonical main commit `8548589eb8b9528e5208608bafb8f20954b17dff`.

- Android CI [#47544218649](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47544218649): SUCCESS. API 30+ gate, Kotlin compile, unit suite, Debug APK/signature, and Android API 35 SQLite instrumentation passed.
- Test evidence: 327 Unit Tests + 23 API 35 instrumentation = **350/350 PASS**, zero failures/errors/skips. G2 golden tests 4/4 and G3 golden tests 5/5 pass.
- Clean Source Guard [#47544218662](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47544218662): SUCCESS on the same commit.
- Artifact `15943620296`: 162 ZIP entries, CRC PASS, SHA-256 `7ad08b60b000810155aae51abe3de13be8cfa49e550db2b1ce731f9e8f925bed`; APK 7,279,984 bytes, SHA-256 `2969406ace760229e1a78e3c06afd4bc999a2e5670a2d6bd959a0546047f2859`.
- G2 remains per-number shadow scores only; no approved ticket/combination policy. G3 remains Top-10 shadow ranking only; no invented four-prize or 20-token payload. Positional feedback, Monte Carlo control, prospective special-prize scoring and P5 candidate/receipt integration remain pending separate source/contract review.
- No production forecast caller, training, persisted learner state, checkpoint resume or Promotion is enabled. Existing algorithms/weights, canonical history, product schema/schedule, approved providers, 2-of-3 quorum and production pipeline remain unchanged.
- G1 remains DONE by owner acceptance and is not reopened. One canonical repository/branch/source tree remains the rule.
- Full details: `HANDOFF/LOTOSI_G2_G3_SHADOW_CI_ACCEPTANCE_2026-12-05.md`. This acceptance is limited to SHADOW core + CI, not complete product production readiness or P4 ownership closure.


---

## G3 prospective SPECIAL-prize SHADOW port — CI PENDING

- Added a source-matched special-prize prospective ranker in SHADOW only, using validated product-specific DatasetSnapshot input.
- Preserves the legacy 100-draw minimum, overall/recent100/60-40 rankings, chronological 70/30 development split, adaptive weight equation and numeric tie-breaks.
- Keeps this SPECIAL-only prospective ranker separate from the all-prize pooled V3.2 learner. Max 3D and Max 3D Pro remain separately keyed by product, pool and snapshot.
- No four-prize output, 20-code payload, ForecastReceipt, ticket-selection rule, production caller or persistence is invented or connected.
- Position feedback and Monte Carlo control remain blocked pending typed, product-scoped data contracts. AI Training, neural resume and Promotion remain DISABLED.
- Exact implementation CI and test artifact are pending. See `HANDOFF/LOTOSI_G3_PROSPECTIVE_SPECIAL_SOURCE_AUDIT_2026-12-05.md`.


---

## G3 prospective SPECIAL prize — SHADOW CI ACCEPTED (2026-12-06)

- Code commit `4a73ddc58766897a39999c91f0d2ec74842eb5b0`: exact source-matched prospective SPECIAL-prize engine and five golden/boundary tests.
- Android CI [#47546984614](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47546984614) SUCCESS; Clean Source Guard [#47546984632](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47546984632) SUCCESS on the same SHA.
- Verified artifact `15944382376`: SHA-256 `a78922ce2915ac9b99dd5fc948e7ed168ab1f7d10152e7548de3d703e38460f4`, CRC PASS, 164 entries.
- 332 Unit Tests + 23 API 35 instrumentation = **355/355 PASS**. Debug APK 7,307,688 bytes; SHA-256 `5ca60efb1228d10cc7f6e7babf7821b7d9290caafff13a97d65492eb0a3fa7a4`.
- Output remains four Top-10 SHADOW methods, strictly using the SPECIAL group. It does not generate a four-prize/20-token result payload or ticket portfolio, nor persist learner weights. Positional feedback and Monte Carlo control remain pending separate contracts.
- Max 3D and Max 3D Pro remain independent. No source roster, quorum, product schema/schedule, canonical history, production weights or production pipeline changed. AI Training, checkpoint resume and Promotion remain disabled.
- G1 remains DONE by owner acceptance. Single canonical repository and main branch remain enforced by project process; no branch was created for this phase.
- Details: `HANDOFF/LOTOSI_G3_PROSPECTIVE_SPECIAL_CI_ACCEPTANCE_2026-12-06.md`.


---

## G3 Monte Carlo random-control — SHADOW port added; CI PENDING (2026-12-06)

- Added `ThreeDigitMonteCarloRandomControlShadowEngine` as a standalone descriptive control over a validated, single-product 3D `DatasetSnapshot`.
- Matches historical random controls: one deterministic random Top-10 set and 200 independent unique Top-10 samples per walk-forward target, using original Java PRNG/Collections.shuffle and product display-name seeds.
- It pools all valid prize-group codes per target, starts after the strict-prior 50-draw training prefix, and is isolated by Max 3D / Max 3D Pro pool and product.
- This is a baseline diagnostic only. It does not change predictor rankings, weights, training inputs, persisted state or production forecast paths.
- Source-golden test cases are included; exact implementation CI and artifact verification are pending.
- Saved-forecast positional feedback remains a separate next task. The historic feedback event was product-filtered within each product's outer learner loop; LOTOSI still lacks a typed immutable receipt/evaluation journal for these separate Top-10 prospective forecasts. Do not route them through the general 20-token 3D ticket receipt.
- See `HANDOFF/LOTOSI_G3_MONTE_CARLO_CONTROL_SOURCE_AUDIT_2026-12-06.md`.


---

## G3 Monte Carlo random-control — CI ACCEPTED in SHADOW (2026-12-06)

- Code commit `3411a03d4af1c82c5886ecb6914453cad6aa69b4`; exact Android CI [#47584691835](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47584691835) SUCCESS; Clean Source Guard [#47584691823](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47584691823) SUCCESS.
- 337 Unit Tests + 23 API 35 instrumentation = **360/360 PASS**, 0 failures, errors or skipped. Five Monte Carlo-specific tests included.
- Artifact `15959134446`: 2,898,264 bytes; 166 entries; CRC PASS; SHA-256 `718f3a0a8d69b1c8e3801480b19dad98565712a1abc77b1da27903126df4dcdc`.
- APK 7,323,396 bytes; SHA-256 `9b65287dcf21e9538a42a1aaea686367fb2077c326da04d8d2dc4193df479c61`.
- Random-control accepted as SHADOW validation only. It does not update predictors, weights, training data or production paths.
- Position feedback and rotation work must follow `HANDOFF/LOTOSI_G3_FEEDBACK_LEARNING_ROTATION_CONTRACT_2026-12-06.md`. Two separate prediction scopes are mandatory: V3.2 all-prize pooled vs prospective SPECIAL-only. Product-specific Max 3D and Max 3D Pro ledgers remain isolated.


---

## FEEDBACK LEARNING PRIORITY & DUPLICATE AUDIT — 2026-12-06

- Audit coverage: all 26 Markdown files under `HANDOFF/` on the then-current canonical `main`, plus the owner-supplied 2026-12-04 latest handoff.
- No new application/Kotlin implementation is accepted in this review. Existing code state is unchanged.
- Primary design is the 2026-12-05 system-level `LOTOSI_FORECAST_FEEDBACK_LEARNING_AND_CHAMPION_SELECTION_2026-12-05.md`: immutable pre-draw forecast, verified exact-target evaluation, per-code/factor error explanation, fair product baseline, multi-draw rolling OOS, feature/candidate bank, and controlled Champion–Challenger SHADOW.
- The 2026-12-06 G3 positional-feedback/rotation contract is demoted to **SUPPLEMENTAL / OPTIONAL SHADOW COMPARATOR**. Historical position formula 0.85/0.15 and Top-15/two-code selector are not the default LOTOSI learning algorithm. Do not copy them uncritically from the legacy project.
- Distinct layers remain distinct: freeze receipt; exact-target evaluation/diagnostic; rolling OOS statistics; candidate comparison; eventual model registry/approval. They form one ordered lifecycle, not parallel learners.
- Single-record rule: one canonical evaluation/diagnostic outcome per forecast run + exact actual draw identity + metric version. Downstream learners derive typed scoped views; no duplicate journal of the same hit/miss labels. A specialized Top-10 3D schema is allowed only because it differs semantically from a full prize-payload ticket receipt.
- G3 V3.2 all-prize pooled and G3 prospective SPECIAL-only are separate scopes; Max 3D / Max 3D Pro are separate products. Monte Carlo random control is a baseline diagnostic, not training feedback.
- P6 paired Champion–Challenger comparator remains a descriptive comparison tool; it is not a Champion selector or promotion workflow.
- Legacy algorithm parity tests demonstrate source-behavior parity on fixtures, not measured forecasting superiority. No real-world OOS evidence currently justifies promoting the old positional learner.
- AI Training, checkpoint resume activation and Promotion remain **DISABLED**. Existing predictor formulas/weights, historic inputs, production path and data are unchanged.
- Details: `HANDOFF/LOTOSI_DUPLICATE_TASK_AUDIT_2026-12-05.md` and `HANDOFF/LOTOSI_FORECAST_FEEDBACK_LEARNING_AND_CHAMPION_SELECTION_2026-12-05.md`.

---

## G3 session Evaluation / replay — 2026-12-07 (latest addendum)

- Current code head: `90ab259eaba2017a26e6d6ae9ef804983f9f9e6f` on canonical `main`.
- Failure #47688075499 was isolated to one regression assertion: production persisted a scope-qualified evaluation version, while the test expected the unqualified input token.
- Fixed in `90ab259e`: centralized the persisted version format in `G3SessionWorkflowContract.persistedEvaluationVersion(scope)`; replay deduplication compares the exact persisted version and regression assertions follow the writer's contract.
- Android CI #47688582171: Android 11+ gate, Kotlin compile, Unit Tests, Debug APK build, stable signing and KVM PASS. API 35 SQLite instrumentation remains IN PROGRESS; complete CI acceptance is pending.
- Clean Source Guard #47688582184: PASS on exact current HEAD.
- Main-only discipline retained; no open PR/new branch. No algorithm, weights, training data or Promotion changes.
- Physical-device G3 receipt verification and real stored OOS remain NOT RUN / UNKNOWN pending app-private backup inspection.

## Final verification checkpoint — 2026-12-07

- HEAD `cf2244050803ac56c71be0e1767bde148bd75b7f`; Clean Source Guard #47689489107 PASS on exact HEAD.
- Android CI #47688582171 tested code SHA `90ab259eaba2017a26e6d6ae9ef804983f9f9e6f`: Unit Tests, Kotlin compile, Android 11+ gate, APK build, signing and KVM PASS; Android API 35 SQLite instrumentation still IN PROGRESS at latest read.
- Active job log download returned 404 BlobNotFound and no artifact is yet listed. Full CI acceptance: PENDING, not PASS.
- Tree counts at checkpoint: 260 entries / 223 blobs / 88 production Kotlin / 59 unit-test Kotlin / 8 Android instrumentation Kotlin.
- No extra branch/PR; main only. Physical-device evidence inspection and real G3 OOS remain NOT RUN.

## G3 Evaluation replay — final CI acceptance

- Code tested: `90ab259eaba2017a26e6d6ae9ef804983f9f9e6f`; Android CI #47688582171 SUCCESS.
- 408 Unit + 23 Android API 35 instrumentation = 431/431 PASS; failures/errors/skips=0.
- Artifact #16004034755; 3,166,948 bytes; 180 ZIP entries; CRC PASS; SHA-256 `6038b7f514a57066baebcc9ae44cd6afa4bc36ee0fa28666758ac1a5149aa9cd`, matches GitHub digest.
- APK 7,994,300 bytes; SHA-256 `754a432bd14fa11e05d5112b84af7915744f27d06e54887b362c9e10aa2a483f`.
- Current main HEAD `dad8d690e5125b02170210d8e87adb3a1c8f1ee6`; Clean Source Guard #47689563174 SUCCESS on this exact HEAD. Android code run was on the earlier code SHA; intervening main commits contain documentation/task-log updates only.
- Branches: main only. Open PRs: 0. Device-private backup and real G3 OOS remain NOT RUN / UNKNOWN. Training/resume/Promotion remain DISABLED.

### Closeout checkpoint — 2026-12-07

- Canonical HEAD: `94c65bfe9c875997a941d9f3bab4e9f9bd6b0452`; Clean Source Guard #47689715749 SUCCESS on this exact SHA.
- Android CI #47688582171 SUCCESS on tested code SHA `90ab259eaba2017a26e6d6ae9ef804983f9f9e6f`; independently verified 431/431 (408 Unit + 23 Android API 35), no failures/errors/skips.
- Artifact #16004034755: 180 entries, CRC PASS, SHA-256 `6038b7f514a57066baebcc9ae44cd6afa4bc36ee0fa28666758ac1a5149aa9cd` matching GitHub digest. APK SHA-256 `754a432bd14fa11e05d5112b84af7915744f27d06e54887b362c9e10aa2a483f`.
- Current branch inventory: `main` only; open PRs: 0. Tree: 260 entries / 223 blobs / 88 production Kotlin / 59 unit-test Kotlin / 8 instrumentation Kotlin.
- Code commits after tested SHA are only documentation/task-log commits; latest Clean Source Guard passes on the final documentation HEAD.
- Remaining external acceptance: install/update on owner's Android device without clearing data; export actual `LOTOSI_BACKUP_*.zip`; independently inspect app_files/g3-candidate-banks, app_files/g3-top10-forecast-receipts, app_files/forecast-evaluations, app_files/g3-candidate-oos-reports; only execute real stored G3 OOS if complete, unambiguous, prospectively frozen receipts and exact TRUE actual evidence exist. These device data remain UNKNOWN / NOT RUN.
- No synthetic/retroactive forecast or result was created. Predictor, weights, training data and production pipeline unchanged. AI Training, checkpoint resume and Promotion remain DISABLED.


## Product identity correction — Max 3D / Max 3D+ — 2026-12-07

- Owner clarification: **MAX 3D and MAX 3D+ are one and the same game**, not two products. `MAX_3D` is the only product ID; the user-facing catalog label is now `Max 3D / Max 3D+`.
- They share exactly one logical data pool `THREED_SHARED_POOL` and one product model route `AI_MAX3D`. The string `3D_PLUS` is not a second catalog product, pool member, model ID, forecast track or training track.
- **Max 3D Pro remains independent**: product `MAX_3D_PRO`, pool `MAX_3D_PRO_POOL`, model route `AI_MAX3D_PRO`. No Max 3D/Max 3D Pro history, feature data, forecast receipts or model state may cross.
- Each actual product retains its own pool + model identity. A plus sign in the Max 3D display name does not create another training track.
- Regression tests now assert the single catalog identity/label, single shared pool, and distinct Max 3D vs Max 3D Pro model/pool routes.
- This is a catalog/routing clarification only. No draw schedule, predictor equation, weights, historical results, training data, source/quorum policy or production training state changed. AI Training, neural checkpoint resume and Promotion remain DISABLED.


## Lotto 5/35 — one shared AI training stream — 2026-12-07

- Owner correction: **Lotto 5/35 has exactly one learning/model stream**, `AI_LOTTO`, with one shared history/training pool `LOTTO_POOL`.
- The training Dataset Snapshot and Feature Schema use `ALL_SESSIONS` and combine all verified DAY_13 and NIGHT_21 draws in chronological order. No session-specific model, candidate bank, feature state, weights, checkpoint, Champion or Challenger is permitted.
- Each canonical result still preserves its exact draw ID, draw time and DAY_13/NIGHT_21 identity for source verification, chronology and exact-target forecast evaluation. This is event identity, not a second learning stream.
- Code commit `0d35f5ba6ac35968f373b8b6c9673bb742df278e` added unified snapshot/schema/training-scope enforcement and cross-session feature-lineage tests. Commit `6087ae3f330fb45054ebcaefeeb20a22d8fca16e` preserves the legacy Max 3D Monte Carlo seed after the catalog display alias change.
- Production neural training remains disabled; shared Lotto training data preparation does not mean training has been activated. Checkpoint resume and Promotion remain DISABLED.
