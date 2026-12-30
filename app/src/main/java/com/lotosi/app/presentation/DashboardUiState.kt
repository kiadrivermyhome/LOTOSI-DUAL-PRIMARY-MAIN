package com.lotosi.app.presentation

import com.lotosi.app.data.PrimarySource
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LatestDrawDiscoveryStatus
import com.lotosi.app.domain.VerificationDecision

data class ArchiveRecordUiState(
    val productId: String,
    val drawId: String,
    val drawSlot: String,
    val drawAt: String,
    val savedAt: String,
    val result: String,
    val evidenceCount: Int
)

data class ArchiveOverviewUiState(
    val isLoading: Boolean = true,
    val totalRecords: Int = 0,
    val productCounts: List<String> = emptyList(),
    val drawDateRange: String = "Chưa có bản ghi",
    val latestSavedAt: String = "Chưa có dữ liệu lưu",
    val evidenceRecordCount: Int = 0,
    val evidenceRawBlobCount: Int = 0,
    val evidenceStorageSize: String = "0 B",
    val databaseSize: String = "0 B",
    val totalStorageSize: String = "0 B",
    val auditAttemptCount: Int = 0,
    val latestAuditAt: String = "Chưa có đối chiếu",
    val recentRecords: List<ArchiveRecordUiState> = emptyList(),
    val error: String? = null
)


data class RawWebsiteCaptureSourceRowUiState(
    val sourceLabel: String,
    val productName: String,
    val captureCount: Int,
    val parsedCandidateCount: Int,
    val distinctNaturalDrawIdCount: Int,
    val unambiguousNaturalDrawIdCount: Int,
    val contiguousLatestDrawCount: Int,
    val latestNaturalDrawId: String?,
    val ambiguousDrawIdCount: Int,
    val conflictingPayloadDrawIdCount: Int,
    val parseFailureCount: Int,
    val accessThrottleCaptureCount: Int
)

data class RawWebsiteCaptureProductUiState(
    val productName: String,
    val candidateObservationCount: Int,
    val distinctNaturalDrawIdCount: Int,
    val unambiguousNaturalDrawIdCount: Int,
    val latestNaturalDrawId: String?,
    val contiguousLatestDrawCount: Int,
    val ambiguousDrawIdCount: Int,
    val conflictingPayloadDrawIdCount: Int,
    val minimumAcceptedDrawCount: Int,
    val maximumCaptureDrawCount: Int,
    val targetReached: Boolean
)

data class RawWebsiteCaptureInventoryUiState(
    val isLoading: Boolean = false,
    val hasRun: Boolean = false,
    val totalStoredCaptureFiles: Int = 0,
    val readableCaptureCount: Int = 0,
    val unreadableCaptureCount: Int = 0,
    val discoveryCaptureCount: Int = 0,
    val datedResultCaptureCount: Int = 0,
    val legacyOrMissingProvenanceCount: Int = 0,
    val rawBodyBlobCount: Int = 0,
    val rawStorageBytes: Long = 0L,
    val products: List<RawWebsiteCaptureProductUiState> = emptyList(),
    val rows: List<RawWebsiteCaptureSourceRowUiState> = emptyList(),
    val error: String? = null
)

data class CanonicalHistoryRejectedRowUiState(
    val drawId: String,
    val drawSlot: String,
    val reason: String
)

data class CanonicalHistoryCoverageSlotUiState(
    val productId: String,
    val displayName: String,
    val drawSlot: String,
    val canonicalRecordCount: Int,
    val rejectedCanonicalRows: List<CanonicalHistoryRejectedRowUiState> = emptyList(),
    val firstDrawId: String?,
    val lastDrawId: String?,
    val missingDrawIdCount: Long,
    val missingDrawIdPreview: List<String>,
    val duplicateDrawIds: List<String>,
    val invalidDrawIds: List<String>,
    val outOfOrderTransitions: List<String>,
    val sequenceComplete: Boolean,
    val sequenceReason: String,
    val automaticTrainingEligible: Boolean = false,
    val automaticTrainingHistoryFingerprint: String? = null,
    val automaticTrainingReadinessReason: String? = null,
    val automaticTrainingObservedDrawCount: Int = 0,
    val automaticTrainingRequiredDrawCount: Int = 0,
    val automaticTrainingSequenceComplete: Boolean = false
)

