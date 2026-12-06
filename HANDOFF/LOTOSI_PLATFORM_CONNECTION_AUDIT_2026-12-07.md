# LOTOSI — Current Platform Connection Audit

**Date:** 2026-12-07 (Asia/Ho_Chi_Minh)  
**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Canonical branch:** `main` only  
**Audited application-code HEAD:** `617a4193bbd627058a29c3b0fefae6e0bae90da6`  
**Current application code after that HEAD:** unchanged; later commits on `main` update this audit document only.  
**Scope:** current production dependency-injection and source-to-call-path review. This document distinguishes a registered service from a service actually invoked by the app.

## 1. Executive answer

**The platform is partially connected, not end-to-end complete.**

- Source ingestion, 2-of-3 verification, Training Admission, immutable evidence, canonical SQLite history, archive, backup/restore and all-games synchronization have an application call path.
- The **G3 SHADOW lifecycle is connected to the current Dashboard**: declare Candidate Bank → freeze pre-draw forecasts → evaluate only after canonical actuals exist → run stored OOS → read immutable OOS report history.
- The **G2 six-number SHADOW diagnostic is now connected to Home** for Mega 6/45 and Power 6/55: it creates a verified immutable snapshot, calls the existing scorer unchanged and displays the top 20 score ranks with snapshot/fingerprint lineage. It does not create tickets or Forecast/Evaluation receipts.
- P9 is connected as a read-only receipt/checkpoint audit.
- The P3 Snapshot → Feature Builder → Artifact → Reader orchestration remains registered and fail-closed; a new read-only Feature Store inventory audit is now reachable from Archive. No production build is triggered because approved feature definitions/calculators are absent. The generic numeric Forecast/Evaluation/OOS path and P6 paired comparison still lack a complete app-triggered execution path.
- The neural training pipeline is a fail-closed shell. The production executor deliberately returns `completed=false`; there is no production neural model runtime, model-specific checkpoint decoder or true resume implementation.

A Kotlin class, repository, dependency-injection property or passing unit test does not by itself prove that the app calls that service.

## 2. Current repository and verification state

| Item | Verified state |
|---|---|
| Current main HEAD | `b4c6565ba6a52562c6a22ea76292c7daf226492c` (audit update after code commit) |
| Branch inventory | Exactly `main` |
| Branch protection | `main.protected=false`; required checks/ruleset are not enabled |
| Git tree at current main HEAD | 263 entries / 226 blobs |
| Kotlin production files | 89 |
| Kotlin unit-test files | 60 |
| Kotlin instrumentation-test files | 8 |
| GitHub Actions workflows | 5 |
| Clean Source Guard #47715575993 | **SUCCESS** on current main HEAD |
| Android CI #47715415460 | **IN PROGRESS** on code HEAD `119a19d`; Android 11+ gate, Kotlin compile, unit tests, APK build and signing verification **SUCCESS**; API 35 instrumentation running |
| Previous source HEAD #f9b2bad | Android 11+ gate, Kotlin compile, unit tests, Debug APK build and signing-certificate verification completed SUCCESS; API 35 instrumentation was cancelled when a newer commit arrived |

The last CI state must be refreshed before anyone records full Android CI PASS.

## 3. Verified connected paths

### 3.1 Source ingestion and canonical history

`MainActivity` → `DashboardViewModel.UpdateAllGames` → app-scoped `UpdateAllGamesCoordinator` → date-scoped discovery / `ManualRefreshCoordinator` → approved HTTP adapters and parser → exact identity/payload verification → immutable evidence and Training Admission → SQLite canonical history plus reconciliation audit.

The updater is serialized at app scope and reads its product schedule from the canonical catalog. Discovery is not itself a canonical-history writer. The canonical writer remains behind the verification/admission path.

**Status: CONNECTED.** Live provider availability and physical-device acceptance remain separate from CI and source-code wiring.

### 3.2 Archive, backup and restore

Archive refresh reads canonical SQLite history and immutable evidence. Backup/restore is reached through DashboardViewModel and app-scoped coordinators; MainActivity retains Android document-picker and user-notification responsibilities.

**Status: CONNECTED.** Restore is fail-closed and designed for an empty destination store; it is not an in-place migration of an already populated device.

### 3.3 G3 SHADOW forecast lifecycle

The current source has the following real UI and service path:

1. Dashboard action declares a versioned Candidate Bank for Max 3D or Max 3D Pro, a supported SHADOW scope and a schedule-derived local date/session set.
2. The freeze action builds and reads back the exact immutable Dataset Snapshot, checks the declared pre-draw cutoff and evidence chronology, calls the matching existing 3D SHADOW engine, then persists immutable session Forecast receipts.
3. The Evaluation action waits for the exact canonical actual and appends the result to the shared `ForecastEvaluationStore`; it does not create a second feedback journal.
4. Stored OOS reloads and validates the immutable Bank, Forecast and Evaluation journals before producing a descriptive aggregate report.
5. Archive displays the G3 OOS report inventory without rerunning or mutating historical reports.

