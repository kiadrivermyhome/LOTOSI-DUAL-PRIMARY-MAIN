package com.lotosi.app.domain

import com.lotosi.app.data.FileNeuralCheckpointRepository
import com.lotosi.app.data.FileTrainingReceiptRepository
import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant

class BuildP9NeuralTrainingAuditReportUseCaseTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private val started = Instant.parse("2026-12-04T08:00:00Z")
    private val completed = Instant.parse("2026-12-04T08:02:00Z")
    private val checkpointAt = Instant.parse("2026-12-04T08:01:00.123456789Z")
    private val payload = LotteryResultPayload.NumberDraw(
        "MEGA_6_45", listOf("1", "2", "3", "4", "5", "6")
    )
    private val identity = DrawIdentity(
        "MEGA_6_45", "mega-audit-2026-12-02",
        Instant.parse("2026-12-02T11:00:00Z"), "EVENING"
    )
    private val fingerprint = "b".repeat(64)

    private fun snapshot() = DatasetSnapshotCodec.create(
        productId = "MEGA_6_45",
        poolId = "MEGA_POOL",
        drawSlot = "EVENING",
        cutoffAt = Instant.parse("2026-12-03T00:00:00Z"),
        draws = listOf(
            DatasetSnapshotDraw(
                identity,
                payload,
                mapOf(
                    PrimarySource.XSKT_COM_VN.name to "c".repeat(64),
                    PrimarySource.MINH_CHINH.name to "d".repeat(64)
                )
            )
        )
    )

    private fun snapshotStore(value: DatasetSnapshot): DatasetSnapshotStore =
        object : DatasetSnapshotStore {
            override fun save(snapshot: DatasetSnapshot) = DatasetSnapshotWriteResult.ALREADY_IDENTICAL
            override fun read(snapshotId: String) = value.takeIf { it.snapshotId == snapshotId }
        }

    private fun checkpoint(
        runId: String = "run-p9",
        snapshotId: String = snapshot().snapshotId,
        historyFingerprint: String = fingerprint
    ) = NeuralCheckpoint.create(
        runId = runId,
        productId = "MEGA_6_45",
        datasetSnapshotId = snapshotId,
        historyFingerprint = historyFingerprint,
        modelVersion = "model-v1",
        candidate = NeuralCheckpointCandidate(
            payload = "checkpoint-payload".toByteArray(),
            epoch = 4,
            trainingStep = 250,
            createdAt = checkpointAt
        )
    )

    private fun receipt(
        value: DatasetSnapshot,
        checkpointId: String?,
        status: TrainingReceiptStatus = TrainingReceiptStatus.SUCCEEDED,
        runId: String = "run-p9"
    ) = TrainingReceipt(
        runId = runId,
        productId = value.productId,
        datasetSnapshotId = value.snapshotId,
        historyFingerprint = value.historyFingerprint,
        modelVersion = "model-v1",
        status = status,
        startedAt = started,
        completedAt = completed,
        detail = "test receipt",
        checkpointId = checkpointId
    )

    private fun useCase(
        receipts: FileTrainingReceiptRepository,
        checkpoints: FileNeuralCheckpointRepository,
        value: DatasetSnapshot
    ) = BuildP9NeuralTrainingAuditReportUseCase(
        receipts, checkpoints, snapshotStore(value)
    )

    @Test fun verifiesExactReceiptCheckpointAndSnapshotLineage() {
        val value = snapshot()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val checkpoints = FileNeuralCheckpointRepository(temporaryFolder.newFolder())
        val storedCheckpoint = checkpoint()
        assertEquals(NeuralCheckpointWriteResult.INSERTED, checkpoints.append(storedCheckpoint))
        assertEquals(
            TrainingReceiptWriteResult.INSERTED,
            receipts.append(receipt(value, storedCheckpoint.checkpointId))
        )

        val report = useCase(receipts, checkpoints, value)
            .execute(Instant.parse("2026-12-04T08:03:00Z"))

        assertEquals(1, report.verifiedCheckpointCount)
        assertEquals(0, report.problemCount)
        assertFalse(report.hasIntegrityProblems)
        assertEquals(P9NeuralAuditStatus.VERIFIED_SUCCESS, report.entries.single().status)
        assertEquals("run-p9", report.entries.single().runId)
        assertEquals(storedCheckpoint.checkpointId, report.entries.single().checkpointId)
    }

    @Test fun successfulReceiptWithoutCheckpointIsNotReportedAsVerified() {
        val value = snapshot()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val checkpoints = FileNeuralCheckpointRepository(temporaryFolder.newFolder())
        assertEquals(TrainingReceiptWriteResult.INSERTED, receipts.append(receipt(value, null)))

        val report = useCase(receipts, checkpoints, value).execute()

        assertEquals(P9NeuralAuditStatus.SUCCESS_WITHOUT_CHECKPOINT, report.entries.single().status)
        assertTrue(report.hasIntegrityProblems)
    }

    @Test fun checkpointWithDifferentRunIdentityIsRejectedAsLineageMismatch() {
        val value = snapshot()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val checkpoints = FileNeuralCheckpointRepository(temporaryFolder.newFolder())
        val wrongRunCheckpoint = checkpoint(runId = "different-run")
        assertEquals(NeuralCheckpointWriteResult.INSERTED, checkpoints.append(wrongRunCheckpoint))
        assertEquals(
            TrainingReceiptWriteResult.INSERTED,
            receipts.append(receipt(value, wrongRunCheckpoint.checkpointId))
        )

        val report = useCase(receipts, checkpoints, value).execute()

        assertEquals(P9NeuralAuditStatus.CHECKPOINT_LINEAGE_MISMATCH, report.entries.single().status)
        assertEquals(1, report.problemCount)
    }

    @Test fun checkpointWithoutReceiptIsReportedAsOrphan() {
        val value = snapshot()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val checkpoints = FileNeuralCheckpointRepository(temporaryFolder.newFolder())
        val orphan = checkpoint()
        assertEquals(NeuralCheckpointWriteResult.INSERTED, checkpoints.append(orphan))

        val report = useCase(receipts, checkpoints, value).execute()

        assertEquals(P9NeuralAuditStatus.ORPHAN_CHECKPOINT, report.entries.single().status)
        assertTrue(report.hasIntegrityProblems)
    }

    @Test fun failedRunMayRetainVerifiedResumableCheckpoint() {
        val value = snapshot()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val checkpoints = FileNeuralCheckpointRepository(temporaryFolder.newFolder())
        val storedCheckpoint = checkpoint()
        assertEquals(NeuralCheckpointWriteResult.INSERTED, checkpoints.append(storedCheckpoint))
        assertEquals(
            TrainingReceiptWriteResult.INSERTED,
            receipts.append(
                receipt(value, storedCheckpoint.checkpointId, TrainingReceiptStatus.FAILED)
            )
        )

        val report = useCase(receipts, checkpoints, value).execute()

        assertEquals(P9NeuralAuditStatus.VERIFIED_RESUMABLE_CHECKPOINT, report.entries.single().status)
        assertEquals(1, report.verifiedCheckpointCount)
        assertFalse(report.hasIntegrityProblems)
    }
}
