package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import java.time.Instant

/**
 * Stable cross-provider draw identity.
 *
 * Equality is based on productId, drawId, draw date and drawSlot. The legacy
 * drawAt field is populated with a deterministic slot anchor derived from the
 * catalog (slot.windowStart) so existing ordering/storage contracts remain
 * compatible. It is not an assertion that every provider published that
 * exact wall-clock draw time. Source retrieval time is stored separately.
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
        if (!DrawIdSequenceAuditor.isNaturalDrawId(expectedIdentity.drawId)) {
            return VerificationDecision(
                status = VerificationStatus.PENDING,
                trainingEligible = false,
                agreeingSources = emptySet(),
                dissentingSources = emptySet(),
                unusableSources = emptySet(),
                reason = "Source verification is blocked: draw ID must be a positive natural-number code."
            )
        }
        val activeObservations = observations.filter {
            it.source in PrimarySource.ACTIVE_PRIMARY_SOURCES
        }
        val matchingIdentity = activeObservations.filter { it.identity == expectedIdentity }
        val groupedBySource = matchingIdentity.groupBy { it.source }

        // Stored observations may contain legacy optional metadata (Power Jackpot 2
        // or Lotto bonus). Normalize that metadata for quorum comparison without
        // rewriting the immutable observation or its evidence digest.
        val normalizedKeysBySource = groupedBySource.mapValues { (_, rows) ->
            rows.map { row ->
                LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                    expectedIdentity.productId,
                    row.normalizedResult
                )
            }
        }
        // Malformed rows are quarantined individually and do not erase a
        // valid observation from the same provider. A provider is unusable only
        // when its remaining valid rows contain multiple distinct result keys.
        val unusable = normalizedKeysBySource
            .filterValues { keys -> keys.filterNotNull().distinct().size > 1 }
            .keys

        val usableBySource = groupedBySource.filterKeys { it !in unusable }
        val normalizedResultBySource = usableBySource.mapValues { (_, rows) ->
            requireNotNull(
                LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                    expectedIdentity.productId,
                    rows.first().normalizedResult
                )
            )
        }

        val resultGroups = normalizedResultBySource.entries.groupBy { it.value }
        // A 2–2 split is not a valid quorum: two incompatible pairs do not
        // establish one unambiguous result. Accept only a unique result group.
        val quorumCandidates = resultGroups.values.filter {
            it.map { entry -> entry.key }.distinct().size >= PrimarySource.MINIMUM_PRIMARY_QUORUM
        }
        val quorum = quorumCandidates.singleOrNull()

        if (quorum != null) {
            val agreeing = quorum.map { it.key }.toSet()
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

        val distinctResults = normalizedResultBySource.values.distinct()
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
