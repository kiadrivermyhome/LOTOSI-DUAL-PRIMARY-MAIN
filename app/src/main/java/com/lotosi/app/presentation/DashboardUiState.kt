package com.lotosi.app.presentation

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LatestDrawDiscoveryStatus

data class DashboardUiState(
    val title: String = "LOTOSI",
    val products: List<ProductRowUiState> = emptyList()
)

data class ProductRowUiState(
    val productId: String,
    val name: String,
    val slotId: String,
    val schedule: String,
    val isDiscovering: Boolean = false,
    val isRefreshing: Boolean = false,
    val discoveryStatus: LatestDrawDiscoveryStatus? = null,
    val inspectedDate: String? = null,
    val reason: String? = null,
    val sourceOutcomes: Map<String, String> = emptyMap(),
    val refreshCandidate: DrawIdentity? = null,
    val lastRefreshStatus: String? = null
) {
    val rowId: String
        get() = "$productId::$slotId"
}