data class CanonicalHistoryCoverageUiState(
    val isLoading: Boolean = false,
    val hasRun: Boolean = false,
    val auditedAt: String? = null,
    val totalCanonicalRecordCount: Int = 0,
    val totalRejectedCanonicalRowCount: Int = 0,
    val totalMissingDrawIdCount: Long = 0L,
    val totalDuplicateDrawIdCount: Int = 0,
    val totalInvalidDrawIdCount: Int = 0,
    val totalOutOfOrderTransitionCount: Int = 0,
    val slots: List<CanonicalHistoryCoverageSlotUiState> = emptyList(),
    val error: String? = null
)

data class PairwiseOverlapProductUiState(
    val productId: String,
    val displayName: String,
    val aCount: Int,
    val bCount: Int,
    val cCount: Int,
    /** Null for Lotto 5/35 because its maximum main-number match is five. */
    val specialSixCount: Int?,
    val classifiedPairCount: Int
)

data class PairwiseOverlapPairUiState(
    val firstDrawId: String,
    val firstDrawSlot: String,
    val firstDrawAtEpochMs: Long,
    val secondDrawId: String,
    val secondDrawSlot: String,
    val secondDrawAtEpochMs: Long,
    val matchingNumbers: List<String>,
    val matchingNumberCount: Int,
    val category: String
)

data class PairwiseOverlapUiState(
    val isLoading: Boolean = false,
    val hasRun: Boolean = false,
    val products: List<PairwiseOverlapProductUiState> = emptyList(),
    val pairsByProduct: Map<String, List<PairwiseOverlapPairUiState>> = emptyMap(),
    val error: String? = null
)

data class FeatureCatalogInventoryUiState(
    val catalogId: String,
    val productId: String,
    val drawSlot: String,
    val catalogVersion: String,
    val definitionCount: Int,
    val approvedDefinitionCount: Int,
    val missingCalculatorFormulaCount: Int,
    val isFullyApproved: Boolean,
    val isBuildReady: Boolean
)

data class FeatureArtifactInventoryUiState(
    val artifactId: String,
    val productId: String?,
    val drawSlot: String?,
    val schemaVersion: String?,
    val isValid: Boolean,
    val detail: String?
)

data class FeatureStoreInventoryUiState(
    val isLoading: Boolean = false,
    val hasRun: Boolean = false,
    val catalogFileCount: Int = 0,
    val readableCatalogCount: Int = 0,
    val unresolvedCatalogCount: Int = 0,
    val fullyApprovedCatalogCount: Int = 0,
    val buildReadyCatalogCount: Int = 0,
    val artifactFileCount: Int = 0,
    val validArtifactCount: Int = 0,
    val invalidArtifactCount: Int = 0,
    val registeredCalculatorCount: Int = 0,
    val duplicateCalculatorIdentityCount: Int = 0,
    val catalogs: List<FeatureCatalogInventoryUiState> = emptyList(),
    val artifacts: List<FeatureArtifactInventoryUiState> = emptyList(),
    val preparationSummary: String? = null,
    val preparationDetails: List<String> = emptyList(),
    val error: String? = null
)

data class FeedbackAttributionEntryUiState(
    val number: String,
    val outcome: String,
    val predictedTicketCount: Int,
    val modelRank: Int,
    val modelScore: Double,
    val heatScore: Double?,
    val heatBand: String?,
    val historicalFrequency: Double,
    val recent20Frequency: Double,
    val gapDraws: Int
)

