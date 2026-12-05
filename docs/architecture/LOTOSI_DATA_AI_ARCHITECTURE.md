# LOTOSI — WHOLE-PROJECT ARCHITECTURE BASELINE

**Architecture status:** ADOPTED — design baseline for staged implementation  
**Approval date:** 05/12/2026 (Asia/Ho_Chi_Minh)  
**Canonical repository:** kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN  
**Canonical branch:** main only  
**Platform:** Android 11+ (API 30+)  
**Architecture baseline commit inspected:** 38753cf71281df4cf29b436a479b18cc230a818c  
**Scope:** application/UI, source ingestion, canonical history, feature engineering, prediction, forecast publication, evaluation, controlled learning, model governance and release operations.

This document is the authoritative architecture design for the complete LOTOSI project. The 8 workflow layers plus L0 Governance are logical responsibility stages. They do not mean creating eight Gradle modules, eight management ranks or replacing the existing one-supervisor/four-peer architecture.

---

## 1. Architectural decision

LOTOSI uses two compatible views of one architecture:

1. **Technical ownership architecture:** one LOTOSI Global Supervisor coordinates exactly four peer functional domains: Data Foundation, Feature Analysis, AI Training and Validation. The existing topology contract and its tests remain valid.
2. **End-to-end workflow architecture:** L0 Governance controls eight logical processing layers, L1 through L8. Those layers define the lifecycle from trusted source data to controlled model improvement.

The four peer domains are ownership boundaries. L1–L8 describe workflow responsibilities. They must not be implemented as duplicate repositories or competing management trees.

### 1.1 Cross-cutting control plane — L0 Governance

L0 is the single governance/control plane. It owns:
- canonical product, pool, draw-slot and model-track registration;
- access permissions, lifecycle, versioning and dependency boundaries;
- source/quorum policy, evidence integrity, chronology and admission gates;
- run identity, audit receipts, health, cancellation, recovery and concurrency policy;
- schema compatibility, model compatibility, promotion approval and rollback authorization;
- enforcement of one canonical source tree and one main branch.

L0 coordinates the system. It does not parse results, calculate features, generate predictions, edit raw evidence or directly modify model weights.

### 1.2 Eight logical workflow layers

| Layer | Responsibility | Inputs → outputs | Current implementation assessment |
|---|---|---|---|
| L1 — Source Ingestion & Verification | Fetch approved primary providers; parse exact product/draw/date/slot; preserve raw evidence; exact 2-of-3 reconciliation; provenance and freshness checks | Provider responses → verified source observations / admission decision | Implemented foundation; future live observations remain subject to exact verification |
| L2 — Canonical Data & Snapshots | Immutable evidence references, canonical SQLite history, product pools, history queries, dataset snapshots and fingerprints | Admitted draw → canonical row, audit, immutable snapshot | Implemented foundation; physical-device and operational acceptance remain separate gates |
| L3 — Semantic Feature Engineering | Versioned feature catalogue and deterministic Feature Builder for frequency, density, statistically defined heavy/light, gap/recency and approved future features | Snapshot + cutoff → versioned Feature Dataset and lineage | PARTIAL: schema, artifact persistence and validators exist; approved semantic formulas/builder are not complete |
| L4 — Prediction Engines | Independent statistical, ML and neural candidate engines; preserve source provenance, deterministic replay and product/slot isolation | Valid feature artifacts → candidate scores / probability outputs | NOT VERIFIED as a connected production predictor layer |
| L5 — Ensemble, Ranking & Selection | Compare candidate outputs; rank numbers/tickets; apply predeclared portfolio and ticket-budget rules; select without replacement where required | Candidate outputs → locked ranked candidate set | NOT IMPLEMENTED as a verified production selection layer |
| L6 — Forecast Freeze & Publication | Create immutable Forecast Receipt before target draw; freeze target identity, cutoff, input snapshot, model/config version, ranking and ticket budget | Selected candidates → Forecast Receipt published before draw | NOT IMPLEMENTED in production |
| L7 — Evaluation & Diagnostic Feedback | Wait for exact verified next result; score every locked candidate; compare fair baseline; analyze hits, false positives, missed actuals, uncertainty and OOS | Forecast Receipt + admitted actual draw → Evaluation Receipt and diagnostic report | NOT IMPLEMENTED as a complete production evaluator |
| L8 — Controlled Learning & Model Lifecycle | SHADOW training, Champion–Challenger, Model Registry, checkpoint compatibility/resume, promotion gates and rollback | Admitted data + validated evaluation → versioned Challenger / qualified Champion decision | PARTIAL infrastructure only; real trainer, registry and end-to-end resume/promotion are absent or disabled |

