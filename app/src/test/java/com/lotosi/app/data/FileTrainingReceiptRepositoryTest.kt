package com.lotosi.app.data

import com.lotosi.app.domain.TrainingReceipt
import com.lotosi.app.domain.TrainingReceiptStatus
import com.lotosi.app.domain.TrainingReceiptReadResult
import com.lotosi.app.domain.TrainingReceiptWriteResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant

class FileTrainingReceiptRepositoryTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private fun receipt(
        runId: String = "run-nanos",
        detail: String = "nanosecond precision",
        checkpointId: String? = null,
        featureArtifactId: String? = null,
        featureSchemaId: String? = null,
        featureCatalogId: String? = null
    ) = TrainingReceipt(
        runId = runId,
        productId = "MEGA_6_45",
        datasetSnapshotId = "a".repeat(64),
        historyFingerprint = "b".repeat(64),
        modelVersion = "model-v1",
        status = TrainingReceiptStatus.SUCCEEDED,
        startedAt = Instant.parse("2026-12-04T06:48:14.123456789Z"),
        completedAt = Instant.parse("2026-12-04T06:48:14.987654321Z"),
        detail = detail,
        checkpointId = checkpointId,
        featureArtifactId = featureArtifactId,
        featureSchemaId = featureSchemaId,
        featureCatalogId = featureCatalogId
    )

    @Test fun persistsAndReadsExactNanosecondTimestamps() {
        val repository = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val expected = receipt()

        assertEquals(TrainingReceiptWriteResult.INSERTED, repository.append(expected))
        assertEquals(expected, repository.read(expected.runId))
    }

    @Test fun identicalReplayIsIdempotentAndConflictingReceiptIsRejected() {
        val repository = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val original = receipt()

        assertEquals(TrainingReceiptWriteResult.INSERTED, repository.append(original))
        assertEquals(TrainingReceiptWriteResult.ALREADY_IDENTICAL, repository.append(original))
        val conflict = repository.append(receipt(detail = "different immutable data"))

        assertTrue(conflict is TrainingReceiptWriteResult.REJECTED)
        assertEquals(original, repository.read(original.runId))
    }


    @Test fun persistsCheckpointReferenceAndListsReceiptForP9() {
        val repository = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val expected = receipt(checkpointId = "c".repeat(64))

        assertEquals(TrainingReceiptWriteResult.INSERTED, repository.append(expected))
        assertEquals(expected, repository.read(expected.runId))
        val records = repository.readAll()
        assertEquals(1, records.size)
        assertEquals(expected, (records.single() as TrainingReceiptReadResult.Valid).receipt)
    }

    @Test fun v4ReceiptPersistsFeatureArtifactAndSchemaLineage() {
        val repository = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val expected = receipt(
            featureArtifactId = "c".repeat(64),
            featureSchemaId = "d".repeat(64)
        )

        assertEquals(TrainingReceiptWriteResult.INSERTED, repository.append(expected))
        assertEquals(expected, repository.read(expected.runId))
        val stored = repository.readAll().single() as TrainingReceiptReadResult.Valid
        assertEquals(expected.featureArtifactId, stored.receipt.featureArtifactId)
        assertEquals(expected.featureSchemaId, stored.receipt.featureSchemaId)
    }

    @Test fun v5ReceiptPersistsExactFeatureCatalogLineage() {
        val repository = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        val expected = receipt(
            featureArtifactId = "c".repeat(64),
            featureSchemaId = "d".repeat(64),
            featureCatalogId = "e".repeat(64)
        )

        assertEquals(TrainingReceiptWriteResult.INSERTED, repository.append(expected))
        assertEquals(expected, repository.read(expected.runId))
        val stored = repository.readAll().single() as TrainingReceiptReadResult.Valid
        assertEquals("e".repeat(64), stored.receipt.featureCatalogId)
    }

    @Test fun corruptReceiptIsNotSilentlyOmittedFromAuditInventory() {
        val directory = temporaryFolder.newFolder()
        val repository = FileTrainingReceiptRepository(directory)
        val value = receipt()
        assertEquals(TrainingReceiptWriteResult.INSERTED, repository.append(value))

        val key = java.security.MessageDigest.getInstance("SHA-256")
            .digest(value.runId.toByteArray()).joinToString("") { "%02x".format(it) }
        val file = java.io.File(directory, "$key.receipt")
        val bytes = file.readBytes()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 0x01).toByte()
        file.writeBytes(bytes)

        assertNull(repository.read(value.runId))
        assertTrue(repository.readAll().single() is TrainingReceiptReadResult.Invalid)
    }

    @Test fun unknownRunIdReturnsNull() {
        val repository = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        assertNull(repository.read("missing-run"))
    }
}
