package com.lotosi.app.domain

/**
 * Read-only archive row. savedAtEpochMs remains nullable for legacy rows whose
 * original write timestamp was not persisted; callers must not infer it.
 */
data class DashboardArchiveHistoryRecord(
    val identity: DrawIdentity,
    val payload: LotteryResultPayload,
    val savedAtEpochMs: Long?,
    val evidenceCount: Int
)

data class DashboardCanonicalHistoryStats(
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

data class DashboardEvidenceInventoryStats(
    val recordCount: Int,
    val totalBytes: Long,
    val newestFileModifiedAtEpochMs: Long?,
    val rawBlobCount: Int = 0
)

/** Domain read boundary for the dashboard's canonical archive inventory. */
interface DashboardArchiveHistoryReader {
    fun readArchiveHistory(): List<DashboardArchiveHistoryRecord>
    fun readArchiveStats(): DashboardCanonicalHistoryStats
}

/** Domain read boundary for the independent immutable raw-evidence inventory. */
interface DashboardEvidenceInventoryReader {
    fun readEvidenceInventoryStats(): DashboardEvidenceInventoryStats
}

data class DashboardArchiveProductCount(
    val productId: String,
    val displayName: String,
    val recordCount: Int
)

data class DashboardArchiveRecord(
    val identity: DrawIdentity,
    val payload: LotteryResultPayload,
    val savedAtEpochMs: Long?,
    val evidenceCount: Int
)

data class DashboardArchiveOverview(
    val totalRecords: Int,
    val productCounts: List<DashboardArchiveProductCount>,
    val oldestDrawAtEpochMs: Long?,
    val newestDrawAtEpochMs: Long?,
    val latestSavedAtEpochMs: Long?,
    val evidenceRecordCount: Int,
    val canonicalEvidenceReferenceCount: Int,
    val evidenceStorageBytes: Long,
    val databaseBytes: Long,
    val totalStorageBytes: Long,
    val auditAttemptCount: Int,
    val latestAuditAtIso: String?,
    val recentRecords: List<DashboardArchiveRecord>,
    val evidenceRawBlobCount: Int = 0
)

/**
 * Composes canonical history and immutable-evidence inventories for the
 * dashboard. It is read-only: it never fetches providers, writes history,
 * modifies evidence, or starts prediction/training.
 */
class GetDashboardArchiveOverviewUseCase(
    private val historyReader: DashboardArchiveHistoryReader,
    private val evidenceReader: DashboardEvidenceInventoryReader,
    private val getProductCatalog: GetProductCatalogUseCase
) {
    fun execute(): DashboardArchiveOverview {
        // Preserve the existing read sequence and all storage-stat semantics.
        val historyStats = historyReader.readArchiveStats()
        val evidenceStats = evidenceReader.readEvidenceInventoryStats()
        val records = historyReader.readArchiveHistory()
        val products = getProductCatalog()

        val productCounts = products.map { product ->
            DashboardArchiveProductCount(
                productId = product.productId,
                displayName = product.displayName,
                recordCount = historyStats.recordsByProduct[product.productId] ?: 0
            )
        }

        // Sort each product stream by savedAt (legacy rows fall back to drawAt),
        // then select a balanced recent window so a high-frequency product cannot
        // occupy the entire archive screen.
        val sortedRecords = records.sortedWith(
            compareByDescending<DashboardArchiveHistoryRecord> {
                it.savedAtEpochMs ?: it.identity.drawAt.toEpochMilli()
            }.thenByDescending { it.identity.drawAt }
        )
        val selectedByProduct = products.associate { product ->
            val productRows = sortedRecords.filter {
                it.identity.productId == product.productId
            }
            val selectedRows = if (product.productId == LotteryProduct.LOTTO_5_35.productId) {
                // Lotto is one combined history pool, but both session identities
                // remain visible: at most five recent rows from each session.
                val rowsBySlot = product.drawSlots.map { slot ->
                    productRows.filter { it.identity.drawSlot == slot.slotId }
                        .take(LOTTO_RECENT_RECORDS_PER_SLOT)
                }
                buildList {
                    repeat(LOTTO_RECENT_RECORDS_PER_SLOT) { index ->
                        rowsBySlot.forEach { slotRows ->
                            slotRows.getOrNull(index)?.let(::add)
                        }
                    }
                }
            } else {
                productRows.take(RECENT_RECORDS_PER_PRODUCT)
            }
            product.productId to selectedRows
        }

        // Round-robin products in catalog order. This keeps every populated
        // product near the top while preserving newest-first order within each
        // product stream. The complete canonical archive and CSV export are untouched.
        val balancedRows = buildList {
            val rowCount = selectedByProduct.values.maxOfOrNull { it.size } ?: 0
            repeat(rowCount) { index ->
                products.forEach { product ->
                    selectedByProduct[product.productId]?.getOrNull(index)?.let(::add)
                }
            }
        }.take(MAX_RECENT_ARCHIVE_RECORDS)

        val latestRecords = balancedRows.map { row ->
            DashboardArchiveRecord(
                identity = row.identity,
                payload = row.payload,
                savedAtEpochMs = row.savedAtEpochMs,
                evidenceCount = row.evidenceCount
            )
        }

        return DashboardArchiveOverview(
            totalRecords = historyStats.recordCount,
            productCounts = productCounts,
            oldestDrawAtEpochMs = historyStats.oldestDrawAtEpochMs,
            newestDrawAtEpochMs = historyStats.newestDrawAtEpochMs,
            latestSavedAtEpochMs = historyStats.lastSavedAtEpochMs,
            evidenceRecordCount = evidenceStats.recordCount,
            evidenceRawBlobCount = evidenceStats.rawBlobCount,
            canonicalEvidenceReferenceCount = historyStats.evidenceReferenceCount,
            evidenceStorageBytes = evidenceStats.totalBytes,
            databaseBytes = historyStats.databaseBytes,
            totalStorageBytes = historyStats.databaseBytes + evidenceStats.totalBytes,
            auditAttemptCount = historyStats.auditAttemptCount,
            latestAuditAtIso = historyStats.lastAuditAtIso,
            recentRecords = latestRecords
        )
    }

    private companion object {
        const val MAX_RECENT_ARCHIVE_RECORDS = 50
        const val RECENT_RECORDS_PER_PRODUCT = 10
        const val LOTTO_RECENT_RECORDS_PER_SLOT = 5
    }
}
