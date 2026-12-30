package com.lotosi.app.presentation

import java.io.InputStream
import java.io.OutputStream
import androidx.lifecycle.ViewModel
import com.lotosi.app.data.LOTOSIBackupCoordinator
import com.lotosi.app.data.LOTOSIBackupRestoreCoordinator
import com.lotosi.app.data.LOTOSIBackupArchiveSummary
import com.lotosi.app.data.LOTOSIBackupRestoreSummary
import androidx.lifecycle.viewModelScope
import com.lotosi.app.data.UpdateAllGamesEvent
import com.lotosi.app.data.UpdateAllGamesRunResult
import com.lotosi.app.data.UpdateAllGamesRunner
import com.lotosi.app.data.UpdateAllGamesRunProgressSource
import com.lotosi.app.domain.GetDashboardArchiveOverviewUseCase
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.BuildP9NeuralTrainingAuditReportUseCase
import com.lotosi.app.domain.LotteryDataPool
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.CanonicalPairOverlapCategory
import com.lotosi.app.domain.CanonicalPairwiseOverlapQuery
import com.lotosi.app.domain.CanonicalPairwiseOverlapQueryResult
import com.lotosi.app.domain.ReadCanonicalPairwiseOverlapHistoryUseCase
import com.lotosi.app.domain.ReadThreeDigitCandidateBankOosInventoryUseCase
import com.lotosi.app.domain.RunStoredThreeDigitCandidateBankOosUseCase
import com.lotosi.app.domain.ReadP6PairedReportInventoryUseCase
import com.lotosi.app.domain.InspectP6PairedTrackInventoryUseCase
import com.lotosi.app.domain.RunStoredP6PairedOosComparisonUseCase
import com.lotosi.app.domain.RunStoredP6PairedComparisonRequest
import com.lotosi.app.domain.P6PairedChampionChallengerPersistenceResult
import com.lotosi.app.domain.ReadThreeDigitCandidateBankOosReportInventoryUseCase
import com.lotosi.app.domain.CreateG3SessionCandidateBankUseCase
import com.lotosi.app.domain.FreezeG3CandidateBankSessionForecastsUseCase
import com.lotosi.app.domain.RequestG3SessionForecastUseCase
import com.lotosi.app.domain.G3ManualForecastRequestResult
import com.lotosi.app.domain.G3SessionBankDeclarationRequest
import com.lotosi.app.domain.G3SessionWorkflowResult
import com.lotosi.app.domain.ThreeDigitCandidateBankOosRunRequest
import com.lotosi.app.domain.ThreeDigitCandidateBankOosRunResult
import com.lotosi.app.domain.P6OosStatisticalDiagnosticsCalculator
import com.lotosi.app.domain.RunSixNumberShadowDiagnosticUseCase
import com.lotosi.app.domain.FreezeSixNumberShadowForecastUseCase
import com.lotosi.app.domain.EvaluateMaturedForecastReceiptsUseCase
import com.lotosi.app.domain.SixNumberShadowForecastFreezeResult
import com.lotosi.app.domain.SixNumberShadowDiagnosticRequest
import com.lotosi.app.domain.SixNumberShadowDiagnosticResult
import com.lotosi.app.domain.SixNumberShadowForecastTargetResolver
import com.lotosi.app.domain.SixNumberHeatBand
import com.lotosi.app.domain.RunLottoFiveThirtyFiveShadowDiagnosticUseCase
import com.lotosi.app.domain.LottoFiveThirtyFiveShadowDiagnosticRequest
import com.lotosi.app.domain.LottoFiveThirtyFiveShadowDiagnosticResult
import com.lotosi.app.domain.LottoFiveThirtyFiveShadowForecastTargetResolver
import com.lotosi.app.domain.FreezeLottoFiveThirtyFiveShadowForecastUseCase
import com.lotosi.app.domain.LottoFiveThirtyFiveShadowForecastFreezeResult
import com.lotosi.app.domain.InspectFeatureStoreInventoryUseCase
import com.lotosi.app.domain.SeedStandardFeatureCatalogsUseCase
import com.lotosi.app.domain.InspectFeedbackReplayDatasetUseCase
import com.lotosi.app.domain.AuditCanonicalHistoryCoverageUseCase
import com.lotosi.app.domain.PrepareAutomaticFeatureDatasetsUseCase
import com.lotosi.app.domain.LOTOSITime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Clock

