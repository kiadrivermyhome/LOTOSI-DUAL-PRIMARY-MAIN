package com.lotosi.app.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.lotosi.app.data.SqliteCanonicalDrawHistoryRepository
import com.lotosi.app.data.FileImmutableEvidenceRepository
import com.lotosi.app.data.UpdateAllGamesCoordinator
import com.lotosi.app.domain.GetDashboardArchiveOverviewUseCase
import com.lotosi.app.domain.GetProductCatalogUseCase
import java.time.Clock

class DashboardViewModelFactory(
    private val getProductCatalog: GetProductCatalogUseCase,
    private val updateAllGamesCoordinator: UpdateAllGamesCoordinator,
    private val canonicalHistory: SqliteCanonicalDrawHistoryRepository,
    private val immutableEvidence: FileImmutableEvidenceRepository,
    private val getDashboardArchiveOverview: GetDashboardArchiveOverviewUseCase =
        GetDashboardArchiveOverviewUseCase(canonicalHistory, immutableEvidence, getProductCatalog),
    private val clock: Clock = Clock.systemUTC()
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(DashboardViewModel::class.java)) {
            "Unsupported ViewModel: " + modelClass.name
        }
        return DashboardViewModel(
            getProductCatalog,
            updateAllGamesCoordinator,
            canonicalHistory,
            immutableEvidence,
            getDashboardArchiveOverview,
            clock
        ) as T
    }
}