The logical flow is:

**L0 Governance → L1 → L2 → L3 → L4 → L5 → L6 → L7 → L8 → next forecast cycle**

L8 cannot bypass L1/L2 admission, L3 feature lineage, L6 forecast freeze or L7 evaluation. A draw at time T may only enter an admitted snapshot for a later forecast; it must never rewrite the forecast already frozen for T.

---

## 2. Mapping to the existing four peer domains

This mapping preserves the code-level contract enforced by LOTOSIArchitectureTopology and LOTOSIArchitectureTopologyTest.

| Existing peer domain | Primary workflow responsibilities |
|---|---|
| DATA_FOUNDATION | L1 and L2: source capture, raw evidence, reconciliation, canonical history, snapshots |
| FEATURE_ANALYSIS | L3: feature catalogue, deterministic feature computation, validation and artifacts |
| AI_TRAINING | L4 and L5: candidate model runtimes, candidate scoring, ranking/selection; L8 training and model-state execution when separately enabled |
| VALIDATION | L6 receipt validation/freeze contracts, L7 evaluation/OOS, and L8 quality/promotion decisions |

L6 and L8 cross peer boundaries by design: forecast publication depends on the approved model output and receipt contract; model promotion requires both training lineage and independent validation evidence.

The current code topology remains:
- one LOTOSI_GLOBAL_SUPERVISOR;
- exactly four peer functional roles in LOTOSIArchitectureTopology;
- three game managers: six-number, Lotto 5/35 and 3D;
- five catalog products, with one owner and a distinct product model ID per product;
- separate data-management and AI-model storage domains.

Do not change the existing four-peer topology test merely to make it say “eight layers”. If the workflow-layer registry later becomes executable code, add a separate logical-layer contract and tests without replacing the four-peer ownership contract.

---

## 3. Product and model-track isolation

The application scope is the five approved XỔ SỐ KIỂU MỸ products:

- POWER_6_55 — Tuesday, Thursday and Saturday.
- MAX_3D_PRO — Tuesday, Thursday and Saturday.
- MEGA_6_45 — Wednesday, Friday and Sunday.
- MAX_3D — Monday, Wednesday and Friday.
- LOTTO_5_35 — daily, with DAY_13 and NIGHT_21 as separate draws.

The six independent forecast/evaluation tracks are:
1. Power 6/55.
2. Mega 6/45.
3. Lotto 5/35 DAY_13.
4. Lotto 5/35 NIGHT_21.
5. Max 3D.
6. Max 3D Pro.

A model lifecycle key must preserve product identity and draw slot where applicable. In particular, Lotto DAY_13 and NIGHT_21 must not share forecast receipts, target identities, evaluation history, Champion state or checkpoint state. Max 3D and Max 3D Pro remain distinct products, pools and model identities even though they are grouped by the 3D game manager. Power and Mega must not share model weights or optimizer state.

Additional data rules:
- Main numbers and bonus/special numbers remain separate fields and separate metrics.
- Three-digit outputs are strings of exactly three characters; leading zeroes must survive every layer.
- No product, pool, draw slot, model, forecast target or evaluation metric may be silently substituted for another.

