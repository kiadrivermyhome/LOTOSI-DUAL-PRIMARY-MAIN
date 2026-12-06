package com.lotosi.app.domain

import java.time.Instant

data class CreateSnapshotAndBuildFeatureDatasetRequest(
    val productId: String,
    val cutoffAt: Instant,
    /** Leave null to resolve the single product training stream; Lotto resolves to ALL_SESSIONS. */
    val drawSlot: String? = null,
    val schema: FeatureSchemaDefinition,
    val catalog: FeatureSemanticCatalog,
    val calculators: List<FeatureValueCalculator>
)

sealed interface CreateSnapshotAndBuildFeatureDatasetResult {
    data class BUILT(
        val snapshotId: String,
        val datasetId: String,
        val artifactId: String,
        val sampleCount: Int,
        val skippedTargets: List<FeatureDatasetBuildSkip>
    ) : CreateSnapshotAndBuildFeatureDatasetResult

    data class REJECTED(val reason: String) : CreateSnapshotAndBuildFeatureDatasetResult
}

/**
 * Explicit end-to-end P3.3 orchestration:
 * verified canonical history -> immutable snapshot -> deterministic builder
 * -> typed Feature Artifact writer -> validated reader.
 *
 * It never invents feature formulas or starts training.
 */
class CreateSnapshotAndBuildFeatureDatasetUseCase(
    private val createSnapshot: CreateDatasetSnapshotUseCase,
    private val buildFeatureDataset: BuildPersistFeatureDatasetUseCase
) {
    fun execute(
        request: CreateSnapshotAndBuildFeatureDatasetRequest
    ): CreateSnapshotAndBuildFeatureDatasetResult {
        val snapshotResult = createSnapshot.execute(
            CreateDatasetSnapshotRequest(
                productId = request.productId,
                cutoffAt = request.cutoffAt,
                drawSlot = request.drawSlot
            )
        )
        if (snapshotResult !is DatasetSnapshotCreateResult.CREATED) {
            return CreateSnapshotAndBuildFeatureDatasetResult.REJECTED(
                (snapshotResult as DatasetSnapshotCreateResult.REJECTED).reason
            )
        }

        return when (
            val built = buildFeatureDataset.execute(
                BuildPersistFeatureDatasetRequest(
                    snapshotId = snapshotResult.snapshot.snapshotId,
                    schema = request.schema,
                    catalog = request.catalog,
                    calculators = request.calculators
                )
            )
        ) {
            is BuildPersistFeatureDatasetResult.REJECTED ->
                CreateSnapshotAndBuildFeatureDatasetResult.REJECTED(built.reason)
            is BuildPersistFeatureDatasetResult.BUILT ->
                CreateSnapshotAndBuildFeatureDatasetResult.BUILT(
                    snapshotId = built.snapshotId,
                    datasetId = built.datasetId,
                    artifactId = built.artifactId,
                    sampleCount = built.sampleCount,
                    skippedTargets = built.skippedTargets
                )
        }
    }
}
