package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class FeatureSemanticCatalogTest {
    private val schema = FeatureSchemaCodec.create(
        productId = "MEGA_6_45",
        poolId = LotteryDataPool.MEGA_POOL.poolId,
        drawSlot = "EVENING",
        schemaVersion = "semantic-contract-v1",
        fields = listOf(
            FeatureFieldDefinition("feature.alpha"),
            FeatureFieldDefinition("feature.beta")
        )
    )

    private val approvedAt = Instant.parse("2026-12-05T10:00:00Z")

    private fun definition(
        fieldId: String,
        formulaExpression: String = "test-only expression; not a production formula",
        lookback: FeatureLookbackWindow = FeatureLookbackWindow.DrawCount(3),
        minimum: Double? = null,
        maximum: Double? = null,
        status: FeatureDefinitionApproval = FeatureDefinitionApproval.DRAFT,
        approvalReference: String? = null,
        approvedBy: String? = null,
        approvedAt: Instant? = null
    ) = FeatureSemanticDefinition(
        fieldId = fieldId,
        displayName = "Test field",
        description = "Test-only semantic metadata.",
        formulaId = "test.formula",
        formulaVersion = "test-v1",
        formulaExpression = formulaExpression,
        valueType = FeatureSemanticValueType.FLOAT64,
        unit = "unitless",
        sourcePolicy = FeatureSemanticSourcePolicy.VERIFIED_CANONICAL_SNAPSHOT_DRAWS,
        lookback = lookback,
        cutoffPolicy = FeatureCutoffPolicy.SOURCE_DRAWS_NOT_AFTER_FEATURE_CUTOFF_AND_STRICTLY_BEFORE_TARGET,
        missingValuePolicy = FeatureMissingValuePolicy.REJECT_SAMPLE,
        minimumInclusive = minimum,
        maximumInclusive = maximum,
        approvalStatus = status,
        approvalReference = approvalReference,
        approvedBy = approvedBy,
        approvedAt = approvedAt
    )

    private fun definitions(
        status: FeatureDefinitionApproval = FeatureDefinitionApproval.DRAFT
    ) = listOf(
        definition(
            fieldId = "feature.alpha",
            status = status,
            approvalReference = if (status == FeatureDefinitionApproval.APPROVED) "TEST-REVIEW-1" else null,
            approvedBy = if (status == FeatureDefinitionApproval.APPROVED) "test-reviewer" else null,
            approvedAt = if (status == FeatureDefinitionApproval.APPROVED) approvedAt else null
        ),
        definition(
            fieldId = "feature.beta",
            status = status,
            approvalReference = if (status == FeatureDefinitionApproval.APPROVED) "TEST-REVIEW-2" else null,
            approvedBy = if (status == FeatureDefinitionApproval.APPROVED) "test-reviewer" else null,
            approvedAt = if (status == FeatureDefinitionApproval.APPROVED) approvedAt else null
        )
    )

    @Test
    fun catalogEncodingRoundTripsAndRejectsTamperedBytes() {
        val catalog = FeatureSemanticCatalogCodec.create(schema, "catalog-v1", definitions())
        val encoded = FeatureSemanticCatalogCodec.encode(schema, catalog)
        val decoded = FeatureSemanticCatalogCodec.decode(schema, encoded)

        assertEquals(catalog.catalogId, decoded.catalogId)
        assertEquals(catalog.schemaId, decoded.schemaId)
        assertEquals(catalog.catalogVersion, decoded.catalogVersion)
        assertEquals(catalog.definitions, decoded.definitions)
        assertEquals(null, FeatureSemanticCatalogCodec.validate(schema, decoded))

        val tampered = encoded.copyOf().apply {
            this[this.lastIndex] = (this.last().toInt() xor 1).toByte()
        }
        assertTrue(runCatching {
            FeatureSemanticCatalogCodec.decode(schema, tampered)
        }.isFailure)
    }

    @Test
    fun catalogIsBoundToExactSchemaAndOrderedFieldIdentities() {
        val catalog = FeatureSemanticCatalogCodec.create(schema, "catalog-v1", definitions())
        assertNull(FeatureSemanticCatalogCodec.validate(schema, catalog))
        assertFalse(FeatureSemanticCatalogCodec.isApprovedForBuild(schema, catalog))

        val reorderedSchema = FeatureSchemaCodec.create(
            productId = "MEGA_6_45",
            poolId = LotteryDataPool.MEGA_POOL.poolId,
            drawSlot = "EVENING",
            schemaVersion = "semantic-contract-v1",
            fields = listOf(
                FeatureFieldDefinition("feature.beta"),
                FeatureFieldDefinition("feature.alpha")
            )
        )
        assertTrue(FeatureSemanticCatalogCodec.validate(reorderedSchema, catalog) != null)
    }

    @Test
    fun catalogIdentityIsDeterministicAndChangesWhenSemanticMetadataChanges() {
        val first = FeatureSemanticCatalogCodec.create(schema, "catalog-v1", definitions())
        val replay = FeatureSemanticCatalogCodec.create(schema, "catalog-v1", definitions())
        val changedFormula = FeatureSemanticCatalogCodec.create(
            schema,
            "catalog-v1",
            listOf(
                definition("feature.alpha", formulaExpression = "changed test-only expression"),
                definition("feature.beta")
            )
        )
        assertEquals(first.catalogId, replay.catalogId)
        assertNotEquals(first.catalogId, changedFormula.catalogId)
    }

    @Test
    fun lookbackAndRangeMetadataMustBeExplicitAndValid() {
        assertTrue(runCatching {
            FeatureSemanticCatalogCodec.create(
                schema,
                "catalog-v1",
                listOf(
                    definition("feature.alpha", lookback = FeatureLookbackWindow.DrawCount(0)),
                    definition("feature.beta")
                )
            )
        }.isFailure)
        assertTrue(runCatching {
            FeatureSemanticCatalogCodec.create(
                schema,
                "catalog-v1",
                listOf(
                    definition(
                        "feature.alpha",
                        lookback = FeatureLookbackWindow.CalendarDuration(0, FeatureLookbackDurationUnit.DAYS)
                    ),
                    definition("feature.beta")
                )
            )
        }.isFailure)
        assertTrue(runCatching {
            FeatureSemanticCatalogCodec.create(
                schema,
                "catalog-v1",
                listOf(
                    definition("feature.alpha", minimum = 10.0, maximum = 1.0),
                    definition("feature.beta")
                )
            )
        }.isFailure)
        assertTrue(runCatching {
            FeatureSemanticCatalogCodec.create(
                schema,
                "catalog-v1",
                listOf(
                    definition("feature.alpha", minimum = Double.NaN),
                    definition("feature.beta")
                )
            )
        }.isFailure)
    }

    @Test
    fun approvalRequiresExplicitReviewerReferenceAndMillisecondTimestamp() {
        val missingEvidence = definition(
            "feature.alpha",
            status = FeatureDefinitionApproval.APPROVED
        )
        assertTrue(runCatching {
            FeatureSemanticCatalogCodec.create(
                schema,
                "catalog-v1",
                listOf(missingEvidence, definition("feature.beta"))
            )
        }.isFailure)

        val invalidTimestamp = definition(
            "feature.alpha",
            status = FeatureDefinitionApproval.APPROVED,
            approvalReference = "TEST-REVIEW",
            approvedBy = "test-reviewer",
            approvedAt = Instant.parse("2026-12-05T10:00:00.000000001Z")
        )
        assertTrue(runCatching {
            FeatureSemanticCatalogCodec.create(
                schema,
                "catalog-v1",
                listOf(invalidTimestamp, definition("feature.beta"))
            )
        }.isFailure)
    }

    @Test
    fun onlyFullyApprovedCatalogCanPassTheFutureBuilderAdmissionCheck() {
        val draft = FeatureSemanticCatalogCodec.create(schema, "catalog-v1", definitions())
        val approved = FeatureSemanticCatalogCodec.create(
            schema,
            "catalog-v1",
            definitions(FeatureDefinitionApproval.APPROVED)
        )
        assertFalse(FeatureSemanticCatalogCodec.isApprovedForBuild(schema, draft))
        assertTrue(FeatureSemanticCatalogCodec.isApprovedForBuild(schema, approved))
    }
}
