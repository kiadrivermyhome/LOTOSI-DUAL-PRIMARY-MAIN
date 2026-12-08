package com.lotosi.app.presentation

import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lotosi.app.data.FileImmutableEvidenceRepository
import com.lotosi.app.data.LatestDrawDiscoveryCoordinator
import com.lotosi.app.data.ManualRefreshCoordinator
import com.lotosi.app.data.PrimarySource
import com.lotosi.app.data.PrimarySourceAdapter
import com.lotosi.app.data.PrimarySourceDiscoveryAdapter
import com.lotosi.app.data.PrimarySourceDiscoveryQuery
import com.lotosi.app.data.SourceFetchResult
import com.lotosi.app.data.SqliteCanonicalDrawHistoryRepository
import com.lotosi.app.data.InMemoryDrawSyncCheckpointStore
import com.lotosi.app.data.SyncDatePlanner
import com.lotosi.app.data.UpdateAllGamesCoordinator
import com.lotosi.app.domain.CreateVerifiedPoolRecordUseCase
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.EvaluateStoredTrainingAdmissionUseCase
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.GetDashboardArchiveOverviewUseCase
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Verifies ViewModel-scoped synchronization is cancelled when its owner is
 * cleared, and that the durable sync checkpoint prevents the recreated
 * ViewModel from immediately repeating the interrupted product/session.
 *
 * All provider adapters are local blocking fakes. No HTTP request is issued.
 */
@RunWith(AndroidJUnit4::class)
class DashboardViewModelLifecycleInstrumentationTest {
    private val instrumentation
        get() = InstrumentationRegistry.getInstrumentation()

    private val context
        get() = instrumentation.targetContext

    private lateinit var history: SqliteCanonicalDrawHistoryRepository
    private lateinit var evidenceDirectory: File
    private lateinit var evidence: FileImmutableEvidenceRepository
    private lateinit var checkpoints: InMemoryDrawSyncCheckpointStore
    private val clock: Clock = Clock.fixed(
        Instant.parse("2026-12-05T12:00:00Z"), // 19:00 local, after Saturday's 18:30 cutoff.
        ZoneOffset.UTC
    )
    private val stores = mutableListOf<ViewModelStore>()

    @Before
    fun setUp() {
        context.deleteDatabase(DATABASE_NAME)
        history = SqliteCanonicalDrawHistoryRepository(context)
        evidenceDirectory = File(context.cacheDir, "dashboard-lifecycle-" + System.nanoTime())
        evidence = FileImmutableEvidenceRepository(evidenceDirectory)
        checkpoints = InMemoryDrawSyncCheckpointStore()
    }

    @After
    fun tearDown() {
        instrumentation.runOnMainSync { stores.forEach { it.clear() } }
        history.close()
        context.deleteDatabase(DATABASE_NAME)
        evidenceDirectory.deleteRecursively()
    }

