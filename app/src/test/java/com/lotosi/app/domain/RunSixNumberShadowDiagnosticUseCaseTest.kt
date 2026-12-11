package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class RunSixNumberShadowDiagnosticUseCaseTest {
    private class FakeSnapshotCreator(
        private val snapshot: DatasetSnapshot
    ) : DatasetSnapshotCreator {
        var calls = 0
        var request: CreateDatasetSnapshotRequest? = null

        override fun execute(request: CreateDatasetSnapshotRequest): DatasetSnapshotCreateResult {
            calls++
            this.request = request
            return DatasetSnapshotCreateResult.CREATED(snapshot, DatasetSnapshotWriteResult.INSERTED)
        }
    }

    private fun snapshot(product: LotteryProduct): DatasetSnapshot {
        val slot = product.drawSlots.single()
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val dates = generateSequence(LocalDate.of(2026, 11, 1)) { it.plusDays(1) }
            .filter { product.isScheduled(it.dayOfWeek, slot.slotId) }
            .take(5)
            .toList()
        val rows = listOf(
            listOf("1", "2", "3", "4", "5", "6"),
            listOf("1", "2", "7", "8", "9", "10"),
            listOf("1", "11", "12", "13", "14", "15"),
            listOf("2", "3", "4", "16", "17", "18"),
            listOf("1", "2", "3", "4", "19", "20")
        )
        val draws = rows.mapIndexed { index, numbers ->
            DatasetSnapshotDraw(
                identity = DrawIdentity(
                    product.productId,
                    (1594 + index).toString().padStart(5, '0'),
                    dates[index].atTime(slot.windowStart).atZone(zone).toInstant(),
                    slot.slotId
                ),
                payload = LotteryResultPayload.NumberDraw(
                    product.productId,
                    numbers,
                    if (product == LotteryProduct.POWER_6_55) "50" else null
                ),
                evidenceRecordIdsBySource = mapOf(
                    "XSKT_COM_VN" to "a".repeat(64),
                    "MINH_CHINH" to "b".repeat(64)
                )
            )
        }
        return DatasetSnapshotCodec.create(
            productId = product.productId,
            poolId = requireNotNull(LotteryDataPool.forProduct(product.productId)).poolId,
            drawSlot = slot.slotId,
            cutoffAt = dates.last().atTime(slot.windowStart).atZone(zone).toInstant().plusSeconds(60),
            draws = draws
        )
    }

    @Test
    fun createsVerifiedSnapshotAndRunsTheUnchangedScorerForBothProducts() {
        listOf(LotteryProduct.MEGA_6_45, LotteryProduct.POWER_6_55).forEach { product ->
            val snapshot = snapshot(product)
            val creator = FakeSnapshotCreator(snapshot)
            val useCase = RunSixNumberShadowDiagnosticUseCase(creator)

            val result = useCase.execute(
                SixNumberShadowDiagnosticRequest(product.productId, snapshot.cutoffAt)
            )

            assertTrue("Expected COMPLETED, received $result", result is SixNumberShadowDiagnosticResult.COMPLETED)
            val completed = result as SixNumberShadowDiagnosticResult.COMPLETED
            val expected = SixNumberOnlineLogisticShadowEngine.evaluate(snapshot)
                as SixNumberOnlineLogisticShadowResult.READY
            assertEquals(1, creator.calls)
            assertEquals(product.productId, creator.request?.productId)
            assertEquals(product.drawSlots.single().slotId, creator.request?.drawSlot)
            assertEquals(snapshot.snapshotId, completed.snapshotId)
            assertEquals(snapshot.historyFingerprint, completed.historyFingerprint)
            assertEquals(expected.output.scoresByNumber, completed.output.scoresByNumber)
            assertEquals(expected.output.learnedWeights, completed.output.learnedWeights)
            assertEquals(product.mainNumberMax, completed.output.scoresByNumber.size)
            assertEquals(5, completed.ticketSelection.tickets.size)
            assertEquals(product.productId, completed.ticketSelection.productId)
            assertEquals(snapshot.snapshotId, completed.ticketSelection.inputSnapshotId)
            completed.ticketSelection.tickets.forEach { ticket ->
                assertEquals(6, ticket.numbers.size)
                assertEquals(6, ticket.numbers.distinct().size)
                assertTrue(ticket.numbers.all { it in 1..product.mainNumberMax!! })
            }
        }
    }

    @Test
    fun explicitSeedReproducesTicketOutputForTheSameFrozenSnapshot() {
        val frozen = snapshot(LotteryProduct.MEGA_6_45)
        val useCase = RunSixNumberShadowDiagnosticUseCase(FakeSnapshotCreator(frozen))
        val request = SixNumberShadowDiagnosticRequest(
            productId = LotteryProduct.MEGA_6_45.productId,
            cutoffAt = frozen.cutoffAt,
            ticketCount = 7,
            randomSeed = 99173L
        )

        val first = useCase.execute(request) as SixNumberShadowDiagnosticResult.COMPLETED
        val second = useCase.execute(request) as SixNumberShadowDiagnosticResult.COMPLETED

        assertEquals(first.ticketSelection.tickets, second.ticketSelection.tickets)
        assertEquals(99173L, first.ticketSelection.randomSeed)
        assertEquals(7, first.ticketSelection.tickets.size)
    }

    @Test
    fun rejectsInvalidTicketCountBeforeReadingSnapshot() {
        val creator = FakeSnapshotCreator(snapshot(LotteryProduct.MEGA_6_45))
        val result = RunSixNumberShadowDiagnosticUseCase(creator).execute(
            SixNumberShadowDiagnosticRequest(
                productId = LotteryProduct.MEGA_6_45.productId,
                cutoffAt = Instant.parse("2026-12-01T00:00:00Z"),
                ticketCount = 101
            )
        )

        assertTrue(result is SixNumberShadowDiagnosticResult.REJECTED)
        assertEquals(0, creator.calls)
    }

    @Test
    fun rejectsThreeDigitProductWithoutCallingSnapshotCreator() {
        val creator = FakeSnapshotCreator(snapshot(LotteryProduct.MEGA_6_45))
        val result = RunSixNumberShadowDiagnosticUseCase(creator).execute(
            SixNumberShadowDiagnosticRequest(
                LotteryProduct.MAX_3D.productId,
                Instant.parse("2026-12-01T00:00:00Z")
            )
        )

        assertTrue(result is SixNumberShadowDiagnosticResult.REJECTED)
        assertEquals(0, creator.calls)
    }

    @Test
    fun rejectsExplicitDrawSlotMismatchBeforeReadingSnapshot() {
        val creator = FakeSnapshotCreator(snapshot(LotteryProduct.MEGA_6_45))
        val result = RunSixNumberShadowDiagnosticUseCase(creator).execute(
            SixNumberShadowDiagnosticRequest(
                productId = LotteryProduct.MEGA_6_45.productId,
                cutoffAt = Instant.parse("2026-12-01T00:00:00Z"),
                drawSlot = "DAY_13"
            )
        )

        assertTrue(result is SixNumberShadowDiagnosticResult.REJECTED)
        assertEquals(0, creator.calls)
    }

    @Test
    fun rejectsSnapshotProductSlotOrCutoffMismatch() {
        val mega = snapshot(LotteryProduct.MEGA_6_45)
        val creator = FakeSnapshotCreator(snapshot(LotteryProduct.POWER_6_55))
        val result = RunSixNumberShadowDiagnosticUseCase(creator).execute(
            SixNumberShadowDiagnosticRequest(LotteryProduct.MEGA_6_45.productId, mega.cutoffAt)
        )

        assertTrue(result is SixNumberShadowDiagnosticResult.REJECTED)
        assertTrue((result as SixNumberShadowDiagnosticResult.REJECTED).reason.contains("snapshot"))
    }

    @Test
    fun rejectsCutoffThatIsNotMillisecondAligned() {
        val creator = FakeSnapshotCreator(snapshot(LotteryProduct.MEGA_6_45))
        val result = RunSixNumberShadowDiagnosticUseCase(creator).execute(
            SixNumberShadowDiagnosticRequest(
                LotteryProduct.MEGA_6_45.productId,
                Instant.parse("2026-12-01T00:00:00.000000001Z")
            )
        )

        assertTrue(result is SixNumberShadowDiagnosticResult.REJECTED)
        assertEquals(0, creator.calls)
    }
}
