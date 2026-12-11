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
            draw("01001", firstAt, 1),
            draw("01002", secondAt, 7),
            draw("01003", thirdAt, 13),
            draw("01004", fourthAt, 19),
            draw("01005", fifthAt, 25)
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
        cutoffPolicy = FeatureCutoffPolicy.SOURCE_DRAW_IDS_STRICTLY_BEFORE_TARGET,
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
            listOf("01003", "01004", "01005"),
            built.dataset.samples.map { it.targetIdentity.drawId }
        )
        val firstBuilt = built.dataset.samples.first()
        assertEquals(
            listOf("01001", "01002"),
            firstBuilt.sourceDraws.map { it.drawId }
        )
        assertEquals(listOf(1.0, 2.0), firstBuilt.values)
        assertEquals(secondAt, firstBuilt.featureCutoffAt)
        assertTrue(firstBuilt.sourceDraws.all {
            DrawIdSequenceAuditor.compareNaturalDrawIds(it.drawId, firstBuilt.targetIdentity.drawId) < 0
        })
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
                DrawIdSequenceAuditor.compareNaturalDrawIds(
                    it.identity.drawId, context.targetIdentity.drawId
                ) < 0
            })
        }
        assertEquals("01003", result.dataset.samples.first().targetIdentity.drawId)
    }

    @Test
    fun legacyCalendarDurationLookbacksAreRejected() {
        val source = snapshot()
        val semanticCatalog = catalog(
            firstLookback = FeatureLookbackWindow.CalendarDuration(
                2, FeatureLookbackDurationUnit.DAYS
            ),
            secondLookback = FeatureLookbackWindow.DrawCount(1)
        )
        val result = builder.build(source, schema(), semanticCatalog, calculators())
        assertTrue(result is FeatureDatasetBuildResult.REJECTED)
        assertTrue((result as FeatureDatasetBuildResult.REJECTED).reason.contains("calendar window"))
    }

    @Test
    fun drawCountWindowUsesNaturalIDsEvenWhenSourceTimestampsRunBackwards() {
        val source = DatasetSnapshotCodec.create(
            productId = "MEGA_6_45",
            poolId = LotteryDataPool.MEGA_POOL.poolId,
            drawSlot = "EVENING",
            cutoffAt = Instant.parse("2027-01-01T00:00:00Z"),
            draws = listOf(
                draw("02001", Instant.parse("2026-12-04T11:00:00Z"), 1),
                draw("02002", Instant.parse("2026-12-02T11:00:00Z"), 7),
                draw("02003", Instant.parse("2026-12-01T11:00:00Z"), 13)
            )
        )
        val captured = mutableListOf<FeatureCalculationContext>()
        val result = builder.build(
            source,
            schema(),
            catalog(
                firstLookback = FeatureLookbackWindow.DrawCount(2),
                secondLookback = FeatureLookbackWindow.DrawCount(1)
            ),
            calculators(
                CountCalculator("test.count-one", captured = captured),
                CountCalculator("test.count-two")
            )
        )
        assertTrue(result is FeatureDatasetBuildResult.BUILT)
        val targetContext = captured.single { it.targetIdentity.drawId == "02003" }
        assertEquals(listOf("02001", "02002"), targetContext.inputDraws.map { it.identity.drawId })
        assertEquals(
            "02002",
            targetContext.inputDraws.last().identity.drawId
        )
        assertEquals(Instant.parse("2026-12-02T11:00:00Z"), targetContext.featureCutoffAt)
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
                return if (context.targetIdentity.drawId == "01004") null else 1.0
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
        assertEquals(listOf("01003", "01005"), built.dataset.samples.map { it.targetIdentity.drawId })
        assertEquals(1, built.skippedTargets.count { it.targetIdentity.drawId == "01004" })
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
    fun lottoDrawCountWindowsUseOneIDSequenceAcrossDayAndNightDespiteIrregularTimestamps() {
        val productId = LotteryProduct.LOTTO_5_35.productId
        val poolId = LotteryDataPool.LOTTO_POOL.poolId
        val dayOne = Instant.parse("2026-12-04T06:00:00Z")
        val nightOne = Instant.parse("2026-12-01T14:00:00Z")
        val dayTwo = Instant.parse("2026-12-03T06:00:00Z")
        val nightTwo = Instant.parse("2026-12-02T14:00:00Z")
        val evidenceFor = { id: String ->
            mapOf(
                "XSKT_COM_VN" to sha256("XSKT:$id"),
                "MINH_CHINH" to sha256("MINH_CHINH:$id")
            )
        }
        val sourceDraws = listOf(
            DatasetSnapshotDraw(
                DrawIdentity(productId, "01041", dayOne, "DAY_13"),
                LotteryResultPayload.NumberDraw(productId, listOf("1", "2", "3", "4", "5"), "6"),
                evidenceFor("01041")
            ),
            DatasetSnapshotDraw(
                DrawIdentity(productId, "01042", nightOne, "NIGHT_21"),
                LotteryResultPayload.NumberDraw(productId, listOf("2", "3", "4", "5", "6"), "7"),
                evidenceFor("01042")
            ),
            DatasetSnapshotDraw(
                DrawIdentity(productId, "01043", dayTwo, "DAY_13"),
                LotteryResultPayload.NumberDraw(productId, listOf("3", "4", "5", "6", "7"), "8"),
                evidenceFor("01043")
            ),
            DatasetSnapshotDraw(
                DrawIdentity(productId, "01044", nightTwo, "NIGHT_21"),
                LotteryResultPayload.NumberDraw(productId, listOf("4", "5", "6", "7", "8"), "9"),
                evidenceFor("01044")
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
                    cutoffPolicy = FeatureCutoffPolicy.SOURCE_DRAW_IDS_STRICTLY_BEFORE_TARGET,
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
            listOf("01041", "01042"),
            built.samples[0].sourceDraws.map { it.drawId }
        )
        assertEquals(
            listOf("01042", "01043"),
            built.samples[1].sourceDraws.map { it.drawId }
        )
        built.samples.forEach { sample ->
            assertTrue(sample.sourceDraws.all { identity ->
                DrawIdSequenceAuditor.compareNaturalDrawIds(identity.drawId, sample.targetIdentity.drawId) < 0
            })
        }
    }


    @Test
    fun oldMonthWindowsAreReplacedByDrawCountWindowsWithoutChangingFeatureFormulas() {
        val expectedWindows = setOf(39, 78, 117)
        val registryModel = StandardFeatureModelCatalogRegistry.models.single {
            it.productId == "MEGA_6_45"
        }
        val registered = registryModel.catalog.definitions
            .mapNotNull { (it.lookback as? FeatureLookbackWindow.DrawCount)?.count }
            .toSet()
        assertEquals(expectedWindows, registered)

        val source = DatasetSnapshotCodec.create(
            productId = "MEGA_6_45",
            poolId = LotteryDataPool.MEGA_POOL.poolId,
            drawSlot = "EVENING",
            cutoffAt = Instant.parse("2027-01-01T00:00:00Z"),
            draws = (0 until 120).map { index ->
                // Intentionally non-monotone source timestamps. Only IDs establish order.
                val day = when (index % 3) {
                    0 -> 1
                    1 -> 3
                    else -> 2
                }
                draw(
                    (21000 + index).toString(),
                    Instant.parse("2026-12-${day.toString().padStart(2, '0')}T11:00:00Z").plusSeconds(index.toLong()),
                    (index % 38) + 1
                )
            }
        )
        val captured = mutableListOf<FeatureCalculationContext>()
        val result = builder.build(
            source,
            schema(),
            catalog(
                firstLookback = FeatureLookbackWindow.DrawCount(39),
                secondLookback = FeatureLookbackWindow.DrawCount(78)
            ),
            calculators(
                CountCalculator("test.count-one", captured = captured),
                CountCalculator("test.count-two")
            )
        )
        assertTrue(result is FeatureDatasetBuildResult.BUILT)
        val finalContext = captured.last()
        assertEquals(39, finalContext.inputDraws.size)
        assertEquals("21080", finalContext.inputDraws.first().identity.drawId)
        assertEquals("21118", finalContext.inputDraws.last().identity.drawId)
        assertEquals(0, DrawIdSequenceAuditor.compareNaturalDrawIds(
            finalContext.inputDraws.last().identity.drawId,
            finalContext.targetIdentity.drawId
        ).compareTo(-1))
    }


    @Test
    fun lottoCalendarWindowsAreReplacedByThirtySixtyOneTwentyAndOneEightyDrawWindows() {
        val model = StandardFeatureModelCatalogRegistry.models.single {
            it.productId == "LOTTO_5_35"
        }
        assertEquals(
            setOf(30, 60, 120, 180),
            model.catalog.definitions
                .mapNotNull { (it.lookback as? FeatureLookbackWindow.DrawCount)?.count }
                .toSet()
        )

        val productId = LotteryProduct.LOTTO_5_35.productId
        val productDraws = (0 until 40).map { index ->
            val id = (10500 + index).toString()
            DatasetSnapshotDraw(
                identity = DrawIdentity(
                    productId,
                    id,
                    Instant.parse("2026-12-${(1 + (index % 3)).toString().padStart(2, '0')}T${if (index % 2 == 0) "06:00:00" else "14:00:00"}Z")
                        .plusSeconds(index.toLong()),
                    if (index % 2 == 0) "DAY_13" else "NIGHT_21"
                ),
                payload = LotteryResultPayload.NumberDraw(
                    productId,
                    listOf("1", "2", "3", "4", "5"),
                    "12"
                ),
                evidenceRecordIdsBySource = mapOf(
                    "XSKT_COM_VN" to sha256("XSKT:$id"),
                    "MINH_CHINH" to sha256("MINH_CHINH:$id")
                )
            )
        }
        val source = DatasetSnapshotCodec.create(
            productId,
            LotteryDataPool.LOTTO_POOL.poolId,
            DatasetSnapshotScope.ALL_SESSIONS,
            Instant.parse("2027-01-01T00:00:00Z"),
            productDraws
        )
        val lottoSchema = FeatureSchemaCodec.create(
            productId,
            LotteryDataPool.LOTTO_POOL.poolId,
            DatasetSnapshotScope.ALL_SESSIONS,
            "lotto-id-window-test-v2",
            listOf(FeatureFieldDefinition("feature.alpha"), FeatureFieldDefinition("feature.beta"))
        )
        val testCatalog = FeatureSemanticCatalogCodec.create(
            lottoSchema,
            "lotto-id-window-test-v2",
            listOf(
                definition("feature.alpha", "test.count-one", FeatureLookbackWindow.DrawCount(30)),
                definition("feature.beta", "test.count-two", FeatureLookbackWindow.DrawCount(1))
            )
        )
        val captured = mutableListOf<FeatureCalculationContext>()
        val result = builder.build(
            source,
            lottoSchema,
            testCatalog,
            calculators(
                CountCalculator("test.count-one", captured = captured),
                CountCalculator("test.count-two")
            )
        )
        assertTrue(result is FeatureDatasetBuildResult.BUILT)
        val targetContext = captured.single { it.targetIdentity.drawId == "10539" }
        assertEquals(30, targetContext.inputDraws.size)
        assertEquals("10509", targetContext.inputDraws.first().identity.drawId)
        assertEquals("10538", targetContext.inputDraws.last().identity.drawId)
        assertTrue(targetContext.inputDraws.any { it.identity.drawSlot == "DAY_13" })
        assertTrue(targetContext.inputDraws.any { it.identity.drawSlot == "NIGHT_21" })
    }


}
