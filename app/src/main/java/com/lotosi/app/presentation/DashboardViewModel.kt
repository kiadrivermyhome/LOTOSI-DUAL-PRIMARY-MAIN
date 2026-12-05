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

    /**
     * One user action processes every configured product/session in catalog order.
     * Each latest draw is discovered independently, then re-fetched and persisted
     * only through the existing exact-identity 2-of-3 Manual Refresh admission gate.
     */
    fun updateAllGames() {
        if (_uiState.value.updateAll.isRunning) return
        val tasks = _uiState.value.products
            .map { it.productId to it.slotId }
            .distinct()
        if (tasks.size != 6) {
            _uiState.value = _uiState.value.copy(
                updateAll = UpdateAllGamesUiState(
                    isRunning = false,
                    totalSlots = tasks.size,
                    summary = "TỪ CHỐI: danh mục phải có đúng 6 phiên quay độc lập."
                )
            )
            return
        }

        val startedAt = formatEpochMillis(System.currentTimeMillis())
        _uiState.value = _uiState.value.copy(
            updateAll = UpdateAllGamesUiState(
                isRunning = true,
                totalSlots = tasks.size,
                completedSlots = 0,
                currentSlotLabel = null,
                startedAt = startedAt,
                summary = "BẮT ĐẦU CẬP NHẬT 5 TRÒ CHƠI / 6 PHIÊN..."
            ),
            products = _uiState.value.products.map { product ->
                product.copy(
                    isDiscovering = false,
                    isRefreshing = false,
                    discoveryStatus = null,
                    inspectedDate = null,
                    inspectedDrawId = null,
                    reason = null,
                    sourceOutcomes = emptyMap(),
                    verificationSummary = null,
                    refreshCandidate = null,
                    lastRefreshStatus = null
                )
            }
        )

        viewModelScope.launch {
            var saved = 0
            var alreadyCurrent = 0
            var pending = 0
            var conflicts = 0
            var failed = 0
            var completed = 0

            tasks.forEach { (productId, drawSlot) ->
                val rowId = "$productId::$drawSlot"
                val label = row(rowId)?.let { "${it.name} · $drawSlot" }
                    ?: "$productId · $drawSlot"
                _uiState.value = _uiState.value.copy(
                    updateAll = _uiState.value.updateAll.copy(
                        currentSlotLabel = label,
                        summary = "ĐANG XỬ LÝ ${completed + 1}/${tasks.size}: $label"
                    )
                )
                updateRow(rowId) {
                    it.copy(
                        isDiscovering = true,
                        isRefreshing = false,
                        discoveryStatus = null,
                        inspectedDate = null,
                        reason = "Đang tìm mã kỳ mới nhất cho đúng ngày và phiên quay.",
                        sourceOutcomes = emptyMap(),
                        verificationSummary = null,
                        refreshCandidate = null,
                        lastRefreshStatus = "DISCOVERING"
                    )
                }

                try {
                    val discovery = latestDrawDiscovery.discover(
                        LatestDrawDiscoveryQuery(productId, drawSlot),
                        LocalDate.now(zoneId)
                    )
                    val candidate = discovery.refreshCandidate
                    if (candidate != null) {
                        updateRow(rowId) {
                            it.copy(
                                isDiscovering = false,
                                isRefreshing = true,
                                discoveryStatus = discovery.status,
                                inspectedDate = discovery.inspectedDate?.toString(),
                                inspectedDrawId = candidate.drawId,
                                reason = "Đã nhận diện mã kỳ ${candidate.drawId}; đang tải lại cả ba nguồn và xác minh trước khi tự lưu.",
                                sourceOutcomes = discovery.sourceOutcomes.mapKeys { entry -> entry.key.name },
                                verificationSummary = discovery.report?.verification?.let { VerificationSummary.from(it) },
                                refreshCandidate = candidate,
                                lastRefreshStatus = "REFRESHING"
                            )
                        }
                        val report = manualRefresh.refresh(candidate)
                        updateRow(rowId) {
                            it.copy(
                                isDiscovering = false,
                                isRefreshing = false,
                                discoveryStatus = discovery.status,
                                inspectedDate = discovery.inspectedDate?.toString(),
                                reason = report.detail,
                                sourceOutcomes = report.sourceOutcomes.mapKeys { entry -> entry.key.name },
                                verificationSummary = report.verification?.let { VerificationSummary.from(it) },
                                refreshCandidate = null,
                                lastRefreshStatus = report.status.name
                            )
                        }
                        when (report.status) {
                            com.lotosi.app.data.ManualRefreshStatus.SAVED -> saved++
                            com.lotosi.app.data.ManualRefreshStatus.ALREADY_CURRENT -> alreadyCurrent++
                            com.lotosi.app.data.ManualRefreshStatus.PENDING -> pending++
                            com.lotosi.app.data.ManualRefreshStatus.CONFLICT -> conflicts++
                            else -> failed++
                        }
                    } else {
                        val status = when (discovery.status) {
                            LatestDrawDiscoveryStatus.PENDING -> "PENDING"
                            LatestDrawDiscoveryStatus.CONFLICT -> "CONFLICT"
                            else -> discovery.status.name
                        }
                        updateRow(rowId) {
                            it.copy(
                                isDiscovering = false,
                                isRefreshing = false,
                                discoveryStatus = discovery.status,
                                inspectedDate = discovery.inspectedDate?.toString(),
                                inspectedDrawId = discovery.report?.candidateIdentities?.singleOrNull()?.drawId,
                                reason = discovery.reason,
                                sourceOutcomes = discovery.sourceOutcomes.mapKeys { entry -> entry.key.name },
                                verificationSummary = discovery.report?.verification?.let { VerificationSummary.from(it) },
                                refreshCandidate = null,
                                lastRefreshStatus = status
                            )
                        }
                        when (discovery.status) {
                            LatestDrawDiscoveryStatus.PENDING -> pending++
                            LatestDrawDiscoveryStatus.CONFLICT -> conflicts++
                            else -> failed++
                        }
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    updateRow(rowId) {
                        it.copy(
                            isDiscovering = false,
                            isRefreshing = false,
                            reason = "Cập nhật phiên này thất bại an toàn: ${error.message ?: error.javaClass.simpleName}",
                            refreshCandidate = null,
                            lastRefreshStatus = "FAILED"
                        )
                    }
                    failed++
                }

                completed++
                _uiState.value = _uiState.value.copy(
                    updateAll = _uiState.value.updateAll.copy(
                        completedSlots = completed,
                        summary = "ĐÃ XỬ LÝ $completed/${tasks.size} · LƯU MỚI $saved · ĐÃ CÓ $alreadyCurrent · CHỜ $pending · MÂU THUẪN $conflicts · LỖI $failed"
                    )
                )
            }

            val finishedAt = formatEpochMillis(System.currentTimeMillis())
            _uiState.value = _uiState.value.copy(
                updateAll = _uiState.value.updateAll.copy(
                    isRunning = false,
                    completedSlots = completed,
                    currentSlotLabel = null,
                    completedAt = finishedAt,
                    summary = "HOÀN TẤT ${completed}/${tasks.size} PHIÊN · LƯU MỚI $saved · ĐÃ CÓ $alreadyCurrent · CHỜ XÁC MINH $pending · MÂU THUẪN $conflicts · LỖI $failed"
                )
            )
            refreshArchive()
        }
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
