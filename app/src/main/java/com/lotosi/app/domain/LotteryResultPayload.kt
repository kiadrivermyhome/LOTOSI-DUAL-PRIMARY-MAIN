package com.lotosi.app.domain

/**
 * Canonical, product-specific result shape.
 * Number tokens remain strings so leading zeroes (especially 3D) are never lost.
 */
sealed interface LotteryResultPayload {
    val productId: String

    data class NumberDraw(
        override val productId: String,
        val mainNumbers: List<String>,
        val specialNumber: String? = null
    ) : LotteryResultPayload

    data class ThreeDigitDraw(
        override val productId: String,
        val prizeGroups: Map<String, List<String>>
    ) : LotteryResultPayload
}

sealed interface PayloadValidation {
    data object Valid : PayloadValidation
    data class Invalid(val reason: String) : PayloadValidation
}

object LotteryResultPayloadValidator {
    fun validate(payload: LotteryResultPayload): PayloadValidation {
        val product = LotteryProduct.entries.firstOrNull { it.productId == payload.productId }
            ?: return PayloadValidation.Invalid("Unknown LOTOSI product.")

        return when (product) {
            LotteryProduct.MEGA_6_45 -> validateNumberDraw(payload, 6, 45)
            LotteryProduct.POWER_6_55 -> validateNumberDraw(payload, 6, 55)
            LotteryProduct.LOTTO_5_35 -> validateNumberDraw(payload, 5, 35)
            LotteryProduct.MAX_3D, LotteryProduct.MAX_3D_PRO -> validateThreeDigitDraw(payload)
        }
    }

    private fun validateNumberDraw(
        payload: LotteryResultPayload,
        count: Int,
        max: Int
    ): PayloadValidation {
        if (payload !is LotteryResultPayload.NumberDraw) {
            return PayloadValidation.Invalid("Wrong result schema for ${payload.productId}.")
        }
        if (payload.mainNumbers.size != count) {
            return PayloadValidation.Invalid("Expected exactly $count main numbers.")
        }
        if (payload.mainNumbers.any { !isCanonicalInteger(it, 1, max) }) {
            return PayloadValidation.Invalid("Main numbers must be canonical integers in range.")
        }
        if (payload.mainNumbers.distinct().size != count) {
            return PayloadValidation.Invalid("Main numbers must be unique.")
        }
        when (payload.productId) {
            LotteryProduct.MEGA_6_45.productId -> {
                if (payload.specialNumber != null) {
                    return PayloadValidation.Invalid("MEGA_6_45 does not have a bonus or special number.")
                }
            }
            LotteryProduct.POWER_6_55.productId -> {
                // Actual historical results must retain the published Jackpot 2.
                // Forecast candidates use ForecastCandidatePayloadValidator and
                // may intentionally contain only six predicted main numbers.
                val jackpotTwo = payload.specialNumber
                    ?: return PayloadValidation.Invalid("POWER_6_55 actual result requires Jackpot 2.")
                if (!isCanonicalInteger(jackpotTwo, 1, 55)) {
                    return PayloadValidation.Invalid("POWER_6_55 Jackpot 2 metadata is out of range.")
                }
            }
            LotteryProduct.LOTTO_5_35.productId -> {
                // Lotto bonus is optional; validate only when supplied.
                if (payload.specialNumber != null && !isCanonicalInteger(payload.specialNumber, 1, 12)) {
                    return PayloadValidation.Invalid("LOTTO_5_35 bonus number must be an integer from 1 through 12.")
                }
            }
        }
        return PayloadValidation.Valid
    }

    private fun validateThreeDigitDraw(payload: LotteryResultPayload): PayloadValidation {
        if (payload !is LotteryResultPayload.ThreeDigitDraw) {
            return PayloadValidation.Invalid("Max 3D products require prize-group schema.")
        }
        val expectedGroupCounts = mapOf(
            "SPECIAL" to 2,
            "FIRST" to 4,
            "SECOND" to 6,
            "THIRD" to 8
        )
        if (payload.prizeGroups.keys != expectedGroupCounts.keys) {
            return PayloadValidation.Invalid("3D results must contain exactly SPECIAL/FIRST/SECOND/THIRD groups.")
        }
        if (expectedGroupCounts.any { (name, count) -> payload.prizeGroups[name]?.size != count }) {
            return PayloadValidation.Invalid("3D prize groups must contain 2/4/6/8 values respectively.")
        }
        val values = payload.prizeGroups.values.flatten()
        if (values.size != 20) {
            return PayloadValidation.Invalid("3D results must contain exactly 20 three-digit values.")
        }
        if (values.any { !it.matches(Regex("\\d{3}")) }) {
            return PayloadValidation.Invalid("Every 3D prize value must be an exact three-digit token.")
        }
        return PayloadValidation.Valid
    }

    private fun isCanonicalInteger(value: String, min: Int, max: Int): Boolean {
        if (!value.matches(Regex("[1-9]\\d*"))) return false
        val number = value.toIntOrNull() ?: return false
        return number in min..max
    }
}
