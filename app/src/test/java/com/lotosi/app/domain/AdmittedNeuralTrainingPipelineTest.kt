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
        historyDays: Long = 366L
    ): DatasetSnapshot {
        val evidenceReferences = evidenceRecordIds.mapKeys { it.key.name }
        val priorEvidenceReferences = evidenceRecordIds.map { (source, id) ->
            source.name to MessageDigest.getInstance("SHA-256")
                .digest(("prior:" + id).toByteArray())
                .joinToString("") { "%02x".format(it) }
        }.toMap()
        val product = LotteryProduct.MEGA_6_45
        val slot = product.drawSlots.single { it.slotId == drawIdentity.drawSlot }
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val cutoffAt = Instant.parse("2026-12-03T00:00:00Z")
        val cutoffLocal = cutoffAt.atZone(zone)
        val firstDate = cutoffLocal.toLocalDate().minusDays(historyDays - 1L)
        val dates = (0 until historyDays.toInt()).map { firstDate.plusDays(it.toLong()) }
        val targetDate = drawIdentity.drawAt.atZone(zone).toLocalDate()
        val priorPayload = LotteryResultPayload.NumberDraw(
            "MEGA_6_45", listOf("7", "8", "9", "10", "11", "12")
        )
        val draws = dates.filter { date ->
            product.isScheduled(date.dayOfWeek, slot.slotId) &&
                !(date == cutoffLocal.toLocalDate() &&
                    cutoffLocal.toLocalTime().isBefore(slot.resultAvailableAt))
        }.map { date ->
            if (date == targetDate) {
                DatasetSnapshotDraw(drawIdentity, drawPayload, evidenceReferences)
            } else {
                val id = "history-$date"
                val identity = DrawIdentity(
                    product.productId,
                    id,
                    date.atTime(slot.windowStart).atZone(zone).toInstant(),
                    slot.slotId
                )
                DatasetSnapshotDraw(identity, priorPayload, priorEvidenceReferences)
            }
        }
        require(draws.count { it.identity.drawAt.atZone(zone).toLocalDate() == targetDate } == 1) {
            "The admitted target draw must be inside the configured 366-date history window."
        }
        return DatasetSnapshotCodec.create(
            productId = product.productId,
            poolId = "MEGA_POOL",
            drawSlot = slot.slotId,
            cutoffAt = cutoffAt,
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

    private fun featureArtifact(snapshot: DatasetSnapshot): Pair<FeatureArtifact, FeatureSchemaDefinition> {
        val schema = featureSchema()
        val source = snapshot.draws.first().identity
        val target = snapshot.draws.last().identity
        val catalogId = "e".repeat(64)
        val dataset = FeatureDatasetCodec.create(
            snapshot,
            schema,
            listOf(
                FeatureSample(
                    targetIdentity = target,
                    featureCutoffAt = source.drawAt,
                    sourceDraws = listOf(source),
                    values = listOf(1.0),
                    fieldLineage = listOf(
                        FeatureFieldSourceLineage(listOf("feature.test"), listOf(source))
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
        featureSchemaId: String = featureArtifact(snapshot).second.schemaId
    ): NeuralTrainingCommand {
        val artifact = featureArtifact(snapshot).first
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
        persistFeatureArtifact: Boolean = true
    ): AdmittedNeuralTrainingPipeline {
        val snapshotStore = object : DatasetSnapshotStore {
            override fun save(value: DatasetSnapshot) = DatasetSnapshotWriteResult.ALREADY_IDENTICAL
            override fun read(snapshotId: String) = snapshot.takeIf { it.snapshotId == snapshotId }
        }
        val featureStore = FileFeatureArtifactRepository(temporaryFolder.newFolder())
        val artifact = featureArtifact(snapshot).first
        if (persistFeatureArtifact) {
            assertEquals(FeatureArtifactWriteResult.INSERTED, featureStore.append(artifact))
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


    @Test fun trainingIsBlockedBeforeExecutorWhenHistoryIsShorterThan366Days() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val snap = snapshot(request.evidenceRecordIds, historyDays = 363L)
        val executor = RecordingExecutor()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())

        val result = pipeline(evidence, snap, executor, receipts)
            .run(command(snap), request)

        assertTrue(result is NeuralTrainingPipelineResult.Blocked)
        assertTrue((result as NeuralTrainingPipelineResult.Blocked).admission.reason.contains("366"))
        assertEquals(0, executor.calls)
        assertNull(receipts.read("run-001"))
    }

    @Test fun snapshotMustContainTheExactAdmittedDrawIdentity() {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val request = configured(evidence)
        val evidenceReferences = request.evidenceRecordIds.mapKeys { it.key.name }
        val staleIdentity = identity.copy(
            drawId = "mega-2026-12-02-different-id",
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
