package com.lotosi.app.presentation

import com.lotosi.app.domain.ThreeDigitTopTenForecastScope
import java.time.LocalDate

/** UI intents accepted by the dashboard ViewModel. */
sealed interface DashboardUiEvent {
    data object RefreshArchive : DashboardUiEvent
    data object UpdateAllGames : DashboardUiEvent
    data object AnalyzePairwiseOverlap : DashboardUiEvent
    data object AuditNeuralTraining : DashboardUiEvent
    data object AuditFeatureStore : DashboardUiEvent
    data object InspectFeedbackReplayDataset : DashboardUiEvent
    data object AuditCanonicalHistoryCoverage : DashboardUiEvent
    data object AuditRawWebsiteCaptureInventory : DashboardUiEvent
    data class RequestForecast(val productId: String, val drawSlot: String) : DashboardUiEvent
    data class RequestLottoForecast(val drawSlot: String) : DashboardUiEvent
    data class RequestG3Forecast(
        val productId: String,
        val scope: ThreeDigitTopTenForecastScope
    ) : DashboardUiEvent
    data class DeclareG3CandidateBank(
        val productId: String,
        val scope: ThreeDigitTopTenForecastScope,
        val startDate: LocalDate,
        val endDate: LocalDate
    ) : DashboardUiEvent
    data class FreezeG3Forecasts(val bankId: String) : DashboardUiEvent
    data class RunStoredG3Oos(
        val bankId: String,
        val evaluationVersion: String
    ) : DashboardUiEvent
    data class RunP6PairedComparison(
        val championSelectionId: String,
        val challengerSelectionIds: List<String>
    ) : DashboardUiEvent
}
