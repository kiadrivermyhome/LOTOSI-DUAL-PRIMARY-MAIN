package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId

class DeterministicFeatureDatasetBuilderTest {
    private val firstAt = Instant.parse("2026-12-01T11:00:00Z")
    private val secondAt = Instant.parse("2026-12-02T11:00:00Z")
    private val thirdAt = Instant.parse("2026-12-03T11:00:00Z")
    private val fourthAt = Instant.parse("2026-12-04T11:00:00Z")
    private val fifthAt = Instant.parse("2026-12-05T11:00:00Z")
    private val cutoff = fifthAt
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun draw(id: String, at: Instant, start: Int) = DatasetSnapshotDraw(
        identity = DrawIdentity("MEGA_6_45", id, at, "EVENING"),
        payload = LotteryResultPayload.NumberDraw(
            "MEGA_6_45",
            (start..start + 5).map(Int::toString)
        ),
        evidenceRecordIdsBySource = mapOf(
            "XSKT_COM_VN" to sha256("XSKT:$id"),
            "MINH_CHINH" to sha256("MINH_CHINH:$id")
        )
    )

    private fun snapshot() = DatasetSnapshotCodec.create(
        productId = "MEGA_6_45",
        poolId = LotteryDataPool.MEGA_POOL.poolId,
        drawSlot = "EVENING",
        cutoffAt = cutoff,
        draws = listOf(
            draw("draw-001", firstAt, 1),
            draw("draw-002", secondAt, 7),
            draw("draw-003", thirdAt, 13),
            draw("draw-004", fourthAt, 19),
            draw("draw-005", fifthAt, 25)
        )
    )

    private fun schema() = FeatureSchemaCodec.create(
        productId = "MEGA_6_45",
        poolId = LotteryDataPool.MEGA_POOL.poolId,
        drawSlot = "EVENING",
        schemaVersion = "builder-contract-v1",
        fields = listOf(
            FeatureFieldDefinition("feature.alpha"),
            FeatureFieldDefinition("feature.beta")
        )
    )

    private fun definition(
        fieldId: String,
        formulaId: String,
        lookback: FeatureLookbackWindow,
        minimum: Double? = null,
        maximum: Double? = null
    ) = FeatureSemanticDefinition(
        fieldId = fieldId,
        displayName = "Test field $fieldId",
        description = "Synthetic test-only feature definition.",
        formulaId = formulaId,
        formulaVersion = "test-v1",
        formulaExpression = "TEST_ONLY:$formulaId",
        valueType = FeatureSemanticValueType.FLOAT64,
        unit = "unitless",
        sourcePolicy = FeatureSemanticSourcePolicy.VERIFIED_CANONICAL_SNAPSHOT_DRAWS,
        lookback = lookback,
        cutoffPolicy = FeatureCutoffPolicy.SOURCE_DRAWS_NOT_AFTER_FEATURE_CUTOFF_AND_STRICTLY_BEFORE_TARGET,
        missingValuePolicy = FeatureMissingValuePolicy.REJECT_SAMPLE,
        minimumInclusive = minimum,
        maximumInclusive = maximum,
        approvalStatus = FeatureDefinitionApproval.APPROVED,
        approvalReference = "TEST-APPROVAL-$fieldId",
        approvedBy = "fixture-reviewer",
        approvedAt = Instant.parse("2026-12-05T10:00:00Z")
    )

    private fun catalog(
        firstLookback: FeatureLookbackWindow = FeatureLookbackWindow.DrawCount(1),
        secondLookback: FeatureLookbackWindow = FeatureLookbackWindow.DrawCount(2),
        maximum: Double? = null
    ): FeatureSemanticCatalog {
        val storageSchema = schema()
        return FeatureSemanticCatalogCodec.create(
            storageSchema,
            "builder-catalog-v1",
            listOf(
                definition("feature.alpha", "test.count-one", firstLookback),
                definition("feature.beta", "test.count-two", secondLookback, maximum = maximum)
            )
        )
    }

    private class CountCalculator(
        override val formulaId: String,
        private val resultOverride: Double? = null,
        private val captured: MutableList<FeatureCalculationContext>? = null
    ) : FeatureValueCalculator {
        override val formulaVersion = "test-v1"
        override fun calculate(
            definition: FeatureSemanticDefinition,
            context: FeatureCalculationContext
        ): Double? {
            captured?.add(context)
            return resultOverride ?: context.inputDraws.size.toDouble()
        }
    }

