package com.lotosi.app.domain

import java.time.temporal.ChronoUnit

enum class AutomaticFeatureDatasetPreparationStatus {
    BUILT,
    ALREADY_CURRENT,
    WAITING_HISTORY,
    REJECTED
}

data class AutomaticFeatureDatasetPreparationEntry(
    val modelId: String,
    val productId: String,
    val drawSlot: String,
    val featureScope: String,
    val status: AutomaticFeatureDatasetPreparationStatus,
    val artifactId: String? = null,
    val reason: String? = null
)

data class AutomaticFeatureDatasetPreparationReport(
    val auditedAt: java.time.Instant,
    val modelStreamCount: Int,
    val builtCount: Int,
    val alreadyCurrentCount: Int,
    val waitingHistoryCount: Int,
    val rejectedCount: Int,
    val entries: List<AutomaticFeatureDatasetPreparationEntry>
)

/**
 * Prepares immutable Feature Artifacts automatically only after the
 * product-wide natural draw-ID sequence and canonical evidence integrity pass.
 *
 * This does not alter Catalog approval metadata, feature formulas, predictors,
 * weights or model state. Automatic mode bypasses only the manual approval flag;
 * schema/catalog identity, registered semantic crosswalk, calculator binding,
 * immutable evidence lineage, temporal cutoffs, deterministic replay and
 * artifact read-back remain mandatory.
 */
