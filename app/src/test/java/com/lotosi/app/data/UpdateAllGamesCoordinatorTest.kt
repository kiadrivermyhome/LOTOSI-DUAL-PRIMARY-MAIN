package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LatestDrawDiscoveryReport
import com.lotosi.app.domain.LatestDrawDiscoveryStatus
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.SourceObservation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class UpdateAllGamesCoordinatorTest {
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val now = Instant.parse("2026-12-05T12:00:00Z") // Saturday 19:00 local.
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    @Test
    fun processesExactlySixProductSlotsAndLeavesNotPublishedDatesRetryable() = runBlocking {
        val checkpoints = InMemoryDrawSyncCheckpointStore()
        val history = RecordingHistoryReader()
        val discoveries = mutableListOf<Pair<LatestDrawDiscoveryQuery, LocalDate>>()
        val discoveryRunner = object : LatestDrawDiscoveryRunner {
            override suspend fun discover(
                query: LatestDrawDiscoveryQuery,
                fromDate: LocalDate,
                now: Instant
            ): LatestDrawDiscoveryRun {
                discoveries += query to fromDate
                return noData(query, fromDate)
            }
        }
        val coordinator = coordinator(checkpoints, history, discoveryRunner, RecordingManualRefreshRunner())
        val events = mutableListOf<UpdateAllGamesEvent>()

        val result = coordinator.run { events += it }

        val completed = result as UpdateAllGamesRunResult.Completed
        val expected = listOf(
            "POWER_6_55::EVENING",
            "MAX_3D_PRO::EVENING",
            "MEGA_6_45::EVENING",
            "MAX_3D::EVENING",
            "LOTTO_5_35::DAY_13",
            "LOTTO_5_35::NIGHT_21"
        )
        assertEquals(expected, completed.summary.tasks.map { it.rowId })
        assertEquals(expected, discoveries.map { "${it.first.productId}::${it.first.drawSlot}" })
        assertEquals(6, completed.summary.completedTasks)
        assertEquals(6, completed.summary.counts.noData)
        assertEquals(0, completed.summary.counts.failed)
        assertEquals(6, history.reads.size)
        assertEquals(6, events.filterIsInstance<UpdateAllGamesEvent.SessionStarted>().size)
        assertEquals(6, events.filterIsInstance<UpdateAllGamesEvent.SessionCompleted>().size)

        discoveries.forEach { (query, date) ->
            assertFalse(
                "A scheduled draw reported NOT_PUBLISHED must remain retryable.",
                checkpoints.isConfirmedNotPublished(query, date)
            )
            assertFalse(
                "The existing cooldown prevents an immediate provider re-request.",
                checkpoints.canAttempt(query, date, now.toEpochMilli())
            )
            assertTrue(
                "The same target becomes retryable after the configured cooldown.",
                checkpoints.canAttempt(
                    query,
                    date,
                    now.plusMillis(SharedPreferencesDrawSyncCheckpointStore.DEFAULT_RETRY_COOLDOWN_MS)
                        .toEpochMilli()
                )
            )
        }
    }

    @Test
    fun cooldownOnlyBackfillDoesNotLabelWindowEndAsDrawDate() = runBlocking {
        val checkpoints = InMemoryDrawSyncCheckpointStore()
        val today = now.atZone(zone).toLocalDate()
        val attemptedAt = now.minusMillis(1).toEpochMilli()

        // Put every scheduled date in the planner's 365-day backfill window
        // into cooldown. No exact draw target should remain for any product slot.
        LotteryProduct.entries.forEach { product ->
            product.drawSlots.forEach { slot ->
                val query = LatestDrawDiscoveryQuery(product.productId, slot.slotId)
                var date = today.minusDays(372)
                while (!date.isAfter(today)) {
                    if (!date.isBefore(product.firstDrawDate) &&
                        product.isScheduled(date.dayOfWeek, slot.slotId)
                    ) {
                        checkpoints.markAttempt(query, date, attemptedAt)
                    }
                    date = date.plusDays(1)
                }
            }
        }

        val discoveryRunner = object : LatestDrawDiscoveryRunner {
            override suspend fun discover(
                query: LatestDrawDiscoveryQuery,
                fromDate: LocalDate,
                now: Instant
            ): LatestDrawDiscoveryRun =
                error("Cooldown-only plans must not make provider discovery requests.")
        }
        val coordinator = coordinator(
            checkpoints,
            RecordingHistoryReader(),
            discoveryRunner,
            RecordingManualRefreshRunner()
        )
        val events = mutableListOf<UpdateAllGamesEvent>()

        val result = coordinator.run { events += it }

        assertTrue(result is UpdateAllGamesRunResult.Completed)
        val plans = events.filterIsInstance<UpdateAllGamesEvent.PlanResolved>()
        assertEquals(6, plans.size)
        plans.forEach { event ->
            assertEquals("COOLDOWN", event.plan.status)
            assertEquals(null, event.plan.date)
            assertEquals(
                "A cooldown window end is not an exact scheduled draw date.",
                null,
                event.plan.inspectedDate
            )
        }
        assertEquals(
            6,
            events.filterIsInstance<UpdateAllGamesEvent.SessionCompleted>()
                .count { it.outcome.disposition == UpdateAllGamesDisposition.PENDING }
        )
    }

    @Test
    fun appScopedMutexRejectsOverlapAndCancellationStopsBeforeNextSession() = runBlocking {
        val checkpoints = InMemoryDrawSyncCheckpointStore()
        val enteredDiscovery = CompletableDeferred<Pair<LatestDrawDiscoveryQuery, LocalDate>>()
        val discoveryRunner = object : LatestDrawDiscoveryRunner {
            override suspend fun discover(
                query: LatestDrawDiscoveryQuery,
                fromDate: LocalDate,
                now: Instant
            ): LatestDrawDiscoveryRun {
                enteredDiscovery.complete(query to fromDate)
                awaitCancellation()
            }
        }
        val coordinator = coordinator(
            checkpoints,
            RecordingHistoryReader(),
            discoveryRunner,
            RecordingManualRefreshRunner()
        )
        val events = mutableListOf<UpdateAllGamesEvent>()
        val first = async { coordinator.run { events += it } }
        val (firstQuery, firstDate) = withTimeout(5_000) { enteredDiscovery.await() }

        var busyEventSeen = false
        val overlapping = coordinator.run {
            if (it == UpdateAllGamesEvent.AlreadyRunning) busyEventSeen = true
        }
        assertEquals(UpdateAllGamesRunResult.AlreadyRunning, overlapping)
        assertTrue(busyEventSeen)
        assertEquals(1, events.filterIsInstance<UpdateAllGamesEvent.SessionStarted>().size)
        assertEquals(
            "POWER_6_55",
            events.filterIsInstance<UpdateAllGamesEvent.SessionStarted>().single().task.productId
        )

        first.cancelAndJoin()
        assertTrue(first.isCancelled)
        assertFalse(checkpoints.canAttempt(firstQuery, firstDate, now.toEpochMilli()))
        assertEquals(1, events.filterIsInstance<UpdateAllGamesEvent.SessionStarted>().size)
        assertTrue(events.none { it is UpdateAllGamesEvent.RunCompleted })
    }

    @Test
    fun prefetchedDiscoveryCapturesAreForwardedAndCheckpointPolicyMatchesAdmissionOutcome() = runBlocking {
        val checkpoints = InMemoryDrawSyncCheckpointStore()
        val dates = linkedMapOf<LatestDrawDiscoveryQuery, LocalDate>()
        val expectedCaptureLists = mutableListOf<List<PrimarySourceCapture>>()
        val discoveryRunner = object : LatestDrawDiscoveryRunner {
            override suspend fun discover(
                query: LatestDrawDiscoveryQuery,
                fromDate: LocalDate,
                now: Instant
            ): LatestDrawDiscoveryRun {
                dates[query] = fromDate
                val identity = identity(query, fromDate)
                val captures = buildCaptures(identity)
                expectedCaptureLists += captures
                val outcomes = linkedMapOf(
                    PrimarySource.XSKT_COM_VN to "CAPTURED",
                    PrimarySource.MINH_CHINH to "CAPTURED",
                    PrimarySource.MINH_NGOC_NET_VN to "UNAVAILABLE: fixture"
                )
                val report = LatestDrawDiscoveryReport(
                    query = query,
                    status = LatestDrawDiscoveryStatus.QUORUM_TRUE,
                    latestDrawAt = identity.drawAt,
                    candidateIdentities = listOf(identity),
                    latestObservations = emptyList(),
                    verification = null,
                    ignoredObservationCount = 0,
                    reason = "Fixture quorum candidate"
                )
                return LatestDrawDiscoveryRun(
                    query = query,
                    status = LatestDrawDiscoveryStatus.QUORUM_TRUE,
                    inspectedDate = fromDate,
                    report = report,
                    sourceOutcomes = outcomes,
                    reason = report.reason,
                    captures = captures
                )
            }
        }
        val statuses = listOf(
            ManualRefreshStatus.SAVED,
            ManualRefreshStatus.ALREADY_CURRENT,
            ManualRefreshStatus.PENDING,
            ManualRefreshStatus.CONFLICT,
            ManualRefreshStatus.STORAGE_REJECTED,
            ManualRefreshStatus.SAVED
        )
        val forwarded = mutableListOf<List<PrimarySourceCapture>>()
        val manualRunner = object : ManualRefreshRunner {
            override suspend fun refresh(
                identity: DrawIdentity,
                preFetchedCaptures: List<PrimarySourceCapture>,
                preFetchedOutcomes: Map<PrimarySource, String>
            ): ManualRefreshReport {
                forwarded += preFetchedCaptures
                val status = statuses[forwarded.lastIndex]
                return ManualRefreshReport(
                    identity = identity,
                    status = status,
                    verification = null,
                    sourceOutcomes = preFetchedOutcomes,
                    evidenceRecordIds = emptyMap(),
                    detail = "fixture status"
                )
            }
        }
        val coordinator = coordinator(checkpoints, RecordingHistoryReader(), discoveryRunner, manualRunner)

        val result = coordinator.run()

        val summary = (result as UpdateAllGamesRunResult.Completed).summary
        assertEquals(2, summary.counts.saved)
        assertEquals(1, summary.counts.alreadyCurrent)
        assertEquals(1, summary.counts.pending)
        assertEquals(1, summary.counts.conflicts)
        assertEquals(1, summary.counts.failed)
        assertEquals(6, forwarded.size)
        assertEquals(6, expectedCaptureLists.size)
        expectedCaptureLists.forEachIndexed { index, captures ->
            assertTrue("Discovery captures must be passed by identity without refetch.", captures === forwarded[index])
        }

        val expectedCanAttempt = listOf(true, true, false, false, false, true)
        dates.entries.forEachIndexed { index, entry ->
            assertEquals(
                expectedCanAttempt[index],
                checkpoints.canAttempt(entry.key, entry.value, now.toEpochMilli())
            )
        }
    }

    private fun coordinator(
        checkpoints: InMemoryDrawSyncCheckpointStore,
        history: ProductSlotCanonicalHistoryReader,
        discovery: LatestDrawDiscoveryRunner,
        manual: ManualRefreshRunner
    ) = UpdateAllGamesCoordinator(
        getProductCatalog = GetProductCatalogUseCase(),
        historyReader = history,
        latestDrawDiscovery = discovery,
        manualRefresh = manual,
        drawSyncCheckpoints = checkpoints,
        clock = clock,
        maxBackfillDatesPerSession = 1
    )

    private class RecordingHistoryReader : ProductSlotCanonicalHistoryReader {
        val reads = mutableListOf<String>()
        override fun readSessionHistory(productId: String, drawSlot: String): List<CanonicalDrawHistoryEntry> {
            reads += "$productId::$drawSlot"
            return emptyList()
        }
    }

    private class RecordingManualRefreshRunner : ManualRefreshRunner {
        override suspend fun refresh(
            identity: DrawIdentity,
            preFetchedCaptures: List<PrimarySourceCapture>,
            preFetchedOutcomes: Map<PrimarySource, String>
        ) = ManualRefreshReport(
            identity,
            ManualRefreshStatus.PENDING,
            null,
            preFetchedOutcomes,
            emptyMap(),
            "Unused fixture"
        )
    }

    private fun noData(query: LatestDrawDiscoveryQuery, date: LocalDate) = LatestDrawDiscoveryRun(
        query = query,
        status = LatestDrawDiscoveryStatus.NO_DATA,
        inspectedDate = null,
        report = null,
        sourceOutcomes = PrimarySource.ACTIVE_PRIMARY_SOURCES.associateWith { "NOT_PUBLISHED" },
        reason = "No published fixture",
        captures = emptyList()
    )

    private fun identity(query: LatestDrawDiscoveryQuery, date: LocalDate): DrawIdentity {
        val product = com.lotosi.app.domain.LotteryProduct.entries.single { it.productId == query.productId }
        val slot = product.drawSlots.single { it.slotId == query.drawSlot }
        return DrawIdentity(
            productId = query.productId,
            drawId = "fixture-${query.productId}-${query.drawSlot}-${date}",
            drawAt = date.atTime(slot.windowStart).atZone(zone).toInstant(),
            drawSlot = query.drawSlot
        )
    }

    private fun buildCaptures(identity: DrawIdentity): List<PrimarySourceCapture> {
        val payload = LotteryResultPayload.NumberDraw(
            productId = identity.productId,
            mainNumbers = listOf("1", "2", "3", "4", "5", "6")
        )
        return PrimarySource.ACTIVE_PRIMARY_SOURCES.take(2).map { source ->
            val raw = "fixture|${source.name}|${identity.drawId}".toByteArray()
            PrimarySourceCapture(
                observation = SourceObservation(
                    source = source,
                    identity = identity,
                    normalizedResult = "1,2,3,4,5,6",
                    retrievedAt = identity.drawAt.plusSeconds(60),
                    parserVersion = "update-all-coordinator-test-v1",
                    sha256 = "a".repeat(64)
                ),
                sourceUrl = "https://fixture.invalid/${source.name}",
                rawEvidence = raw,
                payload = payload,
                requestedUrl = "https://fixture.invalid/${source.name}/${identity.drawId}",
                httpStatusCode = 200,
                responseHeaders = emptyMap()
            )
        }
    }
}
