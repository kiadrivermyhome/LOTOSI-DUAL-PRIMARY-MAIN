package com.lotosi.app.data

import kotlinx.coroutines.CancellationException
import com.lotosi.app.domain.VerifiedPoolRecordCreator
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.DrawIdSequenceAuditor
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.LotteryResultPayloadValidator
import com.lotosi.app.domain.PayloadValidation
import com.lotosi.app.domain.PoolRecordCreationResult
import com.lotosi.app.domain.SourceEvidenceStore
import com.lotosi.app.domain.SourceObservation
import com.lotosi.app.domain.StoredSourceEvidence
import com.lotosi.app.domain.StoredTrainingAdmissionRequest
import com.lotosi.app.domain.TwoOfThreeVerifier
import com.lotosi.app.domain.VerificationDecision
import com.lotosi.app.domain.VerificationStatus
import java.time.Instant
import java.util.UUID

enum class ManualRefreshStatus {
    SAVED,
    ALREADY_CURRENT,
    PENDING,
    CONFLICT,
    INVALID_SOURCE_SET,
    INVALID_CAPTURE,
    ADMISSION_REJECTED,
    STORAGE_REJECTED
}

data class ManualRefreshReport(
    val identity: DrawIdentity,
    val status: ManualRefreshStatus,
    val verification: VerificationDecision?,
    val sourceOutcomes: Map<PrimarySource, String>,
    val evidenceRecordIds: Map<PrimarySource, String>,
    val detail: String,
    val auditRecordId: String? = null
)

/**
 * User-triggered refresh. It queries every configured approved primary source;
 * two matching sources are sufficient, missing active sources are audited as unavailable.
 * It never bypasses 2-of-4 verification and never starts neural training.
 */
