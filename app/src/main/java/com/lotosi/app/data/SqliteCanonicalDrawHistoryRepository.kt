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
                PRIMARY KEY (product_id, draw_id, draw_at_epoch_ms, draw_slot)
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
                PRIMARY KEY (product_id, draw_id, draw_at_epoch_ms, draw_slot, source_id),
                FOREIGN KEY (product_id, draw_id, draw_at_epoch_ms, draw_slot)
                    REFERENCES canonical_draws(product_id, draw_id, draw_at_epoch_ms, draw_slot)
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
    }

    private fun createReconciliationAuditTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS source_reconciliation_audits (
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
        val identity = record.identity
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
                (sameNumericIdMetadata.first != identity.drawId ||
                    sameNumericIdMetadata.second != identity.drawAt.toEpochMilli() ||
                    sameNumericIdMetadata.third != identity.drawSlot)
            ) {
                return CanonicalDrawWriteResult.CONFLICT_REJECTED
            }

            val existing = db.rawQuery(
                """
                SELECT pool_id, payload_kind, payload_data, verification_status
                FROM canonical_draws
                WHERE product_id = ? AND draw_id = ? AND draw_at_epoch_ms = ? AND draw_slot = ?
                """.trimIndent(),
                key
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
                    )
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
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existing = readReconciliationAudit(db, audit.attemptId)
            if (existing != null) {
                require(existing == audit) {
                    "Reconciliation attempt ID already exists with different content."
                }
                db.setTransactionSuccessful()
                return audit.attemptId
            }

            val decision = audit.verification
            val values = ContentValues().apply {
                put("attempt_id", audit.attemptId)
                put("product_id", audit.identity.productId)
                put("draw_id", audit.identity.drawId)
                put("draw_at_epoch_ms", audit.identity.drawAt.toEpochMilli())
                put("draw_slot", audit.identity.drawSlot)
                put("evaluated_at_iso", audit.evaluatedAt.toString())
                put("verification_status", decision?.status?.name)
                put("training_eligible", if (decision?.trainingEligible == true) 1 else 0)
                put("agreeing_sources", encodeSourceSet(decision?.agreeingSources.orEmpty()))
                put("dissenting_sources", encodeSourceSet(decision?.dissentingSources.orEmpty()))
                put("unusable_sources", encodeSourceSet(decision?.unusableSources.orEmpty()))
                put("verification_reason", decision?.reason.orEmpty())
                put("detail", audit.detail)
            }
            db.insertOrThrow("source_reconciliation_audits", null, values)

            audit.sourceOutcomes.entries.sortedBy { it.key.name }.forEach { (source, outcome) ->
                val observation = audit.observationsBySource[source]
                val evidence = ContentValues().apply {
                    put("attempt_id", audit.attemptId)
                    put("source_id", source.name)
                    put("outcome", outcome)
                    put("evidence_record_id", audit.evidenceRecordIdsBySource[source])
                    put("normalized_result", observation?.normalizedResult)
                    put("retrieved_at_iso", observation?.retrievedAt?.toString())
                    put("parser_version", observation?.parserVersion)
                    put("raw_sha256", observation?.sha256)
                }
                db.insertOrThrow("source_reconciliation_source_audits", null, evidence)
            }
            db.setTransactionSuccessful()
            return audit.attemptId
        } finally {
            db.endTransaction()
        }
    }

    override fun readForIdentity(
        identity: com.lotosi.app.domain.DrawIdentity
    ): List<SourceReconciliationAudit> {
        val db = readableDatabase
        val attemptIds = db.rawQuery(
            """
            SELECT attempt_id FROM source_reconciliation_audits
            WHERE product_id = ? AND draw_id = ? AND draw_at_epoch_ms = ? AND draw_slot = ?
            ORDER BY evaluated_at_iso ASC, attempt_id ASC
            """.trimIndent(),
            arrayOf(
                identity.productId,
                identity.drawId,
                identity.drawAt.toEpochMilli().toString(),
                identity.drawSlot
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
                )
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
                WHERE product_id = ? AND draw_id = ? AND draw_at_epoch_ms = ? AND draw_slot = ?
                """.trimIndent(),
                key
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
        private const val DATABASE_VERSION = 3
    }
}
