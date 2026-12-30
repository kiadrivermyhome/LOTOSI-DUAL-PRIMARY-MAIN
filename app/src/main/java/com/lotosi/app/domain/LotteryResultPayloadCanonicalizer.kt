package com.lotosi.app.domain

/**
 * One provider-independent result key for source quorum, admission, replay
 * and Training Snapshot evidence reproduction.
 *
 * Mega/Power are six-main-number games; Lotto is five-main-number and may
 * carry an optional bonus outside the source-quorum key. Legacy stored
 * strings containing "|S:<value>" are normalized at read time only; their
 * immutable evidence bytes and original observation metadata are untouched.
 * 3D keys include all twenty prize values and preserve repeated values.
 */
object LotteryResultPayloadCanonicalizer {
    fun normalizedResult(payload: LotteryResultPayload): String = when (payload) {
        is LotteryResultPayload.NumberDraw ->
            payload.mainNumbers.sortedBy { it.toInt() }.joinToString(",")
        is LotteryResultPayload.ThreeDigitDraw ->
            payload.prizeGroups.toSortedMap().entries.joinToString("|") { (prize, values) ->
                "${prize}:${values.sorted().joinToString(",")}"
            }
    }

    /**
     * Canonicalizes the persisted SourceObservation.normalizedResult field.
     * Returns null for malformed values on supported lottery products.
     * Unknown legacy test/product IDs retain their nonblank original key.
     */
    fun canonicalizeStoredResultKey(productId: String, stored: String): String? = when (productId) {
        "MEGA_6_45" -> canonicalizeMainNumberKey(
            stored, expectedCount = 6, maximum = 45, optionalSpecialMaximum = null
        )
        "POWER_6_55" -> canonicalizeMainNumberKey(
            stored, expectedCount = 6, maximum = 55, optionalSpecialMaximum = null
        )
        "LOTTO_5_35" -> canonicalizeMainNumberKey(
            stored, expectedCount = 5, maximum = 35, optionalSpecialMaximum = 12
        )
        "MAX_3D", "MAX_3D_PRO" -> canonicalizeThreeDigitKey(stored)
        else -> stored.takeIf { it.isNotBlank() }
    }

    private fun canonicalizeMainNumberKey(
        stored: String,
        expectedCount: Int,
        maximum: Int,
        optionalSpecialMaximum: Int?
    ): String? {
        val hasLegacySpecial = stored.contains("|S:")
        if (hasLegacySpecial) {
            if (optionalSpecialMaximum == null) return null
            val specialPart = stored.substringAfter("|S:")
            if (!specialPart.matches(Regex("[1-9]\\d*"))) return null
            val special = specialPart.toIntOrNull() ?: return null
            if (special !in 1..optionalSpecialMaximum) return null
            if (specialPart.contains("|")) return null
        }
        val mainPart = stored.substringBefore("|S:")
        val tokens = mainPart.split(",")
        if (tokens.size != expectedCount) return null
        val numbers = tokens.map { token ->
            if (!token.matches(Regex("[1-9]\\d*"))) return null
            token.toIntOrNull()?.takeIf { it in 1..maximum } ?: return null
        }
        if (numbers.distinct().size != expectedCount) return null
        return numbers.sorted().joinToString(",")
    }

    private fun canonicalizeThreeDigitKey(stored: String): String? {
        val groups = linkedMapOf<String, List<String>>()
        stored.split("|").forEach { segment ->
            val delimiter = segment.indexOf(':')
            if (delimiter <= 0) return null
            val group = segment.substring(0, delimiter)
            if (group !in setOf("SPECIAL", "FIRST", "SECOND", "THIRD") || group in groups) return null
            val values = segment.substring(delimiter + 1).split(",")
            val expectedCount = when (group) {
                "SPECIAL" -> 2
                "FIRST" -> 4
                "SECOND" -> 6
                else -> 8
            }
            if (values.size != expectedCount || values.any { !it.matches(Regex("\\d{3}")) }) return null
            groups[group] = values.sorted()
        }
        if (groups.keys != setOf("SPECIAL", "FIRST", "SECOND", "THIRD")) return null
        if (groups.values.sumOf { it.size } != 20) return null
        return groups.toSortedMap().entries.joinToString("|") { (group, values) ->
            "${group}:${values.joinToString(",")}"
        }
    }
}