    @Test
    fun clearingViewModelCancelsDiscoveryAndRecreationRespectsAttemptCheckpoint() {
        val firstStarted = CountDownLatch(PrimarySource.ACTIVE_PRIMARY_SOURCES.size)
        val firstCancelled = CountDownLatch(PrimarySource.ACTIVE_PRIMARY_SOURCES.size)
        val firstQueries = ConcurrentLinkedQueue<String>()
        val firstAdapters = blockingAdapters(firstStarted, firstCancelled, firstQueries)
        val firstViewModel = newViewModel(firstAdapters)
        val firstQuery = com.lotosi.app.domain.LatestDrawDiscoveryQuery("POWER_6_55", "EVENING")
        val firstPowerHistory = history.readHistory(productId = firstQuery.productId, drawSlot = firstQuery.drawSlot)
        assertTrue("Lifecycle test must start with an empty Power history.", firstPowerHistory.isEmpty())
        val firstPowerPlan = SyncDatePlanner(checkpoints).plan(firstQuery, firstPowerHistory, clock.instant())
        assertEquals("INSPECT", firstPowerPlan.status)
        assertEquals(LocalDate.of(2026, 12, 5), firstPowerPlan.date)
        assertEquals("POWER_6_55", firstViewModel.uiState.value.products.first().productId)
        val firstStore = ViewModelStore()
        stores += firstStore

        instrumentation.runOnMainSync {
            firstStore.put(VIEW_MODEL_KEY, firstViewModel)
            firstViewModel.onEvent(DashboardUiEvent.UpdateAllGames)
        }

        assertTrue(
            "All three fake discovery adapters should enter the first scheduled session.",
            firstStarted.await(15, TimeUnit.SECONDS)
        )
        assertEquals(
            setOf("POWER_6_55::EVENING::2026-12-05"),
            firstQueries.toSet()
        )
        assertFalse(
            "The checkpoint must use the exact injected Clock instant used by the planner.",
            checkpoints.canAttempt(firstQuery, LocalDate.of(2026, 12, 5), clock.instant().toEpochMilli())
        )

        instrumentation.runOnMainSync { firstStore.clear() }

        assertTrue(
            "Clearing ViewModelStore must cancel the in-flight discovery coroutines.",
            firstCancelled.await(10, TimeUnit.SECONDS)
        )

        val secondStarted = CountDownLatch(PrimarySource.ACTIVE_PRIMARY_SOURCES.size)
        val secondCancelled = CountDownLatch(PrimarySource.ACTIVE_PRIMARY_SOURCES.size)
        val secondQueries = ConcurrentLinkedQueue<String>()
        val secondAdapters = blockingAdapters(secondStarted, secondCancelled, secondQueries)
        val recreatedViewModel = newViewModel(secondAdapters)
        val recreatedStore = ViewModelStore()
        stores += recreatedStore

        instrumentation.runOnMainSync {
            recreatedStore.put(VIEW_MODEL_KEY, recreatedViewModel)
            recreatedViewModel.onEvent(DashboardUiEvent.UpdateAllGames)
        }

        assertTrue(
            "A recreated ViewModel should continue to another eligible product/session.",
            secondStarted.await(15, TimeUnit.SECONDS)
        )
        assertEquals(
            "The interrupted 2026-12-05 draw must stay in cooldown; backfill must continue with the previous scheduled Power draw.",
            setOf("POWER_6_55::EVENING::2026-12-03"),
            secondQueries.toSet()
        )

        instrumentation.runOnMainSync { recreatedStore.clear() }
        assertTrue(
            "The recreated ViewModel's in-flight discovery must also cancel on clear.",
            secondCancelled.await(10, TimeUnit.SECONDS)
        )
    }

    private fun blockingAdapters(
        started: CountDownLatch,
        cancelled: CountDownLatch,
        queries: ConcurrentLinkedQueue<String>
    ): List<BlockingAdapter> =
        PrimarySource.ACTIVE_PRIMARY_SOURCES.map { source ->
            BlockingAdapter(source, started, cancelled, queries)
        }

    private fun newViewModel(adapters: List<BlockingAdapter>): DashboardViewModel {
        val admission = EvaluateStoredTrainingAdmissionUseCase(evidence)
        val manualRefresh = ManualRefreshCoordinator(
            adapters = adapters,
            evidenceStore = evidence,
            createVerifiedPoolRecord = CreateVerifiedPoolRecordUseCase(admission),
            historyRepository = history,
            reconciliationAuditStore = history
        )
        val discovery = LatestDrawDiscoveryCoordinator(
            adapters = adapters,
            maxLookbackDays = 1
        )
        val updateCoordinator = UpdateAllGamesCoordinator(
            getProductCatalog = GetProductCatalogUseCase(),
            historyReader = history,
            latestDrawDiscovery = discovery,
            manualRefresh = manualRefresh,
            drawSyncCheckpoints = checkpoints,
            clock = clock
        )
        val productCatalog = GetProductCatalogUseCase()
        val archiveOverview = GetDashboardArchiveOverviewUseCase(
            historyReader = history,
            evidenceReader = evidence,
            getProductCatalog = productCatalog
        )
        return DashboardViewModel(
            getProductCatalog = productCatalog,
            updateAllGamesRunner = updateCoordinator,
            getDashboardArchiveOverview = archiveOverview,
            clock = clock
        )
    }

    private class BlockingAdapter(
        override val source: PrimarySource,
        private val started: CountDownLatch,
        private val cancelled: CountDownLatch,
        private val queries: ConcurrentLinkedQueue<String>
    ) : PrimarySourceDiscoveryAdapter, PrimarySourceAdapter {
        override suspend fun discover(query: PrimarySourceDiscoveryQuery): SourceFetchResult {
            queries += "${query.productId}::${query.drawSlot}::${query.localDate}"
            started.countDown()
            try {
                awaitCancellation()
            } finally {
                cancelled.countDown()
            }
        }

        override suspend fun fetch(identity: DrawIdentity): SourceFetchResult =
            SourceFetchResult.NotPublished
    }

    private companion object {
        const val DATABASE_NAME = "lotosi-canonical-history.db"
        const val VIEW_MODEL_KEY = "dashboard"
    }
}
