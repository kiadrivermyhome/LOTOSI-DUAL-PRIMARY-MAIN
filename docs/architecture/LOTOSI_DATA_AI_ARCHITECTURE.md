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
    F["Feature Analysis<br/>feature generation • versioning"]
    T["AI Training<br/>admission • trainer • checkpoint"]
    V["Validation<br/>Backtest • OOS • promotion gate"]
  end
  subgraph DATA["Data-management storage"]
    R["Raw Evidence Store"]
    C["Canonical History Store"]
    FS["Feature Store<br/>versioned opaque feature artifacts"]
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
  FS --> DS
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
| Feature Store | Opaque, versioned feature payload bound to exact snapshot, product, pool, slot, cutoff and source-history fingerprint | Append-only, content-addressed, read-back verified | `FileFeatureArtifactRepository` / `CreateFeatureArtifactUseCase` |
| Training Dataset Snapshot | Frozen, validated training input with exact product/pool/slot, cutoff, lineage and fingerprint | Immutable, content-addressed | `FileDatasetSnapshotRepository` |
| Model Registry | Model identity, product ownership, version, approved state and artifact references | Versioned; promotion controlled | **Not implemented** |
| Checkpoints / Weights | Opaque model state bound to run, product, snapshot and model version | Append-only, content-addressed, read-back verified | `FileNeuralCheckpointRepository` |
| Training Receipts | Run status, product, snapshot, model version and checkpoint lineage | Append-only | `FileTrainingReceiptRepository` |
| Evaluation / OOS | Time-bounded evaluation evidence and promotion decision | Immutable reports | **Not implemented as a complete store** |

### Non-negotiable separation

- Raw Evidence is not a training dataset.
- Canonical History is not a Feature Store.
- Feature artifacts are not model weights.
- Dataset Snapshots are immutable training inputs, not model memory.
- Checkpoints are model state, not historical draw records.
- Training Receipts describe executions; they do not prove training succeeded unless status and checkpoint lineage verify.
- Backtest/OOS results never write back into source history.
- The current Feature Store stores opaque, versioned artifacts only. Feature calculation semantics are intentionally not invented or changed, and artifacts are not yet connected to the training executor.

Logical pools remain views over the canonical history. Do not create duplicate raw-history tables or duplicate source evidence for the parent and ABC child pools.

## 4. Data-to-training contract

1. Capture from the three active primary providers configured by `SOURCE_POLICY.md`; record exact provider identity and immutable raw evidence.
2. Reconcile only the same product, draw ID, date/time, slot and normalized result. The locked quorum is at least two matching distinct primary providers out of three.
3. Admit a canonical record only after quorum, schema, provenance, SHA-256, parser-version and chronology checks.
4. Route the verified record to its one logical product pool. Do not duplicate canonical history for A/B/C.
5. Derive feature artifacts only from verified canonical history. Each feature artifact must identify the exact product, draw slot, feature-schema version, cutoff, and source-history fingerprint.
6. Freeze a dataset snapshot before training. The snapshot must be immutable, content-addressed and free of future draws relative to its cutoff.
7. Training Admission must re-check snapshot identity and source evidence. The trainer receives only the exact approved snapshot and model identity.
8. Persist checkpoint first, verify read-back and lineage, then persist the Training Receipt. The `Pipeline Run ID` must remain traceable to the receipt, dataset snapshot and checkpoint.
9. Validation reads immutable snapshots, receipts and checkpoints. Backtest/OOS must be time-ordered and prevent future-data leakage.
10. Only a separately validated promotion decision can make a model version eligible for production use.

A `TRUE` source quorum is necessary but is not by itself sufficient for training admission.

## 5. Product and model isolation

- Keep each product's canonical identity, schema, draw schedule and slot separate.
- Lotto 5/35 DAY_13 and NIGHT_21 remain distinct draw identities and snapshots.
- Three-digit values remain strings so leading zeroes are preserved.
- Preserve the existing pool ownership and product/model routes in `LOTOSIManagementTopology.kt`.
- Do not share model weights, optimizer state or checkpoints across independent model identities.
- The current catalog contains five implemented products. The 3D+ extension remains pending its verified product/schema/source contract; do not activate a model route or change the current catalog until that contract is approved.
- The active provider list and quorum are owned by `SOURCE_POLICY.md`; architecture changes must not silently change them.

## 6. Current implementation status

### Implemented foundations

- Global supervisor and product/game-manager routing descriptors.
- Immutable, content-addressed Raw Evidence persistence.
- SQLite canonical draw history and reconciliation audit tables.
- Product pool routing and cumulative A/B/C overlap classification.
- Immutable, content-addressed dataset snapshots with product/slot/cutoff/history-fingerprint validation.
- Immutable checkpoint and training-receipt repositories.
- Admission checks and read-only P9 receipt/checkpoint/snapshot audit.
- Feature Store persistence with content-addressed opaque artifacts, immutable append/read-back, and exact source-snapshot lineage.

### Incomplete and explicitly not active

- Feature calculation engine and approved feature-schema semantics. The storage contract does not generate statistical or predictive features.
- Complete Model Registry and product-specific model lifecycle.
- Production neural trainer: the current executor is a disabled stub and returns `completed=false`.
- Verified checkpoint resume end-to-end.
- Complete per-model Backtest/OOS evaluation persistence and promotion gate.
- Live ingestion/parser validation for every active provider, product and slot.

Do not report autonomous prediction, production neural training, checkpoint resume, or model promotion as active until their real implementations and required tests pass.

## 7. Staged implementation sequence

### Phase A — Architecture and boundary baseline
- Completed: architecture decision record, four peer-function contract, two storage-domain contract, and architecture tests.

### Phase B — Feature Store
- Implemented: immutable, content-addressed feature artifact persistence with schema-version token and product/pool/slot/cutoff/snapshot/history lineage.
- Implemented: fail-closed use case that accepts only an existing valid persisted dataset snapshot.
- Implemented: repository idempotency, defensive payload copies, digest validation, corruption rejection and read-back tests.
- Pending: domain-approved feature calculation definitions and independent golden/parity validation.
- Feature artifacts are not trainer inputs yet. No prediction algorithm or model behavior changed.

### Phase C — Model Registry and training isolation
- Define stable model IDs and artifact ownership from the approved product catalog.
- Ensure each model has separate weights, optimizer state, checkpoint namespace and training receipts.
- Add a real trainer only after existing algorithm/runtime sources and golden-parity tests are recovered and reviewed.
- Implement resume from a verified checkpoint with run/snapshot/model lineage.

### Phase D — Validation and promotion
- Add immutable Backtest/OOS reports and temporal split validation.
- Add explicit evaluation gates, audit evidence and controlled model promotion.
- Keep evaluation read-only against canonical history and never allow prediction output to change actual results.

### Phase E — Integration and operations
- Integrate the four peer layers through explicit interfaces and the central supervisor.
- Add UI/monitoring only after service contracts and persistence behavior are stable.
- Run Android API 30+ build, unit, instrumentation and Source Guard checks for each code phase.

## 8. Change-control constraints

- One canonical repository, one source tree, one Master Baseline on `main`.
- Do not create a new branch or parallel ZIP for this work.
- Do not restore code from reference ZIPs.
- Do not change production prediction algorithms, AI weights, historical training inputs or existing pipeline behavior in the architecture phase.
- Do not bypass the 2-of-3 quorum, admission checks, immutable persistence, chronology or no-future-leakage controls.
- Report commit SHA, changed-file counts, Kotlin source/test counts and actual workflow run results. A skipped or unrun test is not PASS.
