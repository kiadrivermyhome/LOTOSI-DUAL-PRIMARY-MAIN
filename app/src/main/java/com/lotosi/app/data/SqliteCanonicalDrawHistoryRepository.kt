package com.lotosi.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.lotosi.app.domain.CanonicalDrawHistoryIntegrity
import com.lotosi.app.domain.CanonicalDrawHistoryIntegrityValidator
import com.lotosi.app.domain.CanonicalDrawHistoryReader
import com.lotosi.app.domain.CanonicalDrawHistoryRecord
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.DrawIdSequenceAuditor
import com.lotosi.app.domain.LotteryDataPool
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.VerifiedPoolRecord
import com.lotosi.app.domain.SourceObservation
import com.lotosi.app.domain.VerificationDecision
import com.lotosi.app.domain.VerificationStatus
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

data class CanonicalDrawHistoryEntry(
    val identity: com.lotosi.app.domain.DrawIdentity,
    val poolId: String,
    val payload: LotteryResultPayload,
    val verificationStatus: String,
    val evidenceSha256BySource: Map<String, String>,
    val savedAtEpochMs: Long? = null
)

enum class CanonicalDrawWriteResult {
    INSERTED,
    ALREADY_IDENTICAL,
    ALREADY_CURRENT_EVIDENCE_REFRESHED,
    CONFLICT_REJECTED
}

data class CanonicalHistoryAppendMergeSummary(
    val canonicalRecordsAdded: Int,
    val evidenceReferencesAdded: Int,
    val auditAttemptsAdded: Int
)

data class CanonicalHistoryStorageStats(
    val recordCount: Int,
    val recordsByProduct: Map<String, Int>,
    val oldestDrawAtEpochMs: Long?,
    val newestDrawAtEpochMs: Long?,
    val lastSavedAtEpochMs: Long?,
    val evidenceReferenceCount: Int,
    val auditAttemptCount: Int,
    val lastAuditAtIso: String?,
    val databaseBytes: Long
)

/**
 * Write boundary for the single canonical draw history. Production uses the
 * transactional SQLite implementation; orchestration tests can record writes.
 */
interface CanonicalDrawHistoryWriter {
    fun save(record: VerifiedPoolRecord): CanonicalDrawWriteResult
}

/**
 * Durable canonical draw history. Pool records are routed views over this
 * single history; the repository never duplicates a draw per logical pool.
 *
 * Existing draw identities and their first-admitted evidence links are immutable.
 * A verified replay with the same pool and payload is idempotent even when a fresh
 * capture produces new evidence hashes; those captures remain in the append-only
 * evidence store and reconciliation audit. A different pool or payload is rejected.
 */