---

## 4. Data, storage and evidence contracts

### 4.1 Active source policy

The active primary-source trio remains:
1. XSKT.com.vn.
2. Minh Chính.
3. Xổ Số Minh Ngọc — xosominhngoc.net.vn.

The minimum primary quorum remains two of three exact matching observations. XoSo.xyz is retired and archived-only. A source response cannot be admitted solely because the page exists or a search result mentions a draw.

A candidate result must match exact product, draw ID, local date, slot and normalized payload. It must pass schema, provenance, raw SHA-256, chronology and reconciliation checks before canonical write. Pending, conflicting, stale, ambiguous or unverifiable observations fail closed.

### 4.2 Storage ownership

| Store | Ownership and policy | Current state |
|---|---|---|
| Raw Evidence | Exact provider payload, URL, retrieval time, parser metadata, SHA-256 and provenance; append-only/content-addressed | Implemented |
| Canonical History | One row per exact product/draw/time/slot identity; transactional; conflicting overwrites rejected | Implemented with SQLite |
| Logical Product Pools | Read/query views over canonical history; no duplicate raw history | Implemented |
| Dataset Snapshots | Immutable product/pool/slot/cutoff snapshot with history fingerprint and source lineage | Implemented |
| Feature Store | Immutable feature artifacts bound to schema, snapshot and fingerprint | Persistence/validation implemented; semantic calculation partial |
| Checkpoints | Append-only content-addressed model-state payload with lineage and read-back | Repository implemented; model-specific restore/resume not verified |
| Training Receipts | Append-only record of run status and snapshot/model/checkpoint lineage | Repository implemented |
| Model Registry | Product/slot model versions, Champion state, approvals and rollback references | NOT IMPLEMENTED |
| Forecast Receipts | Immutable prediction records frozen before target draw | NOT IMPLEMENTED |
| Evaluation/OOS Reports | Immutable scoring, baseline, temporal validation and diagnostic evidence | NOT IMPLEMENTED as a complete production subsystem |

Non-negotiable distinctions:
- Raw Evidence is not canonical history.
- Canonical history is not a Feature Store.
- Feature artifacts are not model weights.
- Dataset Snapshots are immutable inputs, not model memory.
- Checkpoints are model state, not historical draw data.
- Training Receipts do not prove a trainer succeeded unless their status and checkpoint lineage prove it.
- Evaluation never writes or corrects canonical draw history.
- Repositories are storage boundaries, not additional AI layers.

---

## 5. Historical result analytics are separate from forecast scoring

### 5.1 Pairwise historical A/B/C/SPECIAL

This subsystem compares each unordered pair of verified historical results within the same product pool. It is not a prediction category.

- A = exactly 3 common main numbers.
- B = exactly 4 common main numbers.
- C = exactly 5 common main numbers.
- SPECIAL = exactly 6 common main numbers, only for Mega 6/45 and Power 6/55.
- Lotto 5/35 has five main numbers; exact 5/5 is C and no 6/6 category exists.
- Compare main-number sets only; exclude separate bonus/special fields.
- Count each unordered pair once and retain both draw identities.
- Max 3D and Max 3D Pro do not use A/B/C.

The current exact classifier can classify a supplied reference list. A complete canonical pairwise scanner, canonical-reference enforcement and separate SPECIAL query/report/UI remain implementation tasks.

### 5.2 Forecast Evaluation

Forecast Evaluation is separate from A/B/C/SPECIAL. It compares a previously frozen forecast against the actual result of its exact next target draw. It must use the Forecast Receipt and Evaluation Receipt contracts, not A/B/C labels.

The evaluator must score every frozen candidate, not only the best-looking ticket selected after the result. Main, bonus/special and 3D prize-group metrics remain separate.

---

## 6. Forecast and feedback contracts

### 6.1 Immutable forecast freeze

