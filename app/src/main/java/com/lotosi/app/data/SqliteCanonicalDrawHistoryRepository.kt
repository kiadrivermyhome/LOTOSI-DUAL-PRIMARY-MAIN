package com.lotosi.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.lotosi.app.domain.CanonicalDrawHistoryIntegrity
import com.lotosi.app.domain.CanonicalDrawHistoryIntegrityValidator
import com.lotosi.app.domain.CanonicalDrawHistoryReader
import com.lotosi.app.domain.CanonicalDrawHistoryRecord
import com.lotosi.app.domain.LotteryDataPool
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.VerifiedPoolRecord
import org.json.JSONArray
import org.json.JSONObject

data class CanonicalDrawHistoryEntry(
    val identity: com.lotosi.app.domain.DrawIdentity,
    val poolId: String,
    val payload: LotteryResultPayload,
    val verificationStatus: String,
    val evidenceSha256BySource: Map<String, String>
)

enum class CanonicalDrawWriteResult {
    INSERTED,
    ALREADY_IDENTICAL,
    CONFLICT_REJECTED
}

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
 * Existing draw identities are immutable: an identical replay is idempotent,
 * while a different payload, pool, or evidence set is rejected.
 */
class SqliteCanonicalDrawHistoryRepository(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION),
    CanonicalDrawHistoryReader,
    CanonicalDrawHistoryWriter {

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
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Version 1 is the initial durable schema. Future migrations must be
        // additive and preserve canonical history and evidence references.
        if (oldVersion < 1) error("Unsupported canonical history migration path.")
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
                return if (sameCore && sameEvidence) {
                    CanonicalDrawWriteResult.ALREADY_IDENTICAL
                } else {
                    CanonicalDrawWriteResult.CONFLICT_REJECTED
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
     * Returns canonical history in chronological order. Filters are optional;
     * drawSlot is exact so separate daily slots (for example 13:00 and 21:00)
     * cannot be accidentally combined when a caller requests one slot.
     */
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
                   pool_id, payload_kind, payload_data, verification_status
            FROM canonical_draws
            $where
            ORDER BY draw_at_epoch_ms ASC, product_id ASC, draw_id ASC, draw_slot ASC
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
                            evidenceSha256BySource = evidence
                        )
                    )
                }
            }
        }
    }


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
            .sortedWith(
                compareBy<CanonicalDrawHistoryRecord> { it.identity.drawAt }
                    .thenBy { it.identity.productId }
                    .thenBy { it.identity.drawId }
                    .thenBy { it.identity.drawSlot }
            )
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

    companion object {
        private const val DATABASE_NAME = "lotosi-canonical-history.db"
        private const val DATABASE_VERSION = 1
    }
}
