package com.lotosi.app.domain

/**
 * Complete P3.3 feature path for an explicitly supplied, reviewed schema/catalog.
 * It is inert until called; it never creates formulas, fetches draws or trains.
 */
data class BuildPersistFeatureDatasetRequest(
    val snapshotId: String,
    val schema: FeatureSchemaDefinition,
    val catalog: FeatureSemanticCatalog,
    val calculators: List<FeatureValueCalculator>,
    val buildMode: FeatureDatasetBuildMode = FeatureDatasetBuildMode.MANUAL_APPROVED_ONLY
)

sealed interface BuildPersistFeatureDatasetResult {
    data class BUILT(
        val snapshotId: String,
        val datasetId: String,
        val artifactId: String,
        val sampleCount: Int,
        val skippedTargets: List<FeatureDatasetBuildSkip>
    ) : BuildPersistFeatureDatasetResult

    data class REJECTED(val reason: String) : BuildPersistFeatureDatasetResult
}

class BuildPersistFeatureDatasetUseCase(
    private val snapshotStore: DatasetSnapshotStore,
    private val builder: DeterministicFeatureDatasetBuilder,
    private val createArtifact: CreateValidatedFeatureArtifactUseCase,
    private val readArtifact: ReadValidatedFeatureDatasetUseCase
) {
    fun execute(request: BuildPersistFeatureDatasetRequest): BuildPersistFeatureDatasetResult {
        val snapshot = snapshotStore.read(request.snapshotId)
            ?: return rejected("Feature build requires an existing persisted dataset snapshot.")
        if (snapshot.snapshotId != request.snapshotId ||
            DatasetSnapshotCodec.validate(snapshot) != null
        ) {
            return rejected("Feature build source snapshot failed integrity verification.")
        }
        val historyWindow = TrainingHistoryWindowPolicy.evaluate(snapshot)
        if (!historyWindow.eligible) return rejected(historyWindow.reason)

        val first = builder.build(
            snapshot,
            request.schema,
            request.catalog,
            request.calculators,
            request.buildMode
        )
        if (first !is FeatureDatasetBuildResult.BUILT) {
            return rejected((first as FeatureDatasetBuildResult.REJECTED).reason)
        }

        // Repeat the same immutable input before writing. A non-deterministic adapter
        // is blocked rather than persisting a result that cannot be replayed.
        val replay = builder.build(
            snapshot,
            request.schema,
            request.catalog,
            request.calculators,
            request.buildMode
        )
        if (replay !is FeatureDatasetBuildResult.BUILT) {
            return rejected(
                "Deterministic replay was rejected: " +
                    (replay as FeatureDatasetBuildResult.REJECTED).reason
            )
        }
        if (first.dataset.datasetId != replay.dataset.datasetId ||
            first.skippedTargets != replay.skippedTargets
        ) {
            return rejected(
                "Feature builder produced different content for the same snapshot, schema, catalog and calculators."
            )
        }

        val createResult = createArtifact.execute(
            CreateValidatedFeatureArtifactRequest(
                sourceSnapshotId = snapshot.snapshotId,
                schema = request.schema,
                samples = first.dataset.samples,
                semanticCatalogId = request.catalog.catalogId
            )
        )
        if (createResult !is FeatureArtifactCreateResult.CREATED) {
            return rejected(
                (createResult as FeatureArtifactCreateResult.REJECTED).reason
            )
        }

        val artifact = createResult.artifact
        val readBack = readArtifact.execute(
            ReadValidatedFeatureDatasetRequest(
                artifactId = artifact.artifactId,
                expectedProductId = snapshot.productId,
                expectedSchemaId = request.schema.schemaId,
                expectedCatalogId = request.catalog.catalogId
            )
        )
        if (readBack !is ReadValidatedFeatureDatasetResult.VALID) {
            return rejected(
                (readBack as ReadValidatedFeatureDatasetResult.REJECTED).reason
            )
        }
        if (readBack.artifact.sourceSnapshotId != snapshot.snapshotId ||
            readBack.artifact.sourceHistoryFingerprint != snapshot.historyFingerprint ||
            readBack.artifact.semanticCatalogId != request.catalog.catalogId ||
            readBack.dataset.semanticCatalogId != request.catalog.catalogId ||
            readBack.dataset.datasetId != first.dataset.datasetId
        ) {
            return rejected(
                "Feature artifact read-back differs from the deterministically built dataset."
            )
        }

        return BuildPersistFeatureDatasetResult.BUILT(
            snapshotId = snapshot.snapshotId,
            datasetId = first.dataset.datasetId,
            artifactId = artifact.artifactId,
            sampleCount = first.dataset.samples.size,
            skippedTargets = first.skippedTargets
        )
    }

    private fun rejected(reason: String) = BuildPersistFeatureDatasetResult.REJECTED(reason)
}
