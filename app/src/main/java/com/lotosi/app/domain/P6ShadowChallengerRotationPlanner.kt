package com.lotosi.app.domain

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.time.Instant

data class P6ShadowRotationPolicyRequest(
    val policyId: String,
    val declaredAt: Instant,
    val minimumDrawCount: Int,
    val minimumMeanDeltaPerTicket: Double,
    val minimumLower95PerTicket: Double,
    val maximumHolmAdjustedPValue: Double,
    val minimumBootstrapIterations: Int
)

data class P6ShadowRotationPolicy(
    val policyId: String,
    val declaredAt: Instant,
    val minimumDrawCount: Int,
    val minimumMeanDeltaPerTicket: Double,
    val minimumLower95PerTicket: Double,
    val maximumHolmAdjustedPValue: Double,
    val minimumBootstrapIterations: Int,
    val policySha256: String
)

/** Canonical, content-addressed policy. All thresholds must be supplied before OOS begins. */
object P6ShadowRotationPolicyCodec {
    private val POLICY_ID = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    private val SHA256 = Regex("[a-f0-9]{64}")

    fun create(request: P6ShadowRotationPolicyRequest): P6ShadowRotationPolicy {
        validateRequest(request)?.let { error(it) }
        val draft = P6ShadowRotationPolicy(
            request.policyId,
            request.declaredAt,
            request.minimumDrawCount,
            request.minimumMeanDeltaPerTicket,
            request.minimumLower95PerTicket,
            request.maximumHolmAdjustedPValue,
            request.minimumBootstrapIterations,
            ""
        )
        return draft.copy(policySha256 = sha256(canonicalBytes(draft)))
    }

    fun validate(policy: P6ShadowRotationPolicy): String? {
        if (!policy.policySha256.matches(SHA256)) return "P6 rotation policy digest is malformed."
        val request = P6ShadowRotationPolicyRequest(
            policy.policyId,
            policy.declaredAt,
            policy.minimumDrawCount,
            policy.minimumMeanDeltaPerTicket,
            policy.minimumLower95PerTicket,
            policy.maximumHolmAdjustedPValue,
            policy.minimumBootstrapIterations
        )
        validateRequest(request)?.let { return it }
        if (policy.policySha256 != sha256(canonicalBytes(policy.copy(policySha256 = "")))) {
            return "P6 rotation policy digest does not match its immutable thresholds."
        }
        return null
    }

    private fun validateRequest(request: P6ShadowRotationPolicyRequest): String? {
        if (!request.policyId.matches(POLICY_ID)) return "P6 rotation policy ID is malformed."
        if (request.declaredAt.nano % 1_000_000 != 0) {
            return "P6 rotation policy declaration time must use millisecond precision."
        }
        if (request.minimumDrawCount !in P6OosStatisticalDiagnosticsCalculator.MIN_INFERENTIAL_DRAWS..10_000) {
            return "P6 rotation minimum draw count must be between 10 and 10,000."
        }
        if (!request.minimumMeanDeltaPerTicket.isFinite() || request.minimumMeanDeltaPerTicket <= 0.0) {
            return "P6 minimum mean improvement must be finite and positive."
        }
        if (!request.minimumLower95PerTicket.isFinite() || request.minimumLower95PerTicket <= 0.0) {
            return "P6 lower 95% bound threshold must be finite and positive."
        }
        if (!request.maximumHolmAdjustedPValue.isFinite() ||
            request.maximumHolmAdjustedPValue <= 0.0 ||
            request.maximumHolmAdjustedPValue > 1.0
        ) return "P6 Holm-adjusted p-value threshold must be in (0, 1]."
        if (request.minimumBootstrapIterations !in 10_000..100_000) {
            return "P6 rotation requires 10,000 to 100,000 moving-block bootstrap iterations."
        }
        return null
    }