    private fun calculators(
        first: FeatureValueCalculator = CountCalculator("test.count-one"),
        second: FeatureValueCalculator = CountCalculator("test.count-two")
    ) = listOf(first, second)

    private val builder = DeterministicFeatureDatasetBuilder(zone)

    @Test
    fun buildsOnlyTargetsWithCompleteLookbackAndRecordsExactUnionLineage() {
        val source = snapshot()
        val result = builder.build(source, schema(), catalog(), calculators())
        assertTrue(result is FeatureDatasetBuildResult.BUILT)
        val built = result as FeatureDatasetBuildResult.BUILT

        // A 2-draw field lookback makes the first two targets ineligible.
        assertEquals(3, built.dataset.samples.size)
        assertEquals(2, built.skippedTargets.size)
        assertEquals(
            listOf("draw-003", "draw-004", "draw-005"),
            built.dataset.samples.map { it.targetIdentity.drawId }
        )
        val firstBuilt = built.dataset.samples.first()
        assertEquals(
            listOf("draw-001", "draw-002"),
            firstBuilt.sourceDraws.map { it.drawId }
        )
        assertEquals(listOf(1.0, 2.0), firstBuilt.values)
        assertEquals(secondAt, firstBuilt.featureCutoffAt)
        assertTrue(firstBuilt.featureCutoffAt.isBefore(firstBuilt.targetIdentity.drawAt))
    }

    @Test
    fun replayWithSameSnapshotCatalogAndCalculatorsProducesSameDatasetId() {
        val source = snapshot()
        val first = builder.build(source, schema(), catalog(), calculators()) as FeatureDatasetBuildResult.BUILT
        val replay = builder.build(source, schema(), catalog(), calculators()) as FeatureDatasetBuildResult.BUILT
        assertEquals(first.dataset.datasetId, replay.dataset.datasetId)
        assertEquals(
            first.dataset.samples.map { it.targetIdentity },
            replay.dataset.samples.map { it.targetIdentity }
        )
        assertEquals(
            first.dataset.samples.map { it.sourceDraws },
            replay.dataset.samples.map { it.sourceDraws }
        )
        assertEquals(
            first.dataset.samples.map { it.values },
            replay.dataset.samples.map { it.values }
        )
    }

    @Test
    fun draftCatalogOrMissingFormulaCalculatorBlocksBuild() {
        val source = snapshot()
        val storageSchema = schema()
        val draftDefs = listOf(
            definition("feature.alpha", "test.count-one", FeatureLookbackWindow.DrawCount(1)).copy(
                approvalStatus = FeatureDefinitionApproval.DRAFT,
                approvalReference = null,
                approvedBy = null,
                approvedAt = null
            ),
            definition("feature.beta", "test.count-two", FeatureLookbackWindow.DrawCount(2)).copy(
                approvalStatus = FeatureDefinitionApproval.DRAFT,
                approvalReference = null,
                approvedBy = null,
                approvedAt = null
            )
        )
        val draftCatalog = FeatureSemanticCatalogCodec.create(storageSchema, "draft-v1", draftDefs)
        val draftResult = builder.build(source, storageSchema, draftCatalog, calculators())
        assertTrue(draftResult is FeatureDatasetBuildResult.REJECTED)

        val missingCalculator = builder.build(
            source,
            storageSchema,
            catalog(),
            listOf(CountCalculator("test.count-one"))
        )
        assertTrue(missingCalculator is FeatureDatasetBuildResult.REJECTED)
    }

    @Test
    fun calculatorReceivesOnlyItsOwnPreTargetLookbackWindow() {
        val captured = mutableListOf<FeatureCalculationContext>()
        val source = snapshot()
        val result = builder.build(
            source,
            schema(),
            catalog(),
            calculators(
                CountCalculator("test.count-one", captured = captured),
                CountCalculator("test.count-two", captured = captured)
            )
        ) as FeatureDatasetBuildResult.BUILT

        assertEquals(6, captured.size)
        captured.forEach { context ->
            assertTrue(context.inputDraws.all {
                it.identity.drawAt.isBefore(context.targetIdentity.drawAt)
            })
            assertTrue(context.inputDraws.all {
                !it.identity.drawAt.isAfter(context.featureCutoffAt)
            })
        }
        assertEquals("draw-003", result.dataset.samples.first().targetIdentity.drawId)
    }

