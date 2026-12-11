package com.lotosi.app.domain

import java.math.BigInteger

/**
 * Sequence integrity for one LOTOSI product.
 *
 * Dates, weekdays and elapsed time are deliberately not inputs. A draw ID is
 * interpreted as a positive base-10 natural number; leading zeroes are kept
 * only for display. Lotto 5/35 callers pass both DAY_13 and NIGHT_21 records
 * together because their draw IDs form one product-wide sequence.
 */
data class DrawIdSequenceAudit(
    val productId: String,
    val observedRecordCount: Int,
    val validDrawIdCount: Int,
    val firstDrawId: String?,
    val lastDrawId: String?,
    val missingDrawIdCount: Long,
    val missingDrawIdPreview: List<String>,
    val duplicateDrawIds: List<String>,
    val invalidDrawIds: List<String>,
    val isContiguous: Boolean,
    val reason: String
)

object DrawIdSequenceAuditor {
    private val asciiDigits = Regex("[0-9]+")
    private val one = BigInteger.ONE
    private val previewLimit = 20

    private data class ParsedId(val original: String, val numeric: BigInteger)

    fun audit(productId: String, drawIds: Iterable<String>): DrawIdSequenceAudit {
        require(productId.isNotBlank()) { "Product ID is required." }
        val rawIds = drawIds.toList()
        val parsed = mutableListOf<ParsedId>()
        val invalid = rawIds.filterNot(::isNaturalDrawId).distinct().sorted()

        rawIds.filter(::isNaturalDrawId).forEach { raw ->
            parsed += ParsedId(raw, BigInteger(raw))
        }

        val displayWidth = maxOf(5, parsed.maxOfOrNull { it.original.length } ?: 5)
        fun format(value: BigInteger): String = value.toString().padStart(displayWidth, '0')

        val frequencies = parsed.groupingBy { it.numeric }.eachCount()
        val duplicates = frequencies
            .filterValues { it > 1 }
            .keys
            .sorted()
            .map(::format)

        val orderedIds = frequencies.keys.sorted()
        val missingPreview = mutableListOf<String>()
        var missingCount = BigInteger.ZERO

        for (index in 1 until orderedIds.size) {
            val previous = orderedIds[index - 1]
            val current = orderedIds[index]
            val gap = current.subtract(previous).subtract(one)
            if (gap.signum() > 0) {
                missingCount = missingCount.add(gap)
                var next = previous.add(one)
                while (next < current && missingPreview.size < previewLimit) {
                    missingPreview += format(next)
                    next = next.add(one)
                }
            }
        }

        val first = orderedIds.firstOrNull()?.let(::format)
        val last = orderedIds.lastOrNull()?.let(::format)
        val missingAsLong = missingCount
            .min(BigInteger.valueOf(Long.MAX_VALUE))
            .toLong()
        val contiguous = rawIds.isNotEmpty() &&
            invalid.isEmpty() &&
            duplicates.isEmpty() &&
            missingCount.signum() == 0

        val reason = when {
            rawIds.isEmpty() ->
                "$productId has no canonical draw IDs to inspect."
            invalid.isNotEmpty() ->
                "$productId has invalid non-natural draw IDs: ${invalid.take(previewLimit).joinToString(", ")}."
            duplicates.isNotEmpty() ->
                "$productId has duplicate numeric draw IDs: ${duplicates.joinToString(", ")}."
            missingCount.signum() > 0 ->
                "$productId is missing $missingAsLong draw ID(s) between $first and $last; " +
                    "preview: ${missingPreview.joinToString(", ")}."
            else ->
                "$productId draw IDs form a continuous natural-number sequence from $first to $last."
        }

        return DrawIdSequenceAudit(
            productId = productId,
            observedRecordCount = rawIds.size,
            validDrawIdCount = parsed.size,
            firstDrawId = first,
            lastDrawId = last,
            missingDrawIdCount = missingAsLong,
            missingDrawIdPreview = missingPreview,
            duplicateDrawIds = duplicates,
            invalidDrawIds = invalid,
            isContiguous = contiguous,
            reason = reason
        )
    }

    fun isNaturalDrawId(value: String): Boolean {
        if (!asciiDigits.matches(value)) return false
        val number = value.toBigIntegerOrNull() ?: return false
        return number.signum() > 0
    }
}
