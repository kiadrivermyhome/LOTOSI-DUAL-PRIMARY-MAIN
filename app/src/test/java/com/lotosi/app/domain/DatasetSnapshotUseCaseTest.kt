package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.Instant

class DatasetSnapshotUseCaseTest {
    private val cutoff = Instant.parse("2026-12-04T11:00:00Z")

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun canonicalResult(payload: LotteryResultPayload): String = when (payload) {
        is LotteryResultPayload.NumberDraw -> payload.mainNumbers.joinToString(",") +
            (payload.specialNumber?.let { "|S:$it" } ?: "")
        is LotteryResultPayload.ThreeDigitDraw -> payload.prizeGroups.toSortedMap()
            .entries.joinToString("|") { (prize, values) -> "$prize:${values.joinToString(",")}" }
    }

    private fun lottoRow(id: String, at: String, slot: String): CanonicalDrawHistoryRecord {
        val drawAt = Instant.parse(at)
        val numbers = if (slot == "DAY_13") listOf("1", "8", "15", "22", "29") else listOf("2", "9", "16", "23", "30")
        val bonus = if (slot == "DAY_13") "4" else "5"
        val payload = LotteryResultPayload.NumberDraw("LOTTO_5_35", numbers, bonus)
        val evidenceIds = mapOf(
            PrimarySource.XSKT_COM_VN.name to sha256("XSKT:$id".toByteArray()),
            PrimarySource.MINH_CHINH.name to sha256("MINH_CHINH:$id".toByteArray())
        )
        return CanonicalDrawHistoryRecord(
            identity = DrawIdentity("LOTTO_5_35", id, drawAt, slot),
            poolId = LotteryDataPool.LOTTO_POOL.poolId,
            payload = payload,
            verificationStatus = VerificationStatus.TRUE.name,
            evidenceSha256BySource = evidenceIds
        )
    }

    private fun powerRow(
        id: String,
        at: String,
        numbers: List<String> = listOf("1", "2", "3", "4", "5", "6")
    ): CanonicalDrawHistoryRecord {
        val drawAt = Instant.parse(at)
        val payload = LotteryResultPayload.NumberDraw("POWER_6_55", numbers, "30")
        val evidenceIds = mapOf(
            PrimarySource.XSKT_COM_VN.name to sha256("XSKT:$id".toByteArray()),
            PrimarySource.MINH_CHINH.name to sha256("MINH_CHINH:$id".toByteArray())
        )
        return CanonicalDrawHistoryRecord(
            identity = DrawIdentity("POWER_6_55", id, drawAt, "EVENING"),
            poolId = LotteryDataPool.POWER_POOL.poolId,
            payload = payload,
            verificationStatus = VerificationStatus.TRUE.name,
            evidenceSha256BySource = evidenceIds
        )
    }

