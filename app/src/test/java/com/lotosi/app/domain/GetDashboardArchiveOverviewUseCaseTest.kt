package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class GetDashboardArchiveOverviewUseCaseTest {
    private val catalog = GetProductCatalogUseCase()

    @Test
    fun sortsBySavedAtWithLegacyDrawTimeFallbackAndDrawTimeTieBreak() {
        val rows = listOf(
            row("legacy", drawAt = 4_500L, savedAt = null),
            row("saved-old", drawAt = 100L, savedAt = 3_000L),
            row("tie-earlier-draw", drawAt = 800L, savedAt = 4_000L),
            row("tie-later-draw", drawAt = 900L, savedAt = 4_000L),
            row("saved-new", drawAt = 600L, savedAt = 5_000L)
        )

        val overview = useCase(rows = rows).execute()

        assertEquals(
            listOf(
                "saved-new",
                "legacy",
                "tie-later-draw",
                "tie-earlier-draw",
                "saved-old"
            ),
            overview.recentRecords.map { it.identity.drawId }
        )
        assertNull(overview.recentRecords[1].savedAtEpochMs)
        assertEquals(2, overview.recentRecords[0].evidenceCount)
    }

    @Test
    fun capsRecentRowsAtFiftyAndPreservesAllArchiveAndStorageMetrics() {
        val rows = (1L..55L).map { index ->
            row(
                drawId = "draw-$index",
                drawAt = index * 1_000L,
                savedAt = index * 10_000L,
                evidenceCount = if (index % 2L == 0L) 2 else 3
            )
        }
        val historyStats = DashboardCanonicalHistoryStats(
            recordCount = 55,
            recordsByProduct = mapOf("MEGA_6_45" to 2, "POWER_6_55" to 3),
            oldestDrawAtEpochMs = 1_000L,
            newestDrawAtEpochMs = 55_000L,
            lastSavedAtEpochMs = 550_000L,
            evidenceReferenceCount = 110,
            auditAttemptCount = 7,
            lastAuditAtIso = "2026-12-05T04:00:00Z",
            databaseBytes = 8_192L
        )
        val evidenceStats = DashboardEvidenceInventoryStats(
            recordCount = 111,
            totalBytes = 16_384L,
            newestFileModifiedAtEpochMs = 1_767_000_000_000L
        )

        val overview = useCase(rows, historyStats, evidenceStats).execute()

        assertEquals(55, overview.totalRecords)
        assertEquals(50, overview.recentRecords.size)
        assertEquals("draw-55", overview.recentRecords.first().identity.drawId)
        assertEquals("draw-6", overview.recentRecords.last().identity.drawId)
        assertEquals(
            listOf("POWER_6_55", "MAX_3D_PRO", "MEGA_6_45", "MAX_3D", "LOTTO_5_35"),
            overview.productCounts.map { it.productId }
        )
        assertEquals(listOf(3, 0, 2, 0, 0), overview.productCounts.map { it.recordCount })
        assertEquals(1_000L, overview.oldestDrawAtEpochMs)
        assertEquals(55_000L, overview.newestDrawAtEpochMs)
        assertEquals(550_000L, overview.latestSavedAtEpochMs)
        assertEquals(110, overview.canonicalEvidenceReferenceCount)
        assertEquals(111, overview.evidenceRecordCount)
        assertEquals(16_384L, overview.evidenceStorageBytes)
        assertEquals(8_192L, overview.databaseBytes)
        assertEquals(24_576L, overview.totalStorageBytes)
        assertEquals(7, overview.auditAttemptCount)
        assertEquals("2026-12-05T04:00:00Z", overview.latestAuditAtIso)
    }

    private fun useCase(
        rows: List<DashboardArchiveHistoryRecord>,
        historyStats: DashboardCanonicalHistoryStats = DashboardCanonicalHistoryStats(
            recordCount = rows.size,
            recordsByProduct = rows.groupingBy { it.identity.productId }.eachCount(),
            oldestDrawAtEpochMs = rows.minOfOrNull { it.identity.drawAt.toEpochMilli() },
            newestDrawAtEpochMs = rows.maxOfOrNull { it.identity.drawAt.toEpochMilli() },
            lastSavedAtEpochMs = rows.mapNotNull { it.savedAtEpochMs }.maxOrNull(),
            evidenceReferenceCount = rows.sumOf { it.evidenceCount },
            auditAttemptCount = 0,
            lastAuditAtIso = null,
            databaseBytes = 0L
        ),
        evidenceStats: DashboardEvidenceInventoryStats = DashboardEvidenceInventoryStats(0, 0L, null)
    ) = GetDashboardArchiveOverviewUseCase(
        historyReader = object : DashboardArchiveHistoryReader {
            override fun readArchiveHistory() = rows
            override fun readArchiveStats() = historyStats
        },
        evidenceReader = object : DashboardEvidenceInventoryReader {
            override fun readEvidenceInventoryStats() = evidenceStats
        },
        getProductCatalog = catalog
    )

    private fun row(
        drawId: String,
        drawAt: Long,
        savedAt: Long?,
        evidenceCount: Int = 2
    ) = DashboardArchiveHistoryRecord(
        identity = DrawIdentity(
            productId = "MEGA_6_45",
            drawId = drawId,
            drawAt = Instant.ofEpochMilli(drawAt),
            drawSlot = "EVENING"
        ),
        payload = LotteryResultPayload.NumberDraw(
            productId = "MEGA_6_45",
            mainNumbers = listOf("1", "2", "3", "4", "5", "6")
        ),
        savedAtEpochMs = savedAt,
        evidenceCount = evidenceCount
    )
}
