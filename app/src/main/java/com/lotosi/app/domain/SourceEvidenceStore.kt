package com.lotosi.app.domain

/**
 * Domain contract for immutable, content-addressed source evidence.
 * Implementations must return null when a record is absent or fails integrity checks.
 */
data class StoredSourceEvidence(
    val observation: SourceObservation,
    /** Final URL after allowlisted redirects. */
    val sourceUrl: String,
    val rawEvidence: ByteArray,
    /** Original URL requested before redirects; defaults preserve v1 callers. */
    val requestedUrl: String = sourceUrl,
    val httpStatusCode: Int = 200,
    /** Sanitized, non-sensitive response headers keyed by lowercase name. */
    val responseHeaders: Map<String, String> = emptyMap()
)

interface SourceEvidenceStore {
    fun append(record: StoredSourceEvidence): String
    fun read(recordId: String): StoredSourceEvidence?
    fun listRecordIds(): List<String>

    /**
     * Find verified records by their small observation metadata before loading
     * raw bodies. Stores should override this when they can filter metadata
     * without inflating every persisted evidence blob.
     */
    fun findRecords(predicate: (SourceObservation) -> Boolean): List<StoredSourceEvidence> =
        listRecordIds().mapNotNull(::read).filter { predicate(it.observation) }
}
