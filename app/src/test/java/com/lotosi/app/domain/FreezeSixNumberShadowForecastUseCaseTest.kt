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

    private fun snapshot(
        product: LotteryProduct,
        snapshotCutoffAt: Instant = cutoff
    ): DatasetSnapshot {
        val slot = product.drawSlots.single()
        val max = requireNotNull(product.mainNumberMax)
        val dateRows = generateSequence(LocalDate.of(2026, 10, 1)) { it.plusDays(1) }
            .takeWhile { !it.isAfter(snapshotCutoffAt.atZone(zone).toLocalDate()) }
            .filter { product.isScheduled(it.dayOfWeek, slot.slotId) }
            .map { date -> date.atTime(slot.windowStart).atZone(zone).toInstant() }
            .filter { !it.isAfter(snapshotCutoffAt) }
            .toList()
            .takeLast(25)

        val draws = dateRows.mapIndexed { index, drawAt ->
            val id = (1594 + index).toString().padStart(5, '0')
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
            cutoffAt = snapshotCutoffAt,
            draws = draws
        )
    }

    private class MemorySnapshotStore(
        private val source: DatasetSnapshot
    ) : DatasetSnapshotStore {
        override fun save(snapshot: DatasetSnapshot) = DatasetSnapshotWriteResult.ALREADY_IDENTICAL
        override fun read(snapshotId: String) = source.takeIf { it.snapshotId == snapshotId }
    }

    private fun completed(
        product: LotteryProduct,
        snapshotCutoffAt: Instant = cutoff
    ): SixNumberShadowDiagnosticResult.COMPLETED {
        val source = snapshot(product, snapshotCutoffAt)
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

        val target = target(LotteryProduct.MEGA_6_45, cutoff)
        val createdAt = cutoff.plusSeconds(1)
        val first = useCase.execute(diagnostic, createdAt, target)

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

        assertTrue(
            useCase.execute(diagnostic, createdAt, target) is
                SixNumberShadowForecastFreezeResult.ALREADY_FROZEN
        )
        assertEquals(1, store.readAll().size)
    }

    @Test
    fun freezesPowerMainNumbersWithoutInventingJackpotTwo() {
        val diagnostic = completed(LotteryProduct.POWER_6_55)
        val source = snapshot(LotteryProduct.POWER_6_55)
        val (useCase, store) = useCase(source, "power-forecast-receipts")

        val target = target(LotteryProduct.POWER_6_55, cutoff)
        val createdAt = cutoff.plusSeconds(1)
        val result = useCase.execute(diagnostic, createdAt, target)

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

        val target = target(LotteryProduct.MEGA_6_45, cutoff)
        assertTrue(
            useCase.execute(mismatched, cutoff.plusSeconds(1), target) is
                SixNumberShadowForecastFreezeResult.REJECTED
        )
        assertTrue(store.readAll().isEmpty())
    }

    @Test
    fun rejectsWhenScoringFinishesAfterTheLockedTargetWithoutSubstitutingNextDraw() {
        val requestedAt = Instant.parse("2026-12-09T10:59:00Z") // 17:59 Asia/Ho_Chi_Minh
        val diagnostic = completed(LotteryProduct.MEGA_6_45, requestedAt)
        val source = snapshot(LotteryProduct.MEGA_6_45, requestedAt)
        val (useCase, store) = useCase(source, "late-locked-target-forecast-receipts")
        val lockedTarget = target(LotteryProduct.MEGA_6_45, requestedAt)

        assertEquals(LocalDate.of(2026, 12, 9), lockedTarget.targetDrawDate)
        assertEquals(Instant.parse("2026-12-09T11:00:00Z"), lockedTarget.targetDrawAt)

        val result = useCase.execute(
            diagnostic,
            Instant.parse("2026-12-09T11:01:00Z"), // 18:01: target already passed
            lockedTarget
        )

        assertTrue(result is SixNumberShadowForecastFreezeResult.REJECTED)
        assertTrue((result as SixNumberShadowForecastFreezeResult.REJECTED).reason.contains("No later draw was substituted"))
        assertTrue(store.readAll().isEmpty())
    }

    @Test
    fun resolvesTheNextTargetAtRequestTimeRatherThanAtTheEndOfScoring() {
        val requestedAt = Instant.parse("2026-12-09T11:00:00Z") // 18:00 Asia/Ho_Chi_Minh
        val diagnostic = completed(LotteryProduct.MEGA_6_45, requestedAt)
        val source = snapshot(LotteryProduct.MEGA_6_45, requestedAt)
        val (useCase, store) = useCase(source, "next-requested-target-forecast-receipts")
        val lockedTarget = target(LotteryProduct.MEGA_6_45, requestedAt)

        assertEquals(LocalDate.of(2026, 12, 11), lockedTarget.targetDrawDate)
        val result = useCase.execute(diagnostic, requestedAt.plusSeconds(1), lockedTarget)

        assertTrue(result is SixNumberShadowForecastFreezeResult.FROZEN)
        val receipt = (result as SixNumberShadowForecastFreezeResult.FROZEN).receipt
        assertEquals(LocalDate.of(2026, 12, 11), receipt.targetDrawDate)
        assertEquals(1, store.readAll().size)
    }

    @Test
    fun rejectsTargetThatWasChangedAfterTheUserRequest() {
        val diagnostic = completed(LotteryProduct.MEGA_6_45)
        val source = snapshot(LotteryProduct.MEGA_6_45)
        val (useCase, store) = useCase(source, "tampered-target-forecast-receipts")
        val validTarget = target(LotteryProduct.MEGA_6_45, cutoff)
        val changedTarget = validTarget.copy(
            targetDrawDate = LocalDate.of(2026, 12, 11),
            targetDrawAt = Instant.parse("2026-12-11T11:00:00Z")
        )

        val result = useCase.execute(diagnostic, cutoff.plusSeconds(1), changedTarget)

        assertTrue(result is SixNumberShadowForecastFreezeResult.REJECTED)
        assertTrue(store.readAll().isEmpty())
    }

    private fun target(
        product: LotteryProduct,
        requestedAt: Instant
    ): SixNumberShadowForecastTarget = requireNotNull(
        SixNumberShadowForecastTargetResolver.resolve(
            productId = product.productId,
            drawSlot = product.drawSlots.single().slotId,
            requestedAt = requestedAt
        )
    )
}
