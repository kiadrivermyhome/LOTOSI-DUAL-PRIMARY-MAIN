# LOTOSI D4.1 — Model Runtime Specification Register

**Date:** 2026-12-10 (Asia/Ho_Chi_Minh)  
**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Implementation branch:** `work/d4-neural-runtime`  
**Integration branch:** `work/d-ai-learning`  
**D4 branch baseline:** `d46e0d35257997d70b6399963ed5d9242a0c345a`  
**Purpose:** record the source-backed contracts and unresolved approvals for the five LOTOSI model streams before any production Neural Runtime is implemented.

## 1. Status and decision boundary

**D4.1 source-contract inventory: COMPLETE.**  
**D4.1 model-architecture approval: PENDING.**  
**Production Neural Runtime: BLOCKED.**  
**Training / Resume / Promotion: DISABLED.**

This document is an evidence-based specification register, not an approval of any neural architecture. It records only product, pool, draw-session, result-payload, current SHADOW predictor and feature-schema contracts visible in the source tree. Missing model decisions remain `PENDING_APPROVAL`; no default architecture or hyperparameter is inferred.

No existing SHADOW predictor, scoring equation, weight, feature formula, draw schedule, canonical schema, training data or production forecast path is changed by this D4.1 step.

## 2. Five-stream model identity matrix

| Stream ID | Product ID | Pool ID | Input scope | Configured draw slot(s) | Existing source status |
|---|---|---|---|---|---|
| `AI_POWER` | `POWER_6_55` | `POWER_POOL` | `PRODUCT_HISTORY` | `EVENING` | Existing six-number SHADOW diagnostic |
| `AI_MEGA` | `MEGA_6_45` | `MEGA_POOL` | `PRODUCT_HISTORY` | `EVENING` | Existing six-number SHADOW diagnostic |
| `AI_LOTTO` | `LOTTO_5_35` | `LOTTO_POOL` | `ALL_SESSIONS` | `DAY_13`, `NIGHT_21` | Existing SHADOW forecast/evaluation with separate MAIN/BONUS scores |
| `AI_MAX3D` | `MAX_3D` | `THREED_SHARED_POOL` | `PRODUCT_HISTORY` | `EVENING` | Existing typed G3 SHADOW forecast/evaluation |
| `AI_MAX3D_PRO` | `MAX_3D_PRO` | `MAX_3D_PRO_POOL` | `PRODUCT_HISTORY` | `EVENING` | Existing typed G3 SHADOW forecast/evaluation |

Identity rules:
- The five model IDs and product/pool routes must remain unique.
- MAX 3D and MAX 3D PRO are separate model streams and separate pools; neither may load the other's model state.
- LOTTO 5/35 is one `ALL_SESSIONS` model input stream. Its individual DAY_13/NIGHT_21 draw identities must remain present in chronological input data.
- One common orchestration interface may be shared, but model weights, trainable state, optimizer state, checkpoint payloads, model versions and training receipts must be scoped to the exact model stream.

## 3. Source-backed product input and output contracts

### 3.1 POWER 6/55 — `AI_POWER`

**Known from source**
- Canonical result type: `LotteryResultPayload.NumberDraw`.
- Main result: exactly six unique canonical integer tokens in range 1–55.
- Special result: required; range 1–55; it must differ from all six MAIN values.
- Product schedule: Tuesday, Thursday and Saturday; configured result slot `EVENING`.
- Existing SHADOW engine: `SixNumberOnlineLogisticShadowEngine`, predictor `six.shadow.online_logistic`, version `online-logistic-v1`.
- Existing SHADOW output is a score for each main number 1–55, with deterministic ranking. The current registry's entry scope is `MAIN_NUMBER_PER_NUMBER_RANKING`.

**Neural-specific decisions not established by source**
- Whether/how the special (Jackpot 2) result is an additional Neural target/output channel: **PENDING_APPROVAL**.
- Neural label construction, architecture, loss/objective, tensor layout, optimizer and all hyperparameters: **PENDING_APPROVAL**.

