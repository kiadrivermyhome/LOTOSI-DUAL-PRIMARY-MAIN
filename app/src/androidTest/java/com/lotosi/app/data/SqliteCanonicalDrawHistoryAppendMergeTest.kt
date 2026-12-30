package com.lotosi.app.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SqliteCanonicalDrawHistoryAppendMergeTest {

    private lateinit var context: Context
    private lateinit var repository: SqliteCanonicalDrawHistoryRepository
    private lateinit var snapshot: File

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("lotosi-canonical-history.db")
        repository = SqliteCanonicalDrawHistoryRepository(context)
        repository.writableDatabase
        snapshot = File(context.cacheDir, "append-merge-" + System.nanoTime() + ".db")
    }

    @After
    fun tearDown() {
        repository.close()
        snapshot.delete()
        context.deleteDatabase("lotosi-canonical-history.db")
    }

    @Test
    fun appendsMissingRowsAndIsIdempotentForIdenticalSnapshot() {
        createSnapshot(
            listOf(
                draw("01600", 1_800_000_000_000L),
                draw("01601", 1_800_086_400_000L)
            )
        )

        val first = repository.appendOnlyMergeFromSnapshot(snapshot)
        assertEquals(2, first.canonicalRecordsAdded)
        assertEquals(4, first.evidenceReferencesAdded)
        assertEquals(0, first.auditAttemptsAdded)
        assertEquals(2, repository.storageStats().recordCount)
        assertEquals(4, repository.storageStats().evidenceReferenceCount)
        assertEquals(2, repository.readHistory().size)

        val replay = repository.appendOnlyMergeFromSnapshot(snapshot)
        assertEquals(0, replay.canonicalRecordsAdded)
        assertEquals(0, replay.evidenceReferencesAdded)
        assertEquals(0, replay.auditAttemptsAdded)
        assertEquals(2, repository.storageStats().recordCount)
        assertEquals(4, repository.storageStats().evidenceReferenceCount)
    }


    @Test
    fun appendMergeCanonicalizesLegacyUnpaddedDrawIdsAndEvidenceLinks() {
        createSnapshot(listOf(draw("1437", 1_800_000_000_000L)))

        val merged = repository.appendOnlyMergeFromSnapshot(snapshot)

        assertEquals(1, merged.canonicalRecordsAdded)
        assertEquals(2, merged.evidenceReferencesAdded)
        assertEquals("01437", repository.readHistory().single().identity.drawId)

        val storedDrawIds = repository.writableDatabase.rawQuery(
            "SELECT draw_id FROM canonical_draws",
            null
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getString(0))
            }
        }
        val storedEvidenceIds = repository.writableDatabase.rawQuery(
            "SELECT DISTINCT draw_id FROM canonical_draw_evidence",
            null
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getString(0))
            }
        }
        assertEquals(listOf("01437"), storedDrawIds)
        assertEquals(listOf("01437"), storedEvidenceIds)
    }

    @Test
    fun appendsGitHubSupersetToExistingLocalHistoryWithoutReplacingOlderRows() {
        val existing = draw("01600", 1_800_000_000_000L)
        insertRows(repository.writableDatabase, listOf(existing))
        createSnapshot(
            listOf(
                existing,
                draw("01601", 1_800_086_400_000L)
            )
        )

        val first = repository.appendOnlyMergeFromSnapshot(snapshot)
        assertEquals(1, first.canonicalRecordsAdded)
        assertEquals(2, first.evidenceReferencesAdded)
        assertEquals(2, repository.storageStats().recordCount)
        assertEquals(listOf("01600", "01601"), repository.readHistory().map { it.identity.drawId })

        val replay = repository.appendOnlyMergeFromSnapshot(snapshot)
        assertEquals(0, replay.canonicalRecordsAdded)
        assertEquals(0, replay.evidenceReferencesAdded)
        assertEquals(2, repository.storageStats().recordCount)
        assertEquals(listOf("01600", "01601"), repository.readHistory().map { it.identity.drawId })
    }

    @Test
    fun rejectsPayloadConflictAndRollsBackAllIncomingRows() {
        val conflicting = draw(
            id = "01600",
            at = 1_800_000_000_000L,
            numbers = listOf("2", "3", "4", "5", "6", "7")
        )
        val additional = draw("01601", 1_800_086_400_000L)
        insertRows(repository.writableDatabase, listOf(draw("01600", 1_800_000_000_000L)))
        createSnapshot(listOf(conflicting, additional))

        try {
            repository.appendOnlyMergeFromSnapshot(snapshot)
            fail("Expected an immutable payload conflict to reject the complete merge.")
        } catch (expected: IllegalStateException) {
            // The conflict is fail-closed; verify that no non-conflicting row was partially added.
        }

        assertEquals(1, repository.storageStats().recordCount)
        assertEquals(2, repository.storageStats().evidenceReferenceCount)
        assertEquals(listOf("01600"), repository.readHistory().map { it.identity.drawId })
    }

    @Test
    fun appendsVietVuDanhEvidenceFromTheFourthActiveSource() {
        createSnapshot(listOf(draw("01602", 1_800_000_172_800L)))

        SQLiteDatabase.openDatabase(
            snapshot.absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE
        ).use { database ->
            database.execSQL(
                """
                INSERT INTO canonical_draw_evidence (
                    product_id, draw_id, draw_at_epoch_ms, draw_slot, source_id, evidence_sha256
                ) VALUES (?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                arrayOf(
                    "MEGA_6_45",
                    "01602",
                    1_800_000_172_800L,
                    "EVENING",
                    PrimarySource.VIETVUDANH_GITHUB.name,
                    "c".repeat(64)
                )
            )
        }

        val merged = repository.appendOnlyMergeFromSnapshot(snapshot)

        assertEquals(1, merged.canonicalRecordsAdded)
        assertEquals(3, merged.evidenceReferencesAdded)
        assertEquals(1, repository.storageStats().recordCount)
        assertEquals(3, repository.storageStats().evidenceReferenceCount)

        val sources = repository.writableDatabase.rawQuery(
            """
            SELECT source_id FROM canonical_draw_evidence
            WHERE product_id = ? AND draw_id = ?
            ORDER BY source_id
            """.trimIndent(),
            arrayOf("MEGA_6_45", "01602")
        ).use { cursor ->
            buildSet {
                while (cursor.moveToNext()) add(cursor.getString(0))
            }
        }
        assertEquals(
            setOf("XSKT_COM_VN", "MINH_CHINH", "VIETVUDANH_GITHUB"),
            sources
        )
    }

    private data class TestDraw(
        val id: String,
        val at: Long,
        val payload: String
    )

    private fun draw(
        id: String,
        at: Long,
        numbers: List<String> = listOf("1", "2", "3", "4", "5", "6")
    ) = TestDraw(
        id = id,
        at = at,
        payload = org.json.JSONObject()
            .put("mainNumbers", org.json.JSONArray(numbers))
            .put("specialNumber", org.json.JSONObject.NULL)
            .toString()
    )

    private fun createSnapshot(draws: List<TestDraw>) {
        snapshot.delete()
        SQLiteDatabase.openOrCreateDatabase(snapshot.absolutePath, null).use { database ->
            database.setForeignKeyConstraintsEnabled(true)
            createSchema(database)
            insertRows(database, draws)
            database.execSQL("PRAGMA user_version = 4")
        }
    }

    private fun createSchema(database: SQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE canonical_draws (
                product_id TEXT NOT NULL,
                draw_id TEXT NOT NULL,
                draw_at_epoch_ms INTEGER NOT NULL,
                draw_slot TEXT NOT NULL,
                pool_id TEXT NOT NULL,
                payload_kind TEXT NOT NULL,
                payload_data TEXT NOT NULL,
                verification_status TEXT NOT NULL CHECK (verification_status = 'TRUE'),
                saved_at_epoch_ms INTEGER,
                PRIMARY KEY (product_id, draw_id, draw_at_epoch_ms, draw_slot)
            )
            """.trimIndent()
        )
        database.execSQL(
            """
            CREATE TABLE canonical_draw_evidence (
                product_id TEXT NOT NULL,
                draw_id TEXT NOT NULL,
                draw_at_epoch_ms INTEGER NOT NULL,
                draw_slot TEXT NOT NULL,
                source_id TEXT NOT NULL,
                evidence_sha256 TEXT NOT NULL CHECK (length(evidence_sha256) = 64),
                PRIMARY KEY (product_id, draw_id, draw_at_epoch_ms, draw_slot, source_id),
                FOREIGN KEY (product_id, draw_id, draw_at_epoch_ms, draw_slot)
                    REFERENCES canonical_draws(product_id, draw_id, draw_at_epoch_ms, draw_slot)
                    ON DELETE RESTRICT
            )
            """.trimIndent()
        )
        database.execSQL(
            """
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
            """.trimIndent()
        )
        database.execSQL(
            """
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
            """.trimIndent()
        )
    }

    private fun insertRows(database: SQLiteDatabase, draws: List<TestDraw>) {
        draws.forEach { draw ->
            database.execSQL(
                """
                INSERT INTO canonical_draws (
                    product_id, draw_id, draw_at_epoch_ms, draw_slot, pool_id,
                    payload_kind, payload_data, verification_status, saved_at_epoch_ms
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                arrayOf(
                    "MEGA_6_45",
                    draw.id,
                    draw.at,
                    "EVENING",
                    "MEGA_POOL",
                    "NUMBER_DRAW",
                    draw.payload,
                    "TRUE",
                    1_800_000_000_000L
                )
            )
            database.execSQL(
                """
                INSERT INTO canonical_draw_evidence (
                    product_id, draw_id, draw_at_epoch_ms, draw_slot, source_id, evidence_sha256
                ) VALUES (?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                arrayOf("MEGA_6_45", draw.id, draw.at, "EVENING", "XSKT_COM_VN", "a".repeat(64))
            )
            database.execSQL(
                """
                INSERT INTO canonical_draw_evidence (
                    product_id, draw_id, draw_at_epoch_ms, draw_slot, source_id, evidence_sha256
                ) VALUES (?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                arrayOf("MEGA_6_45", draw.id, draw.at, "EVENING", "MINH_CHINH", "b".repeat(64))
            )
        }
    }
}
