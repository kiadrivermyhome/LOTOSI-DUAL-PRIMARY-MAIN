# LOTOSI P7 — Neural Runtime, Checkpoint and Resume Readiness Audit

**Date:** 2026-12-06 (Asia/Ho_Chi_Minh)  
**Canonical repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Branch:** `main` only  
**Scope:** source and architecture audit; no trainer, model weights or training data changed.

## 1. Executive status

P7 has an immutable storage contract and an admission-gated pipeline shell. It does **not** have a production neural model runtime or a true checkpoint-resume implementation.

| Area | Source evidence | Status |
|---|---|---|
| Training admission | `EvaluateStoredTrainingAdmissionUseCase` with exact product/draw/source-evidence validation | Implemented gate |
| Dataset snapshot | `DatasetSnapshotCodec`, immutable repository, product/pool/slot/cutoff/fingerprint | Implemented |
| Feature data | `ReadValidatedFeatureDatasetUseCase` checks artifact/schema/snapshot/fingerprint | Implemented fail-closed reader |
| Checkpoint metadata/storage | `NeuralCheckpoint`, codec, `FileNeuralCheckpointRepository`, SHA-256 and read-back | Storage only |
| Training receipt/storage | `TrainingReceipt`, codec, `FileTrainingReceiptRepository` | Storage only |
| Training pipeline | `AdmittedNeuralTrainingPipeline` validates admission/snapshot/feature lineage and persists trainer output | Pipeline shell implemented |
| Production trainer adapter | AppContainer executor returns `completed=false` with `No production trainer is wired; execution remains disabled.` | Disabled stub |
| Neural model architecture/runtime | No model-specific inference/runtime implementation is selected and wired | Not implemented |
| Checkpoint decoder/restore | Checkpoint payload is opaque bytes; no model-specific decoder is present | Not implemented |
| Optimizer/scheduler/RNG state | No typed durable contract visible in the current checkpoint model | Not implemented |
| Resume execution | Executor API accepts command + feature dataset only; it has no previous-checkpoint input | Not implemented |
| Training UI/worker trigger | Dashboard provides a read-only P9 audit action; no Pipeline.run caller | Not triggered |
| Champion/Promotion | No approval/rollback workflow or production registry update | Disabled |

## 2. Current checkpoint contract

`NeuralCheckpointCandidate` currently carries:
- opaque payload bytes, bounded to 64 MiB;
- epoch;
- training step;
- creation timestamp.

The immutable `NeuralCheckpoint` adds:
- run ID;
- product ID;
- dataset snapshot ID;
- history fingerprint;
- model version string;
- payload SHA-256;
- optional Feature Artifact ID and Feature Schema ID;
- content-derived checkpoint ID.

The repository and codec validate byte integrity, content-derived identity and file read-back. The checkpoint does not declare tensor names/shapes/dtypes, model architecture hash, optimizer state, scheduler state, random-number-generator state, gradient scaler state or a model-specific serialization format. Therefore stored bytes cannot be assumed to be reloadable model weights.

## 3. Current training-pipeline execution path

The existing `AdmittedNeuralTrainingPipeline.run()` performs these steps:

1. Verifies command product against the expected admitted draw.
2. Rejects a run ID that already has an immutable Training Receipt.
3. Reads and validates the exact Dataset Snapshot.
4. Rechecks the expected admitted draw payload and immutable evidence references within that snapshot.
5. Recomputes the stored Training Admission decision.
6. Reads the validated Feature Dataset and verifies exact snapshot ID, history fingerprint, product/schema lineage and target presence.
7. Calls `NeuralTrainingExecutor.execute(command, featureDataset)`.
8. If the executor reports success, requires checkpoint bytes, creates a content-addressed checkpoint, appends it and verifies the exact checkpoint bytes by read-back.
9. Appends the immutable Training Receipt.

