package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class CanonicalPoolHistoryQueryTest {
    private val reference = listOf("1", "2", "3", "4", "5", "6")

    private fun powerRow(
        drawId: String,
        main: List<String>,
        special: String? = "30",
        at: String = "2026-12-01T11:00:00Z"
    ) = CanonicalDrawHistoryRecord(
        identity = DrawIdentity(
            productId = "POWER_6_55",
            drawId = drawId,
            drawAt = Instant.parse(at),
            drawSlot = "EVENING"
        ),
        poolId = LotteryDataPool.POWER_POOL.poolId,
        payload = LotteryResultPayload.NumberDraw("POWER_6_55", main, special),
        verificationStatus = VerificationStatus.TRUE.name,
        evidenceSha256BySource = mapOf(
            "XSKT_COM_VN" to "a".repeat(64),
            "MINH_CHINH" to "b".repeat(64)
        )
    )

    private class FakeHistoryReader(
        private val rows: List<CanonicalDrawHistoryRecord>,
        private val filterPool: Boolean = true
    ) : CanonicalDrawHistoryReader {
        var requestedPoolId: String? = null
        var requestedSlot: String? = null

        override fun readPoolHistory(
            poolId: String,
            fromEpochMs: Long?,
            toEpochMs: Long?,
            drawSlot: String?
        ): List<CanonicalDrawHistoryRecord> {
            requestedPoolId = poolId
            requestedSlot = drawSlot
            return rows.filter { row ->
                (!filterPool || row.poolId == poolId) &&
                    (fromEpochMs == null || row.identity.drawAt.toEpochMilli() >= fromEpochMs) &&
                    (toEpochMs == null || row.identity.drawAt.toEpochMilli() <= toEpochMs) &&
                    (drawSlot == null || row.identity.drawSlot == drawSlot)
            }
        }
    }

    private fun success(result: CanonicalPoolHistoryQueryResult): List<CanonicalDrawHistoryRecord> {
        assertTrue("Expected successful pool query but was $result", result is CanonicalPoolHistoryQueryResult.Success)
        return (result as CanonicalPoolHistoryQueryResult.Success).records
    }

    @Test fun contractDefinesFiveLogicalPoolsAndNineCumulativeAbcViews() {
        assertEquals(5, LotteryDataPool.entries.size)
        val subsets = LotteryDataPool.entries.flatMap { it.abcSubsets() }
        assertEquals(9, subsets.size)
        assertEquals(9, subsets.toSet().size)
        assertEquals(
            setOf(
                LotteryPoolAbcSubset(LotteryDataPool.POWER_POOL.poolId, AbcOverlapGroup.A),
                LotteryPoolAbcSubset(LotteryDataPool.POWER_POOL.poolId, AbcOverlapGroup.B),
                LotteryPoolAbcSubset(LotteryDataPool.POWER_POOL.poolId, AbcOverlapGroup.C)
            ),
            LotteryDataPool.POWER_POOL.abcSubsets()
        )
        assertTrue(LotteryDataPool.THREED_SHARED_POOL.abcSubsets().isEmpty())
        assertEquals(
            setOf(LotteryDataPool.POWER_POOL, LotteryDataPool.MEGA_POOL, LotteryDataPool.LOTTO_POOL),
            LotteryDataPool.entries.filter { it.abcEnabled }.toSet()
        )
    }

    @Test fun abcGroupsAreCumulativeQueriesOverOneCanonicalPool() {
        val rows = listOf(
            powerRow("three", listOf("1", "2", "3", "40", "41", "42")),
            powerRow("four", listOf("1", "2", "3", "4", "40", "41")),
            powerRow("five", listOf("1", "2", "3", "4", "5", "40")),
            powerRow("six", reference),
            powerRow("bonus-only", listOf("7", "8", "9", "10", "11", "12"), special = "1")
        )
        val useCase = ReadCanonicalPoolHistoryUseCase(FakeHistoryReader(rows))

        val groupA = success(useCase.execute(CanonicalPoolHistoryQuery(
            poolId = LotteryDataPool.POWER_POOL.poolId,
            referenceMainNumbers = reference,
            abcGroup = AbcOverlapGroup.A
        )))
        val groupB = success(useCase.execute(CanonicalPoolHistoryQuery(
            poolId = LotteryDataPool.POWER_POOL.poolId,
            referenceMainNumbers = reference,
            abcGroup = AbcOverlapGroup.B
        )))
        val groupC = success(useCase.execute(CanonicalPoolHistoryQuery(
            poolId = LotteryDataPool.POWER_POOL.poolId,
            referenceMainNumbers = reference,
            abcGroup = AbcOverlapGroup.C
        )))

        assertEquals(setOf("three", "four", "five", "six"), groupA.map { it.identity.drawId }.toSet())
        assertEquals(setOf("four", "five", "six"), groupB.map { it.identity.drawId }.toSet())
        assertEquals(setOf("five", "six"), groupC.map { it.identity.drawId }.toSet())
        assertTrue(groupA.none { it.identity.drawId == "bonus-only" })
    }

    @Test fun poolQueryDelegatesPoolAndExactDrawSlotWithoutCreatingChildStorage() {
        val lottoDay = CanonicalDrawHistoryRecord(
            identity = DrawIdentity(
                "LOTTO_5_35", "day", Instant.parse("2026-12-01T06:00:00Z"), "DAY_13"
            ),
            poolId = LotteryDataPool.LOTTO_POOL.poolId,
            payload = LotteryResultPayload.NumberDraw(
                "LOTTO_5_35", listOf("1", "2", "3", "4", "5"), "6"
            ),
            verificationStatus = VerificationStatus.TRUE.name,
            evidenceSha256BySource = mapOf(
                "XSKT_COM_VN" to "c".repeat(64),
                "MINH_CHINH" to "d".repeat(64)
            )
        )
        val reader = FakeHistoryReader(listOf(lottoDay))
        val result = success(ReadCanonicalPoolHistoryUseCase(reader).execute(
            CanonicalPoolHistoryQuery(
                poolId = LotteryDataPool.LOTTO_POOL.poolId,
                drawSlot = "DAY_13"
            )
        ))

        assertEquals(listOf("day"), result.map { it.identity.drawId })
        assertEquals(LotteryDataPool.LOTTO_POOL.poolId, reader.requestedPoolId)
        assertEquals("DAY_13", reader.requestedSlot)
    }


    @Test fun lottoAbcUsesFiveMainNumbersAndExcludesItsBonus() {
        val lottoRows = listOf(
            CanonicalDrawHistoryRecord(
                DrawIdentity("LOTTO_5_35", "lotto-three", Instant.parse("2026-12-01T06:00:00Z"), "DAY_13"),
                LotteryDataPool.LOTTO_POOL.poolId,
                LotteryResultPayload.NumberDraw("LOTTO_5_35", listOf("1", "2", "3", "20", "21"), "4"),
                VerificationStatus.TRUE.name,
                mapOf("XSKT_COM_VN" to "a".repeat(64), "MINH_CHINH" to "b".repeat(64))
            ),
            CanonicalDrawHistoryRecord(
                DrawIdentity("LOTTO_5_35", "lotto-four", Instant.parse("2026-12-02T06:00:00Z"), "DAY_13"),
                LotteryDataPool.LOTTO_POOL.poolId,
                LotteryResultPayload.NumberDraw("LOTTO_5_35", listOf("1", "2", "3", "4", "20"), "5"),
                VerificationStatus.TRUE.name,
                mapOf("XSKT_COM_VN" to "a".repeat(64), "MINH_CHINH" to "b".repeat(64))
            ),
            CanonicalDrawHistoryRecord(
                DrawIdentity("LOTTO_5_35", "lotto-five", Instant.parse("2026-12-03T06:00:00Z"), "DAY_13"),
                LotteryDataPool.LOTTO_POOL.poolId,
                LotteryResultPayload.NumberDraw("LOTTO_5_35", listOf("1", "2", "3", "4", "5"), "6"),
                VerificationStatus.TRUE.name,
                mapOf("XSKT_COM_VN" to "a".repeat(64), "MINH_CHINH" to "b".repeat(64))
            )
        )
        val useCase = ReadCanonicalPoolHistoryUseCase(FakeHistoryReader(lottoRows))
        val lottoReference = listOf("1", "2", "3", "4", "5")

        val groupA = success(useCase.execute(CanonicalPoolHistoryQuery(
            poolId = LotteryDataPool.LOTTO_POOL.poolId,
            referenceMainNumbers = lottoReference,
            abcGroup = AbcOverlapGroup.A
        )))
        val groupB = success(useCase.execute(CanonicalPoolHistoryQuery(
            poolId = LotteryDataPool.LOTTO_POOL.poolId,
            referenceMainNumbers = lottoReference,
            abcGroup = AbcOverlapGroup.B
        )))
        val groupC = success(useCase.execute(CanonicalPoolHistoryQuery(
            poolId = LotteryDataPool.LOTTO_POOL.poolId,
            referenceMainNumbers = lottoReference,
            abcGroup = AbcOverlapGroup.C
        )))

        assertEquals(setOf("lotto-three", "lotto-four", "lotto-five"), groupA.map { it.identity.drawId }.toSet())
        assertEquals(setOf("lotto-four", "lotto-five"), groupB.map { it.identity.drawId }.toSet())
        assertEquals(setOf("lotto-five"), groupC.map { it.identity.drawId }.toSet())
    }

    @Test fun abcRejectsThreeDigitPools() {
        val result = ReadCanonicalPoolHistoryUseCase(FakeHistoryReader(emptyList())).execute(
            CanonicalPoolHistoryQuery(
                poolId = LotteryDataPool.THREED_SHARED_POOL.poolId,
                referenceMainNumbers = reference,
                abcGroup = AbcOverlapGroup.A
            )
        )
        assertTrue(result is CanonicalPoolHistoryQueryResult.Rejected)
    }

    @Test fun abcRejectsWrongCountDuplicatesAndOutOfRangeReferenceNumbers() {
        val useCase = ReadCanonicalPoolHistoryUseCase(FakeHistoryReader(emptyList()))
        val wrongCount = useCase.execute(CanonicalPoolHistoryQuery(
            LotteryDataPool.POWER_POOL.poolId,
            referenceMainNumbers = reference.dropLast(1),
            abcGroup = AbcOverlapGroup.A
        ))
        val duplicates = useCase.execute(CanonicalPoolHistoryQuery(
            LotteryDataPool.POWER_POOL.poolId,
            referenceMainNumbers = listOf("1", "2", "3", "4", "5", "5"),
            abcGroup = AbcOverlapGroup.A
        ))
        val outOfRange = useCase.execute(CanonicalPoolHistoryQuery(
            LotteryDataPool.POWER_POOL.poolId,
            referenceMainNumbers = listOf("1", "2", "3", "4", "5", "56"),
            abcGroup = AbcOverlapGroup.A
        ))
        assertTrue(wrongCount is CanonicalPoolHistoryQueryResult.Rejected)
        assertTrue(duplicates is CanonicalPoolHistoryQueryResult.Rejected)
        assertTrue(outOfRange is CanonicalPoolHistoryQueryResult.Rejected)
    }

    @Test fun abcRejectsUnsupportedSharedPoolPlaceholderProductSchema() {
        val reader = FakeHistoryReader(emptyList())
        val result = ReadCanonicalPoolHistoryUseCase(reader).execute(
            CanonicalPoolHistoryQuery(
                poolId = LotteryDataPool.THREED_SHARED_POOL.poolId,
                referenceMainNumbers = reference,
                abcGroup = AbcOverlapGroup.A
            )
        )
        assertTrue(result is CanonicalPoolHistoryQueryResult.Rejected)
    }

    @Test fun readerCannotInjectRowFromAnotherProductOrPool() {
        val invalid = powerRow("mismatch", reference).copy(
            poolId = LotteryDataPool.MEGA_POOL.poolId
        )
        val result = ReadCanonicalPoolHistoryUseCase(
            FakeHistoryReader(listOf(invalid), filterPool = false)
        ).execute(
            CanonicalPoolHistoryQuery(LotteryDataPool.POWER_POOL.poolId)
        )
        assertTrue(result is CanonicalPoolHistoryQueryResult.Rejected)
    }

    @Test fun invalidRangeAndIncompleteAbcArgumentsAreRejected() {
        val useCase = ReadCanonicalPoolHistoryUseCase(FakeHistoryReader(emptyList()))
        assertTrue(useCase.execute(CanonicalPoolHistoryQuery(
            poolId = LotteryDataPool.POWER_POOL.poolId,
            fromEpochMs = 20,
            toEpochMs = 10
        )) is CanonicalPoolHistoryQueryResult.Rejected)
        assertTrue(useCase.execute(CanonicalPoolHistoryQuery(
            poolId = LotteryDataPool.POWER_POOL.poolId,
            referenceMainNumbers = reference
        )) is CanonicalPoolHistoryQueryResult.Rejected)
    }
}