data class FeedbackAttributionChannelUiState(
    val channelId: String,
    val hitCount: Int,
    val falsePositiveCount: Int,
    val missedActualCount: Int,
    val entries: List<FeedbackAttributionEntryUiState> = emptyList()
)

data class FeedbackAttributionSampleUiState(
    val forecastRunId: String,
    val productId: String,
    val drawSlot: String,
    val targetDrawDate: String,
    val predictorId: String,
    val predictorVersion: String,
    val status: String,
    val channels: List<FeedbackAttributionChannelUiState> = emptyList()
)

data class G3FeedbackMissedCodeUiState(
    val code: String,
    val preDrawRank: Int,
    val preDrawScore: Double
)

data class G3FeedbackCodeUiState(
    val code: String,
    val outcome: String,
    val preDrawRank: Int,
    val preDrawScore: Double,
    val totalOccurrenceCount: Int,
    val overallRate: Double?,
    val recent30Rate: Double?,
    val recent100Rate: Double?,
    val recent300Rate: Double?,
    val decayedRate: Double?,
    val overallContribution: Double?,
    val recent30Contribution: Double?,
    val recent100Contribution: Double?,
    val recent300Contribution: Double?,
    val decayedContribution: Double?,
    val reconstructedScore: Double
)

data class G3FeedbackMethodUiState(
    val methodId: String,
    val topTen: List<String>,
    val matchedCodes: List<String>,
    val falsePositiveCodes: List<String>,
    val missedActuals: List<G3FeedbackMissedCodeUiState>,
    val codeExplanations: List<G3FeedbackCodeUiState>
)

data class G3FeedbackAblationUiState(
    val variantId: String,
    val baselineHitCount: Int,
    val ablatedHitCount: Int,
    val hitDelta: Int,
    val ablatedTopTen: List<String>
)

data class G3FeedbackSampleUiState(
    val forecastRunId: String,
    val productId: String,
    val drawSlot: String,
    val targetDrawDate: String,
    val scope: String,
    val status: String,
    val certificationStatus: String?,
    val methods: List<G3FeedbackMethodUiState> = emptyList(),
    val ablations: List<G3FeedbackAblationUiState> = emptyList()
)

data class FeedbackReplayDatasetUiState(
    val isLoading: Boolean = false,
    val hasRun: Boolean = false,
    val strictPriorCutoffAt: String? = null,
    val forecastReceiptFileCount: Int = 0,
    val validForecastReceiptCount: Int = 0,
    val invalidForecastReceiptCount: Int = 0,
    val evaluationReceiptFileCount: Int = 0,
    val validEvaluationReceiptCount: Int = 0,
    val invalidEvaluationReceiptCount: Int = 0,
    val eligibleSampleCount: Int = 0,
    val forecastWithoutValidEvaluationCount: Int = 0,
    val orphanEvaluationCount: Int = 0,
    val typedG3EvaluationCount: Int = 0,
    val afterCutoffCount: Int = 0,
    val missingCanonicalActualCount: Int = 0,
    val lineageMismatchCount: Int = 0,
    val duplicateForecastRunIdCount: Int = 0,
    val duplicateEvaluationConflictCount: Int = 0,
    val attributedNumericSampleCount: Int = 0,
    val unsupportedNumericAttributionCount: Int = 0,
    val rejectedNumericAttributionCount: Int = 0,
    val recentAttributionSamples: List<FeedbackAttributionSampleUiState> = emptyList(),
    val recentG3AttributionSamples: List<G3FeedbackSampleUiState> = emptyList(),
    val g3ForecastReceiptFileCount: Int = 0,
    val validG3ForecastReceiptCount: Int = 0,
    val invalidG3ForecastReceiptCount: Int = 0,
    val eligibleG3SampleCount: Int = 0,
    val g3ForecastWithoutValidEvaluationCount: Int = 0,
    val orphanG3EvaluationCount: Int = 0,
    val afterCutoffG3Count: Int = 0,
    val missingG3CanonicalActualCount: Int = 0,
    val unverifiedG3ActualCount: Int = 0,
    val g3LineageMismatchCount: Int = 0,
    val duplicateG3ForecastRunIdCount: Int = 0,
    val duplicateG3EvaluationConflictCount: Int = 0,
    val evaluationReconciliationStatus: String? = null,
    val evaluationReconciliationHealthy: Boolean = false,
    val error: String? = null
)

