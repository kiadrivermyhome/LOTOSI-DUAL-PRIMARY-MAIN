package com.lotosi.app.presentation

import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lotosi.app.data.FileImmutableEvidenceRepository
import com.lotosi.app.data.LatestDrawDiscoveryCoordinator
import com.lotosi.app.data.ManualRefreshCoordinator
import com.lotosi.app.data.ManualRefreshStatus
import com.lotosi.app.data.VietVuDanhJsonlParser
import com.lotosi.app.data.PrimarySource
import com.lotosi.app.data.PrimarySourceAdapter
import com.lotosi.app.data.PrimarySourceCapture
import com.lotosi.app.data.PrimarySourceDiscoveryAdapter
import com.lotosi.app.data.PrimarySourceDiscoveryQuery
import com.lotosi.app.data.SqliteCanonicalDrawHistoryRepository
import com.lotosi.app.data.InMemoryDrawSyncCheckpointStore
import com.lotosi.app.data.UpdateAllGamesCoordinator
import com.lotosi.app.data.SourceFetchResult
import com.lotosi.app.domain.CreateVerifiedPoolRecordUseCase
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.EvaluateStoredTrainingAdmissionUseCase
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.GetDashboardArchiveOverviewUseCase
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.SourceObservation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Exercises the complete dashboard update -> exact 2-of-4 admission -> SQLite
 * persistence -> final archive refresh path with local adapters only.
 * No live provider HTTP, prediction, neural training or production database is used.
 */
@RunWith(AndroidJUnit4::class)
class DashboardArchiveRefreshInstrumentationTest {
    private val instrumentation
        get() = InstrumentationRegistry.getInstrumentation()

    private val context
        get() = instrumentation.targetContext

    private lateinit var history: SqliteCanonicalDrawHistoryRepository
    private lateinit var evidenceDirectory: File
    private lateinit var evidence: FileImmutableEvidenceRepository
    private lateinit var store: ViewModelStore

    @Before
    fun setUp() {
        context.deleteDatabase(DATABASE_NAME)
        history = SqliteCanonicalDrawHistoryRepository(context)
        evidenceDirectory = File(context.cacheDir, "dashboard-archive-refresh-${System.nanoTime()}")
        evidence = FileImmutableEvidenceRepository(evidenceDirectory)
        store = ViewModelStore()
    }

    @After
    fun tearDown() {
        instrumentation.runOnMainSync { store.clear() }
        history.close()
        context.deleteDatabase(DATABASE_NAME)
        evidenceDirectory.deleteRecursively()
    }

    @Test
    fun successfulTwoOfFourUpdateIsVisibleInFinalArchiveRefresh() = runBlocking {
        val admissionClock = AtomicReference(Instant.EPOCH)
        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            ArchiveFixtureAdapter(source, evidenceClock = admissionClock)
        }
        val discovery = LatestDrawDiscoveryCoordinator(
            adapters = adapters,
            maxLookbackDays = 1
        )
        val manualRefresh = ManualRefreshCoordinator(
            adapters = adapters,
            evidenceStore = evidence,
            createVerifiedPoolRecord = CreateVerifiedPoolRecordUseCase(
                EvaluateStoredTrainingAdmissionUseCase(evidence)
            ),
            historyRepository = history,
            reconciliationAuditStore = history,
            clock = { admissionClock.get() }
        )
        val updateCoordinator = UpdateAllGamesCoordinator(
            getProductCatalog = GetProductCatalogUseCase(),
            historyReader = history,
            latestDrawDiscovery = discovery,
            manualRefresh = manualRefresh,
            drawSyncCheckpoints = InMemoryDrawSyncCheckpointStore(),
            maxBackfillDatesPerSession = 1
        )
        val productCatalog = GetProductCatalogUseCase()
        val archiveOverview = GetDashboardArchiveOverviewUseCase(
            historyReader = history,
            evidenceReader = evidence,
            getProductCatalog = productCatalog
        )
        val viewModel = DashboardViewModel(
            getProductCatalog = productCatalog,
            updateAllGamesRunner = updateCoordinator,
            getDashboardArchiveOverview = archiveOverview
        )

        instrumentation.runOnMainSync {
            store.put(VIEW_MODEL_KEY, viewModel)
        }

        // Do not start the sync until the initial empty archive read has settled.
        withTimeout(15_000) {
            viewModel.uiState.first { !it.archive.isLoading }
        }

        instrumentation.runOnMainSync { viewModel.onEvent(DashboardUiEvent.UpdateAllGames) }

        val finalState = withTimeout(45_000) {
            viewModel.uiState.first { state ->
                !state.updateAll.isRunning &&
                    !state.archive.isLoading &&
                    state.archive.totalRecords == 1
            }
        }

