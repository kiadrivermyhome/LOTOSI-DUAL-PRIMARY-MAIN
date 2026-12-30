package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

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

    private fun completeLottoHistory(
        cutoffDate: LocalDate,
        missingSlot: String? = null,
        missingDate: LocalDate? = null
    ): List<CanonicalDrawHistoryRecord> = buildList {
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val firstDate = cutoffDate.minusDays(60L)
        var sequence = 0
        repeat(91) { offset ->
            // Irregular dates are provenance only. IDs advance by one per draw
            // across DAY_13 and NIGHT_21 and remain the only sequence anchor.
            val date = cutoffDate.minusDays((((offset * 7) % 60) + 1).toLong())
            for (slotId in listOf("DAY_13", "NIGHT_21")) {
                val drawId = (1041 + sequence++).toString().padStart(5, '0')
                if (slotId == missingSlot && date == missingDate) continue
                val slot = LotteryProduct.LOTTO_5_35.drawSlots.single { it.slotId == slotId }
                val drawAt = date.atTime(slot.windowStart).atZone(zone).toInstant()
                add(lottoRow(drawId, drawAt.toString(), slotId))
            }
        }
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

    private fun completePowerHistory(@Suppress("UNUSED_PARAMETER") cutoffAt: Instant = cutoff): List<CanonicalDrawHistoryRecord> {
        // Fixed input contract: exactly 161 consecutive natural Draw IDs.
        // Calendar gaps are metadata only.
        return (0 until 161).map { index ->
            val offsetDays = if (index == 160) 0L else (160 - index) * 2L + (index % 4).toLong()
            val date = LocalDate.of(2026, 12, 3).minusDays(offsetDays)
            powerRow(
                id = (1430 + index).toString().padStart(5, '0'),
                at = "${date}T11:00:00Z"
            )
        }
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
    fun createsOneProductSnapshotWithInclusiveEvidenceAsOfAndNaturalIDOrder() {
        val rows = completePowerHistory()
        val reader = FakeReader(rows)
        val store = MemoryStore()
        val result = useCase(rows, reader, store).execute(
            CreateDatasetSnapshotRequest("POWER_6_55", cutoff)
        )
        val snapshot = created(result)

        assertEquals(LotteryDataPool.POWER_POOL.poolId, snapshot.poolId)
        val expectedIds = rows.map { it.identity.drawId }
            .sortedWith(DrawIdSequenceAuditor::compareNaturalDrawIds)
        assertEquals(rows.size, snapshot.draws.size)
        assertEquals(expectedIds, snapshot.draws.map { it.identity.drawId })
        assertEquals(rows.first().evidenceSha256BySource, snapshot.draws.first().evidenceRecordIdsBySource)
        assertEquals(LotteryDataPool.POWER_POOL.poolId, reader.requestedPoolId)
        assertEquals("Snapshot query has no date-based lower boundary.", null, reader.requestedFromEpochMs)
        assertEquals("Snapshot query has no date-based upper boundary.", null, reader.requestedToEpochMs)
        assertEquals(snapshot, store.read(snapshot.snapshotId))
    }

    @Test
    fun trainingSnapshotRejectsResultQuorumThatHasOnlyOneMetadataSource() {
        val cutoffDate = cutoff.atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate()
        val rows = completeLottoHistory(cutoffDate).map { row ->
            val id = row.identity.drawId
            row.copy(
                evidenceSha256BySource = mapOf(
                    PrimarySource.XSKT_COM_VN.name to sha256("XSKT:$id".toByteArray()),
                    PrimarySource.VIETVUDANH_GITHUB.name to sha256("VIETVUDANH:$id".toByteArray())
                )
            )
        }
        val store = MemoryStore()
        val result = useCase(rows = rows, store = store).execute(
            CreateDatasetSnapshotRequest("LOTTO_5_35", cutoff)
        )

        assertTrue(result is DatasetSnapshotCreateResult.REJECTED)
        assertTrue((result as DatasetSnapshotCreateResult.REJECTED).reason.contains("date/session metadata"))
        assertTrue(store.allSnapshots().isEmpty())
    }

    @Test
    fun snapshotUsesIndependentMetadataQuorumWithoutRejectingResultVoterMetadataDissent() {
        val rows = completePowerHistory().map { row ->
            val id = row.identity.drawId
            row.copy(evidenceSha256BySource = mapOf(
                PrimarySource.XSKT_COM_VN.name to sha256("XSKT:$id".toByteArray()),
                PrimarySource.MINH_CHINH.name to sha256("MINH_CHINH:$id".toByteArray()),
                PrimarySource.MINH_NGOC_NET_VN.name to sha256("MINH_NGOC:$id".toByteArray())
            ))
        }
        val baseStore = MemoryEvidenceStore(rows)
        val store = object : SourceEvidenceStore {
            override fun append(record: StoredSourceEvidence): String = error("Not used")
            override fun listRecordIds(): List<String> = baseStore.listRecordIds()
            override fun read(recordId: String): StoredSourceEvidence? {
                val record = baseStore.read(recordId) ?: return null
                return if (record.observation.source == PrimarySource.MINH_NGOC_NET_VN) {
                    record.copy(observation = record.observation.copy(
                        identity = record.observation.identity.copy(
                            drawAt = record.observation.identity.drawAt.plusSeconds(86_400)
                        )
                    ))
                } else record
            }
        }
        val result = useCase(rows = rows, evidenceStore = store).execute(
            CreateDatasetSnapshotRequest("POWER_6_55", cutoff)
        )
        assertTrue("Two independent metadata sources should admit the snapshot: $result",
            result is DatasetSnapshotCreateResult.CREATED)
    }
    @Test
    fun snapshotTrainingSelectionRebindsUnpaddedCanonicalRowsToCanonicalMãKỳWindow() {
        val rawRows = completePowerHistory().map { row ->
            row.copy(
                identity = row.identity.copy(
                    drawId = row.identity.drawId.toInt().toString()
                )
            )
        }
        val reader = FakeReader(rawRows)
        val result = useCase(
            rows = rawRows,
            reader = reader
        ).execute(CreateDatasetSnapshotRequest("POWER_6_55", cutoff))

        assertTrue("Unpadded provider mã kỳ must resolve to one canonical training window: $result",
            result is DatasetSnapshotCreateResult.CREATED)
        val snapshot = (result as DatasetSnapshotCreateResult.CREATED).snapshot
        assertEquals(161, snapshot.draws.size)
        assertEquals("01430", snapshot.draws.first().identity.drawId)
        assertEquals("01590", snapshot.draws.last().identity.drawId)
        assertTrue(snapshot.draws.all {
            it.identity.drawId == it.identity.officialDrawCode
        })
        assertEquals(null, DatasetSnapshotCodec.validate(snapshot))
    }

    @Test
    fun throughDrawIdSelectsSnapshotBoundaryEvenWhenSourceTimestampsAreOutOfOrder() {
        val rows = (0 until 161).map { index ->
            val drawAt = when (index) {
                0 -> "2026-12-03T10:00:00Z"
                1 -> "2026-12-01T10:00:00Z"
                else -> LocalDate.of(2026, 1, 1).plusDays(index.toLong())
                    .toString() + "T10:00:00Z"
            }
            powerRow((1430 + index).toString().padStart(5, '0'), drawAt)
        }
        val store = MemoryStore()
        val snapshot = created(
            useCase(rows, FakeReader(rows), store).execute(
                CreateDatasetSnapshotRequest(
                    productId = "POWER_6_55",
                    cutoffAt = cutoff,
                    throughDrawId = "01590"
                )
            )
        )

        assertEquals(161, snapshot.draws.size)
        assertEquals("01430", snapshot.draws.first().identity.drawId)
        assertEquals("01590", snapshot.draws.last().identity.drawId)
        assertTrue(snapshot.draws.first().identity.drawAt.isAfter(snapshot.draws.last().identity.drawAt))
    }

    @Test
    fun repeatedSnapshotRequestIsIdempotent() {
        val rows = completePowerHistory()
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
        val rows = completePowerHistory()
        val useCase = useCase(rows)
        val first = created(useCase.execute(
            CreateDatasetSnapshotRequest("POWER_6_55", cutoff)
        ))
        val second = created(useCase.execute(
            CreateDatasetSnapshotRequest("POWER_6_55", Instant.parse("2026-12-04T11:01:00Z"))
        ))

        assertNotEquals(first.snapshotId, second.snapshotId)
        assertEquals(first.historyFingerprint, second.historyFingerprint)
    }


    @Test
    fun lottoTrainingSnapshotCombinesBothSessionsInOneNaturalIDStream() {
        val lottoCutoff = Instant.parse("2026-12-04T15:00:00Z")
        val cutoffDate = lottoCutoff.atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate()
        val rows = completeLottoHistory(cutoffDate)
        assertEquals(182, rows.size)

        val reader = FakeReader(rows)
        val store = MemoryStore()
        val useCase = useCase(rows, reader, store)

        val combined = created(useCase.execute(
            CreateDatasetSnapshotRequest("LOTTO_5_35", lottoCutoff)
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
        assertEquals(161, combined.draws.size)
        assertEquals(
            listOf("NIGHT_21", "DAY_13"),
            combined.draws.take(2).map { it.identity.drawSlot }
        )
        assertEquals(
            listOf("DAY_13", "NIGHT_21"),
            combined.draws.takeLast(2).map { it.identity.drawSlot }
        )
        assertEquals(
            setOf("DAY_13", "NIGHT_21"),
            combined.draws.map { it.identity.drawSlot }.toSet()
        )
        assertEquals(null, DatasetSnapshotCodec.validate(combined))

        val decision = TrainingHistoryWindowPolicy.evaluate(combined)
        assertTrue(decision.reason, decision.eligible)
        assertEquals(161, decision.observedDrawCount)
        assertEquals("01062", decision.firstDrawId)
        assertEquals("01222", decision.lastDrawId)
        assertEquals(0L, decision.missingDrawIdCount)

        val explicitDayOnly = useCase.execute(
            CreateDatasetSnapshotRequest("LOTTO_5_35", lottoCutoff, "DAY_13")
        )
        val explicitNightOnly = useCase.execute(
            CreateDatasetSnapshotRequest("LOTTO_5_35", lottoCutoff, "NIGHT_21")
        )
        assertTrue(explicitDayOnly is DatasetSnapshotCreateResult.REJECTED)
        assertTrue(explicitNightOnly is DatasetSnapshotCreateResult.REJECTED)
    }

    @Test
    fun missingNaturalDrawIDBlocksSnapshotBeforePersistenceWhen161WindowIsNotComplete() {
        val rows = listOf(
            powerRow("01430", "2026-12-02T11:00:00Z"),
            powerRow("01432", "2026-12-03T11:00:00Z")
        )
        val store = MemoryStore()
        val result = useCase(rows, FakeReader(rows), store).execute(
            CreateDatasetSnapshotRequest("POWER_6_55", cutoff)
        )

        assertTrue("Canonical snapshot must require exactly 161 consecutive TRUE IDs: $result",
            result is DatasetSnapshotCreateResult.REJECTED)
        assertTrue((result as DatasetSnapshotCreateResult.REJECTED).reason.contains("161"))
        assertTrue(store.allSnapshots().isEmpty())
    }

    @Test
    fun lottoSharedSnapshotUsesLatestContiguousSuffixAcrossBothSessions() {
        val lottoCutoff = Instant.parse("2026-12-04T15:00:00Z")
        val cutoffDate = lottoCutoff.atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate()
        val bothSessions = completeLottoHistory(cutoffDate)
        val store = MemoryStore()
        val result = useCase(bothSessions, FakeReader(bothSessions), store).execute(
            CreateDatasetSnapshotRequest("LOTTO_5_35", lottoCutoff)
        )

        assertTrue("A complete natural-ID stream across both sessions should be admitted: $result",
            result is DatasetSnapshotCreateResult.CREATED)
        val snapshot = (result as DatasetSnapshotCreateResult.CREATED).snapshot
        assertEquals(DatasetSnapshotScope.ALL_SESSIONS, snapshot.drawSlot)
        assertEquals(161, snapshot.draws.size)
        val decision = TrainingHistoryWindowPolicy.evaluate(snapshot)
        assertTrue(decision.reason, decision.eligible)
        assertEquals(161, decision.observedDrawCount)
        assertEquals(0L, decision.missingDrawIdCount)
        assertEquals("01062", decision.firstDrawId)
        assertEquals("01222", decision.lastDrawId)
        assertEquals(1, store.allSnapshots().size)

        val missingNightDate = cutoffDate.minusDays(30L)
        val missingNight = completeLottoHistory(
            cutoffDate = cutoffDate,
            missingSlot = "NIGHT_21",
            missingDate = missingNightDate
        )
        val missingNightStore = MemoryStore()
        val missingNightResult = useCase(
            missingNight,
            FakeReader(missingNight),
            missingNightStore
        ).execute(CreateDatasetSnapshotRequest("LOTTO_5_35", lottoCutoff))
        assertTrue("A missing session ID inside the latest 161-draw window must block Canonical snapshot: $missingNightResult",
            missingNightResult is DatasetSnapshotCreateResult.REJECTED)
        assertTrue(
            (missingNightResult as DatasetSnapshotCreateResult.REJECTED).reason.contains("161")
        )
        assertTrue(missingNightStore.allSnapshots().isEmpty())
    }

    @Test
    fun lottoSnapshotRejectsAnyCanonicalSessionThatCannotBeRoutedByGlobalSupervisor() {
        val validDay = lottoRow("01041", "2026-12-01T06:00:00Z", "DAY_13")
        val validNight = lottoRow("01042", "2026-12-01T14:00:00Z", "NIGHT_21")
        val invalidSlot = lottoRow("01043", "2026-12-02T06:00:00Z", "EVENING")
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
    fun evidenceRetrievedAfterSnapshotAsOfIsRejectedForANaturalDrawId() {
        val rows = completePowerHistory()
        val reader = FakeReader(rows, respectFilters = false)
        val result = useCase(
            rows = rows,
            reader = reader,
            evidenceStore = MemoryEvidenceStore(rows, retrievalOffsetSeconds = 25L * 60L * 60L)
        ).execute(CreateDatasetSnapshotRequest("POWER_6_55", cutoff))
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
        val rows = completePowerHistory()
        val row = rows.first()
        val missingStore = object : SourceEvidenceStore {
            override fun append(record: StoredSourceEvidence): String = error("Not used")
            override fun read(recordId: String): StoredSourceEvidence? = null
            override fun listRecordIds(): List<String> = emptyList()
        }
        val missing = useCase(
            rows = rows,
            evidenceStore = missingStore
        ).execute(CreateDatasetSnapshotRequest("POWER_6_55", cutoff))
        assertTrue(missing is DatasetSnapshotCreateResult.REJECTED)

        val otherProduct = row.copy(
            identity = DrawIdentity(
                "MEGA_6_45",
                "02000",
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
        val rows = completePowerHistory()
        val row = rows.first()
        val goodStore = MemoryEvidenceStore(rows)
        val mismatchedStore = object : SourceEvidenceStore {
            override fun append(record: StoredSourceEvidence): String = error("Not used")
            override fun listRecordIds(): List<String> = emptyList()
            override fun read(recordId: String): StoredSourceEvidence? {
                val record = goodStore.read(recordId) ?: return null
                return record.copy(rawEvidence = record.rawEvidence + byteArrayOf(0x01))
            }
        }
        val result = useCase(
            rows = rows,
            evidenceStore = mismatchedStore
        ).execute(CreateDatasetSnapshotRequest("POWER_6_55", cutoff))
        assertTrue(result is DatasetSnapshotCreateResult.REJECTED)
    }

    @Test
    fun newTrainingSnapshotStoresOfficialDrawIdAsCanonicalFiveDigitMãKỳ() {
        val snapshot = DatasetSnapshotCodec.create(
            productId = "POWER_6_55",
            poolId = LotteryDataPool.POWER_POOL.poolId,
            drawSlot = "EVENING",
            cutoffAt = cutoff,
            draws = listOf(
                DatasetSnapshotDraw(
                    identity = DrawIdentity(
                        "POWER_6_55", "#1437",
                        Instant.parse("2026-12-03T11:00:00Z"), "EVENING"
                    ),
                    payload = LotteryResultPayload.NumberDraw(
                        "POWER_6_55", listOf("1", "2", "3", "4", "5", "6"), "30"
                    ),
                    evidenceRecordIdsBySource = mapOf(
                        PrimarySource.XSKT_COM_VN.name to sha256("XSKT:1437".toByteArray()),
                        PrimarySource.MINH_CHINH.name to sha256("MINH_CHINH:1437".toByteArray())
                    )
                )
            )
        )

        assertEquals("01437", snapshot.draws.single().identity.drawId)
        assertEquals("#01437", snapshot.draws.single().identity.officialDrawIdLabel)
        assertEquals(snapshot, DatasetSnapshotCodec.decode(DatasetSnapshotCodec.encode(snapshot)))
    }

    @Test
    fun snapshotCodecRoundTripsEvidenceFromAllFourActivePrimarySources() {
        val row = powerRow("01430", "2026-12-03T11:00:00Z")
        val evidence = mapOf(
            PrimarySource.XSKT_COM_VN.name to sha256("XSKT".toByteArray()),
            PrimarySource.MINH_CHINH.name to sha256("MINH_CHINH".toByteArray()),
            PrimarySource.MINH_NGOC_NET_VN.name to sha256("MINH_NGOC".toByteArray()),
            PrimarySource.VIETVUDANH_GITHUB.name to sha256("VIETVUDANH".toByteArray())
        )
        val snapshot = DatasetSnapshotCodec.create(
            productId = "POWER_6_55",
            poolId = LotteryDataPool.POWER_POOL.poolId,
            drawSlot = "EVENING",
            cutoffAt = cutoff,
            draws = listOf(DatasetSnapshotDraw(row.identity, row.payload, evidence))
        )

        val decoded = DatasetSnapshotCodec.decode(DatasetSnapshotCodec.encode(snapshot))

        assertEquals(4, decoded.draws.single().evidenceRecordIdsBySource.size)
        assertEquals(evidence, decoded.draws.single().evidenceRecordIdsBySource)
    }

    @Test
    fun snapshotCodecRejectsUnsortedDuplicateAndSubMillisecondCutoffs() {
        val first = powerRow("01430", "2026-12-01T11:00:00Z")
        val second = powerRow("01431", "2026-12-02T11:00:00Z")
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
        val rows = completePowerHistory()
        val lateEvidence = MemoryEvidenceStore(
            rows,
            retrievalOffsetSeconds = 5L * 24L * 60L * 60L
        )
        val result = useCase(
            rows = rows,
            evidenceStore = lateEvidence
        ).execute(CreateDatasetSnapshotRequest("POWER_6_55", cutoff))

        assertTrue(
            "Evidence retrieved after the snapshot cutoff must not enter a historical snapshot: $result",
            result is DatasetSnapshotCreateResult.REJECTED
        )
    }

    @Test
    fun evidenceRetrievedExactlyAtSnapshotCutoffIsAllowed() {
        val rows = completePowerHistory()
        val atCutoff = MemoryEvidenceStore(
            rows,
            retrievalOffsetSeconds = 24L * 60L * 60L
        )
        val result = useCase(
            rows = rows,
            evidenceStore = atCutoff
        ).execute(CreateDatasetSnapshotRequest("POWER_6_55", cutoff))

        assertTrue(
            "Evidence retrieved exactly at the inclusive cutoff should be accepted: $result",
            result is DatasetSnapshotCreateResult.CREATED
        )
    }

}