data class NeuralAuditEntryUiState(
    val runId: String?,
    val checkpointId: String?,
    val status: String,
    val detail: String
)

data class NeuralAuditUiState(
    val isLoading: Boolean = false,
    val hasRun: Boolean = false,
    val generatedAt: String? = null,
    val receiptRecordsRead: Int = 0,
    val checkpointRecordsRead: Int = 0,
    val verifiedCheckpointCount: Int = 0,
    val problemCount: Int = 0,
    val entries: List<NeuralAuditEntryUiState> = emptyList(),
    val error: String? = null
)

data class UpdateAllGamesUiState(
    val isRunning: Boolean = false,
    val totalSlots: Int = 6,
    val completedSlots: Int = 0,
    val currentSlotLabel: String? = null,
    val startedAt: String? = null,
    val completedAt: String? = null,
    val summary: String = "Chưa chạy cập nhật."
)

data class G3OosEvaluationVersionUiState(
    val evaluationVersion: String?,
    val coveredTargetCount: Int,
    val missingTargetCount: Int,
    val ambiguousTargetCount: Int,
    val mismatchedTargetCount: Int,
    val isComplete: Boolean
)

data class G3OosBankUiState(
    val bankId: String,
    val isValid: Boolean,
    val validationError: String?,
    val productId: String?,
    val drawSlot: String?,
    val scope: String?,
    val expectedTargetCount: Int,
    val uniqueForecastTargetCount: Int,
    val missingForecastTargets: List<String>,
    val ambiguousForecastTargets: List<String>,
    val orphanG3EvaluationCount: Int,
    val invalidJournalEntryCount: Int,
    val evaluationVersions: List<G3OosEvaluationVersionUiState>,
    val isReadyForOos: Boolean,
    val targetSessionLabels: List<String> = emptyList()
)

data class G3OosInventoryUiState(
    val isLoading: Boolean = true,
    val hasRun: Boolean = false,
    val candidateBankFileCount: Int = 0,
    val validCandidateBankCount: Int = 0,
    val invalidCandidateBankCount: Int = 0,
    val validForecastReceiptCount: Int = 0,
    val invalidForecastReceiptCount: Int = 0,
    val validEvaluationReceiptCount: Int = 0,
    val invalidEvaluationReceiptCount: Int = 0,
    val banks: List<G3OosBankUiState> = emptyList(),
    val error: String? = null
)


data class G3OosCandidateResultUiState(
    val methodId: String,
    val averageHitsPerTopTen: Double,
    val averageBaselineExpectedHits: Double,
    val meanBaselineDelta: Double,
    val sampleCount: Int,
    val statisticalStatus: String,
    val holmAdjustedPValue: Double?
)

data class G3OosRunUiState(
    val isRunning: Boolean = false,
    val bankId: String? = null,
    val evaluationVersion: String? = null,
    val reportId: String? = null,
    val persistenceStatus: String? = null,
    val targetDrawCount: Int = 0,
    val certificationStatus: String? = null,
    val candidateResults: List<G3OosCandidateResultUiState> = emptyList(),
    val error: String? = null
)

data class G3OosReportCandidateUiState(
    val methodId: String,
    val sampleCount: Int,
    val averageHitsPerTopTen: Double,
    val averageBaselineExpectedHits: Double,
    val meanBaselineDelta: Double,
    val statisticalStatus: String,
    val holmAdjustedPValue: Double?
)

data class G3OosReportUiState(
    val reportId: String,
    val formatVersion: Int,
    val bankId: String,
    val productId: String,
    val drawSlot: String,
    val scope: String,
    val oosRange: String,
    val evaluationVersion: String,
    val targetDrawCount: Int,
    val candidateCount: Int,
    val familyWiseTestCount: Int,
    val certificationStatus: String,
    val results: List<G3OosReportCandidateUiState>
)

