package com.lotosi.app.presentation

import android.net.Uri
import androidx.lifecycle.ViewModel
import com.lotosi.app.data.LOTOSIBackupCoordinator
import com.lotosi.app.data.LOTOSIBackupRestoreCoordinator
import com.lotosi.app.data.LOTOSIBackupArchiveSummary
import com.lotosi.app.data.LOTOSIBackupRestoreSummary
import androidx.lifecycle.viewModelScope
import com.lotosi.app.data.UpdateAllGamesEvent
import com.lotosi.app.data.UpdateAllGamesRunResult
import com.lotosi.app.data.UpdateAllGamesRunner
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Clock

class DashboardViewModel(
    getProductCatalog: GetProductCatalogUseCase,
    private val updateAllGamesRunner: UpdateAllGamesRunner,
    private val getDashboardArchiveOverview: GetDashboardArchiveOverviewUseCase,
    clock: Clock = Clock.systemUTC(),
    private val readCanonicalPairwiseOverlapHistory: ReadCanonicalPairwiseOverlapHistoryUseCase? = null,
    private val buildP9NeuralTrainingAuditReport: BuildP9NeuralTrainingAuditReportUseCase? = null,
    private val backupCoordinator: LOTOSIBackupCoordinator? = null,
    private val backupRestoreCoordinator: LOTOSIBackupRestoreCoordinator? = null,
    private val readG3OosInventory: ReadThreeDigitCandidateBankOosInventoryUseCase? = null
) : ViewModel() {
    private val stateReducer = DashboardUiStateReducer(getProductCatalog(), clock)
    private val _uiState = MutableStateFlow(stateReducer.initialState())
    val uiState: StateFlow<DashboardUiState> = _uiState

    init {
        onEvent(DashboardUiEvent.RefreshArchive)
    }

    /** Android Activity owns only document selection; backup I/O stays below the UI boundary. */
    suspend fun exportBackup(destination: Uri): LOTOSIBackupArchiveSummary =
        withContext(Dispatchers.IO) {
            requireNotNull(backupCoordinator) { "LOTOSI backup is not configured." }
                .exportTo(destination)
        }

    /** Restores through the fail-closed coordinator, then refreshes canonical archive state. */
    suspend fun restoreBackup(source: Uri): LOTOSIBackupRestoreSummary {
        val restored = withContext(Dispatchers.IO) {
            requireNotNull(backupRestoreCoordinator) { "LOTOSI restore is not configured." }
                .restoreFrom(source)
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
        }
    }

    private fun refreshArchive() {
        _uiState.value = stateReducer.archiveLoading(_uiState.value)
        refreshG3OosInventory()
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
                val summaries = withContext(Dispatchers.IO) {
                    LotteryDataPool.entries.filter { it.abcEnabled }.map { pool ->
                        val productId = pool.supportedProductIds.single()
                        val product = LotteryProduct.entries.single { it.productId == productId }
                        when (val result = useCase.execute(CanonicalPairwiseOverlapQuery(pool.poolId))) {
                            is CanonicalPairwiseOverlapQueryResult.Success -> {
                                val counts = result.countsByCategory
                                PairwiseOverlapProductUiState(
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
                            }
                            is CanonicalPairwiseOverlapQueryResult.Rejected ->
                                throw IllegalStateException(product.displayName + ": " + result.reason)
                        }
                    }
                }
                _uiState.value = stateReducer.pairwiseLoaded(_uiState.value, summaries)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.value = stateReducer.pairwiseFailed(_uiState.value, error)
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
        _uiState.value = stateReducer.updateAllStarted(_uiState.value)

        viewModelScope.launch {
            try {
                when (val result = updateAllGamesRunner.run(::applyUpdateAllGamesEvent)) {
                    is UpdateAllGamesRunResult.Completed -> Unit
                    UpdateAllGamesRunResult.AlreadyRunning -> applyUpdateAllGamesEvent(
                        UpdateAllGamesEvent.AlreadyRunning
                    )
                    is UpdateAllGamesRunResult.Rejected -> applyUpdateAllGamesEvent(
                        UpdateAllGamesEvent.Rejected(result.reason)
                    )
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
