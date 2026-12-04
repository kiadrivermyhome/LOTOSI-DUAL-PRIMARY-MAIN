package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import java.time.Instant
import java.time.ZoneId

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
 * Selects the newest observed draw frontier for one LOTOSI product and slot,
 * then evaluates exact-identity 2-of-3 on that frontier only.
 *
 * Important: an older draw with a two-source quorum cannot hide a newer
 * single-source observation. Draw IDs, timestamps and slots are never merged.
 * This is a pure domain use case: no HTTP, persistence or neural training.
 */
class DiscoverLatestDrawUseCase(
    private val zoneId: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
) {
    fun execute(
        query: LatestDrawDiscoveryQuery,
        observations: List<SourceObservation>
    ): LatestDrawDiscoveryReport {
        val product = LotteryProduct.entries.singleOrNull {
            it.productId == query.productId
        } ?: return invalid(query, observations.size, "Unknown LOTOSI product.")

        val slot = product.drawSlots.singleOrNull {
            it.slotId == query.drawSlot
        } ?: return invalid(query, observations.size, "Draw slot is not configured for this product.")

        val eligible = observations.filter { observation ->
            val identity = observation.identity
            if (observation.source !in PrimarySource.ACTIVE_PRIMARY_SOURCES ||
                identity.productId != product.productId ||
                identity.drawSlot != slot.slotId
            ) {
                false
            } else {
                val local = identity.drawAt.atZone(zoneId)
                val localTime = local.toLocalTime()
                local.dayOfWeek in product.drawDays &&
                    !localTime.isBefore(slot.windowStart) &&
                    !localTime.isAfter(slot.windowEnd)
            }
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
                reason = "No eligible active-primary-source observations exist for this product and slot."
            )
        }

        val latestAt = eligible.maxOf { it.identity.drawAt }
        val latestRows = eligible.filter { it.identity.drawAt == latestAt }
        val latestIdentities = latestRows.map { it.identity }.distinct()
            .sortedWith(
                compareBy<DrawIdentity> { it.productId }
                    .thenBy { it.drawId }
                    .thenBy { it.drawSlot }
            )

        if (latestIdentities.size != 1) {
            return LatestDrawDiscoveryReport(
                query = query,
                status = LatestDrawDiscoveryStatus.AMBIGUOUS,
                latestDrawAt = latestAt,
                candidateIdentities = latestIdentities,
                latestObservations = latestRows,
                verification = null,
                ignoredObservationCount = ignoredCount,
                reason = "Multiple draw identities share the latest observed timestamp; discovery will not choose between them."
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
                "Newest observed draw has an exact 2-of-3 matching pair; candidate is ready for explicit Manual Refresh validation."
            LatestDrawDiscoveryStatus.PENDING ->
                "Newest observed draw has fewer than two matching active primary sources; older quorum results were not substituted."
            LatestDrawDiscoveryStatus.CONFLICT ->
                "Newest observed draw has no matching source pair; canonical update is blocked."
            else -> error("Unexpected discovery status.")
        }

        return LatestDrawDiscoveryReport(
            query = query,
            status = status,
            latestDrawAt = latestAt,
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
