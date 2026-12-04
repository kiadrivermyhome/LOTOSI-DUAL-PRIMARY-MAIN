package com.lotosi.app.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.lotosi.app.data.LatestDrawDiscoveryCoordinator
import com.lotosi.app.data.ManualRefreshCoordinator
import com.lotosi.app.domain.GetProductCatalogUseCase

class DashboardViewModelFactory(
    private val getProductCatalog: GetProductCatalogUseCase,
    private val latestDrawDiscovery: LatestDrawDiscoveryCoordinator,
    private val manualRefresh: ManualRefreshCoordinator
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(DashboardViewModel::class.java)) {
            "Unsupported ViewModel: " + modelClass.name
        }
        return DashboardViewModel(
            getProductCatalog,
            latestDrawDiscovery,
            manualRefresh
        ) as T
    }
}
