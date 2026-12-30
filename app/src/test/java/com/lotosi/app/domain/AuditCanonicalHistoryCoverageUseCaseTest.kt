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
            row.poolId == poolId &&
                (fromEpochMs == null || row.identity.drawAt.toEpochMilli() >= fromEpochMs) &&
                (toEpochMs == null || row.identity.drawAt.toEpochMilli() <= toEpochMs) &&
                (drawSlot == null || row.identity.drawSlot == drawSlot)
        }
    }

    private val clock = Clock.fixed(
        Instant.parse("2026-12-11T01:00:00Z"),
        ZoneId.of("UTC")
    )

    private val evidence = mapOf(
        PrimarySource.XSKT_COM_VN.name to "a".repeat(64),
        PrimarySource.MINH_CHINH.name to "b".repeat(64)
    )

    private fun numberPayload(productId: String) = when (productId) {
        "MEGA_6_45" -> LotteryResultPayload.NumberDraw(
            productId, listOf("1", "2", "3", "4", "5", "6")
        )
        "POWER_6_55" -> LotteryResultPayload.NumberDraw(
            productId, listOf("1", "2", "3", "4", "5", "6"), "30"
        )
        "LOTTO_5_35" -> LotteryResultPayload.NumberDraw(
            productId, listOf("1", "2", "3", "4", "5"), "12"
        )
        else -> error("Unexpected numeric product.")
    }

    private fun megaRecord(drawId: String, drawAt: String) = CanonicalDrawHistoryRecord(
        identity = DrawIdentity(
            LotteryProduct.MEGA_6_45.productId,
            drawId,
            Instant.parse(drawAt),
            "EVENING"
        ),
        poolId = LotteryDataPool.MEGA_POOL.poolId,
        payload = numberPayload(LotteryProduct.MEGA_6_45.productId),
        verificationStatus = VerificationStatus.TRUE.name,
        evidenceSha256BySource = evidence
    )

    private fun lottoRecord(
        drawId: String,
        slotId: String,
        drawAt: String
    ) = CanonicalDrawHistoryRecord(
        identity = DrawIdentity(
            LotteryProduct.LOTTO_5_35.productId,
            drawId,
            Instant.parse(drawAt),
            slotId
        ),
        poolId = LotteryDataPool.LOTTO_POOL.poolId,
        payload = numberPayload(LotteryProduct.LOTTO_5_35.productId),
        verificationStatus = VerificationStatus.TRUE.name,
        evidenceSha256BySource = evidence
    )

    private fun audit(rows: List<CanonicalDrawHistoryRecord> = emptyList()) =
        AuditCanonicalHistoryCoverageUseCase(
            ReadCanonicalPoolHistoryUseCase(HistoryReader(rows)),
            clock
        ).execute()

    @Test
    fun reportsFiveProductsAndDoesNotCreateGapsFromIrregularCalendarDates() {
        val report = audit(
            listOf(
                megaRecord("01594", "2026-11-27T11:00:00Z"),
                megaRecord("01595", "2026-11-29T11:00:00Z"),
                megaRecord("01596", "2026-12-02T11:00:00Z")
            )
        )

        assertEquals(5, report.slots.size)
        assertEquals(3, report.totalCanonicalRecordCount)
        assertEquals(0L, report.totalMissingDrawIdCount)
        assertEquals(0, report.totalDuplicateDrawIdCount)
        val mega = report.slots.single { it.productId == "MEGA_6_45" }
        assertEquals("01594", mega.firstDrawId)
        assertEquals("01596", mega.lastDrawId)
        assertTrue(mega.sequenceComplete)
        assertTrue(mega.sequenceReason.contains("numerically consecutive"))
    }

    @Test
    fun identifiesAnActualMissingNaturalNumberBetweenCanonicalDrawIDs() {
        val report = audit(
            listOf(
                megaRecord("01594", "2026-11-27T11:00:00Z"),
                megaRecord("01596", "2026-12-02T11:00:00Z")
            )
        )
        val mega = report.slots.single { it.productId == "MEGA_6_45" }

        assertFalse(mega.sequenceComplete)
        assertEquals(1L, mega.missingDrawIdCount)
        assertEquals(listOf("01595"), mega.missingDrawIdPreview)
        assertEquals(1L, report.totalMissingDrawIdCount)
    }

    @Test
    fun detectsDuplicateNumericIDsEvenWhenTheyHaveDifferentDates() {
        val report = audit(
            listOf(
                megaRecord("01594", "2026-11-27T11:00:00Z"),
                megaRecord("01594", "2026-12-02T11:00:00Z")
            )
        )
        val mega = report.slots.single { it.productId == "MEGA_6_45" }

        assertFalse(mega.sequenceComplete)
        assertEquals(listOf("01594"), mega.duplicateDrawIds)
        assertEquals(1, report.totalDuplicateDrawIdCount)
    }

    @Test
    fun naturalDrawIDOrderIsIndependentOfTimestampOrder() {
        val report = audit(
            listOf(
                megaRecord("01595", "2026-11-27T11:00:00Z"),
                megaRecord("01594", "2026-12-02T11:00:00Z")
            )
        )
        val mega = report.slots.single { it.productId == "MEGA_6_45" }

        // The later date carries a lower ID; timestamps do not reorder the
        // source sequence or create an out-of-order condition.
        assertTrue(mega.sequenceComplete)
        assertEquals("01594", mega.firstDrawId)
        assertEquals("01595", mega.lastDrawId)
        assertEquals(0L, mega.missingDrawIdCount)
        assertTrue(mega.outOfOrderTransitions.isEmpty())
    }

    @Test
    fun lottoDayAndNightDrawIDsFormOneProductWideSequence() {
        val report = audit(
            listOf(
                lottoRecord("01041", "DAY_13", "2026-12-01T06:00:00Z"),
                lottoRecord("01042", "NIGHT_21", "2026-12-01T14:00:00Z"),
                lottoRecord("01043", "DAY_13", "2026-12-03T06:00:00Z"),
                lottoRecord("01044", "NIGHT_21", "2026-12-03T14:00:00Z")
            )
        )
        val lotto = report.slots.single { it.productId == "LOTTO_5_35" }

        assertEquals("ALL_SESSIONS", lotto.drawSlot)
        assertEquals(4, lotto.canonicalRecordCount)
        assertEquals("01041", lotto.firstDrawId)
        assertEquals("01044", lotto.lastDrawId)
        assertTrue(lotto.sequenceComplete)
        assertEquals(0L, lotto.missingDrawIdCount)
    }


    @Test
    fun reportsCanonicalRowsRejectedByIntegrityGateWithExactDrawIDAndReason() {
        val invalid = megaRecord("01595", "2026-11-29T11:00:00Z").copy(
            verificationStatus = VerificationStatus.PENDING.name
        )
        val report = audit(
            listOf(
                megaRecord("01594", "2026-11-27T11:00:00Z"),
                invalid,
                megaRecord("01596", "2026-12-02T11:00:00Z")
            )
        )

        val mega = report.slots.single { it.productId == "MEGA_6_45" }
        assertEquals(2, mega.canonicalRecordCount)
        assertEquals(1, mega.rejectedCanonicalRows.size)
        assertEquals("01595", mega.rejectedCanonicalRows.single().drawId)
        assertTrue(mega.rejectedCanonicalRows.single().reason.contains("not source-verified TRUE"))
        assertEquals(1, report.totalRejectedCanonicalRowCount)
        // Rejected rows are visible in diagnostics, but never silently included
        // in the accepted training sequence.
        assertFalse(mega.automaticTrainingEligible)
    }

    @Test
    fun emptyProductHistoryIsNotReportedAsACompleteSequence() {
        val report = audit()
        assertEquals(5, report.slots.size)
        assertTrue(report.slots.all { !it.sequenceComplete })
        assertTrue(report.slots.all { it.canonicalRecordCount == 0 })
    }
}