### 3.2 MEGA 6/45 — `AI_MEGA`

**Known from source**
- Canonical result type: `LotteryResultPayload.NumberDraw`.
- Main result: exactly six unique canonical integer tokens in range 1–45.
- No special-number field is permitted for this product.
- Product schedule: Wednesday, Friday and Sunday; configured result slot `EVENING`.
- Existing SHADOW engine: `SixNumberOnlineLogisticShadowEngine`, predictor `six.shadow.online_logistic`, version `online-logistic-v1`.
- Existing SHADOW output is a score for each main number 1–45, with deterministic ranking. The current registry's entry scope is `MAIN_NUMBER_PER_NUMBER_RANKING`.

**Neural-specific decisions not established by source**
- Neural label construction, architecture, loss/objective, tensor layout, optimizer and all hyperparameters: **PENDING_APPROVAL**.

### 3.3 LOTTO 5/35 — `AI_LOTTO`

**Known from source**
- One input scope: `ALL_SESSIONS`, containing both `DAY_13` and `NIGHT_21`; each draw keeps its own identity and chronology.
- Canonical result type: `LotteryResultPayload.NumberDraw`.
- MAIN: exactly five unique canonical integer tokens in range 1–35.
- BONUS: one required token in range 1–12. Source validation explicitly permits the BONUS value to repeat a MAIN number.
- Product is scheduled daily with DAY_13 and NIGHT_21 slots.
- Existing SHADOW engine: `LottoFiveThirtyFiveOnlineLogisticShadowEngine`, predictor `lotto.shadow.online_logistic`, version `online-logistic-five-plus-bonus-v1`.
- Existing SHADOW output exposes independent MAIN scores over 1–35 and BONUS scores over 1–12, with separate learned-weight vectors. The channels are not blended.
- The current registry exposes two SHADOW entries/scopes: `MAIN_NUMBER_5_OF_35` and `BONUS_NUMBER_1_OF_12`.

**Neural-specific decisions not established by source**
- Whether MAIN and BONUS use separate runtime submodules or one runtime with independently parameterized heads/state: **PENDING_APPROVAL**. The existing separation of scores and learned-weight vectors must be preserved.
- How session identity is encoded for Neural input while retaining the unified `ALL_SESSIONS` chronology: **PENDING_APPROVAL**.
- Architecture, labels, loss/objective, optimizer and all hyperparameters: **PENDING_APPROVAL**.

### 3.4 MAX 3D — `AI_MAX3D`

**Known from source**
- Canonical result type: `LotteryResultPayload.ThreeDigitDraw`.
- Exactly four prize groups: SPECIAL=2, FIRST=4, SECOND=6, THIRD=8; exactly 20 values per draw.
- Every value is a three-character digit token matching `\\d{3}`. Values such as `000` and `007` must retain leading zeroes.
- Product schedule: Monday, Wednesday and Friday; configured result slot `EVENING`.
- Pool: `THREED_SHARED_POOL`.
- Current registry represents four existing SPECIAL-only SHADOW methods (`ALL_HISTORY`, `RECENT_100`, `BLEND_60_40`, `ADAPTIVE`), one ALL_PRIZES pooled V3.2 method (`ADAPTIVE_FINAL`) and one separate random-control diagnostic baseline.
- The existing SPECIAL-only engine reads only SPECIAL tokens. The V3.2 pooled engine and random-control diagnostic use valid three-digit tokens from all prize groups. These are existing SHADOW/diagnostic contracts, not proof of a production Neural model.

**Neural-specific decisions not established by source**
- Whether the Neural target scope is SPECIAL_ONLY, ALL_PRIZES or both independently: **PENDING_APPROVAL**.
- Output/label representation for prize groups and any multi-output structure: **PENDING_APPROVAL**.
- Architecture, objective/loss, optimizer and all hyperparameters: **PENDING_APPROVAL**.
- Random-control baseline must remain a diagnostic baseline and must not be registered as a trainable predictive model.

