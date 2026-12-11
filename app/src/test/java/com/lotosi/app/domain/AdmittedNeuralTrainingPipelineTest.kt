package com.lotosi.app.domain

import com.lotosi.app.data.FileImmutableEvidenceRepository
import com.lotosi.app.data.FileFeatureArtifactRepository
import com.lotosi.app.data.FileNeuralCheckpointRepository
import com.lotosi.app.data.FileTrainingReceiptRepository
import com.lotosi.app.data.PrimarySource
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class AdmittedNeuralTrainingPipelineTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private val identity = DrawIdentity(
        "MEGA_6_45", "01596",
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
        var receivedFeatureDataset: FeatureDataset? = null
        override fun execute(
            command: NeuralTrainingCommand,
            featureDataset: FeatureDataset
        ): NeuralTrainingExecutionResult {
            calls++
            receivedFeatureDataset = featureDataset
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

    private fun snapshot(
        evidenceRecordIds: Map<PrimarySource, String>,
        drawIdentity: DrawIdentity = identity,
        drawPayload: LotteryResultPayload = payload,
        omitImmediatePriorId: Boolean = false
    ): DatasetSnapshot {
        val evidenceReferences = evidenceRecordIds.mapKeys { it.key.name }
        val priorEvidenceReferences = evidenceRecordIds.map { (source, id) ->
            source.name to MessageDigest.getInstance("SHA-256")
                .digest(("prior:" + id).toByteArray())
                .joinToString("") { "%02x".format(it) }
        }.toMap()
        require(DrawIdSequenceAuditor.isNaturalDrawId(drawIdentity.drawId))
        val targetNumber = drawIdentity.drawId.toBigInteger()
        val priorIds = (160 downTo 1)
            .map { targetNumber.subtract(java.math.BigInteger.valueOf(it.toLong())) }
            .map { it.toString().padStart(5, '0') }
            .filterNot {
                omitImmediatePriorId &&
                    it == targetNumber.subtract(java.math.BigInteger.ONE).toString().padStart(5, '0')
            }
        val priorPayload = LotteryResultPayload.NumberDraw(
            "MEGA_6_45", listOf("7", "8", "9", "10", "11", "12")
        )
        val priorDraws = priorIds.mapIndexed { index, id ->
            // Source timestamps are deliberately irregular metadata; ID is the
            // only ordering and history-depth axis in this fixture.
            val sourceAt = drawIdentity.drawAt.minusSeconds((index.toLong() * 7_919L) + 1L)
            DatasetSnapshotDraw(
                DrawIdentity(
                    drawIdentity.productId,
                    id,
                    sourceAt,
                    drawIdentity.drawSlot
                ),
                priorPayload,
                priorEvidenceReferences
            )
        }
        val draws = (priorDraws + DatasetSnapshotDraw(
            drawIdentity,
            drawPayload,
            evidenceReferences
        )).sortedWith { first, second ->
            DrawIdSequenceAuditor.compareNaturalDrawIds(
                first.identity.drawId,
                second.identity.drawId
            )
        }
        return DatasetSnapshotCodec.create(
            productId = drawIdentity.productId,
            poolId = "MEGA_POOL",
            drawSlot = drawIdentity.drawSlot,
            cutoffAt = Instant.parse("2026-12-03T00:00:00Z"),
            draws = draws
        )
    }

    private fun featureSchema() = FeatureSchemaCodec.create(
        productId = "MEGA_6_45",
        poolId = "MEGA_POOL",
        drawSlot = "EVENING",
        schemaVersion = "neural-input-v1",
        fields = listOf(FeatureFieldDefinition("feature.test"))
    )

    private fun featureArtifact(
        snapshot: DatasetSnapshot,
        targetIdentity: DrawIdentity = snapshot.draws.last().identity
    ): Pair<FeatureArtifact, FeatureSchemaDefinition> {
        val schema = featureSchema()
        val targetIndex = snapshot.draws.indexOfFirst { it.identity == targetIdentity }
        require(targetIndex > 0) { "Feature fixture target must have prior rows in the snapshot." }
        val sourceDraws = snapshot.draws.take(targetIndex).map { it.identity }
        val featureCutoffAt = sourceDraws.first().drawAt
        val catalogId = "e".repeat(64)
        val dataset = FeatureDatasetCodec.create(
            snapshot,
            schema,
            listOf(
                FeatureSample(
                    targetIdentity = targetIdentity,
                    featureCutoffAt = featureCutoffAt,
                    sourceDraws = sourceDraws,
                    values = listOf(1.0),
                    fieldLineage = listOf(
                        FeatureFieldSourceLineage(listOf("feature.test"), sourceDraws)
                    )
                )
            ),
            semanticCatalogId = catalogId
        )
        return FeatureArtifactCodec.create(
            snapshot,
            schema.schemaVersion,
            FeatureDatasetCodec.encode(dataset),
            semanticCatalogId = catalogId
        ) to schema
    }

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
        snapshot: DatasetSnapshot,
        productId: String = "MEGA_6_45",
        runId: String = "run-001",
        snapshotId: String = snapshot.snapshotId,
        featureSchemaId: String = featureArtifact(snapshot).second.schemaId,
        featureTargetIdentity: DrawIdentity = snapshot.draws.last().identity
    ): NeuralTrainingCommand {
        val artifact = featureArtifact(snapshot, featureTargetIdentity).first
        return NeuralTrainingCommand(
            runId,
            productId,
            snapshotId,
            "model-v1",
            artifact.artifactId,
            featureSchemaId,
            requireNotNull(artifact.semanticCatalogId)
        )
    }

    private fun pipeline(
        evidence: FileImmutableEvidenceRepository,
        snapshot: DatasetSnapshot,
        executor: NeuralTrainingExecutor,
        receipts: TrainingReceiptStore,
        checkpoints: NeuralCheckpointStore = FileNeuralCheckpointRepository(temporaryFolder.newFolder()),
        persistFeatureArtifact: Boolean = true,
        featureTargetIdentity: DrawIdentity = snapshot.draws.last().identity,
        buildFeatureArtifact: Boolean = true
    ): AdmittedNeuralTrainingPipeline {
        val snapshotStore = object : DatasetSnapshotStore {
            override fun save(value: DatasetSnapshot) = DatasetSnapshotWriteResult.ALREADY_IDENTICAL
            override fun read(snapshotId: String) = snapshot.takeIf { it.snapshotId == snapshotId }
        }
        val featureStore = FileFeatureArtifactRepository(temporaryFolder.newFolder())
        if (buildFeatureArtifact) {
            val artifact = featureArtifact(snapshot, featureTargetIdentity).first
            if (persistFeatureArtifact) {
                assertEquals(FeatureArtifactWriteResult.INSERTED, featureStore.append(artifact))
            }
        }
        return AdmittedNeuralTrainingPipeline(
            EvaluateStoredTrainingAdmissionUseCase(evidence),
            snapshotStore,
            checkpoints,
            receipts,
            executor,
            ReadValidatedFeatureDatasetUseCase(snapshotStore, featureStore)
        )
    }

    @Test fun eligibleAdmissionWritesReceiptLinkedToExactSnapshot() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val snap = snapshot(request.evidenceRecordIds)
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val checkpoints = FileNeuralCheckpointRepository(temporaryFolder.newFolder())

        val result = pipeline(evidence, snap, executor, receipts, checkpoints).run(command(snap), request)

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
        assertEquals(receipt.featureArtifactId, checkpoint?.featureArtifactId)
        assertEquals(receipt.featureSchemaId, checkpoint?.featureSchemaId)
        assertNotNull(executor.receivedFeatureDataset)
        assertEquals(receipt.featureSchemaId, executor.receivedFeatureDataset?.schema?.schemaId)
        assertEquals(receipt.featureCatalogId, executor.receivedFeatureDataset?.semanticCatalogId)
        assertEquals("e".repeat(64), receipt.featureCatalogId)
        assertEquals(1, executor.calls)
        assertEquals(receipt, receipts.read("run-001"))
    }

    @Test fun missingFeatureArtifactBlocksBeforeTrainerInvocation() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val snap = snapshot(request.evidenceRecordIds)
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())

        val result = pipeline(
            evidence, snap, executor, receipts, persistFeatureArtifact = false
        ).run(command(snap), request)

        assertTrue(result is NeuralTrainingPipelineResult.Blocked)
        assertTrue((result as NeuralTrainingPipelineResult.Blocked).admission.reason.contains("Feature artifact"))
        assertEquals(0, executor.calls)
        assertNull(receipts.read("run-001"))
    }

    @Test fun wrongFeatureSchemaBlocksBeforeTrainerInvocation() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val snap = snapshot(request.evidenceRecordIds)
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())

        val result = pipeline(evidence, snap, executor, receipts)
            .run(command(snap, featureSchemaId = "f".repeat(64)), request)

        assertTrue(result is NeuralTrainingPipelineResult.Blocked)
        assertEquals(0, executor.calls)
        assertNull(receipts.read("run-001"))
    }

    @Test fun missingStoredEvidenceBlocksBeforeTrainerInvocation() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val snap = snapshot(request.evidenceRecordIds)
        val missingEvidenceStore = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())

        val result = pipeline(missingEvidenceStore, snap, executor, receipts)
            .run(command(snap), request)

        assertTrue(result is NeuralTrainingPipelineResult.Blocked)
        assertEquals(0, executor.calls)
        assertNull(receipts.read("run-001"))
    }

    @Test fun commandProductMismatchBlocksBeforeTrainerInvocation() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val snap = snapshot(request.evidenceRecordIds)
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())

        val result = pipeline(evidence, snap, executor, receipts)
            .run(command(snap, productId = "POWER_6_55"), request)

        assertTrue(result is NeuralTrainingPipelineResult.Blocked)
        assertEquals(0, executor.calls)
    }

    @Test fun missingOrMismatchedSnapshotBlocksBeforeTrainerInvocation() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val snap = snapshot(request.evidenceRecordIds)
        val missing = pipeline(evidence, snap, executor, receipts)
            .run(command(snap, snapshotId = "0".repeat(64)), request)

        assertTrue(missing is NeuralTrainingPipelineResult.Blocked)
        assertEquals(0, executor.calls)
    }

    @Test fun duplicateRunIdCannotInvokeTrainerTwice() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val snap = snapshot(request.evidenceRecordIds)
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val pipeline = pipeline(evidence, snap, executor, receipts)

        val first = pipeline.run(command(snap), request)
        assertTrue("First run did not execute: ${(first as? NeuralTrainingPipelineResult.Blocked)?.admission?.reason ?: first}", first is NeuralTrainingPipelineResult.Executed)
        val replay = pipeline.run(command(snap), request)

        assertTrue(replay is NeuralTrainingPipelineResult.Blocked)
        assertEquals(1, executor.calls)
    }


    @Test fun trainingIsBlockedBeforeExecutorWhenNaturalDrawIDSequenceHasAGap() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val snap = snapshot(request.evidenceRecordIds, omitImmediatePriorId = true)
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())

        // The gap snapshot must reach the pipeline admission gate. Building a
        // feature sample from this deliberately broken ID sequence would itself
        // be invalid, so provide well-formed opaque references and no artifact.
        val trainingCommand = NeuralTrainingCommand(
            runId = "run-gap-test",
            productId = "MEGA_6_45",
            datasetSnapshotId = snap.snapshotId,
            modelVersion = "model-v1",
            featureArtifactId = "a".repeat(64),
            featureSchemaId = "b".repeat(64),
            featureCatalogId = "c".repeat(64)
        )
        val result = pipeline(
            evidence, snap, executor, receipts,
            persistFeatureArtifact = false,
            buildFeatureArtifact = false
        ).run(trainingCommand, request)

        assertTrue(result is NeuralTrainingPipelineResult.Blocked)
        assertTrue(
            (result as NeuralTrainingPipelineResult.Blocked).admission.reason
                .contains("missing", ignoreCase = true)
        )
        assertEquals(0, executor.calls)
        assertNull(receipts.read("run-001"))
    }

    @Test fun snapshotMustContainTheExactAdmittedDrawIdentity() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val evidenceReferences = request.evidenceRecordIds.mapKeys { it.key.name }
        val staleIdentity = identity.copy(
            drawId = "01597",
            drawAt = Instant.parse("2026-12-02T11:00:00Z")
        )
        val staleSnapshot = snapshot(request.evidenceRecordIds, drawIdentity = staleIdentity)
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())

        val result = pipeline(evidence, staleSnapshot, executor, receipts)
            .run(command(staleSnapshot), request)

        assertTrue(result is NeuralTrainingPipelineResult.Blocked)
        assertTrue((result as NeuralTrainingPipelineResult.Blocked).admission.reason.contains("exact admitted draw identity"))
        assertEquals(0, executor.calls)
        assertNull(receipts.read("run-001"))
    }

    @Test fun snapshotMustPreserveTheExactAdmittedPayloadAndEvidencePair() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val thirdSourceEvidenceId = evidence.append(
            StoredSourceEvidence(
                observation(PrimarySource.MINH_NGOC_NET_VN),
                "https://xosominhngoc.net.vn/result",
                raw
            )
        )
        val wrongEvidenceSnapshot = snapshot(
            evidenceRecordIds = mapOf(
                PrimarySource.XSKT_COM_VN to request.evidenceRecordIds.getValue(PrimarySource.XSKT_COM_VN),
                PrimarySource.MINH_NGOC_NET_VN to thirdSourceEvidenceId
            )
        )
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())

        val result = pipeline(evidence, wrongEvidenceSnapshot, executor, receipts)
            .run(command(wrongEvidenceSnapshot), request)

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
        val wrongSnapshot = snapshot(
            request.evidenceRecordIds,
            drawPayload = wrongPayload
        )
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())

        val result = pipeline(evidence, wrongSnapshot, executor, receipts)
            .run(command(wrongSnapshot), request)

        assertTrue(result is NeuralTrainingPipelineResult.Blocked)
        assertTrue((result as NeuralTrainingPipelineResult.Blocked).admission.reason.contains("snapshot payload"))
        assertEquals(0, executor.calls)
        assertNull(receipts.read("run-001"))
    }

    @Test fun successfulExecutionWithoutCheckpointCannotWriteSuccessReceipt() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val executor = object : NeuralTrainingExecutor {
            override fun execute(
                command: NeuralTrainingCommand,
                featureDataset: FeatureDataset
            ) = NeuralTrainingExecutionResult(command.runId, true, "claimed success without state")
        }
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val checkpoints = FileNeuralCheckpointRepository(temporaryFolder.newFolder())

        val snap = snapshot(request.evidenceRecordIds)
        val result = pipeline(evidence, snap, executor, receipts, checkpoints)
            .run(command(snap), request)

        assertTrue(result is NeuralTrainingPipelineResult.ReceiptRejected)
        assertNull(receipts.read("run-001"))
        assertTrue(checkpoints.readAll().isEmpty())
    }

    @Test fun executorRunIdMustMatchCommandAndRejectWithoutThrowing() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val snap = snapshot(request.evidenceRecordIds)
        val wrongIdExecutor = object : NeuralTrainingExecutor {
            override fun execute(
                command: NeuralTrainingCommand,
                featureDataset: FeatureDataset
            ) = NeuralTrainingExecutionResult("wrong-run", true, "unexpected")
        }
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val checkpoints = FileNeuralCheckpointRepository(temporaryFolder.newFolder())

        val result = pipeline(evidence, snap, wrongIdExecutor, receipts, checkpoints)
            .run(command(snap), request)

        assertTrue(result is NeuralTrainingPipelineResult.ReceiptRejected)
        assertTrue(
            (result as NeuralTrainingPipelineResult.ReceiptRejected).reason
                .contains("different run ID")
        )
        assertNull(receipts.read("run-001"))
        assertTrue(checkpoints.readAll().isEmpty())
    }

    @Test fun checkpointPersistenceFailureNeverWritesSuccessReceipt() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val snap = snapshot(request.evidenceRecordIds)
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        var checkpointAppendCalls = 0
        val rejectingCheckpoints = object : NeuralCheckpointStore {
            override fun append(checkpoint: NeuralCheckpoint): NeuralCheckpointWriteResult {
                checkpointAppendCalls++
                return NeuralCheckpointWriteResult.REJECTED("simulated checkpoint disk failure")
            }

            override fun read(checkpointId: String): NeuralCheckpoint? = null
            override fun readAll(): List<NeuralCheckpointReadResult> = emptyList()
        }

        val result = pipeline(evidence, snap, executor, receipts, rejectingCheckpoints)
            .run(command(snap), request)

        assertTrue(result is NeuralTrainingPipelineResult.ReceiptRejected)
        assertTrue(
            (result as NeuralTrainingPipelineResult.ReceiptRejected).reason
                .contains("Checkpoint persistence failed")
        )
        assertEquals(1, executor.calls)
        assertEquals(1, checkpointAppendCalls)
        assertNull(receipts.read("run-001"))
        assertTrue(receipts.readAll().isEmpty())
    }

    @Test fun receiptPersistenceFailurePreservesVerifiedCheckpointWithoutSuccessReceipt() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val snap = snapshot(request.evidenceRecordIds)
        val executor = RecordingExecutor()
        val checkpoints = FileNeuralCheckpointRepository(temporaryFolder.newFolder())
        var receiptAppendCalls = 0
        val rejectingReceipts = object : TrainingReceiptStore {
            override fun append(receipt: TrainingReceipt): TrainingReceiptWriteResult {
                receiptAppendCalls++
                return TrainingReceiptWriteResult.REJECTED("simulated receipt disk failure")
            }

            override fun read(runId: String): TrainingReceipt? = null
            override fun readAll(): List<TrainingReceiptReadResult> = emptyList()
        }

        val result = pipeline(evidence, snap, executor, rejectingReceipts, checkpoints)
            .run(command(snap), request)

        assertTrue(result is NeuralTrainingPipelineResult.ReceiptRejected)
        assertTrue(
            (result as NeuralTrainingPipelineResult.ReceiptRejected).reason
                .contains("immutable receipt persistence failed")
        )
        assertEquals(1, executor.calls)
        assertEquals(1, receiptAppendCalls)
        assertTrue(rejectingReceipts.readAll().isEmpty())

        val validCheckpoints = checkpoints.readAll()
            .filterIsInstance<NeuralCheckpointReadResult.Valid>()
        assertEquals(1, validCheckpoints.size)
        val persisted = validCheckpoints.single().checkpoint
        assertEquals("run-001", persisted.runId)
        assertEquals(snap.snapshotId, persisted.datasetSnapshotId)
        assertEquals(snap.historyFingerprint, persisted.historyFingerprint)
              assertTrue(persisted.payload.contentEquals("opaque-test-model-state".toByteArray()))
    }
}
