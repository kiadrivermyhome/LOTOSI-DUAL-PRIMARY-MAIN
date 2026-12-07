package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import kotlin.math.sqrt

class StandardFeatureModelCatalogRegistryTest {

    private fun sha(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun numberDraw(
        productId: String,
        drawId: String,
        at: String,
        slot: String,
        main: List<String>,
        special: String? = null
    ) = DatasetSnapshotDraw(
        identity = DrawIdentity(productId, drawId, Instant.parse(at), slot),
        payload = LotteryResultPayload.NumberDraw(productId, main, special),
        evidenceRecordIdsBySource = mapOf(
            "XSKT_COM_VN" to sha("xskt:" + drawId),
            "MINH_CHINH" to sha("minhchinh:" + drawId)
        )
    )

    private fun threeDigitDraw(
        drawId: String,
        at: String,
        values: List<String>
    ): DatasetSnapshotDraw {
        require(values.size == 20)
        return DatasetSnapshotDraw(
            identity = DrawIdentity("MAX_3D", drawId, Instant.parse(at), "EVENING"),
            payload = LotteryResultPayload.ThreeDigitDraw(
                "MAX_3D",
                mapOf(
                    "SPECIAL" to values.take(2),
                    "FIRST" to values.slice(2..5),
                    "SECOND" to values.slice(6..11),
                    "THIRD" to values.slice(12..19)
                )
            ),
            evidenceRecordIdsBySource = mapOf(
                "XSKT_COM_VN" to sha("xskt:" + drawId),
                "MINH_CHINH" to sha("minhchinh:" + drawId)
            )
        )
    }

    private fun calculator(formulaId: String): FeatureValueCalculator =
        StandardFeatureModelCatalogRegistry.calculators.single { it.formulaId == formulaId }

    @Test
    fun registryDefinesExactlyFiveIndependentProductStreamsAndTheirRequiredScopes() {
        val models = StandardFeatureModelCatalogRegistry.models
        assertEquals(7, models.size)
        assertEquals(
            setOf("POWER_6_55", "MEGA_6_45", "LOTTO_5_35", "MAX_3D", "MAX_3D_PRO"),
            models.map { it.productId }.toSet()
        )

        val power = models.single { it.productId == "POWER_6_55" }
        val mega = models.single { it.productId == "MEGA_6_45" }
        val lotto = models.single { it.productId == "LOTTO_5_35" }
        val max3d = models.single { it.productId == "MAX_3D" && it.featureScope == "ALL_PRIZES" }
        val max3dSpecial = models.single { it.productId == "MAX_3D" && it.featureScope == "SPECIAL_ONLY" }
        val max3dPro = models.single { it.productId == "MAX_3D_PRO" && it.featureScope == "ALL_PRIZES" }
        val max3dProSpecial = models.single { it.productId == "MAX_3D_PRO" && it.featureScope == "SPECIAL_ONLY" }

        assertEquals("EVENING", power.trainingScope)
        assertEquals("EVENING", mega.trainingScope)
        assertEquals(DatasetSnapshotScope.ALL_SESSIONS, lotto.trainingScope)
        assertEquals("EVENING", max3d.trainingScope)
        assertEquals("EVENING", max3dSpecial.trainingScope)
        assertEquals("EVENING", max3dPro.trainingScope)
        assertEquals("EVENING", max3dProSpecial.trainingScope)

        assertEquals("ALL_PRIZES", max3d.featureScope)
        assertEquals("SPECIAL_ONLY", max3dSpecial.featureScope)
        assertEquals("ALL_PRIZES", max3dPro.featureScope)
        assertEquals("SPECIAL_ONLY", max3dProSpecial.featureScope)
        assertEquals(max3d.poolId, max3dSpecial.poolId)
        assertNotEquals(max3d.schema.schemaId, max3dSpecial.schema.schemaId)
        assertNotEquals(max3d.poolId, max3dPro.poolId)
        assertNotEquals(max3d.schema.schemaId, max3dPro.schema.schemaId)
        assertNotEquals(max3dSpecial.schema.schemaId, max3dProSpecial.schema.schemaId)
        assertEquals(540, mega.schema.fields.size)
        assertEquals(1_320, power.schema.fields.size)
        assertEquals(752, lotto.schema.fields.size)
        assertEquals(4_000, max3d.schema.fields.size)
        assertEquals(4_000, max3dSpecial.schema.fields.size)
        assertEquals(4_000, max3dPro.schema.fields.size)
        assertEquals(4_000, max3dProSpecial.schema.fields.size)

        models.forEach { model ->
            assertEquals(
                model.schema.fields.map { it.fieldId },
                model.catalog.definitions.map { it.fieldId }
            )
            assertTrue(model.catalog.definitions.all {
                it.approvalStatus == FeatureDefinitionApproval.DRAFT &&
                    it.approvalReference == null &&
                    it.approvedBy == null &&
                    it.approvedAt == null
            })
            assertTrue(FeatureSchemaCodec.validate(model.schema) == null)
            assertTrue(FeatureSemanticCatalogCodec.validate(model.schema, model.catalog) == null)
        }

        val lottoFields = lotto.catalog.definitions.map { it.fieldId }.toSet()
        assertTrue("MAIN.35.FREQUENCY.15D" in lottoFields)
        assertTrue("BONUS.12.GAP.90D" in lottoFields)
        assertTrue("SPECIAL.55.FREQUENCY.3M" in power.catalog.definitions.map { it.fieldId })
        assertTrue("CODE.007.ALL_PRIZES.FREQUENCY.ALL" in max3d.catalog.definitions.map { it.fieldId })
        assertTrue("CODE.007.SPECIAL_ONLY.FREQUENCY.ALL" in max3dSpecial.catalog.definitions.map { it.fieldId })
    }

    @Test
    fun everyCatalogFormulaHasExactlyOneRegisteredDeterministicCalculator() {
        val formulaIdentities = StandardFeatureModelCatalogRegistry.models
            .flatMap { it.catalog.definitions }
            .map { FeatureFormulaIdentity(it.formulaId, it.formulaVersion) }
            .toSet()
        val calculatorIdentities = StandardFeatureModelCatalogRegistry.calculators.map {
            FeatureFormulaIdentity(it.formulaId, it.formulaVersion)
        }

        assertEquals(8, calculatorIdentities.size)
        assertEquals(calculatorIdentities.size, calculatorIdentities.distinct().size)
        assertEquals(formulaIdentities, calculatorIdentities.toSet())
    }

    @Test
    fun numberFeaturesUseTheirOwnMainAndSpecialChannelsAndExactBaseline() {
        val draws = listOf(
            numberDraw(
                "POWER_6_55", "power-1", "2026-12-01T11:00:00Z", "EVENING",
                listOf("1", "2", "3", "4", "5", "6"), "11"
            ),
            numberDraw(
                "POWER_6_55", "power-2", "2026-12-03T11:00:00Z", "EVENING",
                listOf("2", "3", "4", "5", "6", "7"), "12"
            )
        )
        val context = FeatureCalculationContext(
            targetIdentity = DrawIdentity(
                "POWER_6_55", "power-target", Instant.parse("2026-12-05T11:00:00Z"), "EVENING"
            ),
            featureCutoffAt = draws.last().identity.drawAt,
            inputDraws = draws,
            calendarZone = ZoneId.of("Asia/Ho_Chi_Minh")
        )
        val model = StandardFeatureModelCatalogRegistry.models.single { it.productId == "POWER_6_55" }
        val byId = model.catalog.definitions.associateBy { it.fieldId }

        fun value(fieldId: String): Double {
            val definition = requireNotNull(byId[fieldId])
            return requireNotNull(
                calculator(definition.formulaId).calculate(definition, context)
            )
        }

        assertEquals(2.0, value("MAIN.02.FREQUENCY.3M"), 0.0)
        assertEquals(3.0, value("MAIN.02.DENSITY.3M"), 0.0)
        val p = 6.0 / 55.0
        val expected = 2.0 * p
        val variance = 2.0 * p * (1.0 - p)
        assertEquals(
            (2.0 - expected) / sqrt(variance),
            value("MAIN.02.HEAVY_LIGHT.3M"),
            1e-12
        )
        assertEquals(1.0, value("MAIN.02.GAP.3M"), 0.0)

        assertEquals(1.0, value("SPECIAL.12.FREQUENCY.3M"), 0.0)
        assertEquals(1.0, value("SPECIAL.12.DENSITY.3M"), 0.0)
        assertEquals(1.0, value("SPECIAL.12.GAP.3M"), 0.0)
    }

    @Test
    fun threeDigitFeaturesKeepZeroPaddingAndPoolAllTwentyPrizeValues() {
        val first = (0..19).map { it.toString().padStart(3, '0') }
        val second = (100..119).map { it.toString().padStart(3, '0') }
        val draws = listOf(
            threeDigitDraw("max3d-1", "2026-12-01T11:00:00Z", first),
            threeDigitDraw("max3d-2", "2026-12-03T11:00:00Z", second)
        )
        val context = FeatureCalculationContext(
            targetIdentity = DrawIdentity(
                "MAX_3D", "max3d-target", Instant.parse("2026-12-05T11:00:00Z"), "EVENING"
            ),
            featureCutoffAt = draws.last().identity.drawAt,
            inputDraws = draws,
            calendarZone = ZoneId.of("Asia/Ho_Chi_Minh")
        )
        val model = StandardFeatureModelCatalogRegistry.models.single {
            it.productId == "MAX_3D" && it.featureScope == "ALL_PRIZES"
        }
        val byId = model.catalog.definitions.associateBy { it.fieldId }

        fun value(fieldId: String): Double {
            val definition = requireNotNull(byId[fieldId])
            return requireNotNull(
                calculator(definition.formulaId).calculate(definition, context)
            )
        }

        assertEquals(1.0, value("CODE.007.ALL_PRIZES.FREQUENCY.ALL"), 0.0)
        assertEquals(2.0, value("CODE.007.ALL_PRIZES.DENSITY.ALL"), 0.0)
        assertEquals(0.96, value("CODE.007.ALL_PRIZES.HEAVY_LIGHT.ALL"), 1e-12)
        assertEquals(2.0, value("CODE.007.ALL_PRIZES.GAP.ALL"), 0.0)
        assertTrue(byId.containsKey("CODE.000.ALL_PRIZES.FREQUENCY.ALL"))
        assertTrue(byId.containsKey("CODE.999.ALL_PRIZES.GAP.ALL"))

        val specialModel = StandardFeatureModelCatalogRegistry.models.single {
            it.productId == "MAX_3D" && it.featureScope == "SPECIAL_ONLY"
        }
        val specialDefinitions = specialModel.catalog.definitions.associateBy { it.fieldId }
        fun specialValue(fieldId: String): Double {
            val definition = requireNotNull(specialDefinitions[fieldId])
            return requireNotNull(calculator(definition.formulaId).calculate(definition, context))
        }
        assertEquals(0.0, specialValue("CODE.007.SPECIAL_ONLY.FREQUENCY.ALL"), 0.0)
        assertEquals(0.0, specialValue("CODE.007.SPECIAL_ONLY.DENSITY.ALL"), 0.0)
        assertEquals(-0.004, specialValue("CODE.007.SPECIAL_ONLY.HEAVY_LIGHT.ALL"), 1e-12)
        assertEquals(3.0, specialValue("CODE.007.SPECIAL_ONLY.GAP.ALL"), 0.0)
    }

    @Test
    fun expandingPriorHistoryCatalogRoundTripsWithoutChangingV1Support() {
        val schema = FeatureSchemaCodec.create(
            productId = "MEGA_6_45",
            poolId = LotteryDataPool.MEGA_POOL.poolId,
            drawSlot = "EVENING",
            schemaVersion = "all-history-test-v1",
            fields = listOf(FeatureFieldDefinition("feature.alpha"))
        )
        val definition = FeatureSemanticDefinition(
            fieldId = "feature.alpha",
            displayName = "All prior draws",
            description = "Uses every source draw strictly before the target in the exact snapshot.",
            formulaId = "test.all-history",
            formulaVersion = "test-v1",
            formulaExpression = "all source draws before target",
            valueType = FeatureSemanticValueType.FLOAT64,
            unit = "draws",
            sourcePolicy = FeatureSemanticSourcePolicy.VERIFIED_CANONICAL_SNAPSHOT_DRAWS,
            lookback = FeatureLookbackWindow.AllAvailablePriorHistory,
            cutoffPolicy = FeatureCutoffPolicy.SOURCE_DRAWS_NOT_AFTER_FEATURE_CUTOFF_AND_STRICTLY_BEFORE_TARGET,
            missingValuePolicy = FeatureMissingValuePolicy.REJECT_SAMPLE
        )
        val catalog = FeatureSemanticCatalogCodec.create(schema, "catalog-v2", listOf(definition))
        val bytes = FeatureSemanticCatalogCodec.encode(schema, catalog)
        val restored = FeatureSemanticCatalogCodec.decode(schema, bytes)

        assertEquals(catalog.catalogId, restored.catalogId)
        assertEquals(FeatureLookbackWindow.AllAvailablePriorHistory, restored.definitions.single().lookback)
        assertTrue(FeatureSemanticCatalogCodec.validate(schema, restored) == null)
    }

    @Test
    fun expandingPriorHistoryBuilderUsesOnlyEarlierDrawsAndReplaysDeterministically() {
        val times = listOf(
            Instant.parse("2026-12-01T11:00:00Z"),
            Instant.parse("2026-12-02T11:00:00Z"),
            Instant.parse("2026-12-03T11:00:00Z")
        )
        val draws = times.mapIndexed { index, at ->
            val id = "all-history-" + index
            numberDraw(
                "MEGA_6_45",
                id,
                at.toString(),
                "EVENING",
                (1..6).map { it.toString() }
            )
        }
        val snapshot = DatasetSnapshotCodec.create(
            productId = "MEGA_6_45",
            poolId = LotteryDataPool.MEGA_POOL.poolId,
            drawSlot = "EVENING",
            cutoffAt = times.last(),
            draws = draws
        )
        val schema = FeatureSchemaCodec.create(
            productId = snapshot.productId,
            poolId = snapshot.poolId,
            drawSlot = snapshot.drawSlot,
            schemaVersion = "all-history-builder-v1",
            fields = listOf(FeatureFieldDefinition("feature.history.draw-count"))
        )
        val approvalAt = Instant.parse("2026-12-04T00:00:00Z")
        val definition = FeatureSemanticDefinition(
            fieldId = "feature.history.draw-count",
            displayName = "Prior draw count",
            description = "Test-only expanding-window builder feature.",
            formulaId = "test.prior-count",
            formulaVersion = "test-v1",
            formulaExpression = "count(source draws before target)",
            valueType = FeatureSemanticValueType.FLOAT64,
            unit = "draws",
            sourcePolicy = FeatureSemanticSourcePolicy.VERIFIED_CANONICAL_SNAPSHOT_DRAWS,
            lookback = FeatureLookbackWindow.AllAvailablePriorHistory,
            cutoffPolicy = FeatureCutoffPolicy.SOURCE_DRAWS_NOT_AFTER_FEATURE_CUTOFF_AND_STRICTLY_BEFORE_TARGET,
            missingValuePolicy = FeatureMissingValuePolicy.REJECT_SAMPLE,
            approvalStatus = FeatureDefinitionApproval.APPROVED,
            approvalReference = "ISOLATED-UNIT-TEST",
            approvedBy = "test-only",
            approvedAt = approvalAt
        )
        val catalog = FeatureSemanticCatalogCodec.create(schema, "all-history-builder-test-v1", listOf(definition))
        val countCalculator = object : FeatureValueCalculator {
            override val formulaId = "test.prior-count"
            override val formulaVersion = "test-v1"
            override fun calculate(
                definition: FeatureSemanticDefinition,
                context: FeatureCalculationContext
            ) = context.inputDraws.size.toDouble()
        }
        val builder = DeterministicFeatureDatasetBuilder(ZoneId.of("Asia/Ho_Chi_Minh"))

        val first = builder.build(snapshot, schema, catalog, listOf(countCalculator))
        val replay = builder.build(snapshot, schema, catalog, listOf(countCalculator))

        assertTrue(first is FeatureDatasetBuildResult.BUILT)
        assertTrue(replay is FeatureDatasetBuildResult.BUILT)
        val dataset = (first as FeatureDatasetBuildResult.BUILT).dataset
        val replayDataset = (replay as FeatureDatasetBuildResult.BUILT).dataset
        assertEquals(dataset.datasetId, replayDataset.datasetId)
        assertEquals(listOf(1.0, 2.0), dataset.samples.map { it.values.single() })
        assertEquals(listOf("all-history-0", "all-history-0,all-history-1"),
            dataset.samples.map { it.sourceDraws.joinToString(",") { identity -> identity.drawId } })
        assertTrue(dataset.samples.all {
            it.featureCutoffAt.isBefore(it.targetIdentity.drawAt)
        })
        assertFalse(dataset.samples.any {
            it.sourceDraws.any { source -> !source.drawAt.isBefore(it.targetIdentity.drawAt) }
        })
    }
}
