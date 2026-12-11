package com.lotosi.app.domain

import com.lotosi.app.data.FileForecastReceiptRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class LottoFiveThirtyFiveShadowWorkflowUseCasesTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")

    private fun snapshot(cutoff: Instant): DatasetSnapshot {
        val product = LotteryProduct.LOTTO_5_35
        val firstDate = cutoff.atZone(zone).toLocalDate().minusDays(6)
        val draws = buildList {
            var index = 0
            for (dayOffset in 0..6) {
                val date = firstDate.plusDays(dayOffset.toLong())
                for (slot in product.drawSlots) {
                    val drawAt = date.atTime(slot.windowStart).atZone(zone).toInstant()
                    if (!drawAt.isBefore(cutoff)) continue
                    val start = (index % 35) + 1
                    val main = listOf(0, 5, 12, 20, 29).map { ((start + it - 1) % 35) + 1 }
                    val id = (1041 + index).toString().padStart(5, '0')
                    add(
                        DatasetSnapshotDraw(
                            DrawIdentity(product.productId, id, drawAt, slot.slotId),
                            LotteryResultPayload.NumberDraw(
                                product.productId,
                                main.map(Int::toString),
                                ((index % 12) + 1).toString()
                            ),
                            mapOf("XSKT_COM_VN" to "a".repeat(64), "MINH_CHINH" to "b".repeat(64))
                        )
                    )
                    index++
                }
            }
        }
        return DatasetSnapshotCodec.create(
            product.productId,
            LotteryDataPool.LOTTO_POOL.poolId,
            DatasetSnapshotScope.ALL_SESSIONS,
            cutoff,
            draws
        )
    }

    private class FakeSnapshotCreator(
        private val source: DatasetSnapshot
    ) : DatasetSnapshotCreator {
        var calls = 0
        var lastRequest: CreateDatasetSnapshotRequest? = null

        override fun execute(request: CreateDatasetSnapshotRequest): DatasetSnapshotCreateResult {
            calls++
            lastRequest = request
            return DatasetSnapshotCreateResult.CREATED(source, DatasetSnapshotWriteResult.INSERTED)
        }
    }

    private class MemorySnapshotStore(
        private val source: DatasetSnapshot
    ) : DatasetSnapshotStore {
        override fun save(snapshot: DatasetSnapshot) = DatasetSnapshotWriteResult.ALREADY_IDENTICAL
        override fun read(snapshotId: String) = source.takeIf { it.snapshotId == snapshotId }
    }

    @Test
    fun diagnosticCreatesOneAllSessionsSnapshotAndPreservesTheRequestedTargetSlot() {
        val cutoff = Instant.parse("2026-12-09T09:00:00Z")
        val source = snapshot(cutoff)
        val creator = FakeSnapshotCreator(source)
        val useCase = RunLottoFiveThirtyFiveShadowDiagnosticUseCase(creator)

        val result = useCase.execute(
            LottoFiveThirtyFiveShadowDiagnosticRequest(
                cutoffAt = cutoff,
                targetDrawSlot = "NIGHT_21",
                ticketCount = 5,
                randomSeed = 12345L
            )
        )

        assertTrue("Expected COMPLETED, received $result", result is LottoFiveThirtyFiveShadowDiagnosticResult.COMPLETED)
        val completed = result as LottoFiveThirtyFiveShadowDiagnosticResult.COMPLETED
        assertEquals(1, creator.calls)
        assertEquals("LOTTO_5_35", creator.lastRequest?.productId)
        assertEquals(null, creator.lastRequest?.drawSlot)
        assertEquals(DatasetSnapshotScope.ALL_SESSIONS, completed.output.trainingInputScope)
        assertEquals("NIGHT_21", completed.ticketSelection.targetDrawSlot)
        assertEquals(source.snapshotId, completed.snapshotId)
        assertEquals(5, completed.ticketSelection.tickets.size)
    }

    @Test
    fun rejectsUnknownTargetSlotBeforeReadingHistory() {
        val cutoff = Instant.parse("2026-12-09T09:00:00Z")
        val creator = FakeSnapshotCreator(snapshot(cutoff))
        val result = RunLottoFiveThirtyFiveShadowDiagnosticUseCase(creator).execute(
            LottoFiveThirtyFiveShadowDiagnosticRequest(cutoff, "EVENING")
        )

        assertTrue(result is LottoFiveThirtyFiveShadowDiagnosticResult.REJECTED)
        assertEquals(0, creator.calls)
    }

    @Test
    fun freezesFiveMainPlusBonusIntoTheSharedImmutableReceiptJournal() {
        val cutoff = Instant.parse("2026-12-09T09:00:00Z")
        val source = snapshot(cutoff)
        val diagnostic = RunLottoFiveThirtyFiveShadowDiagnosticUseCase(FakeSnapshotCreator(source))
            .execute(
                LottoFiveThirtyFiveShadowDiagnosticRequest(
                    cutoffAt = cutoff, targetDrawSlot = "NIGHT_21", ticketCount = 5, randomSeed = 77123L
                )
            ) as LottoFiveThirtyFiveShadowDiagnosticResult.COMPLETED

        val target = LottoFiveThirtyFiveShadowForecastTargetResolver.resolve("NIGHT_21", cutoff)
            ?: error("Expected next NIGHT_21 target")
        assertEquals(LocalDate.of(2026, 12, 9), target.targetDrawDate)
        assertEquals(Instant.parse("2026-12-09T14:00:00Z"), target.targetDrawAt)

        val store = FileForecastReceiptRepository(temporaryFolder.newFolder("lotto-forecast-receipts"))
        val useCase = FreezeLottoFiveThirtyFiveShadowForecastUseCase(
            FreezeForecastReceiptUseCase(MemorySnapshotStore(source), store)
        )
        val createdAt = cutoff.plusSeconds(1)
        val first = useCase.execute(diagnostic, createdAt, target)

        assertTrue("Expected FROZEN, received $first", first is LottoFiveThirtyFiveShadowForecastFreezeResult.FROZEN)
        val receipt = (first as LottoFiveThirtyFiveShadowForecastFreezeResult.FROZEN).receipt
        assertEquals("LOTTO_5_35", receipt.productId)
        assertEquals("NIGHT_21", receipt.drawSlot)
        assertEquals(DatasetSnapshotScope.ALL_SESSIONS, source.drawSlot)
        assertEquals(5, receipt.ticketBudget)
        assertTrue(ForecastReceiptCodec.validate(receipt) == null)
        receipt.candidates.forEach { candidate ->
            val payload = candidate.payload as LotteryResultPayload.NumberDraw
            assertEquals(5, payload.mainNumbers.size)
            assertEquals(5, payload.mainNumbers.distinct().size)
            assertTrue(payload.mainNumbers.all { it.toInt() in 1..35 })
            assertTrue(payload.specialNumber?.toIntOrNull()?.let { it in 1..12 } == true)
        }
        assertTrue(
            useCase.execute(diagnostic, createdAt, target) is
                LottoFiveThirtyFiveShadowForecastFreezeResult.ALREADY_FROZEN
        )
        assertEquals(1, store.readAll().size)
    }
}
