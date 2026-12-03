package com.lotosi.app.domain

import org.junit.Assert.*
import org.junit.Test

class LotteryResultPayloadValidatorTest {
    @Test fun megaRequiresSixUniqueNumbersInRangeAndNoSpecial() {
        assertEquals(PayloadValidation.Valid, LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("MEGA_6_45", listOf("4", "15", "29", "36", "39", "40"))
        ))
        assertTrue(LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("MEGA_6_45", listOf("4", "15", "29", "36", "39", "40"), "1")
        ) is PayloadValidation.Invalid)
    }

    @Test fun powerKeepsJackpot2SeparateFromSixMainNumbers() {
        assertEquals(PayloadValidation.Valid, LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("POWER_6_55", listOf("13", "16", "38", "40", "49", "52"), "30")
        ))
    }

    @Test fun lottoRequiresFiveMainNumbersAndSeparateBonus() {
        assertEquals(PayloadValidation.Valid, LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("LOTTO_5_35", listOf("12", "13", "20", "21", "24"), "1")
        ))
        assertTrue(LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("LOTTO_5_35", listOf("12", "13", "20", "21", "24"))
        ) is PayloadValidation.Invalid)
    }

    @Test fun lottoBonusMustStayWithinOneToTwelve() {\n        assertTrue(LotteryResultPayloadValidator.validate(\n            LotteryResultPayload.NumberDraw("LOTTO_5_35", listOf("12", "13", "20", "21", "24"), "13")\n        ) is PayloadValidation.Invalid)\n    }\n\n    @Test fun threeDigitProductsPreserveLeadingZeroes() {
        val payload = LotteryResultPayload.ThreeDigitDraw(
            "MAX_3D_PRO",
            mapOf("SPECIAL" to listOf("088", "091"), "FIRST" to listOf("822", "468"))
        )
        assertEquals(PayloadValidation.Valid, LotteryResultPayloadValidator.validate(payload))
    }

    @Test fun threeDigitProductsRejectNumericLossAndWrongSchema() {
        assertTrue(LotteryResultPayloadValidator.validate(
            LotteryResultPayload.ThreeDigitDraw("MAX_3D", mapOf("FIRST" to listOf("88")))
        ) is PayloadValidation.Invalid)
        assertTrue(LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("MAX_3D", listOf("1", "2", "3"))
        ) is PayloadValidation.Invalid)
    }

    @Test fun numberDrawRejectsDuplicatesAndOutOfRangeValues() {
        assertTrue(LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("MEGA_6_45", listOf("1", "2", "3", "4", "5", "5"))
        ) is PayloadValidation.Invalid)
        assertTrue(LotteryResultPayloadValidator.validate(
            LotteryResultPayload.NumberDraw("MEGA_6_45", listOf("1", "2", "3", "4", "5", "46"))
        ) is PayloadValidation.Invalid)
    }
}
