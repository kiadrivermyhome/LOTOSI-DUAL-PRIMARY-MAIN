package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import java.time.Instant

/**
 * Cross-provider draw reference.
 *
 * The official Draw ID is the lottery mã kỳ, scoped by productId. Its
 * canonical storage code is digits only and at least five characters; the
 * operator-facing label adds a display-only '#' prefix (for example #01437).
 *
 * drawAt/drawSlot are independent schedule metadata, not part of the official
 * mã kỳ. They are retained and validated separately so providers that report
 * the same mã kỳ with different dates do not create different draw IDs.
 *
 * The legacy drawAt field may contain the deterministic slot anchor
 * (slot.windowStart); it is not an assertion that every provider published
 * that exact wall-clock time. Source retrieval time is stored separately.
 */
data class DrawIdentity(
    val productId: String,
    val drawId: String,
    val drawAt: Instant,
    val drawSlot: String
) {
    init {
        require(productId.isNotBlank())
        require(drawId.isNotBlank())
        require(drawSlot.isNotBlank())
    }

    /** Canonical official mã kỳ digits (without the display-only # prefix). */
    val officialDrawCode: String?
        get() = DrawIdSequenceAuditor.parseDrawIdInput(drawId)

    /** Operator-facing mã kỳ label, e.g. #01437. */
    val officialDrawIdLabel: String?
        get() = DrawIdSequenceAuditor.displayDrawId(drawId)

    /** Product-scoped official ID key. It deliberately excludes date and session. */
    val officialDrawKey: String?
        get() = DrawIdSequenceAuditor.officialDrawKey(productId, drawId)

    /** Copy for canonical RAW/Canonical/Training storage (digits only, minimum width five). */
    fun canonicalized(): DrawIdentity =
        copy(drawId = officialDrawCode ?: error("Draw ID is not a positive natural mã kỳ."))

    /** Same official draw when product and mã kỳ match, irrespective of date/session metadata. */
    fun hasSameOfficialDrawId(other: DrawIdentity): Boolean =
        productId == other.productId &&
            officialDrawCode != null &&
            officialDrawCode == other.officialDrawCode

    /** Date and slot comparison is deliberately separate from official Draw ID comparison. */
    fun hasSameScheduleMetadata(other: DrawIdentity): Boolean =
        drawAt.atZone(LOTOSITime.zoneId).toLocalDate() ==
            other.drawAt.atZone(LOTOSITime.zoneId).toLocalDate() &&
            drawSlot == other.drawSlot

    /** Same product-scoped official mã kỳ with matching independently resolved date/session metadata. */
    fun identifiesSameScheduledDraw(other: DrawIdentity): Boolean =
        hasSameOfficialDrawId(other) && hasSameScheduleMetadata(other)
}

data class SourceObservation(
    val source: PrimarySource,
    val identity: DrawIdentity,
    val normalizedResult: String,
    val retrievedAt: Instant,
    val parserVersion: String,
    val sha256: String
) {
    init {
        require(normalizedResult.isNotBlank())
        require(parserVersion.isNotBlank())
        require(sha256.matches(Regex("[a-fA-F0-9]{64}")))
    }
}

enum class VerificationStatus {
    TRUE,
    PENDING,
    CONFLICT
}

data class VerificationDecision(
    val status: VerificationStatus,
    val trainingEligible: Boolean,
    val agreeingSources: Set<PrimarySource>,
    val dissentingSources: Set<PrimarySource>,
    val unusableSources: Set<PrimarySource>,
    val reason: String
)

class TwoOfThreeVerifier { // Compatibility name; this verifier implements the 2-of-4 quorum.
    fun verify(
        expectedIdentity: DrawIdentity,
        observations: List<SourceObservation>
    ): VerificationDecision {
        val targetCode = DrawIdSequenceAuditor.parseDrawIdInput(expectedIdentity.drawId)
        if (targetCode == null) {
            return VerificationDecision(
                status = VerificationStatus.PENDING,
                trainingEligible = false,
                agreeingSources = emptySet(),
                dissentingSources = emptySet(),
                unusableSources = emptySet(),
                reason = "Source verification is blocked: target must be an official positive mã kỳ."
            )
        }
        val canonicalExpectedIdentity = expectedIdentity.copy(drawId = targetCode)
        val activeObservations = observations.filter {
            it.source in PrimarySource.ACTIVE_PRIMARY_SOURCES
        }
        val matchingIdentity = activeObservations.filter {
            it.identity.identifiesSameScheduledDraw(canonicalExpectedIdentity)
        }
        val groupedBySource = matchingIdentity.groupBy { it.source }

        val unusable = groupedBySource
            .filterValues { rows -> rows.map { it.normalizedResult }.distinct().size > 1 }
            .keys

        val usableBySource = groupedBySource
            .filterKeys { it !in unusable }
            .mapValues { (_, rows) -> rows.first() }

        val resultGroups = usableBySource.values.groupBy { it.normalizedResult }
        val quorum = resultGroups.values
            .filter { it.map(SourceObservation::source).distinct().size >= PrimarySource.MINIMUM_PRIMARY_QUORUM }
            .maxByOrNull { it.map(SourceObservation::source).distinct().size }

        if (quorum != null) {
            val agreeing = quorum.map(SourceObservation::source).toSet()
            val dissenting = usableBySource.keys - agreeing
            return VerificationDecision(
                status = VerificationStatus.TRUE,
                trainingEligible = false,
                agreeingSources = agreeing,
                dissentingSources = dissenting,
                unusableSources = unusable,
                reason = "Quorum reached; training admission is blocked until schema, provenance, SHA-256 evidence and chronology are validated."
            )
        }

        val distinctResults = usableBySource.values.map { it.normalizedResult }.distinct()
        val status = if (distinctResults.size >= 2) {
            VerificationStatus.CONFLICT
        } else {
            VerificationStatus.PENDING
        }

        return VerificationDecision(
            status = status,
            trainingEligible = false,
            agreeingSources = emptySet(),
            dissentingSources = emptySet(),
            unusableSources = unusable,
            reason = when (status) {
                VerificationStatus.CONFLICT -> "No matching pair among the four active primary sources."
                else -> "Fewer than two matching sources among the four configured providers are available."
            }
        )
    }
}
