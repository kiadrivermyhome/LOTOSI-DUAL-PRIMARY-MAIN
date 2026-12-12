package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LatestDrawDiscoveryReport
import com.lotosi.app.domain.LatestDrawDiscoveryStatus
import com.lotosi.app.domain.LotteryDataPool
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.SourceObservation
import com.lotosi.app.domain.VerificationStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class UpdateAllGamesCoordinatorTest {
    private val now = Instant.parse("2026-12-11T00:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    @Test
    fun processesFiveProductStreamsAndCombinesLottoSessionsWithoutDateTargets() = runBlocking {
        val history = MutableHistoryReader()
        val discoveries = mutableListOf<LatestDrawDiscoveryQuery>()
        val runner = object : LatestDrawDiscoveryRunner {
            override suspend fun discover(
                query: LatestDrawDiscoveryQuery,
                fromDate: LocalDate,
                now: Instant
            ): LatestDrawDiscoveryRun {
                discoveries += query
                return noData(query)
            }
        }
        val coordinator = coordinator(history, runner, SavingManualRunner(history))
        val events = mutableListOf<UpdateAllGamesEvent>()

        val result = coordinator.run { events += it }

        val summary = (result as UpdateAllGamesRunResult.Completed).summary
        val expected = listOf(
            "POWER_6_55::EVENING",
            "MAX_3D_PRO::EVENING",
            "MEGA_6_45::EVENING",
            "MAX_3D::EVENING",
            "LOTTO_5_35::ALL_SESSIONS"
        )
        assertEquals(expected, summary.tasks.map { it.rowId })
        val expectedDiscoveryQueries = listOf(
            "POWER_6_55::EVENING",
            "MAX_3D_PRO::EVENING",
            "MEGA_6_45::EVENING",
            "MAX_3D::EVENING",
            "LOTTO_5_35::ALL_SESSIONS"
        )
        assertEquals(expectedDiscoveryQueries, discoveries.map { "${it.productId}::${it.drawSlot}" })
        assertEquals(5, summary.completedTasks)
        assertEquals(5, summary.counts.pending)
        assertEquals(0, summary.counts.failed)
        assertEquals(5, events.filterIsInstance<UpdateAllGamesEvent.PlanResolved>().size)
        events.filterIsInstance<UpdateAllGamesEvent.PlanResolved>().forEach { event ->
            assertNull("A sync plan must never contain a calendar draw target.", event.plan.date)
            assertNull(event.plan.inspectedDate)
            assertEquals("DISCOVER_LATEST_ID", event.plan.status)
        }
    }

    @Test
    fun missingNaturalIDIsFetchedByExactIDAndNotByCalendarDate() = runBlocking {
        val history = MutableHistoryReader()
        history.add(record("POWER_6_55", "EVENING", "01430", "2026-11-27T11:00:00Z"))
        history.add(record("POWER_6_55", "EVENING", "01432", "2026-12-06T11:00:00Z"))

        val exactIdRequests = mutableListOf<Pair<LatestDrawDiscoveryQuery, String>>()
        val runner = object : LatestDrawDiscoveryRunner {
            override suspend fun discover(
                query: LatestDrawDiscoveryQuery,
                fromDate: LocalDate,
                now: Instant
            ): LatestDrawDiscoveryRun = when (query.productId) {
                "POWER_6_55" -> quorum(query, identity("POWER_6_55", "EVENING", "01432", "2026-12-06T11:00:00Z"))
                else -> noData(query)
            }

            override suspend fun discoverByDrawId(
                query: LatestDrawDiscoveryQuery,
                targetDrawId: String,
                now: Instant
            ): LatestDrawDiscoveryRun {
                exactIdRequests += query to targetDrawId
                return if (query.productId == "POWER_6_55" &&
                    query.drawSlot == "EVENING" && targetDrawId == "01431"
                ) {
                    quorum(query, identity("POWER_6_55", "EVENING", "01431", "2026-12-02T11:00:00Z"))
                } else {
                    noData(query)
                }
            }
        }
        val refresh = SavingManualRunner(history)
        val coordinator = coordinator(history, runner, refresh)
        val completedSessions = mutableListOf<UpdateAllGamesEvent.SessionCompleted>()

        val result = coordinator.run { event ->
            if (event is UpdateAllGamesEvent.SessionCompleted &&
                event.task.productId == "POWER_6_55"
            ) {
                completedSessions += event
            }
        }
        val summary = (result as UpdateAllGamesRunResult.Completed).summary
        val power = history.readSessionHistory("POWER_6_55", "EVENING")
        val requestedIds = exactIdRequests.map { it.second }

        assertEquals(20, requestedIds.size) // exact-ID backfill batch is capped at 20
        assertEquals("01431", requestedIds.first())
        assertEquals("01411", requestedIds.last())
        assertTrue(requestedIds.zipWithNext().all { (newer, older) ->
            com.lotosi.app.domain.DrawIdSequenceAuditor.compareNaturalDrawIds(newer, older) > 0
        })
        assertEquals(listOf("01430", "01431", "01432"), power.map { it.identity.drawId }.sorted())
        assertEquals(listOf("01431"), refresh.savedIds)
        assertTrue(summary.remainingBackfillDraws > 0)
        assertTrue(summary.counts.saved >= 1)
        assertEquals(1, completedSessions.size)
        val powerOutcome = completedSessions.single().outcome
        assertEquals(20, powerOutcome.backfillTargetCount)
        assertEquals(20, powerOutcome.backfillProcessedCount)
        assertEquals(158, powerOutcome.remainingBackfillDraws)
        assertFalse(powerOutcome.plan?.windowComplete == true)
        val powerEvent = summary.tasks.first { it.productId == "POWER_6_55" }
        assertEquals("POWER_6_55::EVENING", powerEvent.rowId)
    }

    @Test
    fun pendingLatestCaptureIsPersistedForRetryWithoutCanonicalWrite() = runBlocking {
        val history = MutableHistoryReader()
        val latest = identity("POWER_6_55", "EVENING", "01432", "2026-12-06T11:00:00Z")
        val runner = object : LatestDrawDiscoveryRunner {
            override suspend fun discover(
                query: LatestDrawDiscoveryQuery,
                fromDate: LocalDate,
                now: Instant
            ): LatestDrawDiscoveryRun = if (query.productId == "POWER_6_55") {
                pending(query, latest)
            } else {
                noData(query)
            }
        }
        val refresh = RecordingPendingManualRunner()
        val coordinator = coordinator(history, runner, refresh)

        coordinator.run()

        assertEquals(1, refresh.calls.size)
        assertEquals(latest, refresh.calls.single().identity)
        assertEquals(listOf(PrimarySource.XSKT_COM_VN), refresh.calls.single().sources)
        assertTrue("A PENDING source capture must not create Canonical History.", 
            history.readSessionHistory("POWER_6_55", "EVENING").isEmpty())
    }

    @Test
    fun pendingHistoricalTargetCaptureIsPersistedBeforeTheNextBatchRun() = runBlocking {
        val history = MutableHistoryReader()
        history.add(record("POWER_6_55", "EVENING", "01430", "2026-11-27T11:00:00Z"))
        history.add(record("POWER_6_55", "EVENING", "01432", "2026-12-06T11:00:00Z"))
        val latest = identity("POWER_6_55", "EVENING", "01432", "2026-12-06T11:00:00Z")
        val target = identity("POWER_6_55", "EVENING", "01431", "2026-12-02T11:00:00Z")
        val requestedIds = mutableListOf<String>()
        val runner = object : LatestDrawDiscoveryRunner {
            override suspend fun discover(
                query: LatestDrawDiscoveryQuery,
                fromDate: LocalDate,
                now: Instant
            ): LatestDrawDiscoveryRun = if (query.productId == "POWER_6_55") {
                quorum(query, latest)
            } else {
                noData(query)
            }

            override suspend fun discoverByDrawId(
                query: LatestDrawDiscoveryQuery,
                targetDrawId: String,
                now: Instant
            ): LatestDrawDiscoveryRun {
                requestedIds += targetDrawId
                return if (query.productId == "POWER_6_55" && targetDrawId == "01431") {
                    pending(query, target)
                } else {
                    noData(query)
                }
            }
        }
        val refresh = RecordingPendingManualRunner()
        val coordinator = coordinator(history, runner, refresh)

        coordinator.run()

        assertEquals(20, requestedIds.size)
        assertEquals("01431", requestedIds.first())
        assertEquals(1, refresh.calls.size)
        assertEquals(target, refresh.calls.single().identity)
        assertEquals(listOf(PrimarySource.XSKT_COM_VN), refresh.calls.single().sources)
        assertEquals(
            listOf("01430", "01432"),
            history.readSessionHistory("POWER_6_55", "EVENING").map { it.identity.drawId }.sorted()
        )
    }

    @Test
    fun appScopedMutexRejectsOverlapAndCancellationStopsBeforeNextSlot() = runBlocking {
        val history = MutableHistoryReader()
        val enteredDiscovery = CompletableDeferred<LatestDrawDiscoveryQuery>()
        val runner = object : LatestDrawDiscoveryRunner {
            override suspend fun discover(
                query: LatestDrawDiscoveryQuery,
                fromDate: LocalDate,
                now: Instant
            ): LatestDrawDiscoveryRun {
                enteredDiscovery.complete(query)
                awaitCancellation()
            }
        }
        val coordinator = coordinator(history, runner, SavingManualRunner(history))
        val events = mutableListOf<UpdateAllGamesEvent>()
        val first = async { coordinator.run { events += it } }
        val firstQuery = withTimeout(5_000) { enteredDiscovery.await() }

        var busyEventSeen = false
        val overlapping = coordinator.run {
            if (it == UpdateAllGamesEvent.AlreadyRunning) busyEventSeen = true
        }
        assertEquals(UpdateAllGamesRunResult.AlreadyRunning, overlapping)
        assertTrue(busyEventSeen)
        assertEquals("POWER_6_55", firstQuery.productId)
        assertEquals(1, events.filterIsInstance<UpdateAllGamesEvent.SessionStarted>().size)

        first.cancelAndJoin()
        assertTrue(first.isCancelled)
        assertEquals(1, events.filterIsInstance<UpdateAllGamesEvent.SessionStarted>().size)
        assertTrue(events.none { it is UpdateAllGamesEvent.RunCompleted })
    }

    private fun coordinator(
        history: MutableHistoryReader,
        discovery: LatestDrawDiscoveryRunner,
        refresh: ManualRefreshRunner
    ) = UpdateAllGamesCoordinator(
        getProductCatalog = GetProductCatalogUseCase(),
        historyReader = history,
        latestDrawDiscovery = discovery,
        manualRefresh = refresh,
        drawSyncCheckpoints = InMemoryDrawSyncCheckpointStore(),
        clock = clock,
        maxBackfillDatesPerSession = 20
    )

    private class MutableHistoryReader : ProductSlotCanonicalHistoryReader {
        private val rows = mutableListOf<CanonicalDrawHistoryEntry>()
        fun add(record: CanonicalDrawHistoryEntry) {
            rows.removeAll {
                it.identity.productId == record.identity.productId &&
                    it.identity.drawId == record.identity.drawId &&
                    it.identity.drawSlot == record.identity.drawSlot
            }
            rows += record
        }
        override fun readSessionHistory(productId: String, drawSlot: String): List<CanonicalDrawHistoryEntry> =
            rows.filter { it.identity.productId == productId && it.identity.drawSlot == drawSlot }
                .sortedBy { it.identity.drawAt }
    }

    private inner class SavingManualRunner(
        private val history: MutableHistoryReader
    ) : ManualRefreshRunner {
        val savedIds = mutableListOf<String>()
        override suspend fun refresh(
            identity: DrawIdentity,
            preFetchedCaptures: List<PrimarySourceCapture>,
            preFetchedOutcomes: Map<PrimarySource, String>
        ): ManualRefreshReport {
            savedIds += identity.drawId
            history.add(record(identity.productId, identity.drawSlot, identity.drawId, identity.drawAt.toString()))
            return ManualRefreshReport(
                identity = identity,
                status = ManualRefreshStatus.SAVED,
                verification = null,
                sourceOutcomes = preFetchedOutcomes,
                evidenceRecordIds = emptyMap(),
                detail = "Saved exact provider draw ID."
            )
        }
    }

    private fun record(productId: String, slot: String, id: String, date: String) =
        CanonicalDrawHistoryEntry(
            identity = identity(productId, slot, id, date),
            poolId = requireNotNull(LotteryDataPool.forProduct(productId)).poolId,
            payload = payload(productId),
            verificationStatus = VerificationStatus.TRUE.name,
            evidenceSha256BySource = mapOf(
                PrimarySource.XSKT_COM_VN.name to "a".repeat(64),
                PrimarySource.MINH_CHINH.name to "b".repeat(64)
            )
        )

    private fun identity(productId: String, slot: String, id: String, drawAt: String) =
        DrawIdentity(productId, id, Instant.parse(drawAt), slot)

    private fun payload(productId: String): LotteryResultPayload = when (productId) {
        "MEGA_6_45" -> LotteryResultPayload.NumberDraw(productId, listOf("1", "2", "3", "4", "5", "6"))
        "POWER_6_55" -> LotteryResultPayload.NumberDraw(productId, listOf("1", "2", "3", "4", "5", "6"), "30")
        "LOTTO_5_35" -> LotteryResultPayload.NumberDraw(productId, listOf("1", "2", "3", "4", "5"), "12")
        else -> LotteryResultPayload.ThreeDigitDraw(
            productId,
            mapOf(
                "SPECIAL" to listOf("000", "001"),
                "FIRST" to listOf("002", "003", "004", "005"),
                "SECOND" to listOf("006", "007", "008", "009", "010", "011"),
                "THIRD" to listOf("012", "013", "014", "015", "016", "017", "018", "019")
            )
        )
    }

    private fun capture(identity: DrawIdentity, source: PrimarySource): PrimarySourceCapture {
        val payload = payload(identity.productId)
        val raw = "provider-index|${source.name}|${identity.drawId}".toByteArray()
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(raw)
            .joinToString("") { "%02x".format(it) }
        return PrimarySourceCapture(
            observation = SourceObservation(
                source = source,
                identity = identity,
                normalizedResult = normalized(payload),
                retrievedAt = identity.drawAt.plusSeconds(60),
                parserVersion = "index-id-test-v1",
                sha256 = digest
            ),
            sourceUrl = "https://fixture.invalid/${source.name}/index",
            rawEvidence = raw,
            payload = payload,
            requestedUrl = "https://fixture.invalid/${source.name}/index",
            httpStatusCode = 200
        )
    }

    private fun normalized(payload: LotteryResultPayload) = when (payload) {
        is LotteryResultPayload.NumberDraw -> payload.mainNumbers.joinToString(",") +
            (payload.specialNumber?.let { "|S:$it" } ?: "")
        is LotteryResultPayload.ThreeDigitDraw -> payload.prizeGroups.toSortedMap()
            .entries.joinToString("|") { it.key + ":" + it.value.joinToString(",") }
    }

    private fun quorum(
        query: LatestDrawDiscoveryQuery,
        identity: DrawIdentity
    ): LatestDrawDiscoveryRun {
        val captures = listOf(
            capture(identity, PrimarySource.XSKT_COM_VN),
            capture(identity, PrimarySource.MINH_CHINH)
        )
        val outcomes = mapOf(
            PrimarySource.XSKT_COM_VN to "CAPTURED",
            PrimarySource.MINH_CHINH to "CAPTURED",
            PrimarySource.MINH_NGOC_NET_VN to "UNAVAILABLE: index fixture"
        )
        val report = LatestDrawDiscoveryReport(
            query = query,
            status = LatestDrawDiscoveryStatus.QUORUM_TRUE,
            latestDrawAt = identity.drawAt,
            candidateIdentities = listOf(identity),
            latestObservations = captures.map { it.observation },
            verification = null,
            ignoredObservationCount = 0,
            reason = "Largest natural draw ID has quorum."
        )
        return LatestDrawDiscoveryRun(
            query = query,
            status = LatestDrawDiscoveryStatus.QUORUM_TRUE,
            inspectedDate = identity.drawAt.atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate(),
            report = report,
            sourceOutcomes = outcomes,
            reason = report.reason,
            captures = captures
        )
    }

    private inner class RecordingPendingManualRunner : ManualRefreshRunner {
        data class Call(val identity: DrawIdentity, val sources: List<PrimarySource>)
        val calls = mutableListOf<Call>()

        override suspend fun refresh(
            identity: DrawIdentity,
            preFetchedCaptures: List<PrimarySourceCapture>,
            preFetchedOutcomes: Map<PrimarySource, String>
        ): ManualRefreshReport {
            calls += Call(identity, preFetchedCaptures.map { it.observation.source })
            return ManualRefreshReport(
                identity = identity,
                status = ManualRefreshStatus.PENDING,
                verification = null,
                sourceOutcomes = preFetchedOutcomes,
                evidenceRecordIds = emptyMap(),
                detail = "PENDING test: immutable evidence captured; canonical admission is blocked."
            )
        }
    }

    private fun pending(
        query: LatestDrawDiscoveryQuery,
        identity: DrawIdentity
    ): LatestDrawDiscoveryRun {
        val capture = capture(identity, PrimarySource.XSKT_COM_VN)
        val report = LatestDrawDiscoveryReport(
            query = query,
            status = LatestDrawDiscoveryStatus.PENDING,
            latestDrawAt = identity.drawAt,
            candidateIdentities = listOf(identity),
            latestObservations = listOf(capture.observation),
            verification = null,
            ignoredObservationCount = 0,
            reason = "Only one source capture is available; exact 2-of-3 admission remains PENDING."
        )
        return LatestDrawDiscoveryRun(
            query = query,
            status = LatestDrawDiscoveryStatus.PENDING,
            inspectedDate = identity.drawAt.atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate(),
            report = report,
            sourceOutcomes = mapOf(
                PrimarySource.XSKT_COM_VN to "CAPTURED",
                PrimarySource.MINH_CHINH to "UNAVAILABLE: test",
                PrimarySource.MINH_NGOC_NET_VN to "UNAVAILABLE: test"
            ),
            reason = report.reason,
            captures = listOf(capture),
            observedDrawIds = listOf(identity.drawId)
        )
    }

    private fun noData(query: LatestDrawDiscoveryQuery) = LatestDrawDiscoveryRun(
        query = query,
        status = LatestDrawDiscoveryStatus.NO_DATA,
        inspectedDate = null,
        report = null,
        sourceOutcomes = PrimarySource.ACTIVE_PRIMARY_SOURCES.associateWith { "NOT_PUBLISHED" },
        reason = "No matching natural draw ID on the provider index page.",
        captures = emptyList()
    )
}