class DashboardViewModel(
    getProductCatalog: GetProductCatalogUseCase,
    private val updateAllGamesRunner: UpdateAllGamesRunner,
    private val getDashboardArchiveOverview: GetDashboardArchiveOverviewUseCase,
    private val clock: Clock = LOTOSITime.systemClock(),
    private val readCanonicalPairwiseOverlapHistory: ReadCanonicalPairwiseOverlapHistoryUseCase? = null,
    private val buildP9NeuralTrainingAuditReport: BuildP9NeuralTrainingAuditReportUseCase? = null,
    private val backupCoordinator: LOTOSIBackupCoordinator? = null,
    private val backupRestoreCoordinator: LOTOSIBackupRestoreCoordinator? = null,
    private val readG3OosInventory: ReadThreeDigitCandidateBankOosInventoryUseCase? = null,
    private val runStoredG3OosUseCase: RunStoredThreeDigitCandidateBankOosUseCase? = null,
    private val readP6PairedReportInventory: ReadP6PairedReportInventoryUseCase? = null,
    private val readG3OosReportInventory: ReadThreeDigitCandidateBankOosReportInventoryUseCase? = null,
    private val createG3SessionCandidateBank: CreateG3SessionCandidateBankUseCase? = null,
    private val freezeG3CandidateBankForecasts: FreezeG3CandidateBankSessionForecastsUseCase? = null,
    private val runSixNumberShadowDiagnosticUseCase: RunSixNumberShadowDiagnosticUseCase? = null,
    private val inspectFeatureStoreInventoryUseCase: InspectFeatureStoreInventoryUseCase? = null,
    private val inspectFeedbackReplayDatasetUseCase: InspectFeedbackReplayDatasetUseCase? = null,
    private val seedStandardFeatureCatalogsUseCase: SeedStandardFeatureCatalogsUseCase? = null,
    private val freezeSixNumberShadowForecastUseCase: FreezeSixNumberShadowForecastUseCase? = null,
    private val evaluateMaturedForecastReceiptsUseCase: EvaluateMaturedForecastReceiptsUseCase? = null,
    private val inspectP6PairedTrackInventoryUseCase: InspectP6PairedTrackInventoryUseCase? = null,
    private val runStoredP6PairedOosComparisonUseCase: RunStoredP6PairedOosComparisonUseCase? = null,
    private val requestG3SessionForecastUseCase: RequestG3SessionForecastUseCase? = null,
    private val auditCanonicalHistoryCoverageUseCase: AuditCanonicalHistoryCoverageUseCase? = null,
    private val runLottoFiveThirtyFiveShadowDiagnosticUseCase: RunLottoFiveThirtyFiveShadowDiagnosticUseCase? = null,
    private val freezeLottoFiveThirtyFiveShadowForecastUseCase: FreezeLottoFiveThirtyFiveShadowForecastUseCase? = null,
    private val rawWebsiteCaptureInventory: com.lotosi.app.data.RawWebsiteCaptureInventory? = null,
    private val prepareAutomaticFeatureDatasetsUseCase: PrepareAutomaticFeatureDatasetsUseCase? = null
) : ViewModel() {
    private val stateReducer = DashboardUiStateReducer(getProductCatalog(), clock)
    private val _uiState = MutableStateFlow(stateReducer.initialState())
    private var maturedForecastEvaluationRunning = false
    val uiState: StateFlow<DashboardUiState> = _uiState

    init {
        (updateAllGamesRunner as? UpdateAllGamesRunProgressSource)?.let { progressSource ->
            viewModelScope.launch {
                var refreshedRunAt: java.time.Instant? = null
                progressSource.runProgress.collect { progress ->
                    if (progress.startedAt != null || progress.summary != "Chưa chạy cập nhật.") {
                        _uiState.value = stateReducer.updateAllProgress(_uiState.value, progress)
                        if (progress.completedAt != null && refreshedRunAt != progress.startedAt) {
                            refreshedRunAt = progress.startedAt
                            refreshArchive()
                        }
                    }
                }
            }
        }
        onEvent(DashboardUiEvent.RefreshArchive)
    }

    /** Exports an encrypted backup stream; the Activity owns only the password prompt and fixed file. */
    suspend fun exportBackup(destination: OutputStream, password: CharArray): LOTOSIBackupArchiveSummary =
        withContext(Dispatchers.IO) {
            requireNotNull(backupCoordinator) { "LOTOSI backup is not configured." }
                .exportTo(destination, password)
        }

    /** Restores an authenticated encrypted stream, then refreshes canonical archive state. */
    suspend fun restoreBackup(source: InputStream, password: CharArray): LOTOSIBackupRestoreSummary {
        val restored = withContext(Dispatchers.IO) {
            requireNotNull(backupRestoreCoordinator) { "LOTOSI restore is not configured." }
                .restoreFrom(source, password)
        }
        onEvent(DashboardUiEvent.RefreshArchive)
        return restored
    }

    /** Single UI entry point: the ViewModel observes state and dispatches explicit UI events. */
    fun onEvent(event: DashboardUiEvent) {
        when (event) {
            DashboardUiEvent.RefreshArchive -> refreshArchive()
            DashboardUiEvent.UpdateAllGames -> updateAllGames()
            DashboardUiEvent.AnalyzePairwiseOverlap -> analyzePairwiseOverlap()
            DashboardUiEvent.AuditNeuralTraining -> auditNeuralTraining()
            DashboardUiEvent.AuditFeatureStore -> auditFeatureStore()
            DashboardUiEvent.InspectFeedbackReplayDataset -> inspectFeedbackReplayDataset()
            DashboardUiEvent.AuditCanonicalHistoryCoverage -> auditCanonicalHistoryCoverage()
            DashboardUiEvent.AuditRawWebsiteCaptureInventory -> auditRawWebsiteCaptureInventory()
            is DashboardUiEvent.RequestForecast ->
                requestForecast(event.productId, event.drawSlot)
            is DashboardUiEvent.RequestLottoForecast ->
                requestLottoFiveThirtyFiveForecast(event.drawSlot)
            is DashboardUiEvent.RequestG3Forecast ->
                requestG3Forecast(event.productId, event.scope)
            is DashboardUiEvent.DeclareG3CandidateBank -> declareG3CandidateBank(event)
            is DashboardUiEvent.FreezeG3Forecasts -> runG3SessionWorkflow(
                "ĐÓNG BĂNG FORECAST G3",
                freezeG3CandidateBankForecasts?.let { useCase -> { useCase.execute(event.bankId) } }
            )
            is DashboardUiEvent.RunStoredG3Oos -> runStoredG3Oos(event.bankId, event.evaluationVersion)
            is DashboardUiEvent.RunP6PairedComparison ->
                runP6PairedComparison(event.championSelectionId, event.challengerSelectionIds)
        }
    }

    private fun requestForecast(productId: String, drawSlot: String) {
        if (_uiState.value.sixNumberShadow.isRunning) return
        val useCase = runSixNumberShadowDiagnosticUseCase
        if (useCase == null) {
            _uiState.value = _uiState.value.copy(
                sixNumberShadow = SixNumberShadowUiState(
                    productId = productId,
                    error = "G2 six-number SHADOW service is not configured."
                )
            )
            return
        }
        val requestedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS)
        val target = SixNumberShadowForecastTargetResolver.resolve(productId, drawSlot, requestedAt)
        if (target == null) {
            _uiState.value = _uiState.value.copy(
                sixNumberShadow = SixNumberShadowUiState(
                    productId = productId,
                    productName = LotteryProduct.entries.singleOrNull { it.productId == productId }?.displayName,
                    error = "Không thể khóa đúng sản phẩm/phiên/kỳ quay kế tiếp tại thời điểm yêu cầu."
                )
            )
            return
        }
        _uiState.value = _uiState.value.copy(
            sixNumberShadow = SixNumberShadowUiState(
                isRunning = true,
                productId = productId,
                productName = LotteryProduct.entries.singleOrNull { it.productId == productId }?.displayName,
                forecastTargetDate = target.targetDrawDate.toString(),
                forecastTargetSlot = target.drawSlot,
                forecastTargetDrawAt = target.targetDrawAt.toString()
            )
        )
        viewModelScope.launch {
            try {
                val resultAndFreeze = withContext(Dispatchers.IO) {
                    val result = useCase.execute(
                        SixNumberShadowDiagnosticRequest(
                            productId = productId,
                            cutoffAt = requestedAt,
                            drawSlot = drawSlot
                        )
                    )
                    val freeze = if (result is SixNumberShadowDiagnosticResult.COMPLETED) {
                        val forecastCreatedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS)
                        freezeSixNumberShadowForecastUseCase?.execute(result, forecastCreatedAt, target)
                    } else null
                    result to freeze
                }
                val result = resultAndFreeze.first
                val freezeResult = resultAndFreeze.second
                _uiState.value = when (result) {
                    is SixNumberShadowDiagnosticResult.COMPLETED -> {
                        val product = LotteryProduct.entries.single { it.productId == productId }
                        _uiState.value.copy(
                            sixNumberShadow = SixNumberShadowUiState(
                                productId = productId,
                                productName = product.displayName,
                                predictorVersion = result.output.predictorVersion,
                                snapshotId = result.snapshotId,
                                historyFingerprint = result.historyFingerprint,
                                inputCutoffAt = result.output.inputCutoffAt.toString(),
                                trainingDrawCount = result.output.trainingDrawCount,
                                rankedNumbers = result.output.rankedNumbers().take(7).map {
                                    SixNumberShadowRankUiState(it.number, it.score)
                                },
                                selectorVersion = result.ticketSelection.strategyVersion,
                                randomSeed = result.ticketSelection.randomSeed,
                                hotCandidateCount = result.ticketSelection.candidateProfiles.count {
                                    it.heatBand == SixNumberHeatBand.HOT
                                },
                                neutralCandidateCount = result.ticketSelection.candidateProfiles.count {
                                    it.heatBand == SixNumberHeatBand.NEUTRAL
                                },
                                coldCandidateCount = result.ticketSelection.candidateProfiles.count {
                                    it.heatBand == SixNumberHeatBand.COLD
                                },
                                weightedTickets = result.ticketSelection.tickets.mapIndexed { index, ticket ->
                                    SixNumberShadowTicketUiState(
                                        ticketIndex = index + 1,
                                        numbers = ticket.profiles.map {
                                            SixNumberShadowTicketNumberUiState(
                                                number = it.number,
                                                heatBand = it.heatBand.name,
                                                modelScore = it.modelScore
                                            )
                                        },
                                        totalModelScore = ticket.totalModelScore,
                                        hotCount = ticket.hotCount,
                                        neutralCount = ticket.neutralCount,
                                        coldCount = ticket.coldCount
                                    )
                                },
                                forecastRunId = when (freezeResult) {
                                    is SixNumberShadowForecastFreezeResult.FROZEN -> freezeResult.receipt.forecastRunId
                                    is SixNumberShadowForecastFreezeResult.ALREADY_FROZEN -> freezeResult.receipt.forecastRunId
                                    else -> null
                                },
                                forecastReceiptSha256 = when (freezeResult) {
                                    is SixNumberShadowForecastFreezeResult.FROZEN -> freezeResult.receipt.receiptSha256
                                    is SixNumberShadowForecastFreezeResult.ALREADY_FROZEN -> freezeResult.receipt.receiptSha256
                                    else -> null
                                },
                                forecastTargetDate = target.targetDrawDate.toString(),
                                forecastTargetSlot = target.drawSlot,
                                forecastTargetDrawAt = target.targetDrawAt.toString(),
                                forecastStatus = when (freezeResult) {
                                    is SixNumberShadowForecastFreezeResult.FROZEN -> "FROZEN_SHADOW"
                                    is SixNumberShadowForecastFreezeResult.ALREADY_FROZEN -> "ALREADY_FROZEN"
                                    is SixNumberShadowForecastFreezeResult.REJECTED -> "REJECTED"
                                    null -> "FREEZE_NOT_CONFIGURED"
                                },
                                forecastError = when (freezeResult) {
                                    is SixNumberShadowForecastFreezeResult.REJECTED -> freezeResult.reason
                                    null -> "P5 G2 Forecast Freeze chưa được cấu hình."
                                    else -> null
                                }
                            )
                        )
                    }
                    is SixNumberShadowDiagnosticResult.REJECTED ->
                        _uiState.value.copy(
                            sixNumberShadow = SixNumberShadowUiState(
                                productId = productId,
                                productName = LotteryProduct.entries.singleOrNull {
                                    it.productId == productId
                                }?.displayName,
                                forecastTargetDate = target.targetDrawDate.toString(),
                                forecastTargetSlot = target.drawSlot,
                                forecastTargetDrawAt = target.targetDrawAt.toString(),
                                error = result.reason
                            )
                        )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(
                    sixNumberShadow = SixNumberShadowUiState(
                        productId = productId,
                        productName = LotteryProduct.entries.singleOrNull {
                            it.productId == productId
                        }?.displayName,
                        forecastTargetDate = target.targetDrawDate.toString(),
                        forecastTargetSlot = target.drawSlot,
                        forecastTargetDrawAt = target.targetDrawAt.toString(),
                        error = error.message ?: error.javaClass.simpleName
                    )
                )
            }
        }
    }

    private fun requestLottoFiveThirtyFiveForecast(drawSlot: String) {
        if (_uiState.value.lottoFiveThirtyFiveShadow.isRunning) return
        val useCase = runLottoFiveThirtyFiveShadowDiagnosticUseCase
        if (useCase == null) {
            _uiState.value = _uiState.value.copy(
                lottoFiveThirtyFiveShadow = LottoFiveThirtyFiveShadowUiState(
                    error = "LOTTO 5/35 SHADOW service is not configured."
                )
            )
            return
        }
        val requestedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS)
        val target = LottoFiveThirtyFiveShadowForecastTargetResolver.resolve(drawSlot, requestedAt)
        if (target == null) {
            _uiState.value = _uiState.value.copy(
                lottoFiveThirtyFiveShadow = LottoFiveThirtyFiveShadowUiState(
                    targetSlot = drawSlot,
                    error = "Không thể khóa đúng kỳ LOTTO 5/35 kế tiếp tại thời điểm yêu cầu."
                )
            )
            return
        }

        _uiState.value = _uiState.value.copy(
            lottoFiveThirtyFiveShadow = LottoFiveThirtyFiveShadowUiState(
                isRunning = true,
                targetDate = target.targetDrawDate.toString(),
                targetSlot = target.drawSlot,
                targetDrawAt = target.targetDrawAt.toString()
            )
        )
        viewModelScope.launch {
            try {
                val resultAndFreeze = withContext(Dispatchers.IO) {
                    val result = useCase.execute(
                        LottoFiveThirtyFiveShadowDiagnosticRequest(
                            cutoffAt = requestedAt,
                            targetDrawSlot = drawSlot,
                            ticketCount = 5
                        )
                    )
                    val freeze = if (result is LottoFiveThirtyFiveShadowDiagnosticResult.COMPLETED) {
                        val forecastCreatedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS)
                        freezeLottoFiveThirtyFiveShadowForecastUseCase?.execute(
                            result, forecastCreatedAt, target
                        )
                    } else null
                    result to freeze
                }
                val result = resultAndFreeze.first
                val freezeResult = resultAndFreeze.second
                _uiState.value = when (result) {
                    is LottoFiveThirtyFiveShadowDiagnosticResult.COMPLETED -> {
                        val output = result.output
                        val selection = result.ticketSelection
                        _uiState.value.copy(
                            lottoFiveThirtyFiveShadow = LottoFiveThirtyFiveShadowUiState(
                                predictorVersion = output.predictorVersion,
                                snapshotId = result.snapshotId,
                                historyFingerprint = result.historyFingerprint,
                                inputCutoffAt = output.inputCutoffAt.toString(),
                                trainingDrawCount = output.trainingDrawCount,
                                targetDate = target.targetDrawDate.toString(),
                                targetSlot = target.drawSlot,
                                targetDrawAt = target.targetDrawAt.toString(),
                                mainRankedNumbers = output.rankedMainNumbers().take(10).map {
                                    SixNumberShadowRankUiState(it.number, it.score)
                                },
                                bonusRankedNumbers = output.rankedBonusNumbers().take(8).map {
                                    SixNumberShadowRankUiState(it.number, it.score)
                                },
                                tickets = selection.tickets.mapIndexed { index, ticket ->
                                    LottoFiveThirtyFiveShadowTicketUiState(
                                        ticketIndex = index + 1,
                                        mainNumbers = ticket.mainProfiles.map {
                                            SixNumberShadowTicketNumberUiState(
                                                number = it.number,
                                                heatBand = it.heatBand.name,
                                                modelScore = it.modelScore
                                            )
                                        },
                                        bonusNumber = ticket.bonusNumber,
                                        bonusScore = ticket.bonusScore,
                                        mainModelScore = ticket.mainModelScore,
                                        hotCount = ticket.hotCount,
                                        neutralCount = ticket.neutralCount,
                                        coldCount = ticket.coldCount
                                    )
                                },
                                randomSeed = selection.randomSeed,
                                selectorVersion = selection.strategyVersion,
                                forecastRunId = when (freezeResult) {
                                    is LottoFiveThirtyFiveShadowForecastFreezeResult.FROZEN ->
                                        freezeResult.receipt.forecastRunId
                                    is LottoFiveThirtyFiveShadowForecastFreezeResult.ALREADY_FROZEN ->
                                        freezeResult.receipt.forecastRunId
                                    else -> null
                                },
                                forecastReceiptSha256 = when (freezeResult) {
                                    is LottoFiveThirtyFiveShadowForecastFreezeResult.FROZEN ->
                                        freezeResult.receipt.receiptSha256
                                    is LottoFiveThirtyFiveShadowForecastFreezeResult.ALREADY_FROZEN ->
                                        freezeResult.receipt.receiptSha256
                                    else -> null
                                },
                                forecastStatus = when (freezeResult) {
                                    is LottoFiveThirtyFiveShadowForecastFreezeResult.FROZEN -> "FROZEN_SHADOW"
                                    is LottoFiveThirtyFiveShadowForecastFreezeResult.ALREADY_FROZEN -> "ALREADY_FROZEN"
                                    is LottoFiveThirtyFiveShadowForecastFreezeResult.REJECTED -> "REJECTED"
                                    null -> "FREEZE_NOT_CONFIGURED"
                                },
                                forecastError = when (freezeResult) {
                                    is LottoFiveThirtyFiveShadowForecastFreezeResult.REJECTED ->
                                        freezeResult.reason
                                    null -> "LOTTO 5/35 Forecast Freeze chưa được cấu hình."
                                    else -> null
                                }
                            )
                        )
                    }
                    is LottoFiveThirtyFiveShadowDiagnosticResult.REJECTED ->
                        _uiState.value.copy(
                            lottoFiveThirtyFiveShadow = LottoFiveThirtyFiveShadowUiState(
                                targetDate = target.targetDrawDate.toString(),
                                targetSlot = target.drawSlot,
                                targetDrawAt = target.targetDrawAt.toString(),
                                error = result.reason
                            )
                        )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(
                    lottoFiveThirtyFiveShadow = LottoFiveThirtyFiveShadowUiState(
                        targetDate = target.targetDrawDate.toString(),
                        targetSlot = target.drawSlot,
                        targetDrawAt = target.targetDrawAt.toString(),
                        error = error.message ?: error.javaClass.simpleName
                    )
                )
            }
        }
    }

    private fun refreshArchive() {
        _uiState.value = stateReducer.archiveLoading(_uiState.value)
        reconcileMaturedForecastReceipts()
        refreshG3OosInventory()
        refreshG3OosReportInventory()
        refreshP6PairedReportInventory()
        refreshP6PairedTrackInventory()
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    getDashboardArchiveOverview.execute()
                }
            }
            _uiState.value = result.fold(
                onSuccess = { overview ->
                    stateReducer.archiveLoaded(_uiState.value, overview)
                },
                onFailure = { error ->
                    stateReducer.archiveFailed(_uiState.value, error)
                }
            )
        }
    }

    /**
     * P6: score only matured immutable Forecast Receipts against exact canonical TRUE draws.
     * The existing read-only Feedback Replay projection is refreshed afterward.
     */
    private fun reconcileMaturedForecastReceipts() {
        if (maturedForecastEvaluationRunning) return
        val useCase = evaluateMaturedForecastReceiptsUseCase ?: return
        maturedForecastEvaluationRunning = true
        viewModelScope.launch {
            try {
                val summary = withContext(Dispatchers.IO) {
                    useCase.execute(clock.instant().truncatedTo(ChronoUnit.MILLIS))
                }
                _uiState.value = _uiState.value.copy(
                    feedbackReplayDataset = _uiState.value.feedbackReplayDataset.copy(
                        evaluationReconciliationStatus = summary.toDisplayText(),
                        evaluationReconciliationHealthy = summary.isHealthy
                    )
                )
                inspectFeedbackReplayDataset()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val failed = stateReducer.feedbackReplayFailed(_uiState.value, error)
                _uiState.value = failed.copy(
                    feedbackReplayDataset = failed.feedbackReplayDataset.copy(
                        evaluationReconciliationStatus =
                            "P6 RECONCILIATION ERROR: " +
                                (error.message ?: error.javaClass.simpleName),
                        evaluationReconciliationHealthy = false
                    )
                )
            } finally {
                maturedForecastEvaluationRunning = false
            }
        }
    }

    /** Reads immutable G3 OOS reports only; never reruns OOS or mutates a report. */
    private fun refreshG3OosReportInventory() {
        val useCase = readG3OosReportInventory
        if (useCase == null) {
            _uiState.value = stateReducer.g3OosReportInventoryFailed(
                _uiState.value,
                IllegalStateException("G3 OOS report inventory is not configured.")
            )
            return
        }
        _uiState.value = stateReducer.g3OosReportInventoryLoading(_uiState.value)
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { useCase.execute() }
            }
            _uiState.value = result.fold(
                onSuccess = { inventory ->
                    stateReducer.g3OosReportInventoryLoaded(_uiState.value, inventory)
                },
                onFailure = { error ->
                    stateReducer.g3OosReportInventoryFailed(_uiState.value, error)
                }
            )
        }
    }


    /** Read-only P6 inventory; no model roles are assigned and no journal is mutated. */
    private fun refreshP6PairedTrackInventory() {
        val useCase = inspectP6PairedTrackInventoryUseCase
        if (useCase == null) {
            _uiState.value = stateReducer.p6PairedTrackInventoryFailed(
                _uiState.value,
                IllegalStateException("P6 paired track inventory is not configured.")
            )
            return
        }
        _uiState.value = stateReducer.p6PairedTrackInventoryLoading(_uiState.value)
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { useCase.execute() }
            }
            _uiState.value = result.fold(
                onSuccess = { inventory ->
                    stateReducer.p6PairedTrackInventoryLoaded(_uiState.value, inventory)
                },
                onFailure = { error ->
                    stateReducer.p6PairedTrackInventoryFailed(_uiState.value, error)
                }
            )
        }
    }

    /** Explicit selection only; the domain layer reloads and validates every persisted receipt. */
    private fun runP6PairedComparison(championSelectionId: String, challengerSelectionIds: List<String>) {
        if (_uiState.value.p6PairedTracks.isComparisonRunning) return
        val useCase = runStoredP6PairedOosComparisonUseCase
        if (useCase == null) {
            _uiState.value = _uiState.value.copy(
                p6PairedTracks = _uiState.value.p6PairedTracks.copy(
                    isComparisonRunning = false,
                    comparisonMessage = "P6 paired runner is not configured."
                )
            )
            return
        }
        _uiState.value = _uiState.value.copy(
            p6PairedTracks = _uiState.value.p6PairedTracks.copy(
                isComparisonRunning = true,
                comparisonMessage = "ĐANG KIỂM TRA VÀ SO SÁNH PAIRED TRACKS..."
            )
        )
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    useCase.execute(
                        RunStoredP6PairedComparisonRequest(
                            championSelectionId = championSelectionId,
                            challengerSelectionIds = challengerSelectionIds,
                            evaluatedAt = clock.instant()
                        )
                    )
                }
                val message = when (result) {
                    is P6PairedChampionChallengerPersistenceResult.COMPLETED -> {
                        val report = result.report
                        "ĐÃ LƯU P6 PAIRED REPORT · " + report.reportId + " · " +
                            (report.results.firstOrNull()?.drawCount ?: 0) + " target · " +
                            report.certificationStatus
                    }
                    is P6PairedChampionChallengerPersistenceResult.REJECTED ->
                        "P6 PAIRED BỊ TỪ CHỐI: " + result.reason
                }
                _uiState.value = _uiState.value.copy(
                    p6PairedTracks = _uiState.value.p6PairedTracks.copy(
                        isComparisonRunning = false,
                        comparisonMessage = message
                    )
                )
                refreshP6PairedReportInventory()
                refreshP6PairedTrackInventory()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(
                    p6PairedTracks = _uiState.value.p6PairedTracks.copy(
                        isComparisonRunning = false,
                        comparisonMessage = "P6 PAIRED ERROR: " +
                            (error.message ?: error.javaClass.simpleName)
                    )
                )
            }
        }
    }
    /** Reads immutable P6 reports only; does not execute a comparison or mutate a journal. */
    private fun refreshP6PairedReportInventory() {
        val useCase = readP6PairedReportInventory
        if (useCase == null) {
            _uiState.value = stateReducer.p6PairedReportInventoryFailed(
                _uiState.value,
                IllegalStateException("P6 paired report inventory is not configured.")
            )
            return
        }
        _uiState.value = stateReducer.p6PairedReportInventoryLoading(_uiState.value)
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { useCase.execute() }
            }
            _uiState.value = result.fold(
                onSuccess = { inventory ->
                    stateReducer.p6PairedReportInventoryLoaded(_uiState.value, inventory)
                },
                onFailure = { error ->
                    stateReducer.p6PairedReportInventoryFailed(_uiState.value, error)
                }
            )
        }
    }

    /** Reads immutable G3 journals only; this does not start OOS or change stored data. */
    private fun refreshG3OosInventory() {
        val useCase = readG3OosInventory
        if (useCase == null) {
            _uiState.value = stateReducer.g3OosInventoryFailed(
                _uiState.value,
                IllegalStateException("G3 OOS receipt inventory is not configured.")
            )
            return
        }
        _uiState.value = stateReducer.g3OosInventoryLoading(_uiState.value)
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { useCase.execute() }
            }
            _uiState.value = result.fold(
                onSuccess = { inventory ->
                    stateReducer.g3OosInventoryLoaded(_uiState.value, inventory)
                },
                onFailure = { error ->
                    stateReducer.g3OosInventoryFailed(_uiState.value, error)
                }
            )
        }
    }

    private fun requestG3Forecast(
        productId: String,
        scope: com.lotosi.app.domain.ThreeDigitTopTenForecastScope
    ) {
        if (_uiState.value.g3WorkflowRunning) return
        val useCase = requestG3SessionForecastUseCase
        if (useCase == null) {
            _uiState.value = _uiState.value.copy(
                g3WorkflowRunning = false,
                g3WorkflowMessage = "G3 manual Forecast request chưa được cấu hình."
            )
            return
        }
        _uiState.value = _uiState.value.copy(
            g3WorkflowRunning = true,
            g3WorkflowMessage = "ĐANG KHÓA TARGET VÀ ĐÓNG BĂNG G3 SHADOW FORECAST..."
        )
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    useCase.execute(productId, scope)
                }
                val bankId = when (result) {
                    is G3ManualForecastRequestResult.FROZEN -> result.bankId
                    is G3ManualForecastRequestResult.REJECTED -> result.bankId
                }
                val message = when (result) {
                    is G3ManualForecastRequestResult.FROZEN -> {
                        val target = result.target
                        val zone = LOTOSITime.zoneId
                        val windowStart = target.publicationWindowStartAt.atZone(zone).toLocalTime()
                        val windowEnd = target.publicationWindowEndAt.atZone(zone).toLocalTime()
                        "ĐÃ ĐÓNG BĂNG G3 SHADOW · ${target.sessionKey.productId} · " +
                            "${target.sessionKey.targetLocalDate} · ${target.sessionKey.drawSlot} · " +
                            "CỬA SỔ ${windowStart}–${windowEnd} · BANK ${result.bankId.take(12)}…\n" +
                            result.summary.toDisplayText()
                    }
                    is G3ManualForecastRequestResult.REJECTED -> {
                        val targetLabel = result.target?.let {
                            "TARGET ${it.sessionKey.targetLocalDate} · ${it.sessionKey.drawSlot} · "
                        }.orEmpty()
                        targetLabel + "G3 FORECAST BỊ TỪ CHỐI: ${result.reason}" +
                            (result.bankId?.let { " · BANK ${it.take(12)}…" } ?: "")
                    }
                }
                _uiState.value = _uiState.value.copy(
                    g3WorkflowRunning = false,
                    g3WorkflowMessage = message
                )
                if (bankId != null) refreshArchive()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(
                    g3WorkflowRunning = false,
                    g3WorkflowMessage = "G3 MANUAL FORECAST LỖI: ${error.message ?: error.javaClass.simpleName}"
                )
            }
        }
    }

    private fun declareG3CandidateBank(event: DashboardUiEvent.DeclareG3CandidateBank) {
        if (_uiState.value.g3WorkflowRunning) return
        val useCase = createG3SessionCandidateBank
        if (useCase == null) {
            _uiState.value = _uiState.value.copy(
                g3WorkflowRunning = false,
                g3WorkflowMessage = "Create G3 Candidate Bank use case chưa được cấu hình."
            )
            return
        }
        _uiState.value = _uiState.value.copy(
            g3WorkflowRunning = true,
            g3WorkflowMessage = "ĐANG KHAI BÁO CANDIDATE BANK V2..."
        )
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    useCase.execute(
                        G3SessionBankDeclarationRequest(
                            productId = event.productId,
                            scope = event.scope,
                            startDate = event.startDate,
                            endDate = event.endDate
                        )
                    )
                }
                val message = when (result) {
                    is com.lotosi.app.domain.ThreeDigitCandidateBankCreateResult.CREATED ->
                        "ĐÃ KHAI BÁO BANK V2 · ${result.bank.expectedTargetSessions.size} phiên · ID ${result.bank.bankId}"
                    is com.lotosi.app.domain.ThreeDigitCandidateBankCreateResult.REJECTED ->
                        "KHÔNG KHAI BÁO BANK: ${result.reason}"
                }
                _uiState.value = _uiState.value.copy(
                    g3WorkflowRunning = false,
                    g3WorkflowMessage = message
                )
                if (result is com.lotosi.app.domain.ThreeDigitCandidateBankCreateResult.CREATED) {
                    refreshArchive()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(
                    g3WorkflowRunning = false,
                    g3WorkflowMessage = "KHAI BÁO BANK THẤT BẠI: ${error.message ?: error.javaClass.simpleName}"
                )
            }
        }
    }

    private fun runG3SessionWorkflow(
        label: String,
        action: (() -> G3SessionWorkflowResult)?
    ) {
        if (_uiState.value.g3WorkflowRunning) return
        if (action == null) {
            _uiState.value = _uiState.value.copy(
                g3WorkflowRunning = false,
                g3WorkflowMessage = "$label: use case chưa được cấu hình."
            )
            return
        }
        _uiState.value = _uiState.value.copy(
            g3WorkflowRunning = true,
            g3WorkflowMessage = "$label · ĐANG XỬ LÝ..."
        )
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { action() }
                val message = when (result) {
                    is G3SessionWorkflowResult.COMPLETED -> result.summary.toDisplayText()
                    is G3SessionWorkflowResult.REJECTED -> "$label · TỪ CHỐI: ${result.reason}"
                }
                _uiState.value = _uiState.value.copy(
                    g3WorkflowRunning = false,
                    g3WorkflowMessage = message
                )
                refreshArchive()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(
                    g3WorkflowRunning = false,
                    g3WorkflowMessage = "$label · LỖI: ${error.message ?: error.javaClass.simpleName}"
                )
            }
        }
    }

    /** Runs only when the current read-only inventory shows exact receipt coverage.
     * The domain runner independently reloads and validates immutable journals before writing.
     */
    private fun runStoredG3Oos(bankId: String, evaluationVersion: String) {
        if (_uiState.value.g3OosRun.isRunning) return
        val bank = _uiState.value.g3OosInventory.banks.singleOrNull { it.bankId == bankId }
        val eligibleVersion = bank?.evaluationVersions?.singleOrNull {
            it.evaluationVersion == evaluationVersion && it.isComplete
        }
        if (bank == null || !bank.isReadyForOos || eligibleVersion == null || evaluationVersion.isBlank()) {
            _uiState.value = stateReducer.g3OosRunRejected(
                _uiState.value, bankId, evaluationVersion,
                "Candidate Bank hoặc Evaluation version không còn đủ điều kiện theo kiểm kê hiện tại."
            )
            return
        }
        val useCase = runStoredG3OosUseCase
        if (useCase == null) {
            _uiState.value = stateReducer.g3OosRunRejected(
                _uiState.value, bankId, evaluationVersion,
                "Stored OOS runner chưa được cấu hình."
            )
            return
        }

        _uiState.value = stateReducer.g3OosRunStarted(_uiState.value, bankId, evaluationVersion)
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    useCase.execute(
                        ThreeDigitCandidateBankOosRunRequest(
                            bankId = bankId,
                            evaluatedAt = clock.instant(),
                            evaluationVersion = evaluationVersion,
                            deterministicSeed = deterministicG3OosSeed(bankId, evaluationVersion),
                            bootstrapIterations = P6OosStatisticalDiagnosticsCalculator.DEFAULT_BOOTSTRAP_ITERATIONS
                        )
                    )
                }
                _uiState.value = when (result) {
                    is ThreeDigitCandidateBankOosRunResult.COMPLETED ->
                        stateReducer.g3OosRunCompleted(_uiState.value, result)
                    is ThreeDigitCandidateBankOosRunResult.REJECTED ->
                        stateReducer.g3OosRunRejected(_uiState.value, bankId, evaluationVersion, result.reason)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.value = stateReducer.g3OosRunRejected(
                    _uiState.value, bankId, evaluationVersion,
                    error.message ?: error.javaClass.simpleName
                )
            }
        }
    }

    private fun deterministicG3OosSeed(bankId: String, evaluationVersion: String): Long {
        val input = (bankId + "\n" + evaluationVersion).toByteArray(Charsets.UTF_8)
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(input)
        var seed = 0L
        for (index in 0 until java.lang.Long.BYTES) {
            seed = (seed shl 8) or (digest[index].toLong() and 0xffL)
        }
        return seed
    }

    private fun analyzePairwiseOverlap() {
        if (_uiState.value.pairwiseOverlap.isLoading) return
        val useCase = readCanonicalPairwiseOverlapHistory
        if (useCase == null) {
            _uiState.value = stateReducer.pairwiseFailed(
                _uiState.value,
                IllegalStateException("Pairwise history analysis is not configured.")
            )
            return
        }

        _uiState.value = stateReducer.pairwiseLoading(_uiState.value)
        viewModelScope.launch {
            try {
                val analysis = withContext(Dispatchers.IO) {
                    val summaries = mutableListOf<PairwiseOverlapProductUiState>()
                    val pairsByProduct = linkedMapOf<String, List<PairwiseOverlapPairUiState>>()
                    LotteryDataPool.entries.filter { it.abcEnabled }.forEach { pool ->
                        val productId = pool.supportedProductIds.single()
                        val product = LotteryProduct.entries.single { it.productId == productId }
                        when (val result = useCase.execute(CanonicalPairwiseOverlapQuery(pool.poolId))) {
                            is CanonicalPairwiseOverlapQueryResult.Success -> {
                                val counts = result.countsByCategory
                                summaries += PairwiseOverlapProductUiState(
                                    productId = productId,
                                    displayName = product.displayName,
                                    aCount = counts[CanonicalPairOverlapCategory.A] ?: 0,
                                    bCount = counts[CanonicalPairOverlapCategory.B] ?: 0,
                                    cCount = counts[CanonicalPairOverlapCategory.C] ?: 0,
                                    specialSixCount = if (
                                        productId == LotteryProduct.MEGA_6_45.productId ||
                                        productId == LotteryProduct.POWER_6_55.productId
                                    ) counts[CanonicalPairOverlapCategory.SPECIAL_SIX] ?: 0 else null,
                                    classifiedPairCount = result.pairs.size
                                )
                                pairsByProduct[productId] = result.pairs.map { pair ->
                                    PairwiseOverlapPairUiState(
                                        firstDrawId = pair.firstIdentity.drawId,
                                        firstDrawSlot = pair.firstIdentity.drawSlot,
                                        firstDrawAtEpochMs = pair.firstIdentity.drawAt.toEpochMilli(),
                                        secondDrawId = pair.secondIdentity.drawId,
                                        secondDrawSlot = pair.secondIdentity.drawSlot,
                                        secondDrawAtEpochMs = pair.secondIdentity.drawAt.toEpochMilli(),
                                        matchingNumbers = pair.matchingNumbers.sorted(),
                                        matchingNumberCount = pair.matchingNumberCount,
                                        category = pair.category.name
                                    )
                                }
                            }
                            is CanonicalPairwiseOverlapQueryResult.Rejected ->
                                throw IllegalStateException(product.displayName + ": " + result.reason)
                        }
                    }
                    summaries to pairsByProduct
                }
                _uiState.value = stateReducer.pairwiseLoaded(
                    _uiState.value,
                    analysis.first,
                    analysis.second
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.value = stateReducer.pairwiseFailed(_uiState.value, error)
            }
        }
    }

    private fun auditFeatureStore() {
        if (_uiState.value.featureStoreInventory.isLoading) return
        val useCase = inspectFeatureStoreInventoryUseCase
        if (useCase == null) {
            _uiState.value = stateReducer.featureStoreInventoryFailed(
                _uiState.value,
                IllegalStateException("P3 Feature Store inventory is not configured.")
            )
            return
        }
        _uiState.value = stateReducer.featureStoreInventoryLoading(_uiState.value)
        viewModelScope.launch {
            try {
                val report = withContext(Dispatchers.IO) {
                    seedStandardFeatureCatalogsUseCase?.execute()?.let { seeded ->
                        check(seeded.rejections.isEmpty()) {
                            "P3 catalog bootstrap rejected: " + seeded.rejections.joinToString("; ") {
                                it.productId + "/" + it.featureScope + ": " + it.reason
                            }
                        }
                    }
                    useCase.execute()
                }
                _uiState.value = stateReducer.featureStoreInventoryLoaded(_uiState.value, report)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.value = stateReducer.featureStoreInventoryFailed(_uiState.value, error)
            }
        }
    }

    /**
     * Re-parses persisted UNPARSED captures offline. This audit never requests
     * a provider, appends evidence, or writes Canonical History.
     */
    private fun auditRawWebsiteCaptureInventory() {
        if (_uiState.value.rawWebsiteCaptureInventory.isLoading) return
        val inventory = rawWebsiteCaptureInventory
        if (inventory == null) {
            _uiState.value = _uiState.value.copy(
                rawWebsiteCaptureInventory = _uiState.value.rawWebsiteCaptureInventory.copy(
                    isLoading = false,
                    error = "Raw Website Capture Inventory is not configured."
                )
            )
            return
        }
        _uiState.value = _uiState.value.copy(
            rawWebsiteCaptureInventory = _uiState.value.rawWebsiteCaptureInventory.copy(
                isLoading = true,
                error = null
            )
        )
        viewModelScope.launch {
            try {
                val report = withContext(Dispatchers.IO) { inventory.inspect() }
                val productNames = LotteryProduct.entries.associate {
                    it.productId to it.displayName
                }
                fun sourceLabel(sourceName: String): String = when (sourceName) {
                    "XSKT_COM_VN" -> "XSKT"
                    "MINH_CHINH" -> "Minh Chính"
                    "MINH_NGOC_NET_VN" -> "Minh Ngọc"
                    else -> sourceName
                }
                _uiState.value = _uiState.value.copy(
                    rawWebsiteCaptureInventory = RawWebsiteCaptureInventoryUiState(
                        isLoading = false,
                        hasRun = true,
                        totalStoredCaptureFiles = report.totalStoredCaptureFiles,
                        readableCaptureCount = report.readableCaptureCount,
                        unreadableCaptureCount = report.unreadableCaptureCount,
                        discoveryCaptureCount = report.discoveryCaptureCount,
                        datedResultCaptureCount = report.datedResultCaptureCount,
                        legacyOrMissingProvenanceCount = report.legacyOrMissingProvenanceCount,
                        rawBodyBlobCount = report.rawBodyBlobCount,
                        rawStorageBytes = report.rawStorageBytes,
                        products = report.products.map { row ->
                            RawWebsiteCaptureProductUiState(
                                productName = productNames[row.productId] ?: row.productId,
                                candidateObservationCount = row.candidateObservationCount,
                                distinctNaturalDrawIdCount = row.distinctNaturalDrawIdCount,
                                unambiguousNaturalDrawIdCount = row.unambiguousNaturalDrawIdCount,
                                latestNaturalDrawId = row.latestNaturalDrawId,
                                contiguousLatestDrawCount = row.contiguousLatestDrawCount,
                                ambiguousDrawIdCount = row.ambiguousNaturalDrawIds.size,
                                conflictingPayloadDrawIdCount = row.conflictingPayloadDrawIds.size,
                                minimumAcceptedDrawCount = row.minimumAcceptedDrawCount,
                                maximumCaptureDrawCount = row.maximumCaptureDrawCount,
                                targetReached = row.targetReached
                            )
                        },
                        rows = report.rows.map { row ->
                            RawWebsiteCaptureSourceRowUiState(
                                sourceLabel = sourceLabel(row.source.name),
                                productName = productNames[row.productId] ?: row.productId,
                                captureCount = row.captureCount,
                                parsedCandidateCount = row.parsedCandidateCount,
                                distinctNaturalDrawIdCount = row.distinctNaturalDrawIdCount,
                                unambiguousNaturalDrawIdCount = row.unambiguousNaturalDrawIdCount,
                                contiguousLatestDrawCount = row.contiguousLatestDrawCount,
                                latestNaturalDrawId = row.latestNaturalDrawId,
                                ambiguousDrawIdCount = row.ambiguousNaturalDrawIds.size,
                                conflictingPayloadDrawIdCount = row.conflictingPayloadDrawIds.size,
                                parseFailureCount = row.parseFailureCount,
                                accessThrottleCaptureCount = row.accessThrottleCaptureCount
                            )
                        }
                    )
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(
                    rawWebsiteCaptureInventory = _uiState.value.rawWebsiteCaptureInventory.copy(
                        isLoading = false,
                        error = "Không kiểm kê được RAW Data Lake: " +
                            (error.message ?: error.javaClass.simpleName)
                    )
                )
            }
        }
    }

    private fun auditCanonicalHistoryCoverage() {
        if (_uiState.value.canonicalHistoryCoverage.isLoading) return
        val useCase = auditCanonicalHistoryCoverageUseCase
        if (useCase == null) {
            _uiState.value = stateReducer.canonicalHistoryCoverageFailed(
                _uiState.value,
                IllegalStateException("Canonical history coverage auditor is not configured.")
            )
            return
        }
        _uiState.value = stateReducer.canonicalHistoryCoverageLoading(_uiState.value)
        viewModelScope.launch {
            try {
                val (report, preparationResult) = withContext(Dispatchers.IO) {
                    val coverage = useCase.execute()
                    val preparation = prepareAutomaticFeatureDatasetsUseCase?.let { preparer ->
                        runCatching { preparer.execute(coverage) }
                    }
                    coverage to preparation
                }
                _uiState.value = stateReducer.canonicalHistoryCoverageLoaded(_uiState.value, report)
                val preparationSummary: String
                val preparationDetails: List<String>
                when {
                    preparationResult == null -> {
                        preparationSummary = "Feature preparation chưa được nối vào ứng dụng."
                        preparationDetails = emptyList()
                    }
                    preparationResult.isFailure -> {
                        val error = preparationResult.exceptionOrNull()
                        preparationSummary = "FEATURE PREPARATION ERROR: " +
                            (error?.message ?: error?.javaClass?.simpleName ?: "Unknown error")
                        preparationDetails = emptyList()
                    }
                    else -> {
                        val prepared = preparationResult.getOrThrow()
                        preparationSummary =
                            "FEATURE PREPARATION · BUILT ${prepared.builtCount} · " +
                            "CURRENT ${prepared.alreadyCurrentCount} · " +
                            "WAITING ${prepared.waitingHistoryCount} · " +
                            "REJECTED ${prepared.rejectedCount}"
                        preparationDetails = prepared.entries.map { entry ->
                            "${entry.productId}/${entry.drawSlot}: ${entry.status}" +
                                (entry.reason?.let { " · $it" } ?: entry.artifactId?.let { " · Artifact $it" }.orEmpty())
                        }
                    }
                }
                _uiState.value = _uiState.value.copy(
                    featureStoreInventory = _uiState.value.featureStoreInventory.copy(
                        preparationSummary = preparationSummary,
                        preparationDetails = preparationDetails
                    )
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.value = stateReducer.canonicalHistoryCoverageFailed(_uiState.value, error)
            }
        }
    }

    private fun inspectFeedbackReplayDataset() {
        if (_uiState.value.feedbackReplayDataset.isLoading) return
        val useCase = inspectFeedbackReplayDatasetUseCase
        if (useCase == null) {
            _uiState.value = stateReducer.feedbackReplayFailed(
                _uiState.value,
                IllegalStateException("Feedback Replay Dataset inspector is not configured.")
            )
            return
        }
        _uiState.value = stateReducer.feedbackReplayLoading(_uiState.value)
        viewModelScope.launch {
            try {
                val cutoff = clock.instant().truncatedTo(ChronoUnit.MILLIS)
                val report = withContext(Dispatchers.IO) { useCase.execute(cutoff) }
                _uiState.value = stateReducer.feedbackReplayLoaded(_uiState.value, report)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.value = stateReducer.feedbackReplayFailed(_uiState.value, error)
            }
        }
    }

    private fun auditNeuralTraining() {
        if (_uiState.value.neuralAudit.isLoading) return
        val useCase = buildP9NeuralTrainingAuditReport
        if (useCase == null) {
            _uiState.value = stateReducer.neuralAuditFailed(
                _uiState.value,
                IllegalStateException("P9 neural audit is not configured.")
            )
            return
        }

        _uiState.value = stateReducer.neuralAuditLoading(_uiState.value)
        viewModelScope.launch {
            try {
                val report = withContext(Dispatchers.IO) { useCase.execute() }
                _uiState.value = stateReducer.neuralAuditLoaded(_uiState.value, report)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.value = stateReducer.neuralAuditFailed(_uiState.value, error)
            }
        }
    }

    private fun updateAllGames() {
        if (_uiState.value.updateAll.isRunning) return
        val progressSource = updateAllGamesRunner as? UpdateAllGamesRunProgressSource
        if (progressSource?.runProgress?.value?.isRunning == true) {
            _uiState.value = stateReducer.updateAllProgress(
                _uiState.value,
                progressSource.runProgress.value
            )
            return
        }
        _uiState.value = stateReducer.updateAllStarted(_uiState.value)

        viewModelScope.launch {
            try {
                val result = if (progressSource == null) {
                    updateAllGamesRunner.run(::applyUpdateAllGamesEvent)
                } else {
                    updateAllGamesRunner.run()
                }
                when (result) {
                    is UpdateAllGamesRunResult.Completed -> Unit
                    UpdateAllGamesRunResult.AlreadyRunning -> {
                        if (progressSource == null) {
                            applyUpdateAllGamesEvent(UpdateAllGamesEvent.AlreadyRunning)
                        } else {
                            _uiState.value = stateReducer.updateAllProgress(
                                _uiState.value,
                                progressSource.runProgress.value
                            )
                        }
                    }
                    is UpdateAllGamesRunResult.Rejected -> {
                        if (progressSource == null) {
                            applyUpdateAllGamesEvent(UpdateAllGamesEvent.Rejected(result.reason))
                        } else {
                            _uiState.value = stateReducer.updateAllProgress(
                                _uiState.value,
                                progressSource.runProgress.value
                            )
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.value = stateReducer.updateRunFailed(_uiState.value, error)
            }
        }
    }

    private fun applyUpdateAllGamesEvent(event: UpdateAllGamesEvent) {
        _uiState.value = stateReducer.reduceUpdateEvent(_uiState.value, event)
        if (event is UpdateAllGamesEvent.RunCompleted) {
            refreshArchive()
        }
    }
}