data class G3OosInvalidReportUiState(
    val storageKey: String,
    val reason: String
)

data class G3OosReportInventoryUiState(
    val isLoading: Boolean = true,
    val hasRun: Boolean = false,
    val totalFileCount: Int = 0,
    val validReportCount: Int = 0,
    val invalidReportCount: Int = 0,
    val reports: List<G3OosReportUiState> = emptyList(),
    val invalidEntries: List<G3OosInvalidReportUiState> = emptyList(),
    val error: String? = null
)


data class P6PairedTrackUiState(
    val modelTrackId: String,
    val productId: String,
    val drawSlot: String,
    val predictorId: String,
    val predictorVersion: String,
    val modelVersion: String,
    val scorePolicyVersion: String,
    val ticketBudget: Int,
    val evaluationVersion: String?,
    val forecastCount: Int,
    val matchedEvaluationCount: Int,
    val missingEvaluationCount: Int,
    val invalidEvaluationCount: Int,
    val duplicateTargetCount: Int,
    val firstTargetAt: String?,
    val lastTargetAt: String?,
    val latestInputCutoffAt: String?,
    val hasCompleteEvaluationCoverage: Boolean
) {
    val selectionId: String
        get() = modelTrackId + "@" + (evaluationVersion ?: "PENDING")
}

data class P6PairedTrackInventoryUiState(
    val isLoading: Boolean = true,
    val hasRun: Boolean = false,
    val forecastFileCount: Int = 0,
    val validNumericForecastCount: Int = 0,
    val invalidForecastCount: Int = 0,
    val evaluationJournalEntryCount: Int = 0,
    val validEvaluationReceiptCount: Int = 0,
    val invalidEvaluationCount: Int = 0,
    val tracks: List<P6PairedTrackUiState> = emptyList(),
    val error: String? = null,
    val isComparisonRunning: Boolean = false,
    val comparisonMessage: String? = null
)

data class P6PairedChallengerUiState(
    val challengerTrackId: String,
    val challengerPredictorVersion: String,
    val challengerModelVersion: String,
    val drawCount: Int,
    val ticketBudgetPerDraw: Int,
    val championAverageHitsPerTicket: Double,
    val challengerAverageHitsPerTicket: Double,
    val meanHitsDeltaPerTicket: Double,
    val statisticalStatus: String,
    val studentTLower95: Double?,
    val studentTUpper95: Double?,
    val holmAdjustedPValue: Double?
)

data class P6PairedReportUiState(
    val reportId: String,
    val formatVersion: Int,
    val productId: String,
    val drawSlot: String,
    val championTrackId: String,
    val championPredictorVersion: String,
    val championModelVersion: String,
    val scorePolicyVersion: String,
    val oosRange: String,
    val evaluatedAt: String,
    val evaluationVersion: String,
    val targetDrawCount: Int,
    val challengerCount: Int,
    val familyWiseTestCount: Int,
    val certificationStatus: String,
    val results: List<P6PairedChallengerUiState>
)

data class P6PairedInvalidEntryUiState(
    val storageKey: String,
    val reason: String
)

data class P6PairedReportInventoryUiState(
    val isLoading: Boolean = true,
    val hasRun: Boolean = false,
    val totalFileCount: Int = 0,
    val validReportCount: Int = 0,
    val invalidReportCount: Int = 0,
    val reports: List<P6PairedReportUiState> = emptyList(),
    val invalidEntries: List<P6PairedInvalidEntryUiState> = emptyList(),
    val error: String? = null
)

data class SixNumberShadowRankUiState(
    val number: Int,
    val score: Double
)

data class SixNumberShadowTicketNumberUiState(
    val number: Int,
    val heatBand: String,
    val modelScore: Double
)

