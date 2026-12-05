# LOTOSI Data and AI Architecture

**Status:** Architecture baseline approved for staged implementation  
**Canonical branch:** `main`  
**Platform:** Android API 30+  
**Scope:** Data persistence, feature preparation, neural-training boundaries, and model evaluation. This document does not authorize changes to prediction algorithms, model weights, historical training inputs, or live-training behavior.

## 1. Architectural decision

LOTOSI uses one central management layer and four peer functional layers. The four functional layers are peers in the architecture; they are not four management ranks. Data storage and AI execution are two separate technical domains coordinated by the central manager.

1. **Central management:** `LOTOSI_GLOBAL_SUPERVISOR` coordinates ownership, permissions, lifecycle, versions, receipts, and health. It does not edit source evidence or model weights directly.
2. **Data foundation:** captures source evidence, verifies provenance and draw identity, and maintains canonical history.
3. **Feature analysis:** derives product-specific feature artifacts from verified history. It must preserve product/slot identity and the source-history fingerprint.
4. **AI training:** consumes immutable, versioned training inputs and writes model-specific checkpoints and receipts.
5. **Validation:** performs temporal Backtest/OOS, audits lineage and quality, and controls model promotion.

The four peer functions may exchange artifacts through explicit contracts. The supervisor coordinates them but does not replace their domain logic.

## 2. Logical architecture

```mermaid
flowchart TB
  M["Central Management<br/>Global Supervisor<br/>permissions • orchestration • audit"]
  subgraph PEERS["Four peer functional layers"]
    direction LR
    D["Data Foundation<br/>capture • evidence • canonical history"]
    F["Feature Analysis<br/>feature schema • validation • artifacts"]
    T["AI Training<br/>admission • trainer • checkpoint"]
    V["Validation<br/>Backtest • OOS • promotion gate"]
  end
  subgraph DATA["Data-management storage"]
    R["Raw Evidence Store"]
    C["Canonical History Store"]
    FS["Feature Store<br/>schema-bound immutable datasets"]
    DS["Immutable Training Dataset Snapshots"]
  end
  subgraph MODEL["AI-model storage"]
    MR["Model Registry"]
    CK["Model Checkpoints / Weights"]
    TR["Training Receipts"]
    EV["Evaluation / OOS Reports"]
  end
  M -. coordinates .-> D
  M -. coordinates .-> F
  M -. coordinates .-> T
  M -. coordinates .-> V
  D --> R --> C
  C --> F --> FS
  C --> DS
  FS --> T
  DS --> T
  T --> MR
  T --> CK
  T --> TR
  CK --> V
  DS --> V
  V --> EV
  V -. promotion decision .-> M
```

Storage components are not additional AI hierarchy levels. A repository is a persistence boundary, not an AI model.

## 3. Storage ownership and boundaries

| Store | Responsibility | Write policy | Current source implementation |
|---|---|---|---|
| Raw Evidence | Exact provider response, URL, timestamps, parser version, SHA-256 and provenance | Append-only, content-addressed | `FileImmutableEvidenceRepository` |
| Canonical History | One verified record per product/draw/time/slot identity, with evidence references | Transactional; reject conflicting payloads | `SqliteCanonicalDrawHistoryRepository` |
| Logical Product Pools | Product-specific views; A/B/C are cumulative overlap classifications, not duplicated raw history | Derived/read views | `LotteryDataPool` |
| Feature Store | Numeric feature datasets bound to schema, target draw, source draws, snapshot and history fingerprint | Append-only, content-addressed, read-back verified | `FileFeatureArtifactRepository` |
| Training Dataset Snapshot | Frozen, validated training input with exact product/pool/slot, cutoff, lineage and fingerprint | Immutable, content-addressed | `FileDatasetSnapshotRepository` |
| Model Registry | Model identity, product ownership, version, approved state and artifact references | Versioned; promotion controlled | **Not implemented** |
| Checkpoints / Weights | Opaque model state bound to run, product, snapshot and model version | Append-only, content-addressed, read-back verified | `FileNeuralCheckpointRepository` |
| Training Receipts | Run status, product, snapshot, model version and checkpoint lineage | Append-only | `FileTrainingReceiptRepository` |
| Evaluation / OOS | Time-bounded evaluation evidence and promotion decision | Immutable reports | **Not implemented as a complete store** |

### Non-negotiable separation