### 3.5 MAX 3D PRO — `AI_MAX3D_PRO`

**Known from source**
- Uses the same canonical three-digit payload shape: SPECIAL=2, FIRST=4, SECOND=6, THIRD=8; exactly 20 three-character digit tokens per draw; leading zeroes are significant.
- Product schedule: Tuesday, Thursday and Saturday; configured result slot `EVENING`.
- Pool: `MAX_3D_PRO_POOL`, separate from `THREED_SHARED_POOL`.
- Current registry represents the same source-backed method families as MAX 3D: four SPECIAL-only SHADOW methods, one ALL_PRIZES pooled V3.2 method and one random-control diagnostic baseline.
- The model stream, product identity, pool, feature schema, weights and future checkpoint state must remain separate from MAX 3D.

**Neural-specific decisions not established by source**
- Whether the Neural target scope is SPECIAL_ONLY, ALL_PRIZES or both independently: **PENDING_APPROVAL**.
- Output/label representation for prize groups and any multi-output structure: **PENDING_APPROVAL**.
- Architecture, objective/loss, optimizer and all hyperparameters: **PENDING_APPROVAL**.
- Random-control baseline must remain diagnostic-only.

## 4. Shared input-boundary contract already present

The future runtime must consume only the validated artifacts already defined by the application. D4 must reuse these boundaries and must not introduce parallel data stores.

1. **Admission:** reuse the app-scoped `EvaluateStoredTrainingAdmissionUseCase`; the exact product/draw/source-evidence quorum is evaluated before the trainer can be called.
2. **Snapshot:** use the exact immutable `DatasetSnapshot`, product ID, pool ID, input scope, draw identities, cutoff and history fingerprint. Snapshot identity/integrity and the admitted draw/evidence link are rechecked by `AdmittedNeuralTrainingPipeline`.
3. **Feature artifact:** read only through `ReadValidatedFeatureDatasetUseCase`; product, schema, artifact, source snapshot and history fingerprint must match the command.
4. **Target chronology:** current `FeatureDatasetCodec` requires each sample target to be in the snapshot, its feature cutoff strictly before its target, and all source draws no later than the cutoff and strictly before the target. Feature values are finite Float64 values in fixed schema order.
5. **No future leakage:** no future target/result may enter the input features for that target. Replay and runtime conformance tests must retain strict-prior behavior.

### 4.1 Existing Feature Catalog inventory

The existing tests assert seven schema-bound catalog definitions sets and eight uniquely registered calculators:

| Product / scope | Definition count | Current approval |
|---|---:|---|
| MEGA_6_45 / NUMBER_CHANNELS | 540 | DRAFT |
| POWER_6_55 / NUMBER_CHANNELS | 1,320 | DRAFT |
| LOTTO_5_35 / NUMBER_CHANNELS | 752 | DRAFT |
| MAX_3D / ALL_PRIZES | 4,000 | DRAFT |
| MAX_3D / SPECIAL_ONLY | 4,000 | DRAFT |
| MAX_3D_PRO / ALL_PRIZES | 4,000 | DRAFT |
| MAX_3D_PRO / SPECIAL_ONLY | 4,000 | DRAFT |
| **Total** | **18,612** | **No catalog self-approved** |

These counts describe registered feature definitions, not input tensor dimensions or neural parameter counts. Field names alone do not approve field semantics. The Neural Runtime must not treat the counts as tensor shapes. D2 approval remains a prerequisite before production feature builds or training are enabled.

## 5. Runtime design decisions requiring approval

The following choices cannot be inferred from the current source and must be approved separately for each model stream:

