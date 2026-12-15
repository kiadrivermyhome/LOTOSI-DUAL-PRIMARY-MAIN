package com.lotosi.app.data

import com.lotosi.app.domain.DatasetSnapshotScope
import com.lotosi.app.domain.DrawIdSequenceAuditor
import com.lotosi.app.domain.LotteryProduct
import java.time.Instant

/**
 * Read-only audit of persisted UNPARSED discovery captures.
 *
 * It never fetches the network, writes evidence, or admits Canonical History.
 * Candidate counts are parser output, not DOM counts and not Canonical TRUE.
 */
data class RawWebsiteCaptureInventoryRow(
    val source: PrimarySource,
    val productId: String,
    val captureCount: Int,
    val unreadableCaptureCount: Int,
    val parsedCandidateCount: Int,
    val distinctNaturalDrawIdCount: Int,
    val ambiguousNaturalDrawIds: List<String>,
    val parseFailureCount: Int
)

data class RawWebsiteCaptureInventoryReport(
    val totalStoredCaptureFiles: Int,
    val readableCaptureCount: Int,
    val unreadableCaptureCount: Int,
    val discoveryCaptureCount: Int,
    val datedResultCaptureCount: Int,
    val legacyOrMissingProvenanceCount: Int,
    val rows: List<RawWebsiteCaptureInventoryRow>
)

class RawWebsiteCaptureInventory(
    private val store: RawWebsiteCaptureStore,
    private val parser: PrimarySourceBatchParser
) {
    fun inspect(): RawWebsiteCaptureInventoryReport {
        val ids = store.listCaptureIds()
        val captures = ids.mapNotNull { id -> store.read(id) }
        val unreadable = ids.size - captures.size
        val legacy = captures.count {
            it.source == null || it.productId == null || it.role == null
        }
        val discovery = captures.filter {
            it.role == RawWebsiteCaptureRole.DISCOVERY_INDEX &&
                it.source != null && it.source in PrimarySource.ACTIVE_PRIMARY_SOURCES &&
                it.productId != null && it.productId in LotteryProduct.entries.map(LotteryProduct::productId)
        }
        val dated = captures.count { it.role == RawWebsiteCaptureRole.DATED_RESULT }
        val rows = PrimarySource.ACTIVE_PRIMARY_SOURCES.flatMap { source ->
            LotteryProduct.entries.map { product ->
                val matching = discovery.filter {
                    it.source == source && it.productId == product.productId
                }
                val parsed = matching.mapNotNull { capture ->
                    runCatching {
                        parser.parseDiscoveryBatch(
                            source = source,
                            query = PrimarySourceDiscoveryQuery(
                                productId = product.productId,
                                localDate = null,
                                drawSlot = if (product == LotteryProduct.LOTTO_5_35) {
                                    DatasetSnapshotScope.ALL_SESSIONS
                                } else {
                                    product.drawSlots.single().slotId
                                }
                            ),
                            sourceUrl = capture.finalUrl,
                            rawEvidence = capture.body,
                            retrievedAt = capture.retrievedAt,
                            requestedUrl = capture.requestedUrl,
                            httpStatusCode = capture.httpStatus,
                            responseHeaders = capture.responseHeaders
                        )
                    }.getOrNull()
                }
                val parseFailures = matching.size - parsed.size
                val candidates = parsed.flatten()
                    .filter { DrawIdSequenceAuditor.isNaturalDrawId(it.observation.identity.drawId) }
                val byNumericId = candidates.groupBy {
                    it.observation.identity.drawId.toBigInteger()
                }
                val ambiguous = byNumericId.filterValues { entries ->
                    entries.map { it.observation.identity }.distinct().size > 1
                }.keys.map { it.toString() }.sorted()
                RawWebsiteCaptureInventoryRow(
                    source = source,
                    productId = product.productId,
                    captureCount = matching.size,
                    unreadableCaptureCount = 0,
                    parsedCandidateCount = candidates.size,
                    distinctNaturalDrawIdCount = byNumericId.size,
                    ambiguousNaturalDrawIds = ambiguous,
                    parseFailureCount = parseFailures
                )
            }
        }
        return RawWebsiteCaptureInventoryReport(
            totalStoredCaptureFiles = ids.size,
            readableCaptureCount = captures.size,
            unreadableCaptureCount = unreadable,
            discoveryCaptureCount = discovery.size,
            datedResultCaptureCount = dated,
            legacyOrMissingProvenanceCount = legacy,
            rows = rows
        )
    }
}