Before the target draw, create and read back an immutable Forecast Receipt containing:
- run identity and forecast timestamp;
- product, slot, target date and target draw identity;
- input cutoff, snapshot ID and history fingerprint;
- feature schema/artifact, predictor/model version and configuration hash;
- ranked candidate sets, candidate counts and predeclared ticket budget;
- scoring/evaluation contract version and receipt hash.

Required chronology: inputCutoffAt <= forecastCreatedAt < targetDrawAt.

After the draw, do not change the forecast, rank, candidate list, cutoff, budget, model version or target. A later forecast is a new receipt.

### 6.2 Exact next-draw scoring

The evaluator may run only after the actual target result has passed the existing source quorum, exact identity, evidence, schema, chronology, admission, canonical write/read-back checks. It must not fetch providers, write canonical history, rewrite a forecast or trigger training.

Baseline comparison must use the correct product-specific probability model and the same target dates, ticket budget and evaluation window. Main-number hypergeometric expectations are:
- Power 6/55: 36/55 = approximately 0.655 matches per six-number set.
- Mega 6/45: 36/45 = 0.8 matches per six-number set.
- Lotto 5/35: 25/35 = approximately 0.714 matches per five-number set.

Bonus/special and 3D require separately defined null/baseline models.

### 6.3 Diagnostic feedback

For every locked candidate preserve:
- matched main numbers and count/rate;
- predicted numbers not drawn (false positives);
- actual numbers omitted by the candidate (missed actuals);
- bonus/special or 3D metrics separately;
- candidate rank, baseline delta and pre-draw feature vector.

Frequency, density, heavy/light and gap/recency are testable feature hypotheses. They are not proven causes of a draw outcome. Diagnose using only features available at forecast cutoff; one draw cannot establish causality.

---

## 7. Neural network and candidate-model policy

The neural network is one candidate engine inside L4, not the architecture for all eight workflow layers. Initial neural experiments should be small and regularized, with two or three hidden layers as a starting hypothesis. The earlier 64/32/16 example is illustrative only; it is not an approved production topology or a verified hyperparameter choice.

Before any candidate is restored or introduced:
- locate the exact source implementation and provenance;
- inspect dependencies, license and source-policy compliance;
- define deterministic fixtures and golden parity outputs;
- verify product/slot scope and no-future-leakage;
- compare against fair random/exact probability baselines;
- do not reconstruct an algorithm from its historical name or report description.

No single result may automatically alter production weights. Train new methods as Challengers in SHADOW after all admission and data gates are complete.

---

## 8. Champion–Challenger and model lifecycle

Maintain one qualified Champion for each independent product/slot track. The record must bind code/model version, feature schema, configuration/weights, random seed, snapshot/fingerprint, training and evaluation receipts, untouched OOS evidence, approval and rollback reference.

Challengers must:
- evaluate on the same target dates and ticket budget as the Champion;
- use rolling-origin/walk-forward validation and untouched OOS;
- compare against product-correct baselines;
- report sample size, confidence/uncertainty, stability and multiple-testing controls;
- remain SHADOW until every predeclared gate passes.

If no Challenger robustly exceeds baseline, retain the existing qualified Champion or report NO QUALIFIED CHAMPION / BASELINE ONLY. Do not force a winner.

Training, checkpoint resume activation and Production Promotion remain DISABLED. This architecture approval is not permission to enable them.

---

## 9. UI and application architecture

### 9.1 Approved visual system

- Deep Navy base, never absolute black.
- Sapphire/Cyan accents and restrained luminous borders.
- White/light high-contrast typography, legible numeric values and consistent status colors.
- One prominent dashboard action: CẬP NHẬT TẤT CẢ TRÒ CHƠI.
- Five product cards and six independently reported draw sessions.
- Real values must come from canonical data, source audit or actual forecast/evaluation receipts. No mock values may be presented as real results.

### 9.2 Screen/workflow map

