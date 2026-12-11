# LOTOSI D4.2 — Runtime Interface and Conformance Plan

**Date:** 2026-12-10 (Asia/Ho_Chi_Minh)  
**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Implementation branch:** `work/d-ai-learning (PR #25 integration branch)`  
**Base D4.1 commit:** `33bb54a868e1a2b2e7c1dd9db289780e4e584f07`  
**Scope:** architecture-neutral runtime boundary and executable conformance-test requirements for the five isolated model streams.

## 1. D4.2 status and non-goals

**D4.2 interface/conformance design: DOCUMENTED.**  
**Kotlin runtime interface implementation: NOT STARTED.**  
**Production trainer: BLOCKED.**  
**Training / Resume / Promotion: DISABLED.**

This document converts the D4.1 source inventory into a reviewable runtime boundary and test plan. It intentionally does not select or infer neural architectures, tensors, labels, objective/loss, optimizer, hyperparameters, scheduler, normalization, random-number policy, hardware backend or performance targets.

No production Kotlin, predictor, feature formula, score, weight, canonical schema, training data, production pipeline, UI or worker is changed by D4.2. D3.1, D3.2 and D3.3 remain out of scope and must remain unchanged.

## 2. Existing application boundary — keep one orchestration path

The current source already provides the single training entry boundary:

- `NeuralTrainingCommand`: run ID, product ID, dataset snapshot ID, model version, feature artifact ID and feature schema ID.
- `NeuralTrainingExecutor.execute(command, featureDataset)`: the existing adapter entry point. It receives the validated feature dataset; model behavior is outside the pipeline.
- `AdmittedNeuralTrainingPipeline`: validates product/draw identity, immutable admission, snapshot integrity and scope, history window, feature artifact/schema, source snapshot/history fingerprint and target inclusion before invoking the executor.
- `NeuralCheckpointStore` and `TrainingReceiptStore`: existing persistence contracts. Keep these as the only checkpoint and receipt stores.

**D4.2 decision:** retain this one orchestration path. Do not add another training use case, parallel executor API, runtime coordinator, journal, checkpoint repository or receipt repository. A future runtime adapter may sit behind the existing `NeuralTrainingExecutor`; it must not bypass or duplicate the admitted pipeline.

The current production AppContainer executor intentionally returns `completed=false` and reports that no production trainer is wired. This disabled behavior remains the required default until all approval and implementation gates pass.

## 3. Architecture-neutral runtime contract

The runtime boundary is defined by responsibilities and invariants, not by an unapproved model design. Concrete Kotlin type names/signatures are deliberately deferred until the five model specifications are approved.

### 3.1 Runtime selection

A runtime request must resolve to exactly one registered model identity:

| Runtime identity | Product | Pool | Input scope |
|---|---|---|---|
| `AI_POWER` | `POWER_6_55` | `POWER_POOL` | `PRODUCT_HISTORY` |
| `AI_MEGA` | `MEGA_6_45` | `MEGA_POOL` | `PRODUCT_HISTORY` |
| `AI_LOTTO` | `LOTTO_5_35` | `LOTTO_POOL` | `ALL_SESSIONS` |
| `AI_MAX3D` | `MAX_3D` | `THREED_SHARED_POOL` | `PRODUCT_HISTORY` |
| `AI_MAX3D_PRO` | `MAX_3D_PRO` | `MAX_3D_PRO_POOL` | `PRODUCT_HISTORY` |

Selection must be exact, deterministic and fail-closed. No default runtime, "closest match", product inference, shared mutable model state or cross-product fallback is permitted. A metadata registry must not be mistaken for a runtime factory or evidence that a runtime is loaded.

### 3.2 Required boundary responsibilities

An approved runtime adapter must eventually satisfy all of the following:

1. **Identity validation:** verify model stream, product, pool, input scope, model/runtime version and approved specification identity before allocating or mutating model state.
2. **Input validation:** consume only the immutable validated dataset passed by the admitted pipeline; verify schema/artifact and source-lineage identity again at the adapter boundary.
3. **Isolation:** resolve model state, mutable training state and serialization namespace only within that exact model stream.
4. **Execution:** perform only the operations explicitly approved in that stream's signed specification. This plan does not prescribe the operation graph or learning algorithm.
5. **Result validation:** return a result tied to the invoking run and exact model identity. A successful result must carry a durable checkpoint candidate that can be verified by the existing pipeline.
6. **Failure behavior:** surface a bounded diagnostic and fail closed for unsupported identity/version, invalid input, missing approval, resource failure, runtime exception or state corruption. Failure must never masquerade as a completed run.
7. **Lifecycle ownership:** release per-run resources and prevent overlapping mutation of the same model state unless a future approved concurrency policy explicitly permits it.

