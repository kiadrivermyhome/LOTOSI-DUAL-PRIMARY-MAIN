package com.lotosi.app.presentation

/** UI intents accepted by the dashboard ViewModel. */
sealed interface DashboardUiEvent {
    data object RefreshArchive : DashboardUiEvent
    data object UpdateAllGames : DashboardUiEvent
    data object AnalyzePairwiseOverlap : DashboardUiEvent
    data object AuditNeuralTraining : DashboardUiEvent
    data class RunStoredG3Oos(
        val bankId: String,
        val evaluationVersion: String
    ) : DashboardUiEvent
}