data class SixNumberShadowTicketUiState(
    val ticketIndex: Int,
    val numbers: List<SixNumberShadowTicketNumberUiState>,
    val totalModelScore: Double,
    val hotCount: Int,
    val neutralCount: Int,
    val coldCount: Int
)

data class SixNumberShadowUiState(
    val isRunning: Boolean = false,
    val productId: String? = null,
    val productName: String? = null,
    val predictorVersion: String? = null,
    val snapshotId: String? = null,
    val historyFingerprint: String? = null,
    val inputCutoffAt: String? = null,
    val trainingDrawCount: Int = 0,
    val rankedNumbers: List<SixNumberShadowRankUiState> = emptyList(),
    val selectorVersion: String? = null,
    val randomSeed: Long? = null,
    val hotCandidateCount: Int = 0,
    val neutralCandidateCount: Int = 0,
    val coldCandidateCount: Int = 0,
    val weightedTickets: List<SixNumberShadowTicketUiState> = emptyList(),
    val forecastRunId: String? = null,
    val forecastReceiptSha256: String? = null,
    val forecastTargetDate: String? = null,
    val forecastTargetSlot: String? = null,
    val forecastTargetDrawAt: String? = null,
    val forecastStatus: String? = null,
    val forecastError: String? = null,
    val error: String? = null
)

data class LottoFiveThirtyFiveShadowTicketUiState(
    val ticketIndex: Int,
    val mainNumbers: List<SixNumberShadowTicketNumberUiState>,
    val bonusNumber: Int,
    val bonusScore: Double,
    val mainModelScore: Double,
    val hotCount: Int,
    val neutralCount: Int,
    val coldCount: Int
)

data class LottoFiveThirtyFiveShadowUiState(
    val isRunning: Boolean = false,
    val productId: String = "LOTTO_5_35",
    val productName: String = "Lotto 5/35",
    val predictorVersion: String? = null,
    val snapshotId: String? = null,
    val historyFingerprint: String? = null,
    val inputCutoffAt: String? = null,
    val trainingDrawCount: Int = 0,
    val targetDate: String? = null,
    val targetSlot: String? = null,
    val targetDrawAt: String? = null,
    val mainRankedNumbers: List<SixNumberShadowRankUiState> = emptyList(),
    val bonusRankedNumbers: List<SixNumberShadowRankUiState> = emptyList(),
    val tickets: List<LottoFiveThirtyFiveShadowTicketUiState> = emptyList(),
    val randomSeed: Long? = null,
    val selectorVersion: String? = null,
    val forecastRunId: String? = null,
    val forecastReceiptSha256: String? = null,
    val forecastStatus: String? = null,
    val forecastError: String? = null,
    val error: String? = null
)

data class ModelRegistryEntryUiState(
    val registryEntryId: String,
    val displayName: String,
    val predictorId: String,
    val predictorVersion: String,
    val predictionScope: String,
    val roleLabel: String,
    val methodId: String?
)

data class ModelRegistryStreamUiState(
    val modelId: String,
    val productId: String,
    val poolId: String,
    val displayName: String,
    val drawSlots: List<String>,
    val trainingInputScopeLabel: String,
    val statusLabel: String,
    val entries: List<ModelRegistryEntryUiState>,
    val registrationDetail: String? = null,
    val predictionContractLabel: String? = null,
    val candidateSelectionEnabled: Boolean,
    val trainingEnabled: Boolean,
    val promotionEnabled: Boolean
)

