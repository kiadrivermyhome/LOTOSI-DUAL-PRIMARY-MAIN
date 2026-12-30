package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import java.net.URI
import java.security.MessageDigest
import java.time.Instant

/**
 * Raw source bytes are supplied by the ingestion boundary and hashed here.
 * A caller-provided digest alone is never accepted as proof of evidence integrity.
 */
data class TrainingSourceEvidence(
    val source: PrimarySource,
    val sourceUrl: String,
    val rawEvidence: ByteArray
)

data class TrainingAdmissionRequest(
    val expectedIdentity: DrawIdentity,
    val expectedNormalizedResult: String,
    val payload: LotteryResultPayload,
    val verification: VerificationDecision,
    val observations: List<SourceObservation>,
    val evidence: List<TrainingSourceEvidence>,
    val evaluatedAt: Instant
)

data class TrainingAdmissionDecision(
    val eligible: Boolean,
    val acceptedSources: Set<PrimarySource>,
    val rejectedSources: Set<PrimarySource>,
    val reason: String
)

class TrainingAdmissionPolicy {
    fun evaluate(request: TrainingAdmissionRequest): TrainingAdmissionDecision {
        fun reject(reason: String, rejected: Set<PrimarySource> = emptySet()) =
            TrainingAdmissionDecision(false, emptySet(), rejected, reason)

        val targetCode = DrawIdSequenceAuditor.parseDrawIdInput(request.expectedIdentity.drawId)
            ?: return reject("Training blocked: target must be an official positive mã kỳ in #xxxxx form.")
        val canonicalTarget = request.expectedIdentity.copy(drawId = targetCode)
        val canonicalObservations = request.observations.map { observation ->
            val sourceCode = DrawIdSequenceAuditor.parseDrawIdInput(observation.identity.drawId)
                ?: return reject("Training blocked: a source observation has an invalid official mã kỳ.", setOf(observation.source))
            observation.copy(identity = observation.identity.copy(drawId = sourceCode))
        }

        if (request.verification.agreeingSources.any {
                it !in PrimarySource.ACTIVE_PRIMARY_SOURCES
            }) {
            return reject("Training blocked: historical or inactive sources cannot contribute to the primary-source quorum.")
        }

        // Never trust a caller-supplied quorum decision. Recompute it from every
        // observation so conflicting duplicates and forged source sets fail closed.
        val recomputedVerification = TwoOfThreeVerifier().verify(
            canonicalTarget,
            canonicalObservations
        )
        if (recomputedVerification.status != request.verification.status ||
            recomputedVerification.agreeingSources != request.verification.agreeingSources ||
            recomputedVerification.dissentingSources != request.verification.dissentingSources ||
            recomputedVerification.unusableSources != request.verification.unusableSources
        ) {
            return reject("Training blocked: supplied verification does not match independently recomputed source quorum.")
        }
        if (recomputedVerification.status != VerificationStatus.TRUE) {
            return reject("Training blocked: exact-draw 2-of-4 verification is not TRUE.")
        }
        if (request.verification.agreeingSources.size < PrimarySource.MINIMUM_PRIMARY_QUORUM) {
            return reject("Training blocked: fewer than two agreeing primary sources.")
        }
        if (request.verification.agreeingSources.any { it !in PrimarySource.ACTIVE_PRIMARY_SOURCES }) {
            return reject("Training blocked: historical or inactive sources cannot contribute to the primary-source quorum.")
        }
        if (request.verification.agreeingSources.size > PrimarySource.ACTIVE_PRIMARY_SOURCES.size) {
            return reject("Training blocked: verification exceeds the configured primary-source set.")
        }
        if (LotteryResultPayloadValidator.validate(request.payload) != PayloadValidation.Valid) {
            return reject("Training blocked: result schema validation did not pass.")
        }
        if (request.payload.productId != request.expectedIdentity.productId) {
            return reject("Training blocked: payload product does not match draw identity.")
        }
        val canonicalPayload = canonicalResult(request.payload)
        if (request.expectedNormalizedResult.isBlank() || canonicalPayload != request.expectedNormalizedResult) {
            return reject("Training blocked: canonical result does not match the validated payload.")
        }

        val agreeing = request.verification.agreeingSources
        // Result quorum uses product + official mã kỳ. Schedule metadata is
        // an independent gate; conflicting variants from one source cannot vote.
        val sameOfficialDraw = canonicalObservations.filter {
            it.identity.hasSameOfficialDrawId(canonicalTarget)
        }
        val metadataVariantsBySource = sameOfficialDraw.groupBy { it.source }
            .mapValues { (_, rows) ->
                rows.map { row ->
                    row.identity.drawAt.atZone(LOTOSITime.zoneId).toLocalDate() to
                        row.identity.drawSlot
                }.distinct()
            }
        val conflictingMetadataSources = agreeing.filter { source ->
            metadataVariantsBySource[source].orEmpty().size != 1
        }.toSet()
        if (conflictingMetadataSources.isNotEmpty()) {
            return reject(
                "Training blocked: an agreeing source has conflicting or unresolved date/session metadata for the official mã kỳ.",
                conflictingMetadataSources
            )
        }
        val metadataMismatchSources = agreeing.filter { source ->
            val rows = sameOfficialDraw.filter { it.source == source }
            rows.isEmpty() || rows.any { !it.identity.hasSameScheduleMetadata(canonicalTarget) }
        }.toSet()
        if (metadataMismatchSources.isNotEmpty()) {
            return reject(
                "Training blocked: result quorum is TRUE, but independent date/session metadata does not match the canonical target.",
                metadataMismatchSources
            )
        }
        val matching = request.observations.filter {
            it.identity.identifiesSameScheduledDraw(canonicalTarget) &&
                it.source in agreeing &&
                it.normalizedResult == request.expectedNormalizedResult
        }.groupBy { it.source }

        val rejected = linkedSetOf<PrimarySource>()
        val accepted = linkedSetOf<PrimarySource>()
        val evidenceBySource = request.evidence.groupBy { it.source }

        agreeing.forEach { source ->
            val rows = matching[source].orEmpty()
            val proofs = evidenceBySource[source].orEmpty()
            if (rows.size != 1 || proofs.size != 1) {
                rejected += source
                return@forEach
            }

            val observation = rows.single()
            val proof = proofs.single()
            val sourceUri = runCatching { URI(proof.sourceUrl) }.getOrNull()
            val schemeValid = sourceUri?.scheme.equals("https", ignoreCase = true)
            val authorityValid = sourceUri != null &&
                sourceUri.rawUserInfo == null &&
                (sourceUri.port == -1 || sourceUri.port == 443)
            val host = sourceUri?.host?.lowercase()
            val allowedHost = host != null && allowedHosts.getValue(source).any {
                host == it || host.endsWith(".$it")
            }
            val digest = sha256(proof.rawEvidence)
            val chronologyValid = !observation.retrievedAt.isBefore(canonicalTarget.drawAt) &&
                !observation.retrievedAt.isAfter(request.evaluatedAt)
            val metadataValid = observation.parserVersion.isNotBlank() &&
                observation.sha256.equals(digest, ignoreCase = true)

            if (proof.rawEvidence.isEmpty() || !schemeValid || !authorityValid ||
                !allowedHost || !chronologyValid || !metadataValid
            ) {
                rejected += source
            } else {
                accepted += source
            }
        }

        if (accepted.size < PrimarySource.MINIMUM_PRIMARY_QUORUM || rejected.isNotEmpty()) {
            return reject(
                "Training blocked: each agreeing source must pass provenance, raw SHA-256 and chronology checks.",
                rejected + (agreeing - accepted - rejected)
            )
        }

        return TrainingAdmissionDecision(
            eligible = true,
            acceptedSources = accepted,
            rejectedSources = emptySet(),
            reason = "Training admission passed: schema, exact-draw quorum, source provenance, raw SHA-256 and chronology are valid."
        )
    }

    private fun canonicalResult(payload: LotteryResultPayload): String = when (payload) {
        is LotteryResultPayload.NumberDraw -> payload.mainNumbers.joinToString(",") +
            (payload.specialNumber?.let { "|S:$it" } ?: "")
        is LotteryResultPayload.ThreeDigitDraw -> payload.prizeGroups.toSortedMap()
            .entries.joinToString("|") { (prize, values) -> "${prize}:${values.joinToString(",")}" }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private val allowedHosts = mapOf(
        PrimarySource.XSKT_COM_VN to setOf("xskt.com.vn"),
        PrimarySource.MINH_CHINH to setOf("minhchinh.com"),
        PrimarySource.MINH_NGOC_NET_VN to setOf("xosominhngoc.net.vn"),
        PrimarySource.VIETVUDANH_GITHUB to setOf("raw.githubusercontent.com")
    )
}
