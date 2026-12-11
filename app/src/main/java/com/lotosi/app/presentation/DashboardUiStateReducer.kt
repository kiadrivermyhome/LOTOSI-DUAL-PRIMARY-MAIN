package com.lotosi.app.presentation

import com.lotosi.app.data.UpdateAllGamesEvent
import com.lotosi.app.domain.DashboardArchiveOverview
import com.lotosi.app.domain.ThreeDigitTopTenEvaluationDiagnostics
import com.lotosi.app.domain.ThreeDigitTopTenMethodEvaluation
import com.lotosi.app.domain.ThreeDigitTopTenAblationEvaluation
import com.lotosi.app.domain.CanonicalHistoryCoverageReport
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.LatestDrawDiscoveryStatus
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.P9NeuralTrainingAuditReport
import com.lotosi.app.domain.FeatureStoreInventoryReport
import com.lotosi.app.domain.FeedbackReplayDatasetReport
import com.lotosi.app.domain.P6PairedReportInventory
import com.lotosi.app.domain.P6PairedTrackInventory
import com.lotosi.app.domain.ThreeDigitCandidateBankOosReportInventory
import com.lotosi.app.domain.ThreeDigitCandidateBankOosInventory
import com.lotosi.app.domain.ThreeDigitCandidateBankOosRunResult
import com.lotosi.app.domain.ThreeDigitCandidateBankOosReportWriteResult
import com.lotosi.app.domain.LOTOSIModelRegistry
import com.lotosi.app.domain.LOTOSIModelEntryRole
import com.lotosi.app.domain.LOTOSIModelStreamStatus
import com.lotosi.app.domain.LOTOSIModelTrainingInputScope
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Pure presentation-state mapping. It does not fetch data, perform I/O,
 * coordinate synchronization, or mutate domain/persistence state.
 */
internal object G3FeedbackAttributionUiMapper {
    fun map(diagnostics: ThreeDigitTopTenEvaluationDiagnostics?): Pair<
        String,
        Pair<List<G3FeedbackMethodUiState>, List<G3FeedbackAblationUiState>>
    > {
        if (diagnostics == null) return "NO_TYPED_DIAGNOSTICS" to (emptyList<G3FeedbackMethodUiState>() to emptyList())

        val methods = diagnostics.methodDetails.map { method ->
            mapMethod(method)
        }
        val ablations = diagnostics.ablations.map { ablation ->
            mapAblation(ablation)
        }
        return "READY" to (methods to ablations)
    }

    private fun mapMethod(method: ThreeDigitTopTenMethodEvaluation): G3FeedbackMethodUiState =
        G3FeedbackMethodUiState(
            methodId = method.methodId,
            topTen = method.topTen.toList(),
            matchedCodes = method.matchedCodes.toList(),
            falsePositiveCodes = method.falsePositiveCodes.toList(),
            missedActuals = method.missedActuals
                .sortedBy { it.preDrawRank }
                .take(20)
                .map { G3FeedbackMissedCodeUiState(it.code, it.preDrawRank, it.preDrawScore) },
            codeExplanations = method.codeExplanations
                .sortedBy { it.preDrawRank }
                .take(20)
                .map { explanation ->
                    G3FeedbackCodeUiState(
                        code = explanation.code,
                        outcome = explanation.outcome.name,
                        preDrawRank = explanation.preDrawRank,
                        preDrawScore = explanation.preDrawScore,
                        totalOccurrenceCount = explanation.totalOccurrenceCount,
                        overallRate = explanation.overallRate,
                        recent30Rate = explanation.recent30Rate,
                        recent100Rate = explanation.recent100Rate,
                        recent300Rate = explanation.recent300Rate,
                        decayedRate = explanation.decayedRate,
                        overallContribution = explanation.components.overall,
                        recent30Contribution = explanation.components.recent30,
                        recent100Contribution = explanation.components.recent100,
                        recent300Contribution = explanation.components.recent300,
                        decayedContribution = explanation.components.decayed,
                        reconstructedScore = explanation.components.reconstructedScore
                    )
                }
        )

    private fun mapAblation(ablation: ThreeDigitTopTenAblationEvaluation): G3FeedbackAblationUiState =
        G3FeedbackAblationUiState(
            variantId = ablation.variantId,
            baselineHitCount = ablation.baselineHitCount,
            ablatedHitCount = ablation.ablatedHitCount,
            hitDelta = ablation.hitDelta,
            ablatedTopTen = ablation.ablatedTopTen.toList()
        )
}