class SqliteCanonicalDrawHistoryRepository(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION),
    CanonicalDrawHistoryReader,
    com.lotosi.app.domain.DashboardArchiveHistoryReader,
    CanonicalDrawHistoryWriter,
    SourceReconciliationAuditStore,
    ProductSlotCanonicalHistoryReader {

    private val databaseFile = context.applicationContext.getDatabasePath(DATABASE_NAME)

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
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
                PRIMARY KEY (product_id, draw_id)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE canonical_draw_evidence (
                product_id TEXT NOT NULL,
                draw_id TEXT NOT NULL,
                draw_at_epoch_ms INTEGER NOT NULL,
                draw_slot TEXT NOT NULL,
                source_id TEXT NOT NULL,
                evidence_sha256 TEXT NOT NULL CHECK (length(evidence_sha256) = 64),
                PRIMARY KEY (product_id, draw_id, source_id),
                FOREIGN KEY (product_id, draw_id)
                    REFERENCES canonical_draws(product_id, draw_id)
                    ON DELETE RESTRICT
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX idx_canonical_draws_product_time ON canonical_draws(product_id, draw_at_epoch_ms DESC)"
        )
        db.execSQL(
            "CREATE INDEX idx_canonical_draws_pool_time ON canonical_draws(pool_id, draw_at_epoch_ms DESC)"
        )
        createReconciliationAuditTables(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Migrations are additive: preserve the canonical history and immutable evidence.
        if (oldVersion < 1) error("Unsupported canonical history migration path.")
        if (oldVersion < 2) createReconciliationAuditTables(db)
        if (oldVersion < 3) {
            // Legacy rows keep NULL: their original save time was never recorded.
            db.execSQL("ALTER TABLE canonical_draws ADD COLUMN saved_at_epoch_ms INTEGER")
        }
        if (oldVersion < 4) migrateCanonicalIdentityToDrawId(db)
        if (oldVersion < 5) migrateReconciliationAuditMetadataToNullable(db)
    }

    /** Preserve all legacy rows; migrate only unambiguous natural Draw IDs. */
    private fun migrateCanonicalIdentityToDrawId(db: SQLiteDatabase) {
        db.execSQL("DROP INDEX IF EXISTS idx_canonical_draws_product_time")
        db.execSQL("DROP INDEX IF EXISTS idx_canonical_draws_pool_time")
        db.execSQL("ALTER TABLE canonical_draw_evidence RENAME TO canonical_draw_evidence_legacy_v3")
        db.execSQL("ALTER TABLE canonical_draws RENAME TO canonical_draws_legacy_v3")
        db.execSQL(
            """
            CREATE TABLE canonical_draws (
                product_id TEXT NOT NULL, draw_id TEXT NOT NULL,
                draw_at_epoch_ms INTEGER NOT NULL, draw_slot TEXT NOT NULL,
                pool_id TEXT NOT NULL, payload_kind TEXT NOT NULL, payload_data TEXT NOT NULL,
                verification_status TEXT NOT NULL CHECK (verification_status = 'TRUE'),
                saved_at_epoch_ms INTEGER, PRIMARY KEY (product_id, draw_id)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE canonical_draw_evidence (
                product_id TEXT NOT NULL, draw_id TEXT NOT NULL,
                draw_at_epoch_ms INTEGER NOT NULL, draw_slot TEXT NOT NULL,
                source_id TEXT NOT NULL, evidence_sha256 TEXT NOT NULL CHECK (length(evidence_sha256) = 64),
                PRIMARY KEY (product_id, draw_id, source_id),
                FOREIGN KEY (product_id, draw_id) REFERENCES canonical_draws(product_id, draw_id) ON DELETE RESTRICT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO canonical_draws (
                product_id, draw_id, draw_at_epoch_ms, draw_slot, pool_id,
                payload_kind, payload_data, verification_status, saved_at_epoch_ms
            )
            SELECT old.product_id, old.draw_id, old.draw_at_epoch_ms, old.draw_slot,
                   old.pool_id, old.payload_kind, old.payload_data, old.verification_status, old.saved_at_epoch_ms
            FROM canonical_draws_legacy_v3 old
            WHERE NOT EXISTS (
                SELECT 1 FROM canonical_draws_legacy_v3 other
                WHERE other.product_id = old.product_id
                  AND CAST(ltrim(other.draw_id, '0') AS INTEGER) = CAST(ltrim(old.draw_id, '0') AS INTEGER)
                  AND other.rowid <> old.rowid
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO canonical_draw_evidence (
                product_id, draw_id, draw_at_epoch_ms, draw_slot, source_id, evidence_sha256
            )
            SELECT evidence.product_id, evidence.draw_id, evidence.draw_at_epoch_ms,
                   evidence.draw_slot, evidence.source_id, evidence.evidence_sha256
            FROM canonical_draw_evidence_legacy_v3 evidence
            INNER JOIN canonical_draws current
              ON current.product_id = evidence.product_id
             AND current.draw_id = evidence.draw_id
             AND current.draw_at_epoch_ms = evidence.draw_at_epoch_ms
             AND current.draw_slot = evidence.draw_slot
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_canonical_draws_product_time ON canonical_draws(product_id, draw_at_epoch_ms DESC)")
        db.execSQL("CREATE INDEX idx_canonical_draws_pool_time ON canonical_draws(pool_id, draw_at_epoch_ms DESC)")
        db.execSQL("PRAGMA user_version=4")
    }

    /** Allow unresolved PENDING/CONFLICT audits to retain unknown date/session metadata. */
    private fun migrateReconciliationAuditMetadataToNullable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE source_reconciliation_audits_v5 (
                attempt_id TEXT PRIMARY KEY NOT NULL,
                product_id TEXT NOT NULL,
                draw_id TEXT NOT NULL,
                draw_at_epoch_ms INTEGER,
                draw_slot TEXT,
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
        db.execSQL(
            """
            INSERT INTO source_reconciliation_audits_v5 (
                attempt_id, product_id, draw_id, draw_at_epoch_ms, draw_slot,
                evaluated_at_iso, verification_status, training_eligible,
                agreeing_sources, dissenting_sources, unusable_sources,
                verification_reason, detail
            )
            SELECT attempt_id, product_id, draw_id, draw_at_epoch_ms, draw_slot,
                   evaluated_at_iso, verification_status, training_eligible,
                   agreeing_sources, dissenting_sources, unusable_sources,
                   verification_reason, detail
            FROM source_reconciliation_audits
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE source_reconciliation_source_audits_v5 (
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
                    REFERENCES source_reconciliation_audits_v5(attempt_id)
                    ON DELETE RESTRICT,
                CHECK (evidence_record_id IS NULL OR length(evidence_record_id) = 64)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO source_reconciliation_source_audits_v5 (
                attempt_id, source_id, outcome, evidence_record_id,
                normalized_result, retrieved_at_iso, parser_version, raw_sha256
            )
            SELECT attempt_id, source_id, outcome, evidence_record_id,
                   normalized_result, retrieved_at_iso, parser_version, raw_sha256
            FROM source_reconciliation_source_audits
            """.trimIndent()
        )
        db.execSQL("DROP TABLE source_reconciliation_source_audits")
        db.execSQL("DROP TABLE source_reconciliation_audits")
        db.execSQL("ALTER TABLE source_reconciliation_audits_v5 RENAME TO source_reconciliation_audits")
        db.execSQL("ALTER TABLE source_reconciliation_source_audits_v5 RENAME TO source_reconciliation_source_audits")
        db.execSQL(
            "CREATE INDEX idx_reconciliation_identity ON source_reconciliation_audits(product_id, draw_id, draw_at_epoch_ms, draw_slot, evaluated_at_iso)"
        )
        db.execSQL("PRAGMA user_version=5")
    }

    private fun createReconciliationAuditTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS source_reconciliation_audits (
                attempt_id TEXT PRIMARY KEY NOT NULL,
                product_id TEXT NOT NULL,
                draw_id TEXT NOT NULL,
                draw_at_epoch_ms INTEGER,
                draw_slot TEXT,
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
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS source_reconciliation_source_audits (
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
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_reconciliation_identity ON source_reconciliation_audits(product_id, draw_id, draw_at_epoch_ms, draw_slot, evaluated_at_iso)"
        )
    }

    override fun save(record: VerifiedPoolRecord): CanonicalDrawWriteResult {
        val identity = runCatching { record.identity.canonicalized() }.getOrNull()
            ?: return CanonicalDrawWriteResult.CONFLICT_REJECTED
        val payloadKind = when (record.payload) {
            is LotteryResultPayload.NumberDraw -> "NUMBER_DRAW"
            is LotteryResultPayload.ThreeDigitDraw -> "THREE_DIGIT_DRAW"
        }
        val payloadData = encodePayload(record.payload)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val key = arrayOf(
                identity.productId,
                identity.drawId,
                identity.drawAt.toEpochMilli().toString(),
                identity.drawSlot
            )
            val sameNumericIdMetadata = db.rawQuery(
                """
                SELECT draw_id, draw_at_epoch_ms, draw_slot
                FROM canonical_draws
                WHERE product_id = ? AND ltrim(draw_id, '0') = ltrim(?, '0')
                LIMIT 1
                """.trimIndent(),
                arrayOf(identity.productId, identity.drawId)
            ).use { cursor ->
                if (!cursor.moveToFirst()) null else Triple(
                    cursor.getString(0),
                    cursor.getLong(1),
                    cursor.getString(2)
                )
            }
            if (sameNumericIdMetadata != null &&
                (sameNumericIdMetadata.second != identity.drawAt.toEpochMilli() ||
                    sameNumericIdMetadata.third != identity.drawSlot)
            ) {
                return CanonicalDrawWriteResult.CONFLICT_REJECTED
            }

            val existing = db.rawQuery(
                """
                SELECT pool_id, payload_kind, payload_data, verification_status
                FROM canonical_draws
                WHERE product_id = ? AND ltrim(draw_id, '0') = ltrim(?, '0')
                """.trimIndent(),
                key.copyOfRange(0, 2)
            ).use { cursor ->
                if (!cursor.moveToFirst()) null else listOf(
                    cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3)
                )
            }

            if (existing != null) {
                val sameCore = existing == listOf(
                    record.pool.poolId, payloadKind, payloadData, "TRUE"
                )
                val sameEvidence = readEvidence(db, key) == record.evidenceRecordIds
                    .mapKeys { it.key.name }
                    .mapValues { it.value }
                db.setTransactionSuccessful()
                return when {
                    !sameCore -> CanonicalDrawWriteResult.CONFLICT_REJECTED
                    sameEvidence -> CanonicalDrawWriteResult.ALREADY_IDENTICAL
                    else -> CanonicalDrawWriteResult.ALREADY_CURRENT_EVIDENCE_REFRESHED
                }
            }

            val values = ContentValues().apply {
                put("product_id", identity.productId)
                put("draw_id", identity.drawId)
                put("draw_at_epoch_ms", identity.drawAt.toEpochMilli())
                put("draw_slot", identity.drawSlot)
                put("pool_id", record.pool.poolId)
                put("payload_kind", payloadKind)
                put("payload_data", payloadData)
                put("verification_status", "TRUE")
                put("saved_at_epoch_ms", System.currentTimeMillis())
            }
            check(db.insertOrThrow("canonical_draws", null, values) != -1L)

            record.evidenceRecordIds.forEach { (source, digest) ->
                val evidence = ContentValues().apply {
                    put("product_id", identity.productId)
                    put("draw_id", identity.drawId)
                    put("draw_at_epoch_ms", identity.drawAt.toEpochMilli())
                    put("draw_slot", identity.drawSlot)
                    put("source_id", source.name)
                    put("evidence_sha256", digest)
                }
                db.insertOrThrow("canonical_draw_evidence", null, evidence)
            }
            db.setTransactionSuccessful()
            return CanonicalDrawWriteResult.INSERTED
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Returns canonical history in natural Draw ID order. Filters are optional;
     * drawSlot is exact so separate daily slots (for example 13:00 and 21:00)
     * cannot be accidentally combined when a caller requests one slot.
     */
    override fun readSessionHistory(
        productId: String,
        drawSlot: String
    ): List<CanonicalDrawHistoryEntry> =
        readHistory(productId = productId, drawSlot = drawSlot)

    fun readHistory(
        productId: String? = null,
        fromEpochMs: Long? = null,
        toEpochMs: Long? = null,
        drawSlot: String? = null
    ): List<CanonicalDrawHistoryEntry> {
        require(productId == null || productId.isNotBlank()) { "Product ID cannot be blank." }
        require(drawSlot == null || drawSlot.isNotBlank()) { "Draw slot cannot be blank." }
        require(fromEpochMs == null || toEpochMs == null || fromEpochMs <= toEpochMs) {
            "History range start must not be after its end."
        }

        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (productId != null) { clauses += "product_id = ?"; args += productId }
        if (fromEpochMs != null) { clauses += "draw_at_epoch_ms >= ?"; args += fromEpochMs.toString() }
        if (toEpochMs != null) { clauses += "draw_at_epoch_ms <= ?"; args += toEpochMs.toString() }
        if (drawSlot != null) { clauses += "draw_slot = ?"; args += drawSlot }
        val where = if (clauses.isEmpty()) "" else "WHERE ${clauses.joinToString(" AND ")}"

        return readableDatabase.rawQuery(
            """
            SELECT product_id, draw_id, draw_at_epoch_ms, draw_slot,
                   pool_id, payload_kind, payload_data, verification_status, saved_at_epoch_ms
            FROM canonical_draws
            $where
            """.trimIndent(),
            args.toTypedArray()
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val identity = com.lotosi.app.domain.DrawIdentity(
                        productId = cursor.getString(0),
                        drawId = cursor.getString(1),
                        drawAt = java.time.Instant.ofEpochMilli(cursor.getLong(2)),
                        drawSlot = cursor.getString(3)
                    ).canonicalized()
                    val payload = decodePayload(identity.productId, cursor.getString(5), cursor.getString(6))
                    val poolId = cursor.getString(4)
                    val verificationStatus = cursor.getString(7)
                    val evidence = readEvidence(
                        readableDatabase,
                        arrayOf(identity.productId, identity.drawId, identity.drawAt.toEpochMilli().toString(), identity.drawSlot)
                    )
                    when (
                        val integrity = CanonicalDrawHistoryIntegrityValidator.validate(
                            identity = identity,
                            poolId = poolId,
                            payload = payload,
                            verificationStatus = verificationStatus,
                            evidenceSha256BySource = evidence
                        )
                    ) {
                        CanonicalDrawHistoryIntegrity.Valid -> Unit
                        is CanonicalDrawHistoryIntegrity.Invalid -> error(
                            "Canonical history integrity check failed for ${identity.productId}/${identity.drawId}: ${integrity.reason}"
                        )
                    }
                    add(
                        CanonicalDrawHistoryEntry(
                            identity = identity,
                            poolId = poolId,
                            payload = payload,
                            verificationStatus = verificationStatus,
                            evidenceSha256BySource = evidence,
                            savedAtEpochMs = if (cursor.isNull(8)) null else cursor.getLong(8)
                        )
                    )
                }
            }
        }.sortedWith { first, second ->
            compareHistoryOrder(first.identity, second.identity)
        }
    }


    override fun readArchiveHistory(): List<com.lotosi.app.domain.DashboardArchiveHistoryRecord> =
        readHistory().map { entry ->
            com.lotosi.app.domain.DashboardArchiveHistoryRecord(
                identity = entry.identity,
                payload = entry.payload,
                savedAtEpochMs = entry.savedAtEpochMs,
                evidenceCount = entry.evidenceSha256BySource.size
            )
        }

    override fun readArchiveStats(): com.lotosi.app.domain.DashboardCanonicalHistoryStats =
        storageStats().let { stats ->
            com.lotosi.app.domain.DashboardCanonicalHistoryStats(
                recordCount = stats.recordCount,
                recordsByProduct = stats.recordsByProduct,
                oldestDrawAtEpochMs = stats.oldestDrawAtEpochMs,
                newestDrawAtEpochMs = stats.newestDrawAtEpochMs,
                lastSavedAtEpochMs = stats.lastSavedAtEpochMs,
                evidenceReferenceCount = stats.evidenceReferenceCount,
                auditAttemptCount = stats.auditAttemptCount,
                lastAuditAtIso = stats.lastAuditAtIso,
                databaseBytes = stats.databaseBytes
            )
        }

    /** Returns a read-only inventory of the canonical store and its audit links. */
    fun storageStats(): CanonicalHistoryStorageStats {
        val db = readableDatabase
        val aggregate = db.rawQuery(
            "SELECT COUNT(*), MIN(draw_at_epoch_ms), MAX(draw_at_epoch_ms), MAX(saved_at_epoch_ms) FROM canonical_draws",
            null
        ).use { cursor ->
            check(cursor.moveToFirst()) { "Canonical history statistics query returned no row." }
            listOf(
                cursor.getInt(0),
                if (cursor.isNull(1)) null else cursor.getLong(1),
                if (cursor.isNull(2)) null else cursor.getLong(2),
                if (cursor.isNull(3)) null else cursor.getLong(3)
            )
        }
        val countsByProduct = buildMap {
            db.rawQuery(
                "SELECT product_id, COUNT(*) FROM canonical_draws GROUP BY product_id ORDER BY product_id",
                null
            ).use { cursor ->
                while (cursor.moveToNext()) put(cursor.getString(0), cursor.getInt(1))
            }
        }
        val evidenceCount = db.rawQuery("SELECT COUNT(*) FROM canonical_draw_evidence", null)
            .use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
        val audit = db.rawQuery(
            "SELECT COUNT(*), MAX(evaluated_at_iso) FROM source_reconciliation_audits",
            null
        ).use { cursor ->
            check(cursor.moveToFirst()) { "Reconciliation statistics query returned no row." }
            cursor.getInt(0) to if (cursor.isNull(1)) null else cursor.getString(1)
        }
        val databaseBytes = listOf(
            databaseFile,
            File(databaseFile.path + "-wal"),
            File(databaseFile.path + "-shm")
        ).sumOf { file -> if (file.isFile) file.length() else 0L }
        return CanonicalHistoryStorageStats(
            recordCount = aggregate[0] as Int,
            recordsByProduct = countsByProduct,
            oldestDrawAtEpochMs = aggregate[1] as Long?,
            newestDrawAtEpochMs = aggregate[2] as Long?,
            lastSavedAtEpochMs = aggregate[3] as Long?,
            evidenceReferenceCount = evidenceCount,
            auditAttemptCount = audit.first,
            lastAuditAtIso = audit.second,
            databaseBytes = databaseBytes
        )
    }

    /**
     * Persists a complete reconciliation attempt, including dissenting and
     * unavailable-provider outcomes. Audit rows are append-only and independent
     * of whether a canonical draw was admitted.
     */
    override fun append(audit: SourceReconciliationAudit): String {
        val canonicalAudit = audit.copy(
            identity = audit.identity.canonicalized(),
            observationsBySource = audit.observationsBySource.mapValues { (_, observation) ->
                observation.copy(identity = observation.identity.canonicalized())
            }
        )
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existing = readReconciliationAudit(db, canonicalAudit.attemptId)
            if (existing != null) {
                require(existing == canonicalAudit) {
                    "Reconciliation attempt ID already exists with different content."
                }
                db.setTransactionSuccessful()
                return canonicalAudit.attemptId
            }

            val decision = canonicalAudit.verification
            val values = ContentValues().apply {
                put("attempt_id", canonicalAudit.attemptId)
                put("product_id", canonicalAudit.identity.productId)
                put("draw_id", canonicalAudit.identity.canonicalized().drawId)
                put("draw_at_epoch_ms", canonicalAudit.identity.drawAt.toEpochMilli())
                put("draw_slot", canonicalAudit.identity.drawSlot)
                put("evaluated_at_iso", canonicalAudit.evaluatedAt.toString())
                put("verification_status", decision?.status?.name)
                put("training_eligible", if (decision?.trainingEligible == true) 1 else 0)
                put("agreeing_sources", encodeSourceSet(decision?.agreeingSources.orEmpty()))
                put("dissenting_sources", encodeSourceSet(decision?.dissentingSources.orEmpty()))
                put("unusable_sources", encodeSourceSet(decision?.unusableSources.orEmpty()))
                put("verification_reason", decision?.reason.orEmpty())
                put("detail", canonicalAudit.detail)
            }
            db.insertOrThrow("source_reconciliation_audits", null, values)

            canonicalAudit.sourceOutcomes.entries.sortedBy { it.key.name }.forEach { (source, outcome) ->
                val observation = canonicalAudit.observationsBySource[source]
                val evidence = ContentValues().apply {
                    put("attempt_id", canonicalAudit.attemptId)
                    put("source_id", source.name)
                    put("outcome", outcome)
                    put("evidence_record_id", canonicalAudit.evidenceRecordIdsBySource[source])
                    put("normalized_result", observation?.normalizedResult)
                    put("retrieved_at_iso", observation?.retrievedAt?.toString())
                    put("parser_version", observation?.parserVersion)
                    put("raw_sha256", observation?.sha256)
                }
                db.insertOrThrow("source_reconciliation_source_audits", null, evidence)
            }
            db.setTransactionSuccessful()
            return canonicalAudit.attemptId
        } finally {
            db.endTransaction()
        }
    }

    override fun readForIdentity(
        identity: com.lotosi.app.domain.DrawIdentity
    ): List<SourceReconciliationAudit> {
        val canonicalIdentity = runCatching { identity.canonicalized() }.getOrNull() ?: return emptyList()
        val db = readableDatabase
        val attemptIds = db.rawQuery(
            """
            SELECT attempt_id FROM source_reconciliation_audits
            WHERE product_id = ? AND ltrim(draw_id, '0') = ltrim(?, '0')
            ORDER BY evaluated_at_iso ASC, attempt_id ASC
            """.trimIndent(),
            arrayOf(
                canonicalIdentity.productId,
                canonicalIdentity.drawId
            )
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getString(0))
            }
        }
        return attemptIds.mapNotNull { readReconciliationAudit(db, it) }
    }

    private fun readReconciliationAudit(
        db: SQLiteDatabase,
        attemptId: String
    ): SourceReconciliationAudit? {
        val parent = db.rawQuery(
            """
            SELECT product_id, draw_id, draw_at_epoch_ms, draw_slot, evaluated_at_iso,
                   verification_status, training_eligible, agreeing_sources,
                   dissenting_sources, unusable_sources, verification_reason, detail
            FROM source_reconciliation_audits
            WHERE attempt_id = ?
            """.trimIndent(),
            arrayOf(attemptId)
        ).use { cursor ->
            if (!cursor.moveToFirst()) null else {
                val identity = com.lotosi.app.domain.DrawIdentity(
                    cursor.getString(0),
                    cursor.getString(1),
                    java.time.Instant.ofEpochMilli(cursor.getLong(2)),
                    cursor.getString(3)
                ).canonicalized()
                val verification = cursor.getString(5)?.let { status ->
                    VerificationDecision(
                        status = VerificationStatus.valueOf(status),
                        trainingEligible = cursor.getInt(6) == 1,
                        agreeingSources = decodeSourceSet(cursor.getString(7)),
                        dissentingSources = decodeSourceSet(cursor.getString(8)),
                        unusableSources = decodeSourceSet(cursor.getString(9)),
                        reason = cursor.getString(10)
                    )
                }
                Triple(identity, verification, cursor.getString(4)) to cursor.getString(11)
            }
        } ?: return null

        val (identity, verification, evaluatedAt) = parent.first
        val sourceOutcomes = linkedMapOf<PrimarySource, String>()
        val evidenceIds = linkedMapOf<PrimarySource, String>()
        val observations = linkedMapOf<PrimarySource, SourceObservation>()
        db.rawQuery(
            """
            SELECT source_id, outcome, evidence_record_id, normalized_result,
                   retrieved_at_iso, parser_version, raw_sha256
            FROM source_reconciliation_source_audits
            WHERE attempt_id = ?
            ORDER BY source_id ASC
            """.trimIndent(),
            arrayOf(attemptId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val source = PrimarySource.valueOf(cursor.getString(0))
                sourceOutcomes[source] = cursor.getString(1)
                val evidenceId = cursor.getString(2)
                if (evidenceId != null) {
                    val normalized = requireNotNull(cursor.getString(3))
                    val retrievedAt = java.time.Instant.parse(requireNotNull(cursor.getString(4)))
                    val parserVersion = requireNotNull(cursor.getString(5))
                    val rawSha = requireNotNull(cursor.getString(6))
                    evidenceIds[source] = evidenceId
                    observations[source] = SourceObservation(
                        source = source,
                        identity = identity,
                        normalizedResult = normalized,
                        retrievedAt = retrievedAt,
                        parserVersion = parserVersion,
                        sha256 = rawSha
                    )
                }
            }
        }
        return SourceReconciliationAudit(
            attemptId = attemptId,
            identity = identity,
            evaluatedAt = java.time.Instant.parse(evaluatedAt),
            verification = verification,
            sourceOutcomes = sourceOutcomes,
            evidenceRecordIdsBySource = evidenceIds,
            observationsBySource = observations,
            detail = parent.second
        )
    }

    private fun encodeSourceSet(sources: Set<PrimarySource>): String =
        sources.map { it.name }.sorted().joinToString(",")

    private fun decodeSourceSet(encoded: String): Set<PrimarySource> =
        if (encoded.isBlank()) emptySet()
        else encoded.split(",").mapTo(linkedSetOf()) { PrimarySource.valueOf(it) }

    /**
     * Reads all currently implemented products routed to one logical pool.
     * ABC subsets remain query-time classifications over these canonical rows;
     * this method never creates or persists child-pool copies.
     */
    override fun readPoolHistory(
        poolId: String,
        fromEpochMs: Long?,
        toEpochMs: Long?,
        drawSlot: String?
    ): List<CanonicalDrawHistoryRecord> {
        val pool = LotteryDataPool.entries.singleOrNull { it.poolId == poolId }
            ?: throw IllegalArgumentException("Unknown LOTOSI data pool.")
        val implementedProductIds = pool.supportedProductIds.filter { productId ->
            LotteryProduct.entries.any { it.productId == productId }
        }
        return implementedProductIds
            .flatMap { productId ->
                readHistory(
                    productId = productId,
                    fromEpochMs = fromEpochMs,
                    toEpochMs = toEpochMs,
                    drawSlot = drawSlot
                ).map { row ->
                    CanonicalDrawHistoryRecord(
                        identity = row.identity,
                        poolId = row.poolId,
                        payload = row.payload,
                        verificationStatus = row.verificationStatus,
                        evidenceSha256BySource = row.evidenceSha256BySource
                    )
                }
            }
            .sortedWith { first, second ->
                compareHistoryOrder(first.identity, second.identity)
            }
    }

    private fun compareHistoryOrder(
        first: DrawIdentity,
        second: DrawIdentity
    ): Int {
        val productOrder = first.productId.compareTo(second.productId)
        if (productOrder != 0) return productOrder
        val firstValid = DrawIdSequenceAuditor.isNaturalDrawId(first.drawId)
        val secondValid = DrawIdSequenceAuditor.isNaturalDrawId(second.drawId)
        val idOrder = when {
            firstValid && secondValid ->
                DrawIdSequenceAuditor.compareNaturalDrawIds(first.drawId, second.drawId)
            firstValid -> -1
            secondValid -> 1
            else -> first.drawId.compareTo(second.drawId)
        }
        if (idOrder != 0) return idOrder
        return first.drawSlot.compareTo(second.drawSlot)
    }

    private fun decodePayload(productId: String, kind: String, data: String): LotteryResultPayload {
        val json = JSONObject(data)
        return when (kind) {
            "NUMBER_DRAW" -> {
                val numbers = json.getJSONArray("mainNumbers")
                val main = List(numbers.length()) { index -> numbers.getString(index) }
                val special = json.opt("specialNumber")
                    .takeUnless { it == null || it == JSONObject.NULL }
                    ?.toString()
                LotteryResultPayload.NumberDraw(productId, main, special)
            }
            "THREE_DIGIT_DRAW" -> {
                val groups = buildMap {
                    val keys = json.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val values = json.getJSONArray(key)
                        put(key, List(values.length()) { index -> values.getString(index) })
                    }
                }
                LotteryResultPayload.ThreeDigitDraw(productId, groups)
            }
            else -> error("Unknown canonical payload kind: $kind")
        }
    }

    private fun readEvidence(db: SQLiteDatabase, key: Array<String>): Map<String, String> =
        buildMap {
            db.rawQuery(
                """
                SELECT source_id, evidence_sha256 FROM canonical_draw_evidence
                WHERE product_id = ? AND ltrim(draw_id, '0') = ltrim(?, '0')
                """.trimIndent(),
                key.copyOfRange(0, 2)
            ).use { cursor ->
                while (cursor.moveToNext()) put(cursor.getString(0), cursor.getString(1))
            }
        }

    private fun encodePayload(payload: LotteryResultPayload): String = when (payload) {
        is LotteryResultPayload.NumberDraw -> JSONObject()
            .put("mainNumbers", JSONArray(payload.mainNumbers))
            .put("specialNumber", payload.specialNumber ?: JSONObject.NULL)
            .toString()
        is LotteryResultPayload.ThreeDigitDraw -> {
            val groups = JSONObject()
            payload.prizeGroups.toSortedMap().forEach { (prize, values) ->
                groups.put(prize, JSONArray(values))
            }
            groups.toString()
        }
    }

    /**
     * Appends a verified Data Pool SQLite snapshot without replacing local history.
     * Existing identities are retained; an overlapping row is accepted only when
     * its immutable pool/payload and source evidence references are identical.
     * Every table merge is committed in one SQLite transaction.
     */
    fun appendOnlyMergeFromSnapshot(snapshot: File): CanonicalHistoryAppendMergeSummary {
        require(snapshot.isFile && snapshot.canRead()) {
            "Append-only Data Pool snapshot is missing or unreadable."
        }
        validateAppendSnapshot(snapshot)

        val db = writableDatabase
        val escapedPath = snapshot.absolutePath.replace("'", "''")
        var attached = false
        var summary: CanonicalHistoryAppendMergeSummary? = null
        try {
            db.execSQL("ATTACH DATABASE '$escapedPath' AS incoming_pool")
            attached = true
            db.beginTransaction()
            try {
                fun hasRows(sql: String): Boolean =
                    db.rawQuery(sql, null).use { cursor ->
                        cursor.moveToFirst() && cursor.getLong(0) > 0L
                    }

                check(!hasRows(
                    """
                    SELECT COUNT(*)
                    FROM main.canonical_draws AS local
                    JOIN incoming_pool.canonical_draws AS incoming
                      ON local.product_id = incoming.product_id
                     AND ltrim(local.draw_id, '0') = ltrim(incoming.draw_id, '0')
                    WHERE local.draw_at_epoch_ms IS NOT incoming.draw_at_epoch_ms
                       OR local.draw_slot IS NOT incoming.draw_slot
                    """.trimIndent()
                )) {
                    "Append-only Data Pool contains a conflicting natural Draw ID identity."
                }

                check(!hasRows(
                    """
                    SELECT COUNT(*)
                    FROM main.canonical_draws AS local
                    JOIN incoming_pool.canonical_draws AS incoming
                      ON local.product_id = incoming.product_id
                     AND ltrim(local.draw_id, '0') = ltrim(incoming.draw_id, '0')
                    WHERE local.pool_id IS NOT incoming.pool_id
                       OR local.payload_kind IS NOT incoming.payload_kind
                       OR local.payload_data IS NOT incoming.payload_data
                       OR local.verification_status IS NOT incoming.verification_status
                    """.trimIndent()
                )) {
                    "Append-only Data Pool conflicts with an existing canonical payload; no rows were changed."
                }

                check(!hasRows(
                    """
                    SELECT COUNT(*)
                    FROM main.canonical_draw_evidence AS local
                    JOIN incoming_pool.canonical_draw_evidence AS incoming
                      ON local.product_id = incoming.product_id
                     AND ltrim(local.draw_id, '0') = ltrim(incoming.draw_id, '0')
                     AND local.source_id = incoming.source_id
                    WHERE local.evidence_sha256 IS NOT incoming.evidence_sha256
                    """.trimIndent()
                )) {
                    "Append-only Data Pool conflicts with an existing immutable source-evidence link."
                }

                check(!hasRows(
                    """
                    SELECT COUNT(*)
                    FROM main.source_reconciliation_audits AS local
                    JOIN incoming_pool.source_reconciliation_audits AS incoming
                      ON local.attempt_id = incoming.attempt_id
                    WHERE local.product_id IS NOT incoming.product_id
                       OR ltrim(local.draw_id, '0') != ltrim(incoming.draw_id, '0')
                       OR local.draw_at_epoch_ms IS NOT incoming.draw_at_epoch_ms
                       OR local.draw_slot IS NOT incoming.draw_slot
                       OR local.evaluated_at_iso IS NOT incoming.evaluated_at_iso
                       OR local.verification_status IS NOT incoming.verification_status
                       OR local.training_eligible IS NOT incoming.training_eligible
                       OR local.agreeing_sources IS NOT incoming.agreeing_sources
                       OR local.dissenting_sources IS NOT incoming.dissenting_sources
                       OR local.unusable_sources IS NOT incoming.unusable_sources
                       OR local.verification_reason IS NOT incoming.verification_reason
                       OR local.detail IS NOT incoming.detail
                    """.trimIndent()
                )) {
                    "Append-only Data Pool conflicts with an existing immutable reconciliation audit."
                }

                check(!hasRows(
                    """
                    SELECT COUNT(*)
                    FROM main.source_reconciliation_source_audits AS local
                    JOIN incoming_pool.source_reconciliation_source_audits AS incoming
                      ON local.attempt_id = incoming.attempt_id
                     AND local.source_id = incoming.source_id
                    WHERE local.outcome IS NOT incoming.outcome
                       OR local.evidence_record_id IS NOT incoming.evidence_record_id
                       OR local.normalized_result IS NOT incoming.normalized_result
                       OR local.retrieved_at_iso IS NOT incoming.retrieved_at_iso
                       OR local.parser_version IS NOT incoming.parser_version
                       OR local.raw_sha256 IS NOT incoming.raw_sha256
                    """.trimIndent()
                )) {
                    "Append-only Data Pool conflicts with an existing immutable source audit."
                }

                fun count(table: String): Int =
                    db.rawQuery("SELECT COUNT(*) FROM main.$table", null).use { cursor ->
                        check(cursor.moveToFirst()) { "Could not count merged $table." }
                        cursor.getInt(0)
                    }

                val canonicalBefore = count("canonical_draws")
                val evidenceBefore = count("canonical_draw_evidence")
                val auditBefore = count("source_reconciliation_audits")

                db.execSQL(
                    """
                    INSERT INTO main.canonical_draws (
                        product_id, draw_id, draw_at_epoch_ms, draw_slot, pool_id,
                        payload_kind, payload_data, verification_status, saved_at_epoch_ms
                    )
                    SELECT incoming.product_id, printf('%05d', CAST(incoming.draw_id AS INTEGER)), incoming.draw_at_epoch_ms,
                           incoming.draw_slot, incoming.pool_id, incoming.payload_kind,
                           incoming.payload_data, incoming.verification_status,
                           incoming.saved_at_epoch_ms
                    FROM incoming_pool.canonical_draws AS incoming
                    WHERE NOT EXISTS (
                        SELECT 1 FROM main.canonical_draws AS local
                        WHERE local.product_id = incoming.product_id
                          AND ltrim(local.draw_id, '0') = ltrim(incoming.draw_id, '0')
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO main.canonical_draw_evidence (
                        product_id, draw_id, draw_at_epoch_ms, draw_slot, source_id, evidence_sha256
                    )
                    SELECT incoming.product_id, printf('%05d', CAST(incoming.draw_id AS INTEGER)), incoming.draw_at_epoch_ms,
                           incoming.draw_slot, incoming.source_id, incoming.evidence_sha256
                    FROM incoming_pool.canonical_draw_evidence AS incoming
                    WHERE NOT EXISTS (
                        SELECT 1 FROM main.canonical_draw_evidence AS local
                        WHERE local.product_id = incoming.product_id
                          AND ltrim(local.draw_id, '0') = ltrim(incoming.draw_id, '0')
                     AND local.source_id = incoming.source_id
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO main.source_reconciliation_audits (
                        attempt_id, product_id, draw_id, draw_at_epoch_ms, draw_slot,
                        evaluated_at_iso, verification_status, training_eligible,
                        agreeing_sources, dissenting_sources, unusable_sources,
                        verification_reason, detail
                    )
                    SELECT incoming.attempt_id, incoming.product_id, printf('%05d', CAST(incoming.draw_id AS INTEGER)),
                           incoming.draw_at_epoch_ms, incoming.draw_slot,
                           incoming.evaluated_at_iso, incoming.verification_status,
                           incoming.training_eligible, incoming.agreeing_sources,
                           incoming.dissenting_sources, incoming.unusable_sources,
                           incoming.verification_reason, incoming.detail
                    FROM incoming_pool.source_reconciliation_audits AS incoming
                    WHERE NOT EXISTS (
                        SELECT 1 FROM main.source_reconciliation_audits AS local
                        WHERE local.attempt_id = incoming.attempt_id
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO main.source_reconciliation_source_audits (
                        attempt_id, source_id, outcome, evidence_record_id,
                        normalized_result, retrieved_at_iso, parser_version, raw_sha256
                    )
                    SELECT incoming.attempt_id, incoming.source_id, incoming.outcome,
                           incoming.evidence_record_id, incoming.normalized_result,
                           incoming.retrieved_at_iso, incoming.parser_version, incoming.raw_sha256
                    FROM incoming_pool.source_reconciliation_source_audits AS incoming
                    WHERE NOT EXISTS (
                        SELECT 1 FROM main.source_reconciliation_source_audits AS local
                        WHERE local.attempt_id = incoming.attempt_id
                          AND local.source_id = incoming.source_id
                    )
                    """.trimIndent()
                )

                db.rawQuery("PRAGMA foreign_key_check", null).use { cursor ->
                    check(!cursor.moveToFirst()) {
                        "Append-only Data Pool merge would create a foreign-key violation."
                    }
                }

                // Read every canonical row before commit so integrity failures roll back
                // this entire merge rather than leaving partially accepted data.
                readHistory()

                summary = CanonicalHistoryAppendMergeSummary(
                    canonicalRecordsAdded = count("canonical_draws") - canonicalBefore,
                    evidenceReferencesAdded = count("canonical_draw_evidence") - evidenceBefore,
                    auditAttemptsAdded = count("source_reconciliation_audits") - auditBefore
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            if (attached) {
                db.execSQL("DETACH DATABASE incoming_pool")
            }
        }
        return requireNotNull(summary)
    }

    private fun validateAppendSnapshot(snapshot: File) {
        SQLiteDatabase.openDatabase(
            snapshot.absolutePath,
            null,
            SQLiteDatabase.OPEN_READONLY
        ).use { incoming ->
            incoming.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                check(cursor.moveToFirst() && cursor.getString(0) == "ok" && !cursor.moveToNext()) {
                    "Append-only Data Pool snapshot failed SQLite integrity_check."
                }
            }
            incoming.rawQuery("PRAGMA user_version", null).use { cursor ->
                check(cursor.moveToFirst() && cursor.getInt(0) == DATABASE_VERSION) {
                    "Append-only Data Pool snapshot has an incompatible database schema."
                }
            }
            val tables = mutableSetOf<String>()
            incoming.rawQuery(
                "SELECT name FROM sqlite_master WHERE type = 'table'",
                null
            ).use { cursor ->
                while (cursor.moveToNext()) tables += cursor.getString(0)
            }
            val requiredTables = setOf(
                "canonical_draws",
                "canonical_draw_evidence",
                "source_reconciliation_audits",
                "source_reconciliation_source_audits"
            )
            check(requiredTables.all { it in tables }) {
                "Append-only Data Pool snapshot is missing required LOTOSI tables."
            }
            incoming.rawQuery("PRAGMA foreign_key_check", null).use { cursor ->
                check(!cursor.moveToFirst()) {
                    "Append-only Data Pool snapshot contains foreign-key violations."
                }
            }
            incoming.rawQuery(
                """
                SELECT COUNT(*) FROM canonical_draws
                WHERE draw_id GLOB '*[^0-9]*' OR CAST(draw_id AS INTEGER) <= 0
                """.trimIndent(),
                null
            ).use { cursor ->
                check(cursor.moveToFirst() && cursor.getInt(0) == 0) {
                    "Append-only Data Pool contains a nonnumeric or nonpositive official mã kỳ."
                }
            }
            incoming.rawQuery(
                """
                SELECT COUNT(*) FROM source_reconciliation_audits
                WHERE draw_id GLOB '*[^0-9]*' OR CAST(draw_id AS INTEGER) <= 0
                """.trimIndent(),
                null
            ).use { cursor ->
                check(cursor.moveToFirst() && cursor.getInt(0) == 0) {
                    "Append-only reconciliation audit contains a nonnumeric or nonpositive official mã kỳ."
                }
            }
            incoming.rawQuery(
                """
                SELECT COUNT(*) FROM (
                    SELECT product_id, ltrim(draw_id, '0') AS official_draw_id
                    FROM canonical_draws
                    GROUP BY product_id, ltrim(draw_id, '0')
                    HAVING COUNT(*) > 1
                )
                """.trimIndent(),
                null
            ).use { cursor ->
                check(cursor.moveToFirst() && cursor.getInt(0) == 0) {
                    "Append-only Data Pool contains duplicated numeric official mã kỳ values."
                }
            }
            incoming.rawQuery(
                """
                SELECT COUNT(*) FROM canonical_draws AS draw
                WHERE (
                    SELECT COUNT(*) FROM canonical_draw_evidence AS evidence
                    WHERE evidence.product_id = draw.product_id
                      AND evidence.draw_id = draw.draw_id
                      AND evidence.draw_at_epoch_ms = draw.draw_at_epoch_ms
                      AND evidence.draw_slot = draw.draw_slot
                ) < 2
                """.trimIndent(),
                null
            ).use { cursor ->
                check(cursor.moveToFirst() && cursor.getInt(0) == 0) {
                    "Append-only Data Pool contains a canonical draw without two independent source evidence references."
                }
            }
            val activeSourceIdsSql = PrimarySource.ACTIVE_PRIMARY_SOURCES
                .joinToString(", ") { "'${it.name}'" }
            incoming.rawQuery(
                """
                SELECT COUNT(*) FROM canonical_draw_evidence
                WHERE source_id NOT IN ($activeSourceIdsSql)
                """.trimIndent(),
                null
            ).use { cursor ->
                check(cursor.moveToFirst() && cursor.getInt(0) == 0) {
                    "Append-only Data Pool contains evidence from an unapproved provider."
                }
            }
            incoming.rawQuery(
                """
                SELECT COUNT(*)
                FROM canonical_draws AS first
                JOIN canonical_draws AS second
                  ON first.product_id = second.product_id
                 AND ltrim(first.draw_id, '0') = ltrim(second.draw_id, '0')
                 AND (
                    first.draw_id IS NOT second.draw_id
                    OR first.draw_at_epoch_ms IS NOT second.draw_at_epoch_ms
                    OR first.draw_slot IS NOT second.draw_slot
                 )
                """.trimIndent(),
                null
            ).use { cursor ->
                check(cursor.moveToFirst() && cursor.getInt(0) == 0) {
                    "Append-only Data Pool snapshot contains an ambiguous natural Draw ID."
                }
            }
        }
    }

    /**
     * Creates a transactionally consistent SQLite backup using SQLite's online
     * backup mechanism. VACUUM INTO materializes committed WAL content and leaves
     * the live canonical database untouched.
     */
    fun createBackupSnapshot(destination: File) {
        require(!destination.exists()) { "Backup database destination already exists." }
        destination.parentFile?.let { parent ->
            check(parent.isDirectory || parent.mkdirs()) {
                "Cannot create backup database directory."
            }
        }

        val sourceDatabase = writableDatabase
        sourceDatabase.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { cursor ->
            check(cursor.moveToFirst() && cursor.getInt(0) == 0) {
                "SQLite is busy; retry the backup after the current write completes."
            }
        }
        val escapedPath = destination.absolutePath.replace("'", "''")
        sourceDatabase.execSQL("VACUUM INTO '$escapedPath'")

        check(destination.isFile && destination.length() > 0L) {
            "SQLite backup snapshot was not created."
        }
        SQLiteDatabase.openDatabase(
            destination.absolutePath,
            null,
            SQLiteDatabase.OPEN_READONLY
        ).use { snapshot ->
            snapshot.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                check(cursor.moveToFirst() && cursor.getString(0) == "ok") {
                    "SQLite backup failed integrity_check."
                }
            }
            snapshot.rawQuery(
                "SELECT COUNT(*) FROM canonical_draws",
                null
            ).use { cursor ->
                check(cursor.moveToFirst()) { "SQLite backup is missing canonical history." }
            }
            snapshot.rawQuery(
                "SELECT COUNT(*) FROM source_reconciliation_audits",
                null
            ).use { cursor ->
                check(cursor.moveToFirst()) { "SQLite backup is missing reconciliation audits." }
            }
        }
    }


    /**
     * Replaces an empty canonical database with a fully validated backup snapshot.
     * Existing non-empty history/evidence/audit is never overwritten. The current
     * database is retained as a rollback file until the restored database reopens
     * and passes integrity/schema checks.
     */
    fun restoreEmptyDatabaseFromSnapshot(snapshot: File) {
        require(snapshot.isFile && snapshot.canRead()) {
            "Restore database snapshot is missing or unreadable."
        }
        validateRestoreDatabase(snapshot)

        val current = storageStats()
        check(
            current.recordCount == 0 &&
                current.evidenceReferenceCount == 0 &&
                current.auditAttemptCount == 0
        ) { "Canonical store is not empty; refusing to overwrite existing data." }

        close()
        val parent = requireNotNull(databaseFile.parentFile)
        check(parent.isDirectory || parent.mkdirs()) {
            "Cannot create canonical database directory."
        }
        val token = java.util.UUID.randomUUID().toString()
        val staged = File(parent, ".$DATABASE_NAME.restore-$token.tmp")
        val previous = File(parent, ".$DATABASE_NAME.previous-$token")
        try {
            FileInputStream(snapshot).use { input ->
                FileOutputStream(staged).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }

            listOf(
                File(databaseFile.path + "-wal"),
                File(databaseFile.path + "-shm"),
                File(databaseFile.path + "-journal")
            ).forEach { sidecar ->
                if (sidecar.exists()) {
                    check(sidecar.delete()) {
                        "Cannot clear stale SQLite sidecar before restore."
                    }
                }
            }

            var previousMoved = false
            try {
                if (databaseFile.exists()) {
                    check(databaseFile.renameTo(previous)) {
                        "Cannot preserve the current empty SQLite database before restore."
                    }
                    previousMoved = true
                }
                check(staged.renameTo(databaseFile)) {
                    "Cannot atomically install the restored SQLite database."
                }
                validateRestoreDatabase(databaseFile)
                storageStats() // Reopen through this helper before accepting the replacement.
                if (previous.exists()) previous.delete()
            } catch (error: Exception) {
                close()
                if (databaseFile.exists()) databaseFile.delete()
                if (previousMoved && previous.exists()) {
                    check(previous.renameTo(databaseFile)) {
                        "Restore failed and the previous database could not be put back."
                    }
                }
                throw error
            }
        } finally {
            staged.delete()
        }
    }

    private fun validateRestoreDatabase(file: File) {
        SQLiteDatabase.openDatabase(
            file.absolutePath,
            null,
            SQLiteDatabase.OPEN_READONLY
        ).use { database ->
            database.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                check(cursor.moveToFirst() && cursor.getString(0) == "ok" && !cursor.moveToNext()) {
                    "SQLite restore snapshot failed integrity_check."
                }
            }
            database.rawQuery("PRAGMA user_version", null).use { cursor ->
                check(cursor.moveToFirst() && cursor.getInt(0) == DATABASE_VERSION) {
                    "SQLite restore snapshot has an unsupported schema version."
                }
            }
            val requiredTables = setOf(
                "canonical_draws",
                "canonical_draw_evidence",
                "source_reconciliation_audits",
                "source_reconciliation_source_audits"
            )
            val actualTables = mutableSetOf<String>()
            database.rawQuery(
                "SELECT name FROM sqlite_master WHERE type = 'table'",
                null
            ).use { cursor ->
                while (cursor.moveToNext()) actualTables += cursor.getString(0)
            }
            check(requiredTables.all { it in actualTables }) {
                "SQLite restore snapshot is missing required LOTOSI tables."
            }
            database.rawQuery("PRAGMA foreign_key_check", null).use { cursor ->
                check(!cursor.moveToFirst()) {
                    "SQLite restore snapshot contains foreign-key violations."
                }
            }
        }
    }

    companion object {
        private const val DATABASE_NAME = "lotosi-canonical-history.db"
        private const val DATABASE_VERSION = 5
    }
}
