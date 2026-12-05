package com.lotosi.app.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lotosi.app.data.LatestDrawDiscoveryCoordinator
import com.lotosi.app.data.ManualRefreshCoordinator
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LatestDrawDiscoveryStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

class DashboardViewModel(
    getProductCatalog: GetProductCatalogUseCase,
    private val latestDrawDiscovery: LatestDrawDiscoveryCoordinator,
    private val manualRefresh: ManualRefreshCoordinator
) : ViewModel() {
    private val zoneId = ZoneId.of("Asia/Ho_Chi_Minh")
    private val _uiState = MutableStateFlow(
        DashboardUiState(
            products = getProductCatalog().flatMap { product ->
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
        )
    )
    val uiState: StateFlow<DashboardUiState> = _uiState

    fun discover(productId: String, drawSlot: String) {
        val rowId = "$productId::$drawSlot"
        val current = row(rowId) ?: return
        if (current.isDiscovering || current.isRefreshing) return

        updateRow(rowId) {
            it.copy(
                isDiscovering = true,
                discoveryStatus = null,
                inspectedDate = null,
                reason = "Đang truy vấn ba nguồn chính cho cùng sản phẩm, ngày và phiên quay.",
                sourceOutcomes = emptyMap(),
                verificationSummary = null,
                refreshCandidate = null,
                lastRefreshStatus = null
            )
        }

        viewModelScope.launch {
            try {
                val result = latestDrawDiscovery.discover(
                    LatestDrawDiscoveryQuery(productId, drawSlot),
                    LocalDate.now(zoneId)
                )
                updateRow(rowId) {
                    it.copy(
                        isDiscovering = false,
                        discoveryStatus = result.status,
                        inspectedDate = result.inspectedDate?.toString(),
                        reason = result.reason,
                        sourceOutcomes = result.sourceOutcomes.mapKeys { entry -> entry.key.name },
                        verificationSummary = result.report?.verification?.let { VerificationSummary.from(it) },
                        refreshCandidate = result.refreshCandidate
                    )
                }
            } catch (error: Exception) {
                updateRow(rowId) {
                    it.copy(
                        isDiscovering = false,
                        discoveryStatus = LatestDrawDiscoveryStatus.PENDING,
                        reason = "Discovery failed safely: ${error.message ?: error.javaClass.simpleName}",
                        verificationSummary = null,
                        refreshCandidate = null
                    )
                }
            }
        }
    }

    /**
     * This action is available only for a freshly discovered exact 2-of-3
     * candidate. ManualRefreshCoordinator re-fetches the three sources and
     * repeats evidence/schema/chronology/admission checks before any write.
     */
    fun refresh(productId: String, drawSlot: String) {
        val rowId = "$productId::$drawSlot"
        val identity = row(rowId)?.refreshCandidate ?: return
        if (row(rowId)?.discoveryStatus != LatestDrawDiscoveryStatus.QUORUM_TRUE) return
        if (row(rowId)?.isDiscovering == true || row(rowId)?.isRefreshing == true) return

        updateRow(rowId) {
            it.copy(
                isRefreshing = true,
                lastRefreshStatus = "REFRESHING",
                reason = "Đang tải lại raw evidence và xác minh 2/3 trước khi ghi lịch sử."
            )
        }

        viewModelScope.launch {
            try {
                val report = manualRefresh.refresh(identity)
                updateRow(rowId) {
                    it.copy(
                        isRefreshing = false,
                        lastRefreshStatus = report.status.name,
                        reason = report.detail,
                        sourceOutcomes = report.sourceOutcomes.mapKeys { entry -> entry.key.name },
                        verificationSummary = report.verification?.let { VerificationSummary.from(it) },
                        refreshCandidate = null
                    )
                }
            } catch (error: Exception) {
                updateRow(rowId) {
                    it.copy(
                        isRefreshing = false,
                        lastRefreshStatus = "FAILED",
                        reason = "Manual refresh failed safely: ${error.message ?: error.javaClass.simpleName}",
                        verificationSummary = null,
                        refreshCandidate = null
                    )
                }
            }
        }
    }

    private fun row(rowId: String): ProductRowUiState? =
        _uiState.value.products.firstOrNull { it.rowId == rowId }

    private fun updateRow(rowId: String, transform: (ProductRowUiState) -> ProductRowUiState) {
        val current = _uiState.value
        _uiState.value = current.copy(
            products = current.products.map { item ->
                if (item.rowId == rowId) transform(item) else item
            }
        )
    }
}
