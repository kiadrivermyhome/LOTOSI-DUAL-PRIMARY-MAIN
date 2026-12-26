package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.DrawIdSequenceAuditor
import com.lotosi.app.domain.DatasetSnapshotScope
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LatestDrawDiscoveryStatus
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.LOTOSITime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.coroutines.flow.StateFlow
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

interface ProductSlotCanonicalHistoryReader {
    fun readSessionHistory(productId: String, drawSlot: String): List<CanonicalDrawHistoryEntry>
}

interface LatestDrawDiscoveryRunner {
    /** Reads the provider's product index; fromDate is only a freshness guard, not a draw expectation. */
    suspend fun discover(query: LatestDrawDiscoveryQuery, fromDate: LocalDate, now: Instant): LatestDrawDiscoveryRun

    /** Exact-date lookup is retained only for audit/recovery tools; not used to infer missing draws. */
    suspend fun discoverExact(
        query: LatestDrawDiscoveryQuery,
        drawDate: LocalDate,
        now: Instant
    ): LatestDrawDiscoveryRun = discover(query, drawDate, now)

    /** Requests one exact natural draw ID from the product index. */
    suspend fun discoverByDrawId(
        query: LatestDrawDiscoveryQuery,
        targetDrawId: String,
        now: Instant
    ): LatestDrawDiscoveryRun = discover(
        query,
        LocalDate.now(LOTOSITime.zoneId),
        now
    )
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
    /** Number of natural draw IDs found between verified neighbouring IDs. */
    val backfillTargetCount: Int = 0,
    val backfillProcessedCount: Int = 0,
    /** Remaining natural draw IDs that have not yet been reconciled. */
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
        /** Source-confirmed draw date for display only; it is not a lookup key. */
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

data class UpdateAllGamesRunProgress(
    val isRunning: Boolean = false,
    val totalTasks: Int = 6,
    val completedTasks: Int = 0,
    val currentTask: UpdateAllGamesTask? = null,
    val startedAt: Instant? = null,
    val completedAt: Instant? = null,
    val counts: UpdateAllGamesCounts = UpdateAllGamesCounts(),
    val summary: String = "Chưa chạy cập nhật."
)

interface UpdateAllGamesRunProgressSource {
    val runProgress: StateFlow<UpdateAllGamesRunProgress>
}

interface UpdateAllGamesRunner {
    suspend fun run(onEvent: suspend (UpdateAllGamesEvent) -> Unit = {}): UpdateAllGamesRunResult
}

/**
 * App-scoped ID-first updater.
 *
 * It discovers the largest published natural draw ID on each product/slot
 * index. Historical repair targets only exact missing IDs between verified
 * neighbouring IDs. Calendar dates, weekdays and elapsed time are never
 * generated as expected draws or backfill targets.
 *
 * Lotto 5/35 history is read product-wide across DAY_13 and NIGHT_21 for
 * sequence audit; each source lookup and canonical result keeps its actual slot.
 */
class UpdateAllGamesCoordinator(
    private val getProductCatalog: GetProductCatalogUseCase,
    private val historyReader: ProductSlotCanonicalHistoryReader,
    private val latestDrawDiscovery: LatestDrawDiscoveryRunner,
    private val manualRefresh: ManualRefreshRunner,
    @Suppress("UNUSED_PARAMETER")
    private val drawSyncCheckpoints: DrawSyncCheckpointStore,
    private val clock: Clock = LOTOSITime.systemClock(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val syncDatePlanner: SyncDatePlanner = SyncDatePlanner(),
    private val maxBackfillDatesPerSession: Int = DEFAULT_MISSING_ID_BATCH_SIZE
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
            val tasks = getProductCatalog().map { product ->
                val scope = if (product == LotteryProduct.LOTTO_5_35) {
                    DatasetSnapshotScope.ALL_SESSIONS
                } else {
                    product.drawSlots.singleOrNull()?.slotId
                        ?: return UpdateAllGamesRunResult.Rejected(
                            "TỪ CHỐI: ${product.productId} phải có đúng một slot quay đã cấu hình."
                        )
                }
                UpdateAllGamesTask(product.productId, product.displayName, scope)
            }.distinctBy { it.rowId }

            if (tasks.size != REQUIRED_PRODUCT_SCOPE_COUNT) {
                val reason = "TỪ CHỐI: danh mục phải có đúng ${REQUIRED_PRODUCT_SCOPE_COUNT} luồng sản phẩm."
                onEvent(UpdateAllGamesEvent.Rejected(reason))
                return UpdateAllGamesRunResult.Rejected(reason)
            }

            val startedAt = clock.instant()
            onEvent(UpdateAllGamesEvent.RunStarted(tasks, startedAt))
            var counts = UpdateAllGamesCounts()
            var completed = 0
            var remainingMissingIds = 0

            tasks.forEachIndexed { index, task ->
                onEvent(UpdateAllGamesEvent.SessionStarted(task, index + 1, tasks.size))
                val outcome = executeSession(task, onEvent)
                completed += 1
                counts = counts.plus(outcome.backfillCounts)
                remainingMissingIds += outcome.remainingBackfillDraws
                onEvent(UpdateAllGamesEvent.SessionCompleted(task, outcome, completed, tasks.size, counts))
            }

            val summary = UpdateAllGamesRunSummary(
                tasks = tasks,
                completedTasks = completed,
                counts = counts,
                startedAt = startedAt,
                finishedAt = clock.instant(),
                remainingBackfillDraws = remainingMissingIds
            )
            onEvent(UpdateAllGamesEvent.RunCompleted(summary))
            return UpdateAllGamesRunResult.Completed(summary)
        } finally {
            runMutex.unlock()
        }
    }

