package com.lotosi.app.domain

import org.junit.Assert.*
import org.junit.Test

class LotteryResultPayloadValidatorTest {
    @Test fun megaRequiresExactlySixUniqueMainNumbersAndRejectsBonusMetadata() {
        assertEquals(PayloadValidation.Valid, LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("MEGA_6_45", listOf("4", "15", "29", "36", "39", "40"))
        ))
        assertTrue(LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("MEGA_6_45", listOf("4", "15", "29", "36", "39", "40"), "1")
        ) is PayloadValidation.Invalid)
    }

    @Test fun powerRequiresExactlySixUniqueMainNumbersAndIgnoresJackpot2() {
        assertEquals(PayloadValidation.Valid, LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("POWER_6_55", listOf("13", "16", "38", "40", "49", "52"))
        ))
        assertEquals(PayloadValidation.Valid, LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("POWER_6_55", listOf("13", "16", "38", "40", "49", "52"), "13")
        ))
    }

    @Test fun powerLegacyJackpot2IsOptionalButMustRemainInRange() {
        val main = listOf("13", "16", "38", "40", "49", "52")
        assertEquals(PayloadValidation.Valid, LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("POWER_6_55", main)
        ))
        assertEquals(PayloadValidation.Valid, LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("POWER_6_55", main, "55")
        ))
        assertTrue(LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("POWER_6_55", main, "56")
        ) is PayloadValidation.Invalid)
    }

    @Test fun lottoBonusIsOptionalAndRetainedWhenPresent() {
        val withoutBonus = LotteryResultPayload.NumberDraw(
            "LOTTO_5_35",
            listOf("2", "8", "14", "23", "31")
        )
        val withBonus = LotteryResultPayload.NumberDraw(
            "LOTTO_5_35",
            listOf("2", "8", "14", "23", "31"),
            "11"
        )
        assertEquals(PayloadValidation.Valid, LotteryResultPayloadValidator.validate(withoutBonus))
        assertEquals(PayloadValidation.Valid, LotteryResultPayloadValidator.validate(withBonus))
        assertEquals("11", withBonus.specialNumber)
    }

    @Test fun lottoRejectsAnOutOfRangeBonusOnlyWhenOneIsProvided() {
        assertEquals(PayloadValidation.Valid, LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("LOTTO_5_35", listOf("1", "5", "12", "23", "35"))
        ))
        assertTrue(LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("LOTTO_5_35", listOf("1", "5", "12", "23", "35"), "13")
        ) is PayloadValidation.Invalid)
    }

    @Test fun lottoRequiresExactlyFiveUniqueMainNumbersAndIgnoresBonus() {
        assertEquals(PayloadValidation.Valid, LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("LOTTO_5_35", listOf("12", "13", "20", "21", "24"))
        ))
        assertEquals(PayloadValidation.Valid, LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("LOTTO_5_35", listOf("12", "13", "20", "21", "24"), "12")
        ))
    }

    @Test fun threeDigitProductsRequireTwentyValuesAndAllowRepeatedValues() {
        val payload = LotteryResultPayload.ThreeDigitDraw(
            "MAX_3D_PRO",
            mapOf(
                "SPECIAL" to listOf("088", "088"),
                "FIRST" to listOf("822", "468", "468", "900"),
                "SECOND" to listOf("001", "002", "003", "004", "005", "006"),
                "THIRD" to listOf("101", "102", "103", "104", "105", "106", "107", "108")
            )
        )
        assertEquals(PayloadValidation.Valid, LotteryResultPayloadValidator.validate(payload))
        assertTrue(LotteryResultPayloadValidator.validate(
            LotteryResultPayload.ThreeDigitDraw("MAX_3D", mapOf("FIRST" to listOf("001")))
        ) is PayloadValidation.Invalid)
        assertTrue(LotteryResultPayloadValidator.validate(
            LotteryResultPayload.ThreeDigitDraw(
                "MAX_3D",
                mapOf(
                    "SPECIAL" to listOf("001"),
                    "FIRST" to listOf("010", "011", "012", "013", "014"),
                    "SECOND" to listOf("020", "021", "022", "023", "024", "025"),
                    "THIRD" to listOf("030", "031", "032", "033", "034", "035", "036", "037")
                )
            )
        ) is PayloadValidation.Invalid)
    }

    @Test fun threeDigitProductsRejectNumericLossAndWrongSchema() {
        assertTrue(LotteryResultPayloadValidator.validate(
            LotteryResultPayload.ThreeDigitDraw("MAX_3D", mapOf("SPECIAL" to listOf("88")))
        ) is PayloadValidation.Invalid)
        assertTrue(LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("MAX_3D", listOf("1", "2", "3"))
        ) is PayloadValidation.Invalid)
    }

    @Test fun sixMainNumbersRejectDuplicatesAndOutOfRangeValues() {
        assertTrue(LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("MEGA_6_45", listOf("1", "2", "3", "4", "5", "5"))
        ) is PayloadValidation.Invalid)
        assertTrue(LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("MEGA_6_45", listOf("1", "2", "3", "4", "5", "46"))
        ) is PayloadValidation.Invalid)
    }
}