| Specification item | POWER | MEGA | LOTTO | MAX 3D | MAX 3D PRO |
|---|---|---|---|---|---|
| Neural architecture family/topology | PENDING | PENDING | PENDING | PENDING | PENDING |
| Input tensor shape/dtype/layout | PENDING | PENDING | PENDING | PENDING | PENDING |
| Target/label construction | PENDING | PENDING | PENDING | PENDING | PENDING |
| Objective/loss and masking | PENDING | PENDING | PENDING | PENDING | PENDING |
| Optimizer and hyperparameters | PENDING | PENDING | PENDING | PENDING | PENDING |
| Scheduler and stopping rule | PENDING | PENDING | PENDING | PENDING | PENDING |
| RNG/determinism policy | PENDING | PENDING | PENDING | PENDING | PENDING |
| Normalization/encoding state | PENDING | PENDING | PENDING | PENDING | PENDING |
| Model serialization format/version | PENDING | PENDING | PENDING | PENDING | PENDING |
| Hardware/runtime and memory limits | PENDING | PENDING | PENDING | PENDING | PENDING |
| Prediction calibration/output contract | PENDING | PENDING | PENDING | PENDING | PENDING |
| Acceptance thresholds and OOS gate | PENDING | PENDING | PENDING | PENDING | PENDING |

No runtime implementation may silently fill these cells with framework defaults.

## 6. Isolation and lifecycle requirements

- Exactly one logical runtime identity per model stream: `AI_POWER`, `AI_MEGA`, `AI_LOTTO`, `AI_MAX3D`, `AI_MAX3D_PRO`.
- A shared orchestration API is permitted; mutable model state must not be shared across stream identities.
- Checkpoint selection must be explicit by checkpoint ID and must be verified against product, model/runtime version, architecture hash, feature schema/artifact, snapshot and history fingerprint.
- MAX 3D and MAX 3D PRO must reject each other's checkpoints even if the payload format is otherwise identical.
- LOTTO must preserve ALL_SESSIONS chronology, separate DAY_13/NIGHT_21 draw identities and independent MAIN/BONUS scoring channels.
- Three-digit code representation must preserve exactly three characters, including leading zeroes.
- The random-control baseline is evaluation-only; it is not eligible for training, candidate promotion or Champion selection.
- Runtime failure, unsupported version, absent approval, mismatched lineage or corrupt state must fail closed and must not create a success Training Receipt.

## 7. Current implementation gaps relevant to D4

Source review confirms:
- `LOTOSIModelRegistry` is metadata-only. It is not a model loader, durable registry, trainer, candidate selector or Champion record.
- `NeuralTrainingExecutor.execute(command, featureDataset)` has no typed resume-state input.
- The production `AppContainer` executor is a deliberate disabled stub returning `completed=false` and `No production trainer is wired; execution remains disabled.`
- `NeuralCheckpoint` currently stores opaque bytes with SHA-256 and run/product/snapshot/history/model-version/epoch/step/time plus optional Feature Artifact/Schema IDs. It has no typed tensor/weight, architecture-hash, optimizer, scheduler or RNG-state decoder.
- `TrainingReceipt` does not yet record a typed parent checkpoint or resume lineage.
- The P9 report is read-only; it does not execute a trainer.

Accordingly, the existing storage and pipeline shell must not be represented as a completed Neural Runtime or working resume implementation.

## 8. D4.1 acceptance checklist

| Check | Result |
|---|---|
| Five unique model IDs and product/pool routes recorded from source | COMPLETE |
| Product result schemas, draw slots and sessions recorded from source | COMPLETE |
| Existing SHADOW contracts separated from future Neural contract | COMPLETE |
| Seven Feature Catalog scopes and 18,612 definitions recorded | COMPLETE |
| DRAFT status and upstream approval dependency retained | COMPLETE |
| Architecture, tensor, target, loss, optimizer and runtime choices approved | PENDING |
| Five independent model-specific runtime specifications signed off | PENDING |
| No production source/algorithm/weight/pipeline change made in D4.1 | COMPLETE |

**D4.1 result:** source-contract inventory is complete and ready for review. Neural architecture and training specification approval is not complete. Proceed to implementation only for decisions that are explicitly approved; otherwise keep the runtime disabled and continue closing specification gaps without inventing model behavior.

