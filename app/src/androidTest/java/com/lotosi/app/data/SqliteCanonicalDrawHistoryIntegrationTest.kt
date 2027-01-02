package com.lotosi.app.data

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lotosi.app.domain.AbcOverlapGroup
import com.lotosi.app.domain.CanonicalPoolHistoryQuery
import com.lotosi.app.domain.CanonicalPoolHistoryQueryResult
import com.lotosi.app.domain.CreateVerifiedPoolRecordUseCase
import com.lotosi.app.domain.CreateDatasetSnapshotRequest
import com.lotosi.app.domain.CreateDatasetSnapshotUseCase
import com.lotosi.app.domain.DatasetSnapshotCreateResult
import com.lotosi.app.domain.DatasetSnapshotScope
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.EvaluateStoredTrainingAdmissionUseCase
import com.lotosi.app.domain.LotteryDataPool
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.TrainingHistoryWindowPolicy
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.PoolRecordCreationResult
import com.lotosi.app.domain.ReadCanonicalPoolHistoryUseCase
import com.lotosi.app.domain.SourceObservation
import com.lotosi.app.domain.StoredSourceEvidence
import com.lotosi.app.domain.StoredTrainingAdmissionRequest
import com.lotosi.app.domain.TwoOfThreeVerifier
import com.lotosi.app.domain.VerifiedPoolRecord
import com.lotosi.app.domain.VerificationStatus
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the Android SQLite implementation against a real isolated database.
 * Fixtures pass through the production evidence-admission gate before persistence;
 * no network source or neural trainer is invoked.
 */
@RunWith(AndroidJUnit4::class)
class SqliteCanonicalDrawHistoryIntegrationTest {
    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private lateinit var repository: SqliteCanonicalDrawHistoryRepository
    private lateinit var evidenceStore: FileImmutableEvidenceRepository
    private lateinit var evidenceDirectory: File

    private val agreeingSources = setOf(
        PrimarySource.XSKT_COM_VN,
        PrimarySource.MINH_CHINH
    )

    @Before
    fun setUp() {
        context.deleteDatabase(DATABASE_NAME)
        repository = SqliteCanonicalDrawHistoryRepository(context)
        evidenceDirectory = File(context.cacheDir, "lotosi-sqlite-integration-${System.nanoTime()}")
        evidenceStore = FileImmutableEvidenceRepository(evidenceDirectory)
    }

    @After
    fun tearDown() {
        repository.close()
        context.deleteDatabase(DATABASE_NAME)
        evidenceDirectory.deleteRecursively()
    }

    @Test
    fun versionThreeMigrationMovesUniqueDrawIdsAndPreservesAmbiguousLegacyRows() {
        repository.close()
        context.deleteDatabase(DATABASE_NAME)
        val file = context.getDatabasePath(DATABASE_NAME)
        file.parentFile?.mkdirs()
        val legacy = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            legacy.execSQL("PRAGMA foreign_keys=ON")
            legacy.execSQL("""CREATE TABLE canonical_draws (
                product_id TEXT NOT NULL, draw_id TEXT NOT NULL, draw_at_epoch_ms INTEGER NOT NULL,
                draw_slot TEXT NOT NULL, pool_id TEXT NOT NULL, payload_kind TEXT NOT NULL,
                payload_data TEXT NOT NULL, verification_status TEXT NOT NULL, saved_at_epoch_ms INTEGER,
                PRIMARY KEY (product_id, draw_id, draw_at_epoch_ms, draw_slot))""")
            legacy.execSQL("""CREATE TABLE canonical_draw_evidence (
                product_id TEXT NOT NULL, draw_id TEXT NOT NULL, draw_at_epoch_ms INTEGER NOT NULL,
                draw_slot TEXT NOT NULL, source_id TEXT NOT NULL, evidence_sha256 TEXT NOT NULL,
                PRIMARY KEY (product_id, draw_id, draw_at_epoch_ms, draw_slot, source_id),
                FOREIGN KEY (product_id, draw_id, draw_at_epoch_ms, draw_slot)
                REFERENCES canonical_draws(product_id, draw_id, draw_at_epoch_ms, draw_slot) ON DELETE RESTRICT)""")
            val payload = "{\"mainNumbers\":[\"1\",\"2\",\"3\",\"4\",\"5\",\"6\"],\"specialNumber\":null}"
            val digest = "a".repeat(64)
            val rows = listOf(
                Triple("00001", 1_700_000_000_000L, "EVENING"),
                Triple("00002", 1_700_000_100_000L, "EVENING"),
                Triple("00002", 1_700_000_200_000L, "EVENING")
            )
            rows.forEach { (drawId, drawAt, slot) ->
                legacy.execSQL("INSERT INTO canonical_draws VALUES (?, ?, ?, ?, ?, ?, ?, 'TRUE', NULL)",
                    arrayOf("MEGA_6_45", drawId, drawAt, slot, "MEGA_POOL", "NUMBER_DRAW", payload))
                listOf("XSKT_COM_VN", "MINH_CHINH").forEach { source ->
                    legacy.execSQL("INSERT INTO canonical_draw_evidence VALUES (?, ?, ?, ?, ?, ?)",
                        arrayOf("MEGA_6_45", drawId, drawAt, slot, source, digest))
                }
            }
            legacy.execSQL("""
                CREATE TABLE source_reconciliation_audits (
                    attempt_id TEXT PRIMARY KEY NOT NULL,
                    product_id TEXT NOT NULL,
                    draw_id TEXT NOT NULL,
                    draw_at_epoch_ms INTEGER NOT NULL,
                    draw_slot TEXT NOT NULL,
                    evaluated_at_iso TEXT NOT NULL,
                    verification_status TEXT,
                    training_eligible INTEGER NOT NULL CHECK (training_eligible IN (0, 1)),
                    agreeing_sources TEXT NOT NULL,
                    dissenting_sources TEXT NOT NULL,
                    unusable_sources TEXT NOT NULL,
                    verification_reason TEXT NOT NULL,
                    detail TEXT NOT NULL
                )
            """.trimIndent())
            legacy.execSQL("""
                CREATE TABLE source_reconciliation_source_audits (
                    attempt_id TEXT NOT NULL,
                    source_id TEXT NOT NULL,
                    outcome TEXT NOT NULL,
                    evidence_record_id TEXT,
                    normalized_result TEXT,
                    retrieved_at_iso TEXT,
                    parser_version TEXT,
                    raw_sha256 TEXT,
                    PRIMARY KEY (attempt_id, source_id),
                    FOREIGN KEY (attempt_id)
                        REFERENCES source_reconciliation_audits(attempt_id)
                        ON DELETE RESTRICT,
                    CHECK (evidence_record_id IS NULL OR length(evidence_record_id) = 64)
                )
            """.trimIndent())
            legacy.execSQL("PRAGMA user_version=3")
        } finally {
            legacy.close()
        }

