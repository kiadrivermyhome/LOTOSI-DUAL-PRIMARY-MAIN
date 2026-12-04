package com.lotosi.app.domain

/**
 * Logical storage routing for LOTOSI result pools.
 *
 * This contract deliberately does not persist or mutate canonical history.
 * Persistence is added only after the canonical history/read path is established.
 */
enum class LotteryDataPool(
    val poolId: String,
    val supportedProductIds: Set<String>,
    val abcEnabled: Boolean
) {
    POWER_POOL("POWER_POOL", setOf("POWER_6_55"), true),
    MEGA_POOL("MEGA_POOL", setOf("MEGA_6_45"), true),
    LOTTO_POOL("LOTTO_POOL", setOf("LOTTO_5_35"), true),
    THREED_SHARED_POOL("THREED_SHARED_POOL", setOf("MAX_3D", "3D_PLUS"), false),
    MAX_3D_PRO_POOL("MAX_3D_PRO_POOL", setOf("MAX_3D_PRO"), false);

    fun accepts(productId: String): Boolean = productId in supportedProductIds

    companion object {
        fun forProduct(productId: String): LotteryDataPool? =
            entries.singleOrNull { it.accepts(productId) }
    }
}

/** Child classifications are cumulative thresholds, not mutually exclusive bins. */
enum class AbcOverlapGroup(val minimumMatchingNumbers: Int) {
    A(3),
    B(4),
    C(5);

    companion object {
        fun classify(matchingNumberCount: Int): Set<AbcOverlapGroup> {
            require(matchingNumberCount >= 0) { "Matching number count cannot be negative." }
            return entries.filterTo(linkedSetOf()) {
                matchingNumberCount >= it.minimumMatchingNumbers
            }
        }
    }
}

data class NumberOverlap(
    val matchingNumbers: Set<String>,
    val matchingCount: Int,
    val groups: Set<AbcOverlapGroup>
)

/**
 * Compares main-number values as sets. Draw order/position is intentionally ignored.
 * Special/bonus numbers must not be passed to this function.
 */
object NumberOverlapClassifier {
    fun compare(firstMainNumbers: List<String>, secondMainNumbers: List<String>): NumberOverlap {
        require(firstMainNumbers.isNotEmpty() && secondMainNumbers.isNotEmpty()) {
            "Both main-number collections must be non-empty."
        }
        require(firstMainNumbers.size == firstMainNumbers.toSet().size) {
            "First main-number collection contains duplicates."
        }
        require(secondMainNumbers.size == secondMainNumbers.toSet().size) {
            "Second main-number collection contains duplicates."
        }

        val matching = firstMainNumbers.toSet().intersect(secondMainNumbers.toSet())
        return NumberOverlap(
            matchingNumbers = matching,
            matchingCount = matching.size,
            groups = AbcOverlapGroup.classify(matching.size)
        )
    }
}
