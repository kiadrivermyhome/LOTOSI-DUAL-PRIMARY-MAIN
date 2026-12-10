# LOTOSI D4.3-C — Supervised Training Example Builder

**Ngày:** 10/12/2026  
**Integration source branch:** `work/d-ai-learning`  
**Exact source SHA under CI:** `50f6b48a52d6327158f69509dc73f526cd913f81`  
**PR #25:** Draft, open, not merged.  
**Purpose:** bind one sequence tensor to the exact supervised target draw using the same immutable snapshot and an approved semantic Catalog.

## 1. Implemented source contract

Added `LotterySupervisedTrainingExampleBuilder` and `LotterySupervisedSequenceTrainingExample`.

The builder requires:
- a valid `DatasetSnapshot` with verified snapshot identity/fingerprint;
- a FeatureDataset that passes `FeatureDatasetCodec.validateAgainst(snapshot, dataset)`;
- exact matching product, pool, input scope, schema ID, semantic Catalog ID and Catalog version;
- `FeatureSemanticCatalogCodec.isApprovedForBuild(schema, catalog) == true`;
- `StandardFeatureModelCatalogRegistry.validateStandardCatalogSemantics(schema, catalog) == null`;
- one registered LOTOSI model stream and a target identity present exactly in the same snapshot and FeatureDataset;
- a complete, ordered pre-target sequence window.

The builder obtains the target result from the exact `DatasetSnapshotDraw.payload` addressed by the sample's `targetIdentity`. It does not accept a free-standing target payload from the caller. The corresponding FeatureDataset sample provides the input row; `LotteryFeatureSequenceTensorBuilder` revalidates schema/catalog identity, product/pool/scope, chronology, lineage and cutoff.

## 2. Product-specific target binding

- **MEGA 6/45:** MAIN 6/45 labels; no special target.
- **POWER 6/55:** MAIN 6/55 plus required SPECIAL 1/55; payload validator rejects Jackpot 2 overlapping MAIN.
- **LOTTO 5/35:** one ALL_SESSIONS stream; target retains DAY_13/NIGHT_21 identity; MAIN 5/35 and BONUS 1/12 are separate labels; BONUS may repeat MAIN.
- **MAX 3D:** target scope must match the approved Catalog's ALL_PRIZES or SPECIAL_ONLY scope; each group count is preserved.
- **MAX 3D PRO:** same typed group contract but product/pool/model state remains isolated from MAX 3D.

DRAFT catalogs are refused. Test-only approved Catalog copies do not mutate or approve the project's seven production Catalog records.

## 3. New unit tests

JUnit class `LotterySupervisedTrainingExampleBuilderTest` adds 5 tests:

1. MEGA: sequence and MAIN label are paired to the exact target draw in the same snapshot.
2. LOTTO: NIGHT_21 target and DAY_13/NIGHT_21 chronology are retained; BONUS can equal MAIN.
3. 3D: approved ALL_PRIZES and SPECIAL_ONLY Catalogs produce matching prize-group target scopes and multiplicity.
4. DRAFT Catalog cannot produce a supervised training example.
5. A mismatching snapshot/payload lineage cannot be joined to the feature sample.

The earlier `LotteryModelTrainingDataContractTest` retains 9 tests for candidate labels, 3D target encoding, window tensor shape/order, session identity, cross-stream mismatch and future leakage. The two test classes are complementary.

## 4. Exact-source CI status

For source SHA `50f6b48a52d6327158f69509dc73f526cd913f81`:

| Check | Run | State at this documentation commit |
|---|---:|---|
| Android CI | [48474285581](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48474285581) | IN PROGRESS — Kotlin compile and unit-test step completed successfully; Debug APK built; API 35 instrumentation running |
| CodeQL | [48474285572](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48474285572) | SUCCESS |
| Clean Source Guard | [48474285580](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48474285580) | SUCCESS |

The exact final unit count and 5-test class report are pending retrieval of this run's completed artifact. Do not reuse the prior 585 count as the total for this later SHA. Production Release publication remains skipped by PR workflow.

## 5. Implementation boundary

This builder creates a validated supervised data example only. It does **not**:
- invoke an LSTM, ARIMA, Random Forest or XGBoost trainer;
- perform gradient descent or optimizer steps;
- write model weights or a Training Receipt;
- create or restore a model checkpoint;
- enable training, resume, candidate selection or promotion.

No predictor, scoring formula, model weights, training dataset, Feature Catalog definition/status, D3.2, production pipeline or runtime enablement flag was changed. All seven production Catalogs remain DRAFT; D1 live DB and D2 formal approval remain open. Training/Resume/Promotion remain DISABLED.

## 6. Source file provenance

- `LotteryModelTrainingDataContract.kt` — `496b702eb219ca80bc393ef3018a621744af2788`
- `LotterySupervisedTrainingExampleBuilder.kt` — `1c74420f2341c8c2a418e722e39eceb60b74f426`
- `LotterySupervisedTrainingExampleBuilderTest.kt` — `1132531248ce917c3a67349a1d73ea6bc3451903`


## Final integrated validation addendum — PR #25 exact source HEAD 831efc8d (2026-12-11)

The following implementation is present in PR #25 and was exercised by the completed exact-head CI run. This validates the data-contract/adapter tests only; it does not approve a production model architecture or enable training.

- Android CI RUN #740: SUCCESS — https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/48659700766
- LotterySupervisedTrainingExampleBuilderTest: **5/5 PASS** in the exact-head unit-test report.
- Aggregate unit suite: **635 PASS / 0 failures / 0 errors / 0 skipped** (94 XML suite reports).
- Android API 35 instrumentation: **30/30 PASS / 0 failures / 0 errors / 0 skipped**.
- CodeQL RUN #256: SUCCESS; Clean Source Guard RUN #993: SUCCESS.
- PR-only hardened Release validation passed using ephemeral PR signing material. Production signing/publication was skipped; no production Release is claimed.

Seven production Feature Catalogs remain DRAFT. D1 live-device DB evidence and D2 formal Catalog approvals remain OPEN. No production trainer, optimizer execution, model weights, typed checkpoint decoder or Resume path is enabled. Training/Resume/Promotion remain DISABLED.