### 3.3 Boundary operations — responsibilities only

The following logical operations are required, but their concrete methods and payload types are not approved by this document:

| Logical operation | Required behavior | Current status |
|---|---|---|
| Resolve | Resolve one exact model stream and approved runtime version | Not implemented; registry is metadata-only |
| Validate | Check identity, approval, input artifact and lineage | Upstream pipeline validates admission/input; runtime-level specification gate pending |
| Execute | Run the approved model-specific training procedure | Disabled in production |
| Export state | Produce a checkpoint candidate for the invoking run | Current candidate is opaque bytes; model-state completeness is unproven |
| Verify state | Validate persisted checkpoint read-back and lineage | Existing pipeline verifies opaque payload digest/read-back; typed state validation not implemented |
| Restore state | Restore only an explicitly selected compatible parent checkpoint | Not implemented; belongs to D5 typed checkpoint/resume |
| Predict/load | Load a model version under an approved prediction contract | Not implemented as a production Neural loader |
| Release | Release run-scoped resources without leaking mutable state | Runtime implementation pending |

No code may expose these operations as enabled until their implementation and tests exist. In particular, D4.2 does not add a public train/predict/restore API.

## 4. Isolation contract

Each model stream owns its own runtime instance boundary, version identity, mutable model state, training state, checkpoint lineage and receipt lineage.

| Source stream | Must reject state from |
|---|---|
| `AI_POWER` | MEGA, LOTTO, MAX 3D, MAX 3D PRO |
| `AI_MEGA` | POWER, LOTTO, MAX 3D, MAX 3D PRO |
| `AI_LOTTO` | POWER, MEGA, MAX 3D, MAX 3D PRO |
| `AI_MAX3D` | POWER, MEGA, LOTTO, MAX 3D PRO |
| `AI_MAX3D_PRO` | POWER, MEGA, LOTTO, MAX 3D |

Further invariants:

- MAX 3D and MAX 3D PRO remain separate despite sharing a three-digit payload structure.
- LOTTO remains one `ALL_SESSIONS` input stream; DAY_13/NIGHT_21 identities and chronological order must remain available to the model-specific approved input adapter.
- LOTTO MAIN/BONUS scoring channels remain distinct. D4.2 does not decide whether a future Neural implementation uses separate modules or independently parameterized heads.
- Three-digit values remain three-character strings. Leading zeroes must never be normalized away.
- Random-control diagnostics remain evaluation-only and are never eligible for runtime training, checkpoint selection or promotion.
- No mutable model object, optimizer state, checkpoint namespace or receipt lineage may be shared between stream identities.

## 5. Conformance test blueprint

Tests must be deterministic where the approved model specification requires determinism. Where exact values, tolerances or resource ceilings depend on an unapproved architecture, the test is specified now but its numeric assertion remains pending approval. Tests must use isolated synthetic fixtures and must not claim that a model was trained on live lottery data.

### 5.1 Selection and identity

| Test | Scenario | Required result |
|---|---|---|
| RT-001 | Resolve each of the five declared model IDs | Exactly one matching product/pool/scope; no ambiguity |
| RT-002 | Unknown model ID | Rejected; no runtime allocated |
| RT-003 | Product/pool mismatch | Rejected before execution |
| RT-004 | Model/runtime version unsupported or unapproved | Rejected; no fallback to another version |
| RT-005 | Random-control method submitted as a training runtime | Rejected as diagnostic-only |

### 5.2 Input and lineage

