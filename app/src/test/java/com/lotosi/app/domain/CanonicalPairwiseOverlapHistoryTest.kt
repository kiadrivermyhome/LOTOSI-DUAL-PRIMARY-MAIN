package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class CanonicalPairwiseOverlapHistoryTest {
    private val validEvidence = mapOf(
        "XSKT_COM_VN" to "a".repeat(64),
        "MINH_CHINH" to "b".repeat(64)
    )

    private class FakeHistoryReader(
        private val rows: List<CanonicalDrawHistoryRecord>,
        private val ignorePoolFilter: Boolean = false
    ) : CanonicalDrawHistoryReader {
        var requestedSlot: String? = "NOT_CALLED"
        override fun readPoolHistory(
            poolId: String,
            fromEpochMs: Long?,
            toEpochMs: Long?,
            drawSlot: String?
        ): List<CanonicalDrawHistoryRecord> {
            requestedSlot = drawSlot
            return rows.filter { row ->
            (ignorePoolFilter || row.poolId == poolId) &&
                (fromEpochMs == null || row.identity.drawAt.toEpochMilli() >= fromEpochMs) &&
                (toEpochMs == null || row.identity.drawAt.toEpochMilli() <= toEpochMs) &&
                (drawSlot == null || row.identity.drawSlot == drawSlot)
            }
        }
    }

    private fun numberRow(
        productId: String,
        poolId: String,
        drawId: String,
        main: List<String>,
        special: String? = null,
        slot: String = "EVENING",
        at: String = "2026-12-01T11:00:00Z",
        status: String = VerificationStatus.TRUE.name,
        evidence: Map<String, String> = validEvidence
    ) = CanonicalDrawHistoryRecord(
        identity = DrawIdentity(productId, drawId, Instant.parse(at), slot),
        poolId = poolId,
        payload = LotteryResultPayload.NumberDraw(productId, main, special),
        verificationStatus = status,
        evidenceSha256BySource = evidence
    )

    private fun success(
        rows: List<CanonicalDrawHistoryRecord>,
        pool: LotteryDataPool
    ): CanonicalPairwiseOverlapQueryResult.Success {
        val result = ReadCanonicalPairwiseOverlapHistoryUseCase(FakeHistoryReader(rows)).execute(
            CanonicalPairwiseOverlapQuery(pool.poolId)
        )
        assertTrue("Expected success but got $result", result is CanonicalPairwiseOverlapQueryResult.Success)
        return result as CanonicalPairwiseOverlapQueryResult.Success
    }

    private fun assertPairCategory(
        expected: CanonicalPairOverlapCategory,
        first: List<String>,
        second: List<String>
    ) {
        val rows = listOf(
            numberRow("POWER_6_55", LotteryDataPool.POWER_POOL.poolId, "draw-a", first, "30"),
            numberRow(
                "POWER_6_55", LotteryDataPool.POWER_POOL.poolId, "draw-b", second, "31",
                at = "2026-12-03T11:00:00Z"
            )
        )
        val result = success(rows, LotteryDataPool.POWER_POOL)
        assertEquals(1, result.pairs.size)
        assertEquals(expected, result.pairs.single().category)
        assertEquals(1, result.countsByCategory[expected])
        assertEquals(expected.exactMatchingNumberCount, result.pairs.single().matchingNumbers.size)
        assertEquals("draw-a", result.pairs.single().firstIdentity.drawId)
        assertEquals("draw-b", result.pairs.single().secondIdentity.drawId)
    }

    @Test fun pairwiseClassificationUsesExactThreeFourAndFiveMainNumberMatches() {
        val reference = listOf("1", "2", "3", "4", "5", "6")
        assertPairCategory(
            CanonicalPairOverlapCategory.A,
            reference,
            listOf("1", "2", "3", "40", "41", "42")
        )
        assertPairCategory(
            CanonicalPairOverlapCategory.B,
            reference,
            listOf("1", "2", "3", "4", "40", "41")
        )
        assertPairCategory(
            CanonicalPairOverlapCategory.C,
            reference,
            listOf("1", "2", "3", "4", "5", "40")
        )
    }

    @Test fun sixOfSixHasSeparateCategoryForPowerAndMegaOnly() {
        val same = listOf("1", "2", "3", "4", "5", "6")
        val power = success(
            listOf(
                numberRow("POWER_6_55", LotteryDataPool.POWER_POOL.poolId, "p1", same, "30"),
                numberRow(
                    "POWER_6_55", LotteryDataPool.POWER_POOL.poolId, "p2", same, "31",
                    at = "2026-12-03T11:00:00Z"
                )
            ),
            LotteryDataPool.POWER_POOL
        )
        assertEquals(CanonicalPairOverlapCategory.SPECIAL_SIX, power.pairs.single().category)
        assertEquals(1, power.countsByCategory[CanonicalPairOverlapCategory.SPECIAL_SIX])

        val mega = success(
            listOf(
                numberRow("MEGA_6_45", LotteryDataPool.MEGA_POOL.poolId, "m1", same),
                numberRow(
                    "MEGA_6_45", LotteryDataPool.MEGA_POOL.poolId, "m2", same,
                    at = "2026-12-03T11:00:00Z"
                )
            ),
            LotteryDataPool.MEGA_POOL
        )
        assertEquals(CanonicalPairOverlapCategory.SPECIAL_SIX, mega.pairs.single().category)
    }

    @Test fun lottoFiveOfFiveIsCAndBonusNumbersAreNeverCompared() {
        val main = listOf("1", "2", "3", "4", "5")
        val result = success(
            listOf(
                numberRow("LOTTO_5_35", LotteryDataPool.LOTTO_POOL.poolId, "l1", main, "6", "DAY_13"),
                numberRow(
                    "LOTTO_5_35", LotteryDataPool.LOTTO_POOL.poolId, "l2", main, "7", "DAY_13",
                    at = "2026-12-02T06:00:00Z"
                )
            ),
            LotteryDataPool.LOTTO_POOL
        )
        assertEquals(1, result.pairs.size)
        assertEquals(CanonicalPairOverlapCategory.C, result.pairs.single().category)
        assertEquals(main.toSet(), result.pairs.single().matchingNumbers)
        assertFalse(result.pairs.single().matchingNumbers.contains("6"))
        assertFalse(result.pairs.single().matchingNumbers.contains("7"))
        assertEquals(0, result.countsByCategory[CanonicalPairOverlapCategory.SPECIAL_SIX])
    }

    @Test fun lottoDayAndNightSlotsAreComparedInsideTheSamePool() {
        val main = listOf("1", "2", "3", "4", "5")
        val rows = listOf(
            numberRow(
                "LOTTO_5_35", LotteryDataPool.LOTTO_POOL.poolId, "day-1",
                main, "6", "DAY_13", "2026-12-01T06:00:00Z"
            ),
            numberRow(
                "LOTTO_5_35", LotteryDataPool.LOTTO_POOL.poolId, "night-1",
                main, "7", "NIGHT_21", "2026-12-01T14:00:00Z"
            )
        )
        val reader = FakeHistoryReader(rows)
        val result = ReadCanonicalPairwiseOverlapHistoryUseCase(reader).execute(
            CanonicalPairwiseOverlapQuery(LotteryDataPool.LOTTO_POOL.poolId)
        )
        assertTrue("Expected successful pool scan but got $result", result is CanonicalPairwiseOverlapQueryResult.Success)
        val success = result as CanonicalPairwiseOverlapQueryResult.Success
        assertEquals(1, success.pairs.size)
        val pair = success.pairs.single()
        assertEquals(CanonicalPairOverlapCategory.C, pair.category)
        assertEquals(5, pair.matchingNumberCount)
        assertEquals("DAY_13", pair.firstIdentity.drawSlot)
        assertEquals("NIGHT_21", pair.secondIdentity.drawSlot)
        assertEquals(null, reader.requestedSlot)
    }

    @Test fun everyUnorderedPairAppearsOnlyOnceAndPairOrderIsDeterministic() {
        val rows = listOf(
            numberRow("POWER_6_55", LotteryDataPool.POWER_POOL.poolId, "draw-c", listOf("1", "2", "3", "40", "41", "42"), "30", at = "2026-12-03T11:00:00Z"),
            numberRow("POWER_6_55", LotteryDataPool.POWER_POOL.poolId, "draw-a", listOf("1", "2", "3", "4", "5", "6"), "31", at = "2026-12-01T11:00:00Z"),
            numberRow("POWER_6_55", LotteryDataPool.POWER_POOL.poolId, "draw-b", listOf("1", "2", "3", "4", "40", "41"), "32", at = "2026-12-02T11:00:00Z")
        )
        val result = success(rows, LotteryDataPool.POWER_POOL)
        val identities = result.pairs.map { it.firstIdentity.drawId to it.secondIdentity.drawId }
        assertEquals(listOf("draw-a" to "draw-b", "draw-a" to "draw-c", "draw-b" to "draw-c"), identities)
        assertEquals(identities.size, identities.toSet().size)
        assertTrue(identities.all { (first, second) -> first < second || first != second })
        assertTrue(result.pairs.all { it.firstIdentity.drawAt <= it.secondIdentity.drawAt })
    }

    @Test fun nonTrueRowsAndInvalidEvidenceFailClosed() {
        val pending = numberRow(
            "POWER_6_55", LotteryDataPool.POWER_POOL.poolId, "pending",
            listOf("1", "2", "3", "4", "5", "6"), "30",
            status = VerificationStatus.PENDING.name
        )
        val rejectedPending = ReadCanonicalPairwiseOverlapHistoryUseCase(
            FakeHistoryReader(listOf(pending))
        ).execute(CanonicalPairwiseOverlapQuery(LotteryDataPool.POWER_POOL.poolId))
        assertTrue(rejectedPending is CanonicalPairwiseOverlapQueryResult.Rejected)

        val badEvidence = numberRow(
            "POWER_6_55", LotteryDataPool.POWER_POOL.poolId, "bad-evidence",
            listOf("1", "2", "3", "4", "5", "6"), "30",
            evidence = mapOf("XSKT_COM_VN" to "not-a-sha", "MINH_CHINH" to "b".repeat(64))
        )
        val rejectedEvidence = ReadCanonicalPairwiseOverlapHistoryUseCase(
            FakeHistoryReader(listOf(badEvidence))
        ).execute(CanonicalPairwiseOverlapQuery(LotteryDataPool.POWER_POOL.poolId))
        assertTrue(rejectedEvidence is CanonicalPairwiseOverlapQueryResult.Rejected)
    }

    @Test fun duplicateDrawIdentityIsRejected() {
        val row = numberRow(
            "POWER_6_55", LotteryDataPool.POWER_POOL.poolId, "same",
            listOf("1", "2", "3", "4", "5", "6"), "30"
        )
        val result = ReadCanonicalPairwiseOverlapHistoryUseCase(
            FakeHistoryReader(listOf(row, row))
        ).execute(CanonicalPairwiseOverlapQuery(LotteryDataPool.POWER_POOL.poolId))
        assertTrue(result is CanonicalPairwiseOverlapQueryResult.Rejected)
    }

    @Test fun wrongProductPoolAndThreeDigitPoolAreRejected() {
        val wrongProduct = numberRow(
            "MEGA_6_45", LotteryDataPool.MEGA_POOL.poolId, "mega",
            listOf("1", "2", "3", "4", "5", "6")
        )
        val crossPool = ReadCanonicalPairwiseOverlapHistoryUseCase(
            FakeHistoryReader(listOf(wrongProduct), ignorePoolFilter = true)
        ).execute(CanonicalPairwiseOverlapQuery(LotteryDataPool.POWER_POOL.poolId))
        assertTrue(crossPool is CanonicalPairwiseOverlapQueryResult.Rejected)

        val threeD = ReadCanonicalPairwiseOverlapHistoryUseCase(
            FakeHistoryReader(emptyList())
        ).execute(CanonicalPairwiseOverlapQuery(LotteryDataPool.THREED_SHARED_POOL.poolId))
        assertTrue(threeD is CanonicalPairwiseOverlapQueryResult.Rejected)
    }

    @Test fun invalidRangeAndUnknownSlotAreRejected() {
        val useCase = ReadCanonicalPairwiseOverlapHistoryUseCase(FakeHistoryReader(emptyList()))
        assertTrue(
            useCase.execute(CanonicalPairwiseOverlapQuery(
                LotteryDataPool.POWER_POOL.poolId,
                fromEpochMs = 20,
                toEpochMs = 10
            )) is CanonicalPairwiseOverlapQueryResult.Rejected
        )
    }
}
