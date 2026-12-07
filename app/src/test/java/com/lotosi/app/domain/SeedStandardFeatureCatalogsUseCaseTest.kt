package com.lotosi.app.domain

import com.lotosi.app.data.FileFeatureSemanticCatalogRepository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class SeedStandardFeatureCatalogsUseCaseTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()


    @Test
    fun persistsAllSevenStandardCatalogsAsImmutableFilesInFeatureCatalogDirectory() {
        val directory = temporaryFolder.newFolder("feature-catalog")
        val repository = FileFeatureSemanticCatalogRepository(directory)
        val models = StandardFeatureModelCatalogRegistry.models

        val first = SeedStandardFeatureCatalogsUseCase(repository) { models }.execute()

        assertEquals(7, first.catalogCount)
        assertEquals(7, first.insertedCount)
        assertEquals(0, first.alreadyIdenticalCount)
        assertTrue(first.rejections.isEmpty())
        assertEquals(7, repository.listCatalogIds().size)
        assertEquals(
            7,
            directory.listFiles { file -> file.isFile && file.name.endsWith(".catalog") }?.size
        )
        assertEquals(18_612, models.sumOf { it.catalog.definitions.size })

        models.forEach { model ->
            val restored = repository.read(model.schema, model.catalog.catalogId)
            assertEquals(model.catalog.catalogId, restored?.catalogId)
            assertEquals(model.catalog.definitions, restored?.definitions)
        }

        val replay = SeedStandardFeatureCatalogsUseCase(repository) { models }.execute()
        assertEquals(0, replay.insertedCount)
        assertEquals(7, replay.alreadyIdenticalCount)
        assertTrue(replay.rejections.isEmpty())
        assertEquals(7, directory.listFiles { file -> file.isFile && file.name.endsWith(".catalog") }?.size)
    }

    private fun model(): StandardFeatureModelCatalog {
        val schema = FeatureSchemaCodec.create(
            productId = LotteryProduct.MEGA_6_45.productId,
            poolId = LotteryDataPool.MEGA_POOL.poolId,
            drawSlot = "EVENING",
            schemaVersion = "seed-test-v1",
            fields = listOf(FeatureFieldDefinition("MAIN.01.FREQUENCY.3M"))
        )
        val catalog = FeatureSemanticCatalogCodec.create(
            schema = schema,
            catalogVersion = "seed-test-catalog-v1",
            definitions = listOf(
                FeatureSemanticDefinition(
                    fieldId = "MAIN.01.FREQUENCY.3M",
                    displayName = "Main 01 frequency",
                    description = "Test-only DRAFT frequency definition.",
                    formulaId = "test.frequency",
                    formulaVersion = "1.0.0",
                    formulaExpression = "count exact appearances in prior draws",
                    valueType = FeatureSemanticValueType.FLOAT64,
                    unit = "occurrences",
                    sourcePolicy = FeatureSemanticSourcePolicy.VERIFIED_CANONICAL_SNAPSHOT_DRAWS,
                    lookback = FeatureLookbackWindow.CalendarDuration(
                        3, FeatureLookbackDurationUnit.MONTHS
                    ),
                    cutoffPolicy = FeatureCutoffPolicy.SOURCE_DRAWS_NOT_AFTER_FEATURE_CUTOFF_AND_STRICTLY_BEFORE_TARGET,
                    missingValuePolicy = FeatureMissingValuePolicy.REJECT_SAMPLE
                )
            )
        )
        return StandardFeatureModelCatalog(
            productId = schema.productId,
            poolId = schema.poolId,
            trainingScope = schema.drawSlot,
            featureScope = "NUMBER_CHANNELS",
            schema = schema,
            catalog = catalog
        )
    }

    @Test
    fun catalogDefinitionsAreNotMaterializedUntilExplicitSeedExecution() {
        val model = model()
        val store = MemoryCatalogStore()
        var supplierCalls = 0
        val useCase = SeedStandardFeatureCatalogsUseCase(store) {
            supplierCalls++
            listOf(model)
        }

        assertEquals(0, supplierCalls)
        assertEquals(0, store.appendCount)

        val first = useCase.execute()
        assertEquals(1, supplierCalls)
        assertEquals(1, first.catalogCount)
        assertEquals(1, first.insertedCount)
        assertEquals(0, first.alreadyIdenticalCount)
        assertTrue(first.rejections.isEmpty())

        val second = useCase.execute()
        assertEquals(2, supplierCalls)
        assertEquals(0, second.insertedCount)
        assertEquals(1, second.alreadyIdenticalCount)
        assertTrue(second.rejections.isEmpty())
        assertEquals(2, store.appendCount)
    }

    @Test
    fun bootstrapRejectsApprovedCatalogInsteadOfIssuingApprovalEvidence() {
        val model = model()
        val approvedDefinition = model.catalog.definitions.single().copy(
            approvalStatus = FeatureDefinitionApproval.APPROVED,
            approvalReference = "TEST-REFERENCE",
            approvedBy = "test-reviewer",
            approvedAt = java.time.Instant.parse("2026-12-01T00:00:00Z")
        )
        val approvedCatalog = FeatureSemanticCatalogCodec.create(
            model.schema, "approved-seed-test-v1", listOf(approvedDefinition)
        )
        val approvedModel = model.copy(catalog = approvedCatalog)
        val store = MemoryCatalogStore()

        val result = SeedStandardFeatureCatalogsUseCase(store) { listOf(approvedModel) }.execute()

        assertEquals(0, result.insertedCount)
        assertEquals(1, result.rejections.size)
        assertTrue(result.rejections.single().reason.contains("only DRAFT"))
        assertEquals(0, store.appendCount)
    }

    private class MemoryCatalogStore : FeatureSemanticCatalogStore {
        private val values = linkedMapOf<String, FeatureSemanticCatalog>()
        var appendCount = 0
            private set

        override fun append(
            schema: FeatureSchemaDefinition,
            catalog: FeatureSemanticCatalog
        ): FeatureSemanticCatalogWriteResult {
            appendCount++
            val existing = values[catalog.catalogId]
            if (existing != null) {
                return if (existing.catalogId == catalog.catalogId) FeatureSemanticCatalogWriteResult.ALREADY_IDENTICAL
                else FeatureSemanticCatalogWriteResult.REJECTED("Catalog identity conflict.")
            }
            values[catalog.catalogId] = catalog
            return FeatureSemanticCatalogWriteResult.INSERTED
        }

        override fun read(
            schema: FeatureSchemaDefinition,
            catalogId: String
        ): FeatureSemanticCatalog? =
            values[catalogId]?.takeIf { it.schemaId == schema.schemaId }

        override fun listCatalogIds(): List<String> = values.keys.sorted()
    }
}