    private suspend fun readProductHistory(product: LotteryProduct): List<CanonicalDrawHistoryEntry> =
        withContext(ioDispatcher) {
            product.drawSlots.flatMap { slot ->
                historyReader.readSessionHistory(product.productId, slot.slotId)
            }.sortedWith { first, second ->
                val firstValid = DrawIdSequenceAuditor.isNaturalDrawId(first.identity.drawId)
                val secondValid = DrawIdSequenceAuditor.isNaturalDrawId(second.identity.drawId)
                when {
                    firstValid && secondValid ->
                        DrawIdSequenceAuditor.compareNaturalDrawIds(first.identity.drawId, second.identity.drawId)
                    firstValid -> -1
                    secondValid -> 1
                    else -> first.identity.drawId.compareTo(second.identity.drawId)
                }
            }
        }

    private suspend fun executeSession(
        task: UpdateAllGamesTask,
        onEvent: suspend (UpdateAllGamesEvent) -> Unit
    ): UpdateAllGamesSessionOutcome {
        val product = LotteryProduct.entries.singleOrNull { it.productId == task.productId }
            ?: return failed("Unknown LOTOSI product: ${task.productId}")
        val query = LatestDrawDiscoveryQuery(
            task.productId,
            if (product == LotteryProduct.LOTTO_5_35) DatasetSnapshotScope.ALL_SESSIONS else task.drawSlot
        )
        var records = try {
            readProductHistory(product)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return failed("Không đọc được Canonical History: ${error.message ?: error.javaClass.simpleName}")
        }

        val initialPlan = syncDatePlanner.plan(query, records, clock.instant())
        onEvent(UpdateAllGamesEvent.PlanResolved(task, initialPlan))

        val now = clock.instant()
        val discovery = try {
            latestDrawDiscovery.discover(query, now.atZone(LOTOSI_ZONE).toLocalDate(), now)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return failed("Provider index discovery failed: ${error.message ?: error.javaClass.simpleName}")
        }

        var aggregate = UpdateAllGamesCounts()
        var lastDiscovery = discovery
        var lastReport: ManualRefreshReport? = null
        val candidate = discovery.refreshCandidate
        // Persist any unambiguous source captures even before quorum is reached.
        // ManualRefreshCoordinator writes immutable evidence/audit records but
        // never writes Canonical History unless its own exact 2-of-4 gate passes.
        val evidenceCandidate = candidate
            ?: discovery.report?.candidateIdentities?.singleOrNull()
        if (evidenceCandidate != null && discovery.captures.isNotEmpty()) {
            val candidateSlotValid = product.drawSlots.any { it.slotId == evidenceCandidate.drawSlot }
            if (evidenceCandidate.productId != task.productId || !candidateSlotValid ||
                !DrawIdSequenceAuditor.isNaturalDrawId(evidenceCandidate.drawId)
            ) {
                aggregate = aggregate.include(UpdateAllGamesDisposition.CONFLICT)
            } else {
                val sameNumericId = records.filter {
                    it.identity.productId == evidenceCandidate.productId &&
                        DrawIdSequenceAuditor.isNaturalDrawId(it.identity.drawId) &&
                        DrawIdSequenceAuditor.compareNaturalDrawIds(
                            it.identity.drawId, evidenceCandidate.drawId
                        ) == 0
                }
                when {
                    sameNumericId.any { it.identity.drawSlot == evidenceCandidate.drawSlot } ->
                        aggregate = aggregate.include(UpdateAllGamesDisposition.ALREADY_CURRENT)
                    sameNumericId.isNotEmpty() ->
                        aggregate = aggregate.include(UpdateAllGamesDisposition.CONFLICT)
                    else -> {
                        onEvent(UpdateAllGamesEvent.VerificationStarted(task, discovery))
                        val report = try {
                            manualRefresh.refresh(
                                evidenceCandidate,
                                discovery.captures,
                                discovery.sourceOutcomes
                            )
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        }
                        lastReport = report
                        aggregate = aggregate.include(report.toDisposition())
                    }
                }
            }
        } else {
            aggregate = aggregate.include(discovery.toDisposition())
        }

        records = try {
            readProductHistory(product)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return failed("Không đọc lại được Canonical History: ${error.message ?: error.javaClass.simpleName}")
        }
        var observedDrawIds = discovery.observedDrawIds
            .filter(DrawIdSequenceAuditor::isNaturalDrawId)
            .distinctBy { it.toBigInteger() }
            .sortedWith(DrawIdSequenceAuditor::compareNaturalDrawIds)
        var sequencePlan = syncDatePlanner.plan(
            query,
            records,
            clock.instant(),
            observedDrawIds,
            quorumLatestDrawId = candidate?.drawId
        )
        // The newest candidate is handled by the index-discovery pass above.
        // The independent exact-ID backfill batch then retrieves up to 20 older IDs.
        val targets = sequencePlan.missingDrawIds
            .asSequence()
            .filterNot { targetId ->
                candidate != null &&
                    DrawIdSequenceAuditor.compareNaturalDrawIds(targetId, candidate.drawId) == 0
            }
            .take(maxBackfillDatesPerSession)
            .toList()
        var processed = 0

        for (targetId in targets) {
            val targetQuery = LatestDrawDiscoveryQuery(
                product.productId,
                if (product == LotteryProduct.LOTTO_5_35) {
                    DatasetSnapshotScope.ALL_SESSIONS
                } else {
                    product.drawSlots.single().slotId
                }
            )
            val targeted = try {
                latestDrawDiscovery.discoverByDrawId(targetQuery, targetId, clock.instant())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                aggregate = aggregate.include(UpdateAllGamesDisposition.PENDING)
                processed += 1
                continue
            }
            lastDiscovery = targeted
            observedDrawIds = (observedDrawIds + targeted.observedDrawIds)
                .filter(DrawIdSequenceAuditor::isNaturalDrawId)
                .distinctBy { it.toBigInteger() }
                .sortedWith(DrawIdSequenceAuditor::compareNaturalDrawIds)
            // A single unambiguous exact identity is sufficient to persist
            // successful raw captures/audit while the 2-of-4 result is pending.
            val exact = targeted.refreshCandidate
                ?: targeted.report?.candidateIdentities?.singleOrNull()
            val disposition = when {
                exact != null &&
                    targeted.captures.isNotEmpty() &&
                    exact.productId == product.productId &&
                    product.drawSlots.any { it.slotId == exact.drawSlot } &&
                    DrawIdSequenceAuditor.isNaturalDrawId(exact.drawId) &&
                    DrawIdSequenceAuditor.compareNaturalDrawIds(exact.drawId, targetId) == 0 -> {
                    val existingIds = records.filter {
                        it.identity.productId == exact.productId &&
                            DrawIdSequenceAuditor.isNaturalDrawId(it.identity.drawId) &&
                            DrawIdSequenceAuditor.compareNaturalDrawIds(it.identity.drawId, exact.drawId) == 0
                    }
                    when {
                        existingIds.any { it.identity.drawSlot == exact.drawSlot } ->
                            UpdateAllGamesDisposition.ALREADY_CURRENT
                        existingIds.isNotEmpty() ->
                            UpdateAllGamesDisposition.CONFLICT
                        else -> {
                            onEvent(UpdateAllGamesEvent.VerificationStarted(task, targeted))
                            val report = try {
                                manualRefresh.refresh(exact, targeted.captures, targeted.sourceOutcomes)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                null
                            }
                            if (report != null) lastReport = report
                            report.toDisposition()
                        }
                    }
                }
                targeted.status == LatestDrawDiscoveryStatus.CONFLICT ||
                    targeted.status == LatestDrawDiscoveryStatus.AMBIGUOUS ->
                    UpdateAllGamesDisposition.CONFLICT
                else -> UpdateAllGamesDisposition.PENDING
            }
            aggregate = aggregate.include(disposition)
            processed += 1
            yield()

            records = try {
                readProductHistory(product)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                return failed("Không đọc lại được dữ liệu sau backfill ID: ${error.message ?: error.javaClass.simpleName}")
            }
            sequencePlan = syncDatePlanner.plan(
                query,
                records,
                clock.instant(),
                observedDrawIds,
                quorumLatestDrawId = candidate?.drawId
            )
            if (sequencePlan.missingDrawIds.isEmpty()) break
        }

        // The sequence is re-audited after every exact-ID attempt. A provider
        // observation is not canonical until exact 2-of-4 admission persists it.
        if (sequencePlan.missingDrawIds.isNotEmpty() &&
            aggregate.pending == 0 && aggregate.conflicts == 0 && aggregate.failed == 0
        ) {
            aggregate = aggregate.include(UpdateAllGamesDisposition.PENDING)
        }

        val missingCount = sequencePlan.sequenceAudit?.missingDrawIdCount
            ?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt() ?: 0
        val remaining = sequencePlan.missingDrawIds.size
        val sessionDisposition = when {
            aggregate.failed > 0 -> UpdateAllGamesDisposition.FAILED
            aggregate.conflicts > 0 -> UpdateAllGamesDisposition.CONFLICT
            aggregate.pending > 0 || !sequencePlan.windowComplete ->
                UpdateAllGamesDisposition.PENDING
            aggregate.saved > 0 -> UpdateAllGamesDisposition.SAVED
            aggregate.alreadyCurrent > 0 -> UpdateAllGamesDisposition.ALREADY_CURRENT
            aggregate.noData > 0 -> UpdateAllGamesDisposition.NO_DATA
            else -> UpdateAllGamesDisposition.PENDING
        }
        val audit = sequencePlan.sequenceAudit
        val detail = buildString {
            append("Nguồn index + mã kỳ tự nhiên: lưu mới ${aggregate.saved}, đã có ${aggregate.alreadyCurrent}, ")
            append("chờ xác minh ${aggregate.pending}, mâu thuẫn ${aggregate.conflicts}, lỗi ${aggregate.failed}. ")
            if (audit != null) {
                append("Chuỗi ${audit.firstDrawId ?: "—"} → ${audit.lastDrawId ?: "—"}; ")
                append("thiếu ${audit.missingDrawIdCount} mã kỳ.")
                if (audit.missingDrawIdPreview.isNotEmpty()) {
                    append(" Mã cần tra: ${audit.missingDrawIdPreview.joinToString(", ")}.")
                }
            }
            append(" ${sequencePlan.reason}")
        }

        return UpdateAllGamesSessionOutcome(
            disposition = sessionDisposition,
            plan = sequencePlan,
            discovery = lastDiscovery,
            refreshReport = lastReport,
            backfillTargetCount = targets.size,
            backfillProcessedCount = processed,
            remainingBackfillDraws = remaining,
            backfillCounts = aggregate,
            summaryMessage = detail
        )
    }