| Test | Scenario | Required result |
|---|---|---|
| RT-010 | Valid admitted snapshot and matching feature artifact | Existing pipeline may invoke the selected adapter |
| RT-011 | Admission false, missing evidence or product mismatch | Executor invocation count remains zero |
| RT-012 | Snapshot missing, corrupt or wrong product/scope | Executor invocation count remains zero |
| RT-013 | Feature artifact/schema mismatch | Executor invocation count remains zero |
| RT-014 | Snapshot/history fingerprint mismatch | Executor invocation count remains zero |
| RT-015 | Target absent or feature cutoff not strictly before target | Dataset rejected upstream; no training execution |
| RT-016 | Catalog scope is still DRAFT/unapproved | Production Feature build/training remains blocked |
| RT-017 | Duplicate immutable run receipt exists | Second execution is blocked |

### 5.3 Cross-stream state isolation

Run a full 5 × 5 identity matrix. The five exact self-matches may resolve; each of the 20 cross-stream combinations must reject before loading or mutating state. Specifically verify:

- MAX 3D cannot read MAX 3D PRO state, and vice versa.
- LOTTO cannot use MEGA/POWER state despite numeric overlap in feature or token values.
- Matching byte format or matching model version text is insufficient to authorize cross-stream loading.
- A mismatch leaves every non-target stream's checkpoint and receipt inventory byte-for-byte unchanged.

### 5.4 Product-specific semantic preservation

| Test | Product | Required result |
|---|---|---|
| RT-030 | POWER 6/55 | Six MAIN values and required non-duplicate special value remain valid; no inferred Neural target is introduced |
| RT-031 | MEGA 6/45 | Six unique MAIN values; special field is absent |
| RT-032 | LOTTO 5/35 | Both sessions retain identity and chronology in ALL_SESSIONS; MAIN and BONUS remain separate; BONUS may equal a MAIN value as allowed by source validation |
| RT-033 | MAX 3D | Exactly 20 three-character tokens retain leading zeroes and prize-group identity |
| RT-034 | MAX 3D PRO | Same typed token guarantees as MAX 3D, but isolated product/model state |
| RT-035 | MAX 3D scope | SPECIAL_ONLY and ALL_PRIZES are never silently conflated |
| RT-036 | MAX 3D PRO scope | SPECIAL_ONLY and ALL_PRIZES are never silently conflated |

These tests validate input/output boundary semantics only. They do not define label construction, loss functions, tensor layout or prediction calibration.

### 5.5 Execution, persistence and failure

| Test | Scenario | Required result |
|---|---|---|
| RT-040 | Executor throws | No success receipt; no unverified checkpoint |
| RT-041 | Executor returns a different run ID | Result rejected; no checkpoint/receipt |
| RT-042 | Executor reports completed without checkpoint | Success receipt blocked |
| RT-043 | Checkpoint payload empty, too large or digest-invalid | Candidate/checkpoint rejected |
| RT-044 | Checkpoint append rejected | No success receipt |
| RT-045 | Checkpoint read-back differs in bytes or lineage | Receipt blocked |
| RT-046 | Executor reports incomplete | Receipt status cannot be SUCCEEDED |
| RT-047 | Repeated append of identical immutable checkpoint/receipt | Existing idempotent store semantics retained; conflicting content rejected |
| RT-048 | Runtime resource or serialization failure | Fail closed; resources released; no false success |

### 5.6 Restore and reproducibility — deferred gates

The following cannot be certified against the current opaque checkpoint:

- model-state decoder round trip;
- architecture and runtime version compatibility;
- optimizer, scheduler and RNG state completeness;
- exact parent checkpoint and parent receipt lineage;
- cold-start versus resumed-run equivalence under an approved reproducibility policy;
- crash interruption during save/restore and atomic recovery.

These are D5 typed-checkpoint/resume acceptance items. D4.2 must not mark them passed.

## 6. Required test harness structure

Use the existing unit-test and Android instrumentation suites. Do not create another test application or data repository.

The test harness should provide:

- a fake executor that records invocation count and exact command identity;
- a per-stream fake runtime registry with independent state holders;
- deliberately incompatible cross-stream checkpoint fixtures;
- valid and invalid snapshot/feature lineage fixtures;
- controlled executor outcomes: complete-with-candidate, incomplete, throw, wrong run ID, missing candidate and corrupt candidate;
- assertions over checkpoint and receipt stores before and after each attempted operation.

The fake runtime must remain test-only and must never be injected into the production AppContainer. A passing fake-executor test proves orchestration behavior only; it does not prove the production trainer exists or that neural training has occurred.

## 7. Gate ownership and sequence

