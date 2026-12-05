package com.lotosi.app.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.lotosi.app.data.FileImmutableEvidenceRepository
import com.lotosi.app.data.DrawSyncCheckpointStore
import com.lotosi.app.data.InMemoryDrawSyncCheckpointStore
import com.lotosi.app.data.LatestDrawDiscoveryCoordinator
import com.lotosi.app.data.ManualRefreshCoordinator
import com.lotosi.app.data.SqliteCanonicalDrawHistoryRepository
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.GetDashboardArchiveOverviewUseCase
import java.time.Clock

class DashboardViewModelFactory(
    private val getProductCatalog: GetProductCatalogUseCase,
    private val latestDrawDiscovery: LatestDrawDiscoveryCoordinator,
    private val manualRefresh: ManualRefreshCoordinator,
    private val canonicalHistory: SqliteCanonicalDrawHistoryRepository,
    private val immutableEvidence: FileImmutableEvidenceRepository,
    private val drawSyncCheckpointStore: DrawSyncCheckpointStore = InMemoryDrawSyncCheckpointStore(),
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
            latestDrawDiscovery,
            manualRefresh,
            canonicalHistory,
            immutableEvidence,
            drawSyncCheckpointStore,
            getDashboardArchiveOverview,
            clock
        ) as T
    }
}