data class DashboardUiState(
    val title: String = "LOTOSI",
    val products: List<ProductRowUiState> = emptyList(),
    val archive: ArchiveOverviewUiState = ArchiveOverviewUiState(),
    val canonicalHistoryCoverage: CanonicalHistoryCoverageUiState = CanonicalHistoryCoverageUiState(),
    val rawWebsiteCaptureInventory: RawWebsiteCaptureInventoryUiState = RawWebsiteCaptureInventoryUiState(),
    val updateAll: UpdateAllGamesUiState = UpdateAllGamesUiState(),
    val pairwiseOverlap: PairwiseOverlapUiState = PairwiseOverlapUiState(),
    val neuralAudit: NeuralAuditUiState = NeuralAuditUiState(),
    val featureStoreInventory: FeatureStoreInventoryUiState = FeatureStoreInventoryUiState(),
    val feedbackReplayDataset: FeedbackReplayDatasetUiState = FeedbackReplayDatasetUiState(),
    val modelRegistryStreams: List<ModelRegistryStreamUiState> = emptyList(),
    val sixNumberShadow: SixNumberShadowUiState = SixNumberShadowUiState(),
    val lottoFiveThirtyFiveShadow: LottoFiveThirtyFiveShadowUiState = LottoFiveThirtyFiveShadowUiState(),
    val g3OosInventory: G3OosInventoryUiState = G3OosInventoryUiState(),
    val g3OosRun: G3OosRunUiState = G3OosRunUiState(),
    val g3OosReports: G3OosReportInventoryUiState = G3OosReportInventoryUiState(),
    val p6PairedReports: P6PairedReportInventoryUiState = P6PairedReportInventoryUiState(),
    val p6PairedTracks: P6PairedTrackInventoryUiState = P6PairedTrackInventoryUiState(),
    val g3WorkflowRunning: Boolean = false,
    val g3WorkflowMessage: String? = null
)

data class VerificationSummary(
    val status: String,
    val agreeingSources: List<String>,
    val dissentingSources: List<String>,
    val unusableSources: List<String>
) {
    fun toDisplayText(): String = buildList {
        add("KẾT QUẢ ĐỐI CHIẾU: $status")
        if (agreeingSources.isNotEmpty()) {
            add("NGUỒN KHỚP: ${agreeingSources.joinToString(", ")}")
        }
        if (dissentingSources.isNotEmpty()) {
            add("NGUỒN BẤT ĐỒNG: ${dissentingSources.joinToString(", ")}")
        }
        if (unusableSources.isNotEmpty()) {
            add("NGUỒN KHÔNG HỢP LỆ: ${unusableSources.joinToString(", ")}")
        }
    }.joinToString("\n")

    companion object {
        fun from(decision: VerificationDecision): VerificationSummary {
            fun label(source: PrimarySource): String = when (source) {
                PrimarySource.XSKT_COM_VN -> "XSKT.com.vn"
                PrimarySource.MINH_CHINH -> "Minh Chính"
                PrimarySource.MINH_NGOC_NET_VN -> "Xổ Số Minh Ngọc"
                else -> source.name
            }

            fun ordered(sources: Set<PrimarySource>): List<String> {
                val sourceOrder = mapOf(
                    PrimarySource.XSKT_COM_VN to 0,
                    PrimarySource.MINH_CHINH to 1,
                    PrimarySource.MINH_NGOC_NET_VN to 2
                )
                return sources
                    .sortedBy { sourceOrder[it] ?: Int.MAX_VALUE }
                    .map(::label)
            }

            return VerificationSummary(
                status = decision.status.name,
                agreeingSources = ordered(decision.agreeingSources),
                dissentingSources = ordered(decision.dissentingSources),
                unusableSources = ordered(decision.unusableSources)
            )
        }
    }
}

data class ProductRowUiState(
    val productId: String,
    val name: String,
    val slotId: String,
    val schedule: String,
    val isDiscovering: Boolean = false,
    val isRefreshing: Boolean = false,
    val discoveryStatus: LatestDrawDiscoveryStatus? = null,
    val inspectedDate: String? = null,
    val inspectedDrawId: String? = null,
    val reason: String? = null,
    val sourceOutcomes: Map<String, String> = emptyMap(),
    val verificationSummary: VerificationSummary? = null,
    val refreshCandidate: DrawIdentity? = null,
    val lastRefreshStatus: String? = null
) {
    val rowId: String
        get() = "$productId::$slotId"
}
