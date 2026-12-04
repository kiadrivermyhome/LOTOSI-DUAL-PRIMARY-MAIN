package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource

/**
 * Fail-closed integrity check for rows read back from canonical draw history.
 *
 * A row is usable only when its persisted product, payload, routed pool,
 * verification state and immutable-evidence references remain consistent.
 * This does not replace re-reading and hashing raw evidence at training admission.
 */
sealed interface CanonicalDrawHistoryIntegrity {
    data object Valid : CanonicalDrawHistoryIntegrity
    data class Invalid(val reason: String) : CanonicalDrawHistoryIntegrity
}

object CanonicalDrawHistoryIntegrityValidator {
    fun validate(
        identity: DrawIdentity,
        poolId: String,
        payload: LotteryResultPayload,
        verificationStatus: String,
        evidenceSha256BySource: Map<String, String>
    ): CanonicalDrawHistoryIntegrity {
        if (verificationStatus != VerificationStatus.TRUE.name) {
            return invalid("Canonical history row is not source-verified TRUE.")
        }

        if (payload.productId != identity.productId) {
            return invalid("Stored payload product does not match draw identity.")
        }

        val expectedPoolId = LotteryDataPool.forProduct(identity.productId)?.poolId
            ?: return invalid("No canonical data pool is configured for this product.")
        if (poolId != expectedPoolId) {
            return invalid("Stored pool routing does not match the draw product.")
        }

        val payloadValidation = LotteryResultPayloadValidator.validate(payload)
        if (payloadValidation != PayloadValidation.Valid) {
            val reason = (payloadValidation as? PayloadValidation.Invalid)?.reason
                ?: "Stored payload validation failed."
            return invalid("Stored canonical payload is invalid: $reason")
        }

        val activeSourceIds = PrimarySource.ACTIVE_PRIMARY_SOURCES.mapTo(mutableSetOf()) { it.name }
        if (evidenceSha256BySource.size < 2) {
            return invalid("Canonical history row has fewer than two source-evidence references.")
        }
        if (evidenceSha256BySource.keys.any { it !in activeSourceIds }) {
            return invalid("Canonical history row references an inactive or unknown source.")
        }
        if (evidenceSha256BySource.values.any { !it.matches(SHA256_PATTERN) }) {
            return invalid("Canonical history row contains an invalid evidence SHA-256 reference.")
        }

        return CanonicalDrawHistoryIntegrity.Valid
    }

    private fun invalid(reason: String) = CanonicalDrawHistoryIntegrity.Invalid(reason)

    private val SHA256_PATTERN = Regex("[a-f0-9]{64}")
}
