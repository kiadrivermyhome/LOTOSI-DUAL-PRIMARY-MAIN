package com.lotosi.app.domain

/**
 * Classification for unordered pairs of stored, verified draw results.
 * SPECIAL_SIX is intentionally limited to Mega 6/45 and Power 6/55.
 */
enum class CanonicalPairOverlapCategory(val exactMatchingNumberCount: Int) {
    A(3),
    B(4),
    C(5),
    SPECIAL_SIX(6)
}

/**
 * One unordered pair of canonical draws with the exact shared main-number set.
 * Both complete draw identities are retained, including product, draw ID,
 * timestamp and slot. Bonus/special numbers are never included.
 */
data class CanonicalDrawPairOverlap(
    val firstIdentity: DrawIdentity,
    val secondIdentity: DrawIdentity,
    val matchingNumbers: Set<String>,
    val matchingNumberCount: Int,
    val category: CanonicalPairOverlapCategory
) {
    init {
        require(firstIdentity.productId == secondIdentity.productId) {
            "A canonical draw pair cannot cross products."
        }
        require(firstIdentity.drawSlot == secondIdentity.drawSlot) {
            "A canonical draw pair cannot cross draw slots."
        }
        require(firstIdentity != secondIdentity) {
            "A canonical draw cannot be paired with itself."
        }
        require(matchingNumbers.size == matchingNumberCount)
        require(matchingNumberCount == category.exactMatchingNumberCount)
    }
}

data class CanonicalPairwiseOverlapQuery(
    val poolId: String,
    val fromEpochMs: Long? = null,
    val toEpochMs: Long? = null,
    val drawSlot: String? = null
)

sealed interface CanonicalPairwiseOverlapQueryResult {
    data class Success(
        val pairs: List<CanonicalDrawPairOverlap>,
        val countsByCategory: Map<CanonicalPairOverlapCategory, Int>
    ) : CanonicalPairwiseOverlapQueryResult

    data class Rejected(val reason: String) : CanonicalPairwiseOverlapQueryResult
}

/**
 * Scans all unordered pairs in one canonical product pool.
 *
 * Only TRUE rows with valid payload, active-source SHA references and correct
 * product/pool/slot identity are accepted. The use case is read-only: it never
 * creates child-pool rows or writes history. Lotto DAY_13 and NIGHT_21 are
 * deliberately isolated even when the query spans both slots.
 */
class ReadCanonicalPairwiseOverlapHistoryUseCase(
    private val historyReader: CanonicalDrawHistoryReader
) {
    fun execute(query: CanonicalPairwiseOverlapQuery): CanonicalPairwiseOverlapQueryResult {
        val pool = LotteryDataPool.entries.singleOrNull { it.poolId == query.poolId }
            ?: return rejected("Unknown LOTOSI data pool.")

        if (!pool.abcEnabled || pool.supportedProductIds.size != 1) {
            return rejected("Pairwise overlap is not enabled for this single-product pool.")
        }
        val product = LotteryProduct.entries.singleOrNull {
            it.productId in pool.supportedProductIds
        } ?: return rejected("Pairwise overlap pool does not resolve to one implemented product.")

        if (query.fromEpochMs != null && query.toEpochMs != null &&
            query.fromEpochMs > query.toEpochMs
        ) {
            return rejected("History range start must not be after its end.")
        }
        if (query.drawSlot != null &&
            (query.drawSlot.isBlank() || product.drawSlots.none { it.slotId == query.drawSlot })
        ) {
            return rejected("Requested draw slot is not configured for this product.")
        }

        val rows = historyReader.readPoolHistory(
            poolId = pool.poolId,
            fromEpochMs = query.fromEpochMs,
            toEpochMs = query.toEpochMs,
            drawSlot = query.drawSlot
        )

        val allowedSlots = product.drawSlots.mapTo(mutableSetOf()) { it.slotId }
        if (rows.any { row ->
                val drawAt = row.identity.drawAt.toEpochMilli()
                row.poolId != pool.poolId ||
                    row.identity.productId != product.productId ||
                    row.payload.productId != product.productId ||
                    row.verificationStatus != VerificationStatus.TRUE.name ||
                    row.identity.drawSlot !in allowedSlots ||
                    (query.fromEpochMs != null && drawAt < query.fromEpochMs) ||
                    (query.toEpochMs != null && drawAt > query.toEpochMs) ||
                    (query.drawSlot != null && row.identity.drawSlot != query.drawSlot) ||
                    CanonicalDrawHistoryIntegrityValidator.validate(
                        identity = row.identity,
                        poolId = row.poolId,
                        payload = row.payload,
                        verificationStatus = row.verificationStatus,
                        evidenceSha256BySource = row.evidenceSha256BySource
                    ) != CanonicalDrawHistoryIntegrity.Valid
            }
        ) {
            return rejected("History reader returned a row outside the verified product pool or with failed integrity.")
        }

        if (rows.map { it.identity }.distinct().size != rows.size) {
            return rejected("History reader returned duplicate canonical draw identities.")
        }

        val orderedRows = rows.sortedWith(
            compareBy<CanonicalDrawHistoryRecord> { it.identity.drawAt }
                .thenBy { it.identity.drawId }
                .thenBy { it.identity.drawSlot }
        )
        val pairs = mutableListOf<CanonicalDrawPairOverlap>()

        for (firstIndex in 0 until orderedRows.size) {
            val first = orderedRows[firstIndex]
            val firstDraw = first.payload as? LotteryResultPayload.NumberDraw
                ?: return rejected("Pairwise overlap pool contains a non-number result.")
            for (secondIndex in firstIndex + 1 until orderedRows.size) {
                val second = orderedRows[secondIndex]
                // Important for LOTTO_5_35: never compare DAY_13 with NIGHT_21.
                if (first.identity.drawSlot != second.identity.drawSlot) continue
                val secondDraw = second.payload as? LotteryResultPayload.NumberDraw
                    ?: return rejected("Pairwise overlap pool contains a non-number result.")

                val overlap = runCatching {
                    NumberOverlapClassifier.compare(firstDraw.mainNumbers, secondDraw.mainNumbers)
                }.getOrElse {
                    return rejected("Canonical history contains an invalid main-number set.")
                }
                val category = categoryFor(product.productId, overlap.matchingCount) ?: continue
                pairs += CanonicalDrawPairOverlap(
                    firstIdentity = first.identity,
                    secondIdentity = second.identity,
                    matchingNumbers = overlap.matchingNumbers.toSortedSet(),
                    matchingNumberCount = overlap.matchingCount,
                    category = category
                )
            }
        }

        val counts = CanonicalPairOverlapCategory.entries.associateWith { category ->
            pairs.count { it.category == category }
        }
        return CanonicalPairwiseOverlapQueryResult.Success(
            pairs = pairs.toList(),
            countsByCategory = counts
        )
    }

    private fun categoryFor(productId: String, matchingCount: Int): CanonicalPairOverlapCategory? =
        when (matchingCount) {
            3 -> CanonicalPairOverlapCategory.A
            4 -> CanonicalPairOverlapCategory.B
            5 -> CanonicalPairOverlapCategory.C
            6 -> if (productId == LotteryProduct.MEGA_6_45.productId ||
                productId == LotteryProduct.POWER_6_55.productId
            ) CanonicalPairOverlapCategory.SPECIAL_SIX else null
            else -> null
        }

    private fun rejected(reason: String) = CanonicalPairwiseOverlapQueryResult.Rejected(reason)
}
