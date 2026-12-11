package com.lotosi.app.domain

import java.math.BigInteger

/**
 * Product-wide natural-number draw-ID audit.
 *
 * The audit deliberately ignores input order, dates, weekdays, timestamps
 * and elapsed time. It converts IDs to positive BigIntegers, sorts them
 * numerically, then checks duplicate numeric values and missing integers
 * between the smallest and largest observed values. Leading zeroes are kept
 * for display only and never affect numeric comparison.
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
    /** Kept for older UI/report consumers; input order is not a validation rule and this is always empty. */
    val outOfOrderTransitions: List<String>,
    val isContiguous: Boolean,
    val reason: String
)

object DrawIdSequenceAuditor {
    private val asciiDigits = Regex("[0-9]+")
    private val one = BigInteger.ONE
    private const val PREVIEW_LIMIT = 20

    private data class ParsedId(val original: String, val numeric: BigInteger)

    fun audit(productId: String, chronologicalDrawIds: Iterable<String>): DrawIdSequenceAudit {
        require(productId.isNotBlank()) { "Product ID is required." }
        // Parameter name is retained for source compatibility; input order is ignored.
        val rawIds = chronologicalDrawIds.toList()
        val parsed = rawIds.mapNotNull { raw ->
            if (!isNaturalDrawId(raw)) null else ParsedId(raw, BigInteger(raw))
        }
        val invalid = rawIds.filterNot(::isNaturalDrawId).distinct().sorted()
        val displayWidth = maxOf(5, parsed.maxOfOrNull { it.original.length } ?: 5)
        fun format(value: BigInteger): String = value.toString().padStart(displayWidth, '0')

        val frequencies = parsed.groupingBy { it.numeric }.eachCount()
        val duplicates = frequencies.filterValues { it > 1 }.keys.sorted().map(::format)
        val uniqueIds = frequencies.keys.sorted()

        var missingCount = BigInteger.ZERO
        val missingPreview = mutableListOf<String>()
        for (index in 1 until uniqueIds.size) {
            val previous = uniqueIds[index - 1]
            val current = uniqueIds[index]
            val gap = current.subtract(previous).subtract(one)
            if (gap.signum() > 0) {
                missingCount = missingCount.add(gap)
                var next = previous.add(one)
                while (next < current && missingPreview.size < PREVIEW_LIMIT) {
                    missingPreview += format(next)
                    next = next.add(one)
                }
            }
        }

        val first = uniqueIds.firstOrNull()?.let(::format)
        val last = uniqueIds.lastOrNull()?.let(::format)
        val missingAsLong = missingCount.min(BigInteger.valueOf(Long.MAX_VALUE)).toLong()
        val isContiguous = rawIds.isNotEmpty() &&
            invalid.isEmpty() &&
            duplicates.isEmpty() &&
            missingCount.signum() == 0 &&
            parsed.size == rawIds.size

        val reason = when {
            rawIds.isEmpty() -> "$productId has no canonical draw IDs to inspect."
            invalid.isNotEmpty() ->
                "$productId has invalid non-natural draw IDs: ${invalid.take(PREVIEW_LIMIT).joinToString(", ")}."
            duplicates.isNotEmpty() ->
                "$productId has duplicate numeric draw IDs: ${duplicates.joinToString(", ")}."
            missingCount.signum() > 0 ->
                "$productId is missing $missingAsLong natural draw ID(s) between $first and $last; " +
                    "preview: ${missingPreview.joinToString(", ")}."
            else ->
                "$productId natural draw IDs are numerically consecutive from $first to $last."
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
            outOfOrderTransitions = emptyList(),
            isContiguous = isContiguous,
            reason = reason
        )
    }

    fun isNaturalDrawId(value: String): Boolean {
        if (!asciiDigits.matches(value)) return false
        return value.toBigIntegerOrNull()?.signum() == 1
    }

    /** Compare provider-issued draw IDs numerically; zero padding is display only. */
    fun compareNaturalDrawIds(first: String, second: String): Int {
        require(isNaturalDrawId(first)) { "First draw ID is not a positive natural number." }
        require(isNaturalDrawId(second)) { "Second draw ID is not a positive natural number." }
        return BigInteger(first).compareTo(BigInteger(second))
    }

    /** Return the next positive natural provider ID, preserving zero-padding width. */
    fun nextNaturalDrawId(current: String): String {
        require(isNaturalDrawId(current)) { "Current draw ID is not a positive natural number." }
        return BigInteger(current).add(one).toString().padStart(maxOf(5, current.length), '0')
    }
}