## 9. Source references

All references below are on `work/d4-neural-runtime` at baseline `d46e0d35257997d70b6399963ed5d9242a0c345a`.

- `app/src/main/java/com/lotosi/app/domain/LOTOSIModelRegistry.kt`
- `app/src/test/java/com/lotosi/app/domain/LOTOSIModelRegistryTest.kt`
- `app/src/main/java/com/lotosi/app/domain/LotteryProduct.kt`
- `app/src/main/java/com/lotosi/app/domain/LotteryDataPool.kt`
- `app/src/main/java/com/lotosi/app/domain/LotteryResultPayload.kt`
- `app/src/main/java/com/lotosi/app/domain/FeatureDatasetContract.kt`
- `app/src/main/java/com/lotosi/app/domain/StandardFeatureModelCatalogRegistry.kt`
- `app/src/main/java/com/lotosi/app/domain/SixNumberOnlineLogisticShadowEngine.kt`
- `app/src/main/java/com/lotosi/app/domain/LottoFiveThirtyFiveOnlineLogisticShadowEngine.kt`
- `app/src/main/java/com/lotosi/app/domain/ThreeDigitProspectiveSpecialShadowEngine.kt`
- `app/src/main/java/com/lotosi/app/domain/ThreeDigitV32ShadowEngine.kt`
- `app/src/main/java/com/lotosi/app/domain/NeuralCheckpoint.kt`
- `app/src/main/java/com/lotosi/app/domain/TrainingReceipt.kt`
- `app/src/main/java/com/lotosi/app/domain/AdmittedNeuralTrainingPipeline.kt`
- `app/src/main/java/com/lotosi/app/AppContainer.kt`


## 10. Owner-provided model-family taxonomy — prior-project reference (2026-12-10)

The project owner supplied a reference image identifying four model families and their intended roles for lottery data. This taxonomy is now the starting inventory for D4; it corrects the earlier framing that treated D4 as five unrelated neural-architecture designs.

| Model family | Role stated in the supplied reference | Model-specific specification items to recover from prior source |
|---|---|---|
| ARIMA / Statistical time series | Analyze trends, cycles, frequency and standard deviation | Exact ARIMA/SARIMA order and seasonal terms if used; input series definition; fitting/estimation method; residual/diagnostic checks; forecast horizon; fitted state and version serialization |
| LSTM / Deep Learning | Learn sequences of past draws using a sliding window | Window length/stride; tensor shape, dtype and feature order; target/label construction; architecture and layer dimensions; loss/masking; optimizer/scheduler; determinism; weights and optimizer-state checkpoint |
| Random Forest / XGBoost | Evaluate tabular features such as frequency, absence cycles and prize statistics | Exact feature schema/order; target/label; estimator/objective; tree/boosting parameters; validation and early stopping; missing-value handling; model serialization and version |
| Monte Carlo / Simulation | Simulate many draw scenarios and number-selection strategies | Probability model/distribution; draw constraints; random generator and seed policy; sample/iteration count; scenario construction; aggregation and uncertainty reporting; reproducible simulation configuration |

### 10.1 Corrected D4 interpretation

- The four rows are **model families**, not four confirmed deployed models and not proof by themselves that a historical source implementation or trained weight file is available.
- The five LOTOSI product streams remain isolated: `AI_POWER`, `AI_MEGA`, `AI_LOTTO`, `AI_MAX3D`, and `AI_MAX3D_PRO`. Each family must be audited for each stream; do not assume all four families were used in all five streams.
- Per current owner direction, old-project source recovery is out of scope. D4 proceeds with LOTOSI-specific proposed specifications based on the confirmed four-family taxonomy and current product contracts; do not claim legacy implementations/weights were recovered.
- ARIMA/statistical, LSTM, tree-based models and Monte Carlo do not share one optimizer/checkpoint contract. In particular, a simulation configuration is not trainable weights; tree ensembles require their own fitted-model serialization; a recurrent neural checkpoint may require weights plus optimizer/scheduler/RNG state to resume training; statistical fitted state must preserve its model order and estimation metadata.
- The reference taxonomy does not authorize importing excluded legacy data providers, product identities, fixtures or source dependencies. Only algorithm/model components with reviewed source and clean LOTOSI product/data boundaries may be reused.

