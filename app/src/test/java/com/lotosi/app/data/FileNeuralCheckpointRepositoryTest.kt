package com.lotosi.app.data

import com.lotosi.app.domain.NeuralCheckpoint
import com.lotosi.app.domain.NeuralCheckpointCandidate
import com.lotosi.app.domain.NeuralCheckpointReadResult
import com.lotosi.app.domain.NeuralCheckpointWriteResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant

class FileNeuralCheckpointRepositoryTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private fun checkpoint(
        featureArtifactId: String? = null,
        featureSchemaId: String? = null
    ) = NeuralCheckpoint.create(
        runId = "run-checkpoint-1",
        productId = "MEGA_6_45",
        datasetSnapshotId = "a".repeat(64),
        historyFingerprint = "b".repeat(64),
        modelVersion = "model-v1",
        candidate = NeuralCheckpointCandidate(
            payload = "opaque model weights bytes".toByteArray(),
            epoch = 7,
            trainingStep = 420,
            createdAt = Instant.parse("2026-12-04T08:01:02.123456789Z")
        ),
        featureArtifactId = featureArtifactId,
        featureSchemaId = featureSchemaId
    )

    @Test fun persistsExactPayloadAndLineageAndIsIdempotent() {
        val repository = FileNeuralCheckpointRepository(temporaryFolder.newFolder())
        val expected = checkpoint()

        assertEquals(NeuralCheckpointWriteResult.INSERTED, repository.append(expected))
        assertEquals(NeuralCheckpointWriteResult.ALREADY_IDENTICAL, repository.append(expected))
        val restored = repository.read(expected.checkpointId)

        assertNotNull(restored)
        assertEquals(expected.checkpointId, restored?.checkpointId)
        assertEquals(expected.runId, restored?.runId)
        assertEquals(expected.productId, restored?.productId)
        assertEquals(expected.datasetSnapshotId, restored?.datasetSnapshotId)
        assertEquals(expected.historyFingerprint, restored?.historyFingerprint)
        assertEquals(expected.modelVersion, restored?.modelVersion)
        assertEquals(expected.epoch, restored?.epoch)
        assertEquals(expected.trainingStep, restored?.trainingStep)
        assertEquals(expected.createdAt, restored?.createdAt)
        assertTrue(expected.payload.contentEquals(requireNotNull(restored).payload))
    }

    @Test fun v2CheckpointPersistsFeatureArtifactAndSchemaLineage() {
        val repository = FileNeuralCheckpointRepository(temporaryFolder.newFolder())
        val expected = checkpoint(
            featureArtifactId = "a".repeat(64),
            featureSchemaId = "b".repeat(64)
        )

        assertEquals(NeuralCheckpointWriteResult.INSERTED, repository.append(expected))
        val restored = repository.read(expected.checkpointId)
        assertNotNull(restored)
        assertEquals(expected.checkpointId, restored?.checkpointId)
        assertEquals(expected.featureArtifactId, restored?.featureArtifactId)
        assertEquals(expected.featureSchemaId, restored?.featureSchemaId)
        assertEquals(NeuralCheckpointWriteResult.ALREADY_IDENTICAL, repository.append(expected))
    }

    @Test fun corruptPayloadIsRejectedAndSurfacedByReadAll() {
        val directory = temporaryFolder.newFolder()
        val repository = FileNeuralCheckpointRepository(directory)
        val value = checkpoint()
        assertEquals(NeuralCheckpointWriteResult.INSERTED, repository.append(value))

        val file = java.io.File(directory, "${value.checkpointId}.checkpoint")
        val bytes = file.readBytes()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 0x01).toByte()
        file.writeBytes(bytes)

        assertNull(repository.read(value.checkpointId))
        val records = repository.readAll()
        assertEquals(1, records.size)
        assertTrue(records.single() is NeuralCheckpointReadResult.Invalid)
    }

    @Test fun missingCheckpointDoesNotFabricateRecord() {
        val repository = FileNeuralCheckpointRepository(temporaryFolder.newFolder())
        assertNull(repository.read("c".repeat(64)))
        assertTrue(repository.readAll().isEmpty())
    }
}