        repository = SqliteCanonicalDrawHistoryRepository(context)
        val migrated = repository.readHistory(productId = "MEGA_6_45")
        assertEquals(1, migrated.size)
        assertEquals("00001", migrated.single().identity.drawId)
        val check = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            check.rawQuery("SELECT COUNT(*) FROM canonical_draws_legacy_v3 WHERE draw_id='00002'", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(2, cursor.getInt(0))
            }
            check.rawQuery("SELECT COUNT(*) FROM canonical_draw_evidence_legacy_v3 WHERE draw_id='00002'", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(4, cursor.getInt(0))
            }
            check.rawQuery("PRAGMA foreign_key_check", null).use { cursor -> assertTrue(!cursor.moveToFirst()) }
            check.rawQuery("PRAGMA user_version", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(5, cursor.getInt(0))
            }
            val auditNullability = mutableMapOf<String, Int>()
            check.rawQuery("PRAGMA table_info(source_reconciliation_audits)", null).use { cursor ->
                while (cursor.moveToNext()) auditNullability[cursor.getString(1)] = cursor.getInt(3)
            }
            assertEquals(0, auditNullability["draw_at_epoch_ms"])
            assertEquals(0, auditNullability["draw_slot"])
            check.execSQL(
                "INSERT INTO source_reconciliation_audits VALUES (?, ?, ?, NULL, NULL, ?, ?, 0, ?, ?, ?, ?, ?)",
                arrayOf("pending-no-metadata", "MEGA_6_45", "00123", "2026-12-01T12:00:00Z",
                    "PENDING", "", "", "XSKT_COM_VN", "metadata unresolved", "retained pending attempt")
            )
            check.execSQL(
                "INSERT INTO source_reconciliation_source_audits VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                arrayOf("pending-no-metadata", "XSKT_COM_VN", "CAPTURED", "c".repeat(64),
                    "1,2,3,4,5,6", "2026-12-01T11:59:00Z", "legacy-v1", "d".repeat(64))
            )
            check.rawQuery("PRAGMA foreign_key_check", null).use { cursor -> assertTrue(!cursor.moveToFirst()) }
        } finally {
            check.close()
        }
    }
    @Test
    fun canonicalHistorySurvivesRepositoryCloseAndReopen() {
        val record = numberRecord(
            "00001",
            listOf("1", "7", "13", "19", "25", "31")
        )
        assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(record))
        val before = repository.storageStats()
        assertEquals(1, before.recordCount)
        assertEquals(2, before.evidenceReferenceCount)
        assertEquals(0, before.auditAttemptCount)

        repository.close()
        repository = SqliteCanonicalDrawHistoryRepository(context)

        val rows = repository.readHistory(productId = "POWER_6_55", drawSlot = "EVENING")
        assertEquals(1, rows.size)
        assertEquals(record.identity, rows.single().identity)
        assertEquals(record.payload, rows.single().payload)
        val after = repository.storageStats()
        assertEquals(before.recordCount, after.recordCount)
        assertEquals(before.evidenceReferenceCount, after.evidenceReferenceCount)
        assertEquals(before.auditAttemptCount, after.auditAttemptCount)
    }

    @Test
    fun reconciliationAuditPersistsDissentingProviderEvidenceWithExactDrawLink() {
        val identity = identity("MEGA_6_45", "00002", "EVENING", "2026-12-02T11:00:00Z")
        val results = mapOf(
            PrimarySource.XSKT_COM_VN to "1,2,3,4,5,6",
            PrimarySource.MINH_CHINH to "1,2,3,4,5,6",
            PrimarySource.MINH_NGOC_NET_VN to "7,8,9,10,11,12"
        )
        val urls = mapOf(
            PrimarySource.XSKT_COM_VN to "https://xskt.com.vn/audit-fixture",
            PrimarySource.MINH_CHINH to "https://minhchinh.com/audit-fixture",
            PrimarySource.MINH_NGOC_NET_VN to "https://xosominhngoc.net.vn/audit-fixture"
        )
        val observations = linkedMapOf<PrimarySource, SourceObservation>()
        val evidenceIds = linkedMapOf<PrimarySource, String>()
        results.forEach { (source, normalized) ->
            val raw = "RECONCILIATION_AUDIT:$source:$normalized".toByteArray(Charsets.UTF_8)
            val observation = SourceObservation(
                source = source,
                identity = identity,
                normalizedResult = normalized,
                retrievedAt = identity.drawAt.plusSeconds(60),
                parserVersion = "sqlite-audit-test-v1",
                sha256 = sha256(raw)
            )
            observations[source] = observation
            evidenceIds[source] = evidenceStore.append(
                StoredSourceEvidence(observation, requireNotNull(urls[source]), raw)
            )
        }
        val verification = TwoOfThreeVerifier().verify(identity, observations.values.toList())
        val audit = SourceReconciliationAudit(
            attemptId = UUID.randomUUID().toString(),
            identity = identity,
            evaluatedAt = identity.drawAt.plusSeconds(120),
            verification = verification,
            sourceOutcomes = results.keys.associateWith { "CAPTURED" },
            evidenceRecordIdsBySource = evidenceIds,
            observationsBySource = observations,
            detail = verification.reason
        )

        assertEquals(audit.attemptId, repository.append(audit))
        val persisted = repository.readForIdentity(identity).single()
        assertEquals(audit, persisted)
        assertEquals(
            setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH),
            persisted.verification?.agreeingSources
        )
        assertEquals(
            setOf(PrimarySource.MINH_NGOC_NET_VN),
            persisted.verification?.dissentingSources
        )
        val dissentEvidenceId = requireNotNull(
            persisted.evidenceRecordIdsBySource[PrimarySource.MINH_NGOC_NET_VN]
        )
        assertNotNull(evidenceStore.read(dissentEvidenceId))
    }

    @Test
    fun readForIdentityReturnsAllAttemptsAcrossDateAndSessionMetadata() {
        val firstIdentity = identity("MEGA_6_45", "00123", "EVENING", "2026-12-03T11:00:00Z")
        val secondIdentity = identity("MEGA_6_45", "#00123", "LEGACY_SLOT", "2026-12-04T11:00:00Z")

        fun auditFor(drawIdentity: DrawIdentity, revision: String): SourceReconciliationAudit {
            val normalized = "1,2,3,4,5,6"
            val observations = agreeingSources.associateWith { source ->
                val raw = "NATURAL_ID_AUDIT:$source:$revision".toByteArray(Charsets.UTF_8)
                SourceObservation(
                    source = source,
                    identity = drawIdentity,
                    normalizedResult = normalized,
                    retrievedAt = drawIdentity.drawAt.plusSeconds(60),
                    parserVersion = "natural-id-audit-test-v1",
                    sha256 = sha256(raw)
                )
            }
            val evidenceIds = observations.mapValues { (_, observation) ->
                // Each observation is persisted independently; resolve its immutable evidence reference.
                val raw = "NATURAL_ID_AUDIT:${observation.source}:$revision".toByteArray(Charsets.UTF_8)
                val urls = mapOf(
                    PrimarySource.XSKT_COM_VN to "https://xskt.com.vn/natural-id-fixture",
                    PrimarySource.MINH_CHINH to "https://minhchinh.com/natural-id-fixture"
                )
                evidenceStore.append(
                    StoredSourceEvidence(observation, requireNotNull(urls[observation.source]), raw)
                )
            }
            val verification = TwoOfThreeVerifier().verify(drawIdentity, observations.values.toList())
            return SourceReconciliationAudit(
                attemptId = UUID.randomUUID().toString(),
                identity = drawIdentity,
                evaluatedAt = drawIdentity.drawAt.plusSeconds(120),
                verification = verification,
                sourceOutcomes = agreeingSources.associateWith { "CAPTURED" },
                evidenceRecordIdsBySource = evidenceIds,
                observationsBySource = observations,
                detail = verification.reason
            )
        }

        val first = auditFor(firstIdentity, "first")
        val second = auditFor(secondIdentity, "second")
        repository.append(first)
        repository.append(second)

        val attempts = repository.readForIdentity(identity("MEGA_6_45", "123", "OTHER", "2026-12-05T11:00:00Z"))
        assertEquals(2, attempts.size)
        assertEquals(setOf(first.attemptId, second.attemptId), attempts.map { it.attemptId }.toSet())
        assertEquals(setOf("EVENING", "LEGACY_SLOT"), attempts.map { it.identity.drawSlot }.toSet())
    }

    @Test
    fun reconciliationAuditPersistsUnavailableProviderWithoutInventingEvidence() {
        val identity = identity("MEGA_6_45", "00003", "EVENING", "2026-12-03T11:00:00Z")
        val results = mapOf(
            PrimarySource.XSKT_COM_VN to "1,2,3,4,5,6",
            PrimarySource.MINH_CHINH to "1,2,3,4,5,6"
        )
        val urls = mapOf(
            PrimarySource.XSKT_COM_VN to "https://xskt.com.vn/audit-fixture",
            PrimarySource.MINH_CHINH to "https://minhchinh.com/audit-fixture"
        )
        val observations = linkedMapOf<PrimarySource, SourceObservation>()
        val evidenceIds = linkedMapOf<PrimarySource, String>()
        results.forEach { (source, normalized) ->
            val raw = "RECONCILIATION_AUDIT:$source:$normalized".toByteArray(Charsets.UTF_8)
            val observation = SourceObservation(
                source = source,
                identity = identity,
                normalizedResult = normalized,
                retrievedAt = identity.drawAt.plusSeconds(60),
                parserVersion = "sqlite-audit-test-v1",
                sha256 = sha256(raw)
            )
            observations[source] = observation
            evidenceIds[source] = evidenceStore.append(
                StoredSourceEvidence(observation, requireNotNull(urls[source]), raw)
            )
        }
        val verification = TwoOfThreeVerifier().verify(identity, observations.values.toList())
        val audit = SourceReconciliationAudit(
            attemptId = UUID.randomUUID().toString(),
            identity = identity,
            evaluatedAt = identity.drawAt.plusSeconds(120),
            verification = verification,
            sourceOutcomes = mapOf(
                PrimarySource.XSKT_COM_VN to "CAPTURED",
                PrimarySource.MINH_CHINH to "CAPTURED",
                PrimarySource.MINH_NGOC_NET_VN to "UNAVAILABLE: provider timeout"
            ),
            evidenceRecordIdsBySource = evidenceIds,
            observationsBySource = observations,
            detail = verification.reason
        )

        repository.append(audit)
        val persisted = repository.readForIdentity(identity).single()
        assertEquals(VerificationStatus.TRUE, persisted.verification?.status)
        assertEquals("UNAVAILABLE: provider timeout", persisted.sourceOutcomes[PrimarySource.MINH_NGOC_NET_VN])
        assertTrue(PrimarySource.MINH_NGOC_NET_VN !in persisted.evidenceRecordIdsBySource)
    }

    @Test
    fun saveReadAndIdempotentReplayPreserveCanonicalIdentityAndEvidence() {
        val identity = identity("MEGA_6_45", "00004", "EVENING", "2026-12-02T11:00:00Z")
        val payload = LotteryResultPayload.NumberDraw(
            "MEGA_6_45",
            listOf("4", "15", "29", "36", "39", "40")
        )
        val record = verifiedRecord(identity, payload)

        assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(record))
        val firstSavedAt = repository.readHistory(productId = "MEGA_6_45").single().savedAtEpochMs
        assertNotNull("New canonical rows must persist their actual write timestamp.", firstSavedAt)
        assertEquals(CanonicalDrawWriteResult.ALREADY_IDENTICAL, repository.save(record))

        val rows = repository.readHistory(productId = "MEGA_6_45")
        assertEquals(1, rows.size)
        assertEquals(identity, rows.single().identity)
        assertEquals(payload, rows.single().payload)
        assertEquals("TRUE", rows.single().verificationStatus)
        assertEquals("An identical replay must not rewrite the original save time.", firstSavedAt, rows.single().savedAtEpochMs)
        val inventory = repository.storageStats()
        assertEquals(1, inventory.recordCount)
        assertEquals(1, inventory.recordsByProduct["MEGA_6_45"])
        assertEquals(2, inventory.evidenceReferenceCount)
        assertEquals(firstSavedAt, inventory.lastSavedAtEpochMs)
        assertTrue(inventory.databaseBytes > 0L)
        assertEquals(
            agreeingSources.map { it.name }.toSet(),
            rows.single().evidenceSha256BySource.keys
        )
        assertTrue(
            rows.single().evidenceSha256BySource.values.all {
                it.matches(Regex("[a-f0-9]{64}"))
            }
        )
    }

    @Test
    fun sqliteStoresOneCanonicalRowForDifferentRepresentationsOfTheSameOfficialMãKỳ() {
        val drawAt = "2026-12-03T11:00:00Z"
        val payload = LotteryResultPayload.NumberDraw(
            "MEGA_6_45",
            listOf("4", "15", "29", "36", "39", "40")
        )
        val unpadded = verifiedRecord(
            identity("MEGA_6_45", "1437", "EVENING", drawAt),
            payload,
            evidenceRevision = "unpadded"
        )
        val displayed = verifiedRecord(
            identity("MEGA_6_45", "#01437", "EVENING", drawAt),
            payload,
            evidenceRevision = "display"
        )

        assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(unpadded))
        assertEquals(
            CanonicalDrawWriteResult.ALREADY_CURRENT_EVIDENCE_REFRESHED,
            repository.save(displayed)
        )
        val rows = repository.readHistory(productId = "MEGA_6_45", drawSlot = "EVENING")
        assertEquals(1, rows.size)
        assertEquals("01437", rows.single().identity.drawId)
        assertEquals("#01437", rows.single().identity.officialDrawIdLabel)
        assertEquals(1, repository.storageStats().recordsByProduct["MEGA_6_45"])
    }

    @Test
    fun sameCanonicalResultWithFreshEvidenceIsIdempotentAndPreservesOriginalEvidenceLinks() {
        val identity = identity("MEGA_6_45", "00005", "EVENING", "2026-12-03T11:00:00Z")
        val payload = LotteryResultPayload.NumberDraw(
            "MEGA_6_45",
            listOf("4", "15", "29", "36", "39", "40")
        )
        val original = verifiedRecord(identity, payload, evidenceRevision = "first-capture")
        val originalEvidenceIds = original.evidenceRecordIds

        assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(original))

        val refreshed = verifiedRecord(identity, payload, evidenceRevision = "fresh-capture")
        assertTrue(originalEvidenceIds != refreshed.evidenceRecordIds)
        assertEquals(
            CanonicalDrawWriteResult.ALREADY_CURRENT_EVIDENCE_REFRESHED,
            repository.save(refreshed)
        )

        val rows = repository.readHistory(productId = "MEGA_6_45")
        assertEquals(1, rows.size)
        assertEquals(identity, rows.single().identity)
        assertEquals(payload, rows.single().payload)
        assertEquals(
            originalEvidenceIds.mapKeys { it.key.name }.mapValues { it.value },
            rows.single().evidenceSha256BySource
        )
        assertTrue(originalEvidenceIds.values.all { evidenceStore.read(it) != null })
        assertTrue(refreshed.evidenceRecordIds.values.all { evidenceStore.read(it) != null })
    }

    @Test
    fun conflictingReplayIsRejectedWithoutOverwritingOriginalRow() {
        val identity = identity("MEGA_6_45", "00006", "EVENING", "2026-12-03T11:00:00Z")
        val original = LotteryResultPayload.NumberDraw(
            "MEGA_6_45",
            listOf("1", "2", "3", "4", "5", "6")
        )
        val changed = LotteryResultPayload.NumberDraw(
            "MEGA_6_45",
            listOf("7", "8", "9", "10", "11", "12")
        )

        assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(verifiedRecord(identity, original)))
        assertEquals(CanonicalDrawWriteResult.CONFLICT_REJECTED, repository.save(verifiedRecord(identity, changed)))
        assertEquals(original, repository.readHistory(productId = "MEGA_6_45").single().payload)
    }

    @Test
    fun duplicateNaturalDrawIdWithDifferentMetadataIsRejectedWithoutChangingCanonicalOrEvidence() {
        val originalIdentity = identity("MEGA_6_45", "01437", "EVENING", "2026-12-03T11:00:00Z")
        val original = verifiedRecord(originalIdentity, LotteryResultPayload.NumberDraw("MEGA_6_45", listOf("4", "15", "29", "36", "39", "40")))
        assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(original))
        val before = repository.storageStats()
        val conflicting = verifiedRecord(identity("MEGA_6_45", "1437", "EVENING", "2026-12-04T11:00:00Z"), LotteryResultPayload.NumberDraw("MEGA_6_45", listOf("4", "15", "29", "36", "39", "40")), evidenceRevision = "metadata-conflict")
        assertEquals(CanonicalDrawWriteResult.CONFLICT_REJECTED, repository.save(conflicting))
        assertEquals(before.recordCount, repository.storageStats().recordCount)
        assertEquals(before.evidenceReferenceCount, repository.storageStats().evidenceReferenceCount)
        assertEquals(originalIdentity, repository.readHistory("MEGA_6_45").single().identity)
        assertTrue(conflicting.evidenceRecordIds.values.all { evidenceStore.read(it) != null })
    }

    @Test
    fun foreignKeyFailureDoesNotPersistOrphanEvidenceOrChangeCanonicalHistory() {
        val original = verifiedRecord(identity("MEGA_6_45", "01438", "EVENING", "2026-12-05T11:00:00Z"), LotteryResultPayload.NumberDraw("MEGA_6_45", listOf("4", "15", "29", "36", "39", "40")))
        assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(original))
        val before = repository.storageStats()
        try {
            repository.writableDatabase.execSQL(
                "INSERT INTO canonical_draw_evidence (product_id, draw_id, draw_at_epoch_ms, draw_slot, source_id, evidence_sha256) VALUES (?, ?, ?, ?, ?, ?)",
                arrayOf("MEGA_6_45", "99999", 1L, "EVENING", "XSKT_COM_VN", "a".repeat(64))
            )
            throw AssertionError("Evidence referencing a missing canonical parent must violate the foreign key.")
        } catch (_: android.database.sqlite.SQLiteConstraintException) {
            // Expected: the foreign key rejects an orphan evidence row.
        }
        val after = repository.storageStats()
        assertEquals(before.recordCount, after.recordCount)
        assertEquals(before.evidenceReferenceCount, after.evidenceReferenceCount)
        assertEquals(original.identity, repository.readHistory("MEGA_6_45").single().identity)
    }

    @Test
    fun lottoDayAndNightSlotsRemainSeparateInCanonicalAndPoolReads() {
        val day = verifiedRecord(
            identity("LOTTO_5_35", "00007", "DAY_13", "2026-12-01T06:00:00Z"),
            LotteryResultPayload.NumberDraw("LOTTO_5_35", listOf("1", "8", "15", "22", "29"), "4")
        )
        val night = verifiedRecord(
            identity("LOTTO_5_35", "00008", "NIGHT_21", "2026-12-01T14:00:00Z"),
            LotteryResultPayload.NumberDraw("LOTTO_5_35", listOf("2", "9", "16", "23", "30"), "5")
        )

        assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(day))
        assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(night))
        assertEquals(
            day.identity.drawAt.atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate(),
            night.identity.drawAt.atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate()
        )
        assertTrue("Two daily Lotto draws must have different official draw codes.", day.identity.drawId != night.identity.drawId)
        assertTrue("Two daily Lotto draws must retain separate session identities.", day.identity != night.identity)
        assertEquals(1, repository.readHistory("LOTTO_5_35", drawSlot = "DAY_13").size)
        assertEquals(1, repository.readHistory("LOTTO_5_35", drawSlot = "NIGHT_21").size)

        val dayPoolRows = repository.readPoolHistory(LotteryDataPool.LOTTO_POOL.poolId, drawSlot = "DAY_13")
        val nightPoolRows = repository.readPoolHistory(LotteryDataPool.LOTTO_POOL.poolId, drawSlot = "NIGHT_21")
        assertEquals(listOf("00007"), dayPoolRows.map { it.identity.drawId })
        assertEquals(listOf("00008"), nightPoolRows.map { it.identity.drawId })
    }

    @Test
    fun sqlitePoolReadAndAbcQueriesUseSameCanonicalRows() {
        val reference = listOf("1", "2", "3", "4", "5", "6")
        val rows: List<VerifiedPoolRecord> = listOf(
            numberRecord("00009", listOf("1", "2", "3", "40", "41", "42")),
            numberRecord("00010", listOf("1", "2", "3", "4", "40", "41")),
            numberRecord("00011", listOf("1", "2", "3", "4", "5", "40")),
            numberRecord("00012", reference),
            numberRecord("00013", listOf("7", "8", "9", "10", "11", "12"), special = "1")
        )
        rows.forEach { assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(it)) }

        val reader = ReadCanonicalPoolHistoryUseCase(repository)
        fun ids(group: AbcOverlapGroup) =
            (reader.execute(
                CanonicalPoolHistoryQuery(
                    poolId = LotteryDataPool.POWER_POOL.poolId,
                    referenceMainNumbers = reference,
                    abcGroup = group
                )
            ) as CanonicalPoolHistoryQueryResult.Success)
                .records.map { it.identity.drawId }.toSet()

        assertEquals(setOf("00009"), ids(AbcOverlapGroup.A))
        assertEquals(setOf("00010"), ids(AbcOverlapGroup.B))
        assertEquals(setOf("00011"), ids(AbcOverlapGroup.C))
        assertEquals(5, repository.readPoolHistory(LotteryDataPool.POWER_POOL.poolId).size)
        assertTrue(repository.readPoolHistory(LotteryDataPool.MEGA_POOL.poolId).isEmpty())
    }


    @Test
    fun sqliteHistoryRetainsAllVerifiedRowsWhileSnapshotUsesOnlyLatest161Draws() {
        val cutoffAt = Instant.parse("2026-12-04T12:00:00Z")
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val product = LotteryProduct.POWER_6_55
        val slot = product.drawSlots.single()

        // Keep 180 consecutive canonical records in the long-term history.
        // Training selects only the newest 161; the 19 older rows remain stored.
        val historyRecord = verifiedRecord(
            identity("POWER_6_55", "01596", slot.slotId, "2026-11-30T11:00:00Z"),
            LotteryResultPayload.NumberDraw(
                "POWER_6_55", listOf("2", "8", "13", "21", "34", "55"), "30"
            )
        )
        val newestRecord = numberRecord(
            "01597",
            listOf("1", "2", "3", "4", "5", "6")
        )
        assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(historyRecord))
        assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(newestRecord))

        val firstGeneratedDate = LocalDate.of(2026, 5, 1)
        (0..177).forEach { offset ->
            val drawId = (1_418 + offset).toString().padStart(5, '0')
            val drawDate = firstGeneratedDate.plusDays(offset.toLong())
            val drawAt = drawDate.atTime(slot.windowStart).atZone(zone).toInstant()
            val generated = verifiedRecord(
                identity("POWER_6_55", drawId, slot.slotId, drawAt.toString()),
                LotteryResultPayload.NumberDraw(
                    "POWER_6_55", listOf("1", "2", "3", "4", "5", "6"), "30"
                )
            )
            assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(generated))
        }

        val fullHistory = repository.readHistory(productId = "POWER_6_55", drawSlot = "EVENING")
        assertEquals(180, fullHistory.size)
        assertEquals("01418", fullHistory.first().identity.drawId)
        assertEquals("01597", fullHistory.last().identity.drawId)

        val snapshotDirectory = File(context.cacheDir, "snapshot-integration-${System.nanoTime()}")
        val snapshotStore = FileDatasetSnapshotRepository(snapshotDirectory)
        try {
            val useCase = CreateDatasetSnapshotUseCase(
                repository,
                evidenceStore,
                snapshotStore
            )
            val result = useCase.execute(
                CreateDatasetSnapshotRequest(
                    productId = "POWER_6_55",
                    cutoffAt = cutoffAt
                )
            )
            assertTrue("A history larger than 161 should create a latest-161 snapshot: $result",
                result is DatasetSnapshotCreateResult.CREATED)
            val snapshot = (result as DatasetSnapshotCreateResult.CREATED).snapshot
            assertEquals("POWER_POOL", snapshot.poolId)
            assertEquals("EVENING", snapshot.drawSlot)
            assertEquals(161, snapshot.draws.size)
            assertEquals("01437", snapshot.draws.first().identity.drawId)
            assertEquals("01597", snapshot.draws.last().identity.drawId)
            assertTrue(snapshot.draws.none { it.identity.drawId == "01418" })
            assertEquals(180, repository.readHistory(productId = "POWER_6_55", drawSlot = "EVENING").size)
            assertEquals(snapshot, snapshotStore.read(snapshot.snapshotId))
        } finally {
            snapshotDirectory.deleteRecursively()
        }
    }

    @Test
    fun lottoSnapshotUsesOneSharedTrainingStreamAndPreservesBothDrawSlots() {
        val cutoff = Instant.parse("2026-12-04T15:00:00Z")
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val baseDate = LocalDate.of(2026, 9, 15)
        val slots = LotteryProduct.LOTTO_5_35.drawSlots
        val daySlot = slots.single { it.slotId == "DAY_13" }
        val nightSlot = slots.single { it.slotId == "NIGHT_21" }

        // One product-wide sequence of 161 IDs alternates actual session
        // identities. It must not become 161 draws per session (322 total).
        val verifiedRows = buildList {
            for (index in 0 until TrainingHistoryWindowPolicy.INPUT_WINDOW_DRAW_COUNT) {
                val slot = if (index % 2 == 0) daySlot else nightSlot
                val date = baseDate.plusDays((index / 2).toLong())
                val drawAt = date.atTime(slot.windowStart).atZone(zone).toInstant()
                val drawId = (index + 1).toString().padStart(5, '0')
                val numbers = if (slot.slotId == "DAY_13") {
                    listOf("1", "8", "15", "22", "29") to "4"
                } else {
                    listOf("2", "9", "16", "23", "30") to "5"
                }
                add(
                    verifiedRecord(
                        identity("LOTTO_5_35", drawId, slot.slotId, drawAt.toString()),
                        LotteryResultPayload.NumberDraw(
                            "LOTTO_5_35",
                            numbers.first,
                            numbers.second
                        )
                    )
                )
            }
        }
        assertEquals(161, verifiedRows.size)
        verifiedRows.forEach { record ->
            assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(record))
        }

        val snapshotDirectory = File(context.cacheDir, "lotto-snapshot-integration-${System.nanoTime()}")
        val snapshotStore = FileDatasetSnapshotRepository(snapshotDirectory)
        try {
            val useCase = CreateDatasetSnapshotUseCase(repository, evidenceStore, snapshotStore)
            val result = useCase.execute(CreateDatasetSnapshotRequest("LOTTO_5_35", cutoff))
            assertTrue("An exact 161-ID shared Lotto history should be admitted: $result",
                result is DatasetSnapshotCreateResult.CREATED)
            val snapshot = (result as DatasetSnapshotCreateResult.CREATED).snapshot

            assertEquals(DatasetSnapshotScope.ALL_SESSIONS, snapshot.drawSlot)
            assertEquals(161, snapshot.draws.size)
            assertEquals(81, snapshot.draws.count { it.identity.drawSlot == "DAY_13" })
            assertEquals(80, snapshot.draws.count { it.identity.drawSlot == "NIGHT_21" })
            assertEquals(
                listOf("DAY_13", "NIGHT_21"),
                snapshot.draws.take(2).map { it.identity.drawSlot }
            )
            assertEquals(
                listOf("NIGHT_21", "DAY_13"),
                snapshot.draws.takeLast(2).map { it.identity.drawSlot }
            )

            val decision = TrainingHistoryWindowPolicy.evaluate(snapshot)
            assertTrue(decision.reason, decision.eligible)
            assertEquals(161, decision.requiredDrawCount)
            assertEquals(161, decision.observedDrawCount)
            assertTrue(decision.sequenceComplete)
            assertEquals("00001", decision.firstDrawId)
            assertEquals("00161", decision.lastDrawId)

            assertTrue(
                useCase.execute(CreateDatasetSnapshotRequest("LOTTO_5_35", cutoff, "DAY_13")) is
                    DatasetSnapshotCreateResult.REJECTED
            )
            assertTrue(
                useCase.execute(CreateDatasetSnapshotRequest("LOTTO_5_35", cutoff, "NIGHT_21")) is
                    DatasetSnapshotCreateResult.REJECTED
            )
            assertEquals(snapshot, snapshotStore.read(snapshot.snapshotId))
        } finally {
            snapshotDirectory.deleteRecursively()
        }
    }

    @Test
    fun threeDigitReadPreservesLeadingZeroTokens() {
        val identity = identity("MAX_3D", "00014", "EVENING", "2026-12-01T11:00:00Z")
        val payload = LotteryResultPayload.ThreeDigitDraw(
            "MAX_3D",
            mapOf(
                "SPECIAL" to listOf("003", "006"),
                "FIRST" to listOf("007", "090", "101", "202"),
                "SECOND" to listOf("003", "004", "005", "006", "007", "008"),
                "THIRD" to listOf("010", "011", "012", "013", "014", "015", "016", "017")
            )
        )

        assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(verifiedRecord(identity, payload)))
        assertEquals(payload, repository.readHistory(productId = "MAX_3D").single().payload)
        assertEquals(
            listOf("007", "090", "101", "202"),
            (repository.readPoolHistory(LotteryDataPool.THREED_SHARED_POOL.poolId).single()
                .payload as LotteryResultPayload.ThreeDigitDraw).prizeGroups["FIRST"]
        )
    }

    @Test
    fun sqliteBackupSnapshotContainsCommittedCanonicalRowsEvidenceLinksAndPassesIntegrityCheck() {
        val record = numberRecord(
            "00015",
            listOf("2", "8", "13", "21", "34", "55")
        )
        assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(record))

        val snapshot = File(context.cacheDir, "canonical-history-backup-${System.nanoTime()}.db")
        try {
            repository.createBackupSnapshot(snapshot)
            assertTrue(snapshot.isFile && snapshot.length() > 0L)

            SQLiteDatabase.openDatabase(
                snapshot.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            ).use { backupDb ->
                backupDb.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("ok", cursor.getString(0))
                }
                backupDb.rawQuery("SELECT COUNT(*) FROM canonical_draws", null).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(1, cursor.getInt(0))
                }
                backupDb.rawQuery("SELECT COUNT(*) FROM canonical_draw_evidence", null).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(2, cursor.getInt(0))
                }
            }

            assertEquals(1, repository.readHistory(productId = "POWER_6_55").size)
        } finally {
            snapshot.delete()
        }
    }

    @Test
    fun poolQueriesRejectUnknownPoolAndNeverReturnOtherProductRows() {
        val power = numberRecord("00016", listOf("1", "2", "3", "4", "5", "6"))
        val mega = verifiedRecord(
            identity("MEGA_6_45", "00017", "EVENING", "2026-12-04T11:00:00Z"),
            LotteryResultPayload.NumberDraw("MEGA_6_45", listOf("7", "8", "9", "10", "11", "12"))
        )
        repository.save(power)
        repository.save(mega)

        assertTrue(repository.readPoolHistory(LotteryDataPool.POWER_POOL.poolId)
            .all { it.identity.productId == "POWER_6_55" })
        assertTrue(repository.readPoolHistory(LotteryDataPool.MEGA_POOL.poolId)
            .all { it.identity.productId == "MEGA_6_45" })
        assertTrue(runCatching { repository.readPoolHistory("UNKNOWN_POOL") }.isFailure)
    }

    private fun numberRecord(
        drawId: String,
        mainNumbers: List<String>,
        special: String = "30"
    ) = verifiedRecord(
        identity("POWER_6_55", drawId, "EVENING", "2026-12-01T11:00:00Z"),
        LotteryResultPayload.NumberDraw("POWER_6_55", mainNumbers, special)
    )

    private fun identity(
        productId: String,
        drawId: String,
        slot: String,
        drawAt: String
    ) = DrawIdentity(productId, drawId, Instant.parse(drawAt), slot)

    private fun verifiedRecord(
        identity: DrawIdentity,
        payload: LotteryResultPayload,
        evidenceRevision: String = "initial"
    ): VerifiedPoolRecord {
        val normalizedResult = when (payload) {
            is LotteryResultPayload.NumberDraw ->
                payload.mainNumbers.joinToString(",") +
                    (payload.specialNumber?.let { "|S:$it" } ?: "")
            is LotteryResultPayload.ThreeDigitDraw -> payload.prizeGroups.toSortedMap()
                .entries.joinToString("|") { (prize, values) ->
                    "$prize:${values.joinToString(",")}"
                }
        }
        val evaluatedAt = identity.drawAt.plusSeconds(120)
        val sourceUrls = mapOf(
            PrimarySource.XSKT_COM_VN to "https://xskt.com.vn/instrumentation-fixture",
            PrimarySource.MINH_CHINH to "https://minhchinh.com/instrumentation-fixture"
        )
        val observationsAndIds = agreeingSources.map { source ->
            val raw = "LOCAL_TEST_FIXTURE:$source:${identity.productId}:${identity.drawId}:$normalizedResult:$evidenceRevision"
                .toByteArray(Charsets.UTF_8)
            val observation = SourceObservation(
                source = source,
                identity = identity,
                normalizedResult = normalizedResult,
                retrievedAt = identity.drawAt.plusSeconds(60),
                parserVersion = "integration-test-v1",
                sha256 = sha256(raw)
            )
            val id = evidenceStore.append(
                StoredSourceEvidence(
                    observation = observation,
                    sourceUrl = requireNotNull(sourceUrls[source]),
                    rawEvidence = raw
                )
            )
            observation to (source to id)
        }
        val observations = observationsAndIds.map { it.first }
        val evidenceIds = observationsAndIds.map { it.second }.toMap()
        val verification = TwoOfThreeVerifier().verify(identity, observations)
        val request = StoredTrainingAdmissionRequest(
            expectedIdentity = identity,
            expectedNormalizedResult = normalizedResult,
            payload = payload,
            verification = verification,
            observations = observations,
            evidenceRecordIds = evidenceIds,
            evaluatedAt = evaluatedAt
        )
        val result = CreateVerifiedPoolRecordUseCase(
            EvaluateStoredTrainingAdmissionUseCase(evidenceStore)
        ).execute(request)
        return (result as PoolRecordCreationResult.Accepted).record
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val DATABASE_NAME = "lotosi-canonical-history.db"
    }
}