### 10.2 Evidence status matrix

| Evidence required from the prior project | Current status |
|---|---|
| Source files implementing each of the four families | NOT REQUIRED FOR THIS D4 PATH (owner direction: do not recover old source) |
| Product/stream mapping of each family to the five model streams | PROPOSED in D4.3; requires product-contract review |
| Training scripts and exact configurations | NOT REUSED; LOTOSI candidate configs proposed in D4.3 |
| Feature order, sliding windows and target/label construction | PROPOSED in D4.3; exact 3D scope and all schemas require approval |
| Loss/objective and fitting/optimizer configuration | PROPOSED where applicable in D4.3; not production-approved |
| Fitted model files, Neural weights and optimizer state | NOT IMPORTED; no legacy weights claimed |
| Checkpoint format, decoder and resume lineage | LOTOSI-specific D5 design remains required; no legacy checkpoint claimed |
| Backtest/OOS reports and selection criteria | Proposed rolling OOS and statistical validation in D4.3; empirical acceptance NOT RUN |

The public release notes previously inspected for LottoForecast state that AI ranking runs server-side and the model is configured by a separate Worker administrator. The public release repository does not expose the private source/model implementation. The LoteAI PWA repository is a small web port with a frequency/delay heuristic and a preliminary rolling backtest; it is not evidence of an implemented LSTM/ARIMA/Random-Forest training stack. Therefore neither repository is sufficient to sign off the four-family inventory.

**D4.1/D4.3 updated disposition:** four-family taxonomy RECORDED and LOTOSI-specific candidate specification PROPOSED. Old-source recovery is no longer a prerequisite by owner direction. Product/payload contract, approved Catalog identity, empirical OOS results and family-specific persistence tests remain required before implementation/production.


## 11. D4.3 proposed model-family specification

The owner has confirmed the four model families shown in the supplied reference. The full LOTOSI-specific proposal, including five product-stream mappings, initial SHADOW configurations, candidate labels/losses, family-specific persistence, Monte Carlo rules, and statistical validation is recorded in:

`HANDOFF/LOTOSI_D4_3_MODEL_FAMILY_PROPOSAL_2026-12-10.md`

The proposal is LOTOSI-specific and does not require recovering old-project source. It does not claim that legacy weights/configurations have been restored. All 20 product-family combinations are proposed SHADOW candidates/baselines only; no model has been implemented, trained, approved for production or promoted by this documentation. The proposed initial numeric configurations require validation and separate approval before implementation. D1/D2 and Training/Resume/Promotion gates remain unchanged.


## 12. D4.3 source-contract cross-check

The D4.3 proposal now cites the current integration-source contract from `work/d-ai-learning` at source baseline `954b355bf53f993fb6a2d83d282d7f744bfc74a8`. It confirms:
- POWER and MEGA are distinct PRODUCT_HISTORY streams; POWER Jackpot 2 is required and cannot repeat a MAIN number.
- LOTTO is one ALL_SESSIONS stream with DAY_13/NIGHT_21 identities; MAIN and BONUS are separate, and BONUS may repeat MAIN.
- MAX 3D uses THREED_SHARED_POOL; MAX 3D PRO uses MAX_3D_PRO_POOL; each has separate model identity/state.
- 3D payload requires exactly 2 SPECIAL, 4 FIRST, 6 SECOND, 8 THIRD three-digit strings (20 total); uniqueness is not enforced by the current payload validator.
- Existing model registry has online-logistic SHADOW comparators for 6-number/LOTTO, 3D SPECIAL_ONLY and ALL_PRIZES pooled SHADOW methods, plus random-control baseline. These are not implementations of the four new candidate model families.
- FeatureDataset binds exact ordered schema, catalog lineage and grouped field-lookback provenance; all Catalogs remain DRAFT.

