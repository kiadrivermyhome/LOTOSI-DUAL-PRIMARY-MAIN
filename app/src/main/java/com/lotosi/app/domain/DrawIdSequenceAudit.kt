package com.lotosi.app.domain

import java.math.BigInteger

/**
 * Product-wide draw-ID sequence audit.
 *
 * Dates, weekdays and elapsed time are deliberately not inputs. IDs are
 * positive base-10 natural numbers. Leading zeroes are retained for display.
 * Callers supply records in chronological order so this audit can also detect
 * a numeric ID sequence that moves backwards in time.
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
        val rawIds = chronologicalDrawIds.toList()
        val parsed = rawIds.mapNotNull { raw ->
            if (!isNaturalDrawId(raw)) null else ParsedId(raw, BigInteger(raw))
        }
        val invalid = rawIds.filterNot(::isNaturalDrawId).distinct().sorted()
        val displayWidth = maxOf(5, parsed.maxOfOrNull { it.original.length } ?: 5)
        fun format(value: BigInteger): String = value.toString().padStart(displayWidth, '0')

        val frequencies = parsed.groupingBy { it.numeric }.eachCount()
        val duplicates = frequencies.filterValues { it > 1 }.keys.sorted().map(::format)

        val outOfOrder = parsed.zipWithNext()
            .filter { (previous, current) -> current.numeric <= previous.numeric }
            .map { (previous, current) -> "${previous.original}→${current.original}" }
            .distinct()
            .take(PREVIEW_LIMIT)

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
        val contiguous = rawIds.isNotEmpty() &&
            invalid.isEmpty() &&
            duplicates.isEmpty() &&
            outOfOrder.isEmpty() &&
            missingCount.signum() == 0 &&
            parsed.size == rawIds.size

        val reason = when {
            rawIds.isEmpty() -> "$productId has no canonical draw IDs to inspect."
            invalid.isNotEmpty() ->
                "$productId has invalid non-natural draw IDs: ${invalid.take(PREVIEW_LIMIT).joinToString(", ")}."
            duplicates.isNotEmpty() ->
                "$productId has duplicate numeric draw IDs: ${duplicates.joinToString(", ")}."
            outOfOrder.isNotEmpty() ->
                "$productId draw IDs are not strictly increasing in chronological order: ${outOfOrder.joinToString(", ")}."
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
            outOfOrderTransitions = outOfOrder,
            isContiguous = contiguous,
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
}