        val archiveRow = finalState.archive.recentRecords.single()
        assertEquals("POWER_6_55", archiveRow.productId)
        assertEquals("EVENING", archiveRow.drawSlot)
        assertEquals("00019", archiveRow.drawId)
        assertEquals("2 - 11 - 19 - 27 - 38 - 54 | Bonus: 55", archiveRow.result)
        assertEquals(2, archiveRow.evidenceCount)
        assertTrue(
            "The canonical row must expose its actual save timestamp.",
            archiveRow.savedAt.isNotBlank() &&
                !archiveRow.savedAt.contains("Không rõ")
        )

        assertEquals(1, finalState.archive.totalRecords)
        assertTrue("Power 6/55 archive count must be one.", "Power 6/55: 1" in finalState.archive.productCounts)
        assertEquals(2, finalState.archive.evidenceRecordCount)
        assertEquals(1, finalState.archive.auditAttemptCount)
        // The coordinator completes five product scopes; Lotto 5/35 is one ALL_SESSIONS scope covering both draw slots.
        assertEquals(5, finalState.updateAll.completedSlots)
        assertTrue(
            "The final update summary must report one newly saved backfill draw.",
            finalState.updateAll.summary.contains("LƯU MỚI 1")
        )

        // All four active providers are queried once for each of the five product scopes.
        // VietVuDanh is a dedicated JSONL dataset source, not an HTML discovery index.
        // The two exact raw captures are reused by ManualRefreshCoordinator without a second fetch.
        assertEquals(
            "Each active provider must be queried once per completed product scope.",
            finalState.updateAll.completedSlots * PrimarySource.ACTIVE_PRIMARY_SOURCES.size,
            adapters.sumOf { it.discoveryCalls.get() }
        )
        adapters.forEach { adapter ->
            assertEquals(finalState.updateAll.completedSlots, adapter.discoveryCalls.get())
        }
        assertEquals(0, adapters.sumOf { it.manualFetchCalls.get() })
        assertEquals(2, evidence.storageStats().recordCount)
        assertEquals(1, history.storageStats().recordCount)
    }


    @Test
    fun validVietVuDanhJsonlAndOnePeerReachTwoOfFourAndPersistCanonicalSqlite() = runBlocking {
        val drawAt = Instant.parse("2026-12-11T11:00:00Z")
        val evaluatedAt = drawAt.plusSeconds(600)
        val identity = DrawIdentity(
            productId = "MEGA_6_45",
            drawId = "01595",
            drawAt = drawAt,
            drawSlot = "EVENING"
        )
        val jsonlLine = """{"id":"1595","date":"2026-12-11","result":[1,2,3,4,5,6]}"""
        val parsedRow = VietVuDanhJsonlParser.parse(
            "MEGA_6_45",
            jsonlLine.toByteArray(Charsets.UTF_8)
        ).single()
        val vietVuDanhCapture = VietVuDanhJsonlParser.toCapture(
            record = parsedRow,
            identity = identity,
            retrievedAt = drawAt.plusSeconds(60)
        )

        val payload = LotteryResultPayload.NumberDraw(
            productId = "MEGA_6_45",
            mainNumbers = listOf("1", "2", "3", "4", "5", "6")
        )
        val normalized = "1,2,3,4,5,6"
        val peerRaw = "MINH_NGOC|01595|2026-12-11|1,2,3,4,5,6"
            .toByteArray(Charsets.UTF_8)
        val peerUrl = "https://xosominhngoc.net.vn/fixture/01595"
        val peerSha = MessageDigest.getInstance("SHA-256").digest(peerRaw)
            .joinToString("") { "%02x".format(it) }
        val peerCapture = PrimarySourceCapture(
            observation = SourceObservation(
                source = PrimarySource.MINH_NGOC_NET_VN,
                identity = identity,
                normalizedResult = normalized,
                retrievedAt = drawAt.plusSeconds(90),
                parserVersion = "instrumentation-minh-ngoc-fixture-v1",
                sha256 = peerSha
            ),
            sourceUrl = peerUrl,
            rawEvidence = peerRaw,
            payload = payload,
            requestedUrl = peerUrl,
            httpStatusCode = 200,
            responseHeaders = emptyMap()
        )

        val adapters = PrimarySource.ACTIVE_PRIMARY_SOURCES.map { activeSource ->
            object : PrimarySourceAdapter {
                override val source = activeSource

                override suspend fun fetch(requestedIdentity: DrawIdentity): SourceFetchResult {
                    assertEquals(identity, requestedIdentity)
                    return when (activeSource) {
                        PrimarySource.VIETVUDANH_GITHUB -> SourceFetchResult.Found(vietVuDanhCapture)
                        PrimarySource.MINH_NGOC_NET_VN -> SourceFetchResult.Found(peerCapture)
                        PrimarySource.XSKT_COM_VN,
                        PrimarySource.MINH_CHINH -> SourceFetchResult.NotPublished
                        else -> SourceFetchResult.Unavailable("Inactive source in fixture.")
                    }
                }
            }
        }

        val refresh = ManualRefreshCoordinator(
            adapters = adapters,
            evidenceStore = evidence,
            createVerifiedPoolRecord = CreateVerifiedPoolRecordUseCase(
                EvaluateStoredTrainingAdmissionUseCase(evidence)
            ),
            historyRepository = history,
            reconciliationAuditStore = history,
            clock = { evaluatedAt }
        )

        val report = refresh.refresh(identity)

        assertEquals(ManualRefreshStatus.SAVED, report.status)
        assertEquals("TRUE", report.verification?.status?.name)
        assertEquals(
            setOf(PrimarySource.VIETVUDANH_GITHUB, PrimarySource.MINH_NGOC_NET_VN),
            report.verification?.agreeingSources
        )
        assertEquals(
            "NOT_PUBLISHED",
            report.sourceOutcomes[PrimarySource.XSKT_COM_VN]
        )
        assertEquals(
            "NOT_PUBLISHED",
            report.sourceOutcomes[PrimarySource.MINH_CHINH]
        )

        val persisted = history.readSessionHistory("MEGA_6_45", "EVENING").single()
        assertEquals(identity, persisted.identity)
        assertEquals(payload, persisted.payload)
        assertEquals(
            setOf(PrimarySource.VIETVUDANH_GITHUB.name, PrimarySource.MINH_NGOC_NET_VN.name),
            persisted.evidenceSha256BySource.keys
        )
        assertEquals(2, evidence.storageStats().recordCount)
        assertEquals(1, history.storageStats().recordCount)
    }

    private class ArchiveFixtureAdapter(
        override val source: PrimarySource,
        private val evidenceClock: AtomicReference<Instant>
    ) : PrimarySourceDiscoveryAdapter, PrimarySourceAdapter {
        val discoveryCalls = AtomicInteger()
        val manualFetchCalls = AtomicInteger()

        override suspend fun discover(query: PrimarySourceDiscoveryQuery): SourceFetchResult {
            discoveryCalls.incrementAndGet()
            if (query.productId != "POWER_6_55" ||
                source == PrimarySource.MINH_NGOC_NET_VN ||
                source == PrimarySource.VIETVUDANH_GITHUB
            ) {
                return SourceFetchResult.NotPublished
            }

            val identity = DrawIdentity(
                productId = query.productId,
                drawId = "00019",
                drawAt = LocalDateTime.of(LocalDate.of(2026, 12, 10), LocalTime.of(18, 15))
                    .atZone(ZoneId.of("Asia/Ho_Chi_Minh"))
                    .toInstant(),
                drawSlot = query.drawSlot
            )
            evidenceClock.set(identity.drawAt.plusSeconds(600))
            val payload = LotteryResultPayload.NumberDraw(
                productId = "POWER_6_55",
                mainNumbers = listOf("2", "11", "19", "27", "38", "54"),
                specialNumber = "55"
            )
            val normalized = "2,11,19,27,38,54|S:55"
            val raw = "LOTOSI_DASHBOARD_ARCHIVE|${source.name}|${identity.drawId}|$normalized"
                .toByteArray(Charsets.UTF_8)
            val url = sourceUrl(source) + "/fixture/${identity.drawId}"
            val capture = PrimarySourceCapture(
                observation = SourceObservation(
                    source = source,
                    identity = identity,
                    normalizedResult = normalized,
                    retrievedAt = identity.drawAt.plusSeconds(60),
                    parserVersion = "dashboard-archive-instrumentation-v1",
                    sha256 = sha256(raw)
                ),
                sourceUrl = url,
                rawEvidence = raw,
                payload = payload,
                requestedUrl = url,
                httpStatusCode = 200,
                responseHeaders = emptyMap()
            )
            return SourceFetchResult.Found(capture)
        }

        override suspend fun fetch(identity: DrawIdentity): SourceFetchResult {
            manualFetchCalls.incrementAndGet()
            return SourceFetchResult.NotPublished
        }

        private fun sourceUrl(source: PrimarySource): String = when (source) {
            PrimarySource.XSKT_COM_VN -> "https://xskt.com.vn"
            PrimarySource.MINH_CHINH -> "https://minhchinh.com"
            PrimarySource.MINH_NGOC_NET_VN -> "https://xosominhngoc.net.vn"
            else -> error("Only active LOTOSI sources may appear in this fixture.")
        }

        private fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val DATABASE_NAME = "lotosi-canonical-history.db"
        const val VIEW_MODEL_KEY = "dashboard-archive-refresh"
    }
}