This path is wired through `MainActivity`, `DashboardUiEvent`, `DashboardViewModel`, `DashboardScreenRenderer` and the G3 use cases registered in `AppContainer`.

**Status: CONNECTED — SHADOW only.** The receipt/OOS action path is implemented; it does not prove that qualifying private on-device receipts exist or that a real device OOS has been run. Reports remain `DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED`.

**Documentation correction:** older D5/G3 audit notes saying G3 Bank declaration, Forecast freeze and Evaluation had no Dashboard callers are superseded by the current source at the audited HEAD. Those older notes remain historical evidence, not the current call graph.

### 3.4 P3 Feature Store readiness audit

Archive → Dashboard `AuditFeatureStore` event → ViewModel → `InspectFeatureStoreInventoryUseCase` → Feature Catalog Store + Feature Artifact Store + exact Snapshot Store + validated Feature Dataset Reader.

The audit:
- enumerates local catalog/artifact files;
- verifies each artifact by decoding its typed FeatureDataset, re-reading it through the validated reader and checking exact snapshot/fingerprint/product/pool/slot/cutoff lineage;
- discovers schemas only from independently validated embedded datasets;
- decodes catalogs only against an exact discovered schema;
- counts fully approved catalog definitions and missing/duplicate calculator identities;
- classifies catalogs without a discoverable matching schema as unresolved, never as Approved.

The AppContainer's production calculator registry is intentionally empty. This is a read-only inventory only; it does not create a schema, catalog, feature vector, artifact, snapshot, Forecast receipt or training state.

**Status: CONNECTED — READ-ONLY INVENTORY.** P3 build remains fail-closed until real feature semantics, lookbacks, units, cutoff/missing-value policies, approval evidence and matching deterministic calculator adapters are independently reviewed and registered.

### 3.5 P9 neural audit

Archive → Dashboard P9 action → ViewModel → `BuildP9NeuralTrainingAuditReportUseCase` → read-only Training Receipt / Checkpoint / Snapshot / Feature lineage validation.

**Status: CONNECTED — READ ONLY.** P9 audits stored state; it does not train, resume, predict or promote.

## 4. Implemented or registered, but not an end-to-end app flow

| Component | Current state | Missing connection or prerequisite |
|---|---|---|
| Six-number online-logistic SHADOW engine | Existing scorer + `RunSixNumberShadowDiagnosticUseCase` wired through AppContainer → ViewModel → Home Dashboard | **Diagnostic caller connected**; no ticket-selection policy, Forecast Receipt or exact-target Evaluation caller |
| Feature Semantic Catalog | Schema-bound codec and durable repository | No approved production feature definitions/formulas |
| Deterministic Feature Builder | Implemented with validation and replay checks | No reviewed production calculator set |
| Snapshot → Feature Artifact → validated reader | Orchestration registered in AppContainer; read-only readiness inventory is wired to Archive | Production build trigger remains disabled until approved catalog/calculators are supplied |
| Generic numeric Forecast Receipt freeze | Store and freeze use case registered | No approved predictor caller or UI/worker trigger |
| Generic exact-target Evaluation / rolling OOS | Use cases registered | No connected numeric forecast authoring/evaluation workflow |
| P6 paired Champion–Challenger | Comparator and report store registered; read-only inventory is shown | No validated request/caller to execute and persist a paired comparison |
| LOTOSI Global Supervisor / three Game Managers | Validated product/pool/model descriptors | Descriptor/control-plane registry is not invoked by the current update/prediction services |
| Lotto 5/35 model track | Product, pool, schedule, ingestion and shared-session data scope exist | No Lotto-specific predictor/runtime connected |

The generic Feature Store path is not implicitly used by G3: the current G3 SHADOW freeze computes from its immutable Dataset Snapshot using its explicit 3D engines. A stored snapshot is not proof that a validated Feature Dataset has been built.

## 5. Neural / Pipeline Services — exact boundary

### Implemented

- `AdmittedNeuralTrainingPipeline` checks command/product identity, immutable run ID, snapshot integrity, expected draw and evidence lineage, stored Training Admission, Feature Artifact/schema/snapshot lineage and target presence.
- Checkpoint and Training Receipt codecs/repositories provide bounded immutable storage, content hashes and read-back validation.
- P9 reads and reconciles those records.

### Not implemented or not activated

