# LOTOSI D4 — Five-Model Specification Review Template

**Status:** REVIEW TEMPLATE ONLY — NOT APPROVED FOR IMPLEMENTATION  
**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Branch:** `work/d-ai-learning`  
**Source reviewed:** PR HEAD `5b54771cf96b343af10b67285db6ddccdd6e93dc`  
**Purpose:** prepare the five model-specific specifications required before any production Neural Runtime is implemented.

## 1. Non-negotiable boundary

This document records source-backed contracts and provides blank approval fields. It does not choose or approve a network topology, tensor shape beyond the existing data adapter, objective/loss, optimizer, learning-rate schedule, regularization, hyperparameters, production Feature Catalog, or checkpoint serialization format.

Until the five specifications and upstream D1/D2 evidence gates are accepted:

- production Training, Resume, Candidate Selection and Promotion stay disabled;
- the production `AppContainer` executor remains fail-closed (`completed=false`);
- no predictor, selector, score, formula, weight, draw schedule, source quorum, canonical schema or training data is changed;
- no new worker, journal, repository, model registry or parallel branch is created;
- the existing single branch and PR #25 remain the controlled change surface.

## 2. Source-backed contracts at the reviewed HEAD

### 2.1 Five separate product model streams

The existing `LOTOSIModelRegistry` is a code-defined metadata inventory. Its constructor invariants keep `championEntryId=null`, `candidateSelectionEnabled=false`, `trainingEnabled=false` and `promotionEnabled=false`.

| Model ID | Product | Input scope already registered | Product identity that must remain isolated |
|---|---|---|---|
| `AI_POWER` | POWER 6/55 | `PRODUCT_HISTORY` | Own version, weights, optimizer state, checkpoint and receipt lineage |
| `AI_MEGA` | MEGA 6/45 | `PRODUCT_HISTORY` | Own version, weights, optimizer state, checkpoint and receipt lineage |
| `AI_LOTTO` | LOTTO 5/35 | `ALL_SESSIONS` | One shared input stream; keep DAY_13/NIGHT_21 target identity and MAIN/BONUS channels distinct |
| `AI_MAX3D` | MAX 3D | `PRODUCT_HISTORY` | Own product state and three-digit prize-group semantics |
| `AI_MAX3D_PRO` | MAX 3D PRO | `PRODUCT_HISTORY` | Separate from MAX 3D; own product state and lineage |

### 2.2 Existing supervised target encoding

These encoders describe labels from a validated canonical target. They do not decide model output heads, loss functions or training policy.

| Product | Existing target label contract |
|---|---|
| MEGA 6/45 | Binary MAIN vector: 45 candidates, 6 positives; no SPECIAL/BONUS target |
| POWER 6/55 | Binary MAIN vector: 55 candidates, 6 positives; separate SPECIAL vector: 55 candidates, 1 positive |
| LOTTO 5/35 | Binary MAIN vector: 35 candidates, 5 positives; separate BONUS vector: 12 candidates, 1 positive |
| MAX 3D / MAX 3D PRO | 1,000-token domain (`000–999`); count vectors preserve repeated tokens by prize group. `ALL_PRIZES`: SPECIAL=2, FIRST=4, SECOND=6, THIRD=8; `SPECIAL_ONLY`: SPECIAL=2. |

The three-digit encoder maps a validated three-character token to its numeric index; leading-zero codes remain representable (for example, `000` maps to index 0). No conversion to a variable-width display code is permitted.

### 2.3 Existing sequence input adapter

`LotteryFeatureSequenceTensor` is documented in source as an in-memory LSTM input contract with row-major values ordered as `[timeStep, orderedFeature]`. The builder:

- requires an exact model/product/pool/scope match;
- requires exact schema and semantic Catalog identities;
- takes a caller-requested positive `windowLength` ending at the exact target identity;
- preserves ordered field IDs, per-step target identities and source-draw lineage;
- rejects incomplete windows, cross-product rows, non-finite values and schema/catalog mismatches.

The source explicitly describes this as a data adapter: it does **not** execute an LSTM and does **not** authorize training. A window length is a request input, not an approved production hyperparameter.

### 2.4 Current execution and persistence boundary

- `NeuralTrainingExecutor.execute(command, featureDataset)` accepts a validated feature dataset and returns an opaque execution result/checkpoint candidate.
- The production executor in `AppContainer` deliberately returns `completed=false` with “No production trainer is wired; execution remains disabled.”
- `NeuralCheckpoint` stores opaque bytes, SHA-256, run/product/snapshot/history/model version, epoch/step/time and optional feature artifact/schema lineage. It does not type or validate model tensors/weights, buffers, optimizer, scheduler or RNG state.
- `TrainingReceipt` records run/product/snapshot/history/model/status/time and optional checkpoint/feature lineage. It does not yet express a typed parent checkpoint/resume chain.
- The existing pipeline verifies admission, snapshot, evidence, artifact/schema/catalog lineage and checkpoint read-back before receipt persistence. Keep this boundary; do not create a parallel pipeline.

