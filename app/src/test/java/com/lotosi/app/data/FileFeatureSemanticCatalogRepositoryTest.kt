package com.lotosi.app.data

import com.lotosi.app.domain.FeatureDefinitionApproval
import com.lotosi.app.domain.FeatureFieldDefinition
import com.lotosi.app.domain.FeatureLookbackWindow
import com.lotosi.app.domain.FeatureSemanticCatalogCodec
import com.lotosi.app.domain.FeatureSemanticCatalogWriteResult
import com.lotosi.app.domain.FeatureSemanticDefinition
import com.lotosi.app.domain.FeatureSemanticSourcePolicy
import com.lotosi.app.domain.FeatureSemanticValueType
import com.lotosi.app.domain.FeatureCutoffPolicy
import com.lotosi.app.domain.FeatureMissingValuePolicy
import com.lotosi.app.domain.FeatureSchemaCodec
import com.lotosi.app.domain.LotteryDataPool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileFeatureSemanticCatalogRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val schema = FeatureSchemaCodec.create(
        productId = "MEGA_6_45",
        poolId = LotteryDataPool.MEGA_POOL.poolId,
        drawSlot = "EVENING",
        schemaVersion = "catalog-storage-v1",
        fields = listOf(
            FeatureFieldDefinition("feature.alpha"),
            FeatureFieldDefinition("feature.beta")
        )
    )

    private fun catalog() = FeatureSemanticCatalogCodec.create(
        schema,
        "semantic-catalog-v1",
        listOf(
            definition("feature.alpha"),
            definition("feature.beta")
        )
    )

    private fun definition(fieldId: String) = FeatureSemanticDefinition(
        fieldId = fieldId,
        displayName = "Draft " + fieldId,
        description = "Metadata-only draft; no production formula is approved.",
        formulaId = "unapproved." + fieldId.replace('.', '-'),
        formulaVersion = "draft-v1",
        formulaExpression = "UNAPPROVED_METADATA_ONLY",
        valueType = FeatureSemanticValueType.FLOAT64,
        unit = "unitless",
        sourcePolicy = FeatureSemanticSourcePolicy.VERIFIED_CANONICAL_SNAPSHOT_DRAWS,
        lookback = FeatureLookbackWindow.DrawCount(3),
        cutoffPolicy = FeatureCutoffPolicy.SOURCE_DRAWS_NOT_AFTER_FEATURE_CUTOFF_AND_STRICTLY_BEFORE_TARGET,
        missingValuePolicy = FeatureMissingValuePolicy.REJECT_SAMPLE,
        approvalStatus = FeatureDefinitionApproval.DRAFT
    )

    @Test
    fun appendReadBackAndReplayAreContentAddressedAndIdempotent() {
        val directory = temporaryFolder.newFolder("semantic-catalogs")
        val repository = FileFeatureSemanticCatalogRepository(directory)
        val expected = catalog()

        assertEquals(
            FeatureSemanticCatalogWriteResult.INSERTED,
            repository.append(schema, expected)
        )
        val restored = repository.read(schema, expected.catalogId)
        assertEquals(expected.catalogId, restored?.catalogId)
        assertEquals(expected.definitions, restored?.definitions)
        assertEquals(
            FeatureSemanticCatalogWriteResult.ALREADY_IDENTICAL,
            repository.append(schema, expected)
        )
        assertEquals(listOf(expected.catalogId), repository.listCatalogIds())
    }

    @Test
    fun corruptCatalogCannotBeReadOrOverwritten() {
        val directory = temporaryFolder.newFolder("corrupt-semantic-catalogs")
        val repository = FileFeatureSemanticCatalogRepository(directory)
        val expected = catalog()
        assertEquals(
            FeatureSemanticCatalogWriteResult.INSERTED,
            repository.append(schema, expected)
        )

        java.io.File(directory, expected.catalogId + ".catalog").writeBytes(byteArrayOf(0, 1, 2))
        assertNull(repository.read(schema, expected.catalogId))
        assertTrue(
            repository.append(schema, expected) is FeatureSemanticCatalogWriteResult.REJECTED
        )
    }

    @Test
    fun catalogBoundToAnotherSchemaCannotBeReadThroughThisSchema() {
        val directory = temporaryFolder.newFolder("schema-bound-semantic-catalogs")
        val repository = FileFeatureSemanticCatalogRepository(directory)
        val expected = catalog()
        assertEquals(
            FeatureSemanticCatalogWriteResult.INSERTED,
            repository.append(schema, expected)
        )

        val otherSchema = FeatureSchemaCodec.create(
            productId = "POWER_6_55",
            poolId = LotteryDataPool.POWER_POOL.poolId,
            drawSlot = "EVENING",
            schemaVersion = "catalog-storage-v1",
            fields = schema.fields
        )
        assertNull(repository.read(otherSchema, expected.catalogId))
    }
}