| Gate | Dependency | D4.2 treatment |
|---|---|---|
| D1 live canonical history/provenance evidence | Actual app DB/export inventory and acceptance | Remains OPEN / ACTIVE |
| D2 feature semantics and catalog approval | Explicit review/approval of seven scopes and eight calculators | Remains OPEN / ACTIVE; DRAFT stays blocked |
| D4.3 runtime adapter implementation | Approved five-stream specifications and agreed concrete interface | Not started |
| D5 typed checkpoint and resume | Typed model/optimizer/scheduler/RNG state and exact parent lineage | Not started |
| D6 post-draw orchestration | Single-flight/queue policy and accepted D4/D5 runtime | Not started |
| D7 rolling OOS | Untouched out-of-sample acceptance | Partial; not a D4.2 pass |
| D8 Champion/Promotion/Rollback | Approved policy and durable model registry | Not implemented |
| D9 full-cycle acceptance | All upstream gates and evidence | Not run |

Order of implementation after review: approve model-specific specifications → implement the common adapter boundary behind the current executor → run RT-001 through RT-048 where applicable → implement D5 typed state/restore → integrate D6 orchestration → verify D7/D8/D9. No downstream gate is implicitly satisfied by this plan.

## 8. D4.2 exit checklist

| Check | Result |
|---|---|
| Existing single executor/pipeline boundary mapped from source | COMPLETE |
| Common responsibilities described without selecting architecture | COMPLETE |
| Five-stream identity and cross-load rejection matrix documented | COMPLETE |
| Product-specific input semantics documented | COMPLETE |
| Conformance cases RT-001 through RT-048 defined | COMPLETE AS PLAN; NOT EXECUTED |
| Test harness requirements mapped to existing test suites | COMPLETE AS PLAN |
| Concrete Kotlin runtime API approved | PENDING |
| Five model-specific architecture/training specifications approved | PENDING |
| Production runtime implementation and runtime tests | NOT STARTED |
| Typed checkpoint/restore and D5 tests | NOT STARTED |

**D4.2 result:** the runtime boundary and conformance requirements are documented. This is not a source-code implementation, CI pass, neural training result or approval to enable Training/Resume/Promotion.

## 9. Source references

Reviewed on `work/d-ai-learning (PR #25 integration branch)`:

- `app/src/main/java/com/lotosi/app/domain/AdmittedNeuralTrainingPipeline.kt`
- `app/src/main/java/com/lotosi/app/domain/NeuralCheckpoint.kt`
- `app/src/main/java/com/lotosi/app/domain/TrainingReceipt.kt`
- `app/src/main/java/com/lotosi/app/AppContainer.kt`
- `app/src/main/java/com/lotosi/app/domain/LOTOSIModelRegistry.kt`
- `app/src/main/java/com/lotosi/app/domain/FeatureDatasetContract.kt`
- `HANDOFF/LOTOSI_D4_MODEL_RUNTIME_SPECIFICATION_2026-12-10.md`


## 10. Family-specific runtime and state contracts — prior-project reuse gate

D4 uses the four-family taxonomy recorded in D4.1 as the audit framework. RT-001…RT-048 remain architecture-neutral; their applicability must be mapped by family and product stream rather than assuming that every family uses a Neural optimizer or an identical checkpoint.

| Family | Runtime state that must be captured | Restore/compatibility checks | Key conformance additions |
|---|---|---|---|
| ARIMA / Statistics | Series definition, differencing/seasonal orders, fitted coefficients/state, residual/diagnostic metadata, forecast horizon and implementation version | Same product/series identity, exact order/seasonal configuration, feature/data cutoff and compatible serialization | Fit/forecast reproducibility, invalid order rejection, residual diagnostics, strict pre-target chronology |
| LSTM / Deep Learning | Architecture/config hash, tensor schema/order/window, weights/buffers, optimizer, scheduler, RNG, epoch/step and normalization state as required | Architecture hash, tensor shape/dtype, feature Catalog/schema, product stream, payload digest and exact parent checkpoint/receipt | Tensor-shape mismatch, checkpoint round-trip, deterministic resume, step monotonicity and cross-stream rejection |
| Random Forest / XGBoost | Feature schema/order, target definition, estimator/booster config, fitted trees, objective, iteration/early-stopping metadata and library version | Exact feature order and preprocessing, target/objective compatibility, model/library serialization version and product identity | Missing/extra/reordered features, model round-trip/prediction parity, incompatible objective rejection |
| Monte Carlo / Simulation | Probability/distribution spec, constraints, PRNG algorithm/version, seed policy, iteration count, scenario config and aggregation method | Same product rules, probability assumptions, generator and seed policy, code/config version | Same-seed reproducibility, distribution/constraint validity, statistical uncertainty and scenario boundary tests |