The complete group-aware 3D target proposal and source blob references are in `HANDOFF/LOTOSI_D4_3_MODEL_FAMILY_PROPOSAL_2026-12-10.md`. Do not alter existing SHADOW outputs or production predictors while implementing future model-family candidates.


## 13. D4.3-B — Input/target contracts implementation

Implemented in integration source commit `089d9c9d4ae79b59616d6db9d9c9f30cb3c6decb`. See `HANDOFF/LOTOSI_D4_3B_INPUT_TARGET_CONTRACT_IMPLEMENTATION_2026-12-10.md`.

- Product-specific binary target encoders are implemented for MEGA/POWER/LOTTO.
- 3D group-count targets preserve SPECIAL/FIRST/SECOND/THIRD and repeated-token multiplicity; SPECIAL_ONLY remains isolated.
- LSTM feature sequence tensor adapter preserves ordered schema, exact model/product/pool/slot/schema/Catalog lineage and strict pre-target cutoff.
- Nine new domain tests were added. On exact final source SHA, Kotlin compile and unit-test step PASS; API 35 instrumentation and CodeQL analysis were still IN PROGRESS at documentation time.
- This is data-contract code only; no trainer, optimizer, model weights or checkpoint decoder was added. RF/XGBoost row adapter, ARIMA fit/forecast adapter, Monte Carlo execution and D5 resume remain NOT IMPLEMENTED.


## 14. D4.3-C supervised example assembly

The data-contract layer now has a separate supervised-example builder. It joins a pre-target sequence tensor with the exact target payload from the same immutable DatasetSnapshot and requires an explicitly APPROVED semantic Catalog plus the standard semantic crosswalk. See `HANDOFF/LOTOSI_D4_3C_SUPERVISED_TRAINING_EXAMPLE_BUILDER_2026-12-10.md`.

This is still a data adapter, not an executable LSTM or other model runtime. The adapter has 5 new unit tests; final exact-SHA aggregate CI evidence is pending at the time of this update. D1/D2 approval and Training/Resume/Promotion gates are unchanged.


## 15. D4.3-B final CI reconciliation

The earlier D4.3-B in-progress note is superseded by completed exact-SHA evidence for `089d9c9d4ae79b59616d6db9d9c9f30cb3c6decb`: Android CI SUCCESS (585 unit + 28 API 35 instrumentation, all passing), CodeQL SUCCESS and Clean Source Guard SUCCESS. Artifact ID `16356832849`, SHA-256 `dbc13b607000879ebc3c1e9f4480b5204a45e2daf1ee732ef5c77c90ba2f8f35`. This reconciliation does not apply to later D4.3-C source SHA `50f6b48a`.


## Final integrated validation addendum — PR #25 exact source HEAD 831efc8d (2026-12-11)

The following implementation is present in PR #25 and was exercised by the completed exact-head CI run. This validates the data-contract/adapter tests only; it does not approve a production model architecture or enable training.

- Android CI RUN #740: SUCCESS — https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48659700766
- D4.3-B / D4.3-C data-contract implementation checks: **9/9 + 5/5 PASS** in the exact-head unit-test report.
- Aggregate unit suite: **635 PASS / 0 failures / 0 errors / 0 skipped** (94 XML suite reports).
- Android API 35 instrumentation: **30/30 PASS / 0 failures / 0 errors / 0 skipped**.
- CodeQL RUN #256: SUCCESS; Clean Source Guard RUN #993: SUCCESS.
- PR-only hardened Release validation passed using ephemeral PR signing material. Production signing/publication was skipped; no production Release is claimed.

Seven production Feature Catalogs remain DRAFT. D1 live-device DB evidence and D2 formal Catalog approvals remain OPEN. No production trainer, optimizer execution, model weights, typed checkpoint decoder or Resume path is enabled. Training/Resume/Promotion remain DISABLED.
