package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import kotlin.ConsistentCopyVisibility

/**
 * A pool record is a validated routing envelope referencing immutable evidence.
 * It is not a replacement for the source evidence store.
 */
@ConsistentCopyVisibility
data class VerifiedPoolRecord internal constructor(
    val pool: LotteryDataPool,
    val identity: DrawIdentity,
    val payload: LotteryResultPayload,
    val verification: VerificationDecision,
    val evidenceRecordIds: Map<PrimarySource, String>
) {
    companion object {
        internal fun createAfterAdmission(
            identity: DrawIdentity,
            payload: LotteryResultPayload,
            verification: VerificationDecision,
            evidenceRecordIds: Map<PrimarySource, String>,
            acceptedSources: Set<PrimarySource>
        ): VerifiedPoolRecord {
            require(verification.status == VerificationStatus.TRUE) {
                "Only TRUE source-verified draws may enter a data pool."
            }
            require(acceptedSources.size >= 2 && acceptedSources == verification.agreeingSources) {
                "Pool admission requires the exact source set accepted by the evidence policy."
            }
            require(acceptedSources.all { it in PrimarySource.ACTIVE_PRIMARY_SOURCES }) {
                "Inactive or historical sources cannot verify a pool record."
            }
            require(evidenceRecordIds.keys == acceptedSources) {
                "Evidence references must cover exactly the admitted sources."
            }
            require(evidenceRecordIds.values.all { it.matches(Regex("[a-f0-9]{64}")) }) {
                "Every source evidence reference must be a SHA-256 content ID."
            }
            val canonicalDrawId = DrawIdSequenceAuditor.parseDrawIdInput(identity.drawId)
                ?: throw IllegalArgumentException(
                    "Provider draw ID must be a positive natural-number code."
                )
            val canonicalIdentity = identity.copy(drawId = canonicalDrawId)
            require(payload.productId == canonicalIdentity.productId) {
                "Payload product does not match draw identity."
            }
            require(LotteryResultPayloadValidator.validate(payload) == PayloadValidation.Valid) {
                "Payload schema validation failed."
            }
            val pool = requireNotNull(LotteryDataPool.forProduct(canonicalIdentity.productId)) {
                "No data pool is configured for this product."
            }
            return VerifiedPoolRecord(
                pool = pool,
                identity = canonicalIdentity,
                payload = payload,
                verification = verification,
                evidenceRecordIds = evidenceRecordIds.toMap()
            )
        }
    }
}