### 10.1 Optimizer rule corrected

There is no universal optimizer requirement across these four families. Optimizer and optimizer-state requirements apply only where the recovered algorithm uses such trainable state. For example, a simulation run is configured by its probability model and random-number generation rather than by neural weights; tree and statistical estimators must preserve the fitted estimator state and their own fitting parameters. The exact historical implementation governs; do not translate one family's persistence fields to another.

### 10.2 Per-stream reuse matrix

The prior-project audit must fill one row per product stream and family (up to 20 combinations) with: source path/commit, implementation type/version, exact configuration, input schema/window, target/objective, training/fitting evidence, fitted artifact/weights, state format, OOS evidence, and reuse decision. Use only these statuses: VERIFIED_REUSABLE, VERIFIED_NOT_PRESENT, INCOMPATIBLE, or SOURCE_NOT_PROVIDED. Do not mark a family AVAILABLE because its name appears in the taxonomy image.

The common `AdmittedNeuralTrainingPipeline` remains the one admission/orchestration path. Model-family adapters may only be introduced behind the existing executor after their exact contracts are recovered and the applicable upstream gates are accepted. Monte Carlo or pure statistical analysis may be evaluation/baseline components and must not be represented as neural training receipts unless a separately approved training artifact actually exists.

**D4.2 updated disposition:** family-aware contracts RECORDED. No runtime implementation, family selection, trained artifact, restore decoder, or resume behavior is approved or claimed by this documentation update.


## 11. D4.3 family-specific proposal and execution order

The approved taxonomy contains four families: ARIMA/Statistical Time Series, LSTM/Deep Learning, Random Forest/XGBoost, and Monte Carlo/Simulation. These are not interchangeable trainer types. A LOTOSI-specific proposal for five product streams is documented in `HANDOFF/LOTOSI_D4_3_MODEL_FAMILY_PROPOSAL_2026-12-10.md`.

- ARIMA has a fitted statistical state and model-order/diagnostic metadata; it has no Neural optimizer by default.
- LSTM uses sliding-window sequence input, candidate/channel-specific targets, a proposed binary cross-entropy objective for candidate hits, and (only if approved) a full model/optimizer/RNG checkpoint for real resume.
- Random Forest/XGBoost use candidate-level tabular rows, binary labels and fitted estimator serialization; do not use a Neural optimizer contract.
- Monte Carlo is a reproducible simulation baseline with explicit probability assumptions, constraints, PRNG and seed; it is not model training and must not create a Neural Training Receipt.

The D4.3 configs are initial SHADOW proposals, not production defaults. The exact tensor/schema, 3D prize-group target representation and final hyperparameters must be frozen before code implementation. Use the proposed rolling-origin evaluation and statistical validation; retain chi-square under validation, not as a model.

**Execution boundary:** D4.3-A/B may prepare contract mapping and test-only fixtures. Model implementation waits for the relevant D1 live-data evidence and D2 Catalog semantic approval. Runtime and training remain disabled. No model-family choice or proposed hyperparameter is treated as owner-approved merely because it is documented.


## 12. Source-grounded product and 3D payload constraints

D4.3 was cross-checked against the current `work/d-ai-learning` integration source baseline `954b355bf53f993fb6a2d83d282d7f744bfc74a8`.

- POWER: six unique MAIN numbers in 1..55; Jackpot 2 special number is required and cannot repeat MAIN.
- MEGA: six unique MAIN numbers in 1..45; no special channel.
- LOTTO: one ALL_SESSIONS stream, DAY_13/NIGHT_21 retained; five MAIN in 1..35 and one separate BONUS in 1..12, which may repeat MAIN.
- MAX 3D: THREED_SHARED_POOL. MAX 3D PRO: MAX_3D_PRO_POOL. Product/model state must remain isolated.
- 3D payload groups are exactly SPECIAL=2, FIRST=4, SECOND=6, THIRD=8; each value is a three-character string. Current validation does not enforce uniqueness. Training target must preserve prize-group identity and multiplicity.
- Existing 3D SHADOW outputs remain SPECIAL_ONLY_TOP_10 and ALL_PRIZES_POOLED_TOP_10; new model families must not overwrite or silently reinterpret them.
- All model inputs bind to exact product/slot/schema/catalog/snapshot/cutoff; DRAFT Catalog gate and future-leakage validation remain mandatory.