The production AppContainer does not provide a production trainer. Its executor is a deliberate stub returning `completed=false`; no model training takes place. The ViewModel exposes a P9 read-only audit, not a call to `AdmittedNeuralTrainingPipeline.run()`.

## 4. Missing requirements for genuine checkpoint resume

Resume must not mean merely reading an opaque checkpoint file. A future model adapter needs a reviewed, versioned runtime contract containing at least:

### Model identity
- model architecture ID and immutable architecture/configuration SHA-256;
- model version and tensor serialization version;
- product/pool/scope identity;
- feature schema ID/version and exact Feature Artifact lineage.

### Trainable state
- model parameters/weights and buffers;
- optimizer state for every parameter (for example, momentum/variance tensors);
- optimizer type/version and hyperparameters;
- scheduler state and global learning-rate step;
- mixed-precision loss-scaler state if used;
- random-number-generator state for every source of stochasticity;
- epoch, batch position and global step;
- deterministic preprocessing/normalization state if the architecture requires it.

### Resume lineage
- source checkpoint ID and SHA-256;
- parent run ID and Training Receipt;
- previous Dataset Snapshot ID/fingerprint;
- new Dataset Snapshot ID/fingerprint and exact chronology;
- feature schema/artifact compatibility;
- explicit resume policy and code/runtime version.

A resume must fail closed when architecture, model version, product, feature schema, payload digest, optimizer format or training lineage is incompatible. A version mismatch must not be silently mapped or partially restored.

## 5. Proposed safe architecture — not yet implemented

The approved implementation sequence should be:

1. Approve a semantic Feature Catalog and the actual predictor/model requirements independently for each product track. Do not invent feature formulas or model topology from field names.
2. Define a model-specific `NeuralModelRuntime` interface with explicit `initialize`, `trainStep`, `serializeState`, `restoreState` and `predict` responsibilities. Keep the architecture implementation external to the existing admission/storage layer.
3. Introduce a versioned typed checkpoint envelope. Keep the current opaque checkpoint format readable as legacy storage; never reinterpret legacy bytes as the new envelope.
4. Introduce `NeuralResumeRequest` with explicit source checkpoint ID, previous receipt ID, new snapshot/fingerprint, feature artifact/schema, product, model/architecture version and resume policy.
5. Add a resume selector that loads the exact checkpoint and verifies every lineage field before the runtime decoder is called.
6. Extend the executor with an explicit optional resume state; do not use implicit "latest checkpoint" selection.
7. Persist the resulting checkpoint and a Training Receipt containing the source checkpoint ID and resume lineage; read back and verify both before marking the run successful.
8. Add P9 audit fields that prove cold-start versus resumed execution, consumed checkpoint identity, previous/new snapshot lineage and exact model/runtime version.
9. Keep a separate dry-run/shadow validation stage before any production activation.

## 6. Required tests before P7 acceptance

- Checkpoint bytes are content-addressed, immutable, tamper detected and read-back identical.
- Model architecture/version mismatch rejects resume.
- Product/pool/feature-schema mismatch rejects resume.
- Missing, corrupt, unknown-version or oversized checkpoint rejects resume.
- Missing optimizer/scheduler/RNG state rejects when required by that model.
- Resume loads the exact requested checkpoint, never a guessed "latest" file.
- Resume start epoch/step continues monotonically from the checkpoint and cannot rewind.
- New training snapshot preserves strict chronology and does not include future/unauthorized actual rows.
- Replayed same run ID is idempotently rejected or returns the exact same immutable receipt.
- Checkpoint persistence failure writes no success receipt.
- Receipt persistence failure does not delete or mutate the checkpoint.
- P9 can reconcile run → receipt → checkpoint → source checkpoint → previous run without duplicate training events.
- Cancel/failure paths preserve prior checkpoint and do not create a success receipt.
- Android API 30+ gate, full unit tests, Debug APK/signature, API 35 instrumentation and Clean Source Guard all pass on one exact commit.

## 7. Explicit no-go boundary

