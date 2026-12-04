package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource

/**
 * A pool record is only a validated routing envelope. It is not a replacement
 * for canonical history and does not persist or alter source evidence.
 */
data class VerifiedPoolRecord(
    val pool: LotteryDataPool,
    val identity: DrawIdentity,
    val payload: LotteryResultPayload,
    val verification: VerificationDecision,
    val evidenceRecordIds: Map<PrimarySource, String>
) {
    companion object {
        fun create(
            identity: DrawIdentity,
            payload: LotteryResultPayload,
            verification: VerificationDecision,
            evidenceRecordIds: Map<PrimarySource, String>
        ): VerifiedPoolRecord {
            require(verification.status == VerificationStatus.TRUE) {
                "Only TRUE source-verified draws may enter a data pool."
            }
            require(verification.agreeingSources.size >= 2) {
                "A pool record requires at least two agreeing primary sources."
            }
            require(verification.agreeingSources.all {
                it in PrimarySource.ACTIVE_PRIMARY_SOURCES
            }) {
                "Inactive or historical sources cannot verify a pool record."
            }
            require(evidenceRecordIds.keys == verification.agreeingSources) {
                "Evidence references must cover exactly the agreeing sources."
            }
            require(evidenceRecordIds.values.all { it.matches(Regex("[a-f0-9]{64}")) }) {
                "Every source evidence reference must be a SHA-256 content ID."
            }
            require(payload.productId == identity.productId) {
                "Payload product does not match draw identity."
            }
            require(LotteryResultPayloadValidator.validate(payload) == PayloadValidation.Valid) {
                "Payload schema validation failed."
            }
            val pool = requireNotNull(LotteryDataPool.forProduct(identity.productId)) {
                "No data pool is configured for this product."
            }
            return VerifiedPoolRecord(
                pool = pool,
                identity = identity,
                payload = payload,
                verification = verification,
                evidenceRecordIds = evidenceRecordIds.toMap()
            )
        }
    }
}
