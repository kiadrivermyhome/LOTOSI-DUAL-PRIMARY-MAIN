package com.lotosi.app.domain

import com.lotosi.app.data.FileFeatureArtifactRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class BuildPersistFeatureDatasetUseCaseTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")

    private fun snapshot(drawCount: Int = 161, omitIndex: Int? = null): DatasetSnapshot {
        val cutoffAt = Instant.parse("2026-12-04T11:00:00Z")
        val product = LotteryProduct.MEGA_6_45
        val slot = product.drawSlots.single()
        val draws = (0 until drawCount).filter { it != omitIndex }.map { index ->
            val id = (1430 + index).toString().padStart(5, '0')
            val numbers = if (index % 2 == 0) listOf("1", "2", "3", "4", "5", "6")
            else listOf("7", "8", "9", "10", "11", "12")
            // Source timestamps deliberately do not define ordering or the window.
            val daysBefore = ((index * 7) % 90) + 1
            draw(
                id,
                cutoffAt.minusSeconds(daysBefore * 24L * 60L * 60L).plusSeconds(index.toLong()),
                numbers
            )
        }
        return DatasetSnapshotCodec.create(
            productId = product.productId,
            poolId = LotteryDataPool.MEGA_POOL.poolId,
            drawSlot = slot.slotId,
            cutoffAt = cutoffAt,
            draws = draws
        )
    }

    private fun draw(id: String, at: Instant, numbers: List<String>) =
        DatasetSnapshotDraw(
            identity = DrawIdentity("MEGA_6_45", id, at, "EVENING"),
            payload = LotteryResultPayload.NumberDraw("MEGA_6_45", numbers),
            evidenceRecordIdsBySource = mapOf(
                "XSKT_COM_VN" to sha("XSKT:" + id),
                "MINH_CHINH" to sha("MINH_CHINH:" + id)
            )
        )

    private fun sha(value: String) = java.security.MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun schema() = FeatureSchemaCodec.create(
        productId = "MEGA_6_45",
        poolId = LotteryDataPool.MEGA_POOL.poolId,
        drawSlot = "EVENING",
        schemaVersion = "test-feature-v1",
        fields = listOf(
            FeatureFieldDefinition("feature.alpha"),
            FeatureFieldDefinition("feature.beta")
        )
    )

    private fun catalog(schema: FeatureSchemaDefinition) =
        FeatureSemanticCatalogCodec.create(
            schema,
            "test-semantic-v1",
            listOf(definition("feature.alpha", "test.alpha"), definition("feature.beta", "test.beta"))
        )

    private fun definition(fieldId: String, formulaId: String) = FeatureSemanticDefinition(
        fieldId = fieldId,
        displayName = fieldId,
        description = "Test-only approved formula contract.",
        formulaId = formulaId,
        formulaVersion = "test-v1",
        formulaExpression = "TEST_ONLY",
        valueType = FeatureSemanticValueType.FLOAT64,
        unit = "unitless",
        sourcePolicy = FeatureSemanticSourcePolicy.VERIFIED_CANONICAL_SNAPSHOT_DRAWS,
        lookback = FeatureLookbackWindow.DrawCount(1),
        cutoffPolicy = FeatureCutoffPolicy.SOURCE_DRAW_IDS_STRICTLY_BEFORE_TARGET,
        missingValuePolicy = FeatureMissingValuePolicy.REJECT_SAMPLE,
        approvalStatus = FeatureDefinitionApproval.APPROVED,
        approvalReference = "TEST-ONLY-" + fieldId,
        approvedBy = "isolated-test",
        approvedAt = Instant.parse("2026-12-05T10:00:00Z")
    )

    private class CountingCalculator(
        override val formulaId: String,
        private val calls: (() -> Double)? = null
    ) : FeatureValueCalculator {
        override val formulaVersion = "test-v1"

        override fun calculate(
            definition: FeatureSemanticDefinition,
            context: FeatureCalculationContext
        ): Double = calls?.invoke() ?: context.inputDraws.size.toDouble()
    }

    private fun calculators(
        first: FeatureValueCalculator = CountingCalculator("test.alpha"),
        second: FeatureValueCalculator = CountingCalculator("test.beta")
    ) = listOf(first, second)

    private class MemorySnapshotStore(
        private val value: DatasetSnapshot
    ) : DatasetSnapshotStore {
        override fun save(snapshot: DatasetSnapshot) = DatasetSnapshotWriteResult.INSERTED
        override fun read(snapshotId: String) = value.takeIf { it.snapshotId == snapshotId }
    }

    private fun workflow(
        source: DatasetSnapshot,
        builder: DeterministicFeatureDatasetBuilder,
        artifacts: FileFeatureArtifactRepository
    ): BuildPersistFeatureDatasetUseCase {
        val snapshots = MemorySnapshotStore(source)
        val writer = CreateValidatedFeatureArtifactUseCase(snapshots, artifacts)
        val reader = ReadValidatedFeatureDatasetUseCase(snapshots, artifacts)
        return BuildPersistFeatureDatasetUseCase(snapshots, builder, writer, reader)
    }

    @Test
    fun snapshotToBuilderToArtifactRepositoryToValidatedReaderPassesReadBack() {
        val source = snapshot()
        val schema = schema()
        val catalog = catalog(schema)
        val repository = FileFeatureArtifactRepository(
            temporaryFolder.newFolder("feature-workflow")
        )
        val useCase = workflow(
            source,
            DeterministicFeatureDatasetBuilder(zone),
            repository
        )

        val result = useCase.execute(
            BuildPersistFeatureDatasetRequest(
                source.snapshotId,
                schema,
                catalog,
                calculators()
            )
        )
        assertTrue(result is BuildPersistFeatureDatasetResult.BUILT)
        val built = result as BuildPersistFeatureDatasetResult.BUILT
        assertEquals(source.snapshotId, built.snapshotId)
        assertEquals(source.draws.size - 1, built.sampleCount)
        assertEquals(1, repository.listArtifactIds().size)

        val persisted = ReadValidatedFeatureDatasetUseCase(
            MemorySnapshotStore(source),
            repository
        ).execute(
            ReadValidatedFeatureDatasetRequest(
                built.artifactId,
                source.productId,
                schema.schemaId
            )
        )
        assertTrue(persisted is ReadValidatedFeatureDatasetResult.VALID)
    }

    @Test
    fun missingNaturalDrawIDBlocksAutomaticFeatureBuildBeforeArtifactPersistence() {
        val source = snapshot(drawCount = 161, omitIndex = 50)
        val repository = FileFeatureArtifactRepository(
            temporaryFolder.newFolder("missing-id-feature-workflow")
        )
        val model = StandardFeatureModelCatalogRegistry.models.single {
            it.productId == LotteryProduct.MEGA_6_45.productId &&
                it.featureScope == "NUMBER_CHANNELS"
        }
        val result = workflow(
            source,
            DeterministicFeatureDatasetBuilder(zone),
            repository
        ).execute(
            BuildPersistFeatureDatasetRequest(
                source.snapshotId,
                model.schema,
                model.catalog,
                StandardFeatureModelCatalogRegistry.calculators,
                buildMode = FeatureDatasetBuildMode.AUTOMATIC_AFTER_HISTORY_GATE
            )
        )

        assertTrue(result is BuildPersistFeatureDatasetResult.REJECTED)
        assertTrue((result as BuildPersistFeatureDatasetResult.REJECTED).reason.contains("missing"))
        assertTrue(repository.listArtifactIds().isEmpty())
    }

    @Test
    fun exactRegisteredDraftCatalogBuildsAutomaticallyAfterNaturalIDSequenceGate() {
        val source = snapshot()
        val model = StandardFeatureModelCatalogRegistry.models.single {
            it.productId == LotteryProduct.MEGA_6_45.productId &&
                it.featureScope == "NUMBER_CHANNELS"
        }
        assertTrue(model.catalog.definitions.all {
            it.approvalStatus == FeatureDefinitionApproval.DRAFT
        })
        val repository = FileFeatureArtifactRepository(
            temporaryFolder.newFolder("automatic-draft-feature-workflow")
        )
        val result = workflow(
            source,
            DeterministicFeatureDatasetBuilder(zone),
            repository
        ).execute(
            BuildPersistFeatureDatasetRequest(
                snapshotId = source.snapshotId,
                schema = model.schema,
                catalog = model.catalog,
                calculators = StandardFeatureModelCatalogRegistry.calculators,
                buildMode = FeatureDatasetBuildMode.AUTOMATIC_AFTER_HISTORY_GATE
            )
        )
        assertTrue(
            (result as? BuildPersistFeatureDatasetResult.REJECTED)?.reason ?: "build did not complete",
            result is BuildPersistFeatureDatasetResult.BUILT
        )
        assertEquals(1, repository.listArtifactIds().size)
    }

    @Test
    fun nonDeterministicCalculatorIsBlockedBeforeArtifactPersistence() {
        val source = snapshot()
        val schema = schema()
        val catalog = catalog(schema)
        val repository = FileFeatureArtifactRepository(
            temporaryFolder.newFolder("nondeterministic-feature-workflow")
        )
        var counter = 0
        val changing = object : FeatureValueCalculator {
            override val formulaId = "test.alpha"
            override val formulaVersion = "test-v1"
            override fun calculate(
                definition: FeatureSemanticDefinition,
                context: FeatureCalculationContext
            ) = (++counter).toDouble()
        }
        val result = workflow(
            source,
            DeterministicFeatureDatasetBuilder(zone),
            repository
        ).execute(
            BuildPersistFeatureDatasetRequest(
                source.snapshotId,
                schema,
                catalog,
                calculators(changing, CountingCalculator("test.beta"))
            )
        )

        assertTrue(result is BuildPersistFeatureDatasetResult.REJECTED)
        assertTrue(repository.listArtifactIds().isEmpty())
    }

    @Test
    fun draftCatalogAndMissingCalculatorFailClosed() {
        val source = snapshot()
        val schema = schema()
        val draft = FeatureSemanticCatalogCodec.create(
            schema,
            "test-draft-v1",
            listOf(
                definition("feature.alpha", "test.alpha").copy(
                    approvalStatus = FeatureDefinitionApproval.DRAFT,
                    approvalReference = null,
                    approvedBy = null,
                    approvedAt = null
                ),
                definition("feature.beta", "test.beta").copy(
                    approvalStatus = FeatureDefinitionApproval.DRAFT,
                    approvalReference = null,
                    approvedBy = null,
                    approvedAt = null
                )
            )
        )
        val repository = FileFeatureArtifactRepository(
            temporaryFolder.newFolder("blocked-feature-workflow")
        )
        val useCase = workflow(source, DeterministicFeatureDatasetBuilder(zone), repository)

        val draftResult = useCase.execute(
            BuildPersistFeatureDatasetRequest(
                source.snapshotId, schema, draft, calculators()
            )
        )
        assertTrue(draftResult is BuildPersistFeatureDatasetResult.REJECTED)

        val missingCalculator = useCase.execute(
            BuildPersistFeatureDatasetRequest(
                source.snapshotId,
                schema,
                catalog(schema),
                listOf(CountingCalculator("test.alpha"))
            )
        )
        assertTrue(missingCalculator is BuildPersistFeatureDatasetResult.REJECTED)
        assertTrue(repository.listArtifactIds().isEmpty())
    }
}