    @Test
    fun calendarLookbackUsesExplicitZoneAndInclusiveLowerBound() {
        val source = snapshot()
        val semanticCatalog = catalog(
            firstLookback = FeatureLookbackWindow.CalendarDuration(
                2, FeatureLookbackDurationUnit.DAYS
            ),
            secondLookback = FeatureLookbackWindow.DrawCount(1)
        )
        val result = builder.build(source, schema(), semanticCatalog, calculators())
        assertTrue(result is FeatureDatasetBuildResult.BUILT)
        val dataset = (result as FeatureDatasetBuildResult.BUILT).dataset
        // draw-002 is valid with draw-001 inside its two-calendar-day window.
        assertEquals("draw-002", dataset.samples.first().targetIdentity.drawId)
        assertEquals(
            listOf("draw-001"),
            dataset.samples.first().sourceDraws.map { it.drawId }
        )

        // For draw-003, draw-001 is exactly the inclusive lower boundary
        // (two local calendar days earlier in Asia/Ho_Chi_Minh).
        val boundarySample = dataset.samples.single {
            it.targetIdentity.drawId == "draw-003"
        }
        assertEquals(
            listOf("draw-001", "draw-002"),
            boundarySample.sourceDraws.map { it.drawId }
        )
        assertEquals(secondAt, boundarySample.featureCutoffAt)
    }

    @Test
    fun nullValueRejectsOnlyThatTargetAndRecordsWhy() {
        val source = snapshot()
        var calls = 0
        val nullable = object : FeatureValueCalculator {
            override val formulaId = "test.count-one"
            override val formulaVersion = "test-v1"
            override fun calculate(
                definition: FeatureSemanticDefinition,
                context: FeatureCalculationContext
            ): Double? {
                calls++
                return if (context.targetIdentity.drawId == "draw-004") null else 1.0
            }
        }
        val result = builder.build(
            source,
            schema(),
            catalog(),
            calculators(nullable, CountCalculator("test.count-two"))
        )
        assertTrue(result is FeatureDatasetBuildResult.BUILT)
        val built = result as FeatureDatasetBuildResult.BUILT
        assertEquals(listOf("draw-003", "draw-005"), built.dataset.samples.map { it.targetIdentity.drawId })
        assertEquals(1, built.skippedTargets.count { it.targetIdentity.drawId == "draw-004" })
        assertTrue(built.skippedTargets.any { it.reason.contains("Missing value") })
        assertTrue(calls > 0)
    }

    @Test
    fun nonFiniteOrOutOfApprovedRangeCalculatorOutputRejectsWholeBuild() {
        val source = snapshot()
        val nonFinite = builder.build(
            source, schema(), catalog(),
            calculators(
                CountCalculator("test.count-one", resultOverride = Double.NaN),
                CountCalculator("test.count-two")
            )
        )
        assertTrue(nonFinite is FeatureDatasetBuildResult.REJECTED)

        val constrainedCatalog = catalog(maximum = 1.0)
        val outOfRange = builder.build(
            source, schema(), constrainedCatalog,
            calculators(
                CountCalculator("test.count-one"),
                CountCalculator("test.count-two", resultOverride = 2.0)
            )
        )
        assertTrue(outOfRange is FeatureDatasetBuildResult.REJECTED)
    }

    @Test
    fun mismatchedProductSlotSchemaOrDuplicateCalculatorIsRejected() {
        val source = snapshot()
        val wrongSchema = FeatureSchemaCodec.create(
            productId = "POWER_6_55",
            poolId = LotteryDataPool.POWER_POOL.poolId,
            drawSlot = "EVENING",
            schemaVersion = "builder-contract-v1",
            fields = schema().fields
        )
        assertTrue(builder.build(source, wrongSchema, catalog(), calculators()) is FeatureDatasetBuildResult.REJECTED)
        assertTrue(
            builder.build(
                source,
                schema(),
                catalog(),
                listOf(CountCalculator("test.count-one"), CountCalculator("test.count-one"))
            ) is FeatureDatasetBuildResult.REJECTED
        )
    }

    @Test
    fun sourceContextCannotMutateSnapshotPayloadCollections() {
        val source = snapshot()
        val captured = mutableListOf<FeatureCalculationContext>()
        builder.build(
            source,
            schema(),
            catalog(),
            calculators(
                CountCalculator("test.count-one", captured = captured),
                CountCalculator("test.count-two")
            )
        )
        assertTrue(captured.isNotEmpty())
        // Calculator-visible payload lists are defensive copies, not references to snapshot lists.
        val contextDraw = captured.first().inputDraws.first()
        assertFalse(contextDraw.payload === source.draws.first().payload)
        assertEquals(6, (source.draws.first().payload as LotteryResultPayload.NumberDraw).mainNumbers.size)
    }
}
