package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class PrepareAutomaticFeatureDatasetsUseCaseTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")

    private fun sha(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun megaSnapshot(): DatasetSnapshot {
        val cutoffAt = Instant.parse("2026-12-04T11:00:00Z")
        val cutoffDate = cutoffAt.atZone(zone).toLocalDate()
        val product = LotteryProduct.MEGA_6_45
        val slot = product.drawSlots.single()
        val firstDate = cutoffDate.minusDays(199)
        // Every date here is only a fixture timestamp; the ID chain is the
        // completeness contract and deliberately crosses all weekdays.
        val dates = (0 until 200).map { firstDate.plusDays(it.toLong()) }
        val draws = dates.mapIndexed { index, date ->
            val numbers = if (index % 2 == 0) listOf("1", "2", "3", "4", "5", "6")
            else listOf("7", "8", "9", "10", "11", "12")
            val drawId = (1594 + index).toString().padStart(5, '0')
            DatasetSnapshotDraw(
                identity = DrawIdentity(
                    product.productId,
                    drawId,
                    date.atTime(slot.windowStart).atZone(zone).toInstant(),
                    slot.slotId
                ),
                payload = LotteryResultPayload.NumberDraw(product.productId, numbers),
                evidenceRecordIdsBySource = mapOf(
                    "XSKT_COM_VN" to sha("XSKT:$drawId"),
                    "MINH_CHINH" to sha("MINH_CHINH:$drawId")
                )
            )
        }
        return DatasetSnapshotCodec.create(
            productId = product.productId,
            poolId = LotteryDataPool.MEGA_POOL.poolId,
            drawSlot = slot.slotId,
            cutoffAt = cutoffAt,
            draws = draws.takeLast(161)
        )
    }

    private class MemorySnapshotStore(
        private val snapshots: MutableMap<String, DatasetSnapshot> = linkedMapOf()
    ) : DatasetSnapshotStore {
        override fun save(snapshot: DatasetSnapshot): DatasetSnapshotWriteResult {
            val existing = snapshots[snapshot.snapshotId]
            if (existing != null) {
                return if (existing == snapshot) DatasetSnapshotWriteResult.ALREADY_IDENTICAL
                else DatasetSnapshotWriteResult.REJECTED("Conflicting snapshot.")
            }
            snapshots[snapshot.snapshotId] = snapshot
            return DatasetSnapshotWriteResult.INSERTED
        }

        override fun read(snapshotId: String): DatasetSnapshot? = snapshots[snapshotId]
    }

    private class MemoryFeatureArtifactStore : FeatureArtifactStore {
        private val artifacts = linkedMapOf<String, FeatureArtifact>()

        override fun append(artifact: FeatureArtifact): FeatureArtifactWriteResult {
            val old = artifacts[artifact.artifactId]
            if (old != null) {
                return if (old == artifact) FeatureArtifactWriteResult.ALREADY_IDENTICAL
                else FeatureArtifactWriteResult.REJECTED("Conflicting artifact.")
            }
            artifacts[artifact.artifactId] = artifact
            return FeatureArtifactWriteResult.INSERTED
        }

        override fun read(artifactId: String): FeatureArtifact? = artifacts[artifactId]

        override fun listArtifactIds(): List<String> = artifacts.keys.toList()
    }

    private class StaticSnapshotCreator(
        private val snapshot: DatasetSnapshot
    ) : DatasetSnapshotCreator {
        var callCount: Int = 0

        override fun execute(request: CreateDatasetSnapshotRequest): DatasetSnapshotCreateResult {
            callCount += 1
            if (request.productId != snapshot.productId ||
                request.drawSlot != snapshot.drawSlot
            ) {
                return DatasetSnapshotCreateResult.REJECTED("Unexpected snapshot scope.")
            }
            return DatasetSnapshotCreateResult.CREATED(
                snapshot,
                DatasetSnapshotWriteResult.ALREADY_IDENTICAL
            )
        }
    }

    private fun coverage(
        productId: String,
        drawSlot: String,
        fingerprint: String?,
        ready: Boolean,
        missingIds: List<String> = emptyList()
    ) = CanonicalHistorySlotCoverage(
        productId = productId,
        displayName = productId,
        drawSlot = drawSlot,
        canonicalRecordCount = 120,
        rejectedCanonicalRows = emptyList(),
        firstDrawId = "01594",
        lastDrawId = "01713",
        missingDrawIdCount = missingIds.size.toLong(),
        missingDrawIdPreview = missingIds,
        duplicateDrawIds = emptyList(),
        invalidDrawIds = emptyList(),
        outOfOrderTransitions = emptyList(),
        sequenceComplete = ready,
        sequenceReason = if (ready) "Natural draw-ID sequence passed."
            else "Natural draw-ID sequence is incomplete.",
        automaticTrainingEligible = ready,
        automaticTrainingHistoryFingerprint = fingerprint,
        automaticTrainingReadinessReason = if (ready) "Draw-ID sequence passed."
            else "Draw-ID sequence is incomplete.",
        automaticTrainingObservedDrawCount = 120,
        automaticTrainingRequiredDrawCount = TrainingHistoryWindowPolicy.requiredDrawCount(productId),
        automaticTrainingSequenceComplete = ready
    )

    private fun report(vararg slots: CanonicalHistorySlotCoverage) =
        CanonicalHistoryCoverageReport(
            auditedAt = Instant.parse("2026-12-04T11:00:00Z"),
            totalCanonicalRecordCount = slots.sumOf { it.canonicalRecordCount },
            totalRejectedCanonicalRowCount = slots.sumOf { it.rejectedCanonicalRows.size },
            totalMissingDrawIdCount = slots.sumOf { it.missingDrawIdCount },
            totalDuplicateDrawIdCount = slots.sumOf { it.duplicateDrawIds.size },
            totalInvalidDrawIdCount = slots.sumOf { it.invalidDrawIds.size },
            totalOutOfOrderTransitionCount = slots.sumOf { it.outOfOrderTransitions.size },
            slots = slots.toList()
        )

    @Test
    fun buildsOneRegisteredDraftArtifactAndSkipsItOnTheNextSync() {
        val snapshot = megaSnapshot()
        val model = StandardFeatureModelCatalogRegistry.models.single {
            it.productId == LotteryProduct.MEGA_6_45.productId &&
                it.featureScope == "NUMBER_CHANNELS"
        }
        val snapshots = MemorySnapshotStore().also { it.save(snapshot) }
        val artifacts = MemoryFeatureArtifactStore()
        val reader = ReadValidatedFeatureDatasetUseCase(snapshots, artifacts)
        val builder = DeterministicFeatureDatasetBuilder(zone)
        val buildPersist = BuildPersistFeatureDatasetUseCase(
            snapshots,
            builder,
            CreateValidatedFeatureArtifactUseCase(snapshots, artifacts),
            reader
        )
        val creator = StaticSnapshotCreator(snapshot)
        val useCase = PrepareAutomaticFeatureDatasetsUseCase(
            snapshotCreator = creator,
            buildPersistFeatureDataset = buildPersist,
            artifactStore = artifacts,
            featureDatasetReader = reader,
            modelsProvider = { listOf(model) },
            calculatorsProvider = { StandardFeatureModelCatalogRegistry.calculators }
        )
        val input = report(
            coverage(
                model.productId,
                model.trainingScope,
                snapshot.historyFingerprint,
                ready = true
            )
        )

        val first = useCase.execute(input)
        assertEquals(1, first.builtCount)
        assertEquals(0, first.rejectedCount)
        assertEquals(1, artifacts.listArtifactIds().size)
        assertEquals(1, creator.callCount)

        val second = useCase.execute(input)
        assertEquals(1, second.alreadyCurrentCount)
        assertEquals(0, second.builtCount)
        assertEquals(1, artifacts.listArtifactIds().size)
        assertEquals(1, creator.callCount)
        assertNotNull(artifacts.read(second.entries.single().artifactId!!))
    }

    @Test
    fun lottoUsesOneProductWideSequenceAcrossBothDrawSessions() {
        val model = StandardFeatureModelCatalogRegistry.models.single {
            it.productId == LotteryProduct.LOTTO_5_35.productId &&
                it.featureScope == "NUMBER_CHANNELS"
        }
        val unusedSnapshot = megaSnapshot()
        val creator = StaticSnapshotCreator(unusedSnapshot)
        val emptySnapshots = MemorySnapshotStore()
        val artifacts = MemoryFeatureArtifactStore()
        val reader = ReadValidatedFeatureDatasetUseCase(emptySnapshots, artifacts)
        val builder = DeterministicFeatureDatasetBuilder(zone)
        val useCase = PrepareAutomaticFeatureDatasetsUseCase(
            snapshotCreator = creator,
            buildPersistFeatureDataset = BuildPersistFeatureDatasetUseCase(
                emptySnapshots,
                builder,
                CreateValidatedFeatureArtifactUseCase(emptySnapshots, artifacts),
                reader
            ),
            artifactStore = artifacts,
            featureDatasetReader = reader,
            modelsProvider = { listOf(model) },
            calculatorsProvider = { StandardFeatureModelCatalogRegistry.calculators }
        )

        val result = useCase.execute(
            report(
                coverage(
                    model.productId,
                    DatasetSnapshotScope.ALL_SESSIONS,
                    fingerprint = null,
                    ready = false,
                    missingIds = listOf("01042")
                )
            )
        )
        assertEquals(1, result.waitingHistoryCount)
        assertEquals(0, result.builtCount)
        assertEquals(0, creator.callCount)
        assertTrue(artifacts.listArtifactIds().isEmpty())
    }
}
