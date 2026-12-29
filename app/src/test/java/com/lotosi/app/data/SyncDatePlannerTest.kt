package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LotteryDataPool
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.DatasetSnapshotScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class SyncDatePlannerTest {
    private val now = Instant.parse("2026-12-11T00:00:00Z")

    private fun record(
        productId: String,
        slot: String,
        id: String,
        drawAt: Instant
    ) = CanonicalDrawHistoryEntry(
        identity = DrawIdentity(productId, id, drawAt, slot),
        poolId = requireNotNull(LotteryDataPool.forProduct(productId)).poolId,
        payload = when (productId) {
            "MEGA_6_45" -> LotteryResultPayload.NumberDraw(
                productId, listOf("1", "2", "3", "4", "5", "6")
            )
            "POWER_6_55" -> LotteryResultPayload.NumberDraw(
                productId, listOf("1", "2", "3", "4", "5", "6"), "30"
            )
            "LOTTO_5_35" -> LotteryResultPayload.NumberDraw(
                productId, listOf("1", "2", "3", "4", "5"), "12"
            )
            else -> LotteryResultPayload.ThreeDigitDraw(
                productId,
                mapOf(
                    "SPECIAL" to listOf("000", "001"),
                    "FIRST" to listOf("002", "003", "004", "005"),
                    "SECOND" to listOf("006", "007", "008", "009", "010", "011"),
                    "THIRD" to listOf("012", "013", "014", "015", "016", "017", "018", "019")
                )
            )
        },
        verificationStatus = "TRUE",
        evidenceSha256BySource = emptyMap()
    )

    private fun sequentialRecords(
        productId: String,
        firstId: Int,
        count: Int,
        missingIndexes: Set<Int> = emptySet()
    ): List<CanonicalDrawHistoryEntry> =
        (0 until count).filterNot { it in missingIndexes }.map { index ->
            val lotto = productId == "LOTTO_5_35"
            val slot = if (lotto) {
                if (index % 2 == 0) "DAY_13" else "NIGHT_21"
            } else {
                "EVENING"
            }
            val drawAt = if (lotto) {
                Instant.parse("2026-09-01T06:00:00Z")
                    .plusSeconds((index / 2) * 86_400L + (index % 2) * 8 * 3_600L)
            } else {
                // Irregular multi-day intervals are allowed; natural IDs define the sequence.
                Instant.parse("2025-12-01T11:00:00Z")
                    .plusSeconds(index * 3L * 86_400L)
            }
            record(productId, slot, (firstId + index).toString().padStart(5, '0'), drawAt)
        }

    @Test
    fun emptyHistoryRequestsProductIndexDiscoveryAndDoesNotInventDateTargets() {
        val plan = SyncDatePlanner().plan(
            LatestDrawDiscoveryQuery("POWER_6_55", "EVENING"),
            emptyList(),
            now
        )
        assertEquals("DISCOVER_LATEST_ID", plan.status)
        assertNull(plan.date)
        assertNull(plan.inspectedDate)
        assertFalse(plan.windowComplete)
        assertEquals(161, plan.requiredWindowDrawCount)
        assertTrue(plan.reason.contains("product-index", ignoreCase = true))
    }

    @Test
    fun selectsExactlyTheLatest161ConsecutiveIDsAcrossIrregularCalendarIntervals() {
        val query = LatestDrawDiscoveryQuery("MEGA_6_45", "EVENING")
        val rows = sequentialRecords("MEGA_6_45", 15_000, 190)
        val plan = SyncDatePlanner().plan(query, rows, now)

        assertEquals("ID_SEQUENCE_READY", plan.status)
        assertNull(plan.date)
        assertTrue(plan.windowComplete)
        assertEquals(161, plan.verifiedWindowDrawCount)
        assertEquals(161, plan.sequenceAudit?.observedRecordCount)
        assertEquals("15029", plan.sequenceAudit?.firstDrawId)
        assertEquals("15189", plan.sequenceAudit?.lastDrawId)
        assertEquals(emptyList<String>(), plan.missingDrawIds)
    }

    @Test
    fun oneHundredSixtyConsecutiveCanonicalDrawsAreNotTrainingReady() {
        val plan = SyncDatePlanner().plan(
            LatestDrawDiscoveryQuery("MEGA_6_45", "EVENING"),
            sequentialRecords("MEGA_6_45", 15_000, 160),
            now
        )

        assertEquals("DISCOVER_LATEST_ID", plan.status)
        assertFalse(plan.windowComplete)
        assertEquals(161, plan.requiredWindowDrawCount)
        assertEquals(160, plan.verifiedWindowDrawCount)
        assertEquals(listOf("14999"), plan.missingDrawIds)
        assertEquals(1, plan.missingDrawIdCount)
        assertTrue(plan.reason.contains("exactly 161 consecutive TRUE natural Draw IDs"))
    }

    @Test
    fun missingNaturalIDInsideLatestInputWindowKeepsTrainingReadinessBlocked() {
        val query = LatestDrawDiscoveryQuery("POWER_6_55", "EVENING")
        // Range 01272..01432, with exactly 01431 absent.
        val rows = sequentialRecords(
            productId = "POWER_6_55",
            firstId = 1_272,
            count = 161,
            missingIndexes = setOf(159)
        )
        val plan = SyncDatePlanner().plan(
            query,
            rows,
            now,
            observedProviderDrawIds = listOf("01432")
        )

        assertEquals("DISCOVER_LATEST_ID", plan.status)
        assertFalse(plan.windowComplete)
        assertEquals(161, plan.requiredWindowDrawCount)
        assertEquals(1, plan.verifiedWindowDrawCount)
        assertEquals(listOf("01431"), plan.missingDrawIds)
        assertEquals(1, plan.missingDrawIdCount)
        assertTrue(plan.sequenceAudit?.isContiguous == true)
        assertTrue(plan.reason.contains("exactly 161 consecutive TRUE natural Draw IDs"))
        assertTrue(plan.reason.contains("suffix has 1"))
    }

    @Test
    fun singleProviderObservationCannotAnchorThe161DrawWindow() {
        val query = LatestDrawDiscoveryQuery("POWER_6_55", "EVENING")
        val plan = SyncDatePlanner().plan(
            query,
            emptyList(),
            now,
            observedProviderDrawIds = listOf("#01430", "01432", "1430")
        )

        assertEquals("DISCOVER_LATEST_ID", plan.status)
        assertEquals(0, plan.verifiedWindowDrawCount)
        assertTrue(plan.missingDrawIds.isEmpty())
        assertEquals(161, plan.missingDrawIdCount)
        assertFalse(plan.windowComplete)
        assertEquals(1L, plan.sourceIndexAudit?.missingDrawIdCount)
        assertTrue(plan.reason.contains("cannot anchor"))
    }

    @Test
    fun quorumLatestIDWithoutCanonicalHistoryDoesNotCreateBackfillTargets() {
        val query = LatestDrawDiscoveryQuery("POWER_6_55", "EVENING")
        val plan = SyncDatePlanner().plan(
            query,
            emptyList(),
            now,
            observedProviderDrawIds = listOf("#01430", "01432", "1430"),
            quorumLatestDrawId = "#01432"
        )

        assertEquals("DISCOVER_LATEST_ID", plan.status)
        assertTrue(plan.missingDrawIds.isEmpty())
        assertEquals(0, plan.verifiedWindowDrawCount)
        assertFalse(plan.windowComplete)
        assertEquals(1L, plan.sourceIndexAudit?.missingDrawIdCount)
    }

    @Test
    fun oneProviderOutlierCannotMoveWindowBeyondLatestCanonicalTrueID() {
        val query = LatestDrawDiscoveryQuery("POWER_6_55", "EVENING")
        val rows = sequentialRecords("POWER_6_55", 1_272, 161)
        val plan = SyncDatePlanner().plan(
            query,
            rows,
            now,
            observedProviderDrawIds = listOf("01500")
        )

        assertEquals("ID_SEQUENCE_READY", plan.status)
        assertTrue(plan.windowComplete)
        assertEquals(161, plan.verifiedWindowDrawCount)
        assertEquals(emptyList<String>(), plan.missingDrawIds)
    }

    @Test
    fun alreadyCanonicalIDsAreNotQueuedAgainAndWindowIsComplete() {
        val query = LatestDrawDiscoveryQuery("MEGA_6_45", "EVENING")
        val rows = sequentialRecords("MEGA_6_45", 15_000, 161)
        val latestId = rows.last().identity.drawId
        val plan = SyncDatePlanner().plan(
            query,
            rows,
            now,
            observedProviderDrawIds = listOf("01500", latestId)
        )

        assertEquals("ID_SEQUENCE_READY", plan.status)
        assertTrue(plan.windowComplete)
        assertEquals(161, plan.verifiedWindowDrawCount)
        assertEquals(emptyList<String>(), plan.missingDrawIds)
    }

    @Test
    fun readinessUsesNaturalDrawCountAcrossDifferentCalendarSpans() {
        val powerRows = sequentialRecords("POWER_6_55", 20_000, 161)
        val lottoRows = sequentialRecords("LOTTO_5_35", 10_000, 161)
        val powerSpanDays = Duration.between(
            powerRows.first().identity.drawAt,
            powerRows.last().identity.drawAt
        ).toDays()
        val lottoSpanDays = Duration.between(
            lottoRows.first().identity.drawAt,
            lottoRows.last().identity.drawAt
        ).toDays()

        assertTrue("Three-draws-per-week stream spans more than one calendar year.", powerSpanDays > 365)
        assertTrue("Two-session daily Lotto stream spans less than one calendar year.", lottoSpanDays < 365)

        val powerPlan = SyncDatePlanner().plan(
            LatestDrawDiscoveryQuery("POWER_6_55", "EVENING"), powerRows, now
        )
        val lottoPlan = SyncDatePlanner().plan(
            LatestDrawDiscoveryQuery("LOTTO_5_35", DatasetSnapshotScope.ALL_SESSIONS),
            lottoRows,
            now
        )

        assertEquals("ID_SEQUENCE_READY", powerPlan.status)
        assertEquals("ID_SEQUENCE_READY", lottoPlan.status)
        assertEquals(161, powerPlan.verifiedWindowDrawCount)
        assertEquals(161, lottoPlan.verifiedWindowDrawCount)
    }

    @Test
    fun lottoCountsDayAndNightTogetherAsOne161DrawWindow() {
        val query = LatestDrawDiscoveryQuery(
            "LOTTO_5_35",
            DatasetSnapshotScope.ALL_SESSIONS
        )
        val rows = sequentialRecords("LOTTO_5_35", 10_000, 161)
        val plan = SyncDatePlanner().plan(query, rows, now)

        assertEquals("ID_SEQUENCE_READY", plan.status)
        assertTrue(plan.windowComplete)
        assertEquals(161, plan.verifiedWindowDrawCount)
        assertEquals(161, plan.sequenceAudit?.observedRecordCount)
        assertEquals(setOf("DAY_13", "NIGHT_21"), rows.map { it.identity.drawSlot }.toSet())
        assertEquals(81, rows.count { it.identity.drawSlot == "DAY_13" })
        assertEquals(80, rows.count { it.identity.drawSlot == "NIGHT_21" })
    }

    @Test
    fun selectsExactlyTheLatest161FromA200DrawCanonicalInput() {
        val rows = sequentialRecords("MEGA_6_45", 20_000, 200)
        val plan = SyncDatePlanner().plan(
            LatestDrawDiscoveryQuery("MEGA_6_45", "EVENING"),
            rows,
            now
        )

        assertEquals("ID_SEQUENCE_READY", plan.status)
        assertTrue(plan.windowComplete)
        assertEquals(200, rows.size)
        assertEquals(161, plan.requiredWindowDrawCount)
        assertEquals(161, plan.verifiedWindowDrawCount)
        assertEquals("20039", plan.sequenceAudit?.firstDrawId)
        assertEquals("20199", plan.sequenceAudit?.lastDrawId)
    }

    @Test
    fun gapOutsideTheLatest161DoesNotBlockTheSelectedWindow() {
        val rows = sequentialRecords(
            productId = "POWER_6_55",
            firstId = 21_000,
            count = 200,
            missingIndexes = setOf(0)
        )
        val plan = SyncDatePlanner().plan(
            LatestDrawDiscoveryQuery("POWER_6_55", "EVENING"),
            rows,
            now
        )

        assertEquals(199, rows.size)
        assertEquals("ID_SEQUENCE_READY", plan.status)
        assertTrue(plan.windowComplete)
        assertEquals(161, plan.verifiedWindowDrawCount)
        assertEquals("21039", plan.sequenceAudit?.firstDrawId)
        assertEquals("21199", plan.sequenceAudit?.lastDrawId)
    }
}
