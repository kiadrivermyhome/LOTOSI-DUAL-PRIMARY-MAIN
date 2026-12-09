package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class CreateSnapshotAndBuildFeatureDatasetUseCaseTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun sha(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun snapshot(): DatasetSnapshot {
        val product = LotteryProduct.MEGA_6_45
        val slot = product.drawSlots.single()
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val dates = generateSequence(LocalDate.of(2025, 12, 1)) { it.plusDays(1) }
            .takeWhile { !it.isAfter(LocalDate.of(2026, 12, 7)) }
            .filter { product.isScheduled(it.dayOfWeek, slot.slotId) }
            .toList()
        val draws = dates.mapIndexed { index, date ->
            val id = "p3-3-draw-" + (index + 1)
            DatasetSnapshotDraw(
                identity = DrawIdentity(
                    product.productId,
                    id,
                    date.atTime(slot.windowStart).atZone(zone).toInstant(),
                    slot.slotId
                ),
                payload = LotteryResultPayload.NumberDraw(
                    product.productId,
                    ((index % 7) * 6 + 1..(index % 7) * 6 + 6).map(Int::toString)
                ),
                evidenceRecordIdsBySource = mapOf(
                    "XSKT_COM_VN" to sha("xskt:" + id),
                    "MINH_CHINH" to sha("minhchinh:" + id)
                )
            )
        }
        return DatasetSnapshotCodec.create(
            productId = product.productId,
            poolId = requireNotNull(LotteryDataPool.forProduct(product.productId)).poolId,
            drawSlot = slot.slotId,
            cutoffAt = draws.last().identity.drawAt.atZone(zone).toLocalDate()
                .atTime(23, 59).atZone(zone).toInstant(),
            draws = draws
        )
    }

    private class MemorySnapshotStore : DatasetSnapshotStore {
        private val values = linkedMapOf<String, DatasetSnapshot>()
        override fun save(snapshot: DatasetSnapshot): DatasetSnapshotWriteResult {
            val existing = values[snapshot.snapshotId]
            if (existing != null) {
                return if (existing == snapshot) DatasetSnapshotWriteResult.ALREADY_IDENTICAL
                else DatasetSnapshotWriteResult.REJECTED("Snapshot identity conflict.")
            }
            values[snapshot.snapshotId] = snapshot
            return DatasetSnapshotWriteResult.INSERTED
        }
        override fun read(snapshotId: String): DatasetSnapshot? = values[snapshotId]
    }

    private class FakeSnapshotCreator(
        private val snapshot: DatasetSnapshot,
        private val store: DatasetSnapshotStore
    ) : DatasetSnapshotCreator {
        var request: CreateDatasetSnapshotRequest? = null
        override fun execute(request: CreateDatasetSnapshotRequest): DatasetSnapshotCreateResult {
            this.request = request
            val saved = store.save(snapshot)
            if (saved is DatasetSnapshotWriteResult.REJECTED) {
                return DatasetSnapshotCreateResult.REJECTED(saved.reason)
            }
            return DatasetSnapshotCreateResult.CREATED(snapshot, saved)
        }
    }

    private data class Fixture(
        val snapshot: DatasetSnapshot,
        val schema: FeatureSchemaDefinition,
        val catalog: FeatureSemanticCatalog,
        val creator: FakeSnapshotCreator,
        val artifactStore: com.lotosi.app.data.FileFeatureArtifactRepository,
        val reader: ReadValidatedFeatureDatasetUseCase,
        val useCase: CreateSnapshotAndBuildFeatureDatasetUseCase
    )

    private fun fixture(status: FeatureDefinitionApproval): Fixture {
        val source = snapshot()
        val snapshotStore = MemorySnapshotStore()
        val creator = FakeSnapshotCreator(source, snapshotStore)
        val schema = FeatureSchemaCodec.create(
            productId = source.productId,
            poolId = source.poolId,
            drawSlot = source.drawSlot,
            schemaVersion = "p3-3-e2e-test-v1",
            fields = listOf(FeatureFieldDefinition("feature.frequency"))
        )
        val approved = status == FeatureDefinitionApproval.APPROVED
        val definition = FeatureSemanticDefinition(
            fieldId = "feature.frequency",
            displayName = "Test frequency",
            description = "Isolated P3.3 integration-test feature; not a production approval.",
            formulaId = "test.p3.frequency",
            formulaVersion = "1.0.0",
            formulaExpression = "count prior validated input draws",
            valueType = FeatureSemanticValueType.FLOAT64,
            unit = "draws",
            sourcePolicy = FeatureSemanticSourcePolicy.VERIFIED_CANONICAL_SNAPSHOT_DRAWS,
            lookback = FeatureLookbackWindow.DrawCount(1),
            cutoffPolicy = FeatureCutoffPolicy.SOURCE_DRAWS_NOT_AFTER_FEATURE_CUTOFF_AND_STRICTLY_BEFORE_TARGET,
            missingValuePolicy = FeatureMissingValuePolicy.REJECT_SAMPLE,
            minimumInclusive = 0.0,
            approvalStatus = status,
            approvalReference = if (approved) "P3-3-TEST-ONLY" else null,
            approvedBy = if (approved) "p3-3-test-fixture" else null,
            approvedAt = if (approved) Instant.parse("2026-12-07T00:00:00Z") else null
        )
        val catalog = FeatureSemanticCatalogCodec.create(
            schema,
            "p3-3-e2e-test-catalog-v1",
            listOf(definition)
        )
        val calculator = object : FeatureValueCalculator {
            override val formulaId = "test.p3.frequency"
            override val formulaVersion = "1.0.0"
            override fun calculate(
                definition: FeatureSemanticDefinition,
                context: FeatureCalculationContext
            ): Double = context.inputDraws.size.toDouble()
        }
        val artifactStore = com.lotosi.app.data.FileFeatureArtifactRepository(
            temporaryFolder.newFolder("p3-3-artifacts-" + status.name.lowercase())
        )
        val writer = CreateValidatedFeatureArtifactUseCase(snapshotStore, artifactStore)
        val reader = ReadValidatedFeatureDatasetUseCase(snapshotStore, artifactStore)
        val buildPersist = BuildPersistFeatureDatasetUseCase(
            snapshotStore,
            DeterministicFeatureDatasetBuilder(ZoneId.of("Asia/Ho_Chi_Minh")),
            writer,
            reader
        )
        val useCase = CreateSnapshotAndBuildFeatureDatasetUseCase(creator, buildPersist)
        return Fixture(source, schema, catalog, creator, artifactStore, reader, useCase)
    }

    @Test
    fun snapshotBuilderArtifactAndValidatedReaderCompleteTheP33Path() {
        val fixture = fixture(FeatureDefinitionApproval.APPROVED)
        val result = fixture.useCase.execute(
            CreateSnapshotAndBuildFeatureDatasetRequest(
                productId = fixture.snapshot.productId,
                cutoffAt = fixture.snapshot.cutoffAt,
                drawSlot = fixture.snapshot.drawSlot,
                schema = fixture.schema,
                catalog = fixture.catalog,
                calculators = listOf(object : FeatureValueCalculator {
                    override val formulaId = "test.p3.frequency"
                    override val formulaVersion = "1.0.0"
                    override fun calculate(
                        definition: FeatureSemanticDefinition,
                        context: FeatureCalculationContext
                    ) = context.inputDraws.size.toDouble()
                })
            )
        )

        assertTrue("Expected P3.3 BUILT but got " + result, result is CreateSnapshotAndBuildFeatureDatasetResult.BUILT)
        val built = result as CreateSnapshotAndBuildFeatureDatasetResult.BUILT
        assertEquals(fixture.snapshot.snapshotId, built.snapshotId)
        assertTrue(built.sampleCount > 0)
        assertEquals(1, built.skippedTargets.size)
        val readBack = fixture.reader.execute(
            ReadValidatedFeatureDatasetRequest(
                artifactId = built.artifactId,
                expectedProductId = fixture.snapshot.productId,
                expectedSchemaId = fixture.schema.schemaId
            )
        )
        assertTrue("Expected validated read-back but got " + readBack, readBack is ReadValidatedFeatureDatasetResult.VALID)
        assertEquals(built.datasetId, (readBack as ReadValidatedFeatureDatasetResult.VALID).dataset.datasetId)
        assertEquals(listOf(built.artifactId), fixture.artifactStore.listArtifactIds())
        assertEquals(fixture.snapshot.productId, fixture.creator.request?.productId)
    }

    @Test
    fun draftCatalogFailsClosedAndWritesNoFeatureArtifact() {
        val fixture = fixture(FeatureDefinitionApproval.DRAFT)
        val calculator = object : FeatureValueCalculator {
            override val formulaId = "test.p3.frequency"
            override val formulaVersion = "1.0.0"
            override fun calculate(
                definition: FeatureSemanticDefinition,
                context: FeatureCalculationContext
            ) = context.inputDraws.size.toDouble()
        }
        val result = fixture.useCase.execute(
            CreateSnapshotAndBuildFeatureDatasetRequest(
                productId = fixture.snapshot.productId,
                cutoffAt = fixture.snapshot.cutoffAt,
                drawSlot = fixture.snapshot.drawSlot,
                schema = fixture.schema,
                catalog = fixture.catalog,
                calculators = listOf(calculator)
            )
        )

        assertTrue(result is CreateSnapshotAndBuildFeatureDatasetResult.REJECTED)
        assertTrue(fixture.artifactStore.listArtifactIds().isEmpty())
    }
}
