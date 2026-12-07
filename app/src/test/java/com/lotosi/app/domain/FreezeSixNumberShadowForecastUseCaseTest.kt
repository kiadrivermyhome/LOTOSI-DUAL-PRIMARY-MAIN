package com.lotosi.app.domain

import com.lotosi.app.data.FileForecastReceiptRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class FreezeSixNumberShadowForecastUseCaseTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val cutoff = Instant.parse("2026-12-07T10:00:00Z")
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")

    private fun sha(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun snapshot(product: LotteryProduct): DatasetSnapshot {
        val slot = product.drawSlots.single()
        val max = requireNotNull(product.mainNumberMax)
        val dateRows = generateSequence(LocalDate.of(2026, 10, 1)) { it.plusDays(1) }
            .takeWhile { !it.isAfter(cutoff.atZone(zone).toLocalDate()) }
            .filter { product.isScheduled(it.dayOfWeek, slot.slotId) }
            .map { date -> date.atTime(slot.windowStart).atZone(zone).toInstant() }
            .filter { !it.isAfter(cutoff) }
            .toList()
            .takeLast(25)

        val draws = dateRows.mapIndexed { index, drawAt ->
            val id = "g2-freeze-${product.productId}-$index"
            val start = (index % (max - 7)) + 1
            val mainNumbers = (start..start + 5).map(Int::toString)
            DatasetSnapshotDraw(
                identity = DrawIdentity(product.productId, id, drawAt, slot.slotId),
                payload = LotteryResultPayload.NumberDraw(
                    product.productId,
                    mainNumbers,
                    if (product == LotteryProduct.POWER_6_55) "55" else null
                ),
                evidenceRecordIdsBySource = mapOf(
                    "XSKT_COM_VN" to sha("xskt:$id"),
                    "MINH_CHINH" to sha("minhchinh:$id")
                )
            )
        }
        return DatasetSnapshotCodec.create(
            productId = product.productId,
            poolId = requireNotNull(LotteryDataPool.forProduct(product.productId)).poolId,
            drawSlot = slot.slotId,
            cutoffAt = cutoff,
            draws = draws
        )
    }

    private class MemorySnapshotStore(
        private val source: DatasetSnapshot
    ) : DatasetSnapshotStore {
        override fun save(snapshot: DatasetSnapshot) = DatasetSnapshotWriteResult.ALREADY_IDENTICAL
        override fun read(snapshotId: String) = source.takeIf { it.snapshotId == snapshotId }
    }

    private fun completed(product: LotteryProduct): SixNumberShadowDiagnosticResult.COMPLETED {
        val source = snapshot(product)
        val scored = SixNumberOnlineLogisticShadowEngine.evaluate(source)
            as SixNumberOnlineLogisticShadowResult.READY
        val selected = SixNumberHotColdWeightedTicketSelector.select(
            source,
            scored.output,
            SixNumberWeightedTicketRequest(5, 20261207L)
        ) as SixNumberWeightedTicketResult.READY
        return SixNumberShadowDiagnosticResult.COMPLETED(
            snapshotId = source.snapshotId,
            historyFingerprint = source.historyFingerprint,
            output = scored.output,
            ticketSelection = selected.selection
        )
    }

    private fun useCase(
        source: DatasetSnapshot,
        name: String
    ): Pair<FreezeSixNumberShadowForecastUseCase, FileForecastReceiptRepository> {
        val store = FileForecastReceiptRepository(temporaryFolder.newFolder(name))
        return FreezeSixNumberShadowForecastUseCase(
            FreezeForecastReceiptUseCase(MemorySnapshotStore(source), store)
        ) to store
    }

    @Test
    fun freezesFiveMegaTicketsAgainstNextScheduledDrawAndIsIdempotent() {
        val diagnostic = completed(LotteryProduct.MEGA_6_45)
        val source = snapshot(LotteryProduct.MEGA_6_45)
        val (useCase, store) = useCase(source, "mega-forecast-receipts")

        val first = useCase.execute(diagnostic, cutoff)

        assertTrue(first is SixNumberShadowForecastFreezeResult.FROZEN)
        val receipt = (first as SixNumberShadowForecastFreezeResult.FROZEN).receipt
        assertEquals("MEGA_6_45", receipt.productId)
        assertEquals(LocalDate.of(2026, 12, 9), receipt.targetDrawDate)
        assertEquals(5, receipt.ticketBudget)
        assertEquals(5, receipt.candidates.size)
        assertTrue(receipt.candidates.all {
            (it.payload as LotteryResultPayload.NumberDraw).mainNumbers.size == 6
        })
        assertEquals(receipt.receiptSha256, store.read(receipt.forecastRunId)?.receiptSha256)

        assertTrue(useCase.execute(diagnostic, cutoff) is SixNumberShadowForecastFreezeResult.ALREADY_FROZEN)
        assertEquals(1, store.readAll().size)
    }

    @Test
    fun freezesPowerMainNumbersWithoutInventingJackpotTwo() {
        val diagnostic = completed(LotteryProduct.POWER_6_55)
        val source = snapshot(LotteryProduct.POWER_6_55)
        val (useCase, store) = useCase(source, "power-forecast-receipts")

        val result = useCase.execute(diagnostic, cutoff)

        assertTrue(result is SixNumberShadowForecastFreezeResult.FROZEN)
        val receipt = (result as SixNumberShadowForecastFreezeResult.FROZEN).receipt
        assertEquals(LocalDate.of(2026, 12, 8), receipt.targetDrawDate)
        assertEquals(5, receipt.ticketBudget)
        receipt.candidates.forEach { candidate ->
            val predicted = candidate.payload as LotteryResultPayload.NumberDraw
            assertEquals(6, predicted.mainNumbers.size)
            assertEquals(null, predicted.specialNumber)
            assertEquals(
                PayloadValidation.Valid,
                ForecastCandidatePayloadValidator.validate(predicted)
            )
            assertTrue(LotteryResultPayloadValidator.validate(predicted) is PayloadValidation.Invalid)
        }
        assertEquals(receipt.receiptSha256, store.read(receipt.forecastRunId)?.receiptSha256)
    }

    @Test
    fun rejectsMismatchedSelectionLineageWithoutWriting() {
        val original = completed(LotteryProduct.MEGA_6_45)
        val source = snapshot(LotteryProduct.MEGA_6_45)
        val (useCase, store) = useCase(source, "rejected-forecast-receipts")
        val mismatched = original.copy(
            ticketSelection = original.ticketSelection.copy(
                historyFingerprint = sha("different-history")
            )
        )

        assertTrue(useCase.execute(mismatched, cutoff) is SixNumberShadowForecastFreezeResult.REJECTED)
        assertTrue(store.readAll().isEmpty())
    }

    @Test
    fun advancesToNextScheduledDrawWhenCurrentTargetWindowHasPassed() {
        val diagnostic = completed(LotteryProduct.MEGA_6_45)
        val source = snapshot(LotteryProduct.MEGA_6_45)
        val (useCase, _) = useCase(source, "late-target-forecast-receipts")

        val afterMegaDraw = Instant.parse("2026-12-09T12:00:00Z")
        val result = useCase.execute(diagnostic, afterMegaDraw)

        assertTrue(result is SixNumberShadowForecastFreezeResult.FROZEN)
        assertEquals(
            LocalDate.of(2026, 12, 11),
            (result as SixNumberShadowForecastFreezeResult.FROZEN).receipt.targetDrawDate
        )
    }
}