1. Dashboard and global update progress.
2. Canonical data archive, draw history and source/audit details.
3. Pairwise historical A/B/C/SPECIAL analytics for the eligible six-number products.
4. Separate Max 3D and Max 3D Pro analytics, preserving three-character tokens.
5. Feature/model diagnostics and training audit, only when the underlying artifacts exist.
6. Forecast publication and locked forecast history.
7. Forecast Evaluation, next-draw self-scoring, baseline comparison and evaluation history.
8. Model lifecycle/Champion–Challenger status and reports, with all disabled operations visibly disabled until approved.

UI is a presentation boundary. MainActivity must not own network calls, HTML parsing, database/file writes, prediction calculations, training or backtest implementation. ViewModels expose screen state and dispatch UseCases; UseCases own workflows; repositories own persistence. Keep long-running operations independent of Activity recreation.

Deep Navy is a design baseline, not evidence that the screens have already been implemented.

---

## 10. Implementation roadmap and gates

Delivery is sequential. Do not start the next phase until the current phase's acceptance evidence is reviewed. Existing working foundations are preserved; do not rewrite them merely to match new names.

| Phase | Scope | Main deliverable / exit gate |
|---|---|---|
| P0 — Architecture & source map | Map the current source tree, entry points, dependencies, stores and tests to L0–L8 and the four peer domains | Approved implementation matrix; unresolved ownership, duplicate paths and gaps identified; no code behavior changed |
| P1 — App boundary & UI shell | Incrementally separate MainActivity, ViewModels, UseCases, repositories and app-scoped task orchestration; establish Deep Navy shared UI shell | Behavior parity; no business logic/I/O in Activity; existing backup, restore and update behavior preserved |
| P2 — L1/L2 data acceptance | Keep the three-source 2-of-3 contract; prove six-slot refresh, exact identities, SQLite/evidence read-back and physical-device acceptance | Source/audit evidence and Android 11+ acceptance PASS; no historical overwrite or duplicate |
| P3 — L3 Feature Builder | Approve feature catalogue, formula/version/unit, source lineage, cutoff, missing-value rules and deterministic builder | Golden/parity tests, same-input replay and temporal leakage tests PASS |
| P4 — L4 prediction candidates | Recover and audit exact candidate sources; implement only reviewed candidates in SHADOW | Provenance, dependency, golden parity, deterministic replay and no-leakage PASS |
| P5 — L5/L6 selection and forecast freeze | Add ranking/portfolio selection, ticket budget, immutable Forecast Receipt and pre-draw freeze | Target/cutoff/model identity and receipt read-back tests PASS |
| P6 — L7 scoring and validation | Next-draw evaluator, Evaluation Receipt, exact baseline, rolling backtest/OOS and statistical diagnostics | Same-target/same-budget comparison, uncertainty, multiple-testing and untouched OOS gates PASS |
| P7 — L8 controlled learning | Real trainer in SHADOW, Model Registry, checkpoint compatibility/resume and Champion–Challenger | Reproducible run/resume, model isolation, all gates PASS; separate owner approval required |
| P8 — Product integration & release | Bind screens to real services/receipts; Android build, unit/instrumentation, source-policy and physical acceptance | No placeholder truth; complete release evidence and rollback plan |

UI design and service contracts are prepared early; each screen is connected only when the corresponding service and data contract passes its gate. Do not build fake forecasting or training outputs to make the interface appear complete.

### Immediate next task — P0.1

Perform a source-to-architecture mapping audit on the current main HEAD:
- identify every production entry point and its current layer/domain;
- map each repository, UseCase, coordinator, ViewModel and Activity responsibility;
- record each input/output contract, caller, side effect and test coverage;
- identify missing layers, duplicated write paths and lifecycle/concurrency risks;
- reconcile the existing MainActivity responsibility map and symbol dependency ledger;
- produce a gap matrix and exact, minimal implementation order.

