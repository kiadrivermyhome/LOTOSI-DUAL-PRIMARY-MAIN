package com.lotosi.app.domain

/**
 * Domain view of one immutable canonical history row. Logical pools are query
 * views over this record; they do not create a second copy of draw history.
 */
data class CanonicalDrawHistoryRecord(
    val identity: DrawIdentity,
    val poolId: String,
    val payload: LotteryResultPayload,
    val verificationStatus: String,
    val evidenceSha256BySource: Map<String, String>
)

interface CanonicalDrawHistoryReader {
    fun readPoolHistory(
        poolId: String,
        fromEpochMs: Long? = null,
        toEpochMs: Long? = null,
        drawSlot: String? = null
    ): List<CanonicalDrawHistoryRecord>
}

data class CanonicalPoolHistoryQuery(
    val poolId: String,
    val fromEpochMs: Long? = null,
    val toEpochMs: Long? = null,
    val drawSlot: String? = null,
    val referenceMainNumbers: List<String>? = null,
    val abcGroup: AbcOverlapGroup? = null
)

sealed interface CanonicalPoolHistoryQueryResult {
    data class Success(val records: List<CanonicalDrawHistoryRecord>) : CanonicalPoolHistoryQueryResult
    data class Rejected(val reason: String) : CanonicalPoolHistoryQueryResult
}

/**
 * Reads a logical pool from canonical history and optionally returns one
 * exact-match A/B/C overlap view. Classification never includes special or
 * bonus numbers and never persists duplicate child-pool records.
 */
class ReadCanonicalPoolHistoryUseCase(
    private val historyReader: CanonicalDrawHistoryReader
) {
    fun execute(query: CanonicalPoolHistoryQuery): CanonicalPoolHistoryQueryResult =
        executeInternal(query, validateRows = true)

    /** Read-only diagnostic path: returns scoped rows so the integrity auditor can report each rejected row. */
    fun executeForIntegrityAudit(query: CanonicalPoolHistoryQuery): CanonicalPoolHistoryQueryResult =
        executeInternal(query, validateRows = false)

    private fun executeInternal(
        query: CanonicalPoolHistoryQuery,
        validateRows: Boolean
    ): CanonicalPoolHistoryQueryResult {
        val pool = LotteryDataPool.entries.singleOrNull { it.poolId == query.poolId }
            ?: return rejected("Unknown LOTOSI data pool.")

        if (query.fromEpochMs != null && query.toEpochMs != null &&
            query.fromEpochMs > query.toEpochMs
        ) {
            return rejected("History range start must not be after its end.")
        }
        if (query.drawSlot != null && query.drawSlot.isBlank()) {
            return rejected("Draw slot cannot be blank.")
        }
        if ((query.referenceMainNumbers == null) != (query.abcGroup == null)) {
            return rejected("ABC queries require both a reference main-number set and a group.")
        }

        val reference = query.referenceMainNumbers
        if (query.abcGroup != null) {
            if (!pool.abcEnabled) {
                return rejected("ABC subsets are not enabled for this data pool.")
            }
            val products = pool.supportedProductIds.mapNotNull { id ->
                LotteryProduct.entries.singleOrNull { it.productId == id }
            }
            if (products.size != 1) {
                return rejected("ABC pool must resolve to exactly one implemented product schema.")
            }
            val product = products.single()
            val expectedCount = product.mainNumberCount
                ?: return rejected("ABC requires a six-number or five-number product.")
            val maxNumber = product.mainNumberMax
                ?: return rejected("ABC product number range is not configured.")
            if (reference == null || reference.size != expectedCount) {
                return rejected("Reference set must contain exactly $expectedCount main numbers.")
            }
            if (reference.distinct().size != expectedCount) {
                return rejected("Reference main numbers must be unique.")
            }
            if (reference.any { value ->
                    val number = value.toIntOrNull()
                    !value.matches(CANONICAL_INTEGER) || number == null || number !in 1..maxNumber
                }
            ) {
                return rejected("Reference main numbers are outside the product's canonical range.")
            }
        }

        val rows = historyReader.readPoolHistory(
            poolId = pool.poolId,
            fromEpochMs = query.fromEpochMs,
            toEpochMs = query.toEpochMs,
            drawSlot = query.drawSlot
        )

        if (validateRows && rows.any { row ->
                val drawAt = row.identity.drawAt.toEpochMilli()
                row.poolId != pool.poolId ||
                    LotteryDataPool.forProduct(row.identity.productId) != pool ||
                    row.payload.productId != row.identity.productId ||
                    row.verificationStatus != VerificationStatus.TRUE.name ||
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
            return rejected("History reader returned a row outside the requested verified pool or failed integrity validation.")
        }

        if (query.abcGroup == null) {
            return CanonicalPoolHistoryQueryResult.Success(rows)
        }

        val mainNumbers = requireNotNull(reference)
        val group = query.abcGroup
        val matchingRows = mutableListOf<CanonicalDrawHistoryRecord>()
        for (row in rows) {
            val draw = row.payload as? LotteryResultPayload.NumberDraw
                ?: return rejected("ABC pool contains a non-number result payload.")
            val overlap = runCatching {
                NumberOverlapClassifier.compare(mainNumbers, draw.mainNumbers)
            }.getOrElse {
                return rejected("ABC pool contains an invalid main-number set.")
            }
            if (group in overlap.groups) matchingRows += row
        }
        return CanonicalPoolHistoryQueryResult.Success(matchingRows)
    }

    private fun rejected(reason: String) = CanonicalPoolHistoryQueryResult.Rejected(reason)

    private companion object {
        val CANONICAL_INTEGER = Regex("[1-9]\\d*")
    }
}
