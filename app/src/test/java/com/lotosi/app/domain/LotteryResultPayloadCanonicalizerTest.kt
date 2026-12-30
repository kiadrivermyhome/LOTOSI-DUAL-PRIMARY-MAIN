package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class LotteryResultPayloadCanonicalizerTest {
    @Test
    fun megaAndPowerCompareOnlyTheirSixMainNumbers() {
        val main = listOf("4", "27", "37", "39", "42", "49")
        val withoutExtra = LotteryResultPayload.NumberDraw("POWER_6_55", main)
        val legacyJackpot2 = LotteryResultPayload.NumberDraw("POWER_6_55", main, "23")
        val mega = LotteryResultPayload.NumberDraw("MEGA_6_45", main)

        assertEquals("4,27,37,39,42,49", LotteryResultPayloadCanonicalizer.normalizedResult(withoutExtra))
        assertEquals(
            LotteryResultPayloadCanonicalizer.normalizedResult(withoutExtra),
            LotteryResultPayloadCanonicalizer.normalizedResult(legacyJackpot2)
        )
        assertEquals(
            LotteryResultPayloadCanonicalizer.normalizedResult(mega),
            LotteryResultPayloadCanonicalizer.normalizedResult(withoutExtra)
        )
    }

    @Test
    fun lottoBonusIsOptionalAndDoesNotSplitSourceQuorum() {
        val main = listOf("3", "12", "18", "28", "33")
        val withoutBonus = LotteryResultPayload.NumberDraw("LOTTO_5_35", main)
        val withBonus = LotteryResultPayload.NumberDraw("LOTTO_5_35", main, "7")

        assertEquals("3,12,18,28,33", LotteryResultPayloadCanonicalizer.normalizedResult(withoutBonus))
        assertEquals(
            LotteryResultPayloadCanonicalizer.normalizedResult(withoutBonus),
            LotteryResultPayloadCanonicalizer.normalizedResult(withBonus)
        )
        assertEquals("7", withBonus.specialNumber)
    }

    @Test
    fun legacyPersistedBonusMetadataIsNormalizedWithoutChangingNumberIdentity() {
        assertEquals(
            "4,27,37,39,42,49",
            LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                "POWER_6_55",
                "4,27,37,39,42,49|S:23"
            )
        )
        assertEquals(
            "3,12,18,28,33",
            LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                "LOTTO_5_35",
                "3,12,18,28,33|S:7"
            )
        )
        assertEquals(
            "3,12,18,28,33",
            LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                "LOTTO_5_35",
                "33,3,18,12,28"
            )
        )
        assertEquals(
            null,
            LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                "LOTTO_5_35",
                "3,12,18,28|S:7"
            )
        )
    }

    @Test
    fun legacySpecialSuffixMustMatchTheProductsOptionalMetadataRules() {
        assertEquals(null, LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
            "MEGA_6_45", "4,27,37,39,42,45|S:3"
        ))
        assertEquals(null, LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
            "POWER_6_55", "4,27,37,39,42,49|S:56"
        ))
        assertEquals(null, LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
            "LOTTO_5_35", "3,12,18,28,33|S:13"
        ))
        assertEquals(null, LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
            "LOTTO_5_35", "3,12,18,28,33|S:7|EXTRA"
        ))
    }

    @Test
    fun legacyThreeDigitKeysRetainRepeatedValuesDuringReadNormalization() {
        val stored =
            "THIRD:020,019,018,017,016,015,014,013|" +
                "SPECIAL:001,001|FIRST:006,005,004,003|SECOND:012,011,010,009,008,007"
        val normalized =
            "FIRST:003,004,005,006|SECOND:007,008,009,010,011,012|" +
                "SPECIAL:001,001|THIRD:013,014,015,016,017,018,019,020"
        assertEquals(
            normalized,
            LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey("MAX_3D", stored)
        )
    }

    @Test
    fun threeDigitKeyContainsTwentyEntriesAndPreservesDuplicates() {
        val groups = linkedMapOf(
            "SPECIAL" to listOf("001", "001"),
            "FIRST" to listOf("003", "004", "005", "006"),
            "SECOND" to listOf("007", "008", "009", "010", "011", "012"),
            "THIRD" to listOf("013", "014", "015", "016", "017", "018", "019", "020")
        )
        val payload = LotteryResultPayload.ThreeDigitDraw("MAX_3D", groups)
        val key = LotteryResultPayloadCanonicalizer.normalizedResult(payload)

        assertEquals(20, key.split(Regex("[,:|]")).count { it.matches(Regex("\\d{3}")) })
        assertEquals(2, Regex("001").findAll(key).count())
    }
}