- Raw Evidence is not a training dataset.
- Canonical History is not a Feature Store.
- Feature artifacts are not model weights.
- Dataset Snapshots are immutable source inputs, not model memory.
- Checkpoints are model state, not historical draw records.
- Training Receipts describe executions; they do not prove training succeeded unless status and checkpoint lineage verify.
- Backtest/OOS results never write back into source history.
- Feature storage and feature calculation are separate. The current Feature Store persists validated feature data but does not calculate lottery features or define prediction logic.

Logical pools remain views over the canonical history. Do not create duplicate raw-history tables or duplicate source evidence for the parent and ABC child pools.

## 4. Feature Schema v1 and input validation

Feature Schema v1 is a product/pool/slot-specific contract. It defines ordered field IDs and a schema version; it does not predefine feature names, formulas, statistical windows, weights or prediction algorithms.

- The initial wire type is finite Float64 only. Every sample must contain exactly one value per ordered schema field. Missing, NaN and infinite values are rejected.
- The schema ID is SHA-256 over the product, pool, slot, schema version and ordered field IDs. Changing field order or version creates a different schema ID.
- A feature sample identifies its target draw, feature cutoff time, exact source draw identities and ordered values.
- Every target and source draw must exist in the same Dataset Snapshot. Cross-product and cross-slot references are rejected.
- Each sample's source draws must be chronological and no later than its feature cutoff. The feature cutoff must be strictly earlier than the target draw. This prevents declared source lineage from reaching the target or a later draw.
- The Feature Dataset is bound to the exact snapshot ID, history fingerprint and cutoff. The outer Feature Artifact additionally uses content-addressed persistence.
- The read gate checks the persisted artifact, snapshot lineage, expected product and expected schema ID before returning data to any future trainer.
- This gate validates declared lineage and structure; it does not prove a feature calculation used only the declared sources. A reviewed feature builder must supply correct source identities and values. Raw evidence is rechecked by the separate Training Admission gate.

No feature calculations are included in this phase. The actual feature definitions must be recovered or approved and parity-tested before they are used for training.

## 5. Data-to-training contract

1. Capture from the three active primary providers configured by `SOURCE_POLICY.md`; record exact provider identity and immutable raw evidence.
2. Reconcile only the same product, draw ID, date/time, slot and normalized result. The locked quorum is at least two matching distinct primary providers out of three.
3. Admit a canonical record only after quorum, schema, provenance, SHA-256, parser-version and chronology checks.
4. Route the verified record to its one logical product pool. Do not duplicate canonical history for A/B/C.
5. Create the immutable Dataset Snapshot with the exact product, slot, cutoff, evidence references and history fingerprint.
6. Build schema-bound feature samples whose declared source-draw lineage precedes each target draw; validate and persist the feature artifact.
7. The admitted pipeline reads through `ReadValidatedFeatureDatasetUseCase`, confirms the expected product/schema, exact snapshot/history lineage and target-draw presence, then passes the validated `FeatureDataset` to the executor only after existing Training Admission succeeds.
8. A new `NeuralTrainingCommand` requires Feature Artifact ID and Feature Schema ID. Persist those IDs in Checkpoint and Receipt; P9 re-reads the artifact and cross-checks both IDs against the checkpoint. Persist checkpoint first, verify read-back and lineage, then persist the Training Receipt. The `Pipeline Run ID` remains traceable to the receipt, dataset snapshot, feature artifact/schema and checkpoint.
9. Validation reads immutable snapshots, receipts and checkpoints. Backtest/OOS must be time-ordered and prevent future-data leakage.
10. Only a separately validated promotion decision can make a model version eligible for production use.

A `TRUE` source quorum is necessary but is not by itself sufficient for training admission.

## 6. Product and model isolation

- Keep each product's canonical identity, schema, draw schedule and slot separate.
- Lotto 5/35 DAY_13 and NIGHT_21 remain distinct draw identities and snapshots.
- Three-digit values remain strings so leading zeroes are preserved.
- Preserve the existing pool ownership and product/model routes in `LOTOSIManagementTopology.kt`.
- Do not share model weights, optimizer state or checkpoints across independent model identities.
- The current catalog contains five implemented products. The 3D+ extension remains pending its verified product/schema/source contract; do not activate a model route or change the current catalog until that contract is approved.
- The active provider list and quorum are owned by `SOURCE_POLICY.md`; architecture changes must not silently change them.

## 7. Current implementation status

### Implemented foundations