    private class FakeReader(
        private val rows: List<CanonicalDrawHistoryRecord>,
        private val respectFilters: Boolean = true
    ) : CanonicalDrawHistoryReader {
        var requestedPoolId: String? = null
        var requestedFromEpochMs: Long? = null
        var requestedToEpochMs: Long? = null
        var requestedDrawSlot: String? = null

        override fun readPoolHistory(
            poolId: String,
            fromEpochMs: Long?,
            toEpochMs: Long?,
            drawSlot: String?
        ): List<CanonicalDrawHistoryRecord> {
            requestedPoolId = poolId
            requestedFromEpochMs = fromEpochMs
            requestedToEpochMs = toEpochMs
            requestedDrawSlot = drawSlot
            return rows.filter { row ->
                row.poolId == poolId &&
                    (drawSlot == null || row.identity.drawSlot == drawSlot) &&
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

        fun allSnapshots(): List<DatasetSnapshot> = items.values.toList()

        override fun read(snapshotId: String): DatasetSnapshot? = items[snapshotId]
    }

    private inner class MemoryEvidenceStore(
        rows: List<CanonicalDrawHistoryRecord>,
        private val retrievalOffsetSeconds: Long = 60L
    ) : SourceEvidenceStore {
        private val records = linkedMapOf<String, StoredSourceEvidence>()

        init {
            rows.forEach { row ->
                val normalized = canonicalResult(row.payload)
                row.evidenceSha256BySource.forEach { (sourceName, recordId) ->
                    val source = PrimarySource.entries.singleOrNull { it.name == sourceName } ?: return@forEach
                    val raw = "fixture:${source.name}:${row.identity.drawId}:$normalized".toByteArray()
                    val observation = SourceObservation(
                        source = source,
                        identity = row.identity,
                        normalizedResult = normalized,
                        retrievedAt = row.identity.drawAt.plusSeconds(retrievalOffsetSeconds),
                        parserVersion = "snapshot-test-v1",
                        sha256 = sha256(raw)
                    )
                    records[recordId] = StoredSourceEvidence(
                        observation = observation,
                        sourceUrl = when (source) {
                            PrimarySource.XSKT_COM_VN -> "https://xskt.com.vn/snapshot-test"
                            PrimarySource.MINH_CHINH -> "https://minhchinh.com/snapshot-test"
                            PrimarySource.MINH_NGOC_NET_VN -> "https://xosominhngoc.net.vn/snapshot-test"
                            else -> "https://invalid.example/snapshot-test"
                        },
                        rawEvidence = raw
                    )
                }
            }
        }

        override fun append(record: StoredSourceEvidence): String =
            error("Append is not part of this snapshot test.")

        override fun read(recordId: String): StoredSourceEvidence? = records[recordId]

        override fun listRecordIds(): List<String> = records.keys.toList()
    }

    private fun useCase(
        rows: List<CanonicalDrawHistoryRecord>,
        reader: FakeReader = FakeReader(rows),
        store: DatasetSnapshotStore = MemoryStore(),
        evidenceStore: SourceEvidenceStore = MemoryEvidenceStore(rows)
    ) = CreateDatasetSnapshotUseCase(reader, evidenceStore, store)

    private fun created(result: DatasetSnapshotCreateResult): DatasetSnapshot {
        assertTrue("Expected snapshot creation but received $result", result is DatasetSnapshotCreateResult.CREATED)
        return (result as DatasetSnapshotCreateResult.CREATED).snapshot
    }

    @Test
    fun createsOneProductSnapshotWithInclusiveCutoffAndEvidenceLineage() {
        val rows = listOf(
            powerRow("history-001", "2025-12-02T11:00:00Z"),
            powerRow("draw-001", "2026-12-01T11:00:00Z"),
            powerRow("draw-002", "2026-12-03T11:00:00Z"),
            powerRow("draw-future", "2026-12-05T11:00:00Z")
        )
        val reader = FakeReader(rows)
        val store = MemoryStore()
        val result = useCase(rows, reader, store).execute(
            CreateDatasetSnapshotRequest("POWER_6_55", cutoff)
        )
        val snapshot = created(result)

        assertEquals(LotteryDataPool.POWER_POOL.poolId, snapshot.poolId)
        assertEquals(3, snapshot.draws.size)
        assertEquals(listOf("history-001", "draw-001", "draw-002"), snapshot.draws.map { it.identity.drawId })
        assertTrue(snapshot.draws.all { !it.identity.drawAt.isAfter(cutoff) })
        assertEquals(rows.first().evidenceSha256BySource, snapshot.draws.first().evidenceRecordIdsBySource)
        assertEquals(LotteryDataPool.POWER_POOL.poolId, reader.requestedPoolId)
        assertEquals(
            java.time.LocalDate.of(2017, 8, 1)
                .atStartOfDay(java.time.ZoneId.of("Asia/Ho_Chi_Minh"))
                .toInstant().toEpochMilli(),
            reader.requestedFromEpochMs
        )
        assertEquals(cutoff.toEpochMilli(), reader.requestedToEpochMs)
        assertEquals(snapshot, store.read(snapshot.snapshotId))
    }

    @Test
    fun repeatedSnapshotRequestIsIdempotent() {
        val rows = listOf(
            powerRow("history-001", "2025-12-02T11:00:00Z"),
            powerRow("draw-001", "2026-12-01T11:00:00Z")
        )
        val reader = FakeReader(rows)
        val store = MemoryStore()
        val useCase = useCase(rows, reader, store)
        val request = CreateDatasetSnapshotRequest("POWER_6_55", cutoff)

        val first = useCase.execute(request) as DatasetSnapshotCreateResult.CREATED
        val second = useCase.execute(request) as DatasetSnapshotCreateResult.CREATED

        assertEquals(DatasetSnapshotWriteResult.INSERTED, first.persistence)
        assertEquals(DatasetSnapshotWriteResult.ALREADY_IDENTICAL, second.persistence)
        assertEquals(first.snapshot.snapshotId, second.snapshot.snapshotId)
    }

    @Test
    fun cutoffChangesSnapshotIdButNotHistoryFingerprintWhenDrawContentIsUnchanged() {
        val rows = listOf(
            powerRow("history-001", "2025-12-02T11:00:00Z"),
            powerRow("draw-001", "2026-12-01T11:00:00Z")
        )
        val useCase = useCase(rows)
        val first = created(useCase.execute(
            CreateDatasetSnapshotRequest("POWER_6_55", Instant.parse("2026-12-02T11:00:00Z"))
        ))
        val second = created(useCase.execute(
            CreateDatasetSnapshotRequest("POWER_6_55", cutoff)
        ))

        assertNotEquals(first.snapshotId, second.snapshotId)
        assertEquals(first.historyFingerprint, second.historyFingerprint)
    }


    @Test
    fun lottoTrainingSnapshotCombinesDayAndNightInOneStream() {
        val rows = listOf(
            lottoRow("lotto-day-history", "2025-12-01T06:00:00Z", "DAY_13"),
            lottoRow("lotto-night-history", "2025-12-01T14:00:00Z", "NIGHT_21"),
            lottoRow("lotto-day", "2026-12-01T06:00:00Z", "DAY_13"),
            lottoRow("lotto-night", "2026-12-01T14:00:00Z", "NIGHT_21")
        )
        val reader = FakeReader(rows)
        val store = MemoryStore()
        val useCase = useCase(rows, reader, store)

        val combined = created(useCase.execute(
            CreateDatasetSnapshotRequest("LOTTO_5_35", cutoff)
        ))
        val supervisor = LOTOSIGlobalSupervisor()
        val dayRoute = supervisor.route(
            combined.draws.last { it.identity.drawSlot == "DAY_13" }.identity
        )
        val nightRoute = supervisor.route(
            combined.draws.last { it.identity.drawSlot == "NIGHT_21" }.identity
        )
        assertEquals(LOTOSIGlobalSupervisor.LOTTO_MANAGER, dayRoute?.managerId)
        assertEquals(dayRoute?.managerId, nightRoute?.managerId)
        assertEquals(dayRoute?.modelId, nightRoute?.modelId)
        assertEquals("DAY_13", dayRoute?.drawSlot)
        assertEquals("NIGHT_21", nightRoute?.drawSlot)

        assertEquals(null, reader.requestedDrawSlot)
        assertEquals(DatasetSnapshotScope.ALL_SESSIONS, combined.drawSlot)
        assertEquals(
            listOf("lotto-day-history", "lotto-night-history", "lotto-day", "lotto-night"),
            combined.draws.map { it.identity.drawId }
        )
        assertEquals(
            setOf("DAY_13", "NIGHT_21"),
            combined.draws.map { it.identity.drawSlot }.toSet()
        )
        assertEquals(null, DatasetSnapshotCodec.validate(combined))

        val explicitDayOnly = useCase.execute(
            CreateDatasetSnapshotRequest("LOTTO_5_35", cutoff, "DAY_13")
        )
        val explicitNightOnly = useCase.execute(
            CreateDatasetSnapshotRequest("LOTTO_5_35", cutoff, "NIGHT_21")
        )
        assertTrue(explicitDayOnly is DatasetSnapshotCreateResult.REJECTED)
        assertTrue(explicitNightOnly is DatasetSnapshotCreateResult.REJECTED)
    }

    @Test
    fun shortHistoryIsRejectedBeforeDatasetSnapshotPersistence() {
        val rows = listOf(powerRow("recent-only", "2026-12-03T11:00:00Z"))
        val store = MemoryStore()
        val result = useCase(rows, FakeReader(rows), store).execute(
            CreateDatasetSnapshotRequest("POWER_6_55", cutoff)
        )

        assertTrue(result is DatasetSnapshotCreateResult.REJECTED)
        assertTrue((result as DatasetSnapshotCreateResult.REJECTED).reason.contains("365"))
        assertTrue(store.allSnapshots().isEmpty())
    }

    @Test
    fun lottoSharedSnapshotRequires180DayCoverageForBothSessions() {
        val bothSessions = listOf(
            lottoRow("day-history", "2026-06-07T06:00:00Z", "DAY_13"),
            lottoRow("day-latest", "2026-12-01T06:00:00Z", "DAY_13"),
            lottoRow("night-recent", "2026-12-03T14:00:00Z", "NIGHT_21")
        )
        val store = MemoryStore()
        val result = useCase(bothSessions, FakeReader(bothSessions), store).execute(
            CreateDatasetSnapshotRequest("LOTTO_5_35", cutoff)
        )

        assertTrue("Both draw sessions with 180-day coverage should be admitted: $result",
            result is DatasetSnapshotCreateResult.CREATED)
        val snapshot = (result as DatasetSnapshotCreateResult.CREATED).snapshot
        assertEquals(DatasetSnapshotScope.ALL_SESSIONS, snapshot.drawSlot)
        assertEquals(
            setOf("DAY_13", "NIGHT_21"),
            snapshot.draws.map { it.identity.drawSlot }.toSet()
        )
        val decision = TrainingHistoryWindowPolicy.evaluate(snapshot)
        assertEquals(180L, decision.minimumHistoryDays)
        assertEquals(180L, decision.observedHistoryDays)
        assertEquals(mapOf("DAY_13" to 180L, "NIGHT_21" to 1L), decision.historyDaysBySessionSlot)
        assertEquals(mapOf("DAY_13" to 2, "NIGHT_21" to 1), decision.drawCountBySessionSlot)
        assertTrue(
            "One combined 180-day stream should not impose an independent history duration on each session.",
            decision.eligible
        )
        assertEquals(1, store.allSnapshots().size)

        val dayOnly = listOf(
            lottoRow("day-only-history", "2026-06-07T06:00:00Z", "DAY_13"),
            lottoRow("day-only-latest", "2026-12-01T06:00:00Z", "DAY_13")
        )
        val dayOnlyStore = MemoryStore()
        val dayOnlyResult = useCase(dayOnly, FakeReader(dayOnly), dayOnlyStore).execute(
            CreateDatasetSnapshotRequest("LOTTO_5_35", cutoff)
        )
        assertTrue("A missing NIGHT_21 stream must block the snapshot: $dayOnlyResult",
            dayOnlyResult is DatasetSnapshotCreateResult.REJECTED)
        assertTrue(
            (dayOnlyResult as DatasetSnapshotCreateResult.REJECTED).reason.contains("NIGHT_21")
        )
        assertTrue(dayOnlyStore.allSnapshots().isEmpty())
    }

    @Test
    fun lottoSnapshotRejectsAnyCanonicalSessionThatCannotBeRoutedByGlobalSupervisor() {
        val validDay = lottoRow("lotto-day", "2026-12-01T06:00:00Z", "DAY_13")
        val validNight = lottoRow("lotto-night", "2026-12-01T14:00:00Z", "NIGHT_21")
        val invalidSlot = lottoRow("lotto-invalid-slot", "2026-12-02T06:00:00Z", "EVENING")
        val rows = listOf(validDay, validNight, invalidSlot)
        val store = MemoryStore()
        val result = useCase(
            rows = rows,
            reader = FakeReader(rows),
            store = store
        ).execute(CreateDatasetSnapshotRequest("LOTTO_5_35", cutoff))

        assertTrue(
            "A canonical draw with an unregistered slot must be rejected by the global supervisor: $result",
            result is DatasetSnapshotCreateResult.REJECTED
        )
        assertTrue(store.allSnapshots().isEmpty())
    }

    @Test
    fun lottoTrainingScopeDoesNotDependOnTheTargetSession() {
        assertEquals(
            DatasetSnapshotScope.ALL_SESSIONS,
            DatasetSnapshotScope.trainingScope("LOTTO_5_35", "DAY_13")
        )
        assertEquals(
            DatasetSnapshotScope.ALL_SESSIONS,
            DatasetSnapshotScope.trainingScope("LOTTO_5_35", "NIGHT_21")
        )
        assertEquals("EVENING", DatasetSnapshotScope.trainingScope("MEGA_6_45", "EVENING"))
        assertEquals(null, DatasetSnapshotScope.trainingScope("LOTTO_5_35", "UNKNOWN"))
    }

    @Test
    fun readerReturningFutureDrawFailsClosed() {
        val rows = listOf(powerRow("draw-future", "2026-12-05T11:00:00Z"))
        val reader = FakeReader(rows, respectFilters = false)
        val result = useCase(rows, reader).execute(
            CreateDatasetSnapshotRequest("POWER_6_55", cutoff)
        )
        assertTrue(result is DatasetSnapshotCreateResult.REJECTED)
    }

    @Test
    fun unknownProductAndEmptyHistoryAreRejected() {
        val rows = emptyList<CanonicalDrawHistoryRecord>()
        val useCase = useCase(rows)

        assertTrue(useCase.execute(CreateDatasetSnapshotRequest("3D_PLUS", cutoff))
            is DatasetSnapshotCreateResult.REJECTED)
        assertTrue(useCase.execute(CreateDatasetSnapshotRequest("POWER_6_55", cutoff))
            is DatasetSnapshotCreateResult.REJECTED)
    }

    @Test
    fun missingEvidenceAndCrossProductRowsCannotEnterSnapshot() {
        val row = powerRow("missing-evidence", "2026-12-01T11:00:00Z")
        val missingStore = object : SourceEvidenceStore {
            override fun append(record: StoredSourceEvidence): String = error("Not used")
            override fun read(recordId: String): StoredSourceEvidence? = null
            override fun listRecordIds(): List<String> = emptyList()
        }
        val missing = useCase(
            rows = listOf(row),
            evidenceStore = missingStore
        ).execute(CreateDatasetSnapshotRequest("POWER_6_55", cutoff))
        assertTrue(missing is DatasetSnapshotCreateResult.REJECTED)

        val otherProduct = row.copy(
            identity = DrawIdentity(
                "MEGA_6_45",
                "wrong-product",
                row.identity.drawAt,
                "EVENING"
            ),
            payload = LotteryResultPayload.NumberDraw(
                "MEGA_6_45",
                listOf("1", "2", "3", "4", "5", "6")
            )
        )
        val crossProduct = useCase(listOf(otherProduct)).execute(
            CreateDatasetSnapshotRequest("POWER_6_55", cutoff)
        )
        assertTrue(crossProduct is DatasetSnapshotCreateResult.REJECTED)
    }

    @Test
    fun evidenceIdentityAndRawDigestAreRecheckedBeforeSnapshot() {
        val row = powerRow("evidence-tamper", "2026-12-01T11:00:00Z")
        val goodStore = MemoryEvidenceStore(listOf(row))
        val mismatchedStore = object : SourceEvidenceStore {
            override fun append(record: StoredSourceEvidence): String = error("Not used")
            override fun listRecordIds(): List<String> = emptyList()
            override fun read(recordId: String): StoredSourceEvidence? {
                val record = goodStore.read(recordId) ?: return null
                return record.copy(rawEvidence = record.rawEvidence + byteArrayOf(0x01))
            }
        }
        val result = useCase(
            rows = listOf(row),
            evidenceStore = mismatchedStore
        ).execute(CreateDatasetSnapshotRequest("POWER_6_55", cutoff))
        assertTrue(result is DatasetSnapshotCreateResult.REJECTED)
    }

    @Test
    fun snapshotCodecRejectsUnsortedDuplicateAndSubMillisecondCutoffs() {
        val first = powerRow("draw-001", "2026-12-01T11:00:00Z")
        val second = powerRow("draw-002", "2026-12-02T11:00:00Z")
        val toSnapshotDraw = { row: CanonicalDrawHistoryRecord ->
            DatasetSnapshotDraw(row.identity, row.payload, row.evidenceSha256BySource)
        }

        assertFalse(runCatching {
            DatasetSnapshotCodec.create(
                "POWER_6_55",
                LotteryDataPool.POWER_POOL.poolId,
                "EVENING",
                cutoff,
                listOf(toSnapshotDraw(second), toSnapshotDraw(first))
            )
        }.isSuccess)
        assertFalse(runCatching {
            DatasetSnapshotCodec.create(
                "POWER_6_55",
                LotteryDataPool.POWER_POOL.poolId,
                "EVENING",
                cutoff,
                listOf(toSnapshotDraw(first), toSnapshotDraw(first))
            )
        }.isSuccess)
        assertFalse(runCatching {
            DatasetSnapshotCodec.create(
                "POWER_6_55",
                LotteryDataPool.POWER_POOL.poolId,
                "EVENING",
                cutoff.plusNanos(1),
                listOf(toSnapshotDraw(first))
            )
        }.isSuccess)
    }

    @Test
    fun evidenceRetrievedAfterSnapshotCutoffIsRejected() {
        val row = powerRow("late-evidence", "2026-12-01T11:00:00Z")
        val lateEvidence = MemoryEvidenceStore(
            listOf(row),
            retrievalOffsetSeconds = 5L * 24L * 60L * 60L
        )
        val result = useCase(
            rows = listOf(row),
            evidenceStore = lateEvidence
        ).execute(CreateDatasetSnapshotRequest("POWER_6_55", cutoff))

        assertTrue(
            "Evidence retrieved after the snapshot cutoff must not enter a historical snapshot: $result",
            result is DatasetSnapshotCreateResult.REJECTED
        )
    }

    @Test
    fun evidenceRetrievedExactlyAtSnapshotCutoffIsAllowed() {
        val history = powerRow("history-cutoff", "2025-12-02T11:00:00Z")
        val row = powerRow("cutoff-evidence", "2026-12-01T11:00:00Z")
        val atCutoff = MemoryEvidenceStore(
            listOf(history, row),
            retrievalOffsetSeconds = 3L * 24L * 60L * 60L
        )
        val result = useCase(
            rows = listOf(history, row),
            evidenceStore = atCutoff
        ).execute(CreateDatasetSnapshotRequest("POWER_6_55", cutoff))

        assertTrue(
            "Evidence retrieved exactly at the inclusive cutoff should be accepted: $result",
            result is DatasetSnapshotCreateResult.CREATED
        )
    }

}
