package com.lotosi.app.domain

import com.lotosi.app.data.FileImmutableEvidenceRepository
import com.lotosi.app.data.FileNeuralCheckpointRepository
import com.lotosi.app.data.FileTrainingReceiptRepository
import com.lotosi.app.data.PrimarySource
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest
import java.time.Instant

class AdmittedNeuralTrainingPipelineTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private val identity = DrawIdentity(
        "MEGA_6_45", "mega-2026-12-02",
        Instant.parse("2026-12-02T11:00:00Z"), "EVENING"
    )
    private val raw = "training source bytes".toByteArray()
    private val digest = MessageDigest.getInstance("SHA-256").digest(raw)
        .joinToString("") { "%02x".format(it) }
    private val payload = LotteryResultPayload.NumberDraw(
        "MEGA_6_45", listOf("1", "2", "3", "4", "5", "6")
    )

    private fun observation(source: PrimarySource) = SourceObservation(
        source, identity, "1,2,3,4,5,6",
        Instant.parse("2026-12-02T11:30:00Z"), "fixture-v1", digest
    )

    private class RecordingExecutor : NeuralTrainingExecutor {
        var calls = 0
        override fun execute(command: NeuralTrainingCommand): NeuralTrainingExecutionResult {
            calls++
            return NeuralTrainingExecutionResult(
                command.runId, true, "accepted by test executor",
                NeuralCheckpointCandidate(
                    payload = "opaque-test-model-state".toByteArray(),
                    epoch = 3L,
                    trainingStep = 120L,
                    createdAt = Instant.now()
                )
            )
        }
    }

    private fun snapshot(): DatasetSnapshot = DatasetSnapshotCodec.create(
        productId = "MEGA_6_45",
        poolId = "MEGA_POOL",
        drawSlot = "EVENING",
        cutoffAt = Instant.parse("2026-12-03T00:00:00Z"),
        draws = listOf(
            DatasetSnapshotDraw(
                identity,
                payload,
                mapOf(
                    PrimarySource.XSKT_COM_VN.name to digest,
                    PrimarySource.MINH_CHINH.name to digest
                )
            )
        )
    )

    private fun configured(
        store: FileImmutableEvidenceRepository
    ): StoredTrainingAdmissionRequest {
        val observations = listOf(
            observation(PrimarySource.XSKT_COM_VN),
            observation(PrimarySource.MINH_CHINH)
        )
        val ids = observations.associate { observation ->
            val url = if (observation.source == PrimarySource.XSKT_COM_VN)
                "https://xskt.com.vn/result" else "https://minhchinh.com/result"
            observation.source to store.append(StoredSourceEvidence(observation, url, raw))
        }
        return StoredTrainingAdmissionRequest(
            identity, "1,2,3,4,5,6", payload,
            VerificationDecision(
                VerificationStatus.TRUE, false,
                setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH),
                emptySet(), emptySet(), "quorum"
            ),
            observations, ids, Instant.parse("2026-12-02T12:00:00Z")
        )
    }

    private fun command(
        productId: String = "MEGA_6_45",
        snapshotId: String = snapshot().snapshotId,
        runId: String = "run-001"
    ) = NeuralTrainingCommand(runId, productId, snapshotId, "model-v1")

    private fun pipeline(
        evidence: FileImmutableEvidenceRepository,
        snapshot: DatasetSnapshot,
        executor: NeuralTrainingExecutor,
        receipts: FileTrainingReceiptRepository,
        checkpoints: FileNeuralCheckpointRepository = FileNeuralCheckpointRepository(temporaryFolder.newFolder())
    ) = AdmittedNeuralTrainingPipeline(
        EvaluateStoredTrainingAdmissionUseCase(evidence),
        object : DatasetSnapshotStore {
            override fun save(value: DatasetSnapshot) = DatasetSnapshotWriteResult.ALREADY_IDENTICAL
            override fun read(snapshotId: String) = snapshot.takeIf { it.snapshotId == snapshotId }
        },
        checkpoints,
        receipts,
        executor
    )

    @Test fun eligibleAdmissionWritesReceiptLinkedToExactSnapshot() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val snap = snapshot()
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val checkpoints = FileNeuralCheckpointRepository(temporaryFolder.newFolder())

        val result = pipeline(evidence, snap, executor, receipts, checkpoints).run(command(), request)

        assertTrue("Pipeline did not execute: ${(result as? NeuralTrainingPipelineResult.Blocked)?.admission?.reason ?: result}", result is NeuralTrainingPipelineResult.Executed)
        val receipt = (result as NeuralTrainingPipelineResult.Executed).receipt
        assertEquals(snap.snapshotId, receipt.datasetSnapshotId)
        assertEquals(snap.historyFingerprint, receipt.historyFingerprint)
        assertNotNull(receipt.checkpointId)
        val checkpoint = checkpoints.read(requireNotNull(receipt.checkpointId))
        assertNotNull(checkpoint)
        assertEquals(receipt.runId, checkpoint?.runId)
        assertEquals(receipt.datasetSnapshotId, checkpoint?.datasetSnapshotId)
        assertEquals(receipt.historyFingerprint, checkpoint?.historyFingerprint)
        assertEquals(1, executor.calls)
        assertEquals(receipt, receipts.read("run-001"))
    }

    @Test fun missingStoredEvidenceBlocksBeforeTrainerInvocation() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence).copy(evidenceRecordIds = emptyMap())
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())

        val result = pipeline(evidence, snapshot(), executor, receipts).run(command(), request)

        assertTrue(result is NeuralTrainingPipelineResult.Blocked)
        assertEquals(0, executor.calls)
        assertNull(receipts.read("run-001"))
    }

    @Test fun commandProductMismatchBlocksBeforeTrainerInvocation() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())

        val result = pipeline(evidence, snapshot(), executor, receipts)
            .run(command("POWER_6_55"), request)

        assertTrue(result is NeuralTrainingPipelineResult.Blocked)
        assertEquals(0, executor.calls)
    }

    @Test fun missingOrMismatchedSnapshotBlocksBeforeTrainerInvocation() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val missing = pipeline(evidence, snapshot(), executor, receipts)
            .run(command(snapshotId = "0".repeat(64)), request)

        assertTrue(missing is NeuralTrainingPipelineResult.Blocked)
        assertEquals(0, executor.calls)
    }

    @Test fun duplicateRunIdCannotInvokeTrainerTwice() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val snap = snapshot()
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val pipeline = pipeline(evidence, snap, executor, receipts)

        val first = pipeline.run(command(), request)
        assertTrue("First run did not execute: ${(first as? NeuralTrainingPipelineResult.Blocked)?.admission?.reason ?: first}", first is NeuralTrainingPipelineResult.Executed)
        val replay = pipeline.run(command(), request)

        assertTrue(replay is NeuralTrainingPipelineResult.Blocked)
        assertEquals(1, executor.calls)
    }


    @Test fun snapshotMustContainTheExactAdmittedDrawIdentity() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val evidenceReferences = request.evidenceRecordIds.mapKeys { it.key.name }
        val staleIdentity = identity.copy(
            drawId = "mega-2026-12-01",
            drawAt = Instant.parse("2026-12-01T11:00:00Z")
        )
        val staleSnapshot = DatasetSnapshotCodec.create(
            productId = "MEGA_6_45",
            poolId = "MEGA_POOL",
            drawSlot = "EVENING",
            cutoffAt = Instant.parse("2026-12-03T00:00:00Z"),
            draws = listOf(DatasetSnapshotDraw(staleIdentity, payload, evidenceReferences))
        )
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())

        val result = pipeline(evidence, staleSnapshot, executor, receipts)
            .run(command(snapshotId = staleSnapshot.snapshotId), request)

        assertTrue(result is NeuralTrainingPipelineResult.Blocked)
        assertTrue((result as NeuralTrainingPipelineResult.Blocked).admission.reason.contains("exact admitted draw identity"))
        assertEquals(0, executor.calls)
        assertNull(receipts.read("run-001"))
    }

    @Test fun snapshotMustPreserveTheExactAdmittedPayloadAndEvidencePair() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val wrongEvidenceSnapshot = DatasetSnapshotCodec.create(
            productId = "MEGA_6_45",
            poolId = "MEGA_POOL",
            drawSlot = "EVENING",
            cutoffAt = Instant.parse("2026-12-03T00:00:00Z"),
            draws = listOf(
                DatasetSnapshotDraw(
                    identity,
                    payload,
                    mapOf(
                        PrimarySource.XSKT_COM_VN.name to digest,
                        PrimarySource.MINH_NGOC_NET_VN.name to digest
                    )
                )
            )
        )
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())

        val result = pipeline(evidence, wrongEvidenceSnapshot, executor, receipts)
            .run(command(snapshotId = wrongEvidenceSnapshot.snapshotId), request)

        assertTrue(result is NeuralTrainingPipelineResult.Blocked)
        assertTrue((result as NeuralTrainingPipelineResult.Blocked).admission.reason.contains("immutable evidence references"))
        assertEquals(0, executor.calls)
        assertNull(receipts.read("run-001"))
    }

    @Test fun snapshotPayloadMustMatchTheAdmittedPayloadExactly() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val wrongPayload = LotteryResultPayload.NumberDraw(
            "MEGA_6_45", listOf("7", "8", "9", "10", "11", "12")
        )
        val wrongSnapshot = DatasetSnapshotCodec.create(
            productId = "MEGA_6_45",
            poolId = "MEGA_POOL",
            drawSlot = "EVENING",
            cutoffAt = Instant.parse("2026-12-03T00:00:00Z"),
            draws = listOf(
                DatasetSnapshotDraw(
                    identity,
                    wrongPayload,
                    request.evidenceRecordIds.mapKeys { it.key.name }
                )
            )
        )
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())

        val result = pipeline(evidence, wrongSnapshot, executor, receipts)
            .run(command(snapshotId = wrongSnapshot.snapshotId), request)

        assertTrue(result is NeuralTrainingPipelineResult.Blocked)
        assertTrue((result as NeuralTrainingPipelineResult.Blocked).admission.reason.contains("snapshot payload"))
        assertEquals(0, executor.calls)
        assertNull(receipts.read("run-001"))
    }

    @Test fun successfulExecutionWithoutCheckpointCannotWriteSuccessReceipt() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val executor = object : NeuralTrainingExecutor {
            override fun execute(command: NeuralTrainingCommand) =
                NeuralTrainingExecutionResult(command.runId, true, "claimed success without state")
        }
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val checkpoints = FileNeuralCheckpointRepository(temporaryFolder.newFolder())

        val result = pipeline(evidence, snapshot(), executor, receipts, checkpoints).run(command(), request)

        assertTrue(result is NeuralTrainingPipelineResult.ReceiptRejected)
        assertNull(receipts.read("run-001"))
        assertTrue(checkpoints.readAll().isEmpty())
    }

    @Test fun executorRunIdMustMatchCommand() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val snap = snapshot()
        val wrongIdExecutor = object : NeuralTrainingExecutor {
            override fun execute(command: NeuralTrainingCommand) =
                NeuralTrainingExecutionResult("wrong-run", true, "unexpected")
        }
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())

        try {
            pipeline(evidence, snap, wrongIdExecutor, receipts).run(command(), request)
            fail("Expected mismatched run ID to be rejected.")
        } catch (_: IllegalArgumentException) {
            // Expected fail-closed behavior.
        }
        assertNull(receipts.read("run-001"))
    }
}
