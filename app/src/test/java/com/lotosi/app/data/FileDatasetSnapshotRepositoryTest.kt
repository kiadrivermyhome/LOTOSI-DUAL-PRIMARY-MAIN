package com.lotosi.app.data

import com.lotosi.app.domain.DatasetSnapshot
import com.lotosi.app.domain.DatasetSnapshotCodec
import com.lotosi.app.domain.DatasetSnapshotDraw
import com.lotosi.app.domain.DatasetSnapshotWriteResult
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LotteryDataPool
import com.lotosi.app.domain.LotteryResultPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

class FileDatasetSnapshotRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun snapshot(): DatasetSnapshot = DatasetSnapshotCodec.create(
        productId = "MEGA_6_45",
        poolId = LotteryDataPool.MEGA_POOL.poolId,
        drawSlot = "EVENING",
        cutoffAt = Instant.parse("2026-12-04T11:00:00Z"),
        draws = listOf(
            DatasetSnapshotDraw(
                identity = DrawIdentity(
                    "MEGA_6_45",
                    "mega-001",
                    Instant.parse("2026-12-02T11:00:00Z"),
                    "EVENING"
                ),
                payload = LotteryResultPayload.NumberDraw(
                    "MEGA_6_45",
                    listOf("4", "15", "29", "36", "39", "40")
                ),
                evidenceRecordIdsBySource = mapOf(
                    "XSKT_COM_VN" to "a".repeat(64),
                    "MINH_CHINH" to "b".repeat(64)
                )
            )
        )
    )

    @Test
    fun appendAndReadBackPreserveSnapshotExactly() {
        val directory = temporaryFolder.newFolder("dataset-snapshots")
        val repository = FileDatasetSnapshotRepository(directory)
        val expected = snapshot()

        assertEquals(DatasetSnapshotWriteResult.INSERTED, repository.save(expected))
        assertEquals(expected, repository.read(expected.snapshotId))
        assertEquals(DatasetSnapshotWriteResult.ALREADY_IDENTICAL, repository.save(expected))
        assertEquals(listOf("${expected.snapshotId}.snapshot"), directory.list()?.toList())
    }

    @Test
    fun corruptContentAddressedFileIsNotReturnedOrOverwritten() {
        val directory = temporaryFolder.newFolder("corrupt-snapshots")
        val repository = FileDatasetSnapshotRepository(directory)
        val expected = snapshot()

        assertEquals(DatasetSnapshotWriteResult.INSERTED, repository.save(expected))
        File(directory, "${expected.snapshotId}.snapshot").writeBytes(byteArrayOf(1, 2, 3, 4))

        assertNull(repository.read(expected.snapshotId))
        val saveResult = repository.save(expected)
        assertTrue(saveResult is DatasetSnapshotWriteResult.REJECTED)
    }

    @Test
    fun malformedSnapshotIdIsRejectedWithoutFilesystemLookup() {
        val repository = FileDatasetSnapshotRepository(temporaryFolder.newFolder("invalid-id"))
        assertNull(repository.read("../snapshot"))
        assertNull(repository.read("z".repeat(64)))
    }

    @Test
    fun changedContentProducesDifferentSnapshotAddress() {
        val original = snapshot()
        val changed = DatasetSnapshotCodec.create(
            productId = original.productId,
            poolId = original.poolId,
            drawSlot = original.drawSlot,
            cutoffAt = original.cutoffAt,
            draws = original.draws.map { draw ->
                draw.copy(
                    payload = (draw.payload as LotteryResultPayload.NumberDraw).copy(
                        mainNumbers = listOf("1", "2", "3", "4", "5", "6")
                    )
                )
            }
        )
        assertTrue(original.snapshotId != changed.snapshotId)
    }
}