Do not:
- invent a neural architecture, tensor shapes, optimizer or feature formula;
- treat an opaque payload as proof that model weights can be resumed;
- turn the AppContainer stub into a fake trainer;
- enable Pipeline execution from the Dashboard before model-specific runtime and feature schema acceptance;
- change existing predictor algorithms, scoring weights, training inputs or production forecast paths;
- auto-adjust weights, select Champion, resume or promote based on one short OOS window.

AI Training, checkpoint resume activation and Promotion remain **DISABLED**. P7 is a storage + admission foundation only until the model/runtime contract, model implementation, resume codec and complete test matrix are accepted.


## 8. Addendum — checkpoint/receipt persistence failure tests (2026-12-07)

PR #4 adds two regression tests in `app/src/test/java/com/lotosi/app/domain/AdmittedNeuralTrainingPipelineTest.kt`. The change is test-only; no production Kotlin source, trainer, model, weights, feature definitions, or training inputs changed.

- `checkpointPersistenceFailureNeverWritesSuccessReceipt`: injects a checkpoint store that returns `REJECTED` on append. The pipeline returns `ReceiptRejected`; it attempts one checkpoint append and writes no receipt.
- `receiptPersistenceFailurePreservesVerifiedCheckpointWithoutSuccessReceipt`: injects a receipt store that returns `REJECTED`. The pipeline returns `ReceiptRejected`; the checkpoint remains readable with the exact run ID, snapshot ID, history fingerprint and payload bytes, while no receipt is reported.

The test helper accepts the existing `TrainingReceiptStore` and `NeuralCheckpointStore` interfaces so storage failure can be injected without changing production behavior.

**Exact PR validation on head `e53d2e3a5bce959c983bb0c9ad922f2895a78d5f`:**
- Android CI [#47776906627](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47776906627): **SUCCESS** — Kotlin compile, full unit tests, Debug APK, signing verification and Android API 35 SQLite instrumentation.
- Clean Source Guard [#47776906498](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47776906498): **SUCCESS**.
- CodeQL [#47776906532](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47776906532): **SUCCESS**.

PR #4 was squash-merged on 2026-12-07 at 08:12:03Z as `0de0e160e5d5ca9a6b473d785a7ec21d694dd872`.

This closes only the two persistence-failure test gaps. It does **not** establish a production neural runtime, typed checkpoint decoding, optimizer/scheduler/RNG restoration, a resume path, or successful AI training. The production AppContainer trainer remains a disabled stub. AI Training, checkpoint resume activation and Promotion remain **DISABLED**.


## 9. Addendum — exact-main post-merge CI and artifact verification (2026-12-07)

The PR #4 merge commit `0de0e160e5d5ca9a6b473d785a7ec21d694dd872` was verified on exact `main`:
- Android CI [#47778181360](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47778181360): **SUCCESS**.
- Clean Source Guard [#47778181183](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47778181183): **SUCCESS**.
- CodeQL [#47778181247](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47778181247): **SUCCESS**.

The downloaded Android CI artifact was independently inspected:
- Artifact ID `16042161343`, ZIP size **3,341,537 bytes**, **206** entries, ZIP CRC **PASS**.
- ZIP SHA-256: `0560758d3646bd2e33b71487f1d13f4b16ef162c1c1c056fc6eacbd8564e278b` (matches GitHub artifact digest).
- Unit JUnit reports: **497/497 PASS** across 72 XML suites; failures=0, errors=0, skipped=0.
- Android API 35 instrumentation textproto/test log: **23/23 PASS**; `test_status: PASSED`, `OK (23 tests)`.
- Combined result: **520/520 PASS**, failures/errors/skips = 0.
- Debug APK: **8,415,984 bytes**; SHA-256 `f0c3a2dbaaa572e3e50e2afe01d0f23ce845f093789e2272e9016ca1368a82d0`. Workflow signing-certificate verification passed.

These results validate the storage-failure regression tests as part of the integrated source baseline. They do not alter the P7 no-go boundary in Section 7.
