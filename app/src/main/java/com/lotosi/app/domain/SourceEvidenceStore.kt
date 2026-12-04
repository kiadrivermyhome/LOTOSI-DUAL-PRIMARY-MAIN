package com.lotosi.app.domain

/**
 * Domain contract for immutable, content-addressed source evidence.
 * Implementations must return null when a record is absent or fails integrity checks.
 */
data class StoredSourceEvidence(
    val observation: SourceObservation,
    val sourceUrl: String,
    val rawEvidence: ByteArray
)

interface SourceEvidenceStore {
    fun append(record: StoredSourceEvidence): String
    fun read(recordId: String): StoredSourceEvidence?
    fun listRecordIds(): List<String>
}