    private fun canonicalBytes(policy: P6ShadowRotationPolicy): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { out ->
                out.writeUTF(policy.policyId)
                out.writeLong(policy.declaredAt.epochSecond)
                out.writeInt(policy.declaredAt.nano)
                out.writeInt(policy.minimumDrawCount)
                out.writeLong(java.lang.Double.doubleToLongBits(policy.minimumMeanDeltaPerTicket))
                out.writeLong(java.lang.Double.doubleToLongBits(policy.minimumLower95PerTicket))
                out.writeLong(java.lang.Double.doubleToLongBits(policy.maximumHolmAdjustedPValue))
                out.writeInt(policy.minimumBootstrapIterations)
            }
        }.toByteArray()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}

enum class P6ShadowRotationDisposition {
    QUALIFIED_SHADOW_CHALLENGER_AVAILABLE,
    BASELINE_ONLY_NO_QUALIFIED_CHALLENGER
}

data class P6ShadowRotationCandidateDecision(
    val challengerTrackId: String,
    val qualified: Boolean,
    val rejectionReasons: List<String>,
    val drawCount: Int,
    val meanDeltaPerTicket: Double,
    val movingBlockBootstrapLower95: Double?,
    val studentTLower95: Double?,
    val holmAdjustedPValue: Double?
)

data class P6ShadowRotationPlan(
    val planId: String,
    val sourceReportId: String,
    val policyId: String,
    val policySha256: String,
    val productId: String,
    val modelTrainingStreamId: String,
    val modelTrainingInputScope: LOTOSIModelTrainingInputScope,
    val comparisonDrawSlot: String,
    val modelTrainingDrawSlots: List<String>,
    val championTrackId: String,
    val recommendedNextChallengerTrackId: String?,
    val disposition: P6ShadowRotationDisposition,
    val candidateDecisions: List<P6ShadowRotationCandidateDecision>,
    val rotationExecutionEnabled: Boolean = false,
    val trainingEnabled: Boolean = false,
    val promotionEnabled: Boolean = false
)

sealed interface P6ShadowRotationPlanResult {
    data class READY(val plan: P6ShadowRotationPlan) : P6ShadowRotationPlanResult
    data class REJECTED(val reason: String) : P6ShadowRotationPlanResult
}

/**
 * Read-only, evidence-controlled Challenger rotation planner.
 * It recommends only a subsequent SHADOW comparison; it does not execute
 * rotation, train, mutate the model registry, change weights or promote.
 */