- No app caller invokes `AdmittedNeuralTrainingPipeline.run()`.
- P9's misleading `VERIFIED_RESUMABLE_CHECKPOINT` label was renamed to `VERIFIED_CHECKPOINT_LINEAGE` in current HEAD; this reflects integrity/lineage validation only and does not add resume support.
- AppContainer supplies a deliberate executor stub returning `completed=false` and `No production trainer is wired; execution remains disabled.`
- No product-specific neural architecture or inference/training runtime is selected and connected.
- Checkpoint payload is opaque bytes. There is no model-specific payload decoder/restore path or exact-checkpoint resume executor.
- No typed model/architecture hash, optimizer state, scheduler state, RNG state or complete training-resume envelope is present in the current checkpoint contract.
- No Model Registry, champion approval, rollback or production-promotion path is implemented.

**P7 status: STORAGE + ADMISSION FOUNDATION ONLY. Training, resume activation and Promotion remain DISABLED.** Do not replace the stub with a fake trainer or treat a readable opaque payload as resumable weights.

## 6. Highest-priority remaining connections

1. **G2 SHADOW receipt/evaluation lifecycle:** the current Home action runs a verified-snapshot diagnostic for Mega and Power and displays ranked scores. The remaining step is a reviewed candidate/ticket contract plus pre-draw receipt and exact-target evaluation; do not infer a ticket-selection policy from the per-number ranking. Keep Mega and Power identities separate.
2. **P3 Feature Store activation:** read-only inventory is now on Archive. The remaining step is to approve exact formulas/units/lookbacks/cutoff/missing-value rules and matching deterministic calculators; only then register them and invoke snapshot/build/artifact/read-back through the existing coordinator. No feature formula is to be inferred from a field name.
3. **Numeric Forecast/Evaluation/OOS:** connect only a source-approved predictor to the existing immutable Forecast Receipt and shared Evaluation journal. Add rolling OOS and P6 comparison callers only after exact-target evidence and sample gates are met. Do not create duplicate evaluation journals.
4. **Lotto 5/35 model track:** define and approve its model and input contract separately; retain one shared Lotto training stream while preserving each actual draw's exact 13:00/21:00 identity.
5. **Neural runtime and resume:** define and approve the model-specific runtime and typed checkpoint/resume envelope first; then add an executor adapter, exact checkpoint selector and P9 lineage fields. Keep execution disabled until tests and separate approval pass.
6. **Supervisor execution routing:** either connect the single supervisor's product/pool/model route into the actual orchestration boundary, or continue to label it a descriptor-only control-plane registry. Do not imply that descriptor creation means manager services are running.
7. **Governance and acceptance:** enable branch rules on `main` requiring Android CI and Clean Source Guard, prohibiting force-push/deletion; then run the full Android 11+ acceptance on the exact final HEAD and separately verify real-device data/receipt state.

## 7. Non-negotiable boundaries

- One private repository, one canonical source tree, one branch `main`.
- Keep the five products and six draw sessions; Max 3D and Max 3D+ remain one product identity.
- Preserve the approved three-source roster and exact 2-of-3 quorum.
- Do not reintroduce excluded sources or any Vietlott code/data/test/fixture/workflow/UI.
- Do not change existing predictor algorithms, weights, historic inputs or production forecast behavior.
- Do not fabricate live source evidence, canonical results, Forecast receipts, Evaluation receipts or device data.
- Keep AI Training, checkpoint resume activation and Production Promotion disabled until their independent gates are accepted.

## 8. Primary source references

- [AppContainer](../app/src/main/java/com/lotosi/app/AppContainer.kt)
- [MainActivity](../app/src/main/java/com/lotosi/app/MainActivity.kt)
- [DashboardViewModel](../app/src/main/java/com/lotosi/app/presentation/DashboardViewModel.kt)
- [Dashboard events](../app/src/main/java/com/lotosi/app/presentation/DashboardUiEvent.kt)
- [Dashboard renderer](../app/src/main/java/com/lotosi/app/presentation/DashboardScreenRenderer.kt)
- [G3 session workflow](../app/src/main/java/com/lotosi/app/domain/G3SessionWorkflowUseCases.kt)
- [P3 Feature Store inventory](../app/src/main/java/com/lotosi/app/domain/InspectFeatureStoreInventoryUseCase.kt)
- [Admitted neural pipeline](../app/src/main/java/com/lotosi/app/domain/AdmittedNeuralTrainingPipeline.kt)
- [Neural checkpoint contract](../app/src/main/java/com/lotosi/app/domain/NeuralCheckpoint.kt)
- [P7 runtime/checkpoint audit](LOTOSI_P7_NEURAL_RUNTIME_CHECKPOINT_RESUME_AUDIT_2026-12-06.md)
- [D5 storage/read-write audit](LOTOSI_D5_STORAGE_READ_WRITE_MIGRATION_AUDIT_2026-12-06.md)
