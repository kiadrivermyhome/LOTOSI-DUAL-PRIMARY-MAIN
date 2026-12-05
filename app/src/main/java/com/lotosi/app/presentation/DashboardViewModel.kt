package com.lotosi.app.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lotosi.app.data.FileImmutableEvidenceRepository
import com.lotosi.app.data.LatestDrawDiscoveryCoordinator
import com.lotosi.app.data.ManualRefreshCoordinator
import com.lotosi.app.data.SqliteCanonicalDrawHistoryRepository
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LatestDrawDiscoveryStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class DashboardViewModel(
    private val getProductCatalog: GetProductCatalogUseCase,
    private val latestDrawDiscovery: LatestDrawDiscoveryCoordinator,
    private val manualRefresh: ManualRefreshCoordinator,
    private val canonicalHistory: SqliteCanonicalDrawHistoryRepository,
    private val immutableEvidence: FileImmutableEvidenceRepository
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

    init {
        refreshArchive()
    }

    /** Reloads persisted history and immutable-evidence inventory without network access. */
    fun refreshArchive() {
        _uiState.value = _uiState.value.copy(
            archive = _uiState.value.archive.copy(isLoading = true, error = null)
        )
        viewModelScope.launch {
            val inventory = runCatching {
                withContext(Dispatchers.IO) {
                    val historyStats = canonicalHistory.storageStats()
                    val evidenceStats = immutableEvidence.storageStats()
                    val records = canonicalHistory.readHistory()
                    val products = getProductCatalog()
                    val productCounts = products.map { product ->
                        val count = historyStats.recordsByProduct[product.productId] ?: 0
                        "${product.displayName}: $count"
                    }
                    val latestRows = records
                        .sortedWith(
                            compareByDescending<com.lotosi.app.data.CanonicalDrawHistoryEntry> {
                                it.savedAtEpochMs ?: it.identity.drawAt.toEpochMilli()
                            }.thenByDescending { it.identity.drawAt }
                        )
                        .take(50)
                        .map { entry ->
                            ArchiveRecordUiState(
                                productId = entry.identity.productId,
                                drawId = entry.identity.drawId,
                                drawSlot = entry.identity.drawSlot,
                                drawAt = formatDrawDate(entry.identity.drawAt.toEpochMilli()),
                                savedAt = entry.savedAtEpochMs?.let(::formatEpochMillis)
                                    ?: "Không rõ — bản ghi cũ chưa có dấu thời gian lưu",
                                result = formatResult(entry.payload),
                                evidenceCount = entry.evidenceSha256BySource.size
                            )
                        }
                    val oldest = historyStats.oldestDrawAtEpochMs
                    val newest = historyStats.newestDrawAtEpochMs
                    val dateRange = if (oldest == null || newest == null) {
                        "Chưa có bản ghi"
                    } else {
                        "${formatDrawDate(oldest)} → ${formatDrawDate(newest)}"
                    }
                    val latestAudit = historyStats.lastAuditAtIso
                        ?.let { runCatching { formatEpochMillis(Instant.parse(it).toEpochMilli()) }.getOrNull() }
                        ?: "Chưa có đối chiếu"
                    ArchiveOverviewUiState(
                        isLoading = false,
                        totalRecords = historyStats.recordCount,
                        productCounts = productCounts,
                        drawDateRange = dateRange,
                        latestSavedAt = historyStats.lastSavedAtEpochMs?.let(::formatEpochMillis)
                            ?: "Chưa ghi nhận — dữ liệu cũ không có thời điểm lưu",
                        evidenceRecordCount = evidenceStats.recordCount,
                        evidenceStorageSize = formatBytes(evidenceStats.totalBytes),
                        databaseSize = formatBytes(historyStats.databaseBytes),
                        totalStorageSize = formatBytes(historyStats.databaseBytes + evidenceStats.totalBytes),
                        auditAttemptCount = historyStats.auditAttemptCount,
                        latestAuditAt = latestAudit,
                        recentRecords = latestRows
                    )
                }
            }.fold(
                onSuccess = { it },
                onFailure = { error ->
                    ArchiveOverviewUiState(
                        isLoading = false,
                        error = "Không đọc được kho lưu trữ: ${error.message ?: error.javaClass.simpleName}"
                    )
                }
            )
            _uiState.value = _uiState.value.copy(archive = inventory)
        }
    }

    private fun formatEpochMillis(value: Long): String =
        Instant.ofEpochMilli(value).atZone(zoneId).format(DATE_TIME_FORMAT)

    private fun formatDrawDate(value: Long): String =
        Instant.ofEpochMilli(value).atZone(zoneId).format(DRAW_DATE_FORMAT)

    private fun formatBytes(value: Long): String = when {
        value < 1024L -> "$value B"
        value < 1024L * 1024L -> "%.1f KB".format(value / 1024.0)
        else -> "%.2f MB".format(value / (1024.0 * 1024.0))
    }

    private fun formatResult(payload: com.lotosi.app.domain.LotteryResultPayload): String =
        when (payload) {
            is com.lotosi.app.domain.LotteryResultPayload.NumberDraw ->
                payload.mainNumbers.joinToString(" - ") +
                    (payload.specialNumber?.let { " | Bonus: $it" } ?: "")
            is com.lotosi.app.domain.LotteryResultPayload.ThreeDigitDraw ->
                payload.prizeGroups.toSortedMap().entries.joinToString(" · ") { (prize, values) ->
                    "$prize: ${values.joinToString(",")}"
                }.take(320)
        }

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
                refreshArchive()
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
                refreshArchive()
            }
        }
    }

    private fun row(rowId: String): ProductRowUiState? =
        _uiState.value.products.firstOrNull { it.rowId == rowId }

    private companion object {
        val DATE_TIME_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")
        val DRAW_DATE_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("dd/MM/yyyy")
    }

    private fun updateRow(rowId: String, transform: (ProductRowUiState) -> ProductRowUiState) {
        val current = _uiState.value
        _uiState.value = current.copy(
            products = current.products.map { item ->
                if (item.rowId == rowId) transform(item) else item
            }
        )
    }
}
