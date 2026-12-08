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
    fun balancesRecentArchiveRowsAcrossAllProductsAndBothLottoSessions() {
        val productIds = listOf("POWER_6_55", "MAX_3D_PRO", "MEGA_6_45", "MAX_3D")
        val rows = buildList {
            var next = 0L
            productIds.forEach { productId ->
                repeat(11) { index ->
                    next++
                    add(
                        row(
                            drawId = "$productId-$index",
                            drawAt = next * 1_000L,
                            savedAt = next * 10_000L,
                            evidenceCount = if (index % 2 == 0) 2 else 3,
                            productId = productId,
                            drawSlot = "EVENING"
                        )
                    )
                }
            }
            listOf("DAY_13", "NIGHT_21").forEach { slot ->
                repeat(11) { index ->
                    next++
                    add(
                        row(
                            drawId = "LOTTO_5_35-$slot-$index",
                            drawAt = next * 1_000L,
                            savedAt = next * 10_000L,
                            evidenceCount = if (index % 2 == 0) 2 else 3,
                            productId = "LOTTO_5_35",
                            drawSlot = slot
                        )
                    )
                }
            }
        }
        val historyStats = DashboardCanonicalHistoryStats(
            recordCount = rows.size,
            recordsByProduct = rows.groupingBy { it.identity.productId }.eachCount(),
            oldestDrawAtEpochMs = rows.minOf { it.identity.drawAt.toEpochMilli() },
            newestDrawAtEpochMs = rows.maxOf { it.identity.drawAt.toEpochMilli() },
            lastSavedAtEpochMs = rows.mapNotNull { it.savedAtEpochMs }.maxOrNull(),
            evidenceReferenceCount = rows.sumOf { it.evidenceCount },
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

        assertEquals(66, overview.totalRecords)
        assertEquals(50, overview.recentRecords.size)
        assertEquals(
            listOf("POWER_6_55", "MAX_3D_PRO", "MEGA_6_45", "MAX_3D", "LOTTO_5_35"),
            overview.productCounts.map { it.productId }
        )
        assertEquals(listOf(11, 11, 11, 11, 22), overview.productCounts.map { it.recordCount })

        val displayedCounts = overview.recentRecords.groupingBy { it.identity.productId }.eachCount()
        assertEquals(
            mapOf(
                "POWER_6_55" to 10,
                "MAX_3D_PRO" to 10,
                "MEGA_6_45" to 10,
                "MAX_3D" to 10,
                "LOTTO_5_35" to 10
            ),
            displayedCounts
        )
        val lottoRows = overview.recentRecords.filter { it.identity.productId == "LOTTO_5_35" }
        assertEquals(5, lottoRows.count { it.identity.drawSlot == "DAY_13" })
        assertEquals(5, lottoRows.count { it.identity.drawSlot == "NIGHT_21" })
        assertEquals(
            listOf("POWER_6_55", "MAX_3D_PRO", "MEGA_6_45", "MAX_3D", "LOTTO_5_35"),
            overview.recentRecords.take(5).map { it.identity.productId }
        )
        val archiveStreams = productIds.map { productId ->
            overview.recentRecords.filter { it.identity.productId == productId }
        } + listOf("DAY_13", "NIGHT_21").map { slot ->
            lottoRows.filter { it.identity.drawSlot == slot }
        }
        archiveStreams.forEach { selected ->
            assertTrue(selected.zipWithNext().all { (first, second) ->
                (first.savedAtEpochMs ?: first.identity.drawAt.toEpochMilli()) >=
                    (second.savedAtEpochMs ?: second.identity.drawAt.toEpochMilli())
            })
        }
        assertEquals(1_000L, overview.oldestDrawAtEpochMs)
        assertEquals(66_000L, overview.newestDrawAtEpochMs)
        assertEquals(660_000L, overview.latestSavedAtEpochMs)
        assertEquals(rows.sumOf { it.evidenceCount }, overview.canonicalEvidenceReferenceCount)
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
        evidenceCount: Int = 2,
        productId: String = "MEGA_6_45",
        drawSlot: String = "EVENING"
    ) = DashboardArchiveHistoryRecord(
        identity = DrawIdentity(
            productId = productId,
            drawId = drawId,
            drawAt = Instant.ofEpochMilli(drawAt),
            drawSlot = drawSlot
        ),
        payload = LotteryResultPayload.NumberDraw(
            productId = productId,
            mainNumbers = if (productId == "LOTTO_5_35") {
                listOf("1", "2", "3", "4", "5")
            } else {
                listOf("1", "2", "3", "4", "5", "6")
            }
        ),
        savedAtEpochMs = savedAt,
        evidenceCount = evidenceCount
    )
}
