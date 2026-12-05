package com.lotosi.app.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lotosi.app.data.UpdateAllGamesEvent
import com.lotosi.app.data.UpdateAllGamesRunResult
import com.lotosi.app.data.UpdateAllGamesRunner
import com.lotosi.app.domain.GetDashboardArchiveOverviewUseCase
import com.lotosi.app.domain.GetProductCatalogUseCase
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
    clock: Clock = Clock.systemUTC()
) : ViewModel() {
    private val stateReducer = DashboardUiStateReducer(getProductCatalog(), clock)
    private val _uiState = MutableStateFlow(stateReducer.initialState())
    val uiState: StateFlow<DashboardUiState> = _uiState

    init {
        onEvent(DashboardUiEvent.RefreshArchive)
    }

    /** Single UI entry point: the ViewModel observes state and dispatches explicit UI events. */
    fun onEvent(event: DashboardUiEvent) {
        when (event) {
            DashboardUiEvent.RefreshArchive -> refreshArchive()
            DashboardUiEvent.UpdateAllGames -> updateAllGames()
        }
    }

    private fun refreshArchive() {
        _uiState.value = stateReducer.archiveLoading(_uiState.value)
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
