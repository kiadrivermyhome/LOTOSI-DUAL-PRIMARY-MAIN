# LOTOSI Neural Trainer Integration Audit — 2026-12-04

## Scope and evidence
Compared the canonical GitHub `main` tree with the user-supplied reference archive `LOTOSI_MAIN_UPLOAD_PACKAGE_2026-12-03.zip`.

The reference archive contains these P7 components under:
`LOTOSI_WORKING/app/src/main/java/vn/loteai/app/`

- `LoteNeuralShadowLearner.kt`
- `LoteNeuralShadowTrainingCoordinator.kt`
- `LoteNeuralShadowPipelineRunner.kt`
- `LoteNeuralShadowCheckpointCodec.kt`
- `LoteNeuralShadowHistoryAdapter.kt`
- `LoteNeuralShadowBackupSupport.kt`

It also contains corresponding tests, including:
- `LoteNeuralShadowLearnerTest.kt`
- `LoteNeuralShadowTrainingCoordinatorTest.kt`
- `LoteNeuralShadowPipelineRunnerTest.kt`
- `LoteNeuralShadowBackupSupportTest.kt`

These files are present in the supplied archive, not in the current canonical GitHub source tree. The archive is reference material and has not been silently copied into `main`.

## What the reference implementation actually does
1. `LoteNeuralShadowLearner` is explicitly documented as a pure, deterministic, isolated **SHADOW_ONLY** prototype.
2. It reports `promotionAllowed = false` and `productionModelModified = false`.
3. It implements a small feed-forward neural learner with six hidden units by default, four input features, four epochs and a learning rate of 0.04.
4. It supports checkpoint weight continuation only after verifying checkpoint digest, game identity, chronology and the exact historical-prefix fingerprint.
5. `LoteNeuralShadowTrainingCoordinator` commits checkpoint plus receipt in one JSON envelope, verifies read-after-write, prevents history regression and rejects changed historical prefixes.
6. `LoteNeuralShadowPipelineRunner` is designed for the `TRAIN_MODELS` stage but writes only P7 shadow checkpoint files. It explicitly does not write production model or prediction stores.
7. The runner's declared game set is only Mega 6/45, Power 6/55 and Lotto 5/35. It does not include Max 3D or Max 3D Pro.
8. The runner reads a local `draw-history.json` through the legacy history adapter. That is not yet the current canonical three-source immutable-evidence admission boundary.

## Canonical-main status
The current canonical source tree contains the admission policy, immutable evidence repository, stored-evidence admission UseCase and an executor interface/gate. It does not contain the P7 learner, coordinator, runner, checkpoint codec or a concrete `NeuralTrainingExecutor`.

Therefore:
- There is no concrete Neural Trainer currently wired into canonical `main`.
- The reference archive contains a real **shadow** learner, not a production trainer.
- The existing executor interface is only a port; it does not perform training.
- The current admission request represents one draw. The reference learner trains on a chronological history. A safe adapter must prove admission for every draw in the exact dataset snapshot, not just one selected draw.
- The current source evidence repository and the reference runner's legacy history-file input are not yet connected.

## Integration decision
Do **not** wire the reference runner directly to the current executor yet. Doing so would allow the legacy history-file path to bypass per-draw 2-of-3 admission and would falsely imply that Max 3D/Max 3D Pro are supported by this P7 learner.

The next safe sequence is:
1. Define a canonical, immutable training-dataset snapshot whose rows reference admitted draw identities and immutable evidence record IDs.
2. Require every row in the snapshot to pass the stored-evidence admission policy before training.
3. Import the P7 learner/coordinator/codec as the existing isolated shadow implementation, preserving its algorithm and shadow-only constraints.
4. Adapt the coordinator's Store to an app-private durable repository and retain receipt/checkpoint read-after-write verification.
5. Wire only Mega 6/45, Power 6/55 and Lotto 5/35 to this P7 shadow learner. Keep Max 3D and Max 3D Pro unsupported until their own existing model implementations are audited; do not invent a parallel algorithm.
6. Add regression tests proving that an unverified historical row, missing evidence record, altered history prefix, wrong game namespace or checkpoint tampering blocks training/continuation.

## Non-regression constraints
- No changes to existing model algorithms, hyperparameters, production model weights or training data.
- No production promotion path is introduced by this integration.
- No legacy source or old lottery dependency is reintroduced.
- No claim of compile/test PASS is made until CI executes against the relevant code commit.
- Keep the single canonical branch and source tree: `main`.
