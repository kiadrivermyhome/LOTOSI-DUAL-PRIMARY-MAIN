package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LOTOSIModelRegistryTest {
    @Test
    fun containsExactlyOneIndependentStreamForEveryCatalogProduct() {
        assertNull(LOTOSIModelRegistry.validate())
        assertEquals(5, LOTOSIModelRegistry.streams.size)
        assertEquals(
            LotteryProduct.entries.map { it.productId }.toSet(),
            LOTOSIModelRegistry.streams.map { it.productId }.toSet()
        )
        assertEquals(
            LOTOSIModelRegistry.streams.size,
            LOTOSIModelRegistry.streams.map { it.modelId }.distinct().size
        )
    }

    @Test
    fun lottoUsesOneSharedAllSessionsStreamAndIndependentMainAndBonusShadowEntries() {
        val lotto = LOTOSIModelRegistry.streams.single {
            it.productId == LotteryProduct.LOTTO_5_35.productId
        }

        assertEquals("AI_LOTTO", lotto.modelId)
        assertEquals("LOTTO_POOL", lotto.poolId)
        assertEquals(listOf("DAY_13", "NIGHT_21"), lotto.drawSlots)
        assertEquals(LOTOSIModelTrainingInputScope.ALL_SESSIONS, lotto.trainingInputScope)
        assertEquals(LOTOSIModelStreamStatus.SHADOW_FORECAST_EVALUATION_CONNECTED, lotto.status)
        assertEquals(2, lotto.entries.size)
        assertEquals(
            setOf("MAIN_NUMBER_5_OF_35", "BONUS_NUMBER_1_OF_12"),
            lotto.entries.map { it.predictionScope }.toSet()
        )
        lotto.entries.forEach { entry ->
            assertEquals(LottoFiveThirtyFiveOnlineLogisticShadowEngine.PREDICTOR_ID, entry.predictorId)
            assertEquals(LottoFiveThirtyFiveOnlineLogisticShadowEngine.PREDICTOR_VERSION, entry.predictorVersion)
            assertEquals(LOTOSIModelEntryRole.SHADOW_PREDICTOR, entry.role)
        }
        assertEquals(
            LOTOSIModelPredictionContract(
                mainNumberCount = 5,
                mainNumberMax = 35,
                bonusNumberCount = 1,
                bonusNumberMax = 12,
                bonusIsScoredSeparately = true
            ),
            lotto.predictionContract
        )
        assertTrue(lotto.registrationDetail.orEmpty().contains("independent MAIN 5/35 and BONUS 1/12"))
        assertFalse(lotto.candidateSelectionEnabled)
        assertFalse(lotto.trainingEnabled)
        assertFalse(lotto.promotionEnabled)
    }

    @Test
    fun megaAndPowerUseTheExistingPerNumberShadowScorerInSeparateStreams() {
        val streams = LOTOSIModelRegistry.streams.filter {
            it.productId == LotteryProduct.POWER_6_55.productId ||
                it.productId == LotteryProduct.MEGA_6_45.productId
        }

        assertEquals(setOf("AI_POWER", "AI_MEGA"), streams.map { it.modelId }.toSet())
        assertEquals(2, streams.size)
        streams.forEach { stream ->
            assertEquals(1, stream.entries.size)
            val entry = stream.entries.single()
            assertEquals(SixNumberOnlineLogisticShadowEngine.PREDICTOR_ID, entry.predictorId)
            assertEquals(SixNumberOnlineLogisticShadowEngine.PREDICTOR_VERSION, entry.predictorVersion)
            assertEquals("MAIN_NUMBER_PER_NUMBER_RANKING", entry.predictionScope)
            assertEquals(LOTOSIModelEntryRole.SHADOW_PREDICTOR, entry.role)
            assertNull(entry.methodId)
        }
    }

    @Test
    fun max3dAndProKeepSeparateModelsAndBothTypedShadowScopes() {
        val max3d = LOTOSIModelRegistry.streams.single { it.productId == "MAX_3D" }
        val max3dPro = LOTOSIModelRegistry.streams.single { it.productId == "MAX_3D_PRO" }

        assertEquals("AI_MAX3D", max3d.modelId)
        assertEquals("AI_MAX3D_PRO", max3dPro.modelId)
        assertEquals("THREED_SHARED_POOL", max3d.poolId)
        assertEquals("MAX_3D_PRO_POOL", max3dPro.poolId)
        assertFalse(max3d.modelId == max3dPro.modelId)
        assertFalse(max3d.poolId == max3dPro.poolId)

        listOf(max3d, max3dPro).forEach { stream ->
            val special = stream.entries.filter {
                it.role == LOTOSIModelEntryRole.SHADOW_METHOD &&
                    it.predictionScope == "SPECIAL_ONLY_TOP_10"
            }
            val v32 = stream.entries.filter {
                it.role == LOTOSIModelEntryRole.SHADOW_METHOD &&
                    it.predictionScope == "ALL_PRIZES_POOLED_TOP_10"
            }
            val randomControl = stream.entries.filter {
                it.role == LOTOSIModelEntryRole.RANDOM_CONTROL_BASELINE
            }

            assertEquals(
                listOf("ALL_HISTORY", "RECENT_100", "BLEND_60_40", "ADAPTIVE"),
                special.mapNotNull { it.methodId }
            )
            assertEquals(listOf("ADAPTIVE_FINAL"), v32.mapNotNull { it.methodId })
            assertEquals(1, randomControl.size)
            assertFalse(randomControl.single().role == LOTOSIModelEntryRole.SHADOW_METHOD)
        }
    }

    @Test
    fun noRegistryEntryCanClaimChampionSelectionTrainingOrPromotion() {
        LOTOSIModelRegistry.streams.forEach { stream ->
            assertNull(stream.championEntryId)
            assertFalse(stream.candidateSelectionEnabled)
            assertFalse(stream.trainingEnabled)
            assertFalse(stream.promotionEnabled)
        }
    }

    @Test
    fun registryIdentitiesAreUniqueWithinEachModelStream() {
        LOTOSIModelRegistry.streams.forEach { stream ->
            assertEquals(
                stream.entries.size,
                stream.entries.map { it.registryEntryId }.distinct().size
            )
        }
    }
}
