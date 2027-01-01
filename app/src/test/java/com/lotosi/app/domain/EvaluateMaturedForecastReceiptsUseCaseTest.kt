package com.lotosi.app.domain

import com.lotosi.app.data.FileForecastEvaluationRepository
import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate

class EvaluateMaturedForecastReceiptsUseCaseTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val targetAt = Instant.parse("2026-12-06T11:00:00Z")
    private val targetId = "01597"

    private fun sha(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun forecast() = ForecastReceiptCodec.create(
        ForecastReceiptRequest(
            forecastRunId = "mega-matured-20261205-001",
            forecastCreatedAt = Instant.parse("2026-12-05T12:00:00Z"),
            productId = "MEGA_6_45",
            drawSlot = "EVENING",
            targetDrawDate = LocalDate.of(2026, 12, 6),
            targetDrawId = targetId,
            targetDrawAt = targetAt,
            inputCutoffAt = Instant.parse("2026-12-05T11:30:00Z"),
            inputSnapshotId = sha("matured-snapshot"),
            historyFingerprint = sha("matured-history"),
            featureArtifactId = null,
            featureSchemaId = null,
            predictorId = "six.shadow.online_logistic",
            predictorVersion = "online-logistic-v1",
            modelVersion = "g2-online-logistic-v1",
            scorePolicyVersion = "hot-cold-weighted-no-replacement-v1",
            ticketBudget = 1,
            candidates = listOf(
                ForecastCandidate(
                    1,
                    0.8,
                    LotteryResultPayload.NumberDraw(
                        "MEGA_6_45",
                        listOf("1", "7", "13", "19", "25", "31")
                    )
                )
            )
        )
    )

    private fun actual(
        status: String = VerificationStatus.TRUE.name,
        drawId: String = targetId
    ) = CanonicalDrawHistoryRecord(
            identity = DrawIdentity("MEGA_6_45", drawId, targetAt, "EVENING"),
            poolId = LotteryDataPool.MEGA_POOL.poolId,
            payload = LotteryResultPayload.NumberDraw(
                "MEGA_6_45",
                listOf("1", "7", "13", "19", "25", "31")
            ),
            verificationStatus = status,
            evidenceSha256BySource = mapOf(
                PrimarySource.XSKT_COM_VN.name to sha("xskt-actual"),
                PrimarySource.MINH_CHINH.name to sha("minhchinh-actual")
            )
        )

    private class MemoryForecastStore(
        private val receipt: ForecastReceipt
    ) : ForecastReceiptStore {
        override fun append(receipt: ForecastReceipt) = ForecastReceiptWriteResult.INSERTED
        override fun read(forecastRunId: String) = receipt.takeIf { it.forecastRunId == forecastRunId }
        override fun readAll() = listOf(ForecastReceiptReadResult.Valid(receipt))
    }

    private class MemoryHistory(
        private val rows: List<CanonicalDrawHistoryRecord>
    ) : CanonicalDrawHistoryReader {
        var readCount = 0
            private set

        override fun readPoolHistory(
            poolId: String,
            fromEpochMs: Long?,
            toEpochMs: Long?,
            drawSlot: String?
        ): List<CanonicalDrawHistoryRecord> {
            readCount++
            return rows.filter { row ->
                row.poolId == poolId &&
                    (fromEpochMs == null || row.identity.drawAt.toEpochMilli() >= fromEpochMs) &&
                    (toEpochMs == null || row.identity.drawAt.toEpochMilli() <= toEpochMs) &&
                    (drawSlot == null || row.identity.drawSlot == drawSlot)
            }
        }
    }

    private data class Harness(
        val useCase: EvaluateMaturedForecastReceiptsUseCase,
        val store: FileForecastEvaluationRepository,
        val history: MemoryHistory
    )

    private fun harness(rows: List<CanonicalDrawHistoryRecord>, name: String): Harness {
        val store = FileForecastEvaluationRepository(temporaryFolder.newFolder(name))
        val history = MemoryHistory(rows)
        val useCase = EvaluateMaturedForecastReceiptsUseCase(
            forecastStore = MemoryForecastStore(forecast()),
            evaluationStore = store,
            canonicalHistory = ReadCanonicalPoolHistoryUseCase(history)
        )
        return Harness(useCase, store, history)
    }

    @Test
    fun maturedForecastIsEvaluatedAgainstExactCanonicalTrueActualAndPersisted() {
        val h = harness(listOf(actual()), "matured-evaluation")
        val summary = h.useCase.execute(Instant.parse("2026-12-06T13:00:00Z"))

        assertEquals(1, summary.evaluatedCount)
        assertEquals(0, summary.missingCanonicalActualCount)
        assertEquals(0, summary.canonicalHistoryRejectedCount)
        val stored = h.store.readAll().filterIsInstance<ForecastEvaluationReadResult.Valid>()
        assertEquals(1, stored.size)
        assertEquals(6, stored.single().receipt.tickets.single().mainHitCount)
        assertEquals("p6-canonical-true-v1", stored.single().receipt.evaluationVersion)
    }

    @Test
    fun maturedForecastFindsCanonicalActualWithUnpaddedRepresentationOfTheSameMãKỳ() {
        val h = harness(listOf(actual(drawId = "1597")), "unpadded-matured-actual")

        val summary = h.useCase.execute(Instant.parse("2026-12-06T13:00:00Z"))

        assertEquals(1, summary.evaluatedCount)
        assertEquals(0, summary.missingCanonicalActualCount)
        val stored = h.store.readAll().filterIsInstance<ForecastEvaluationReadResult.Valid>()
        assertEquals(1, stored.size)
        assertEquals("01597", stored.single().receipt.actualIdentity.drawId)
    }

    @Test
    fun replayDoesNotAppendASecondEvaluationForSameForecastTargetAndVersion() {
        val h = harness(listOf(actual()), "idempotent-evaluation")
        val first = h.useCase.execute(Instant.parse("2026-12-06T13:00:00Z"))
        val second = h.useCase.execute(Instant.parse("2026-12-06T14:00:00Z"))

        assertEquals(1, first.evaluatedCount)
        assertEquals(1, second.alreadyEvaluatedCount)
        assertEquals(1, h.store.readAll().filterIsInstance<ForecastEvaluationReadResult.Valid>().size)
    }

    @Test
    fun missingCanonicalActualRemainsPendingAndCreatesNoEvaluation() {
        val h = harness(emptyList(), "missing-actual")
        val summary = h.useCase.execute(Instant.parse("2026-12-06T13:00:00Z"))

        assertEquals(1, summary.missingCanonicalActualCount)
        assertEquals(0, summary.evaluatedCount)
        assertTrue(h.store.readAll().isEmpty())
    }

    @Test
    fun futureForecastIsNotReadOrEvaluated() {
        val h = harness(listOf(actual()), "future-target")
        val summary = h.useCase.execute(Instant.parse("2026-12-05T12:00:00Z"))

        assertEquals(1, summary.futureForecastCount)
        assertEquals(0, h.history.readCount)
        assertTrue(h.store.readAll().isEmpty())
    }

    @Test
    fun nonTrueCanonicalActualIsRejectedAndNeverScored() {
        val h = harness(listOf(actual("PENDING")), "unverified-actual")
        val summary = h.useCase.execute(Instant.parse("2026-12-06T13:00:00Z"))

        assertEquals(1, summary.canonicalHistoryRejectedCount)
        assertEquals(0, summary.evaluatedCount)
        assertTrue(h.store.readAll().isEmpty())
    }
}
