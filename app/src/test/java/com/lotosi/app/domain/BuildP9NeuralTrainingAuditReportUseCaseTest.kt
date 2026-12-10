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
import java.security.MessageDigest
import java.time.Instant

class BuildP9NeuralTrainingAuditReportUseCaseTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private val started = Instant.parse("2026-12-04T08:00:00Z")
    private val completed = Instant.parse("2026-12-04T08:02:00Z")
    private val checkpointAt = Instant.parse("2026-12-04T08:01:00.123456789Z")
    private val catalogId = MessageDigest.getInstance("SHA-256")
        .digest("p9-catalog".toByteArray())
        .joinToString("") { "%02x".format(it) }
    private val payload = LotteryResultPayload.NumberDraw(
        "MEGA_6_45", listOf("1", "2", "3", "4", "5", "6")
    )
    private val identity = DrawIdentity(
        "MEGA_6_45", "mega-audit-2026-12-02",
        Instant.parse("2026-12-02T11:00:00Z"), "EVENING"
    )

    private fun snapshot() = DatasetSnapshotCodec.create(
        productId = "MEGA_6_45",
        poolId = "MEGA_POOL",
        drawSlot = "EVENING",
        cutoffAt = Instant.parse("2026-12-03T00:00:00Z"),
        draws = listOf(
            DatasetSnapshotDraw(
                identity.copy(
                    drawId = identity.drawId + "-prior",
                    drawAt = identity.drawAt.minusSeconds(86_400)
                ),
                LotteryResultPayload.NumberDraw(
                    "MEGA_6_45", listOf("7", "8", "9", "10", "11", "12")
                ),
                mapOf(
                    PrimarySource.XSKT_COM_VN.name to "e".repeat(64),
                    PrimarySource.MINH_CHINH.name to "f".repeat(64)
                )
            ),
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

    private data class FeatureFixture(
        val store: com.lotosi.app.data.FileFeatureArtifactRepository,
        val artifactId: String,
        val schemaId: String
    )

    private fun featureFixture(value: DatasetSnapshot): FeatureFixture {
        val schema = FeatureSchemaCodec.create(
            productId = value.productId,
            poolId = value.poolId,
            drawSlot = value.drawSlot,
            schemaVersion = "p9-v1",
            fields = listOf(FeatureFieldDefinition("feature.p9"))
        )
        val source = value.draws.first().identity
        val target = value.draws.last().identity
        val dataset = FeatureDatasetCodec.create(
            value,
            schema,
            listOf(
                FeatureSample(
                    target, source.drawAt, listOf(source), listOf(0.5),
                    fieldLineage = listOf(
                        FeatureFieldSourceLineage(listOf("feature.p9"), listOf(source))
                    )
                )
            ),
            semanticCatalogId = catalogId
        )
        val store = com.lotosi.app.data.FileFeatureArtifactRepository(temporaryFolder.newFolder())
        val artifact = FeatureArtifactCodec.create(
            value, schema.schemaVersion, FeatureDatasetCodec.encode(dataset), catalogId
        )
        assertEquals(FeatureArtifactWriteResult.INSERTED, store.append(artifact))
        return FeatureFixture(store, artifact.artifactId, schema.schemaId)
    }

    private fun checkpoint(
        runId: String = "run-p9",
        snapshotId: String = snapshot().snapshotId,
        historyFingerprint: String = snapshot().historyFingerprint,
        featureArtifactId: String? = null,
        featureSchemaId: String? = null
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
        ),
        featureArtifactId = featureArtifactId,
        featureSchemaId = featureSchemaId
    )

    private fun receipt(
        value: DatasetSnapshot,
        checkpointId: String?,
        status: TrainingReceiptStatus = TrainingReceiptStatus.SUCCEEDED,
        runId: String = "run-p9",
        featureArtifactId: String? = null,
        featureSchemaId: String? = null,
        featureCatalogId: String? = if (featureArtifactId != null) catalogId else null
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
        checkpointId = checkpointId,
        featureArtifactId = featureArtifactId,
        featureSchemaId = featureSchemaId,
        featureCatalogId = featureCatalogId
    )

    private fun useCase(
        receipts: FileTrainingReceiptRepository,
        checkpoints: FileNeuralCheckpointRepository,
        value: DatasetSnapshot,
        featureStore: com.lotosi.app.data.FileFeatureArtifactRepository? = null
    ) = BuildP9NeuralTrainingAuditReportUseCase(
        receipts,
        checkpoints,
        snapshotStore(value),
        featureStore?.let { ReadValidatedFeatureDatasetUseCase(snapshotStore(value), it) }
    )

    @Test fun verifiesExactReceiptCheckpointAndSnapshotLineage() {
        val value = snapshot()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val checkpoints = FileNeuralCheckpointRepository(temporaryFolder.newFolder())
        val feature = featureFixture(value)
        val storedCheckpoint = checkpoint(
            featureArtifactId = feature.artifactId, featureSchemaId = feature.schemaId
        )
        assertEquals(NeuralCheckpointWriteResult.INSERTED, checkpoints.append(storedCheckpoint))
        assertEquals(
            TrainingReceiptWriteResult.INSERTED,
            receipts.append(receipt(
                value, storedCheckpoint.checkpointId,
                featureArtifactId = feature.artifactId, featureSchemaId = feature.schemaId
            ))
        )

        val report = useCase(receipts, checkpoints, value, feature.store)
            .execute(Instant.parse("2026-12-04T08:03:00Z"))

        assertEquals(1, report.verifiedCheckpointCount)
        assertEquals(0, report.problemCount)
        assertFalse(report.hasIntegrityProblems)
        assertEquals(P9NeuralAuditStatus.VERIFIED_SUCCESS, report.entries.single().status)
        assertEquals("run-p9", report.entries.single().runId)
        assertEquals(storedCheckpoint.checkpointId, report.entries.single().checkpointId)
        assertEquals(feature.artifactId, report.entries.single().featureArtifactId)
        assertEquals(feature.schemaId, report.entries.single().featureSchemaId)
        assertEquals(catalogId, report.entries.single().featureCatalogId)
    }

    @Test fun successfulReceiptWithoutCheckpointIsNotReportedAsVerified() {
        val value = snapshot()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val checkpoints = FileNeuralCheckpointRepository(temporaryFolder.newFolder())
        val feature = featureFixture(value)
        assertEquals(
            TrainingReceiptWriteResult.INSERTED,
            receipts.append(receipt(
                value, null,
                featureArtifactId = feature.artifactId,
                featureSchemaId = feature.schemaId
            ))
        )

        val report = useCase(receipts, checkpoints, value, feature.store).execute()

        assertEquals(P9NeuralAuditStatus.SUCCESS_WITHOUT_CHECKPOINT, report.entries.single().status)
        assertTrue(report.hasIntegrityProblems)
    }

    @Test fun checkpointWithDifferentRunIdentityIsRejectedAsLineageMismatch() {
        val value = snapshot()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val checkpoints = FileNeuralCheckpointRepository(temporaryFolder.newFolder())
        val feature = featureFixture(value)
        val wrongRunCheckpoint = checkpoint(
            runId = "different-run",
            featureArtifactId = feature.artifactId,
            featureSchemaId = feature.schemaId
        )
        assertEquals(NeuralCheckpointWriteResult.INSERTED, checkpoints.append(wrongRunCheckpoint))
        assertEquals(
            TrainingReceiptWriteResult.INSERTED,
            receipts.append(receipt(
                value, wrongRunCheckpoint.checkpointId,
                featureArtifactId = feature.artifactId,
                featureSchemaId = feature.schemaId
            ))
        )

        val report = useCase(receipts, checkpoints, value, feature.store).execute()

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
        val feature = featureFixture(value)
        val storedCheckpoint = checkpoint(
            featureArtifactId = feature.artifactId,
            featureSchemaId = feature.schemaId
        )
        assertEquals(NeuralCheckpointWriteResult.INSERTED, checkpoints.append(storedCheckpoint))
        assertEquals(
            TrainingReceiptWriteResult.INSERTED,
            receipts.append(
                receipt(
                    value, storedCheckpoint.checkpointId, TrainingReceiptStatus.FAILED,
                    featureArtifactId = feature.artifactId,
                    featureSchemaId = feature.schemaId
                )
            )
        )

        val report = useCase(receipts, checkpoints, value, feature.store).execute()

        assertEquals(P9NeuralAuditStatus.VERIFIED_CHECKPOINT_LINEAGE, report.entries.single().status)
        assertEquals(1, report.verifiedCheckpointCount)
        assertFalse(report.hasIntegrityProblems)
    }

    @Test fun legacyReceiptRemainsReadableButCannotBeClaimedAsFeatureVerified() {
        val value = snapshot()
        val receipts = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val checkpoints = FileNeuralCheckpointRepository(temporaryFolder.newFolder())
        val legacyCheckpoint = checkpoint()
        assertEquals(NeuralCheckpointWriteResult.INSERTED, checkpoints.append(legacyCheckpoint))
        assertEquals(
            TrainingReceiptWriteResult.INSERTED,
            receipts.append(
                receipt(value, legacyCheckpoint.checkpointId, TrainingReceiptStatus.SUCCEEDED)
            )
        )

        val report = useCase(receipts, checkpoints, value).execute()

        assertEquals(
            P9NeuralAuditStatus.LEGACY_FEATURE_LINEAGE_UNAVAILABLE,
            report.entries.single().status
        )
        assertEquals(0, report.verifiedCheckpointCount)
        assertEquals(0, report.problemCount)
    }
}