P0.1 is documentation/audit first. Do not refactor source files until the dependency map and acceptance tests are complete. No new branch, no parallel source tree and no ZIP baseline.

---

## 11. Immutable project constraints

- One canonical repository, one source tree, one Master Baseline, one branch: main.
- LOTOSI is XỔ SỐ KIỂU MỸ and is independent of Vietlott. Do not introduce Vietlott into operational code, data, tests, fixtures, workflows, source adapters or AI.
- Keep the five products and six draw sessions exactly as approved.
- Keep XSKT.com.vn, Minh Chính and Xổ Số Minh Ngọc as the three active primary providers and quorum at 2-of-3.
- Android API 30+ only.
- Do not change prediction algorithms, weights, training inputs, canonical schema meaning, historical data, schedules, source policy or production pipeline behavior without explicit approval.
- Keep A/B/C/SPECIAL historical pairwise analysis separate from forecast scoring.
- Preserve exact product/slot identity, raw evidence provenance, append-only artifacts, content hashes, chronology and no-future-leakage.
- AI Training, neural training execution, checkpoint resume activation and Production Promotion remain DISABLED until all gates pass and are separately approved.
- Every code phase must report exact commit SHA, changed-file count, Kotlin production/unit/instrumentation counts and actual CI run results. A skipped or unrun test is not PASS.


---

## 12. P0.1 — VERIFIED SOURCE-TO-ARCHITECTURE MAPPING (2026-12-05)

**Audited canonical HEAD:** `7e9edab2c96bdaaab7f42a1db0e19597006548f5`  
**Audit scope:** current canonical Git tree on `main`, not a reference ZIP.  
**Nature of audit:** static source inspection and test-inventory review. No production code was changed.

### 12.1 Canonical source inventory

At the audited HEAD:
- Git tree: 165 entries / 128 blobs.
- Kotlin: 45 production files, 32 unit-test files, 4 Android instrumentation-test files.
- The tree contains one production Android application and the existing four-peer topology test. No branch or source tree was added for this audit.

The current `app/src/main/java/com/lotosi/app/MainActivity.kt` is **304 lines / 12,443 Git blob bytes**, with seven declared functions: `onCreate`, `createDashboard`, `createUpdateAllSection`, `createArchiveSection`, `showArchiveDetails`, `refreshStatusLabel`, `createProductRow`. It is currently a dashboard/archive presentation host; it creates the ViewModel, renders UI, and forwards update/archive events. The reviewed file does not contain provider HTTP, HTML parsing, SQLite writes, prediction calculations or trainer execution.

### 12.2 Mapping of current canonical production code

