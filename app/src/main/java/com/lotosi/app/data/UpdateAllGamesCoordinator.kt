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
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

interface ProductSlotCanonicalHistoryReader {
    fun readSessionHistory(productId: String, drawSlot: String): List<CanonicalDrawHistoryEntry>
}

interface LatestDrawDiscoveryRunner {
    suspend fun discover(query: LatestDrawDiscoveryQuery, fromDate: LocalDate, now: Instant): LatestDrawDiscoveryRun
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
    val errorMessage: String? = null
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
}

data class UpdateAllGamesRunSummary(
    val tasks: List<UpdateAllGamesTask>,
    val completedTasks: Int,
    val counts: UpdateAllGamesCounts,
    val startedAt: Instant,
    val finishedAt: Instant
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
 * App-scoped sequential six-session updater. It contains no presentation state,
 * UI formatting, prediction logic, training activation or promotion behavior.
 * One Mutex prevents overlapping runs across recreated ViewModels.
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
    private val syncDatePlanner: SyncDatePlanner = SyncDatePlanner(drawSyncCheckpoints)
) : UpdateAllGamesRunner {
    private val runMutex = Mutex()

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

            tasks.forEachIndexed { index, task ->
                onEvent(UpdateAllGamesEvent.SessionStarted(task, index + 1, tasks.size))
                val outcome = executeSession(task, onEvent)
                completed += 1
                counts = counts.include(outcome.disposition)
                onEvent(UpdateAllGamesEvent.SessionCompleted(task, outcome, completed, tasks.size, counts))
            }

            val summary = UpdateAllGamesRunSummary(tasks, completed, counts, startedAt, clock.instant())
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
        val plan = try {
            val records = withContext(ioDispatcher) {
                historyReader.readSessionHistory(task.productId, task.drawSlot)
            }
            syncDatePlanner.plan(query, records, now)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return failed(message = "Cập nhật phiên này thất bại an toàn: ${error.message ?: error.javaClass.simpleName}")
        }

        onEvent(UpdateAllGamesEvent.PlanResolved(task, plan))
        val checkDate = plan.date ?: return UpdateAllGamesSessionOutcome(
            if (plan.status == "COOLDOWN") UpdateAllGamesDisposition.PENDING else UpdateAllGamesDisposition.ALREADY_CURRENT,
            plan = plan
        )

        try {
            drawSyncCheckpoints.markAttempt(query, checkDate, now.toEpochMilli())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return failed(plan, message = "Không ghi được checkpoint trước truy vấn: ${error.message ?: error.javaClass.simpleName}")
        }

        val discovery = try {
            latestDrawDiscovery.discover(query, checkDate, now)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return failed(plan, message = "Không hoàn tất được discovery an toàn: ${error.message ?: error.javaClass.simpleName}")
        }

        val candidate = discovery.refreshCandidate
        if (candidate != null) {
            onEvent(UpdateAllGamesEvent.VerificationStarted(task, discovery))
            val report = try {
                manualRefresh.refresh(candidate, discovery.captures, discovery.sourceOutcomes)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                return failed(plan, discovery, "Xác minh/lưu phiên này thất bại an toàn: ${error.message ?: error.javaClass.simpleName}")
            }

            val disposition = when (report.status) {
                ManualRefreshStatus.SAVED -> {
                    try {
                        drawSyncCheckpoints.clear(query, checkDate)
                        UpdateAllGamesDisposition.SAVED
                    } catch (error: Exception) {
                        return failed(plan, discovery, "Đã lưu kết quả nhưng không xóa được checkpoint: ${error.message ?: error.javaClass.simpleName}")
                    }
                }
                ManualRefreshStatus.ALREADY_CURRENT -> {
                    try {
                        drawSyncCheckpoints.clear(query, checkDate)
                        UpdateAllGamesDisposition.ALREADY_CURRENT
                    } catch (error: Exception) {
                        return failed(plan, discovery, "Kết quả đã có nhưng không xóa được checkpoint: ${error.message ?: error.javaClass.simpleName}")
                    }
                }
                ManualRefreshStatus.PENDING -> UpdateAllGamesDisposition.PENDING
                ManualRefreshStatus.CONFLICT -> UpdateAllGamesDisposition.CONFLICT
                else -> UpdateAllGamesDisposition.FAILED
            }
            return UpdateAllGamesSessionOutcome(disposition, plan, discovery, report)
        }

        val everyActiveSourceConfirmedNoDraw =
            PrimarySource.ACTIVE_PRIMARY_SOURCES.all { discovery.sourceOutcomes[it] == "NOT_PUBLISHED" }
        if (discovery.status == LatestDrawDiscoveryStatus.NO_DATA && everyActiveSourceConfirmedNoDraw) {
            try {
                drawSyncCheckpoints.markConfirmedNotPublished(query, checkDate)
            } catch (error: Exception) {
                return failed(plan, discovery, "Không lưu được trạng thái NOT_PUBLISHED: ${error.message ?: error.javaClass.simpleName}")
            }
        }

        val disposition = when (discovery.status) {
            LatestDrawDiscoveryStatus.PENDING -> UpdateAllGamesDisposition.PENDING
            LatestDrawDiscoveryStatus.CONFLICT -> UpdateAllGamesDisposition.CONFLICT
            LatestDrawDiscoveryStatus.NO_DATA -> UpdateAllGamesDisposition.NO_DATA
            else -> UpdateAllGamesDisposition.FAILED
        }
        return UpdateAllGamesSessionOutcome(disposition, plan, discovery)
    }

    private fun failed(
        plan: SyncDatePlan? = null,
        discovery: LatestDrawDiscoveryRun? = null,
        message: String
    ) = UpdateAllGamesSessionOutcome(
        UpdateAllGamesDisposition.FAILED,
        plan = plan,
        discovery = discovery,
        errorMessage = message
    )

    private companion object { const val REQUIRED_SESSION_COUNT = 6 }
}
