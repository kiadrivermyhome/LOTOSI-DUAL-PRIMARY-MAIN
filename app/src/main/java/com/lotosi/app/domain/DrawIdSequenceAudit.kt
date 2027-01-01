package com.lotosi.app.domain

import java.math.BigInteger

/**
 * Product-wide natural-number draw-ID audit.
 *
 * Draw ID is the official lottery issue code (mã kỳ), scoped by product.
 * The # prefix is presentation only: stored IDs contain digits only, while
 * the display form is #xxxxx. Codes are canonicalized to at least five digits.
 *
 * Sequence continuity uses only official Draw IDs. Dates and sessions are
 * independent product-specific metadata and never create a second draw ID.
 * Input order, weekdays, timestamps and elapsed time are ignored here.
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
            val canonicalCode = parseDrawIdInput(raw) ?: return@mapNotNull null
            ParsedId(raw, BigInteger(canonicalCode))
        }
        val invalid = rawIds.filter { parseDrawIdInput(it) == null }.distinct().sorted()
        fun format(value: BigInteger): String = value.toString().padStart(5, '0')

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

    /**
     * Canonical official mã kỳ. Keeps the numeric code, pads to five digits,
     * and never includes the display-only '#'. Invalid IDs return null.
     */
    fun canonicalDrawId(value: String): String? {
        if (!isNaturalDrawId(value)) return null
        return BigInteger(value).toString().padStart(5, '0')
    }

    /**
     * Parse a provider/operator input code. The optional leading '#' is a
     * display prefix only; the canonical stored value is digits without '#'.
     */
    fun parseDrawIdInput(value: String): String? =
        canonicalDrawId(value.trim().removePrefix("#"))

    /** Operator/UI label for an official draw code, accepts either 01437 or #01437. */
    fun displayDrawId(value: String): String? =
        parseDrawIdInput(value)?.let { "#$it" }

    /** Product-scoped ID key. Date and draw session are deliberately not included. */
    fun officialDrawKey(productId: String, value: String): String? {
        if (productId.isBlank()) return null
        return parseDrawIdInput(value)?.let { "$productId#$it" }
    }

    /** Compare provider-issued draw IDs numerically; zero padding is display only. */
    fun compareNaturalDrawIds(first: String, second: String): Int {
        val firstCode = parseDrawIdInput(first)
            ?: throw IllegalArgumentException("First Draw ID is not a positive official mã kỳ.")
        val secondCode = parseDrawIdInput(second)
            ?: throw IllegalArgumentException("Second Draw ID is not a positive official mã kỳ.")
        return BigInteger(firstCode).compareTo(BigInteger(secondCode))
    }

    /** Return the next positive official mã kỳ, canonicalized to at least five digits. */
    fun nextNaturalDrawId(current: String): String {
        val currentCode = parseDrawIdInput(current)
            ?: throw IllegalArgumentException("Current Draw ID is not a positive official mã kỳ.")
        return BigInteger(currentCode).add(one).toString().padStart(5, '0')
    }
}
