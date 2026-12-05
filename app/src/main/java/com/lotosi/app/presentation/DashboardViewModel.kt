package com.lotosi.app.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lotosi.app.data.FileImmutableEvidenceRepository
import com.lotosi.app.data.UpdateAllGamesCoordinator
import com.lotosi.app.data.UpdateAllGamesEvent
import com.lotosi.app.data.UpdateAllGamesRunResult
import com.lotosi.app.data.SqliteCanonicalDrawHistoryRepository
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.GetDashboardArchiveOverviewUseCase
import com.lotosi.app.domain.LatestDrawDiscoveryStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class DashboardViewModel(
    private val getProductCatalog: GetProductCatalogUseCase,
    private val updateAllGamesCoordinator: UpdateAllGamesCoordinator,
    private val canonicalHistory: SqliteCanonicalDrawHistoryRepository,
    private val immutableEvidence: FileImmutableEvidenceRepository,
    private val getDashboardArchiveOverview: GetDashboardArchiveOverviewUseCase =
        GetDashboardArchiveOverviewUseCase(canonicalHistory, immutableEvidence, getProductCatalog),
    private val clock: Clock = Clock.systemUTC()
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
                    getDashboardArchiveOverview.execute()
                }
            }.fold(
                onSuccess = { overview ->
                    val oldest = overview.oldestDrawAtEpochMs
                    val newest = overview.newestDrawAtEpochMs
                    val dateRange = if (oldest == null || newest == null) {
                        "Chưa có bản ghi"
                    } else {
                        "${formatDrawDate(oldest)} → ${formatDrawDate(newest)}"
                    }
                    val latestAudit = overview.latestAuditAtIso
                        ?.let { runCatching { formatEpochMillis(Instant.parse(it).toEpochMilli()) }.getOrNull() }
                        ?: "Chưa có đối chiếu"
                    ArchiveOverviewUiState(
                        isLoading = false,
                        totalRecords = overview.totalRecords,
                        productCounts = overview.productCounts.map {
                            "${it.displayName}: ${it.recordCount}"
                        },
                        drawDateRange = dateRange,
                        latestSavedAt = overview.latestSavedAtEpochMs?.let(::formatEpochMillis)
                            ?: "Chưa ghi nhận — dữ liệu cũ không có thời điểm lưu",
                        evidenceRecordCount = overview.evidenceRecordCount,
                        evidenceStorageSize = formatBytes(overview.evidenceStorageBytes),
                        databaseSize = formatBytes(overview.databaseBytes),
                        totalStorageSize = formatBytes(overview.totalStorageBytes),
                        auditAttemptCount = overview.auditAttemptCount,
                        latestAuditAt = latestAudit,
                        recentRecords = overview.recentRecords.map { row ->
                            ArchiveRecordUiState(
                                productId = row.identity.productId,
                                drawId = row.identity.drawId,
                                drawSlot = row.identity.drawSlot,
                                drawAt = formatDrawDate(row.identity.drawAt.toEpochMilli()),
                                savedAt = row.savedAtEpochMs?.let(::formatEpochMillis)
                                    ?: "Không rõ — bản ghi cũ chưa có dấu thời gian lưu",
                                result = formatResult(row.payload),
                                evidenceCount = row.evidenceCount
                            )
                        }
                    )
                },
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

    /** Starts the app-scoped six-session update. The coordinator owns all orchestration. */
    fun updateAllGames() {
        if (_uiState.value.updateAll.isRunning) return
        _uiState.value = _uiState.value.copy(
            updateAll = UpdateAllGamesUiState(
                isRunning = true,
                totalSlots = 6,
                completedSlots = 0,
                currentSlotLabel = null,
                startedAt = null,
                summary = "ĐANG KHỞI ĐỘNG ĐỒNG BỘ 5 TRÒ CHƠI / 6 PHIÊN..."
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
            try {
                when (val result = updateAllGamesCoordinator.run(::applyUpdateAllGamesEvent)) {
                    is UpdateAllGamesRunResult.Completed -> Unit
                    UpdateAllGamesRunResult.AlreadyRunning -> applyUpdateAllGamesEvent(
                        UpdateAllGamesEvent.AlreadyRunning
                    )
                    is UpdateAllGamesRunResult.Rejected -> applyUpdateAllGamesEvent(
                        UpdateAllGamesEvent.Rejected(result.reason)
                    )
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(
                    updateAll = _uiState.value.updateAll.copy(
                        isRunning = false,
                        currentSlotLabel = null,
                        summary = "ĐỒNG BỘ DỪNG AN TOÀN: ${error.message ?: error.javaClass.simpleName}"
                    )
                )
            }
        }
    }

    private fun applyUpdateAllGamesEvent(event: UpdateAllGamesEvent) {
        when (event) {
            is UpdateAllGamesEvent.RunStarted -> {
                _uiState.value = _uiState.value.copy(
                    updateAll = _uiState.value.updateAll.copy(
                        isRunning = true,
                        totalSlots = event.tasks.size,
                        completedSlots = 0,
                        currentSlotLabel = null,
                        startedAt = formatEpochMillis(event.startedAt.toEpochMilli()),
                        completedAt = null,
                        summary = "BẮT ĐẦU ĐỒNG BỘ TĂNG DẦN 5 TRÒ CHƠI / 6 PHIÊN..."
                    )
                )
            }
            is UpdateAllGamesEvent.SessionStarted -> {
                val label = "${event.task.displayName} · ${event.task.drawSlot}"
                _uiState.value = _uiState.value.copy(
                    updateAll = _uiState.value.updateAll.copy(
                        currentSlotLabel = label,
                        summary = "ĐANG XỬ LÝ ${event.index}/${event.total}: $label"
                    )
                )
                updateRow(event.task.rowId) {
                    it.copy(
                        isDiscovering = true,
                        isRefreshing = false,
                        discoveryStatus = null,
                        inspectedDate = null,
                        inspectedDrawId = null,
                        reason = "Đang kiểm tra kỳ mới hoặc khoảng dữ liệu còn thiếu.",
                        sourceOutcomes = emptyMap(),
                        verificationSummary = null,
                        refreshCandidate = null,
                        lastRefreshStatus = "PLANNING"
                    )
                }
            }
            is UpdateAllGamesEvent.PlanResolved -> {
                updateRow(event.task.rowId) { current ->
                    val date = event.plan.date
                    if (date == null) {
                        current.copy(
                            isDiscovering = false,
                            isRefreshing = false,
                            inspectedDate = event.plan.inspectedDate?.toString(),
                            reason = event.plan.reason,
                            refreshCandidate = null,
                            lastRefreshStatus = event.plan.status
                        )
                    } else {
                        current.copy(
                            isDiscovering = true,
                            isRefreshing = false,
                            inspectedDate = date.toString(),
                            reason = "Chỉ kiểm tra ngày $date; không quét lại các ngày đã có dữ liệu.",
                            lastRefreshStatus = "DISCOVERING"
                        )
                    }
                }
            }
            is UpdateAllGamesEvent.VerificationStarted -> {
                val discovery = event.discovery
                val candidate = discovery.refreshCandidate
                updateRow(event.task.rowId) {
                    it.copy(
                        isDiscovering = false,
                        isRefreshing = true,
                        discoveryStatus = discovery.status,
                        inspectedDate = discovery.inspectedDate?.toString(),
                        inspectedDrawId = candidate?.drawId,
                        reason = "Đã tìm thấy kỳ ${candidate?.drawId}; dùng lại bằng chứng vừa tải để xác minh và lưu, không tải nguồn lần hai.",
                        sourceOutcomes = discovery.sourceOutcomes.mapKeys { item -> item.key.name },
                        verificationSummary = discovery.report?.verification?.let { VerificationSummary.from(it) },
                        refreshCandidate = candidate,
                        lastRefreshStatus = "VERIFYING"
                    )
                }
            }
            is UpdateAllGamesEvent.SessionCompleted -> {
                val outcome = event.outcome
                val discovery = outcome.discovery
                val report = outcome.refreshReport
                val plan = outcome.plan
                val status = when {
                    outcome.errorMessage != null -> "FAILED_RETRY_COOLDOWN"
                    report != null -> report.status.name
                    discovery != null -> when (discovery.status) {
                        LatestDrawDiscoveryStatus.PENDING -> "PENDING_RETRY_COOLDOWN"
                        LatestDrawDiscoveryStatus.CONFLICT -> "CONFLICT"
                        else -> discovery.status.name
                    }
                    else -> plan?.status ?: "FAILED_RETRY_COOLDOWN"
                }
                updateRow(event.task.rowId) {
                    it.copy(
                        isDiscovering = false,
                        isRefreshing = false,
                        discoveryStatus = discovery?.status,
                        inspectedDate = discovery?.inspectedDate?.toString()
                            ?: plan?.date?.toString()
                            ?: plan?.inspectedDate?.toString(),
                        inspectedDrawId = report?.identity?.drawId
                            ?: discovery?.report?.candidateIdentities?.singleOrNull()?.drawId,
                        reason = report?.detail
                            ?: outcome.errorMessage
                            ?: discovery?.reason
                            ?: plan?.reason,
                        sourceOutcomes = (report?.sourceOutcomes ?: discovery?.sourceOutcomes.orEmpty())
                            .mapKeys { item -> item.key.name },
                        verificationSummary = report?.verification?.let { VerificationSummary.from(it) }
                            ?: discovery?.report?.verification?.let { VerificationSummary.from(it) },
                        refreshCandidate = null,
                        lastRefreshStatus = status
                    )
                }
                _uiState.value = _uiState.value.copy(
                    updateAll = _uiState.value.updateAll.copy(
                        completedSlots = event.completedTasks,
                        summary = "ĐÃ XỬ LÝ ${event.completedTasks}/${event.totalTasks} · " +
                            "LƯU MỚI ${event.counts.saved} · ĐÃ ĐỦ ${event.counts.alreadyCurrent} · " +
                            "CHỜ ${event.counts.pending} · CHƯA CÓ KỲ ${event.counts.noData} · " +
                            "MÂU THUẪN ${event.counts.conflicts} · LỖI ${event.counts.failed}"
                    )
                )
            }
            is UpdateAllGamesEvent.RunCompleted -> {
                val summary = event.summary
                val counts = summary.counts
                _uiState.value = _uiState.value.copy(
                    updateAll = _uiState.value.updateAll.copy(
                        isRunning = false,
                        completedSlots = summary.completedTasks,
                        currentSlotLabel = null,
                        completedAt = formatEpochMillis(summary.finishedAt.toEpochMilli()),
                        summary = "HOÀN TẤT ${summary.completedTasks}/${summary.tasks.size} PHIÊN · " +
                            "LƯU MỚI ${counts.saved} · ĐÃ ĐỦ ${counts.alreadyCurrent} · " +
                            "CHỜ XÁC MINH ${counts.pending} · CHƯA CÓ KỲ ${counts.noData} · " +
                            "MÂU THUẪN ${counts.conflicts} · LỖI ${counts.failed}"
                    )
                )
                refreshArchive()
            }
            UpdateAllGamesEvent.AlreadyRunning -> {
                _uiState.value = _uiState.value.copy(
                    updateAll = _uiState.value.updateAll.copy(
                        isRunning = false,
                        currentSlotLabel = null,
                        summary = "ĐANG CÓ MỘT PHIÊN ĐỒNG BỘ KHÁC · TỪ CHỐI CHẠY TRÙNG."
                    )
                )
            }
            is UpdateAllGamesEvent.Rejected -> {
                _uiState.value = _uiState.value.copy(
                    updateAll = _uiState.value.updateAll.copy(
                        isRunning = false,
                        currentSlotLabel = null,
                        summary = event.reason
                    )
                )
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