| Layer / domain | Canonical source files | Verified current responsibility | Gap / disposition |
|---|---|---|---|
| L0 Governance / composition | `LOTOSIApplication.kt`, `AppContainer.kt`, `LOTOSIArchitectureTopology.kt`, `LOTOSIManagementTopology.kt`, `SOURCE_POLICY.md` | Application composition root, static architecture registry, one global product router, three game-manager descriptors, source/product policy wiring | The topology is a routing/ownership registry, not a complete runtime governance engine. Keep one supervisor + four peer domains. |
| L1 Source ingestion | `ApprovedPrimarySourceHttpClient.kt`, `HttpPrimarySourceAdapter.kt`, `PrimarySourceAdapter.kt`, `PrimarySource.kt`, `PrimarySourceEndpointResolver.kt`, `PrimarySourceHtmlParser.kt`, `HttpAgeHeaderValidator.kt`, `LatestDrawDiscoveryCoordinator.kt`, `ManualRefreshCoordinator.kt`, `DrawVerification.kt`, `SourceReconciliationAudit.kt`, `ImmutableEvidenceRepository.kt` | Approved-provider HTTP capture, parsing, exact product/draw/date/slot validation, raw evidence persistence, source reconciliation, 2-of-3 verification and admission-before-write orchestration | Preserve. Add new tests only for identified gaps; no source roster/quorum change. |
| L2 Canonical data & snapshots | `SqliteCanonicalDrawHistoryRepository.kt`, `CanonicalPoolHistory.kt`, `LotteryDataPool.kt`, `LotteryProduct.kt`, `DatasetSnapshot.kt`, `FileDatasetSnapshotRepository.kt`, `CreateVerifiedPoolRecordUseCase.kt` | Canonical SQLite history, logical product pools, product/slot catalog, verified history reads, immutable snapshots and lineage/fingerprint checks | Foundations exist. Physical-device acceptance remains distinct from static/code verification. |
| L3 Feature engineering | `FeatureDatasetContract.kt`, `FeatureArtifact.kt`, `FileFeatureArtifactRepository.kt`, feature creation/read UseCases | Ordered product/slot schema, finite numeric vectors, snapshot-bound artifacts, content hash, declared source lineage and cutoff validation | PARTIAL. No approved semantic feature catalogue or deterministic builder formulas were found. |
| L4 Prediction engines | No connected production predictor implementation found in the current production Kotlin inventory | No verified statistical/ML/neural forecast engine registered in `AppContainer` | NOT IMPLEMENTED as production forecasting. Old algorithm names in historical audit/archive documents do not establish current source code. |
| L5 Ensemble / ranking / selection | No production candidate-bank, ensemble, portfolio/ranking or ticket-budget selection service found | None verified | NOT IMPLEMENTED. |
| L6 Forecast freeze / publication | No immutable production Forecast Receipt model/repository or publication service found | None verified | NOT IMPLEMENTED. |
| L7 Evaluation / diagnostic feedback | No complete next-draw evaluator, Evaluation Receipt store, baseline comparator or rolling OOS execution path found | No production self-scoring loop verified | NOT IMPLEMENTED. Existing historical A/B/C domain logic is separate from forecast scoring. |
| L8 Controlled learning / model lifecycle | `AdmittedNeuralTrainingPipeline.kt`, `NeuralCheckpoint.kt`, `FileNeuralCheckpointRepository.kt`, `TrainingReceipt.kt`, `FileTrainingReceiptRepository.kt`, `P9NeuralTrainingAuditReport.kt` | Admission/snapshot/feature contract, checkpoint and training receipt persistence, read-only P9 lineage audit | PARTIAL infrastructure only. `AppContainer` wires a stub executor returning `completed=false`; no production trainer, Model Registry or verified model-specific restore/resume/promotion runtime. DISABLED remains mandatory. |

### 12.3 Current presentation and orchestration boundary

Current presentation files:
- `MainActivity.kt`: 304-line dashboard/archive renderer and UI event host.
- `DashboardUiState.kt`: immutable UI state/data classes.
- `DashboardViewModelFactory.kt`: ViewModel construction using concrete application services.
- `DashboardViewModel.kt`: screen state, archive queries and the complete six-session incremental update workflow.

The current ViewModel is the main P1 boundary concern:
- `refreshArchive()` directly calls concrete canonical-history and immutable-evidence repositories for storage statistics, history rows and evidence inventory.
- `updateAllGames()` owns the six-session sequential loop, retry/cooldown accounting, status aggregation and orchestration.
- `planNextSyncDate()` combines date/schedule rules, stored-history inspection, confirmed-not-published checkpoints and retry checks inside the ViewModel.
- The ViewModel directly depends on concrete discovery/manual-refresh coordinators and concrete persistence classes.
- Long-running work is launched in `viewModelScope`; the operation is therefore ViewModel-lifecycle scoped rather than owned by an application-level update orchestrator.

The existing single-button behavior must be preserved: one action processes the five products / six configured sessions sequentially; only incremental gaps/next eligible dates are checked; raw discovery captures are reused by Manual Refresh; canonical writes remain behind the exact 2-of-3 and admission gates.