class ManualRefreshCoordinator(
    adapters: List<PrimarySourceAdapter>,
    private val evidenceStore: SourceEvidenceStore,
    private val createVerifiedPoolRecord: VerifiedPoolRecordCreator,
    private val historyRepository: CanonicalDrawHistoryWriter,
    private val reconciliationAuditStore: SourceReconciliationAuditStore,
    private val clock: () -> Instant = Instant::now,
    private val onCanonicalRecordInserted: () -> Unit = {}
) : ManualRefreshRunner {
    private val adapters = adapters.toList()

    suspend fun refresh(identity: DrawIdentity): ManualRefreshReport =
        refreshInternal(identity, preFetchedCapturesInput = null, preFetchedOutcomes = emptyMap())

    /**
     * Admits captures already downloaded by discovery. Reusing those exact raw
     * responses avoids a second round of identical provider requests while all
     * digest, schema, identity, quorum, evidence and admission gates still run.
     */
    override suspend fun refresh(
        identity: DrawIdentity,
        preFetchedCaptures: List<PrimarySourceCapture>,
        preFetchedOutcomes: Map<PrimarySource, String>
    ): ManualRefreshReport =
        refreshInternal(identity, preFetchedCaptures, preFetchedOutcomes)

    private suspend fun refreshInternal(
        identityInput: DrawIdentity,
        preFetchedCapturesInput: List<PrimarySourceCapture>?,
        preFetchedOutcomes: Map<PrimarySource, String>
    ): ManualRefreshReport {
        val requestedCode = DrawIdSequenceAuditor.parseDrawIdInput(identityInput.drawId)
            ?: return report(
                identityInput, ManualRefreshStatus.INVALID_CAPTURE, null, emptyMap(), emptyMap(),
                "Requested target must be an official positive mã kỳ in #xxxxx form."
            )
        val identity = identityInput.copy(drawId = requestedCode)
        val preFetchedCaptures = preFetchedCapturesInput?.map { capture ->
            val observationCode = DrawIdSequenceAuditor.parseDrawIdInput(capture.observation.identity.drawId)
            if (observationCode == null) capture else capture.copy(
                observation = capture.observation.copy(
                    identity = capture.observation.identity.copy(drawId = observationCode)
                )
            )
        }
        val expectedSources = PrimarySource.ACTIVE_PRIMARY_SOURCES
        val configuredSources = adapters.map { it.source }
        if (configuredSources.size < PrimarySource.MINIMUM_PRIMARY_QUORUM ||
            configuredSources.toSet().size != configuredSources.size ||
            configuredSources.any { it !in expectedSources }
        ) {
            val detail = "Manual refresh requires at least two unique adapters from the four active primary sources."
            val auditId = persistAudit(identity, clock(), null, emptyMap(), emptyMap(), emptyList(), detail)
            return if (auditId != null) {
                report(
                    identity, ManualRefreshStatus.INVALID_SOURCE_SET, null, emptyMap(), emptyMap(),
                    detail, auditId
                )
            } else {
                report(
                    identity, ManualRefreshStatus.STORAGE_REJECTED, null, emptyMap(), emptyMap(),
                    "Reconciliation audit could not be persisted; no canonical write was attempted."
                )
            }
        }

        val outcomes = linkedMapOf<PrimarySource, String>()
        (expectedSources - configuredSources.toSet()).forEach { source ->
            outcomes[source] = "UNAVAILABLE: adapter not configured"
        }
        val observations = mutableListOf<SourceObservation>()
        val capturesBySource = linkedMapOf<PrimarySource, PrimarySourceCapture>()
        val evidenceIds = linkedMapOf<PrimarySource, String>()

        val prefetchedBySource = preFetchedCaptures?.associateBy { it.observation.source }.orEmpty()
        if (preFetchedCaptures != null) {
            preFetchedOutcomes.forEach { (source, outcome) ->
                if (source !in prefetchedBySource) outcomes[source] = outcome
            }
        }
        adapters.forEach { adapter ->
            val result = if (preFetchedCaptures != null) {
                val capture = prefetchedBySource[adapter.source]
                if (capture == null) {
                    outcomes.putIfAbsent(
                        adapter.source,
                        "UNAVAILABLE: discovery did not return a raw capture for this source"
                    )
                    return@forEach
                }
                SourceFetchResult.Found(capture)
            } else {
                try {
                    adapter.fetch(identity)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    outcomes[adapter.source] = "UNAVAILABLE: ${error.message ?: error.javaClass.simpleName}"
                    return@forEach
                }
            }
            when (result) {
                SourceFetchResult.NotPublished ->
                    outcomes[adapter.source] = "NOT_PUBLISHED"
                is SourceFetchResult.Unavailable ->
                    outcomes[adapter.source] = "UNAVAILABLE: ${result.reason}"
                is SourceFetchResult.Invalid ->
                    outcomes[adapter.source] = "INVALID: ${result.reason}"
                is SourceFetchResult.Found -> {
                    val sourceCapture = result.capture
                    val sourceDrawCode = DrawIdSequenceAuditor.parseDrawIdInput(
                        sourceCapture.observation.identity.drawId
                    )
                    if (sourceDrawCode == null) {
                        outcomes[adapter.source] = "INVALID: provider did not supply a natural official mã kỳ."
                        return@forEach
                    }
                    val capture = sourceCapture.copy(
                        observation = sourceCapture.observation.copy(
                            identity = sourceCapture.observation.identity.copy(drawId = sourceDrawCode)
                        )
                    )
                    val observation = capture.observation
                    if (HttpAgeHeaderValidator.inspect(capture.responseHeaders) is HttpAgeHeaderStatus.Invalid) {
                        outcomes[adapter.source] =
                            "INVALID: malformed Age response metadata; cache freshness is uncertain"
                        return@forEach
                    }
                    if (observation.source != adapter.source ||
                        !observation.identity.identifiesSameScheduledDraw(identity) ||
                        capture.payload.productId != identity.productId ||
                        capture.rawEvidence.isEmpty() ||
                        capture.rawEvidence.size > MAX_RAW_EVIDENCE_BYTES ||
                        capture.httpStatusCode != 200 ||
                        capture.requestedUrl.isBlank() ||
                        capture.sourceUrl.isBlank() ||
                        !observation.sha256.equals(sha256(capture.rawEvidence), ignoreCase = true) ||
                        LotteryResultPayloadValidator.validate(capture.payload) != PayloadValidation.Valid ||
                        canonicalResult(capture.payload) != observation.normalizedResult
                    ) {
                        outcomes[adapter.source] = "INVALID: source, draw identity, payload or raw digest mismatch"
                    } else {
                        val evidenceId = runCatching {
                            evidenceStore.append(
                                StoredSourceEvidence(
                                    observation = observation,
                                    sourceUrl = capture.sourceUrl,
                                    rawEvidence = capture.rawEvidence,
                                    requestedUrl = capture.requestedUrl,
                                    httpStatusCode = capture.httpStatusCode,
                                    responseHeaders = capture.responseHeaders
                                )
                            )
                        }.getOrElse { error ->
                            outcomes[adapter.source] = "EVIDENCE_REJECTED: ${error.message ?: "storage error"}"
                            return@forEach
                        }
                        observations += observation
                        capturesBySource[adapter.source] = capture
                        evidenceIds[adapter.source] = evidenceId
                        outcomes[adapter.source] = "CAPTURED"
                    }
                }
            }
        }

        val verification = TwoOfThreeVerifier().verify(identity, observations)
        val evaluatedAt = clock()
        val auditId = persistAudit(
            identity = identity,
            evaluatedAt = evaluatedAt,
            verification = verification,
            sourceOutcomes = outcomes,
            evidenceRecordIds = evidenceIds,
            observations = observations,
            detail = verification.reason
        ) ?: return report(
            identity, ManualRefreshStatus.STORAGE_REJECTED, verification, outcomes, evidenceIds,
            "Reconciliation audit could not be persisted; canonical history write was blocked."
        )

        if (verification.status != VerificationStatus.TRUE) {
            val status = if (verification.status == VerificationStatus.CONFLICT) {
                ManualRefreshStatus.CONFLICT
            } else ManualRefreshStatus.PENDING
            return report(
                identity, status, verification, outcomes, evidenceIds,
                verification.reason + " No canonical history row was written.",
                auditId
            )
        }

        if (!independentObservationMetadataQuorum(observations)) {
            return report(
                identity, ManualRefreshStatus.PENDING, verification, outcomes, evidenceIds,
                "Result quorum was evaluated, but independent date/session metadata quorum was not reached. No canonical history row was written.",
                auditId
            )
        }

        val agreedCaptures = verification.agreeingSources.mapNotNull { capturesBySource[it] }
        if (agreedCaptures.size != verification.agreeingSources.size ||
            verification.agreeingSources.any { it !in evidenceIds }
        ) {
            return report(
                identity, ManualRefreshStatus.STORAGE_REJECTED, verification, outcomes, evidenceIds,
                "At least one agreeing source is missing immutable raw evidence; canonical write blocked.",
                auditId
            )
        }
        val canonicalResult = agreedCaptures.first().observation.normalizedResult
        if (agreedCaptures.any { it.observation.normalizedResult != canonicalResult }) {
            return report(
                identity, ManualRefreshStatus.CONFLICT, verification, outcomes, evidenceIds,
                "Agreeing source payloads do not normalize identically; canonical write blocked.",
                auditId
            )
        }
        val payload = agreedCaptures.first().payload
        val request = StoredTrainingAdmissionRequest(
            expectedIdentity = identity,
            expectedNormalizedResult = canonicalResult,
            payload = payload,
            verification = verification,
            observations = observations,
            evidenceRecordIds = verification.agreeingSources.associateWith { evidenceIds.getValue(it) },
            evaluatedAt = evaluatedAt
        )
        return when (val admitted = createVerifiedPoolRecord.execute(request)) {
            is PoolRecordCreationResult.Rejected ->
                report(
                    identity, ManualRefreshStatus.ADMISSION_REJECTED, verification, outcomes, evidenceIds,
                    admitted.admission.reason + " Canonical history was not changed.",
                    auditId
                )
            is PoolRecordCreationResult.Accepted -> {
                when (historyRepository.save(admitted.record)) {
                    CanonicalDrawWriteResult.INSERTED -> {
                        // Sync scheduling is best-effort and cannot roll back or alter the canonical write.
                        runCatching { onCanonicalRecordInserted() }
                        report(identity, ManualRefreshStatus.SAVED, verification, outcomes, evidenceIds,
                            "Exact-draw 2-of-4 quorum, raw evidence, schema and chronology passed; canonical history updated.",
                            auditId)
                    }
                    CanonicalDrawWriteResult.ALREADY_IDENTICAL ->
                        report(identity, ManualRefreshStatus.ALREADY_CURRENT, verification, outcomes, evidenceIds,
                            "The exact verified draw already exists unchanged in canonical history.",
                            auditId)
                    CanonicalDrawWriteResult.ALREADY_CURRENT_EVIDENCE_REFRESHED ->
                        report(identity, ManualRefreshStatus.ALREADY_CURRENT, verification, outcomes, evidenceIds,
                            "The verified result matches canonical history. Original evidence links were preserved; new captures remain in immutable evidence and this refresh audit.",
                            auditId)
                    CanonicalDrawWriteResult.CONFLICT_REJECTED ->
                        report(identity, ManualRefreshStatus.STORAGE_REJECTED, verification, outcomes, evidenceIds,
                            "An existing canonical draw identity differs; immutable history was not overwritten.",
                            auditId)
                }
            }
        }
    }

    private fun report(
        identity: DrawIdentity,
        status: ManualRefreshStatus,
        verification: VerificationDecision?,
        outcomes: Map<PrimarySource, String>,
        evidenceIds: Map<PrimarySource, String>,
        detail: String,
        auditRecordId: String? = null
    ) = ManualRefreshReport(
        identity, status, verification, outcomes.toMap(), evidenceIds.toMap(), detail, auditRecordId
    )

    private fun persistAudit(
        identity: DrawIdentity,
        evaluatedAt: Instant,
        verification: VerificationDecision?,
        sourceOutcomes: Map<PrimarySource, String>,
        evidenceRecordIds: Map<PrimarySource, String>,
        observations: List<SourceObservation>,
        detail: String
    ): String? = runCatching {
        reconciliationAuditStore.append(
            SourceReconciliationAudit(
                attemptId = UUID.randomUUID().toString(),
                identity = identity,
                evaluatedAt = evaluatedAt,
                verification = verification,
                sourceOutcomes = sourceOutcomes.toMap(),
                evidenceRecordIdsBySource = evidenceRecordIds.toMap(),
                observationsBySource = observations.associateBy { it.source },
                detail = detail
            )
        )
    }.getOrNull()

    private fun canonicalResult(payload: LotteryResultPayload): String = when (payload) {
        is LotteryResultPayload.NumberDraw -> payload.mainNumbers.joinToString(",") +
            (payload.specialNumber?.let { "|S:$it" } ?: "")
        is LotteryResultPayload.ThreeDigitDraw -> payload.prizeGroups.toSortedMap()
            .entries.joinToString("|") { (prize, values) -> "${prize}:${values.joinToString(",")}" }
    }

    private fun sha256(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val MAX_RAW_EVIDENCE_BYTES = 5 * 1024 * 1024
    }
}