## 3. Required independent specification — one record per stream

Complete all fields from approved product requirements and authoritative model design. Write `NOT SPECIFIED` rather than inferring a value. Each stream requires its own approval record; one stream's weights, optimizer state, checkpoint or receipt must never be loaded into another stream.

### 3.1 AI_POWER — POWER 6/55

**Existing contract:** `PRODUCT_HISTORY`; labels are MAIN 6-of-55 and SPECIAL 1-of-55 as separate channels.

| Required decision | Approved specification / evidence |
|---|---|
| Model purpose and forecast output semantics | NOT SPECIFIED |
| Architecture family, topology and immutable architecture version/hash | NOT SPECIFIED |
| Exact input Feature Schema ID, Catalog ID/version and approved definition set | NOT SPECIFIED |
| Sequence window length and sampling policy | NOT SPECIFIED |
| Output head(s), channel mapping and decoding contract | NOT SPECIFIED |
| Objective/loss per channel and aggregation rule | NOT SPECIFIED |
| Optimizer, state, learning-rate schedule and update rule | NOT SPECIFIED |
| Regularization, clipping and numerical precision | NOT SPECIFIED |
| Train/validation split, untouched holdout and predeclared metrics/gates | NOT SPECIFIED |
| Seed/RNG and deterministic replay requirements | NOT SPECIFIED |
| Typed serialization/restore fields and compatibility version | NOT SPECIFIED |
| Runtime/device, memory, latency and storage limits | NOT SPECIFIED |
| Independent reviewer, approval reference and UTC timestamp | NOT APPROVED |

### 3.2 AI_MEGA — MEGA 6/45

**Existing contract:** `PRODUCT_HISTORY`; labels are MAIN 6-of-45 only; no special channel.

| Required decision | Approved specification / evidence |
|---|---|
| Model purpose and forecast output semantics | NOT SPECIFIED |
| Architecture family, topology and immutable architecture version/hash | NOT SPECIFIED |
| Exact input Feature Schema ID, Catalog ID/version and approved definition set | NOT SPECIFIED |
| Sequence window length and sampling policy | NOT SPECIFIED |
| Output head and decoding contract | NOT SPECIFIED |
| Objective/loss and aggregation rule | NOT SPECIFIED |
| Optimizer, state, learning-rate schedule and update rule | NOT SPECIFIED |
| Regularization, clipping and numerical precision | NOT SPECIFIED |
| Train/validation split, untouched holdout and predeclared metrics/gates | NOT SPECIFIED |
| Seed/RNG and deterministic replay requirements | NOT SPECIFIED |
| Typed serialization/restore fields and compatibility version | NOT SPECIFIED |
| Runtime/device, memory, latency and storage limits | NOT SPECIFIED |
| Independent reviewer, approval reference and UTC timestamp | NOT APPROVED |

### 3.3 AI_LOTTO — LOTTO 5/35

**Existing contract:** one `ALL_SESSIONS` model input stream combining DAY_13 and NIGHT_21 history. Every target keeps its exact session identity. Labels are MAIN 5-of-35 and BONUS 1-of-12, scored/encoded separately.

| Required decision | Approved specification / evidence |
|---|---|
| Model purpose and forecast output semantics | NOT SPECIFIED |
| Architecture family, topology and immutable architecture version/hash | NOT SPECIFIED |
| Exact `ALL_SESSIONS` Feature Schema ID, Catalog ID/version and approved definitions | NOT SPECIFIED |
| Sequence window length and session-order/sampling policy | NOT SPECIFIED |
| MAIN and BONUS output-head separation and decoding contract | NOT SPECIFIED |
| Objective/loss per channel and aggregation rule | NOT SPECIFIED |
| Optimizer, state, learning-rate schedule and update rule | NOT SPECIFIED |
| Regularization, clipping and numerical precision | NOT SPECIFIED |
| Train/validation split, untouched holdout and predeclared metrics/gates | NOT SPECIFIED |
| Seed/RNG and deterministic replay requirements | NOT SPECIFIED |
| Typed serialization/restore fields and compatibility version | NOT SPECIFIED |
| Runtime/device, memory, latency and storage limits | NOT SPECIFIED |
| Independent reviewer, approval reference and UTC timestamp | NOT APPROVED |

### 3.4 AI_MAX3D — MAX 3D

**Existing contract:** `PRODUCT_HISTORY`; target scope must match the approved Catalog scope. Three-digit labels preserve prize-group counts and the 000–999 domain.