### 12.4 Test coverage and verified gaps

Existing relevant tests:
- Source HTTP, endpoint resolution, parser and captured DOM fixture tests.
- `LatestDrawDiscoveryCoordinatorTest` for discovery identities, source outcomes and no older-draw substitution.
- `ManualRefreshCoordinatorTest` for evidence integrity, exact quorum, pending/conflict rejection, no-write behavior and reuse of prefetched captures.
- Snapshot, feature schema/artifact, training admission, checkpoint, receipt, pipeline and topology unit tests.
- `DashboardVerificationSummaryTest` for source-result display mapping.
- `DashboardLaunchInstrumentationTest` verifies five products, six independent sessions, one global update button and archive controls. It intentionally does **not** press the button or perform network/write operations.
- SQLite instrumentation verifies canonical history and manual refresh integration.

Gap found: no `DashboardViewModelTest` or focused use-case test was found for the end-to-end six-session update orchestration and `planNextSyncDate()`. Current tests cover important downstream components, but not the complete dashboard orchestration sequence, its retry/checkpoint decision matrix, or cancellation/lifecycle behavior. Do not infer that this entire user flow is covered because lower-level tests pass.

The Deep Navy/Sapphire design direction remains a design specification; the current MainActivity source has not yet been verified as implementing the complete shared visual system or screen map.

### 12.5 Reference-archive audit clarification

The following existing handoff documents describe a legacy `MainActivity.kt` from `LOTOSI_MAIN_UPLOAD_PACKAGE_2026-12-03.zip`, not the current canonical MainActivity on `main`:
- `HANDOFF/MAINACTIVITY_RESPONSIBILITY_MAP_2026-12-04.md`
- `HANDOFF/MAINACTIVITY_STATE_FIELD_AUDIT_2026-12-04.md`
- `HANDOFF/MAINACTIVITY_SYMBOL_DEPENDENCY_LEDGER_2026-12-04.md`

Their 10,646-line / hundreds-of-declarations inventory is archive/reference-only. It must not be used as the current MainActivity size, current call graph or direct move list. Keep those documents as historical reference; use the canonical-main inventory in this section for current work.

### 12.6 P0.1 conclusion and P1 preparation order

**P0.1 static first-pass source mapping: COMPLETE.**  
**Full symbol-level inter-file call graph and write-path parity proof: NOT COMPLETE.**  
**Application refactor: NOT STARTED.**

Before extracting or moving code, add focused characterization tests for:
1. six exact product/slot tasks, unique identities and sequential processing order;
2. empty archive → newest eligible scheduled date only;
3. known gap → oldest unresolved scheduled date first;
4. fully current archive → no provider calls;
5. confirmed NOT_PUBLISHED checkpoint → suppress repeat scans;
6. pending/unavailable/conflict → preserve cooldown and fail-closed outcomes;
7. discovery raw captures → no second provider download in Manual Refresh;
8. exact saved / already-identical / rejected outcomes and archive refresh;
9. coroutine cancellation, ViewModel recreation and process-lifecycle policy.

Then proceed in small reversible P1 steps:
- P1.1 extract an archive-overview read UseCase and repository interfaces while preserving sorting, saved-at display and storage statistics;
- P1.2 extract deterministic sync-date planning behind an explicit clock and unit-test its complete decision matrix;
- P1.3 extract the sequential six-session workflow into an application-scoped coordinator/use case with explicit progress and cancellation/recovery contract;
- P1.4 reduce DashboardViewModel to state observation and event dispatch; keep MainActivity as presentation host;
- P1.5 implement shared Deep Navy/Sapphire UI components and the approved screen map only against real domain data.

Do not change provider policy, schedules, database identity, stored history, source evidence, predictor algorithms, model weights, training inputs or admission behavior during these extractions. Keep the P1 changes gated by output parity and actual Android 11+ CI. Do not activate AI Training, checkpoint resume or Production Promotion.
