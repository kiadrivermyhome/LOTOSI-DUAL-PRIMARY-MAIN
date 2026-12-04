package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class DatasetSnapshotUseCaseTest {
    private val cutoff = Instant.parse("2026-12-04T11:00:00Z")
    private val evidence = mapOf(
        PrimarySource.XSKT_COM_VN.name to "a".repeat(64),
        PrimarySource.MINH_CHINH.name to "b".repeat(64)
    )

    private fun powerRow(
        id: String,
        at: String,
        numbers: List<String> = listOf("1", "2", "3", "4", "5", "6")
    ) = CanonicalDrawHistoryRecord(
        identity = DrawIdentity(
            "POWER_6_55",
            id,
            Instant.parse(at),
            "EVENING"
        ),
        poolId = LotteryDataPool.POWER_POOL.poolId,
        payload = LotteryResultPayload.NumberDraw("POWER_6_55", numbers, "30"),
        verificationStatus = VerificationStatus.TRUE.name,
        evidenceSha256BySource = evidence
    )

    private class FakeReader(
        private val rows: List<CanonicalDrawHistoryRecord>,
        private val respectFilters: Boolean = true
    ) : CanonicalDrawHistoryReader {
        var requestedPoolId: String? = null
        var requestedToEpochMs: Long? = null

        override fun readPoolHistory(
            poolId: String,
            fromEpochMs: Long?,
            toEpochMs: Long?,
            drawSlot: String?
        ): List<CanonicalDrawHistoryRecord> {
            requestedPoolId = poolId
            requestedToEpochMs = toEpochMs
            return rows.filter { row ->
                row.poolId == poolId &&
                    (!respectFilters || toEpochMs == null ||
                        row.identity.drawAt.toEpochMilli() <= toEpochMs)
            }
        }
    }

    private class MemoryStore : DatasetSnapshotStore {
        private val items = linkedMapOf<String, DatasetSnapshot>()

        override fun save(snapshot: DatasetSnapshot): DatasetSnapshotWriteResult {
            val previous = items[snapshot.snapshotId]
            if (previous != null) {
                return if (previous == snapshot) DatasetSnapshotWriteResult.ALREADY_IDENTICAL
                else DatasetSnapshotWriteResult.REJECTED("ID conflict")
            }
            items[snapshot.snapshotId] = snapshot
            return DatasetSnapshotWriteResult.INSERTED
        }

        override fun read(snapshotId: String): DatasetSnapshot? = items[snapshotId]
    }

    private fun created(result: DatasetSnapshotCreateResult): DatasetSnapshot {
        assertTrue("Expected snapshot creation but received $result", result is DatasetSnapshotCreateResult.CREATED)
        return (result as DatasetSnapshotCreateResult.CREATED).snapshot
    }

    @Test
    fun createsOneProductSnapshotWithInclusiveCutoffAndEvidenceLineage() {
        val reader = FakeReader(
            listOf(
                powerRow("draw-001", "2026-12-01T11:00:00Z"),
                powerRow("draw-002", "2026-12-03T11:00:00Z"),
                powerRow("draw-future", "2026-12-05T11:00:00Z")
            )
        )
        val store = MemoryStore()
        val result = CreateDatasetSnapshotUseCase(reader, store).execute(
            CreateDatasetSnapshotRequest("POWER_6_55", cutoff)
        )
        val snapshot = created(result)

        assertEquals(LotteryDataPool.POWER_POOL.poolId, snapshot.poolId)
        assertEquals(2, snapshot.draws.size)
        assertEquals(listOf("draw-001", "draw-002"), snapshot.draws.map { it.identity.drawId })
        assertTrue(snapshot.draws.all { !it.identity.drawAt.isAfter(cutoff) })
        assertEquals(evidence, snapshot.draws.first().evidenceRecordIdsBySource)
        assertEquals(LotteryDataPool.POWER_POOL.poolId, reader.requestedPoolId)
        assertEquals(cutoff.toEpochMilli(), reader.requestedToEpochMs)
        assertEquals(snapshot, store.read(snapshot.snapshotId))
    }

    @Test
    fun repeatedSnapshotRequestIsIdempotent() {
        val reader = FakeReader(listOf(powerRow("draw-001", "2026-12-01T11:00:00Z")))
        val store = MemoryStore()
        val useCase = CreateDatasetSnapshotUseCase(reader, store)
        val request = CreateDatasetSnapshotRequest("POWER_6_55", cutoff)

        val first = useCase.execute(request) as DatasetSnapshotCreateResult.CREATED
        val second = useCase.execute(request) as DatasetSnapshotCreateResult.CREATED

        assertEquals(DatasetSnapshotWriteResult.INSERTED, first.persistence)
        assertEquals(DatasetSnapshotWriteResult.ALREADY_IDENTICAL, second.persistence)
        assertEquals(first.snapshot.snapshotId, second.snapshot.snapshotId)
    }

    @Test
    fun cutoffChangesSnapshotIdButNotHistoryFingerprintWhenDrawContentIsUnchanged() {
        val reader = FakeReader(listOf(powerRow("draw-001", "2026-12-01T11:00:00Z")))
        val useCase = CreateDatasetSnapshotUseCase(reader, MemoryStore())
        val first = created(useCase.execute(
            CreateDatasetSnapshotRequest("POWER_6_55", Instant.parse("2026-12-02T00:00:00Z"))
        ))
        val second = created(useCase.execute(
            CreateDatasetSnapshotRequest("POWER_6_55", cutoff)
        ))

        assertNotEquals(first.snapshotId, second.snapshotId)
        assertEquals(first.historyFingerprint, second.historyFingerprint)
    }

    @Test
    fun readerReturningFutureDrawFailsClosed() {
        val reader = FakeReader(
            listOf(powerRow("draw-future", "2026-12-05T11:00:00Z")),
            respectFilters = false
        )
        val result = CreateDatasetSnapshotUseCase(reader, MemoryStore()).execute(
            CreateDatasetSnapshotRequest("POWER_6_55", cutoff)
        )
        assertTrue(result is DatasetSnapshotCreateResult.REJECTED)
    }

    @Test
    fun unknownProductAndEmptyHistoryAreRejected() {
        val store = MemoryStore()
        val useCase = CreateDatasetSnapshotUseCase(FakeReader(emptyList()), store)

        assertTrue(useCase.execute(CreateDatasetSnapshotRequest("3D_PLUS", cutoff))
            is DatasetSnapshotCreateResult.REJECTED)
        assertTrue(useCase.execute(CreateDatasetSnapshotRequest("POWER_6_55", cutoff))
            is DatasetSnapshotCreateResult.REJECTED)
    }

    @Test
    fun corruptEvidenceAndCrossProductRowsCannotEnterSnapshot() {
        val malformedEvidence = powerRow("bad-evidence", "2026-12-01T11:00:00Z").copy(
            evidenceSha256BySource = mapOf(
                PrimarySource.XSKT_COM_VN.name to "a".repeat(64),
                "RETIRED_SOURCE" to "b".repeat(64)
            )
        )
        val malformed = CreateDatasetSnapshotUseCase(
            FakeReader(listOf(malformedEvidence)),
            MemoryStore()
        ).execute(CreateDatasetSnapshotRequest("POWER_6_55", cutoff))
        assertTrue(malformed is DatasetSnapshotCreateResult.REJECTED)

        val otherProduct = powerRow("wrong-product", "2026-12-01T11:00:00Z").copy(
            identity = DrawIdentity(
                "MEGA_6_45",
                "wrong-product",
                Instant.parse("2026-12-01T11:00:00Z"),
                "EVENING"
            ),
            payload = LotteryResultPayload.NumberDraw(
                "MEGA_6_45",
                listOf("1", "2", "3", "4", "5", "6")
            )
        )
        val crossProduct = CreateDatasetSnapshotUseCase(
            FakeReader(listOf(otherProduct)),
            MemoryStore()
        ).execute(CreateDatasetSnapshotRequest("POWER_6_55", cutoff))
        assertTrue(crossProduct is DatasetSnapshotCreateResult.REJECTED)
    }

    @Test
    fun snapshotCodecRejectsUnsortedAndDuplicateDraws() {
        val first = powerRow("draw-001", "2026-12-01T11:00:00Z")
        val second = powerRow("draw-002", "2026-12-02T11:00:00Z")
        val toSnapshotDraw = { row: CanonicalDrawHistoryRecord ->
            DatasetSnapshotDraw(row.identity, row.payload, row.evidenceSha256BySource)
        }

        assertFalse(runCatching {
            DatasetSnapshotCodec.create(
                "POWER_6_55",
                LotteryDataPool.POWER_POOL.poolId,
                cutoff,
                listOf(toSnapshotDraw(second), toSnapshotDraw(first))
            )
        }.isSuccess)
        assertFalse(runCatching {
            DatasetSnapshotCodec.create(
                "POWER_6_55",
                LotteryDataPool.POWER_POOL.poolId,
                cutoff,
                listOf(toSnapshotDraw(first), toSnapshotDraw(first))
            )
        }.isSuccess)
    }
}