| Required decision | Approved specification / evidence |
|---|---|
| Supported target scope(s): ALL_PRIZES and/or SPECIAL_ONLY | NOT APPROVED |
| Model purpose and forecast output semantics | NOT SPECIFIED |
| Architecture family, topology and immutable architecture version/hash | NOT SPECIFIED |
| Exact input Feature Schema ID, Catalog ID/version and approved definitions | NOT SPECIFIED |
| Sequence window length and sampling policy | NOT SPECIFIED |
| Output representation preserving 000–999 and prize-group counts | NOT SPECIFIED |
| Objective/loss by prize group and aggregation rule | NOT SPECIFIED |
| Optimizer, state, learning-rate schedule and update rule | NOT SPECIFIED |
| Regularization, clipping and numerical precision | NOT SPECIFIED |
| Train/validation split, untouched holdout and predeclared metrics/gates | NOT SPECIFIED |
| Seed/RNG and deterministic replay requirements | NOT SPECIFIED |
| Typed serialization/restore fields and compatibility version | NOT SPECIFIED |
| Runtime/device, memory, latency and storage limits | NOT SPECIFIED |
| Independent reviewer, approval reference and UTC timestamp | NOT APPROVED |

### 3.5 AI_MAX3D_PRO — MAX 3D PRO

**Existing contract:** separate `PRODUCT_HISTORY` stream, isolated from `AI_MAX3D`; target scope must match its own approved Catalog scope. Three-digit labels preserve the 000–999 domain and prize-group counts.

| Required decision | Approved specification / evidence |
|---|---|
| Supported target scope(s): ALL_PRIZES and/or SPECIAL_ONLY | NOT APPROVED |
| Model purpose and forecast output semantics | NOT SPECIFIED |
| Architecture family, topology and immutable architecture version/hash | NOT SPECIFIED |
| Exact input Feature Schema ID, Catalog ID/version and approved definitions | NOT SPECIFIED |
| Sequence window length and sampling policy | NOT SPECIFIED |
| Output representation preserving 000–999 and prize-group counts | NOT SPECIFIED |
| Objective/loss by prize group and aggregation rule | NOT SPECIFIED |
| Optimizer, state, learning-rate schedule and update rule | NOT SPECIFIED |
| Regularization, clipping and numerical precision | NOT SPECIFIED |
| Train/validation split, untouched holdout and predeclared metrics/gates | NOT SPECIFIED |
| Seed/RNG and deterministic replay requirements | NOT SPECIFIED |
| Typed serialization/restore fields and compatibility version | NOT SPECIFIED |
| Runtime/device, memory, latency and storage limits | NOT SPECIFIED |
| Independent reviewer, approval reference and UTC timestamp | NOT APPROVED |

## 4. Cross-stream conformance acceptance — required after approvals

1. Five distinct model identities, versions and state namespaces; cross-product checkpoint/model loading must fail closed.
2. Exact product/pool/input-scope/feature-schema/Catalog/target identity checks before runtime invocation.
3. LOTTO keeps one `ALL_SESSIONS` input stream while retaining DAY_13/NIGHT_21 identities and separate MAIN/BONUS output channels.
4. MAX 3D and MAX 3D PRO remain separate; three-digit tokens retain leading zeros and prize-group identity.
5. Cold start, deterministic inference, serialization, restore and exact checkpoint read-back pass for each approved model.
6. Typed checkpoint compatibility checks include architecture hash, model/product identity, feature schema/catalog, required weights/buffers, optimizer/scheduler/RNG state and envelope version.
7. Resume names the exact checkpoint and parent Training Receipt; no implicit “latest” lookup.
8. Corruption, missing state, unsupported versions, schema/catalog mismatch, wrong product and cross-load tests fail closed.
9. P9 reconciles run → model/runtime version → snapshot → Feature Artifact → checkpoint → optional parent run/checkpoint/receipt.
10. No activation until D1 live canonical DB evidence, D2 Feature Catalog approval, all five independent specifications and D5 typed checkpoint/resume are accepted.

## 5. Approval record

| Model stream | Spec version/hash | Reviewer/authority | Approval reference | UTC timestamp | State |
|---|---|---|---|---|---|
| AI_POWER | — | — | — | — | NOT APPROVED |
| AI_MEGA | — | — | — | — | NOT APPROVED |
| AI_LOTTO | — | — | — | — | NOT APPROVED |
| AI_MAX3D | — | — | — | — | NOT APPROVED |
| AI_MAX3D_PRO | — | — | — | — | NOT APPROVED |

**Decision:** This document is a review scaffold only. Blank fields are deliberate. It grants no implementation, training, resume or promotion authority.
