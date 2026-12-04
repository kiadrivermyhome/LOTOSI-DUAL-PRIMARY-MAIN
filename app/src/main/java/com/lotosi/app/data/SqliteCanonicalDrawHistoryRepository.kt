package com.lotosi.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.VerifiedPoolRecord
import org.json.JSONArray
import org.json.JSONObject

enum class CanonicalDrawWriteResult {
    INSERTED,
    ALREADY_IDENTICAL,
    CONFLICT_REJECTED
}

/**
 * Durable canonical draw history. Pool records are routed views over this
 * single history; the repository never duplicates a draw per logical pool.
 *
 * Existing draw identities are immutable: an identical replay is idempotent,
 * while a different payload, pool, or evidence set is rejected.
 */
class SqliteCanonicalDrawHistoryRepository(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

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

    fun save(record: VerifiedPoolRecord): CanonicalDrawWriteResult {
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
