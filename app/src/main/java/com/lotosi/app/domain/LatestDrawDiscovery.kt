package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import java.math.BigInteger
import java.time.Instant

/** A product/slot pair whose latest published draw is being discovered. */
data class LatestDrawDiscoveryQuery(
    val productId: String,
    val drawSlot: String
)

/**
 * Discovery status is deliberately separate from canonical verification and
 * training admission. QUORUM_TRUE only identifies a candidate for a later
 * explicit Manual Refresh call; this use case never writes or trains.
 */
enum class LatestDrawDiscoveryStatus {
    INVALID_QUERY,
    NO_DATA,
    AMBIGUOUS,
    PENDING,
    CONFLICT,
    QUORUM_TRUE
}

data class LatestDrawDiscoveryReport(
    val query: LatestDrawDiscoveryQuery,
    val status: LatestDrawDiscoveryStatus,
    val latestDrawAt: Instant?,
    val candidateIdentities: List<DrawIdentity>,
    val latestObservations: List<SourceObservation>,
    val verification: VerificationDecision?,
    val ignoredObservationCount: Int,
    val reason: String
)

/**
 * Selects the latest observed product/slot frontier by provider-issued
 * natural draw ID. Timestamp, weekday, time-of-day and calendar spacing are
 * metadata only and never choose which result is newest.
 *
 * An older draw with a two-source quorum cannot hide a larger observed ID
 * that has only one source. IDs are compared numerically, so zero padding
 * does not alter ordering.
 */
class DiscoverLatestDrawUseCase {
    fun execute(
        query: LatestDrawDiscoveryQuery,
        observations: List<SourceObservation>
    ): LatestDrawDiscoveryReport {
        val product = LotteryProduct.entries.singleOrNull {
            it.productId == query.productId
        } ?: return invalid(query, observations.size, "Unknown LOTOSI product.")

        val lottoAllSessions = product.productId == LotteryProduct.LOTTO_5_35.productId &&
            query.drawSlot == DatasetSnapshotScope.ALL_SESSIONS
        val acceptedSlots = if (lottoAllSessions) {
            product.drawSlots.map { it.slotId }.toSet()
        } else {
            val slot = product.drawSlots.singleOrNull { it.slotId == query.drawSlot }
                ?: return invalid(query, observations.size, "Draw slot is not configured for this product.")
            setOf(slot.slotId)
        }

        val eligible = observations.filter { observation ->
            val identity = observation.identity
            observation.source in PrimarySource.ACTIVE_PRIMARY_SOURCES &&
                identity.productId == product.productId &&
                identity.drawSlot in acceptedSlots &&
                DrawIdSequenceAuditor.isNaturalDrawId(identity.drawId)
        }

        val ignoredCount = observations.size - eligible.size
        if (eligible.isEmpty()) {
            return LatestDrawDiscoveryReport(
                query = query,
                status = LatestDrawDiscoveryStatus.NO_DATA,
                latestDrawAt = null,
                candidateIdentities = emptyList(),
                latestObservations = emptyList(),
                verification = null,
                ignoredObservationCount = ignoredCount,
                reason = "No valid natural draw-ID observations exist for this product and slot."
            )
        }

        val newestId = eligible.maxOf { BigInteger(it.identity.drawId) }
        val latestRows = eligible.filter { BigInteger(it.identity.drawId) == newestId }
        val latestIdentities = latestRows.map { it.identity }.distinct()
            .sortedWith(
                compareBy<DrawIdentity> { it.productId }
                    .thenBy { BigInteger(it.drawId) }
                    .thenBy { it.drawSlot }
                    .thenBy { it.drawAt }
            )

        if (latestIdentities.size != 1) {
            return LatestDrawDiscoveryReport(
                query = query,
                status = LatestDrawDiscoveryStatus.AMBIGUOUS,
                latestDrawAt = latestIdentities.map { it.drawAt }.minOrNull(),
                candidateIdentities = latestIdentities,
                latestObservations = latestRows,
                verification = null,
                ignoredObservationCount = ignoredCount,
                reason = "The maximum observed draw ID is attached to multiple distinct source identities; exact source identity is ambiguous."
            )
        }

        val candidate = latestIdentities.single()
        val verification = TwoOfThreeVerifier().verify(candidate, latestRows)
        val status = when (verification.status) {
            VerificationStatus.TRUE -> LatestDrawDiscoveryStatus.QUORUM_TRUE
            VerificationStatus.PENDING -> LatestDrawDiscoveryStatus.PENDING
            VerificationStatus.CONFLICT -> LatestDrawDiscoveryStatus.CONFLICT
        }
        val reason = when (status) {
            LatestDrawDiscoveryStatus.QUORUM_TRUE ->
                "Largest observed draw ID has an exact 2-of-3 matching pair; candidate is ready for explicit Manual Refresh validation."
            LatestDrawDiscoveryStatus.PENDING ->
                "Largest observed draw ID has fewer than two matching active primary sources; an older ID quorum was not substituted."
            LatestDrawDiscoveryStatus.CONFLICT ->
                "Largest observed draw ID has no matching source pair; canonical update is blocked."
            else -> error("Unexpected discovery status.")
        }

        return LatestDrawDiscoveryReport(
            query = query,
            status = status,
            latestDrawAt = candidate.drawAt,
            candidateIdentities = listOf(candidate),
            latestObservations = latestRows,
            verification = verification,
            ignoredObservationCount = ignoredCount,
            reason = reason
        )
    }

    private fun invalid(
        query: LatestDrawDiscoveryQuery,
        ignoredCount: Int,
        reason: String
    ) = LatestDrawDiscoveryReport(
        query = query,
        status = LatestDrawDiscoveryStatus.INVALID_QUERY,
        latestDrawAt = null,
        candidateIdentities = emptyList(),
        latestObservations = emptyList(),
        verification = null,
        ignoredObservationCount = ignoredCount,
        reason = reason
    )
}
