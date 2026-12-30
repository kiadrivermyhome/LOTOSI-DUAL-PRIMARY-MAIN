package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.SourceObservation
import com.lotosi.app.domain.VerificationStatus
import com.lotosi.app.domain.LotteryResultPayloadCanonicalizer

/**
 * Avoids repeated historical provider requests after a draw has been admitted.
 *
 * A row is reusable only when the Canonical row is TRUE and at least two
 * distinct approved sources have persisted immutable observations for the
 * exact identity and exact canonical normalized payload. Pending/conflicting
 * or evidence-incomplete identities are deliberately retried.
 */
internal object VerifiedCanonicalEvidenceSkipPolicy {
    fun canSkip(
        identity: DrawIdentity,
        canonicalStatus: String,
        canonicalNormalizedResult: String,
        storedObservations: List<SourceObservation>
    ): Boolean {
        if (canonicalStatus != VerificationStatus.TRUE.name ||
            canonicalNormalizedResult.isBlank()
        ) return false

        val agreeingSources = storedObservations.asSequence()
            .filter { it.identity == identity }
            .filter { it.source in PrimarySource.ACTIVE_PRIMARY_SOURCES }
            .filter {
                LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                    identity.productId,
                    it.normalizedResult
                ) == canonicalNormalizedResult
            }
            .map { it.source }
            .distinct()
            .count()

        return agreeingSources >= PrimarySource.MINIMUM_PRIMARY_QUORUM
    }
}