- Global supervisor and product/game-manager routing descriptors.
- Immutable, content-addressed Raw Evidence persistence.
- SQLite canonical draw history and reconciliation audit tables.
- Product pool routing and cumulative A/B/C overlap classification.
- Immutable, content-addressed dataset snapshots with product/slot/cutoff/history-fingerprint validation.
- Immutable checkpoint and training-receipt repositories.
- Admission checks and read-only P9 receipt/checkpoint/snapshot audit, including Feature Artifact/Schema lineage for new runs.
- Feature Store persistence with content-addressed, immutable artifacts.
- Fail-closed Feature Dataset admission before executor invocation; validated data is passed through the executor interface.
- Versioned Receipt v4 and Checkpoint v2 persistence for feature lineage, while retaining read compatibility with existing Receipt v1–v3 and Checkpoint v1 records.
- Product-specific ordered Feature Schema v1, Float64 vector validation, per-target source-draw lineage checks, and a fail-closed read gate.

### Incomplete and explicitly not active

- Approved lottery feature calculations and a reviewed feature builder. Schema fields are contracts only; no feature formulas are supplied.
- Model Registry and product-specific model lifecycle.
- Production neural trainer: the current executor is a disabled stub and returns `completed=false`.
- No production neural trainer is connected. The executor interface receives validated Feature Dataset input, but the currently wired production executor remains a disabled stub and returns `completed=false`.
- Verified checkpoint resume end-to-end.
- Complete per-model Backtest/OOS evaluation persistence and promotion gate.
- Live ingestion/parser validation for every active provider, product and slot.

Do not report autonomous prediction, production neural training, checkpoint resume, or model promotion as active until their real implementations and required tests pass.

## 8. Staged implementation sequence

### Phase A — Architecture and boundary baseline
- Completed: architecture decision record, four peer-function contract, two storage-domain contract, and architecture tests.

### Phase B — Feature Store and input contract
- Implemented: immutable, content-addressed Feature Artifact persistence with snapshot and history lineage.
- Implemented: ordered, product-specific Feature Schema v1 with stable schema IDs.
- Implemented: sample target identities, source-draw lists, temporal cutoffs and finite numeric-vector checks.
- Implemented: fail-closed read gate for artifact digest, snapshot, product, slot, schema and declared source lineage.
- Implemented: Training Admission now requires a readable validated feature artifact whose snapshot/history fingerprint matches the admitted snapshot and whose samples include the exact admitted draw target.
- Implemented: executor input receives the validated Feature Dataset; Feature Artifact/Schema IDs flow into new Checkpoints and Training Receipts and are reconciled by P9.
- Implemented: backward-compatible persistence versions (Receipt v4; Checkpoint v2); historical Receipt v1–v3 and Checkpoint v1 records remain readable and are reported as lacking Feature Store lineage rather than falsely verified.
- Pending: approved feature calculations, feature-builder provenance and independent golden/parity validation.
- The actual production trainer remains disabled; no algorithm, weights or training execution was activated.

### Phase C — Model Registry and training isolation
- Define stable model IDs and artifact ownership from the approved product catalog.
- Ensure each model has separate weights, optimizer state, checkpoint namespace and training receipts.
- Add a real trainer only after existing algorithm/runtime sources and golden-parity tests are recovered and reviewed.
- Connect trainer input only through the validated Feature Dataset gate and existing Training Admission.
- Implement resume from a verified checkpoint with run/snapshot/model lineage.

### Phase D — Validation and promotion
- Add immutable Backtest/OOS reports and temporal split validation.
- Add explicit evaluation gates, audit evidence and controlled model promotion.
- Keep evaluation read-only against canonical history and never allow prediction output to change actual results.

### Phase E — Integration and operations
- Integrate the four peer layers through explicit interfaces and the central supervisor.
- Add UI/monitoring only after service contracts and persistence behavior are stable.
- Run Android API 30+ build, unit, instrumentation and Source Guard checks for each code phase.

## 9. Change-control constraints

- One canonical repository, one source tree, one Master Baseline on `main`.
- Do not create a new branch or parallel ZIP for this work.
- Do not restore code from reference ZIPs.
- Do not change production prediction algorithms, AI weights, historical training inputs or existing pipeline behavior in the architecture phase.
- Do not bypass the 2-of-3 quorum, admission checks, immutable persistence, chronology or no-future-leakage controls.
- Report commit SHA, changed-file counts, Kotlin source/test counts and actual workflow run results. A skipped or unrun test is not PASS.