class PlanP6ShadowChallengerRotationUseCase {
    fun execute(
        report: P6PairedChampionChallengerReport,
        policy: P6ShadowRotationPolicy
    ): P6ShadowRotationPlanResult {
        P6PairedChampionChallengerReportCodec.validate(report)?.let {
            return rejected("P6 paired OOS report failed integrity validation: $it")
        }
        if (report.formatVersion != 2) {
            return rejected("P6 rotation planning requires report format v2 and exact receipt lineage.")
        }
        P6ShadowRotationPolicyCodec.validate(policy)?.let {
            return rejected("P6 rotation policy is invalid: $it")
        }
        if (!policy.declaredAt.isBefore(report.trainingFreezeAt)) {
            return rejected("Rotation policy must be declared before the OOS training freeze.")
        }

        val stream = LOTOSIModelRegistry.streams.singleOrNull { it.productId == report.productId }
            ?: return rejected("Product does not map to exactly one registered model stream.")
        if (report.drawSlot !in stream.drawSlots) {
            return rejected("Comparison slot is not part of the registered product model stream.")
        }
        if (stream.candidateSelectionEnabled || stream.trainingEnabled || stream.promotionEnabled) {
            return rejected("The rotation planner is read-only and requires all mutable registry gates to remain disabled.")
        }

        val decisions = report.results.map { result ->
            val reasons = mutableListOf<String>()
            val diagnostics = result.diagnostics
            val studentT = result.studentTAudit
            val bootstrapLower = diagnostics.movingBlockBootstrapLower95
            val studentLower = studentT?.lowerBound
            val adjustedP = result.holmAdjustedPValue

            if (result.drawCount < policy.minimumDrawCount) {
                reasons += "OOS draw count is below the predeclared minimum."
            }
            if (diagnostics.status != P6OosStatisticalStatus.COMPUTED_DESCRIPTIVE_ONLY ||
                diagnostics.sampleCount != result.drawCount
            ) reasons += "OOS diagnostic sample is insufficient or inconsistent."
            if (diagnostics.bootstrapIterations < policy.minimumBootstrapIterations) {
                reasons += "Moving-block bootstrap iterations are below the predeclared minimum."
            }
            if (result.meanHitsDeltaPerTicket < policy.minimumMeanDeltaPerTicket) {
                reasons += "Mean paired improvement is below the predeclared minimum."
            }
            if (bootstrapLower == null || !bootstrapLower.isFinite() ||
                bootstrapLower < policy.minimumLower95PerTicket
            ) reasons += "Moving-block bootstrap lower 95% bound does not clear the predeclared threshold."
            if (studentT == null || studentT.sampleCount != result.drawCount ||
                studentT.confidenceLevel != 0.95 || studentLower == null ||
                !studentLower.isFinite() || studentLower < policy.minimumLower95PerTicket
            ) reasons += "Student-t lower 95% bound does not clear the predeclared threshold."
            if (diagnostics.dieboldMarianoTwoSidedPValue == null) {
                reasons += "Newey-West/HAC test has no valid p-value."
            }
            if (adjustedP == null || !adjustedP.isFinite() ||
                adjustedP > policy.maximumHolmAdjustedPValue
            ) reasons += "Holm-adjusted family-wise p-value exceeds the threshold or is unavailable."

            P6ShadowRotationCandidateDecision(
                challengerTrackId = result.challengerTrackId,
                qualified = reasons.isEmpty(),
                rejectionReasons = reasons,
                drawCount = result.drawCount,
                meanDeltaPerTicket = result.meanHitsDeltaPerTicket,
                movingBlockBootstrapLower95 = bootstrapLower,
                studentTLower95 = studentLower,
                holmAdjustedPValue = adjustedP
            )
        }

        val recommended = decisions.filter { it.qualified }.sortedWith(
            compareByDescending<P6ShadowRotationCandidateDecision> { it.meanDeltaPerTicket }
                .thenByDescending { it.movingBlockBootstrapLower95 ?: Double.NEGATIVE_INFINITY }
                .thenBy { it.challengerTrackId }
        ).firstOrNull()?.challengerTrackId

        val disposition = if (recommended == null) {
            P6ShadowRotationDisposition.BASELINE_ONLY_NO_QUALIFIED_CHALLENGER
        } else {
            P6ShadowRotationDisposition.QUALIFIED_SHADOW_CHALLENGER_AVAILABLE
        }
        val planId = sha256(
            listOf(report.reportId, policy.policySha256, recommended.orEmpty(), disposition.name)
                .joinToString("\n").toByteArray(Charsets.UTF_8)
        )
        return P6ShadowRotationPlanResult.READY(
            P6ShadowRotationPlan(
                planId = planId,
                sourceReportId = report.reportId,
                policyId = policy.policyId,
                policySha256 = policy.policySha256,
                productId = report.productId,
                modelTrainingStreamId = stream.modelId,
                modelTrainingInputScope = stream.trainingInputScope,
                comparisonDrawSlot = report.drawSlot,
                modelTrainingDrawSlots = stream.drawSlots.toList(),
                championTrackId = report.championTrackId,
                recommendedNextChallengerTrackId = recommended,
                disposition = disposition,
                candidateDecisions = decisions,
                rotationExecutionEnabled = false,
                trainingEnabled = false,
                promotionEnabled = false
            )
        )
    }

    private fun rejected(reason: String) = P6ShadowRotationPlanResult.REJECTED(reason)

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
