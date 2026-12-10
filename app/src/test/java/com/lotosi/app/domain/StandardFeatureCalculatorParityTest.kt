package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * Numerical parity checks for the registered P3 candidate calculators.
 *
 * These tests characterize the current DRAFT formula implementation only.
 * They do not approve any catalog definition or enable production feature builds.
 */
class StandardFeatureCalculatorParityTest {
    private val evidence = mapOf(
        PrimarySource.XSKT_COM_VN.name to "a".repeat(64),
        PrimarySource.MINH_CHINH.name to "b".repeat(64)
    )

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
        evidenceRecordIdsBySource = evidence
    )

    private fun threeDigitDraw(
        drawId: String,
        at: String,
        special: List<String>,
        first: List<String>,
        second: List<String>,
        third: List<String>,
        productId: String = LotteryProduct.MAX_3D.productId
    ) = DatasetSnapshotDraw(
        identity = DrawIdentity(
            productId,
            drawId,
            Instant.parse(at),
            "EVENING"
        ),
        payload = LotteryResultPayload.ThreeDigitDraw(
            productId,
            mapOf(
                "SPECIAL" to special,
                "FIRST" to first,
                "SECOND" to second,
                "THIRD" to third
            )
        ),
        evidenceRecordIdsBySource = evidence
    )

    private fun context(
        productId: String,
        targetSlot: String,
        draws: List<DatasetSnapshotDraw>
    ): FeatureCalculationContext {
        require(draws.isNotEmpty())
        val cutoff = draws.last().identity.drawAt
        return FeatureCalculationContext(
            targetIdentity = DrawIdentity(
                productId,
                "target-not-in-history",
                cutoff.plusSeconds(86_400),
                targetSlot
            ),
            featureCutoffAt = cutoff,
            inputDraws = draws,
            calendarZone = ZoneId.of("Asia/Ho_Chi_Minh")
        )
    }

    private fun value(
        productId: String,
        featureScope: String,
        fieldId: String,
        context: FeatureCalculationContext
    ): Double {
        val model = StandardFeatureModelCatalogRegistry.models.single {
            it.productId == productId && it.featureScope == featureScope
        }
        val definition = model.catalog.definitions.single { it.fieldId == fieldId }
        val calculator = StandardFeatureModelCatalogRegistry.calculators.single {
            it.formulaId == definition.formulaId &&
                it.formulaVersion == definition.formulaVersion
        }
        return assertNotNullAndReturn(calculator.calculate(definition, context))
    }

    private fun assertNotNullAndReturn(value: Double?): Double {
        assertNotNull("Registered candidate calculator returned null.", value)
        return requireNotNull(value)
    }

    @Test
    fun numericMainChannelCalculatorsMatchHandComputedFrequencyDensityHeavyLightAndGap() {
        val productId = LotteryProduct.MEGA_6_45.productId
        val history = listOf(
            numberDraw(
                productId, "mega-day-1", "2026-12-01T11:00:00Z", "EVENING",
                listOf("01", "02", "03", "05", "06", "08")
            ),
            numberDraw(
                productId, "mega-day-2", "2026-12-03T11:00:00Z", "EVENING",
                listOf("01", "02", "04", "05", "09", "10")
            )
        )
        val context = context(productId, "EVENING", history)

        assertEquals(
            2.0,
            value(productId, "NUMBER_CHANNELS", "MAIN.01.FREQUENCY.3M", context),
            0.0
        )
        // Candidate 03 has neighbours 02 twice and 04 once in the two-draw window.
        assertEquals(
            3.0,
            value(productId, "NUMBER_CHANNELS", "MAIN.03.DENSITY.3M", context),
            0.0
        )
        // N=2, p=6/45 and observedCount=2.
        assertEquals(
            3.605551275463989,
            value(productId, "NUMBER_CHANNELS", "MAIN.01.HEAVY_LIGHT.3M", context),
            1e-12
        )
        assertEquals(
            1.0,
            value(productId, "NUMBER_CHANNELS", "MAIN.01.GAP.3M", context),
            0.0
        )
        // No appearance in the window is represented as window size + 1.
        assertEquals(
            3.0,
            value(productId, "NUMBER_CHANNELS", "MAIN.11.GAP.3M", context),
            0.0
        )
    }

    @Test
    fun powerSpecialAndLottoBonusChannelsRemainSeparateFromMainNumbers() {
        val powerId = LotteryProduct.POWER_6_55.productId
        val powerHistory = listOf(
            numberDraw(
                powerId, "power-day-1", "2026-12-01T11:00:00Z", "EVENING",
                listOf("01", "02", "03", "04", "05", "55"), "54"
            ),
            numberDraw(
                powerId, "power-day-2", "2026-12-03T11:00:00Z", "EVENING",
                listOf("01", "02", "03", "04", "05", "06"), "55"
            )
        )
        val powerContext = context(powerId, "EVENING", powerHistory)
        assertEquals(
            1.0,
            value(powerId, "NUMBER_CHANNELS", "MAIN.55.FREQUENCY.3M", powerContext),
            0.0
        )
        assertEquals(
            1.0,
            value(powerId, "NUMBER_CHANNELS", "SPECIAL.55.FREQUENCY.3M", powerContext),
            0.0
        )
        // The SPECIAL probability is 1/55, independently of the six MAIN numbers.
        assertEquals(
            5.099927377841694,
            value(powerId, "NUMBER_CHANNELS", "SPECIAL.55.HEAVY_LIGHT.3M", powerContext),
            1e-12
        )

        val lottoId = LotteryProduct.LOTTO_5_35.productId
        val lottoHistory = listOf(
            numberDraw(
                lottoId, "lotto-day-1", "2026-12-01T06:00:00Z", "DAY_13",
                listOf("01", "02", "03", "04", "12"), "11"
            ),
            numberDraw(
                lottoId, "lotto-night-1", "2026-12-01T14:00:00Z", "NIGHT_21",
                listOf("01", "02", "03", "04", "05"), "12"
            )
        )
        val lottoContext = context(lottoId, "NIGHT_21", lottoHistory)
        assertEquals(
            setOf("DAY_13", "NIGHT_21"),
            lottoContext.inputDraws.map { it.identity.drawSlot }.toSet()
        )
        // MAIN statistics aggregate both draw sessions in the same ALL_SESSIONS input window.
        assertEquals(
            2.0,
            value(lottoId, "NUMBER_CHANNELS", "MAIN.01.FREQUENCY.15D", lottoContext),
            0.0
        )
        assertEquals(
            1.0,
            value(lottoId, "NUMBER_CHANNELS", "MAIN.12.FREQUENCY.15D", lottoContext),
            0.0
        )
        // The same numeric token in BONUS must not leak into the MAIN channel.
        assertEquals(
            0.0,
            value(lottoId, "NUMBER_CHANNELS", "MAIN.11.FREQUENCY.15D", lottoContext),
            0.0
        )
        assertEquals(
            1.0,
            value(lottoId, "NUMBER_CHANNELS", "BONUS.11.FREQUENCY.15D", lottoContext),
            0.0
        )
        assertEquals(
            1.0,
            value(lottoId, "NUMBER_CHANNELS", "BONUS.12.FREQUENCY.15D", lottoContext),
            0.0
        )
        assertEquals(
            1.0,
            value(lottoId, "NUMBER_CHANNELS", "MAIN.12.FREQUENCY.15D", lottoContext),
            0.0
        )
        assertEquals(
            1.0,
            value(lottoId, "NUMBER_CHANNELS", "BONUS.12.FREQUENCY.15D", lottoContext),
            0.0
        )
        // One bonus appearance over two draws, with p=1/12.
        assertEquals(
            2.1320071635561044,
            value(lottoId, "NUMBER_CHANNELS", "BONUS.12.HEAVY_LIGHT.15D", lottoContext),
            1e-12
        )
        assertEquals(
            2.0,
            value(lottoId, "NUMBER_CHANNELS", "BONUS.11.GAP.15D", lottoContext),
            0.0
        )
    }

    @Test
    fun numericDensityClipsBothCandidateDomainEdges() {
        val productId = LotteryProduct.MEGA_6_45.productId
        val history = listOf(
            numberDraw(
                productId, "mega-edge-1", "2026-12-01T11:00:00Z", "EVENING",
                listOf("01", "02", "06", "43", "44", "45")
            ),
            numberDraw(
                productId, "mega-edge-2", "2026-12-03T11:00:00Z", "EVENING",
                listOf("01", "02", "07", "43", "44", "45")
            )
        )
        val ctx = context(productId, "EVENING", history)

        assertEquals(
            2.0,
            value(productId, "NUMBER_CHANNELS", "MAIN.01.DENSITY.3M", ctx),
            0.0
        )
        assertEquals(
            2.0,
            value(productId, "NUMBER_CHANNELS", "MAIN.45.DENSITY.3M", ctx),
            0.0
        )
    }

    @Test
    fun upperEdgesOfPowerMainSpecialAndLottoMainBonusAreClipped() {
        val powerId = LotteryProduct.POWER_6_55.productId
        val powerHistory = listOf(
            numberDraw(
                powerId, "power-edge-1", "2026-12-01T11:00:00Z", "EVENING",
                listOf("50", "51", "52", "53", "54", "55"), "54"
            ),
            numberDraw(
                powerId, "power-edge-2", "2026-12-03T11:00:00Z", "EVENING",
                listOf("49", "50", "51", "52", "53", "54"), "54"
            )
        )
        val powerContext = context(powerId, "EVENING", powerHistory)
        assertEquals(
            2.0,
            value(powerId, "NUMBER_CHANNELS", "MAIN.55.DENSITY.3M", powerContext),
            0.0
        )
        assertEquals(
            2.0,
            value(powerId, "NUMBER_CHANNELS", "SPECIAL.55.DENSITY.3M", powerContext),
            0.0
        )

        val lottoId = LotteryProduct.LOTTO_5_35.productId
        val lottoHistory = listOf(
            numberDraw(
                lottoId, "lotto-edge-1", "2026-12-01T06:00:00Z", "DAY_13",
                listOf("30", "31", "32", "33", "34"), "11"
            ),
            numberDraw(
                lottoId, "lotto-edge-2", "2026-12-01T14:00:00Z", "NIGHT_21",
                listOf("29", "30", "31", "32", "34"), "11"
            )
        )
        val lottoContext = context(lottoId, DatasetSnapshotScope.ALL_SESSIONS, lottoHistory)
        assertEquals(
            2.0,
            value(lottoId, "NUMBER_CHANNELS", "MAIN.35.DENSITY.15D", lottoContext),
            0.0
        )
        assertEquals(
            2.0,
            value(lottoId, "NUMBER_CHANNELS", "BONUS.12.DENSITY.15D", lottoContext),
            0.0
        )
    }

    @Test
    fun max3dProHasDirectParityForAllPrizeAndSpecialOnlyScopesIncluding000And999() {
        val productId = LotteryProduct.MAX_3D_PRO.productId
        val history = listOf(
            threeDigitDraw(
                "max3dpro-1", "2026-12-01T11:00:00Z",
                special = listOf("000", "001"),
                first = listOf("010", "011", "012", "013"),
                second = listOf("020", "021", "022", "023", "024", "025"),
                third = listOf("030", "031", "032", "033", "034", "035", "036", "998"),
                productId = productId
            ),
            threeDigitDraw(
                "max3dpro-2", "2026-12-03T11:00:00Z",
                special = listOf("002", "001"),
                first = listOf("014", "015", "016", "017"),
                second = listOf("026", "027", "028", "029", "040", "041"),
                third = listOf("042", "043", "044", "045", "046", "047", "048", "999"),
                productId = productId
            )
        )
        val ctx = context(productId, "EVENING", history)

        assertEquals(
            1.0,
            value(productId, "ALL_PRIZES", "CODE.000.ALL_PRIZES.FREQUENCY.ALL", ctx),
            0.0
        )
        assertEquals(
            2.0,
            value(productId, "ALL_PRIZES", "CODE.000.ALL_PRIZES.DENSITY.ALL", ctx),
            0.0
        )
        assertEquals(
            0.96,
            value(productId, "ALL_PRIZES", "CODE.000.ALL_PRIZES.HEAVY_LIGHT.ALL", ctx),
            1e-12
        )
        assertEquals(
            2.0,
            value(productId, "ALL_PRIZES", "CODE.000.ALL_PRIZES.GAP.ALL", ctx),
            0.0
        )
        assertEquals(
            1.0,
            value(productId, "ALL_PRIZES", "CODE.999.ALL_PRIZES.FREQUENCY.ALL", ctx),
            0.0
        )
        assertEquals(
            1.0,
            value(productId, "ALL_PRIZES", "CODE.999.ALL_PRIZES.DENSITY.ALL", ctx),
            0.0
        )
        assertEquals(
            1.0,
            value(productId, "SPECIAL_ONLY", "CODE.000.SPECIAL_ONLY.FREQUENCY.ALL", ctx),
            0.0
        )
        assertEquals(
            2.0,
            value(productId, "SPECIAL_ONLY", "CODE.000.SPECIAL_ONLY.DENSITY.ALL", ctx),
            0.0
        )
        assertEquals(
            0.996,
            value(productId, "SPECIAL_ONLY", "CODE.000.SPECIAL_ONLY.HEAVY_LIGHT.ALL", ctx),
            1e-12
        )
        assertEquals(
            2.0,
            value(productId, "SPECIAL_ONLY", "CODE.000.SPECIAL_ONLY.GAP.ALL", ctx),
            0.0
        )
    }

    @Test
    fun threeDigitAllPrizeAndSpecialOnlyCalculatorsUseTheirOwnScopeAndKeepZeroPadding() {
        val productId = LotteryProduct.MAX_3D.productId
        val history = listOf(
            threeDigitDraw(
                "max3d-1", "2026-12-01T11:00:00Z",
                special = listOf("000", "001"),
                first = listOf("010", "011", "012", "013"),
                second = listOf("020", "021", "022", "023", "024", "025"),
                third = listOf("030", "031", "032", "033", "034", "035", "036", "037")
            ),
            threeDigitDraw(
                "max3d-2", "2026-12-03T11:00:00Z",
                special = listOf("002", "001"),
                first = listOf("010", "011", "014", "015"),
                second = listOf("020", "021", "022", "023", "024", "025"),
                third = listOf("030", "031", "032", "033", "034", "035", "036", "037")
            )
        )
        val context = context(productId, "EVENING", history)

        assertEquals(
            1.0,
            value(productId, "ALL_PRIZES", "CODE.000.ALL_PRIZES.FREQUENCY.ALL", context),
            0.0
        )
        assertEquals(
            2.0,
            value(productId, "ALL_PRIZES", "CODE.010.ALL_PRIZES.FREQUENCY.ALL", context),
            0.0
        )
        assertEquals(
            2.0,
            value(productId, "ALL_PRIZES", "CODE.010.ALL_PRIZES.DENSITY.ALL", context),
            0.0
        )
        // Forty prize tokens are observed across two draws: 2 - 40/1000.
        assertEquals(
            1.96,
            value(productId, "ALL_PRIZES", "CODE.010.ALL_PRIZES.HEAVY_LIGHT.ALL", context),
            1e-12
        )
        assertEquals(
            1.0,
            value(productId, "ALL_PRIZES", "CODE.010.ALL_PRIZES.GAP.ALL", context),
            0.0
        )

        // SPECIAL_ONLY sees four tokens, not all forty prize values.
        assertEquals(
            0.0,
            value(productId, "SPECIAL_ONLY", "CODE.010.SPECIAL_ONLY.FREQUENCY.ALL", context),
            0.0
        )
        assertEquals(
            0.0,
            value(productId, "SPECIAL_ONLY", "CODE.010.SPECIAL_ONLY.DENSITY.ALL", context),
            0.0
        )
        assertEquals(
            -0.004,
            value(productId, "SPECIAL_ONLY", "CODE.010.SPECIAL_ONLY.HEAVY_LIGHT.ALL", context),
            1e-12
        )
        assertEquals(
            3.0,
            value(productId, "SPECIAL_ONLY", "CODE.010.SPECIAL_ONLY.GAP.ALL", context),
            0.0
        )
    }
}
