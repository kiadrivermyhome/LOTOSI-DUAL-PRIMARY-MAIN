package com.lotosi.app.domain

import com.lotosi.app.data.FileForecastReceiptRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.time.LocalDate

class FreezeForecastReceiptUseCaseTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val cutoff = Instant.parse("2026-12-05T11:30:00Z")

    private fun sha(value: String) = java.security.MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun draw(
        id: String = "mega-freeze-source-001",
        at: Instant = Instant.parse("2026-12-03T11:00:00Z")
    ) = DatasetSnapshotDraw(
        identity = DrawIdentity("MEGA_6_45", id, at, "EVENING"),
        payload = LotteryResultPayload.NumberDraw(
            "MEGA_6_45",
            listOf("1", "7", "13", "19", "25", "31")
        ),
        evidenceRecordIdsBySource = mapOf(
            "XSKT_COM_VN" to sha("XSKT:" + id),
            "MINH_CHINH" to sha("MINH_CHINH:" + id)
        )
    )

    private fun snapshot(
        cutoffAt: Instant = cutoff,
        draws: List<DatasetSnapshotDraw> = listOf(draw())
    ) = DatasetSnapshotCodec.create(
        productId = "MEGA_6_45",
        poolId = LotteryDataPool.MEGA_POOL.poolId,
        drawSlot = "EVENING",
        cutoffAt = cutoffAt,
        draws = draws
    )

    private fun request(source: DatasetSnapshot) = ForecastReceiptRequest(
        forecastRunId = "freeze-mega-20261205-001",
        forecastCreatedAt = Instant.parse("2026-12-05T12:00:00Z"),
        productId = source.productId,
        drawSlot = source.drawSlot,
        targetDrawDate = LocalDate.of(2026, 12, 6),
        targetDrawId = null,
        targetDrawAt = Instant.parse("2026-12-06T11:00:00Z"),
        inputCutoffAt = source.cutoffAt,
        inputSnapshotId = source.snapshotId,
        historyFingerprint = source.historyFingerprint,
        featureArtifactId = null,
        featureSchemaId = null,
        predictorId = "source-backed-predictor",
        predictorVersion = "1.0.0",
        modelVersion = "model-v1",
        scorePolicyVersion = "score-v1",
        ticketBudget = 2,
        candidates = listOf(
            ForecastCandidate(
                1,
                0.8,
                LotteryResultPayload.NumberDraw(
                    "MEGA_6_45",
                    listOf("2", "8", "14", "20", "26", "32")
                )
            ),
            ForecastCandidate(
                2,
                0.6,
                LotteryResultPayload.NumberDraw(
                    "MEGA_6_45",
                    listOf("3", "9", "15", "21", "27", "33")
                )
            )
        )
    )

    private class MemorySnapshotStore(
        private val value: DatasetSnapshot?
    ) : DatasetSnapshotStore {
        override fun save(snapshot: DatasetSnapshot) = DatasetSnapshotWriteResult.INSERTED
        override fun read(snapshotId: String) = value?.takeIf { it.snapshotId == snapshotId }
    }

    private fun receiptStore(name: String) =
        FileForecastReceiptRepository(temporaryFolder.newFolder(name))

    @Test
    fun freezesOnlyAfterPersistedSnapshotVerificationAndIsIdempotent() {
        val source = snapshot()
        val store = receiptStore("frozen-receipts")
        val useCase = FreezeForecastReceiptUseCase(MemorySnapshotStore(source), store)

        val result = useCase.execute(request(source))
        assertTrue(result is FreezeForecastReceiptResult.FROZEN)
        val receipt = (result as FreezeForecastReceiptResult.FROZEN).receipt
        assertEquals(source.snapshotId, receipt.inputSnapshotId)
        assertEquals(source.historyFingerprint, receipt.historyFingerprint)
        assertEquals(receipt.receiptSha256, store.read(receipt.forecastRunId)?.receiptSha256)

        assertEquals(
            FreezeForecastReceiptResult.ALREADY_FROZEN,
            useCase.execute(request(source))
        )
        assertEquals(1, store.readAll().size)
    }

    @Test
    fun missingSnapshotCannotCreateForecastReceipt() {
        val source = snapshot()
        val store = receiptStore("missing-snapshot")
        val useCase = FreezeForecastReceiptUseCase(MemorySnapshotStore(null), store)

        assertTrue(useCase.execute(request(source)) is FreezeForecastReceiptResult.REJECTED)
        assertTrue(store.readAll().isEmpty())
    }

    @Test
    fun mismatchedSnapshotFingerprintOrCutoffIsRejectedBeforeWrite() {
        val source = snapshot()
        val store = receiptStore("mismatched-lineage")
        val useCase = FreezeForecastReceiptUseCase(MemorySnapshotStore(source), store)

        val wrongFingerprint = request(source).copy(historyFingerprint = sha("different-history"))
        assertTrue(useCase.execute(wrongFingerprint) is FreezeForecastReceiptResult.REJECTED)

        val wrongCutoff = request(source).copy(inputCutoffAt = source.cutoffAt.minusSeconds(1))
        assertTrue(useCase.execute(wrongCutoff) is FreezeForecastReceiptResult.REJECTED)
        assertTrue(store.readAll().isEmpty())
    }

    @Test
    fun tamperedSnapshotAndTargetOrFutureDrawAreRejected() {
        val source = snapshot()
        val store = receiptStore("tampered-snapshot")
        val changedDraw = source.draws.single().copy(
            identity = source.draws.single().identity.copy(
                drawAt = Instant.parse("2026-12-06T11:00:00Z")
            )
        )
        val tampered = source.copy(draws = listOf(changedDraw))
        val tamperedUseCase = FreezeForecastReceiptUseCase(
            MemorySnapshotStore(tampered),
            store
        )

        assertTrue(
            tamperedUseCase.execute(request(source)) is FreezeForecastReceiptResult.REJECTED
        )
        assertTrue(store.readAll().isEmpty())
    }

    @Test
    fun featureArtifactCannotBeFrozenWithoutValidatedReader() {
        val source = snapshot()
        val store = receiptStore("feature-lineage")
        val request = request(source).copy(
            featureArtifactId = sha("feature-artifact"),
            featureSchemaId = sha("feature-schema")
        )
        val useCase = FreezeForecastReceiptUseCase(
            MemorySnapshotStore(source),
            store,
            featureDatasetReader = null
        )

        assertTrue(useCase.execute(request) is FreezeForecastReceiptResult.REJECTED)
        assertTrue(store.readAll().isEmpty())
    }

    @Test
    fun snapshotCutoffAfterForecastCreationCannotBeFrozen() {
        val source = snapshot(cutoffAt = Instant.parse("2026-12-05T12:01:00Z"))
        val store = receiptStore("cutoff-after-created")
        val useCase = FreezeForecastReceiptUseCase(MemorySnapshotStore(source), store)

        assertTrue(useCase.execute(request(source)) is FreezeForecastReceiptResult.REJECTED)
        assertTrue(store.readAll().isEmpty())
    }
}