class DashboardUiStateReducer(
    products: List<com.lotosi.app.domain.LotteryProduct>,
    private val clock: Clock = Clock.systemUTC()
) {
    private val zoneId = ZoneId.of("Asia/Ho_Chi_Minh")
    private val initialProducts = products.flatMap { product ->
        val days = product.drawDays
            .sortedBy { it.value }
            .joinToString(", ") { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }
        product.drawSlots.map { slot ->
            ProductRowUiState(
                productId = product.productId,
                name = product.displayName,
                slotId = slot.slotId,
                schedule = "$days · ${slot.slotId}"
            )
        }
    }

    fun initialState(): DashboardUiState = DashboardUiState(
        products = initialProducts,
        modelRegistryStreams = LOTOSIModelRegistry.streams.map { stream ->
            ModelRegistryStreamUiState(
                modelId = stream.modelId,
                productId = stream.productId,
                poolId = stream.poolId,
                displayName = stream.displayName,
                drawSlots = stream.drawSlots,
                trainingInputScopeLabel = when (stream.trainingInputScope) {
                    LOTOSIModelTrainingInputScope.PRODUCT_HISTORY -> "PRODUCT HISTORY"
                    LOTOSIModelTrainingInputScope.ALL_SESSIONS -> "ALL_SESSIONS · DAY_13 + NIGHT_21"
                },
                statusLabel = when (stream.status) {
                    LOTOSIModelStreamStatus.SHADOW_DIAGNOSTIC_CONNECTED -> "SHADOW DIAGNOSTIC · CONNECTED"
                    LOTOSIModelStreamStatus.SHADOW_FORECAST_EVALUATION_CONNECTED ->
                        "SHADOW FORECAST / EVALUATION · CONNECTED"
                    LOTOSIModelStreamStatus.G3_SHADOW_FORECAST_EVALUATION_CONNECTED ->
                        "G3 SHADOW FORECAST / EVALUATION · CONNECTED"
                    LOTOSIModelStreamStatus.PREDICTOR_SOURCE_PENDING ->
                        "PREDICTOR CONTRACT REGISTERED · SOURCE / RUNTIME PENDING"
                    LOTOSIModelStreamStatus.NO_PREDICTOR_REGISTERED -> "NO PREDICTOR REGISTERED"
                },
                entries = stream.entries.map { entry ->
                    ModelRegistryEntryUiState(
                        registryEntryId = entry.registryEntryId,
                        displayName = entry.displayName,
                        predictorId = entry.predictorId,
                        predictorVersion = entry.predictorVersion,
                        predictionScope = entry.predictionScope,
                        roleLabel = when (entry.role) {
                            LOTOSIModelEntryRole.SHADOW_PREDICTOR -> "SHADOW PREDICTOR"
                            LOTOSIModelEntryRole.SHADOW_METHOD -> "SHADOW METHOD"
                            LOTOSIModelEntryRole.RANDOM_CONTROL_BASELINE -> "RANDOM CONTROL BASELINE · NOT A CANDIDATE"
                        },
                        methodId = entry.methodId
                    )
                },
                registrationDetail = stream.registrationDetail,
                predictionContractLabel = stream.predictionContract?.let { contract ->
                    buildString {
                        append("MAIN ")
                        append(contract.mainNumberCount)
                        append("/")
                        append(contract.mainNumberMax)
                        contract.bonusNumberCount?.let { bonusCount ->
                            append(" · BONUS ")
                            append(bonusCount)
                            append("/")
                            append(contract.bonusNumberMax)
                            if (contract.bonusIsScoredSeparately) append(" · SCORED SEPARATELY")
                        }
                    }
                },
                candidateSelectionEnabled = stream.candidateSelectionEnabled,
                trainingEnabled = stream.trainingEnabled,
                promotionEnabled = stream.promotionEnabled
            )
        }
    )

    fun archiveLoading(state: DashboardUiState): DashboardUiState =
        state.copy(archive = state.archive.copy(isLoading = true, error = null))

    fun archiveLoaded(
        state: DashboardUiState,
        overview: DashboardArchiveOverview
    ): DashboardUiState {
        val oldest = overview.oldestDrawAtEpochMs
        val newest = overview.newestDrawAtEpochMs
        val dateRange = if (oldest == null || newest == null) {
            "Chưa có bản ghi"
        } else {
            "${formatDrawDate(oldest)} → ${formatDrawDate(newest)}"
        }
        val latestAudit = overview.latestAuditAtIso
            ?.let { runCatching { formatEpochMillis(Instant.parse(it).toEpochMilli()) }.getOrNull() }
            ?: "Chưa có đối chiếu"

        val archive = ArchiveOverviewUiState(
            isLoading = false,
            totalRecords = overview.totalRecords,
            productCounts = overview.productCounts.map {
                "${it.displayName}: ${it.recordCount}"
            },
            drawDateRange = dateRange,
            latestSavedAt = overview.latestSavedAtEpochMs?.let(::formatEpochMillis)
                ?: "Chưa ghi nhận — dữ liệu cũ không có thời điểm lưu",
            evidenceRecordCount = overview.evidenceRecordCount,
            evidenceRawBlobCount = overview.evidenceRawBlobCount,
            evidenceStorageSize = formatBytes(overview.evidenceStorageBytes),
            databaseSize = formatBytes(overview.databaseBytes),
            totalStorageSize = formatBytes(overview.totalStorageBytes),
            auditAttemptCount = overview.auditAttemptCount,
            latestAuditAt = latestAudit,
            recentRecords = overview.recentRecords.map { row ->
                ArchiveRecordUiState(
                    productId = row.identity.productId,
                    drawId = row.identity.drawId,
                    drawSlot = row.identity.drawSlot,
                    drawAt = formatDrawDate(row.identity.drawAt.toEpochMilli()),
                    savedAt = row.savedAtEpochMs?.let(::formatEpochMillis)
                        ?: "Không rõ — bản ghi cũ chưa có dấu thời gian lưu",
                    result = formatResult(row.payload),
                    evidenceCount = row.evidenceCount
                )
            }
        )
        return state.copy(archive = archive)
    }

    fun archiveFailed(state: DashboardUiState, error: Throwable): DashboardUiState =
        state.copy(
            archive = ArchiveOverviewUiState(
                isLoading = false,
                error = "Không đọc được kho lưu trữ: ${error.message ?: error.javaClass.simpleName}"
            )
        )

    fun updateAllStarted(state: DashboardUiState): DashboardUiState =
        state.copy(
            updateAll = UpdateAllGamesUiState(
                isRunning = true,
                totalSlots = 6,
                completedSlots = 0,
                currentSlotLabel = null,
                startedAt = null,
                summary = "ĐANG KHỞI ĐỘNG ĐỒNG BỘ 5 TRÒ CHƠI / 6 PHIÊN..."
            ),
            products = state.products.map { product ->
                product.copy(
                    isDiscovering = false,
                    isRefreshing = false,
                    discoveryStatus = null,
                    inspectedDate = null,
                    inspectedDrawId = null,
                    reason = null,
                    sourceOutcomes = emptyMap(),
                    verificationSummary = null,
                    refreshCandidate = null,
                    lastRefreshStatus = null
                )
            }
        )

    fun canonicalHistoryCoverageLoading(state: DashboardUiState): DashboardUiState =
        state.copy(
            canonicalHistoryCoverage = state.canonicalHistoryCoverage.copy(
                isLoading = true,
                error = null
            )
        )

    fun canonicalHistoryCoverageLoaded(
        state: DashboardUiState,
        report: CanonicalHistoryCoverageReport
    ): DashboardUiState = state.copy(
        canonicalHistoryCoverage = CanonicalHistoryCoverageUiState(
            isLoading = false,
            hasRun = true,
            auditedAt = report.auditedAt.toString(),
            cutoffDate = report.cutoffDate.toString(),
            totalCanonicalRecordCount = report.totalCanonicalRecordCount,
            totalScheduledDateCandidateCount = report.totalScheduledDateCandidateCount,
            totalCoveredDateCount = report.totalCoveredDateCount,
            totalGapCandidateCount = report.totalGapCandidateCount,
            totalAmbiguousDateCount = report.totalAmbiguousDateCount,
            totalRecordsOutsideCurrentScheduleCount = report.totalRecordsOutsideCurrentScheduleCount,
            slots = report.slots.map { slot ->
                CanonicalHistoryCoverageSlotUiState(
                    productId = slot.productId,
                    displayName = slot.displayName,
                    drawSlot = slot.drawSlot,
                    canonicalRecordCount = slot.canonicalRecordCount,
                    oldestCanonicalDrawDate = slot.oldestCanonicalDrawDate?.toString(),
                    newestCanonicalDrawDate = slot.newestCanonicalDrawDate?.toString(),
                    historySpanDays = slot.historySpanDays,
                    minimumHistoryDays = slot.minimumHistoryDays,
                    meetsMinimumTrainingHistorySpan = slot.meetsMinimumTrainingHistorySpan,
                    rollingWindowStartDate = slot.rollingWindowStartDate.toString(),
                    rollingScheduledDateCandidateCount = slot.rollingScheduledDateCandidateCount,
                    rollingCoveredDateCount = slot.rollingCoveredDateCount,
                    rollingGapCandidateCount = slot.rollingGapCandidateCount,
                    rollingAmbiguousDateCount = slot.rollingAmbiguousDateCount,
                    rollingUnscheduledDateCount = slot.rollingUnscheduledDateCount,
                    meetsRollingScheduleCoverage = slot.meetsRollingScheduleCoverage,
                    rollingGapDatePreview = slot.rollingGapDatePreview.map(LocalDate::toString),
                    rollingAmbiguousDatePreview = slot.rollingAmbiguousDatePreview.map(LocalDate::toString),
                    scheduledDateCandidateCount = slot.scheduledDateCandidateCount,
                    coveredDateCount = slot.coveredDateCount,
                    gapCandidateCount = slot.gapCandidateCount,
                    ambiguousDateCount = slot.ambiguousDateCount,
                    recordsOutsideCurrentScheduleCount = slot.recordsOutsideCurrentScheduleCount,
                    todaySessionNotYetDue = slot.todaySessionNotYetDue,
                    gapDatePreview = slot.gapDatePreview.map(LocalDate::toString),
                    ambiguousDatePreview = slot.ambiguousDatePreview.map(LocalDate::toString),
                    automaticTrainingEligible = slot.automaticTrainingEligible,
                    automaticTrainingHistoryFingerprint = slot.automaticTrainingHistoryFingerprint,
                    automaticTrainingReadinessReason = slot.automaticTrainingReadinessReason,
                    automaticTrainingObservedHistoryDays = slot.automaticTrainingObservedHistoryDays,
                    automaticTrainingExpectedScheduledDrawCount = slot.automaticTrainingExpectedScheduledDrawCount,
                    automaticTrainingCoveredScheduledDrawCount = slot.automaticTrainingCoveredScheduledDrawCount,
                    automaticTrainingMissingScheduledDrawCount = slot.automaticTrainingMissingScheduledDrawCount,
                    automaticTrainingDuplicateScheduledDrawCount = slot.automaticTrainingDuplicateScheduledDrawCount,
                    automaticTrainingMissingDatePreview = slot.automaticTrainingMissingDatePreview.map(LocalDate::toString),
                    automaticTrainingDuplicateDatePreview = slot.automaticTrainingDuplicateDatePreview.map(LocalDate::toString),
                    automaticTrainingUnscheduledDatePreview = slot.automaticTrainingUnscheduledDatePreview.map(LocalDate::toString)
                )
            }
        )
    )

    fun canonicalHistoryCoverageFailed(
        state: DashboardUiState,
        error: Throwable
    ): DashboardUiState = state.copy(
        canonicalHistoryCoverage = state.canonicalHistoryCoverage.copy(
            isLoading = false,
            hasRun = true,
            error = "Không kiểm tra được độ phủ lịch sử chuẩn: " +
                (error.message ?: error.javaClass.simpleName)
        )
    )

    fun pairwiseLoading(state: DashboardUiState): DashboardUiState =
        state.copy(pairwiseOverlap = state.pairwiseOverlap.copy(isLoading = true, error = null))

    fun pairwiseLoaded(
        state: DashboardUiState,
        products: List<PairwiseOverlapProductUiState>,
        pairsByProduct: Map<String, List<PairwiseOverlapPairUiState>> = emptyMap()
    ): DashboardUiState = state.copy(
        pairwiseOverlap = PairwiseOverlapUiState(
            isLoading = false,
            hasRun = true,
            products = products,
            pairsByProduct = pairsByProduct
        )
    )

    fun pairwiseFailed(state: DashboardUiState, error: Throwable): DashboardUiState =
        state.copy(
            pairwiseOverlap = state.pairwiseOverlap.copy(
                isLoading = false,
                error = "Không phân tích được lịch sử: " + (error.message ?: error.javaClass.simpleName)
            )
        )

    fun neuralAuditLoading(state: DashboardUiState): DashboardUiState =
        state.copy(neuralAudit = state.neuralAudit.copy(isLoading = true, error = null))

    fun neuralAuditLoaded(
        state: DashboardUiState,
        report: P9NeuralTrainingAuditReport
    ): DashboardUiState = state.copy(
        neuralAudit = NeuralAuditUiState(
            isLoading = false,
            hasRun = true,
            generatedAt = formatEpochMillis(report.generatedAt.toEpochMilli()),
            receiptRecordsRead = report.receiptRecordsRead,
            checkpointRecordsRead = report.checkpointRecordsRead,
            verifiedCheckpointCount = report.verifiedCheckpointCount,
            problemCount = report.problemCount,
            entries = report.entries.map { entry ->
                NeuralAuditEntryUiState(
                    runId = entry.runId,
                    checkpointId = entry.checkpointId,
                    status = entry.status.name,
                    detail = entry.detail
                )
            }
        )
    )

    fun featureStoreInventoryLoading(state: DashboardUiState): DashboardUiState =
        state.copy(featureStoreInventory = state.featureStoreInventory.copy(isLoading = true, error = null))

    fun featureStoreInventoryLoaded(
        state: DashboardUiState,
        report: FeatureStoreInventoryReport
    ): DashboardUiState = state.copy(
        featureStoreInventory = FeatureStoreInventoryUiState(
            isLoading = false,
            hasRun = true,
            catalogFileCount = report.catalogFileCount,
            readableCatalogCount = report.readableCatalogCount,
            unresolvedCatalogCount = report.unresolvedCatalogCount,
            fullyApprovedCatalogCount = report.fullyApprovedCatalogCount,
            buildReadyCatalogCount = report.buildReadyCatalogCount,
            artifactFileCount = report.artifactFileCount,
            validArtifactCount = report.validArtifactCount,
            invalidArtifactCount = report.invalidArtifactCount,
            registeredCalculatorCount = report.registeredCalculatorCount,
            duplicateCalculatorIdentityCount = report.duplicateCalculatorIdentityCount,
            catalogs = report.catalogs.map {
                FeatureCatalogInventoryUiState(
                    catalogId = it.catalogId,
                    productId = it.productId,
                    drawSlot = it.drawSlot,
                    catalogVersion = it.catalogVersion,
                    definitionCount = it.definitionCount,
                    approvedDefinitionCount = it.approvedDefinitionCount,
                    missingCalculatorFormulaCount = it.missingCalculatorFormulaCount,
                    isFullyApproved = it.isFullyApproved,
                    isBuildReady = it.isBuildReady
                )
            },
            artifacts = report.artifacts.map {
                FeatureArtifactInventoryUiState(
                    artifactId = it.artifactId,
                    productId = it.productId,
                    drawSlot = it.drawSlot,
                    schemaVersion = it.schemaVersion,
                    isValid = it.isValid,
                    detail = it.detail
                )
            }
        )
    )

    fun featureStoreInventoryFailed(state: DashboardUiState, error: Throwable): DashboardUiState =
        state.copy(
            featureStoreInventory = state.featureStoreInventory.copy(
                isLoading = false,
                hasRun = true,
                error = "Không kiểm toán được P3 Feature Store: " +
                    (error.message ?: error.javaClass.simpleName)
            )
        )

    fun feedbackReplayLoading(state: DashboardUiState): DashboardUiState =
        state.copy(feedbackReplayDataset = state.feedbackReplayDataset.copy(isLoading = true, error = null))

    fun feedbackReplayLoaded(
        state: DashboardUiState,
        report: FeedbackReplayDatasetReport
    ): DashboardUiState = state.copy(
        feedbackReplayDataset = FeedbackReplayDatasetUiState(
            isLoading = false,
            hasRun = true,
            strictPriorCutoffAt = report.strictPriorCutoffAt.toString(),
            forecastReceiptFileCount = report.forecastReceiptFileCount,
            validForecastReceiptCount = report.validForecastReceiptCount,
            invalidForecastReceiptCount = report.invalidForecastReceiptCount,
            evaluationReceiptFileCount = report.evaluationReceiptFileCount,
            validEvaluationReceiptCount = report.validEvaluationReceiptCount,
            invalidEvaluationReceiptCount = report.invalidEvaluationReceiptCount,
            eligibleSampleCount = report.eligibleSampleCount,
            forecastWithoutValidEvaluationCount = report.forecastWithoutValidEvaluationCount,
            orphanEvaluationCount = report.orphanEvaluationCount,
            typedG3EvaluationCount = report.typedG3EvaluationCount,
            afterCutoffCount = report.afterCutoffCount,
            missingCanonicalActualCount = report.missingCanonicalActualCount,
            lineageMismatchCount = report.lineageMismatchCount,
            duplicateForecastRunIdCount = report.duplicateForecastRunIdCount,
            duplicateEvaluationConflictCount = report.duplicateEvaluationConflictCount,
            attributedNumericSampleCount = report.attributedNumericSampleCount,
            unsupportedNumericAttributionCount = report.unsupportedNumericAttributionCount,
            rejectedNumericAttributionCount = report.rejectedNumericAttributionCount,
            recentAttributionSamples = report.samples.takeLast(3).asReversed().map { sample ->
                val attribution = sample.attribution
                FeedbackAttributionSampleUiState(
                    forecastRunId = sample.forecast.forecastRunId,
                    productId = sample.forecast.productId,
                    drawSlot = sample.forecast.drawSlot,
                    targetDrawDate = sample.forecast.targetDrawDate.toString(),
                    predictorId = sample.forecast.predictorId,
                    predictorVersion = sample.forecast.predictorVersion,
                    status = sample.attributionStatus ?: if (attribution != null) "READY" else "NOT_AVAILABLE",
                    channels = attribution?.channels?.map { channel ->
                        FeedbackAttributionChannelUiState(
                            channelId = channel.channelId,
                            hitCount = channel.hitCount,
                            falsePositiveCount = channel.falsePositiveCount,
                            missedActualCount = channel.missedActualCount,
                            entries = channel.entries.take(12).map { entry ->
                                FeedbackAttributionEntryUiState(
                                    number = entry.number,
                                    outcome = entry.outcome.name,
                                    predictedTicketCount = entry.predictedTicketCount,
                                    modelRank = entry.modelRank,
                                    modelScore = entry.modelScore,
                                    heatScore = entry.heatScore,
                                    heatBand = entry.heatBand,
                                    historicalFrequency = entry.historicalFrequency,
                                    recent20Frequency = entry.recent20Frequency,
                                    gapDraws = entry.gapDraws
                                )
                            }
                        )
                    }.orEmpty()
                )
            },
            recentG3AttributionSamples = report.g3Samples.takeLast(3).asReversed().map { sample ->
                val analysis = G3FeedbackAttributionUiMapper.map(
                    sample.evaluation.threeDigitTopTenDiagnostics
                )
                G3FeedbackSampleUiState(
                    forecastRunId = sample.forecast.forecastRunId,
                    productId = sample.forecast.productId,
                    drawSlot = sample.forecast.drawSlot,
                    targetDrawDate = sample.forecast.targetDrawDate.toString(),
                    scope = sample.forecast.scope.name,
                    status = analysis.first,
                    certificationStatus = sample.evaluation.threeDigitTopTenDiagnostics?.certificationStatus,
                    methods = analysis.second.first,
                    ablations = analysis.second.second
                )
            },
            g3ForecastReceiptFileCount = report.g3ForecastReceiptFileCount,
            validG3ForecastReceiptCount = report.validG3ForecastReceiptCount,
            invalidG3ForecastReceiptCount = report.invalidG3ForecastReceiptCount,
            eligibleG3SampleCount = report.eligibleG3SampleCount,
            g3ForecastWithoutValidEvaluationCount = report.g3ForecastWithoutValidEvaluationCount,
            orphanG3EvaluationCount = report.orphanG3EvaluationCount,
            afterCutoffG3Count = report.afterCutoffG3Count,
            missingG3CanonicalActualCount = report.missingG3CanonicalActualCount,
            unverifiedG3ActualCount = report.unverifiedG3ActualCount,
            g3LineageMismatchCount = report.g3LineageMismatchCount,
            duplicateG3ForecastRunIdCount = report.duplicateG3ForecastRunIdCount,
            duplicateG3EvaluationConflictCount = report.duplicateG3EvaluationConflictCount,
            evaluationReconciliationStatus = state.feedbackReplayDataset.evaluationReconciliationStatus,
            evaluationReconciliationHealthy = state.feedbackReplayDataset.evaluationReconciliationHealthy
        )
    )

    fun feedbackReplayFailed(state: DashboardUiState, error: Throwable): DashboardUiState =
        state.copy(
            feedbackReplayDataset = state.feedbackReplayDataset.copy(
                isLoading = false,
                hasRun = true,
                error = "Không kiểm tra được Feedback Replay Dataset: " +
                    (error.message ?: error.javaClass.simpleName)
            )
        )

    fun neuralAuditFailed(state: DashboardUiState, error: Throwable): DashboardUiState =
        state.copy(
            neuralAudit = state.neuralAudit.copy(
                isLoading = false,
                error = "Không kiểm toán được P9: " +
                    (error.message ?: error.javaClass.simpleName)
            )
        )

    fun g3OosInventoryLoading(state: DashboardUiState): DashboardUiState =
        state.copy(g3OosInventory = state.g3OosInventory.copy(isLoading = true, error = null))

    fun g3OosInventoryLoaded(
        state: DashboardUiState,
        inventory: ThreeDigitCandidateBankOosInventory
    ): DashboardUiState = state.copy(
        g3OosInventory = G3OosInventoryUiState(
            isLoading = false,
            hasRun = true,
            candidateBankFileCount = inventory.candidateBankFileCount,
            validCandidateBankCount = inventory.validCandidateBankCount,
            invalidCandidateBankCount = inventory.invalidCandidateBankCount,
            validForecastReceiptCount = inventory.validForecastReceiptCount,
            invalidForecastReceiptCount = inventory.invalidForecastReceiptCount,
            validEvaluationReceiptCount = inventory.validEvaluationReceiptCount,
            invalidEvaluationReceiptCount = inventory.invalidEvaluationReceiptCount,
            banks = inventory.banks.map { bank ->
                G3OosBankUiState(
                    bankId = bank.bankId,
                    isValid = bank.isValid,
                    validationError = bank.validationError,
                    productId = bank.productId,
                    drawSlot = bank.drawSlot,
                    scope = bank.scope?.name,
                    expectedTargetCount = bank.expectedTargetCount,
                    uniqueForecastTargetCount = bank.uniqueForecastTargetCount,
                    missingForecastTargets = if (bank.expectedTargetSessions.isNotEmpty()) {
                        bank.missingForecastSessions.map { it.targetLocalDate.toString() + "/" + it.drawSlot }
                    } else {
                        bank.missingForecastTargetAts.map { it.toString() }
                    },
                    ambiguousForecastTargets = if (bank.expectedTargetSessions.isNotEmpty()) {
                        bank.ambiguousForecastSessions.map { it.targetLocalDate.toString() + "/" + it.drawSlot }
                    } else {
                        bank.ambiguousForecastTargetAts.map { it.toString() }
                    },
                    orphanG3EvaluationCount = bank.orphanG3EvaluationCount,
                    invalidJournalEntryCount = bank.invalidJournalEntryCount,
                    evaluationVersions = bank.evaluationVersionCoverage.map { coverage ->
                        G3OosEvaluationVersionUiState(
                            evaluationVersion = coverage.evaluationVersion,
                            coveredTargetCount = coverage.coveredTargetCount,
                            missingTargetCount = coverage.missingTargetCount,
                            ambiguousTargetCount = coverage.ambiguousTargetCount,
                            mismatchedTargetCount = coverage.mismatchedTargetCount,
                            isComplete = coverage.isComplete
                        )
                    },
                    isReadyForOos = bank.isReadyForOos,
                    targetSessionLabels = bank.expectedTargetSessions.map {
                        it.targetLocalDate.toString() + " · " + it.drawSlot
                    }
                )
            }
        )
    )

    fun g3OosInventoryFailed(state: DashboardUiState, error: Throwable): DashboardUiState =
        state.copy(
            g3OosInventory = state.g3OosInventory.copy(
                isLoading = false,
                hasRun = true,
                error = "Không kiểm kê được G3 OOS receipts: " +
                    (error.message ?: error.javaClass.simpleName)
            )
        )

    fun g3OosReportInventoryLoading(state: DashboardUiState): DashboardUiState =
        state.copy(g3OosReports = state.g3OosReports.copy(isLoading = true, error = null))

    fun g3OosReportInventoryLoaded(
        state: DashboardUiState,
        inventory: ThreeDigitCandidateBankOosReportInventory
    ): DashboardUiState = state.copy(
        g3OosReports = G3OosReportInventoryUiState(
            isLoading = false,
            hasRun = true,
            totalFileCount = inventory.totalFileCount,
            validReportCount = inventory.validReportCount,
            invalidReportCount = inventory.invalidReportCount,
            reports = inventory.reports.map { report ->
                G3OosReportUiState(
                    reportId = report.reportId,
                    formatVersion = report.formatVersion,
                    bankId = report.bankId,
                    productId = report.productId,
                    drawSlot = report.drawSlot,
                    scope = report.scope,
                    oosRange = formatEpochMillis(report.oosStartAt.toEpochMilli()) +
                        " → " + formatEpochMillis(report.oosEndAt.toEpochMilli()),
                    evaluationVersion = report.evaluationVersion,
                    targetDrawCount = report.targetDrawCount,
                    candidateCount = report.candidateCount,
                    familyWiseTestCount = report.familyWiseTestCount,
                    certificationStatus = report.certificationStatus,
                    results = report.results.map { result ->
                        G3OosReportCandidateUiState(
                            methodId = result.methodId,
                            sampleCount = result.sampleCount,
                            averageHitsPerTopTen = result.averageHitsPerTopTen,
                            averageBaselineExpectedHits = result.averageBaselineExpectedHits,
                            meanBaselineDelta = result.meanBaselineDelta,
                            statisticalStatus = result.statisticalStatus,
                            holmAdjustedPValue = result.holmAdjustedPValue
                        )
                    }
                )
            },
            invalidEntries = inventory.invalidEntries.map {
                G3OosInvalidReportUiState(it.storageKey, it.reason)
            }
        )
    )

    fun g3OosReportInventoryFailed(
        state: DashboardUiState,
        error: Throwable
    ): DashboardUiState = state.copy(
        g3OosReports = state.g3OosReports.copy(
            isLoading = false,
            hasRun = true,
            error = "Không kiểm kê được G3 OOS reports: " +
                (error.message ?: error.javaClass.simpleName)
        )
    )


    fun p6PairedTrackInventoryLoading(state: DashboardUiState): DashboardUiState =
        state.copy(
            p6PairedTracks = state.p6PairedTracks.copy(isLoading = true, error = null)
        )

    fun p6PairedTrackInventoryLoaded(
        state: DashboardUiState,
        inventory: P6PairedTrackInventory
    ): DashboardUiState = state.copy(
        p6PairedTracks = P6PairedTrackInventoryUiState(
            isLoading = false,
            hasRun = true,
            forecastFileCount = inventory.forecastFileCount,
            validNumericForecastCount = inventory.validNumericForecastCount,
            invalidForecastCount = inventory.invalidForecastEntries.size,
            evaluationJournalEntryCount = inventory.evaluationJournalEntryCount,
            validEvaluationReceiptCount = inventory.validEvaluationReceiptCount,
            invalidEvaluationCount = inventory.invalidEvaluationEntries.size,
            isComparisonRunning = state.p6PairedTracks.isComparisonRunning,
            comparisonMessage = state.p6PairedTracks.comparisonMessage,
            tracks = inventory.tracks.map { track ->
                P6PairedTrackUiState(
                    modelTrackId = track.modelTrackId,
                    productId = track.productId,
                    drawSlot = track.drawSlot,
                    predictorId = track.predictorId,
                    predictorVersion = track.predictorVersion,
                    modelVersion = track.modelVersion,
                    scorePolicyVersion = track.scorePolicyVersion,
                    ticketBudget = track.ticketBudget,
                    evaluationVersion = track.evaluationVersion,
                    forecastCount = track.forecastCount,
                    matchedEvaluationCount = track.matchedEvaluationCount,
                    missingEvaluationCount = track.missingEvaluationCount,
                    invalidEvaluationCount = track.invalidEvaluationCount,
                    duplicateTargetCount = track.duplicateTargetCount,
                    firstTargetAt = track.firstTargetAt?.let { formatEpochMillis(it.toEpochMilli()) },
                    lastTargetAt = track.lastTargetAt?.let { formatEpochMillis(it.toEpochMilli()) },
                    latestInputCutoffAt = track.latestInputCutoffAt?.let {
                        formatEpochMillis(it.toEpochMilli())
                    },
                    hasCompleteEvaluationCoverage = track.hasCompleteEvaluationCoverage
                )
            }
        )
    )

    fun p6PairedTrackInventoryFailed(
        state: DashboardUiState,
        error: Throwable
    ): DashboardUiState = state.copy(
        p6PairedTracks = state.p6PairedTracks.copy(
            isLoading = false,
            hasRun = true,
            error = "Không kiểm kê được P6 model tracks: " +
                (error.message ?: error.javaClass.simpleName)
        )
    )

    fun p6PairedReportInventoryLoading(state: DashboardUiState): DashboardUiState =
        state.copy(
            p6PairedReports = state.p6PairedReports.copy(isLoading = true, error = null)
        )

    fun p6PairedReportInventoryLoaded(
        state: DashboardUiState,
        inventory: P6PairedReportInventory
    ): DashboardUiState = state.copy(
        p6PairedReports = P6PairedReportInventoryUiState(
            isLoading = false,
            hasRun = true,
            totalFileCount = inventory.totalFileCount,
            validReportCount = inventory.validReportCount,
            invalidReportCount = inventory.invalidReportCount,
            reports = inventory.reports.map { report ->
                P6PairedReportUiState(
                    reportId = report.reportId,
                    formatVersion = report.formatVersion,
                    productId = report.productId,
                    drawSlot = report.drawSlot,
                    championTrackId = report.championTrackId,
                    championPredictorVersion = report.championPredictorVersion,
                    championModelVersion = report.championModelVersion,
                    scorePolicyVersion = report.scorePolicyVersion,
                    oosRange = formatEpochMillis(report.oosStartAt.toEpochMilli()) +
                        " → " + formatEpochMillis(report.oosEndAt.toEpochMilli()),
                    evaluatedAt = report.evaluatedAt?.let { formatEpochMillis(it.toEpochMilli()) }
                        ?: "Legacy v1 · chưa lưu evaluatedAt",
                    evaluationVersion = report.evaluationVersion,
                    targetDrawCount = report.targetDrawCount,
                    challengerCount = report.challengerCount,
                    familyWiseTestCount = report.familyWiseTestCount,
                    certificationStatus = report.certificationStatus,
                    results = report.results.map { result ->
                        P6PairedChallengerUiState(
                            challengerTrackId = result.challengerTrackId,
                            challengerPredictorVersion = result.challengerPredictorVersion,
                            challengerModelVersion = result.challengerModelVersion,
                            drawCount = result.drawCount,
                            ticketBudgetPerDraw = result.ticketBudgetPerDraw,
                            championAverageHitsPerTicket = result.championAverageHitsPerTicket,
                            challengerAverageHitsPerTicket = result.challengerAverageHitsPerTicket,
                            meanHitsDeltaPerTicket = result.meanHitsDeltaPerTicket,
                            statisticalStatus = result.statisticalStatus,
                            studentTLower95 = result.studentTLower95,
                            studentTUpper95 = result.studentTUpper95,
                            holmAdjustedPValue = result.holmAdjustedPValue
                        )
                    }
                )
            },
            invalidEntries = inventory.invalidEntries.map {
                P6PairedInvalidEntryUiState(it.storageKey, it.reason)
            }
        )
    )

    fun p6PairedReportInventoryFailed(
        state: DashboardUiState,
        error: Throwable
    ): DashboardUiState = state.copy(
        p6PairedReports = state.p6PairedReports.copy(
            isLoading = false,
            hasRun = true,
            error = "Không kiểm kê được P6 paired reports: " +
                (error.message ?: error.javaClass.simpleName)
        )
    )

    fun g3OosRunStarted(
        state: DashboardUiState,
        bankId: String,
        evaluationVersion: String
    ): DashboardUiState = state.copy(
        g3OosRun = G3OosRunUiState(
            isRunning = true,
            bankId = bankId,
            evaluationVersion = evaluationVersion
        )
    )

    fun g3OosRunCompleted(
        state: DashboardUiState,
        result: ThreeDigitCandidateBankOosRunResult.COMPLETED
    ): DashboardUiState {
        val report = result.report
        val persistenceStatus = when (result.persistence) {
            ThreeDigitCandidateBankOosReportWriteResult.INSERTED -> "INSERTED"
            ThreeDigitCandidateBankOosReportWriteResult.ALREADY_IDENTICAL -> "ALREADY_IDENTICAL"
            is ThreeDigitCandidateBankOosReportWriteResult.REJECTED -> "REJECTED"
        }
        return state.copy(
            g3OosRun = G3OosRunUiState(
                isRunning = false,
                bankId = report.bankId,
                evaluationVersion = report.evaluationVersion,
                reportId = report.reportId,
                persistenceStatus = persistenceStatus,
                targetDrawCount = report.targetDrawCount,
                certificationStatus = report.certificationStatus,
                candidateResults = report.results.map { candidate ->
                    G3OosCandidateResultUiState(
                        methodId = candidate.methodId,
                        averageHitsPerTopTen = candidate.averageHitsPerTopTen,
                        averageBaselineExpectedHits = candidate.averageBaselineExpectedHits,
                        meanBaselineDelta = candidate.meanBaselineDelta,
                        sampleCount = candidate.diagnostics.sampleCount,
                        statisticalStatus = candidate.diagnostics.status.name,
                        holmAdjustedPValue = candidate.holmAdjustedPValue
                    )
                }
            )
        )
    }

    fun g3OosRunRejected(
        state: DashboardUiState,
        bankId: String,
        evaluationVersion: String,
        reason: String
    ): DashboardUiState = state.copy(
        g3OosRun = G3OosRunUiState(
            bankId = bankId,
            evaluationVersion = evaluationVersion,
            error = "OOS G3 bị từ chối an toàn: $reason"
        )
    )

    fun updateRunFailed(state: DashboardUiState, error: Throwable): DashboardUiState =
        state.copy(
            updateAll = state.updateAll.copy(
                isRunning = false,
                currentSlotLabel = null,
                summary = "ĐỒNG BỘ DỪNG AN TOÀN: ${error.message ?: error.javaClass.simpleName}"
            )
        )

    fun reduceUpdateEvent(
        state: DashboardUiState,
        event: UpdateAllGamesEvent
    ): DashboardUiState = when (event) {
        is UpdateAllGamesEvent.RunStarted -> state.copy(
            updateAll = state.updateAll.copy(
                isRunning = true,
                totalSlots = event.tasks.size,
                completedSlots = 0,
                currentSlotLabel = null,
                startedAt = formatEpochMillis(event.startedAt.toEpochMilli()),
                completedAt = null,
                summary = "BẮT ĐẦU ĐỒNG BỘ TĂNG DẦN 5 TRÒ CHƠI / 6 PHIÊN..."
            )
        )

        is UpdateAllGamesEvent.SessionStarted -> {
            val label = "${event.task.displayName} · ${event.task.drawSlot}"
            state.copy(
                updateAll = state.updateAll.copy(
                    currentSlotLabel = label,
                    summary = "ĐANG XỬ LÝ ${event.index}/${event.total}: $label"
                )
            ).updateRow(event.task.rowId) {
                it.copy(
                    isDiscovering = true,
                    isRefreshing = false,
                    discoveryStatus = null,
                    inspectedDate = null,
                    inspectedDrawId = null,
                    reason = "Đang kiểm tra kỳ mới hoặc khoảng dữ liệu còn thiếu.",
                    sourceOutcomes = emptyMap(),
                    verificationSummary = null,
                    refreshCandidate = null,
                    lastRefreshStatus = "PLANNING"
                )
            }
        }

        is UpdateAllGamesEvent.PlanResolved -> state.updateRow(event.task.rowId) { current ->
            val date = event.plan.date
            if (date == null) {
                current.copy(
                    isDiscovering = false,
                    isRefreshing = false,
                    inspectedDate = event.plan.inspectedDate?.toString(),
                    reason = event.plan.reason,
                    refreshCandidate = null,
                    lastRefreshStatus = event.plan.status
                )
            } else {
                current.copy(
                    isDiscovering = true,
                    isRefreshing = false,
                    inspectedDate = date.toString(),
                    reason = "Chỉ kiểm tra ngày $date; không quét lại các ngày đã có dữ liệu.",
                    lastRefreshStatus = "DISCOVERING"
                )
            }
        }


        is UpdateAllGamesEvent.BackfillProgress -> {
            val label = "${event.task.displayName} · ${event.task.drawSlot}"
            val windowLabel = if (event.task.productId == "LOTTO_5_35") "180 NGÀY · ALL_SESSIONS" else "365 NGÀY"
            state.copy(
                updateAll = state.updateAll.copy(
                    currentSlotLabel = "$label · ${event.currentDate}",
                    summary = "BACKFILL LỊCH SỬ $windowLabel · ${event.index}/${event.total} · $label · ${event.currentDate}"
                )
            ).updateRow(event.task.rowId) {
                it.copy(
                    isDiscovering = true,
                    isRefreshing = false,
                    inspectedDate = event.currentDate.toString(),
                    reason = "Đang kiểm tra đúng kỳ quay ngày ${event.currentDate}; không thay bằng kết quả của ngày khác.",
                    lastRefreshStatus = "BACKFILLING"
                )
            }
        }

        is UpdateAllGamesEvent.VerificationStarted -> {
            val discovery = event.discovery
            val candidate = discovery.refreshCandidate
            state.updateRow(event.task.rowId) {
                it.copy(
                    isDiscovering = false,
                    isRefreshing = true,
                    discoveryStatus = discovery.status,
                    inspectedDate = discovery.inspectedDate?.toString(),
                    inspectedDrawId = candidate?.drawId,
                    reason = "Đã tìm thấy kỳ ${candidate?.drawId}; dùng lại bằng chứng vừa tải để xác minh và lưu, không tải nguồn lần hai.",
                    sourceOutcomes = discovery.sourceOutcomes.mapKeys { item -> item.key.name },
                    verificationSummary = discovery.report?.verification?.let { VerificationSummary.from(it) },
                    refreshCandidate = candidate,
                    lastRefreshStatus = "VERIFYING"
                )
            }
        }

        is UpdateAllGamesEvent.SessionCompleted -> {
            val outcome = event.outcome
            val discovery = outcome.discovery
            val report = outcome.refreshReport
            val plan = outcome.plan
            val status = when (outcome.disposition) {
                com.lotosi.app.data.UpdateAllGamesDisposition.SAVED -> "SAVED"
                com.lotosi.app.data.UpdateAllGamesDisposition.ALREADY_CURRENT -> "ALREADY_CURRENT"
                com.lotosi.app.data.UpdateAllGamesDisposition.PENDING -> "PENDING_RETRY_COOLDOWN"
                com.lotosi.app.data.UpdateAllGamesDisposition.CONFLICT -> "CONFLICT"
                com.lotosi.app.data.UpdateAllGamesDisposition.NO_DATA -> "NO_DATA"
                com.lotosi.app.data.UpdateAllGamesDisposition.FAILED -> "FAILED_RETRY_COOLDOWN"
            }
            val next = state.updateRow(event.task.rowId) {
                it.copy(
                    isDiscovering = false,
                    isRefreshing = false,
                    discoveryStatus = discovery?.status,
                    inspectedDate = discovery?.inspectedDate?.toString()
                        ?: plan?.date?.toString()
                        ?: plan?.inspectedDate?.toString(),
                    inspectedDrawId = report?.identity?.drawId
                        ?: discovery?.report?.candidateIdentities?.singleOrNull()?.drawId,
                    reason = outcome.summaryMessage
                        ?: report?.detail
                        ?: outcome.errorMessage
                        ?: discovery?.reason
                        ?: plan?.reason,
                    sourceOutcomes = (report?.sourceOutcomes ?: discovery?.sourceOutcomes.orEmpty())
                        .mapKeys { item -> item.key.name },
                    verificationSummary = report?.verification?.let { VerificationSummary.from(it) }
                        ?: discovery?.report?.verification?.let { VerificationSummary.from(it) },
                    refreshCandidate = null,
                    lastRefreshStatus = status
                )
            }
            next.copy(
                updateAll = next.updateAll.copy(
                    completedSlots = event.completedTasks,
                    summary = "ĐÃ XỬ LÝ ${event.completedTasks}/${event.totalTasks} PHIÊN · " +
                        "BACKFILL ${outcome.backfillProcessedCount}/${outcome.backfillTargetCount} · " +
                        "LƯU MỚI ${event.counts.saved} · ĐÃ CÓ SẴN ${event.counts.alreadyCurrent} · " +
                        "CHỜ ${event.counts.pending} · CHƯA CÔNG BỐ ${event.counts.noData} · " +
                        "MÂU THUẪN ${event.counts.conflicts} · LỖI ${event.counts.failed}"
                )
            )
        }

        is UpdateAllGamesEvent.RunCompleted -> {
            val summary = event.summary
            val counts = summary.counts
            state.copy(
                updateAll = state.updateAll.copy(
                    isRunning = false,
                    completedSlots = summary.completedTasks,
                    currentSlotLabel = null,
                    completedAt = formatEpochMillis(summary.finishedAt.toEpochMilli()),
                    summary = "HOÀN TẤT ${summary.completedTasks}/${summary.tasks.size} PHIÊN · " +
                        "LƯU MỚI ${counts.saved} · ĐÃ CÓ SẴN ${counts.alreadyCurrent} · " +
                        "CHỜ ${counts.pending} · CHƯA CÔNG BỐ ${counts.noData} · " +
                        "MÂU THUẪN ${counts.conflicts} · LỖI ${counts.failed} · " +
                        "CÒN BACKFILL ${summary.remainingBackfillDraws} NGÀY"
                )
            )
        }

        UpdateAllGamesEvent.AlreadyRunning -> state.copy(
            updateAll = state.updateAll.copy(
                isRunning = false,
                currentSlotLabel = null,
                summary = "ĐANG CÓ MỘT PHIÊN ĐỒNG BỘ KHÁC · TỪ CHỐI CHẠY TRÙNG."
            )
        )

        is UpdateAllGamesEvent.Rejected -> state.copy(
            updateAll = state.updateAll.copy(
                isRunning = false,
                currentSlotLabel = null,
                summary = event.reason
            )
        )
    }

    private fun DashboardUiState.updateRow(
        rowId: String,
        transform: (ProductRowUiState) -> ProductRowUiState
    ): DashboardUiState = copy(
        products = products.map { item ->
            if (item.rowId == rowId) transform(item) else item
        }
    )

    private fun formatEpochMillis(value: Long): String =
        Instant.ofEpochMilli(value).atZone(zoneId).format(DATE_TIME_FORMAT)

    private fun formatDrawDate(value: Long): String =
        Instant.ofEpochMilli(value).atZone(zoneId).format(DRAW_DATE_FORMAT)

    private fun formatBytes(value: Long): String = when {
        value < 1024L -> "$value B"
        value < 1024L * 1024L -> "%.1f KB".format(value / 1024.0)
        else -> "%.2f MB".format(value / (1024.0 * 1024.0))
    }

    private fun formatResult(payload: LotteryResultPayload): String = when (payload) {
        is LotteryResultPayload.NumberDraw ->
            payload.mainNumbers.joinToString(" - ") +
                (payload.specialNumber?.let { " | Bonus: $it" } ?: "")
        is LotteryResultPayload.ThreeDigitDraw ->
            payload.prizeGroups.toSortedMap().entries.joinToString(" · ") { (prize, values) ->
                "$prize: ${values.joinToString(",")}"
            }.take(320)
    }

    private companion object {
        val DATE_TIME_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")
        val DRAW_DATE_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("dd/MM/yyyy")
    }
}