See Section 8 of D4.3 for source blob provenance and proposed [batch,4,1000]/[batch,1000] group-aware target layouts. The latter are proposed model encodings, not current production tensor contracts.


## 13. D4.3-B implementation status

The product-specific target encoders and LSTM sequence tensor adapter are implemented on integration source commit `089d9c9d4ae79b59616d6db9d9c9f30cb3c6decb`. Details and exact test inventory: `HANDOFF/LOTOSI_D4_3B_INPUT_TARGET_CONTRACT_IMPLEMENTATION_2026-12-10.md`.

- Nine new unit tests; Kotlin compile and unit test step SUCCESS on exact source SHA.
- Clean Source Guard SUCCESS.
- Android API 35 SQLite instrumentation and CodeQL analysis were still IN PROGRESS at the time of this update.
- RT plan is not equivalent to a production trainer. No family runtime is activated.
- ARIMA/RF-XGBoost/Monte Carlo execution adapters and D5 typed checkpoint/resume remain unimplemented.


## 14. D4.3-C supervised-example admission before runtime

A supervised example must bind feature sequence and label from the same verified DatasetSnapshot. The new `LotterySupervisedTrainingExampleBuilder` requires exact target identity in both snapshot and FeatureDataset, exact model/product/pool/session/schema/Catalog match, an APPROVED Catalog, standard semantic crosswalk and a complete pre-target sequence. The target payload is read from the snapshot, never supplied independently.

The builder is not a trainer. It produces no weights/checkpoint/receipt and does not change runtime flags. Five new tests cover exact MEGA pairing, LOTTO session/bonus rules, 3D scope, DRAFT Catalog rejection and snapshot mismatch. See D4.3-C handoff. Final aggregate test artifact is pending on source SHA `50f6b48a52d6327158f69509dc73f526cd913f81`.


## 15. D4.3-B historical CI status reconciliation

The in-progress CI references in the D4.3-B addendum were later completed on exact source SHA `089d9c9d4ae79b59616d6db9d9c9f30cb3c6decb`:
- Android CI 48451411729 SUCCESS; 585 unit tests and 28 API 35 instrumentation tests, all passing with no skips/errors.
- CodeQL 48451411719 SUCCESS.
- Clean Source Guard 48451411657 SUCCESS.
- Artifact ID 16356832849; SHA-256 `dbc13b607000879ebc3c1e9f4480b5204a45e2daf1ee732ef5c77c90ba2f8f35`.

These are final D4.3-B results only. They do not certify the later D4.3-C commit `50f6b48a`; its exact-head Android job remains separate.


## Final integrated validation addendum — PR #25 exact source HEAD 831efc8d (2026-12-11)

The following implementation is present in PR #25 and was exercised by the completed exact-head CI run. This validates the data-contract/adapter tests only; it does not approve a production model architecture or enable training.

- Android CI RUN #740: SUCCESS — https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48659700766
- D4.2 runtime plan (documentation only) — current PR #25 regression coverage: **D4.3-B 9/9 and D4.3-C 5/5 PASS** in the exact-head unit-test report.
- Aggregate unit suite: **635 PASS / 0 failures / 0 errors / 0 skipped** (94 XML suite reports).
- Android API 35 instrumentation: **30/30 PASS / 0 failures / 0 errors / 0 skipped**.
- CodeQL RUN #256: SUCCESS; Clean Source Guard RUN #993: SUCCESS.
- PR-only hardened Release validation passed using ephemeral PR signing material. Production signing/publication was skipped; no production Release is claimed.

Seven production Feature Catalogs remain DRAFT. D1 live-device DB evidence and D2 formal Catalog approvals remain OPEN. No production trainer, optimizer execution, model weights, typed checkpoint decoder or Resume path is enabled. Training/Resume/Promotion remain DISABLED.
