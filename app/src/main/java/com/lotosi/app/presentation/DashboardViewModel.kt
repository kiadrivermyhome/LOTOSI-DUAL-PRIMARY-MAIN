package com.lotosi.app.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lotosi.app.data.FileImmutableEvidenceRepository
import com.lotosi.app.data.DrawSyncCheckpointStore
import com.lotosi.app.data.InMemoryDrawSyncCheckpointStore
import com.lotosi.app.data.LatestDrawDiscoveryCoordinator
import com.lotosi.app.data.ManualRefreshCoordinator
import com.lotosi.app.data.PrimarySource
import com.lotosi.app.data.SqliteCanonicalDrawHistoryRepository
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LatestDrawDiscoveryStatus
import com.lotosi.app.domain.LotteryProduct
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class DashboardViewModel(
    private val getProductCatalog: GetProductCatalogUseCase,
    private val latestDrawDiscovery: LatestDrawDiscoveryCoordinator,
    private val manualRefresh: ManualRefreshCoordinator,
    private val canonicalHistory: SqliteCanonicalDrawHistoryRepository,
    private val immutableEvidence: FileImmutableEvidenceRepository,
    private val drawSyncCheckpoints: DrawSyncCheckpointStore = InMemoryDrawSyncCheckpointStore()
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
                summary = "BẮT ĐẦU ĐỒNG BỘ TĂNG DẦN 5 TRÒ CHƠI / 6 PHIÊN..."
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
            var noData = 0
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
                        reason = "Đang kiểm tra kỳ mới hoặc khoảng dữ liệu còn thiếu.",
                        sourceOutcomes = emptyMap(),
                        verificationSummary = null,
                        refreshCandidate = null,
                        lastRefreshStatus = "PLANNING"
                    )
                }

                val query = LatestDrawDiscoveryQuery(productId, drawSlot)
                val now = Instant.now()
                val nowEpochMs = now.toEpochMilli()
                try {
                    val records = withContext(Dispatchers.IO) {
                        canonicalHistory.readHistory(productId = productId, drawSlot = drawSlot)
                    }
                    val plan = planNextSyncDate(query, records, now)
                    val checkDate = plan.date
                    if (checkDate == null) {
                        updateRow(rowId) {
                            it.copy(
                                isDiscovering = false,
                                isRefreshing = false,
                                inspectedDate = plan.inspectedDate?.toString(),
                                reason = plan.reason,
                                refreshCandidate = null,
                                lastRefreshStatus = plan.status
                            )
                        }
                        if (plan.status == "COOLDOWN") pending++ else alreadyCurrent++
                    } else {
                        // Persist before the request so rapid repeated taps cannot
                        // start duplicate scans for the same product/session/date.
                        drawSyncCheckpoints.markAttempt(query, checkDate, nowEpochMs)
                        updateRow(rowId) {
                            it.copy(
                                isDiscovering = true,
                                inspectedDate = checkDate.toString(),
                                reason = "Chỉ kiểm tra ngày $checkDate; không quét lại các ngày đã có dữ liệu.",
                                lastRefreshStatus = "DISCOVERING"
                            )
                        }

                        val discovery = latestDrawDiscovery.discover(query, checkDate)
                        val candidate = discovery.refreshCandidate
                        if (candidate != null) {
                            updateRow(rowId) {
                                it.copy(
                                    isDiscovering = false,
                                    isRefreshing = true,
                                    discoveryStatus = discovery.status,
                                    inspectedDate = discovery.inspectedDate?.toString(),
                                    inspectedDrawId = candidate.drawId,
                                    reason = "Đã tìm thấy kỳ ${candidate.drawId}; dùng lại bằng chứng vừa tải để xác minh và lưu, không tải nguồn lần hai.",
                                    sourceOutcomes = discovery.sourceOutcomes.mapKeys { entry -> entry.key.name },
                                    verificationSummary = discovery.report?.verification?.let { VerificationSummary.from(it) },
                                    refreshCandidate = candidate,
                                    lastRefreshStatus = "VERIFYING"
                                )
                            }
                            val report = manualRefresh.refresh(
                                candidate,
                                discovery.captures,
                                discovery.sourceOutcomes
                            )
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
                                com.lotosi.app.data.ManualRefreshStatus.SAVED -> {
                                    drawSyncCheckpoints.clear(query, checkDate)
                                    saved++
                                }
                                com.lotosi.app.data.ManualRefreshStatus.ALREADY_CURRENT -> {
                                    drawSyncCheckpoints.clear(query, checkDate)
                                    alreadyCurrent++
                                }
                                com.lotosi.app.data.ManualRefreshStatus.PENDING -> pending++
                                com.lotosi.app.data.ManualRefreshStatus.CONFLICT -> conflicts++
                                else -> failed++
                            }
                        } else {
                            val allPrimarySourcesConfirmedNoDraw =
                                PrimarySource.ACTIVE_PRIMARY_SOURCES.all { source ->
                                    discovery.sourceOutcomes[source] == "NOT_PUBLISHED"
                                }
                            if (discovery.status == LatestDrawDiscoveryStatus.NO_DATA &&
                                allPrimarySourcesConfirmedNoDraw
                            ) {
                                drawSyncCheckpoints.markConfirmedNotPublished(query, checkDate)
                            }
                            updateRow(rowId) {
                                it.copy(
                                    isDiscovering = false,
                                    isRefreshing = false,
                                    discoveryStatus = discovery.status,
                                    inspectedDate = discovery.inspectedDate?.toString() ?: checkDate.toString(),
                                    inspectedDrawId = discovery.report?.candidateIdentities?.singleOrNull()?.drawId,
                                    reason = discovery.reason,
                                    sourceOutcomes = discovery.sourceOutcomes.mapKeys { entry -> entry.key.name },
                                    verificationSummary = discovery.report?.verification?.let { VerificationSummary.from(it) },
                                    refreshCandidate = null,
                                    lastRefreshStatus = when (discovery.status) {
                                        LatestDrawDiscoveryStatus.PENDING -> "PENDING_RETRY_COOLDOWN"
                                        LatestDrawDiscoveryStatus.CONFLICT -> "CONFLICT"
                                        else -> discovery.status.name
                                    }
                                )
                            }
                            when (discovery.status) {
                                LatestDrawDiscoveryStatus.PENDING -> pending++
                                LatestDrawDiscoveryStatus.CONFLICT -> conflicts++
                                LatestDrawDiscoveryStatus.NO_DATA -> noData++
                                else -> failed++
                            }
                        }
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    // The attempt checkpoint remains in place; a retry is deferred
                    // by the checkpoint store instead of hammering provider endpoints.
                    updateRow(rowId) {
                        it.copy(
                            isDiscovering = false,
                            isRefreshing = false,
                            reason = "Cập nhật phiên này thất bại an toàn: ${error.message ?: error.javaClass.simpleName}",
                            refreshCandidate = null,
                            lastRefreshStatus = "FAILED_RETRY_COOLDOWN"
                        )
                    }
                    failed++
                }

                completed++
                _uiState.value = _uiState.value.copy(
                    updateAll = _uiState.value.updateAll.copy(
                        completedSlots = completed,
                        summary = "ĐÃ XỬ LÝ $completed/${tasks.size} · LƯU MỚI $saved · ĐÃ ĐỦ $alreadyCurrent · CHỜ $pending · CHƯA CÓ KỲ $noData · MÂU THUẪN $conflicts · LỖI $failed"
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
                    summary = "HOÀN TẤT ${completed}/${tasks.size} PHIÊN · LƯU MỚI $saved · ĐÃ ĐỦ $alreadyCurrent · CHỜ XÁC MINH $pending · CHƯA CÓ KỲ $noData · MÂU THUẪN $conflicts · LỖI $failed"
                )
            )
            refreshArchive()
        }
    }

    private data class SyncDatePlan(
        val date: LocalDate?,
        val status: String,
        val reason: String,
        val inspectedDate: LocalDate? = null
    )

    /**
     * Checks only known holes inside the stored coverage range, then the next
     * scheduled draw after its newest row. With an empty archive it checks only
     * the newest eligible date; it never initiates a full historical crawl.
     */
    private fun planNextSyncDate(
        query: LatestDrawDiscoveryQuery,
        records: List<com.lotosi.app.data.CanonicalDrawHistoryEntry>,
        now: Instant
    ): SyncDatePlan {
        val product = LotteryProduct.entries.singleOrNull { it.productId == query.productId }
            ?: return SyncDatePlan(null, "INVALID_QUERY", "Unknown LOTOSI product.")
        val slot = product.drawSlots.singleOrNull { it.slotId == query.drawSlot }
            ?: return SyncDatePlan(null, "INVALID_QUERY", "Unknown draw slot.")

        val localNow = LocalDateTime.ofInstant(now, zoneId)
        val today = localNow.toLocalDate()
        val latestEligibleDate = (0L..31L)
            .asSequence()
            .map { today.minusDays(it) }
            .firstOrNull { date ->
                !date.isBefore(product.firstDrawDate) &&
                    date.dayOfWeek in product.drawDays &&
                    (date != today || !localNow.toLocalTime().isBefore(slot.resultAvailableAt))
            } ?: return SyncDatePlan(
                null, "NOT_DUE", "Chưa đến thời điểm kiểm tra kỳ quay mới."
            )

        val savedDates = records.mapTo(sortedSetOf()) {
            it.identity.drawAt.atZone(zoneId).toLocalDate()
        }
        val datesToCheck = if (savedDates.isEmpty()) {
            listOf(latestEligibleDate)
        } else {
            buildList {
                var date = savedDates.first()
                while (!date.isAfter(latestEligibleDate)) {
                    if (!date.isBefore(product.firstDrawDate) &&
                        date.dayOfWeek in product.drawDays &&
                        date !in savedDates
                    ) {
                        add(date)
                    }
                    date = date.plusDays(1)
                }
            }
        }

        for (date in datesToCheck) {
            if (drawSyncCheckpoints.isConfirmedNotPublished(query, date)) continue
            if (!drawSyncCheckpoints.canAttempt(query, date, now.toEpochMilli())) {
                return SyncDatePlan(
                    null,
                    "COOLDOWN",
                    "Kỳ $date vừa được kiểm tra. Tạm hoãn truy vấn lại để tránh quét lặp.",
                    date
                )
            }
            return SyncDatePlan(
                date,
                "INSPECT",
                "Có ngày quay còn thiếu hoặc kỳ mới chưa được lưu.",
                date
            )
        }

        return SyncDatePlan(
            null,
            "ALREADY_CURRENT",
            "Không có ngày quay còn thiếu trong phạm vi dữ liệu đã lưu. Không gửi request đến nguồn.",
            latestEligibleDate
        )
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
