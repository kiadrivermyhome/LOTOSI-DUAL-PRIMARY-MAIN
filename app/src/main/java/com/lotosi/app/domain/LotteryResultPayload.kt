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
            LotteryProduct.MEGA_6_45 -> validateNumberDraw(payload, 6, 45, false)
            LotteryProduct.POWER_6_55 -> validateNumberDraw(payload, 6, 55, true)
            LotteryProduct.LOTTO_5_35 -> validateNumberDraw(payload, 5, 35, true, specialMax = 12)
            LotteryProduct.MAX_3D, LotteryProduct.MAX_3D_PRO -> validateThreeDigitDraw(payload)
        }
    }

    private fun validateNumberDraw(
        payload: LotteryResultPayload,
        count: Int,
        max: Int,
        hasSpecial: Boolean,
        specialMax: Int = max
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
        if (hasSpecial != (payload.specialNumber != null)) {
            return PayloadValidation.Invalid("Special number presence does not match product schema.")
        }
        if (payload.specialNumber != null && !isCanonicalInteger(payload.specialNumber, 1, specialMax)) {
            return PayloadValidation.Invalid("Special number is outside the product range.")
        }
        if (payload.specialNumber != null && payload.specialNumber in payload.mainNumbers) {
            return PayloadValidation.Invalid("Special number must be distinct from main numbers.")
        }
        return PayloadValidation.Valid
    }

    private fun validateThreeDigitDraw(payload: LotteryResultPayload): PayloadValidation {
        if (payload !is LotteryResultPayload.ThreeDigitDraw) {
            return PayloadValidation.Invalid("Max 3D products require prize-group schema.")
        }
        if (payload.prizeGroups.isEmpty()) {
            return PayloadValidation.Invalid("At least one prize group is required.")
        }
        if (payload.prizeGroups.any { (name, values) ->
                name.isBlank() || values.isEmpty() || values.any { !it.matches(Regex("\\d{3}")) }
            }) {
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
