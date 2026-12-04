package com.lotosi.app.data

import com.lotosi.app.domain.TrainingReceipt
import com.lotosi.app.domain.TrainingReceiptStatus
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
        detail: String = "nanosecond precision"
    ) = TrainingReceipt(
        runId = runId,
        productId = "MEGA_6_45",
        datasetSnapshotId = "a".repeat(64),
        historyFingerprint = "b".repeat(64),
        modelVersion = "model-v1",
        status = TrainingReceiptStatus.SUCCEEDED,
        startedAt = Instant.parse("2026-12-04T06:48:14.123456789Z"),
        completedAt = Instant.parse("2026-12-04T06:48:14.987654321Z"),
        detail = detail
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

    @Test fun unknownRunIdReturnsNull() {
        val repository = FileTrainingReceiptRepository(temporaryFolder.newFolder())
        assertNull(repository.read("missing-run"))
    }
}
