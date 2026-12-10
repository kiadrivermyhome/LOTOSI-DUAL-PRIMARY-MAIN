package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class AuditCanonicalHistoryCoverageUseCaseTest {

    private class HistoryReader(
        private val rows: List<CanonicalDrawHistoryRecord>
    ) : CanonicalDrawHistoryReader {
        override fun readPoolHistory(
            poolId: String,
            fromEpochMs: Long?,
            toEpochMs: Long?,
            drawSlot: String?
        ): List<CanonicalDrawHistoryRecord> = rows.filter { row ->
            val epoch = row.identity.drawAt.toEpochMilli()
            row.poolId == poolId &&
                (fromEpochMs == null || epoch >= fromEpochMs) &&
                (toEpochMs == null || epoch <= toEpochMs) &&
                (drawSlot == null || row.identity.drawSlot == drawSlot)
        }
    }

    private val now = Instant.parse("2026-12-07T01:00:00Z") // 08:00 Asia/Ho_Chi_Minh
    private val clock = Clock.fixed(now, ZoneId.of("UTC"))

    private fun megaRecord(
        drawId: String,
        drawAt: Instant
    ) = CanonicalDrawHistoryRecord(
        identity = DrawIdentity(
            productId = LotteryProduct.MEGA_6_45.productId,
            drawId = drawId,
            drawAt = drawAt,
            drawSlot = "EVENING"
        ),
        poolId = LotteryDataPool.MEGA_POOL.poolId,
        payload = LotteryResultPayload.NumberDraw(
            productId = LotteryProduct.MEGA_6_45.productId,
            mainNumbers = listOf("1", "2", "3", "4", "5", "6"),
            specialNumber = null
        ),
        verificationStatus = VerificationStatus.TRUE.name,
        evidenceSha256BySource = mapOf(
            PrimarySource.XSKT_COM_VN.name to "a".repeat(64),
            PrimarySource.MINH_CHINH.name to "b".repeat(64)
        )
    )

    private fun lottoRecord(slotId: String, date: java.time.LocalDate) = CanonicalDrawHistoryRecord(
        identity = DrawIdentity(
            LotteryProduct.LOTTO_5_35.productId,
            "lotto-$slotId-$date",
            date.atTime(LotteryProduct.LOTTO_5_35.drawSlots.single { it.slotId == slotId }.windowStart)
                .atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant(),
            slotId
        ),
        poolId = LotteryDataPool.LOTTO_POOL.poolId,
        payload = LotteryResultPayload.NumberDraw(
            LotteryProduct.LOTTO_5_35.productId,
            listOf("1", "2", "3", "4", "5"),
            "12"
        ),
        verificationStatus = VerificationStatus.TRUE.name,
        evidenceSha256BySource = mapOf(
            PrimarySource.XSKT_COM_VN.name to "a".repeat(64),
            PrimarySource.MINH_CHINH.name to "b".repeat(64)
        )
    )

    private fun audit(rows: List<CanonicalDrawHistoryRecord> = emptyList()) =
        AuditCanonicalHistoryCoverageUseCase(
            ReadCanonicalPoolHistoryUseCase(HistoryReader(rows)),
            clock
        ).execute()

    @Test
    fun reportsSixIndependentProductSlotsAndScheduleDerivedGapCandidates() {
        val actual = megaRecord(
            drawId = "mega-2026-12-06",
            drawAt = Instant.parse("2026-12-06T11:15:00Z")
        )
        val report = audit(listOf(actual))

        assertEquals(6, report.slots.size)
        assertEquals(1, report.totalCanonicalRecordCount)
        assertTrue(report.totalScheduledDateCandidateCount > 0)
        assertEquals(1, report.totalCoveredDateCount)
        assertTrue(report.totalGapCandidateCount > 0)
        assertEquals(0, report.totalAmbiguousDateCount)
        val mega = report.slots.single {
            it.productId == LotteryProduct.MEGA_6_45.productId
        }
        assertEquals(1, mega.canonicalRecordCount)
        assertEquals(1, mega.coveredDateCount)
        assertTrue(mega.gapCandidateCount > 0)
        assertEquals("2026-12-06", mega.newestCanonicalDrawDate.toString())
        assertEquals(2L, mega.historySpanDays)
        assertFalse(mega.meetsMinimumTrainingHistorySpan)
    }

    @Test
    fun reports366CalendarDayHistorySpanForEachProductSlot() {
        val oldest = megaRecord(
            drawId = "mega-2025-12-07",
            drawAt = Instant.parse("2025-12-07T01:00:00Z")
        )
        val newest = megaRecord(
            drawId = "mega-2026-12-06",
            drawAt = Instant.parse("2026-12-06T11:15:00Z")
        )
        val report = audit(listOf(oldest, newest))
        val mega = report.slots.single {
            it.productId == LotteryProduct.MEGA_6_45.productId
        }
        assertEquals(366L, mega.historySpanDays)
        assertTrue(mega.meetsMinimumTrainingHistorySpan)
    }

    @Test
    fun multipleCanonicalRowsOnOneScheduledDateAreReportedAsAmbiguous() {
        val first = megaRecord(
            drawId = "mega-2026-12-06-a",
            drawAt = Instant.parse("2026-12-06T11:15:00Z")
        )
        val second = megaRecord(
            drawId = "mega-2026-12-06-b",
            drawAt = Instant.parse("2026-12-06T11:16:00Z")
        )
        val report = audit(listOf(first, second))
        val mega = report.slots.single { it.productId == LotteryProduct.MEGA_6_45.productId }

        assertEquals(2, mega.canonicalRecordCount)
        assertEquals(0, mega.coveredDateCount)
        assertEquals(1, mega.ambiguousDateCount)
        assertEquals(listOf(java.time.LocalDate.of(2026, 12, 6)), mega.ambiguousDatePreview)
    }

    @Test
    fun lottoDayAndNightSlotsRemainSeparateAndTodayIsNotCountedBeforeResultCutoff() {
        val report = audit()
        val day = report.slots.single {
            it.productId == LotteryProduct.LOTTO_5_35.productId && it.drawSlot == "DAY_13"
        }
        val night = report.slots.single {
            it.productId == LotteryProduct.LOTTO_5_35.productId && it.drawSlot == "NIGHT_21"
        }

        assertTrue(day.todaySessionNotYetDue)
        assertTrue(night.todaySessionNotYetDue)
        assertEquals(day.scheduledDateCandidateCount, night.scheduledDateCandidateCount)
        assertFalse(day.drawSlot == night.drawSlot)
    }

    @Test
    fun lottoDayAndNightHistorySpansAreMeasuredIndependently() {
        val cutoffDate = java.time.LocalDate.of(2026, 12, 7)
        val firstDate = cutoffDate.minusDays(365)
        val dayRows = (0..365).map { offset ->
            lottoRecord("DAY_13", firstDate.plusDays(offset.toLong()))
        }
        val nightRows = (2..365).map { offset ->
            lottoRecord("NIGHT_21", firstDate.plusDays(offset.toLong()))
        }
        val report = audit(dayRows + nightRows)
        val day = report.slots.single {
            it.productId == LotteryProduct.LOTTO_5_35.productId && it.drawSlot == "DAY_13"
        }
        val night = report.slots.single {
            it.productId == LotteryProduct.LOTTO_5_35.productId && it.drawSlot == "NIGHT_21"
        }

        assertEquals(366L, day.historySpanDays)
        assertEquals(364L, night.historySpanDays)
        assertTrue(day.meetsMinimumTrainingHistorySpan)
        assertFalse(night.meetsMinimumTrainingHistorySpan)
    }

    @Test
    fun lottoDayAndNightCoverageReportsTheirOwnObservedHistorySpan() {
        val cutoff = java.time.LocalDate.of(2026, 12, 7)
        val day = lottoRecord("DAY_13", cutoff.minusDays(365))
        val night = lottoRecord("NIGHT_21", cutoff)
        val report = audit(listOf(day, night))
        val daySlot = report.slots.single {
            it.productId == LotteryProduct.LOTTO_5_35.productId && it.drawSlot == "DAY_13"
        }
        val nightSlot = report.slots.single {
            it.productId == LotteryProduct.LOTTO_5_35.productId && it.drawSlot == "NIGHT_21"
        }

        assertEquals(366L, daySlot.minimumHistoryDays)
        assertEquals(366L, nightSlot.minimumHistoryDays)
        assertEquals(366L, daySlot.historySpanDays)
        assertEquals(1L, nightSlot.historySpanDays)
        assertTrue(daySlot.meetsMinimumTrainingHistorySpan)
        assertFalse(nightSlot.meetsMinimumTrainingHistorySpan)
    }

    @Test
    fun anExactDueTodaySlotIsIncludedAfterItsResultAvailabilityCutoff() {
        val afterDayCutoff = Clock.fixed(
            Instant.parse("2026-12-07T06:30:00Z"), // 13:30 Asia/Ho_Chi_Minh
            ZoneId.of("UTC")
        )
        val report = AuditCanonicalHistoryCoverageUseCase(
            ReadCanonicalPoolHistoryUseCase(HistoryReader(emptyList())),
            afterDayCutoff
        ).execute()
        val day = report.slots.single {
            it.productId == LotteryProduct.LOTTO_5_35.productId && it.drawSlot == "DAY_13"
        }
        val night = report.slots.single {
            it.productId == LotteryProduct.LOTTO_5_35.productId && it.drawSlot == "NIGHT_21"
        }

        assertFalse(day.todaySessionNotYetDue)
        assertTrue(night.todaySessionNotYetDue)
        assertEquals(night.scheduledDateCandidateCount + 1, day.scheduledDateCandidateCount)
    }
}
