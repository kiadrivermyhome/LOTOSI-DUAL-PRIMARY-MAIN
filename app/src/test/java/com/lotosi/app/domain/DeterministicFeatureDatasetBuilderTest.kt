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
    @Test
    fun lottoSharedFeatureDatasetPreservesTargetSlotsAndUsesOnlyChronologicalAllSessionsHistory() {
        val productId = LotteryProduct.LOTTO_5_35.productId
        val poolId = LotteryDataPool.LOTTO_POOL.poolId
        val dayOne = Instant.parse("2026-12-01T06:00:00Z")
        val nightOne = Instant.parse("2026-12-01T14:00:00Z")
        val dayTwo = Instant.parse("2026-12-02T06:00:00Z")
        val nightTwo = Instant.parse("2026-12-02T14:00:00Z")
        val evidenceFor = { id: String ->
            mapOf(
                "XSKT_COM_VN" to sha256("XSKT:$id"),
                "MINH_CHINH" to sha256("MINH_CHINH:$id")
            )
        }
        val sourceDraws = listOf(
            DatasetSnapshotDraw(
                DrawIdentity(productId, "lotto-day-001", dayOne, "DAY_13"),
                LotteryResultPayload.NumberDraw(productId, listOf("1", "2", "3", "4", "5"), "6"),
                evidenceFor("lotto-day-001")
            ),
            DatasetSnapshotDraw(
                DrawIdentity(productId, "lotto-night-001", nightOne, "NIGHT_21"),
                LotteryResultPayload.NumberDraw(productId, listOf("2", "3", "4", "5", "6"), "7"),
                evidenceFor("lotto-night-001")
            ),
            DatasetSnapshotDraw(
                DrawIdentity(productId, "lotto-day-002", dayTwo, "DAY_13"),
                LotteryResultPayload.NumberDraw(productId, listOf("3", "4", "5", "6", "7"), "8"),
                evidenceFor("lotto-day-002")
            ),
            DatasetSnapshotDraw(
                DrawIdentity(productId, "lotto-night-002", nightTwo, "NIGHT_21"),
                LotteryResultPayload.NumberDraw(productId, listOf("4", "5", "6", "7", "8"), "9"),
                evidenceFor("lotto-night-002")
            )
        )
        val source = DatasetSnapshotCodec.create(
            productId = productId,
            poolId = poolId,
            drawSlot = DatasetSnapshotScope.ALL_SESSIONS,
            cutoffAt = Instant.parse("2026-12-02T15:00:00Z"),
            draws = sourceDraws
        )
        val storageSchema = FeatureSchemaCodec.create(
            productId = productId,
            poolId = poolId,
            drawSlot = DatasetSnapshotScope.ALL_SESSIONS,
            schemaVersion = "lotto-shared-builder-test-v1",
            fields = listOf(FeatureFieldDefinition("TEST.LOTTO.SHARED.PRIOR_COUNT"))
        )
        val semanticCatalog = FeatureSemanticCatalogCodec.create(
            storageSchema,
            "lotto-shared-builder-test-v1",
            listOf(
                FeatureSemanticDefinition(
                    fieldId = "TEST.LOTTO.SHARED.PRIOR_COUNT",
                    displayName = "Test-only pooled prior draw count",
                    description = "Synthetic test field; not a production prediction feature.",
                    formulaId = "test.lotto.shared.prior-count",
                    formulaVersion = "test-v1",
                    formulaExpression = "count the supplied strictly prior source draws",
                    valueType = FeatureSemanticValueType.FLOAT64,
                    unit = "draws",
                    sourcePolicy = FeatureSemanticSourcePolicy.VERIFIED_CANONICAL_SNAPSHOT_DRAWS,
                    lookback = FeatureLookbackWindow.DrawCount(2),
                    cutoffPolicy = FeatureCutoffPolicy.SOURCE_DRAWS_NOT_AFTER_FEATURE_CUTOFF_AND_STRICTLY_BEFORE_TARGET,
                    missingValuePolicy = FeatureMissingValuePolicy.REJECT_SAMPLE,
                    minimumInclusive = 1.0,
                    approvalStatus = FeatureDefinitionApproval.APPROVED,
                    approvalReference = "TEST-ONLY-LOTTO-SHARED-CATALOG",
                    approvedBy = "test-only",
                    approvedAt = Instant.parse("2026-12-02T15:00:00Z")
                )
            )
        )
        val calculator = object : FeatureValueCalculator {
            override val formulaId = "test.lotto.shared.prior-count"
            override val formulaVersion = "test-v1"

            override fun calculate(
                definition: FeatureSemanticDefinition,
                context: FeatureCalculationContext
            ): Double = context.inputDraws.size.toDouble()
        }

        val result = builder.build(source, storageSchema, semanticCatalog, listOf(calculator))

        assertTrue("The shared Lotto stream should build when all inputs are prior-draw and complete: $result",
            result is FeatureDatasetBuildResult.BUILT)
        val built = (result as FeatureDatasetBuildResult.BUILT).dataset
        assertEquals(2, built.samples.size)
        assertEquals(2, (result as FeatureDatasetBuildResult.BUILT).skippedTargets.size)
        assertEquals(
            listOf("DAY_13", "NIGHT_21"),
            built.samples.map { it.targetIdentity.drawSlot }
        )
        assertEquals(listOf(2.0, 2.0), built.samples.map { it.values.single() })
        assertEquals(
            listOf("DAY_13", "NIGHT_21"),
            built.samples[0].sourceDraws.map { it.drawSlot }
        )
        assertEquals(
            listOf("NIGHT_21", "DAY_13"),
            built.samples[1].sourceDraws.map { it.drawSlot }
        )
        built.samples.forEach { sample ->
            assertTrue(sample.featureCutoffAt.isBefore(sample.targetIdentity.drawAt))
            assertTrue(sample.sourceDraws.all { identity ->
                identity.drawAt.isBefore(sample.targetIdentity.drawAt)
            })
        }
    }


    @Test
    fun sixAndNineMonthCalendarLookbacksIncludeExactLowerBoundaryAndExcludeOneMillisecondBefore() {
        val targetAt = Instant.parse("2026-12-01T11:00:00Z")

        listOf(6L, 9L).forEach { months ->
            val boundary = targetAt.atZone(zone).minusMonths(months).toInstant()
            val outside = boundary.minusMillis(1)
            val latest = targetAt.minusSeconds(86_400)
            val target = draw("month-target-$months", targetAt, 25)
            val source = DatasetSnapshotCodec.create(
                productId = "MEGA_6_45",
                poolId = LotteryDataPool.MEGA_POOL.poolId,
                drawSlot = "EVENING",
                cutoffAt = targetAt,
                draws = listOf(
                    draw("month-outside-$months", outside, 1),
                    draw("month-boundary-$months", boundary, 7),
                    draw("month-latest-$months", latest, 13),
                    target
                )
            )
            val captured = mutableListOf<FeatureCalculationContext>()
            val first = object : FeatureValueCalculator {
                override val formulaId = "test.count-one"
                override val formulaVersion = "test-v1"

                override fun calculate(
                    definition: FeatureSemanticDefinition,
                    context: FeatureCalculationContext
                ): Double {
                    if (definition.fieldId == "feature.alpha") captured += context
                    return context.inputDraws.size.toDouble()
                }
            }
            val result = builder.build(
                source,
                schema(),
                catalog(
                    firstLookback = FeatureLookbackWindow.CalendarDuration(
                        months, FeatureLookbackDurationUnit.MONTHS
                    ),
                    secondLookback = FeatureLookbackWindow.DrawCount(1)
                ),
                calculators(first, CountCalculator("test.count-two"))
            )
            assertTrue("Build for $months-month window was rejected: $result",
                result is FeatureDatasetBuildResult.BUILT)

            val targetContext = captured.single {
                it.targetIdentity.drawId == target.identity.drawId
            }
            assertEquals(
                listOf("month-boundary-$months", "month-latest-$months"),
                targetContext.inputDraws.map { it.identity.drawId }
            )
            assertEquals(boundary, targetContext.inputDraws.first().identity.drawAt)
            assertTrue(targetContext.inputDraws.none {
                it.identity.drawId == "month-outside-$months"
            })
            assertEquals(latest, targetContext.featureCutoffAt)
        }
    }


    @Test
    fun lottoThirtySixtyAndNinetyDayLookbacksUseInclusiveCalendarBoundariesAcrossAllSessions() {
        val productId = LotteryProduct.LOTTO_5_35.productId
        val targetAt = Instant.parse("2026-12-02T14:00:00Z")
        val lottoSchema = FeatureSchemaCodec.create(
            productId = productId,
            poolId = LotteryDataPool.LOTTO_POOL.poolId,
            drawSlot = DatasetSnapshotScope.ALL_SESSIONS,
            schemaVersion = "builder-lotto-calendar-v1",
            fields = listOf(
                FeatureFieldDefinition("feature.alpha"),
                FeatureFieldDefinition("feature.beta")
            )
        )
        fun lottoDraw(id: String, at: Instant, slot: String, start: Int) = DatasetSnapshotDraw(
            identity = DrawIdentity(productId, id, at, slot),
            payload = LotteryResultPayload.NumberDraw(
                productId,
                (start until start + 5).map(Int::toString),
                "12"
            ),
            evidenceRecordIdsBySource = mapOf(
                "XSKT_COM_VN" to sha256("XSKT:$id"),
                "MINH_CHINH" to sha256("MINH_CHINH:$id")
            )
        )

        listOf(30L, 60L, 90L).forEach { days ->
            val boundary = targetAt.atZone(zone).minusDays(days).toInstant()
            val outside = boundary.minusMillis(1)
            val latest = targetAt.minusSeconds(8 * 60 * 60)
            val source = DatasetSnapshotCodec.create(
                productId = productId,
                poolId = LotteryDataPool.LOTTO_POOL.poolId,
                drawSlot = DatasetSnapshotScope.ALL_SESSIONS,
                cutoffAt = targetAt,
                draws = listOf(
                    lottoDraw("lotto-outside-$days", outside, "DAY_13", 1),
                    lottoDraw("lotto-boundary-$days", boundary, "NIGHT_21", 7),
                    lottoDraw("lotto-latest-$days", latest, "DAY_13", 13),
                    lottoDraw("lotto-target-$days", targetAt, "NIGHT_21", 19)
                )
            )
            val captured = mutableListOf<FeatureCalculationContext>()
            val first = object : FeatureValueCalculator {
                override val formulaId = "test.count-one"
                override val formulaVersion = "test-v1"

                override fun calculate(
                    definition: FeatureSemanticDefinition,
                    context: FeatureCalculationContext
                ): Double {
                    if (definition.fieldId == "feature.alpha") captured += context
                    return context.inputDraws.size.toDouble()
                }
            }
            val semanticCatalog = FeatureSemanticCatalogCodec.create(
                lottoSchema,
                "builder-lotto-calendar-$days-v1",
                listOf(
                    definition(
                        "feature.alpha", "test.count-one",
                        FeatureLookbackWindow.CalendarDuration(
                            days, FeatureLookbackDurationUnit.DAYS
                        )
                    ),
                    definition(
                        "feature.beta", "test.count-two",
                        FeatureLookbackWindow.DrawCount(1)
                    )
                )
            )
            val result = builder.build(
                source, lottoSchema, semanticCatalog,
                calculators(first, CountCalculator("test.count-two"))
            )
            assertTrue("Lotto $days-day build was rejected: $result",
                result is FeatureDatasetBuildResult.BUILT)

            val targetContext = captured.single {
                it.targetIdentity.drawId == "lotto-target-$days"
            }
            assertEquals(
                listOf("lotto-boundary-$days", "lotto-latest-$days"),
                targetContext.inputDraws.map { it.identity.drawId }
            )
            assertEquals(
                setOf("NIGHT_21", "DAY_13"),
                targetContext.inputDraws.map { it.identity.drawSlot }.toSet()
            )
            assertEquals(boundary, targetContext.inputDraws.first().identity.drawAt)
            assertEquals(latest, targetContext.featureCutoffAt)
        }
    }

}