class PrepareAutomaticFeatureDatasetsUseCase(
    private val snapshotCreator: DatasetSnapshotCreator,
    private val buildPersistFeatureDataset: BuildPersistFeatureDatasetUseCase,
    private val artifactStore: FeatureArtifactStore,
    private val featureDatasetReader: ReadValidatedFeatureDatasetUseCase,
    private val modelsProvider: () -> List<StandardFeatureModelCatalog> =
        { StandardFeatureModelCatalogRegistry.models },
    private val calculatorsProvider: () -> List<FeatureValueCalculator> =
        { StandardFeatureModelCatalogRegistry.calculators }
) {
    fun execute(
        coverage: CanonicalHistoryCoverageReport
    ): AutomaticFeatureDatasetPreparationReport {
        val entries = modelsProvider().sortedWith(
            compareBy<StandardFeatureModelCatalog> { it.productId }
                .thenBy { it.trainingScope }
                .thenBy { it.featureScope }
        ).map { model ->
            prepareOne(model, coverage)
        }
        return AutomaticFeatureDatasetPreparationReport(
            auditedAt = coverage.auditedAt,
            modelStreamCount = entries.size,
            builtCount = entries.count {
                it.status == AutomaticFeatureDatasetPreparationStatus.BUILT
            },
            alreadyCurrentCount = entries.count {
                it.status == AutomaticFeatureDatasetPreparationStatus.ALREADY_CURRENT
            },
            waitingHistoryCount = entries.count {
                it.status == AutomaticFeatureDatasetPreparationStatus.WAITING_HISTORY
            },
            rejectedCount = entries.count {
                it.status == AutomaticFeatureDatasetPreparationStatus.REJECTED
            },
            entries = entries
        )
    }

    private fun prepareOne(
        model: StandardFeatureModelCatalog,
        coverage: CanonicalHistoryCoverageReport
    ): AutomaticFeatureDatasetPreparationEntry {
        fun entry(
            status: AutomaticFeatureDatasetPreparationStatus,
            artifactId: String? = null,
            reason: String? = null
        ) = AutomaticFeatureDatasetPreparationEntry(
            modelId = LOTOSIModelRegistry.streams.singleOrNull {
                it.productId == model.productId
            }?.modelId ?: "UNREGISTERED",
            productId = model.productId,
            drawSlot = model.trainingScope,
            featureScope = model.featureScope,
            status = status,
            artifactId = artifactId,
            reason = reason
        )

        val product = LotteryProduct.entries.singleOrNull { it.productId == model.productId }
            ?: return entry(
                AutomaticFeatureDatasetPreparationStatus.REJECTED,
                reason = "Feature model references an unknown LOTOSI product."
            )
        val productSlots = coverage.slots.filter { it.productId == model.productId }
        val requiredSlots = if (model.productId == LotteryProduct.LOTTO_5_35.productId) {
            listOf(DatasetSnapshotScope.ALL_SESSIONS)
        } else {
            listOf(model.trainingScope)
        }
        if (requiredSlots.isEmpty() ||
            requiredSlots.any { required ->
                productSlots.singleOrNull { it.drawSlot == required } == null
            }
        ) {
            return entry(
                AutomaticFeatureDatasetPreparationStatus.WAITING_HISTORY,
                reason = "Automatic history audit does not contain the required product-wide draw-ID sequence."
            )
        }
        val relevant = requiredSlots.map { required ->
            productSlots.single { it.drawSlot == required }
        }
        val notReady = relevant.firstOrNull { !it.automaticTrainingEligible }
        if (notReady != null) {
            return entry(
                AutomaticFeatureDatasetPreparationStatus.WAITING_HISTORY,
                reason = "${notReady.drawSlot}: ${notReady.automaticTrainingReadinessReason}"
            )
        }
        val fingerprints = relevant.mapNotNull { it.automaticTrainingHistoryFingerprint }.distinct()
        if (fingerprints.size != 1 ||
            relevant.any { it.automaticTrainingHistoryFingerprint == null }
        ) {
            return entry(
                AutomaticFeatureDatasetPreparationStatus.REJECTED,
                reason = "Eligible product history does not expose one exact immutable history fingerprint."
            )
        }
        val expectedFingerprint = fingerprints.single()
        val throughDrawId = relevant.single().lastDrawId
            ?: return entry(
                AutomaticFeatureDatasetPreparationStatus.WAITING_HISTORY,
                reason = "The canonical ID sequence has no verified upper draw-ID boundary."
            )
        val cutoffAt = coverage.auditedAt.truncatedTo(ChronoUnit.MILLIS)

        // A valid matching artifact is idempotent. Corrupt matching artifacts
        // are not silently overwritten or treated as successful preparation.
        val matchingArtifacts = artifactStore.listArtifactIds().distinct().sorted().mapNotNull { id ->
            artifactStore.read(id)?.takeIf { artifact ->
                artifact.productId == model.productId &&
                    artifact.drawSlot == model.trainingScope &&
                    artifact.featureSchemaVersion == model.schema.schemaVersion &&
                    artifact.semanticCatalogId == model.catalog.catalogId &&
                    artifact.sourceHistoryFingerprint == expectedFingerprint
            }
        }
        if (matchingArtifacts.size > 1) {
            return entry(
                AutomaticFeatureDatasetPreparationStatus.REJECTED,
                reason = "Multiple Feature Artifacts match the same model/schema/history lineage; duplicate state requires reconciliation."
            )
        }
        matchingArtifacts.singleOrNull()?.let { artifact ->
            if (FeatureArtifactCodec.validate(artifact) != null) {
                return entry(
                    AutomaticFeatureDatasetPreparationStatus.REJECTED,
                    artifactId = artifact.artifactId,
                    reason = "Matching Feature Artifact failed content integrity validation."
                )
            }
            val readBack = featureDatasetReader.execute(
                ReadValidatedFeatureDatasetRequest(
                    artifactId = artifact.artifactId,
                    expectedProductId = model.productId,
                    expectedSchemaId = model.schema.schemaId,
                    expectedCatalogId = model.catalog.catalogId
                )
            )
            if (readBack !is ReadValidatedFeatureDatasetResult.VALID ||
                readBack.artifact.sourceHistoryFingerprint != expectedFingerprint
            ) {
                val reason = (readBack as? ReadValidatedFeatureDatasetResult.REJECTED)?.reason
                    ?: "Matching Feature Artifact did not retain the expected history lineage."
                return entry(
                    AutomaticFeatureDatasetPreparationStatus.REJECTED,
                    artifactId = artifact.artifactId,
                    reason = reason
                )
            }
            return entry(
                AutomaticFeatureDatasetPreparationStatus.ALREADY_CURRENT,
                artifactId = artifact.artifactId
            )
        }

        val snapshotResult = snapshotCreator.execute(
            CreateDatasetSnapshotRequest(
                productId = model.productId,
                cutoffAt = cutoffAt,
                drawSlot = model.trainingScope,
                throughDrawId = throughDrawId
            )
        )
        if (snapshotResult !is DatasetSnapshotCreateResult.CREATED) {
            return entry(
                AutomaticFeatureDatasetPreparationStatus.REJECTED,
                reason = (snapshotResult as DatasetSnapshotCreateResult.REJECTED).reason
            )
        }
        val snapshot = snapshotResult.snapshot
        if (snapshot.historyFingerprint != expectedFingerprint ||
            snapshot.productId != model.productId ||
            snapshot.poolId != model.poolId ||
            snapshot.drawSlot != model.trainingScope
        ) {
            return entry(
                AutomaticFeatureDatasetPreparationStatus.REJECTED,
                reason = "Canonical history changed between readiness audit and snapshot creation; retry after the next successful sync."
            )
        }

        return when (
            val result = buildPersistFeatureDataset.execute(
                BuildPersistFeatureDatasetRequest(
                    snapshotId = snapshot.snapshotId,
                    schema = model.schema,
                    catalog = model.catalog,
                    calculators = calculatorsProvider(),
                    buildMode = FeatureDatasetBuildMode.AUTOMATIC_AFTER_HISTORY_GATE
                )
            )
        ) {
            is BuildPersistFeatureDatasetResult.BUILT -> entry(
                AutomaticFeatureDatasetPreparationStatus.BUILT,
                artifactId = result.artifactId
            )
            is BuildPersistFeatureDatasetResult.REJECTED -> entry(
                AutomaticFeatureDatasetPreparationStatus.REJECTED,
                reason = result.reason
            )
        }
    }
}
