package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class TrainingHistoryWindowPolicyTest {
    private val evidence = mapOf(
        "XSKT_COM_VN" to "a".repeat(64),
        "MINH_CHINH" to "b".repeat(64)
    )

    private fun payload(productId: String): LotteryResultPayload = when (productId) {
        "MEGA_6_45" -> LotteryResultPayload.NumberDraw(
            productId, listOf("1", "2", "3", "4", "5", "6")
        )
        "POWER_6_55" -> LotteryResultPayload.NumberDraw(
            productId, listOf("1", "2", "3", "4", "5", "6"), "30"
        )
        "LOTTO_5_35" -> LotteryResultPayload.NumberDraw(
            productId, listOf("1", "2", "3", "4", "5"), "12"
        )
        "MAX_3D", "MAX_3D_PRO" -> LotteryResultPayload.ThreeDigitDraw(
            productId,
            mapOf(
                "SPECIAL" to listOf("000", "001"),
                "FIRST" to listOf("002", "003", "004", "005"),
                "SECOND" to listOf("006", "007", "008", "009", "010", "011"),
                "THIRD" to listOf("012", "013", "014", "015", "016", "017", "018", "019")
            )
        )
        else -> error("Unknown test product: $productId")
    }

    private fun draw(
        productId: String,
        drawId: String,
        drawAt: String,
        slot: String = "EVENING"
    ) = DatasetSnapshotDraw(
        identity = DrawIdentity(productId, drawId, Instant.parse(drawAt), slot),
        payload = payload(productId),
        evidenceRecordIdsBySource = evidence
    )

    private fun snapshot(
        productId: String,
        scope: String,
        draws: List<DatasetSnapshotDraw>
    ): DatasetSnapshot = DatasetSnapshotCodec.create(
        productId = productId,
        poolId = requireNotNull(LotteryDataPool.forProduct(productId)).poolId,
        drawSlot = scope,
        cutoffAt = Instant.parse("2026-12-11T23:59:00Z"),
        draws = draws.sortedWith { first, second ->
            DrawIdSequenceAuditor.compareNaturalDrawIds(
                first.identity.drawId,
                second.identity.drawId
            )
        }
    )

    @Test
    fun irregularCalendarIntervalsAndWeekdaysDoNotCreateDrawIdGaps() {
        val productId = "MEGA_6_45"
        val draws = listOf(
            draw(productId, "01594", "2026-11-27T11:00:00Z"),
            draw(productId, "01595", "2026-11-29T11:00:00Z"),
            draw(productId, "01596", "2026-12-02T11:00:00Z")
        )
        val decision = TrainingHistoryWindowPolicy.evaluate(
            snapshot(productId, "EVENING", draws)
        )

        assertFalse(decision.eligible)
        assertTrue(decision.sequenceComplete)
        assertEquals(118, decision.requiredDrawCount)
        assertEquals(3, decision.observedDrawCount)
        assertEquals("01594", decision.firstDrawId)
        assertEquals("01596", decision.lastDrawId)
        assertEquals(0L, decision.missingDrawIdCount)
    }

    @Test
    fun missingNaturalNumberInTheSequenceBlocksTrainingHistoryAdmission() {
        val productId = "POWER_6_55"
        val draws = listOf(
            draw(productId, "01430", "2026-11-28T11:00:00Z"),
            draw(productId, "01432", "2026-12-03T11:00:00Z")
        )
        val decision = TrainingHistoryWindowPolicy.evaluate(
            snapshot(productId, "EVENING", draws)
        )

        assertFalse(decision.eligible)
        assertEquals(1L, decision.missingDrawIdCount)
        assertEquals(listOf("01431"), decision.missingDrawIdPreview)
        assertTrue(decision.reason.contains("01431"))
    }

    @Test
    fun duplicateNumericIDsAreRejectedButTimestampOrderDoesNotCreateAnIDGap() {
        val productId = "MEGA_6_45"
        val duplicate = TrainingHistoryWindowPolicy.evaluate(
            snapshot(
                productId,
                "EVENING",
                listOf(
                    draw(productId, "01594", "2026-11-27T11:00:00Z"),
                    draw(productId, "01594", "2026-12-02T11:00:00Z")
                )
            )
        )
        assertFalse(duplicate.eligible)
        assertEquals(listOf("01594"), duplicate.duplicateDrawIds)

        val timestampOrderDiffersFromIdOrder = TrainingHistoryWindowPolicy.evaluate(
            snapshot(
                productId,
                "EVENING",
                listOf(
                    draw(productId, "01595", "2026-11-27T11:00:00Z"),
                    draw(productId, "01594", "2026-12-02T11:00:00Z"),
                    draw(productId, "01596", "2026-12-03T11:00:00Z")
                )
            )
        )
        assertFalse(timestampOrderDiffersFromIdOrder.eligible)
        assertTrue(timestampOrderDiffersFromIdOrder.sequenceComplete)
        assertEquals(118, timestampOrderDiffersFromIdOrder.requiredDrawCount)
        assertEquals(0L, timestampOrderDiffersFromIdOrder.missingDrawIdCount)
        assertTrue(timestampOrderDiffersFromIdOrder.outOfOrderTransitions.isEmpty())
    }

    @Test
    fun lottoDayAndNightShareOneContinuousProductWideSequence() {
        val productId = "LOTTO_5_35"
        val draws = listOf(
            draw(productId, "01041", "2026-12-01T06:00:00Z", "DAY_13"),
            draw(productId, "01042", "2026-12-01T14:00:00Z", "NIGHT_21"),
            draw(productId, "01043", "2026-12-03T06:00:00Z", "DAY_13"),
            draw(productId, "01044", "2026-12-03T14:00:00Z", "NIGHT_21")
        )
        val decision = TrainingHistoryWindowPolicy.evaluate(
            snapshot(productId, DatasetSnapshotScope.ALL_SESSIONS, draws)
        )

        assertFalse(decision.eligible)
        assertTrue(decision.sequenceComplete)
        assertEquals(181, decision.requiredDrawCount)
        assertEquals(4, decision.observedDrawCount)
        assertEquals("01041", decision.firstDrawId)
        assertEquals("01044", decision.lastDrawId)
        assertEquals(0L, decision.missingDrawIdCount)
    }

    @Test
    fun megaPowerReadinessRequiresOneTargetPlusTheLargestDrawCountWindow() {
        val productId = "MEGA_6_45"
        fun create(count: Int): DatasetSnapshot {
            val draws = (0 until count).map { index ->
                val id = (15000 + index).toString().padStart(5, '0')
                val day = 1 + ((index * 7) % 27)
                draw(
                    productId,
                    id,
                    "2026-11-${day.toString().padStart(2, '0')}T11:00:00Z"
                )
            }
            return snapshot(productId, "EVENING", draws)
        }

        val enough = TrainingHistoryWindowPolicy.evaluate(create(118))
        assertTrue(enough.reason, enough.eligible)
        assertTrue(enough.sequenceComplete)
        assertEquals(118, enough.requiredDrawCount)
        assertEquals(118, enough.observedDrawCount)

        val oneShort = TrainingHistoryWindowPolicy.evaluate(create(117))
        assertFalse(oneShort.eligible)
        assertTrue(oneShort.sequenceComplete)
        assertEquals(117, oneShort.observedDrawCount)
        assertTrue(oneShort.reason.contains("118 natural IDs"))
    }

    @Test
    fun lottoReadinessUsesOneContinuous181DrawSequenceAcrossBothSessions() {
        val productId = "LOTTO_5_35"
        val draws = (0 until 181).map { index ->
            val id = (1041 + index).toString().padStart(5, '0')
            val day = 1 + ((index * 7) % 27)
            val slot = if (index % 2 == 0) "DAY_13" else "NIGHT_21"
            val time = if (slot == "DAY_13") "06:00:00" else "14:00:00"
            draw(productId, id, "2026-12-${day.toString().padStart(2, '0')}T${time}Z", slot)
        }
        val decision = TrainingHistoryWindowPolicy.evaluate(
            snapshot(productId, DatasetSnapshotScope.ALL_SESSIONS, draws)
        )

        assertTrue(decision.reason, decision.eligible)
        assertTrue(decision.sequenceComplete)
        assertEquals(181, decision.requiredDrawCount)
        assertEquals(181, decision.observedDrawCount)
        assertEquals("01041", decision.firstDrawId)
        assertEquals("01221", decision.lastDrawId)
    }

    @Test
    fun lottoSequenceDoesNotResetAtTheSessionBoundary() {
        val productId = "LOTTO_5_35"
        val draws = listOf(
            draw(productId, "01041", "2026-12-01T06:00:00Z", "DAY_13"),
            draw(productId, "01043", "2026-12-01T14:00:00Z", "NIGHT_21")
        )
        val decision = TrainingHistoryWindowPolicy.evaluate(
            snapshot(productId, DatasetSnapshotScope.ALL_SESSIONS, draws)
        )

        assertFalse(decision.eligible)
        assertEquals(listOf("01042"), decision.missingDrawIdPreview)
    }

    @Test
    fun oneNaturalDrawIDPassesSequenceIntegrityButFailsFeatureWindowDepth() {
        val productId = "MAX_3D"
        val decision = TrainingHistoryWindowPolicy.evaluate(
            snapshot(
                productId,
                "EVENING",
                listOf(draw(productId, "01166", "2026-12-02T11:00:00Z"))
            )
        )
        assertFalse(decision.eligible)
        assertTrue(decision.sequenceComplete)
        assertEquals(2, decision.requiredDrawCount)
        assertEquals(1, decision.observedDrawCount)
        assertEquals(0L, decision.missingDrawIdCount)
    }
}