    private fun ManualRefreshReport?.toDisposition(): UpdateAllGamesDisposition = when (this?.status) {
        ManualRefreshStatus.SAVED -> UpdateAllGamesDisposition.SAVED
        ManualRefreshStatus.ALREADY_CURRENT -> UpdateAllGamesDisposition.ALREADY_CURRENT
        ManualRefreshStatus.PENDING -> UpdateAllGamesDisposition.PENDING
        ManualRefreshStatus.CONFLICT -> UpdateAllGamesDisposition.CONFLICT
        ManualRefreshStatus.STORAGE_REJECTED,
        ManualRefreshStatus.INVALID_SOURCE_SET,
        ManualRefreshStatus.INVALID_CAPTURE,
        ManualRefreshStatus.ADMISSION_REJECTED,
        null -> UpdateAllGamesDisposition.FAILED
    }

    private fun LatestDrawDiscoveryRun.toDisposition(): UpdateAllGamesDisposition = when (status) {
        LatestDrawDiscoveryStatus.QUORUM_TRUE -> UpdateAllGamesDisposition.PENDING
        LatestDrawDiscoveryStatus.PENDING,
        LatestDrawDiscoveryStatus.NO_DATA -> UpdateAllGamesDisposition.PENDING
        LatestDrawDiscoveryStatus.CONFLICT,
        LatestDrawDiscoveryStatus.AMBIGUOUS -> UpdateAllGamesDisposition.CONFLICT
        LatestDrawDiscoveryStatus.INVALID_QUERY -> UpdateAllGamesDisposition.FAILED
    }

    private fun failed(message: String) = UpdateAllGamesSessionOutcome(
        disposition = UpdateAllGamesDisposition.FAILED,
        errorMessage = message,
        backfillCounts = UpdateAllGamesCounts(failed = 1),
        summaryMessage = message
    )

    private companion object {
        const val REQUIRED_PRODUCT_SCOPE_COUNT = 5
        const val DEFAULT_MISSING_ID_BATCH_SIZE = 20
        val LOTOSI_ZONE = LOTOSITime.zoneId
    }
}
