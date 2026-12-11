package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LatestDrawDiscoveryStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

interface ProductSlotCanonicalHistoryReader {
    fun readSessionHistory(productId: String, drawSlot: String): List<CanonicalDrawHistoryEntry>
}

interface LatestDrawDiscoveryRunner {
    suspend fun discover(query: LatestDrawDiscoveryQuery, fromDate: LocalDate, now: Instant): LatestDrawDiscoveryRun

    /** Exact-date discovery must not silently substitute a result from another date. */
    suspend fun discoverExact(
        query: LatestDrawDiscoveryQuery,
        drawDate: LocalDate,
        now: Instant
    ): LatestDrawDiscoveryRun = discover(query, drawDate, now)

    /**
     * Fetches a specific natural draw ID from product index pages. The default
     * fallback is safe: callers must verify the returned ID equals targetDrawId
     * before any canonical write.
     */
    suspend fun discoverByDrawId(
        query: LatestDrawDiscoveryQuery,
        targetDrawId: String,
        now: Instant
    ): LatestDrawDiscoveryRun = discover(query, LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")), now)
}

interface ManualRefreshRunner {
    suspend fun refresh(
        identity: DrawIdentity,
        preFetchedCaptures: List<PrimarySourceCapture>,
        preFetchedOutcomes: Map<PrimarySource, String>
    ): ManualRefreshReport
}

data class UpdateAllGamesTask(
    val productId: String,
    val displayName: String,
    val drawSlot: String
) {
    val rowId: String get() = "${productId}::${drawSlot}"
}

enum class UpdateAllGamesDisposition { SAVED, ALREADY_CURRENT, PENDING, CONFLICT, NO_DATA, FAILED }

data class UpdateAllGamesSessionOutcome(
    val disposition: UpdateAllGamesDisposition,
    val plan: SyncDatePlan? = null,
    val discovery: LatestDrawDiscoveryRun? = null,
    val refreshReport: ManualRefreshReport? = null,
    val errorMessage: String? = null,
    val backfillTargetCount: Int = 0,
    val backfillProcessedCount: Int = 0,
    val remainingBackfillDraws: Int = 0,
    val backfillCounts: UpdateAllGamesCounts = UpdateAllGamesCounts(),
    val summaryMessage: String? = null
)

data class UpdateAllGamesCounts(
    val saved: Int = 0,
    val alreadyCurrent: Int = 0,
    val pending: Int = 0,
    val noData: Int = 0,
    val conflicts: Int = 0,
    val failed: Int = 0
) {
    fun include(disposition: UpdateAllGamesDisposition): UpdateAllGamesCounts = when (disposition) {
        UpdateAllGamesDisposition.SAVED -> copy(saved = saved + 1)
        UpdateAllGamesDisposition.ALREADY_CURRENT -> copy(alreadyCurrent = alreadyCurrent + 1)
        UpdateAllGamesDisposition.PENDING -> copy(pending = pending + 1)
        UpdateAllGamesDisposition.NO_DATA -> copy(noData = noData + 1)
        UpdateAllGamesDisposition.CONFLICT -> copy(conflicts = conflicts + 1)
        UpdateAllGamesDisposition.FAILED -> copy(failed = failed + 1)
    }

    fun plus(other: UpdateAllGamesCounts) = UpdateAllGamesCounts(
        saved = saved + other.saved,
        alreadyCurrent = alreadyCurrent + other.alreadyCurrent,
        pending = pending + other.pending,
        noData = noData + other.noData,
        conflicts = conflicts + other.conflicts,
        failed = failed + other.failed
    )
}

data class UpdateAllGamesRunSummary(
    val tasks: List<UpdateAllGamesTask>,
    val completedTasks: Int,
    val counts: UpdateAllGamesCounts,
    val startedAt: Instant,
    val finishedAt: Instant,
    val remainingBackfillDraws: Int = 0
)

sealed interface UpdateAllGamesRunResult {
    data class Completed(val summary: UpdateAllGamesRunSummary) : UpdateAllGamesRunResult
    data object AlreadyRunning : UpdateAllGamesRunResult
    data class Rejected(val reason: String) : UpdateAllGamesRunResult
}

sealed interface UpdateAllGamesEvent {
    data class RunStarted(val tasks: List<UpdateAllGamesTask>, val startedAt: Instant) : UpdateAllGamesEvent
    data class SessionStarted(val task: UpdateAllGamesTask, val index: Int, val total: Int) : UpdateAllGamesEvent
    data class PlanResolved(val task: UpdateAllGamesTask, val plan: SyncDatePlan) : UpdateAllGamesEvent
    data class BackfillProgress(
        val task: UpdateAllGamesTask,
        val currentDate: LocalDate,
        val index: Int,
        val total: Int
    ) : UpdateAllGamesEvent
    data class VerificationStarted(val task: UpdateAllGamesTask, val discovery: LatestDrawDiscoveryRun) : UpdateAllGamesEvent
    data class SessionCompleted(
        val task: UpdateAllGamesTask,
        val outcome: UpdateAllGamesSessionOutcome,
        val completedTasks: Int,
        val totalTasks: Int,
        val counts: UpdateAllGamesCounts
    ) : UpdateAllGamesEvent
    data class RunCompleted(val summary: UpdateAllGamesRunSummary) : UpdateAllGamesEvent
    data object AlreadyRunning : UpdateAllGamesEvent
    data class Rejected(val reason: String) : UpdateAllGamesEvent
}

/**
 * App-scoped historical source scan. It visits calendar dates from each
 * product's first known draw through today only as provider-page locators,
 * in resumable batches. Draw existence and gaps are decided by source IDs.
 * Canonical history is written only after exact-identity 2-of-3 admission.
 */
interface UpdateAllGamesRunner {
    suspend fun run(onEvent: suspend (UpdateAllGamesEvent) -> Unit = {}): UpdateAllGamesRunResult
}

class UpdateAllGamesCoordinator(
    private val getProductCatalog: GetProductCatalogUseCase,
    private val historyReader: ProductSlotCanonicalHistoryReader,
    private val latestDrawDiscovery: LatestDrawDiscoveryRunner,
    private val manualRefresh: ManualRefreshRunner,
    private val drawSyncCheckpoints: DrawSyncCheckpointStore,
    private val clock: Clock = Clock.systemUTC(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val syncDatePlanner: SyncDatePlanner = SyncDatePlanner(drawSyncCheckpoints),
    private val maxBackfillDatesPerSession: Int = DEFAULT_BACKFILL_DATES_PER_SESSION
) : UpdateAllGamesRunner {
    private val runMutex = Mutex()

    init {
        require(maxBackfillDatesPerSession > 0)
    }

    override suspend fun run(onEvent: suspend (UpdateAllGamesEvent) -> Unit): UpdateAllGamesRunResult {
        if (!runMutex.tryLock()) {
            onEvent(UpdateAllGamesEvent.AlreadyRunning)
            return UpdateAllGamesRunResult.AlreadyRunning
        }
        try {
            val tasks = getProductCatalog().flatMap { product ->
                product.drawSlots.map { slot ->
                    UpdateAllGamesTask(product.productId, product.displayName, slot.slotId)
                }
            }.distinctBy { it.rowId }

            if (tasks.size != REQUIRED_SESSION_COUNT) {
                val reason = "TỪ CHỐI: danh mục phải có đúng ${REQUIRED_SESSION_COUNT} phiên quay độc lập."
                onEvent(UpdateAllGamesEvent.Rejected(reason))
                return UpdateAllGamesRunResult.Rejected(reason)
            }

            val startedAt = clock.instant()
            onEvent(UpdateAllGamesEvent.RunStarted(tasks, startedAt))
            var counts = UpdateAllGamesCounts()
            var completed = 0
            var remainingBackfillDraws = 0

            tasks.forEachIndexed { index, task ->
                onEvent(UpdateAllGamesEvent.SessionStarted(task, index + 1, tasks.size))
                val outcome = executeSession(task, onEvent)
                completed += 1
                counts = counts.plus(outcome.backfillCounts)
                remainingBackfillDraws += outcome.remainingBackfillDraws
                onEvent(UpdateAllGamesEvent.SessionCompleted(task, outcome, completed, tasks.size, counts))
            }

            val summary = UpdateAllGamesRunSummary(
                tasks = tasks,
                completedTasks = completed,
                counts = counts,
                startedAt = startedAt,
                finishedAt = clock.instant(),
                remainingBackfillDraws = remainingBackfillDraws
            )
            onEvent(UpdateAllGamesEvent.RunCompleted(summary))
            return UpdateAllGamesRunResult.Completed(summary)
        } finally {
            runMutex.unlock()
        }
    }

    private suspend fun executeSession(
        task: UpdateAllGamesTask,
        onEvent: suspend (UpdateAllGamesEvent) -> Unit
    ): UpdateAllGamesSessionOutcome {
        val query = LatestDrawDiscoveryQuery(task.productId, task.drawSlot)
        val now = clock.instant()
        val backfillPlan = try {
            val records = withContext(ioDispatcher) {
                historyReader.readSessionHistory(task.productId, task.drawSlot)
            }
            syncDatePlanner.planBackfill(query, records, now)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return failed("Không lập được kế hoạch backfill an toàn: ${error.message ?: error.javaClass.simpleName}")
        }

        val targetDates = backfillPlan.targetDates.take(maxBackfillDatesPerSession)
        val totalMissing = backfillPlan.targetDates.size + backfillPlan.skippedCooldownCount
        val firstDate = targetDates.firstOrNull()
        val plan = SyncDatePlan(
            date = firstDate,
            status = when {
                firstDate != null -> "BACKFILL"
                backfillPlan.skippedCooldownCount > 0 -> "COOLDOWN"
                else -> "ALREADY_CURRENT"
            },
            reason = "Quét trang nguồn ${backfillPlan.windowStart} → ${backfillPlan.windowEnd}; " +
                "${backfillPlan.scannedCalendarDateCount} ngày lịch đã kiểm tra, " +
                "${backfillPlan.alreadyStoredCount} ngày có bản ghi, " +
                "${backfillPlan.confirmedNotPublishedCount} ngày cả ba nguồn xác nhận không có kết quả, " +
                "${totalMissing} ngày nguồn còn chờ truy vấn.",
            // This is the exact calendar date being queried as a provider-page locator.
            inspectedDate = firstDate
        )
        onEvent(UpdateAllGamesEvent.PlanResolved(task, plan))

        if (targetDates.isEmpty()) {
            val pending = backfillPlan.skippedCooldownCount > 0
            return UpdateAllGamesSessionOutcome(
                disposition = if (pending) UpdateAllGamesDisposition.PENDING else UpdateAllGamesDisposition.ALREADY_CURRENT,
                plan = plan,
                backfillTargetCount = totalMissing,
                remainingBackfillDraws = backfillPlan.skippedCooldownCount,
                summaryMessage = if (pending) {
                    "Đã có sẵn ${backfillPlan.alreadyStoredCount} kỳ; " +
                        "chưa công bố ${backfillPlan.confirmedNotPublishedCount}; " +
                        "chờ retry ${backfillPlan.skippedCooldownCount} ngày."
                } else {
                    "Đã có sẵn ${backfillPlan.alreadyStoredCount} kỳ; " +
                        "chưa công bố ${backfillPlan.confirmedNotPublishedCount}; không còn ngày cần tải."
                },
                backfillCounts = UpdateAllGamesCounts(
                    alreadyCurrent = backfillPlan.alreadyStoredCount,
                    pending = backfillPlan.skippedCooldownCount,
                    noData = backfillPlan.confirmedNotPublishedCount
                )
            )
        }

        var aggregate = UpdateAllGamesCounts()
        var processed = 0
        var lastDiscovery: LatestDrawDiscoveryRun? = null
        var lastReport: ManualRefreshReport? = null

        targetDates.forEachIndexed { index, drawDate ->
            onEvent(UpdateAllGamesEvent.BackfillProgress(task, drawDate, index + 1, targetDates.size))
            val attemptedAt = clock.instant()

            try {
                drawSyncCheckpoints.markAttempt(query, drawDate, attemptedAt.toEpochMilli())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                aggregate = aggregate.include(UpdateAllGamesDisposition.FAILED)
                processed++
                yield()
                return@forEachIndexed
            }

            val discovery = try {
                latestDrawDiscovery.discoverExact(query, drawDate, attemptedAt)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                aggregate = aggregate.include(UpdateAllGamesDisposition.FAILED)
                processed++
                yield()
                return@forEachIndexed
            }
            lastDiscovery = discovery

            val candidate = discovery.refreshCandidate
            val disposition = if (candidate != null) {
                val identityDate = candidate.drawAt.atZone(LOTOSI_ZONE).toLocalDate()
                if (candidate.productId != task.productId ||
                    candidate.drawSlot != task.drawSlot ||
                    identityDate != drawDate
                ) {
                    UpdateAllGamesDisposition.CONFLICT
                } else {
                    onEvent(UpdateAllGamesEvent.VerificationStarted(task, discovery))
                    val report = try {
                        manualRefresh.refresh(candidate, discovery.captures, discovery.sourceOutcomes)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    lastReport = report
                    when (report?.status) {
                        ManualRefreshStatus.SAVED -> runCatching {
                            drawSyncCheckpoints.clear(query, drawDate)
                        }.fold(
                            onSuccess = { UpdateAllGamesDisposition.SAVED },
                            onFailure = { UpdateAllGamesDisposition.FAILED }
                        )
                        ManualRefreshStatus.ALREADY_CURRENT -> runCatching {
                            drawSyncCheckpoints.clear(query, drawDate)
                        }.fold(
                            onSuccess = { UpdateAllGamesDisposition.ALREADY_CURRENT },
                            onFailure = { UpdateAllGamesDisposition.FAILED }
                        )
                        ManualRefreshStatus.PENDING -> UpdateAllGamesDisposition.PENDING
                        ManualRefreshStatus.CONFLICT -> UpdateAllGamesDisposition.CONFLICT
                        ManualRefreshStatus.STORAGE_REJECTED,
                        ManualRefreshStatus.INVALID_SOURCE_SET,
                        ManualRefreshStatus.INVALID_CAPTURE,
                        ManualRefreshStatus.ADMISSION_REJECTED,
                        null -> UpdateAllGamesDisposition.FAILED
                    }
                }
            } else {
                val allSourcesConfirmedNotPublished =
                    PrimarySource.ACTIVE_PRIMARY_SOURCES.all { source ->
                        discovery.sourceOutcomes[source] == "NOT_PUBLISHED"
                    }
                when {
                    discovery.status == LatestDrawDiscoveryStatus.NO_DATA &&
                        discovery.inspectedDate == drawDate &&
                        allSourcesConfirmedNotPublished &&
                        drawDate.isBefore(attemptedAt.atZone(LOTOSI_ZONE).toLocalDate()) ->
                        runCatching {
                            drawSyncCheckpoints.markConfirmedNotPublished(
                                query, drawDate, attemptedAt.toEpochMilli()
                            )
                        }.fold(
                            onSuccess = { UpdateAllGamesDisposition.NO_DATA },
                            onFailure = { UpdateAllGamesDisposition.FAILED }
                        )
                    discovery.status == LatestDrawDiscoveryStatus.NO_DATA &&
                        discovery.inspectedDate == drawDate &&
                        allSourcesConfirmedNotPublished ->
                        UpdateAllGamesDisposition.PENDING
                    discovery.status == LatestDrawDiscoveryStatus.PENDING ->
                        UpdateAllGamesDisposition.PENDING
                    discovery.status == LatestDrawDiscoveryStatus.CONFLICT ||
                        discovery.status == LatestDrawDiscoveryStatus.AMBIGUOUS ->
                        UpdateAllGamesDisposition.CONFLICT
                    discovery.status == LatestDrawDiscoveryStatus.NO_DATA ->
                        UpdateAllGamesDisposition.NO_DATA
                    else -> UpdateAllGamesDisposition.FAILED
                }
            }

            aggregate = aggregate.include(disposition)
            processed++
            yield()
        }

        val unprocessedTargets = (backfillPlan.targetDates.size - processed).coerceAtLeast(0)
        val remaining = unprocessedTargets + backfillPlan.skippedCooldownCount +
            aggregate.pending + aggregate.conflicts + aggregate.failed
        val sessionDisposition = when {
            aggregate.failed > 0 -> UpdateAllGamesDisposition.FAILED
            aggregate.conflicts > 0 -> UpdateAllGamesDisposition.CONFLICT
            aggregate.pending > 0 || backfillPlan.skippedCooldownCount > 0 || unprocessedTargets > 0 ->
                UpdateAllGamesDisposition.PENDING
            aggregate.saved > 0 -> UpdateAllGamesDisposition.SAVED
            aggregate.alreadyCurrent > 0 -> UpdateAllGamesDisposition.ALREADY_CURRENT
            aggregate.noData > 0 -> UpdateAllGamesDisposition.NO_DATA
            else -> UpdateAllGamesDisposition.ALREADY_CURRENT
        }
        val storedBeforeRun = backfillPlan.alreadyStoredCount
        val confirmedNotPublishedBeforeRun = backfillPlan.confirmedNotPublishedCount
        val detail = "Quét nguồn ${processed}/${totalMissing} ngày; " +
            "lưu mới ${aggregate.saved}, đã có sẵn ${storedBeforeRun + aggregate.alreadyCurrent}, " +
            "chờ xác minh ${aggregate.pending + backfillPlan.skippedCooldownCount}, " +
            "mâu thuẫn ${aggregate.conflicts}, chưa công bố ${aggregate.noData + confirmedNotPublishedBeforeRun}, " +
            "lỗi ${aggregate.failed}; còn ${remaining} ngày cần xử lý."
        return UpdateAllGamesSessionOutcome(
            disposition = sessionDisposition,
            plan = plan,
            discovery = lastDiscovery,
            refreshReport = lastReport,
            backfillTargetCount = totalMissing,
            backfillProcessedCount = processed,
            remainingBackfillDraws = remaining,
            backfillCounts = aggregate.copy(
                alreadyCurrent = aggregate.alreadyCurrent + storedBeforeRun,
                pending = aggregate.pending + backfillPlan.skippedCooldownCount,
                noData = aggregate.noData + confirmedNotPublishedBeforeRun
            ),
            summaryMessage = detail
        )
    }

    private fun failed(message: String) = UpdateAllGamesSessionOutcome(
        disposition = UpdateAllGamesDisposition.FAILED,
        errorMessage = message,
        backfillCounts = UpdateAllGamesCounts(failed = 1),
        summaryMessage = message
    )

    private companion object {
        const val REQUIRED_SESSION_COUNT = 6
        const val DEFAULT_BACKFILL_DATES_PER_SESSION = 20
        val LOTOSI_ZONE = ZoneId.of("Asia/Ho_Chi_Minh")
    }
}
