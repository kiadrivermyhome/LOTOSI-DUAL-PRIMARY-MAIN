package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.SourceObservation
import com.lotosi.app.domain.VerificationDecision
import java.time.Instant

/**
 * Durable record of one three-provider reconciliation attempt.
 *
 * Evidence references include every successfully captured active source,
 * including a source that dissents from a 2-of-3 quorum. Canonical history
 * remains limited to the accepted agreeing pair (or trio).
 */
data class SourceReconciliationAudit(
    val attemptId: String,
    val identity: DrawIdentity,
    val evaluatedAt: Instant,
    val verification: VerificationDecision?,
    val sourceOutcomes: Map<PrimarySource, String>,
    val evidenceRecordIdsBySource: Map<PrimarySource, String>,
    val observationsBySource: Map<PrimarySource, SourceObservation>,
    val detail: String
) {
    init {
        require(attemptId.matches(UUID_PATTERN)) { "Reconciliation attempt ID must be a UUID." }
        require(detail.isNotBlank() && detail.length <= MAX_DETAIL_LENGTH)
        require(sourceOutcomes.keys.all { it in PrimarySource.ACTIVE_PRIMARY_SOURCES }) {
            "Reconciliation audit contains an inactive or unknown source."
        }
        require(sourceOutcomes.values.all { it.isNotBlank() && it.length <= MAX_DETAIL_LENGTH }) {
            "Reconciliation source outcome is blank or too long."
        }
        require(evidenceRecordIdsBySource.keys.all { it in sourceOutcomes.keys }) {
            "Evidence reference has no corresponding source outcome."
        }
        require(observationsBySource.keys == evidenceRecordIdsBySource.keys) {
            "Captured evidence references and source observations must match exactly."
        }
        require(evidenceRecordIdsBySource.values.all { it.matches(SHA256_PATTERN) }) {
            "Reconciliation audit contains an invalid immutable evidence ID."
        }
        observationsBySource.forEach { (source, observation) ->
            require(observation.source == source && observation.identity == identity) {
                "Reconciliation observation does not match its source or draw identity."
            }
        }
        sourceOutcomes.forEach { (source, outcome) ->
            require((outcome == "CAPTURED") == (source in evidenceRecordIdsBySource)) {
                "CAPTURED outcome must have exactly one immutable evidence reference."
            }
        }
        verification?.let { decision ->
            val decisionSources = decision.agreeingSources + decision.dissentingSources + decision.unusableSources
            require(decisionSources.all { it in sourceOutcomes.keys }) {
                "Verification decision refers to a source absent from the audit attempt."
            }
        }
    }

    companion object {
        private const val MAX_DETAIL_LENGTH = 16_384
        private val UUID_PATTERN = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
        private val SHA256_PATTERN = Regex("[a-f0-9]{64}")
    }
}

/** Append-only audit access; it never mutates canonical draw history. */
interface SourceReconciliationAuditStore {
    fun append(audit: SourceReconciliationAudit): String
    fun readForIdentity(identity: DrawIdentity): List<SourceReconciliationAudit>
}
