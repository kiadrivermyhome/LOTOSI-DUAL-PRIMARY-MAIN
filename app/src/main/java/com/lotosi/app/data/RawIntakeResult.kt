package com.lotosi.app.data

/**
 * Terminal result of one product's RAW intake attempt.
 *
 * "Complete" means every planned intake action reached a terminal outcome
 * (captured, already present, cooldown/skip, or provider failure recorded).
 * It does NOT mean the reservoir contains 200 consecutive official Draw IDs.
 */
data class RawIntakeResult(
    val productId: String,
    val terminal: Boolean,
    val captureIds: Set<String>,
    val sourceOutcomes: Map<String, String>,
    val failureReason: String? = null
) {
    init {
        require(productId.isNotBlank()) { "productId must not be blank" }
        require(captureIds.none(String::isBlank)) { "capture IDs must not be blank" }
        require(sourceOutcomes.keys.none(String::isBlank)) { "source keys must not be blank" }
        require(sourceOutcomes.values.none(String::isBlank)) { "source outcomes must not be blank" }
        require(failureReason == null || failureReason.isNotBlank()) {
            "failureReason must be null or non-blank"
        }
    }
}

/**
 * Five-product barrier. It opens only after one terminal intake result exists
 * for each required product stream, with no duplicate or unknown product IDs.
 *
 * Coverage/continuity (200 natural official Draw IDs) is a separate audit and
 * must never be inferred from terminal intake completion or capture count.
 */
class FiveProductRawIntakeBarrier(
    requiredProductIds: Set<String>
) {
    private val required = requiredProductIds.toSet()

    init {
        require(required.size == 5) { "Exactly five product streams are required" }
        require(required.none(String::isBlank)) { "Product IDs must not be blank" }
    }

    fun isOpen(results: List<RawIntakeResult>): Boolean {
        if (results.size != required.size) return false
        if (results.any { !it.terminal || it.failureReason != null }) return false
        val ids = results.map { it.productId }
        if (ids.toSet().size != ids.size) return false
        if (ids.toSet() != required) return false

        // A terminal product receipt must account for every approved source.
        // A provider may be unavailable/cooling down, but that outcome must be
        // explicit; a missing source entry is an incomplete intake plan.
        val requiredSources = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { it.name }.toSet()
        return results.all { result ->
            result.sourceOutcomes.keys == requiredSources
        }
    }

    fun missingProductIds(results: List<RawIntakeResult>): Set<String> =
        required - results.filter { it.terminal }.map { it.productId }.toSet()
}
