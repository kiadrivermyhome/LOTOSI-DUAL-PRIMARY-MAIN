package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ClassicalModelDataAdaptersTest {
    private data class Fixture(
        val snapshot: DatasetSnapshot,
        val dataset: FeatureDataset,
        val catalog: FeatureSemanticCatalog,
        val target: DrawIdentity
    )

    private fun digest(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun catalog(model: StandardFeatureModelCatalog, approved: Boolean): FeatureSemanticCatalog =
        if (!approved) model.catalog else FeatureSemanticCatalogCodec.create(
            model.schema,
            model.catalog.catalogVersion,
            model.catalog.definitions.map {
                it.copy(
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
            else -> error("Unknown fixture product.")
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
        approved: Boolean = true,
        drawCount: Int = 161
    ): Fixture {
        val standard = StandardFeatureModelCatalogRegistry.models.single {
            it.productId == productId && it.featureScope == featureScope
        }
        val catalog = catalog(standard, approved)
        val poolId = requireNotNull(LotteryDataPool.forProduct(productId)).poolId
        val snapshotScope = if (productId == "LOTTO_5_35") {
            DatasetSnapshotScope.ALL_SESSIONS
        } else "EVENING"

        val draws = drawTimes(productId).take(drawCount).mapIndexed { index, (at, slot) ->
            val drawId = (1594 + index).toString().padStart(5, '0')
            DatasetSnapshotDraw(
                DrawIdentity(productId, drawId, Instant.parse(at), slot),
                payload(productId, index),
                mapOf(
                    PrimarySource.XSKT_COM_VN.name to digest("XSKT:" + drawId),
                    PrimarySource.MINH_CHINH.name to digest("MINH_CHINH:" + drawId)
                )
            )
        }
        val snapshot = DatasetSnapshotCodec.create(
            productId, poolId, snapshotScope, draws.last().identity.drawAt, draws
        )
        val samples = draws.drop(1).mapIndexed { sampleIndex, draw ->
            val targetIndex = sampleIndex + 1
            val sourceDraws = draws.take(targetIndex).map { it.identity }
            val lineage = catalog.definitions.groupBy { it.lookback }.values.map { definitions ->
                FeatureFieldSourceLineage(definitions.map { it.fieldId }, sourceDraws)
            }
            FeatureSample(
                targetIdentity = draw.identity,
                featureCutoffAt = sourceDraws.last().drawAt,
                sourceDraws = sourceDraws,
                values = List(standard.schema.fields.size) { index ->
                    (sampleIndex + 1 + index % 7).toDouble()
                },
                fieldLineage = lineage
            )
        }
        val dataset = FeatureDatasetCodec.create(snapshot, standard.schema, samples, catalog.catalogId)
        return Fixture(snapshot, dataset, catalog, draws.last().identity)
    }

    @Test
    fun arimaMegaUsesOnlyStrictlyPriorDrawsAndKeepsTargetSeparate() {
        val f = fixture("MEGA_6_45", "NUMBER_CHANNELS")
        val result = ArimaTrainingSeriesBuilder.build(f.snapshot, BuildArimaSeriesRequest("AI_MEGA", f.target))
        assertTrue(result is ArimaSeriesResult.BUILT)
        val series = (result as ArimaSeriesResult.BUILT).series
        assertEquals(45, series.size)
        val seven = series.single { it.candidateId == "7" && it.channelId == "MAIN" }
        assertEquals(160, seven.priorHistory.size)
        assertTrue(seven.priorHistory.all { it.identity.drawAt.isBefore(f.target.drawAt) })
        assertFalse(seven.priorHistory.any { it.identity == f.target })
        assertTrue(seven.target.hit)
    }

    @Test
    fun arimaPowerKeepsMainAndSpecialChannelsSeparate() {
        val f = fixture("POWER_6_55", "NUMBER_CHANNELS")
        val result = ArimaTrainingSeriesBuilder.build(f.snapshot, BuildArimaSeriesRequest("AI_POWER", f.target))
        assertTrue(result is ArimaSeriesResult.BUILT)
        val series = (result as ArimaSeriesResult.BUILT).series
        assertEquals(110, series.size)
        assertTrue(series.single { it.candidateId == "55" && it.channelId == "SPECIAL" }.target.hit)
        assertFalse(series.single { it.candidateId == "55" && it.channelId == "MAIN" }.target.hit)
    }

    @Test
    fun arimaLottoRetainsBothSessionsAndIndependentBonus() {
        val f = fixture("LOTTO_5_35", "NUMBER_CHANNELS")
        val result = ArimaTrainingSeriesBuilder.build(f.snapshot, BuildArimaSeriesRequest("AI_LOTTO", f.target))
        assertTrue(result is ArimaSeriesResult.BUILT)
        val series = (result as ArimaSeriesResult.BUILT).series
        assertEquals(47, series.size)
        val main = series.single { it.candidateId == "1" && it.channelId == "MAIN" }
        val bonus = series.single { it.candidateId == "1" && it.channelId == "BONUS" }
        assertEquals("NIGHT_21", main.target.identity.drawSlot)
        assertEquals(160, main.priorHistory.size)
        assertEquals(listOf("DAY_13", "NIGHT_21", "DAY_13"), main.priorHistory.takeLast(3).map { it.identity.drawSlot })
        assertTrue(main.target.hit && bonus.target.hit)
    }

    @Test
    fun arimaThreeDigitKeepsLeadingZeroAndPrizeGroupMultiplicity() {
        val f = fixture("MAX_3D", "ALL_PRIZES")
        val result = ArimaTrainingSeriesBuilder.build(
            f.snapshot, BuildArimaSeriesRequest("AI_MAX3D", f.target, ThreeDigitTrainingScope.ALL_PRIZES)
        )
        assertTrue(result is ArimaSeriesResult.BUILT)
        val zero = (result as ArimaSeriesResult.BUILT).series.single { it.candidateId == "000" }
        assertEquals(2, zero.target.occurrenceCount)
        assertEquals(2, zero.target.prizeGroupCounts["SPECIAL"])
        assertEquals("ALL_PRIZES", zero.scopeId)
    }

    @Test
    fun tabularMegaSelectsCandidateSpecificOrderedColumnsAndLabel() {
        val f = fixture("MEGA_6_45", "NUMBER_CHANNELS")
        val result = TabularTrainingExampleBuilder.build(
            f.snapshot, f.dataset, f.catalog,
            BuildTabularExampleRequest("AI_MEGA", f.target, f.dataset.schema.schemaId, f.catalog.catalogId)
        )
        assertTrue(result is TabularExampleResult.BUILT)
        val example = (result as TabularExampleResult.BUILT).example
        assertEquals(45, example.rows.size)
        val seven = example.rows.single { it.candidateId == "7" }
        assertTrue(seven.fieldIds.all { it.startsWith("MAIN.07.") })
        assertEquals(12, seven.fieldIds.size)
        assertTrue(seven.labels.single().hit)
    }

    @Test
    fun tabularPowerAndLottoKeepIndependentChannelsAndTargetSlot() {
        val power = fixture("POWER_6_55", "NUMBER_CHANNELS")
        val powerResult = TabularTrainingExampleBuilder.build(
            power.snapshot, power.dataset, power.catalog,
            BuildTabularExampleRequest("AI_POWER", power.target, power.dataset.schema.schemaId, power.catalog.catalogId)
        )
        assertTrue(powerResult is TabularExampleResult.BUILT)
        val powerRows = (powerResult as TabularExampleResult.BUILT).example.rows
        assertEquals(110, powerRows.size)
        assertTrue(powerRows.single { it.channelId == "SPECIAL" && it.candidateId == "55" }.labels.single().hit)

        val lotto = fixture("LOTTO_5_35", "NUMBER_CHANNELS")
        val lottoResult = TabularTrainingExampleBuilder.build(
            lotto.snapshot, lotto.dataset, lotto.catalog,
            BuildTabularExampleRequest("AI_LOTTO", lotto.target, lotto.dataset.schema.schemaId, lotto.catalog.catalogId)
        )
        assertTrue(lottoResult is TabularExampleResult.BUILT)
        val lottoExample = (lottoResult as TabularExampleResult.BUILT).example
        assertEquals("NIGHT_21", lottoExample.targetIdentity.drawSlot)
        assertEquals(47, lottoExample.rows.size)
        assertTrue(lottoExample.rows.single { it.channelId == "MAIN" && it.candidateId == "1" }.labels.single().hit)
        assertTrue(lottoExample.rows.single { it.channelId == "BONUS" && it.candidateId == "1" }.labels.single().hit)
    }

    @Test
    fun tabularThreeDigitPreservesZeroPaddingAndPrizeGroupCounts() {
        val f = fixture("MAX_3D_PRO", "ALL_PRIZES")
        val result = TabularTrainingExampleBuilder.build(
            f.snapshot, f.dataset, f.catalog,
            BuildTabularExampleRequest(
                "AI_MAX3D_PRO", f.target, f.dataset.schema.schemaId, f.catalog.catalogId,
                ThreeDigitTrainingScope.ALL_PRIZES
            )
        )
        assertTrue(result is TabularExampleResult.BUILT)
        val example = (result as TabularExampleResult.BUILT).example
        assertEquals(1_000, example.rows.size)
        val zero = example.rows.single { it.candidateId == "000" }
        assertTrue(zero.fieldIds.all { it.startsWith("CODE.000.ALL_PRIZES.") })
        assertEquals(listOf("SPECIAL", "FIRST", "SECOND", "THIRD"), zero.labels.map { it.channelOrPrizeGroup })
        assertEquals(listOf(2, 0, 0, 0), zero.labels.map { it.occurrenceCount })
    }

    @Test
    fun draftCatalogIsRejectedByTabularAdapter() {
        val f = fixture("MEGA_6_45", "NUMBER_CHANNELS", approved = false)
        val result = TabularTrainingExampleBuilder.build(
            f.snapshot, f.dataset, f.catalog,
            BuildTabularExampleRequest("AI_MEGA", f.target, f.dataset.schema.schemaId, f.catalog.catalogId)
        )
        assertTrue(result is TabularExampleResult.REJECTED)
        assertTrue((result as TabularExampleResult.REJECTED).reason.contains("not approved"))
    }

    @Test
    fun bothClassicalTrainingAdaptersAccept160ContiguousDrawsWhenCatalogLookbackFits() {
        val f = fixture("MEGA_6_45", "NUMBER_CHANNELS", drawCount = 160)
        val arima = ArimaTrainingSeriesBuilder.build(
            f.snapshot, BuildArimaSeriesRequest("AI_MEGA", f.target)
        )
        val tabular = TabularTrainingExampleBuilder.build(
            f.snapshot, f.dataset, f.catalog,
            BuildTabularExampleRequest("AI_MEGA", f.target, f.dataset.schema.schemaId, f.catalog.catalogId)
        )

        assertTrue(arima is ArimaSeriesResult.BUILT)
        val series = (arima as ArimaSeriesResult.BUILT).series
        assertEquals(45, series.size)
        assertEquals(159, series.first().priorHistory.size)
        assertEquals(f.target, series.first().target.identity)

        assertTrue(tabular is TabularExampleResult.BUILT)
        assertEquals(45, (tabular as TabularExampleResult.BUILT).example.rows.size)
        assertEquals(f.target, tabular.example.targetIdentity)
    }

    @Test
    fun threeDigitModelCannotCrossLoadOtherProductScope() {
        val f = fixture("MAX_3D", "SPECIAL_ONLY")
        val result = ArimaTrainingSeriesBuilder.build(
            f.snapshot,
            BuildArimaSeriesRequest("AI_MAX3D_PRO", f.target, ThreeDigitTrainingScope.SPECIAL_ONLY)
        )
        assertTrue(result is ArimaSeriesResult.REJECTED)
    }
}
