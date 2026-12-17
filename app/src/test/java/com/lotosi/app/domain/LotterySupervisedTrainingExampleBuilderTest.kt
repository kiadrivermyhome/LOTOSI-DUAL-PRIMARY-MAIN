package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class LotterySupervisedTrainingExampleBuilderTest {
    private data class Fixture(
        val snapshot: DatasetSnapshot,
        val dataset: FeatureDataset,
        val catalog: FeatureSemanticCatalog,
        val targetIdentity: DrawIdentity
    )

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun approvedCatalog(model: StandardFeatureModelCatalog): FeatureSemanticCatalog =
        FeatureSemanticCatalogCodec.create(
            model.schema,
            model.catalog.catalogVersion,
            model.catalog.definitions.map { definition ->
                definition.copy(
                    approvalStatus = FeatureDefinitionApproval.APPROVED,
                    approvalReference = "TEST-APPROVAL-" + model.productId + "-" + model.featureScope,
                    approvedBy = "LOTOSI_TEST_REVIEWER",
                    approvedAt = Instant.parse("2026-12-10T00:00:00Z")
                )
            }
        )

    private fun payload(productId: String, index: Int): LotteryResultPayload =
        when (productId) {
            "MEGA_6_45" -> LotteryResultPayload.NumberDraw(
                productId, listOf("7", "9", "11", "13", "15", "17")
            )
            "POWER_6_55" -> LotteryResultPayload.NumberDraw(
                productId, listOf("1", "2", "3", "4", "5", "6"), "55"
            )
            "LOTTO_5_35" -> LotteryResultPayload.NumberDraw(
                productId, listOf("1", "8", "15", "22", "29"), "1"
            )
            "MAX_3D", "MAX_3D_PRO" -> LotteryResultPayload.ThreeDigitDraw(
                productId,
                mapOf(
                    "SPECIAL" to listOf("000", if (index % 2 == 0) "000" else "007"),
                    "FIRST" to listOf("001", "002", "003", "004"),
                    "SECOND" to listOf("010", "011", "012", "013", "014", "015"),
                    "THIRD" to listOf("100", "101", "102", "103", "104", "105", "106", "107")
                )
            )
            else -> error("Unknown product fixture.")
        }

    private fun drawTimes(productId: String): List<Pair<String, String>> {
        val product = LotteryProduct.entries.single { it.productId == productId }
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val sessions = generateSequence(LocalDate.of(2025, 1, 1)) { it.plusDays(1) }
            .flatMap { date ->
                product.drawSlots.asSequence()
                    .filter { product.isScheduled(date.dayOfWeek, it.slotId) }
                    .sortedBy { it.windowStart }
                    .map { slot ->
                        date.atTime(slot.windowStart).atZone(zone).toInstant().toString() to slot.slotId
                    }
            }
        val productStream = if (productId == "LOTTO_5_35") sessions.drop(1) else sessions
        return productStream.take(161).toList()
    }

    private fun fixture(
        productId: String,
        featureScope: String,
        drawCount: Int = 161
    ): Fixture {
        val model = StandardFeatureModelCatalogRegistry.models.single {
            it.productId == productId && it.featureScope == featureScope
        }
        val catalog = approvedCatalog(model)
        assertTrue(FeatureSemanticCatalogCodec.isApprovedForBuild(model.schema, catalog))
        assertEquals(
            null,
            StandardFeatureModelCatalogRegistry.validateStandardCatalogSemantics(model.schema, catalog)
        )

        val poolId = requireNotNull(LotteryDataPool.forProduct(productId)).poolId
        val slotScope = if (productId == "LOTTO_5_35") {
            DatasetSnapshotScope.ALL_SESSIONS
        } else {
            "EVENING"
        }
        val draws = drawTimes(productId).take(drawCount).mapIndexed { index, (atText, slot) ->
            val firstId = when (productId) {
                "MEGA_6_45" -> 1594
                "POWER_6_55" -> 1430
                "LOTTO_5_35" -> 1041
                "MAX_3D" -> 1164
                "MAX_3D_PRO" -> 811
                else -> error("Unknown fixture product.")
            }
            val drawId = (firstId + index).toString().padStart(5, '0')
            DatasetSnapshotDraw(
                identity = DrawIdentity(productId, drawId, Instant.parse(atText), slot),
                payload = payload(productId, index),
                evidenceRecordIdsBySource = mapOf(
                    PrimarySource.XSKT_COM_VN.name to sha256("XSKT:" + drawId),
                    PrimarySource.MINH_CHINH.name to sha256("MINH_CHINH:" + drawId)
                )
            )
        }
        val snapshot = DatasetSnapshotCodec.create(
            productId = productId,
            poolId = poolId,
            drawSlot = slotScope,
            cutoffAt = draws.last().identity.drawAt,
            draws = draws
        )

        val samples = draws.drop(1).mapIndexed { sampleIndex, target ->
            val targetIndex = sampleIndex + 1
            val sourceDraws = draws.take(targetIndex).map { it.identity }
            val lineageGroups = catalog.definitions.groupBy { it.lookback }.values.map { definitions ->
                FeatureFieldSourceLineage(
                    fieldIds = definitions.map { it.fieldId },
                    sourceDraws = sourceDraws
                )
            }
            FeatureSample(
                targetIdentity = target.identity,
                featureCutoffAt = sourceDraws.last().drawAt,
                sourceDraws = sourceDraws,
                values = List(model.schema.fields.size) { fieldIndex ->
                    (sampleIndex + 1 + fieldIndex % 7).toDouble()
                },
                fieldLineage = lineageGroups
            )
        }
        val dataset = FeatureDatasetCodec.create(
            snapshot, model.schema, samples, catalog.catalogId
        )
        return Fixture(snapshot, dataset, catalog, draws.last().identity)
    }

    @Test
    fun megaSupervisedExamplePairsSequenceWithExactTargetDrawFromSameSnapshot() {
        val fixture = fixture("MEGA_6_45", "NUMBER_CHANNELS")
        val result = LotterySupervisedTrainingExampleBuilder.build(
            fixture.snapshot,
            fixture.dataset,
            fixture.catalog,
            BuildLotterySupervisedTrainingExampleRequest(
                modelId = "AI_MEGA",
                targetIdentity = fixture.targetIdentity,
                windowLength = 2,
                expectedSchemaId = fixture.dataset.schema.schemaId,
                expectedCatalogId = fixture.catalog.catalogId
            )
        )
        assertTrue(result is LotterySupervisedTrainingExampleResult.BUILT)
        val example = (result as LotterySupervisedTrainingExampleResult.BUILT).example
        assertEquals("AI_MEGA", example.modelId)
        assertEquals(fixture.targetIdentity, example.targetIdentity)
        assertEquals(listOf(2, fixture.dataset.schema.fields.size), example.sequenceTensor.dimensions)
        assertTrue(example.target is NumberDrawTrainingTarget)
        val target = example.target as NumberDrawTrainingTarget
        assertEquals(6, target.main.values.sum())
        assertEquals(1, target.main.values[6])
        assertEquals(null, target.special)
        assertEquals(fixture.snapshot.snapshotId, example.sourceSnapshotId)
    }

    @Test
    fun lottoSupervisedExampleKeepsNightTargetAndIndependentBonusMayRepeatMain() {
        val fixture = fixture("LOTTO_5_35", "NUMBER_CHANNELS")
        val result = LotterySupervisedTrainingExampleBuilder.build(
            fixture.snapshot,
            fixture.dataset,
            fixture.catalog,
            BuildLotterySupervisedTrainingExampleRequest(
                modelId = "AI_LOTTO",
                targetIdentity = fixture.targetIdentity,
                windowLength = 2,
                expectedSchemaId = fixture.dataset.schema.schemaId,
                expectedCatalogId = fixture.catalog.catalogId
            )
        )
        assertTrue(result is LotterySupervisedTrainingExampleResult.BUILT)
        val example = (result as LotterySupervisedTrainingExampleResult.BUILT).example
        assertEquals("NIGHT_21", example.targetIdentity.drawSlot)
        assertEquals(
            listOf("DAY_13", "NIGHT_21"),
            example.sequenceTensor.windowTargetIdentities.map { it.drawSlot }
        )
        val target = example.target as NumberDrawTrainingTarget
        assertEquals("BONUS", target.special?.channelId)
        assertEquals(1, target.main.values[0])
        assertEquals(1, target.special?.values?.get(0))
    }

    @Test
    fun threeDigitSupervisedExampleMatchesApprovedPrizeScopeAndRetainsGroupCounts() {
        val allFixture = fixture("MAX_3D", "ALL_PRIZES")
        val allResult = LotterySupervisedTrainingExampleBuilder.build(
            allFixture.snapshot,
            allFixture.dataset,
            allFixture.catalog,
            BuildLotterySupervisedTrainingExampleRequest(
                modelId = "AI_MAX3D",
                targetIdentity = allFixture.targetIdentity,
                windowLength = 2,
                expectedSchemaId = allFixture.dataset.schema.schemaId,
                expectedCatalogId = allFixture.catalog.catalogId,
                threeDigitScope = ThreeDigitTrainingScope.ALL_PRIZES
            )
        )
        assertTrue(allResult is LotterySupervisedTrainingExampleResult.BUILT)
        val allTarget = (allResult as LotterySupervisedTrainingExampleResult.BUILT)
            .example.target as ThreeDigitTrainingTarget
        assertEquals(listOf("SPECIAL", "FIRST", "SECOND", "THIRD"), allTarget.groups.map { it.groupId })
        assertEquals(listOf(2, 4, 6, 8), allTarget.groups.map { it.counts.sum() })

        val specialFixture = fixture("MAX_3D_PRO", "SPECIAL_ONLY")
        val specialResult = LotterySupervisedTrainingExampleBuilder.build(
            specialFixture.snapshot,
            specialFixture.dataset,
            specialFixture.catalog,
            BuildLotterySupervisedTrainingExampleRequest(
                modelId = "AI_MAX3D_PRO",
                targetIdentity = specialFixture.targetIdentity,
                windowLength = 2,
                expectedSchemaId = specialFixture.dataset.schema.schemaId,
                expectedCatalogId = specialFixture.catalog.catalogId,
                threeDigitScope = ThreeDigitTrainingScope.SPECIAL_ONLY
            )
        )
        assertTrue(specialResult is LotterySupervisedTrainingExampleResult.BUILT)
        val specialTarget = (specialResult as LotterySupervisedTrainingExampleResult.BUILT)
            .example.target as ThreeDigitTrainingTarget
        assertEquals(listOf("SPECIAL"), specialTarget.groups.map { it.groupId })
        assertEquals(2, specialTarget.groups.single().counts.sum())
        assertEquals(2, specialTarget.groups.single().counts[0])
    }

    @Test
    fun draftCatalogCannotProduceSupervisedTrainingExample() {
        val model = StandardFeatureModelCatalogRegistry.models.single {
            it.productId == "MEGA_6_45" && it.featureScope == "NUMBER_CHANNELS"
        }
        val targetCatalog = model.catalog
        val draws = drawTimes("MEGA_6_45").mapIndexed { index, (at, slot) ->
            val drawId = (1594 + index).toString().padStart(5, '0')
            DatasetSnapshotDraw(
                DrawIdentity("MEGA_6_45", drawId, Instant.parse(at), slot),
                payload("MEGA_6_45", index),
                mapOf(
                    PrimarySource.XSKT_COM_VN.name to sha256("X:" + drawId),
                    PrimarySource.MINH_CHINH.name to sha256("M:" + drawId)
                )
            )
        }
        val snapshot = DatasetSnapshotCodec.create(
            "MEGA_6_45", model.poolId, "EVENING", draws.last().identity.drawAt, draws
        )
        val samples = draws.drop(1).mapIndexed { index, target ->
            val sources = draws.take(index + 1).map { it.identity }
            FeatureSample(
                target.identity,
                sources.last().drawAt,
                sources,
                List(model.schema.fields.size) { 0.0 },
                targetCatalog.definitions.groupBy { it.lookback }.values.map { definitions ->
                    FeatureFieldSourceLineage(definitions.map { it.fieldId }, sources)
                }
            )
        }
        val dataset = FeatureDatasetCodec.create(snapshot, model.schema, samples, targetCatalog.catalogId)
        val result = LotterySupervisedTrainingExampleBuilder.build(
            snapshot, dataset, targetCatalog,
            BuildLotterySupervisedTrainingExampleRequest(
                "AI_MEGA", draws.last().identity, 2, model.schema.schemaId, targetCatalog.catalogId
            )
        )
        assertTrue(result is LotterySupervisedTrainingExampleResult.REJECTED)
        assertTrue(
            (result as LotterySupervisedTrainingExampleResult.REJECTED).reason.contains("not approved")
        )
    }

    @Test
    fun supervisedTrainingBuilderAccepts160DrawSnapshotWhenFeatureLookbackFits() {
        val f = fixture("MEGA_6_45", "NUMBER_CHANNELS", drawCount = 160)
        val result = LotterySupervisedTrainingExampleBuilder.build(
            f.snapshot,
            f.dataset,
            f.catalog,
            BuildLotterySupervisedTrainingExampleRequest(
                "AI_MEGA", f.targetIdentity, 2,
                f.dataset.schema.schemaId, f.catalog.catalogId
            )
        )

        assertTrue("A valid 160-draw contiguous input should be accepted: $result",
            result is LotterySupervisedTrainingExampleResult.BUILT)
        val example = (result as LotterySupervisedTrainingExampleResult.BUILT).example
        assertEquals(f.targetIdentity, example.targetIdentity)
        assertEquals(f.snapshot.snapshotId, example.sourceSnapshotId)
        assertEquals(listOf(2, f.dataset.schema.fields.size), example.sequenceTensor.dimensions)
    }

    @Test
    fun snapshotPayloadOrProductMismatchCannotBeJoinedToFeatureSample() {
        val fixture = fixture("MEGA_6_45", "NUMBER_CHANNELS")
        val wrongSnapshot = DatasetSnapshotCodec.create(
            productId = "MEGA_6_45",
            poolId = LotteryDataPool.MEGA_POOL.poolId,
            drawSlot = "EVENING",
            cutoffAt = fixture.snapshot.cutoffAt.plusSeconds(1),
            draws = fixture.snapshot.draws.mapIndexed { index, draw ->
                if (index == fixture.snapshot.draws.lastIndex) {
                    draw.copy(payload = payload("MEGA_6_45", 0))
                } else draw
            }
        )
        val result = LotterySupervisedTrainingExampleBuilder.build(
            wrongSnapshot,
            fixture.dataset,
            fixture.catalog,
            BuildLotterySupervisedTrainingExampleRequest(
                "AI_MEGA", fixture.targetIdentity, 2,
                fixture.dataset.schema.schemaId, fixture.catalog.catalogId
            )
        )
        assertTrue(result is LotterySupervisedTrainingExampleResult.REJECTED)
    }
}
