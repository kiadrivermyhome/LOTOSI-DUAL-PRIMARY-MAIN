package com.lotosi.app.data

import com.lotosi.app.domain.DatasetSnapshotScope
import com.lotosi.app.domain.DrawIdSequenceAuditor
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LotteryProduct
import java.math.BigInteger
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
    val parsedCandidateCount: Int,
    val distinctNaturalDrawIdCount: Int,
    val unambiguousNaturalDrawIdCount: Int,
    val contiguousLatestDrawCount: Int,
    val latestNaturalDrawId: String?,
    val ambiguousNaturalDrawIds: List<String>,
    val conflictingPayloadDrawIds: List<String>,
    val parseFailureCount: Int,
    val accessThrottleCaptureCount: Int
)

object RawWebsiteCaptureInventoryPolicy {
    const val MINIMUM_ACCEPTED_RAW_DRAW_COUNT = 199
    const val MAXIMUM_RAW_DRAW_COUNT = 200
}

data class RawWebsiteCaptureProductCoverage(
    val productId: String,
    val candidateObservationCount: Int,
    val distinctNaturalDrawIdCount: Int,
    val unambiguousNaturalDrawIdCount: Int,
    val latestNaturalDrawId: String?,
    val contiguousLatestDrawCount: Int,
    val ambiguousNaturalDrawIds: List<String>,
    val conflictingPayloadDrawIds: List<String>,
    /** Minimum continuous RAW window accepted for this stage. */
    val minimumAcceptedDrawCount: Int = RawWebsiteCaptureInventoryPolicy.MINIMUM_ACCEPTED_RAW_DRAW_COUNT,
    /** Hard ceiling; collecting more history is outside this intake scope. */
    val maximumCaptureDrawCount: Int = RawWebsiteCaptureInventoryPolicy.MAXIMUM_RAW_DRAW_COUNT
) {
    val targetReached: Boolean
        get() = contiguousLatestDrawCount >= minimumAcceptedDrawCount &&
            contiguousLatestDrawCount <= maximumCaptureDrawCount
}

data class RawWebsiteCaptureInventoryReport(
    val totalStoredCaptureFiles: Int,
    val readableCaptureCount: Int,
    val unreadableCaptureCount: Int,
    val discoveryCaptureCount: Int,
    val datedResultCaptureCount: Int,
    val legacyOrMissingProvenanceCount: Int,
    val rawBodyBlobCount: Int,
    val rawStorageBytes: Long,
    val rows: List<RawWebsiteCaptureInventoryRow>,
    val products: List<RawWebsiteCaptureProductCoverage>
)

class RawWebsiteCaptureInventory(
    private val store: RawWebsiteCaptureStore,
    private val parser: PrimarySourceBatchParser
) {
    fun inspect(): RawWebsiteCaptureInventoryReport {
        val ids = store.listCaptureIds()
        val captures = ids.mapNotNull(store::read)
        val unreadable = ids.size - captures.size
        val legacy = captures.count {
            it.source == null || it.productId == null || it.role == null
        }
        val products = LotteryProduct.entries
        val allowedProductIds = products.map(LotteryProduct::productId).toSet()
        val discovery = captures.filter {
            it.role == RawWebsiteCaptureRole.DISCOVERY_INDEX &&
                it.source != null && it.source in PrimarySource.ACTIVE_PRIMARY_SOURCES &&
                it.productId != null && it.productId in allowedProductIds &&
                it.identity == null
        }
        val datedCaptures = captures.filter {
            it.role == RawWebsiteCaptureRole.DATED_RESULT &&
                it.source != null && it.source in PrimarySource.ACTIVE_PRIMARY_SOURCES &&
                it.productId != null && it.productId in allowedProductIds &&
                it.identity != null
        }
        val dated = captures.count { it.role == RawWebsiteCaptureRole.DATED_RESULT }

        // Parse each persisted body exactly once. Inventory is offline and read-only;
        // the same production parser is used, including its full DrawIdentity rules.
        val parsedBySourceProduct = linkedMapOf<Pair<PrimarySource, String>, List<PrimarySourceCapture>>()
        val rowCaptureCounts = linkedMapOf<Pair<PrimarySource, String>, Int>()
        val rowParseFailures = linkedMapOf<Pair<PrimarySource, String>, Int>()
        val rowThrottleCounts = linkedMapOf<Pair<PrimarySource, String>, Int>()

        // Parse HTML providers first so VietVuDanh's date/ID-only rows can
        // bind Lotto sessions to independently observed exact identities.
        val inventorySources = PrimarySource.ACTIVE_PRIMARY_SOURCES
            .filter { it != PrimarySource.VIETVUDANH_GITHUB } +
            PrimarySource.VIETVUDANH_GITHUB

        inventorySources.forEach { source ->
            products.forEach { product ->
                val key = source to product.productId
                val matchingDiscovery = discovery.filter {
                    it.source == source && it.productId == product.productId
                }
                val matchingDated = datedCaptures.filter {
                    it.source == source && it.productId == product.productId
                }
                rowCaptureCounts[key] = matchingDiscovery.size + matchingDated.size
                var failures = 0
                var throttles = 0
                val parsed = mutableListOf<PrimarySourceCapture>()
                matchingDiscovery.forEach { capture ->
                    if (isProviderAccessThrottlePage(capture.body)) {
                        throttles++
                    } else if (HttpAgeHeaderValidator.inspect(capture.responseHeaders) is HttpAgeHeaderStatus.Invalid) {
                        failures++
                    } else if (source == PrimarySource.VIETVUDANH_GITHUB) {
                        val jsonlRecords = runCatching {
                            VietVuDanhJsonlParser.parse(product.productId, capture.body)
                        }.getOrElse {
                            failures++
                            emptyList()
                        }
                        val independentlyObservedIdentities = parsedBySourceProduct
                            .filterKeys { (candidateSource, candidateProduct) ->
                                candidateProduct == product.productId &&
                                    candidateSource != PrimarySource.VIETVUDANH_GITHUB
                            }
                            .values
                            .flatten()
                            .map { it.observation.identity }
                            .distinct()
                        val bound = jsonlRecords.mapNotNull { record ->
                            VietVuDanhJsonlParser.bindToKnownIdentity(
                                record = record,
                                knownIdentities = independentlyObservedIdentities,
                                retrievedAt = capture.retrievedAt,
                                sourceUrl = capture.finalUrl,
                                requestedUrl = capture.requestedUrl,
                                httpStatusCode = capture.httpStatus,
                                responseHeaders = capture.responseHeaders
                            )
                        }
                        failures += jsonlRecords.size - bound.size
                        parsed += bound
                    } else {
                        val result = runCatching {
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
                        }
                        if (result.isSuccess) {
                            val pageCandidates = result.getOrDefault(emptyList())
                            if (pageCandidates.isEmpty()) failures++
                            parsed += pageCandidates
                        } else {
                            failures++
                        }
                    }
                }
                // Dated-result captures are already targeted evidence, not merely
                // file counts. Re-parse them against their persisted exact identity
                // and include only a successful schema/identity-validated result.
                matchingDated.forEach { capture ->
                    val identity = capture.identity ?: run {
                        failures++
                        return@forEach
                    }
                    if (isProviderAccessThrottlePage(capture.body)) {
                        throttles++
                    } else {
                        val localDate = identity.drawAt.atZone(
                            com.lotosi.app.domain.LOTOSITime.zoneId
                        ).toLocalDate()
                        val result = runCatching {
                            parser.parseDiscovery(
                                source = source,
                                query = PrimarySourceDiscoveryQuery(
                                    productId = product.productId,
                                    localDate = localDate,
                                    drawSlot = identity.drawSlot
                                ),
                                sourceUrl = capture.finalUrl,
                                rawEvidence = capture.body,
                                retrievedAt = capture.retrievedAt,
                                requestedUrl = capture.requestedUrl,
                                httpStatusCode = capture.httpStatus,
                                responseHeaders = capture.responseHeaders
                            )
                        }
                        when (val parsedResult = result.getOrNull()) {
                            is SourceFetchResult.Found -> parsed += parsedResult.capture
                            else -> failures++
                        }
                    }
                }
                parsedBySourceProduct[key] = parsed
                rowParseFailures[key] = failures
                rowThrottleCounts[key] = throttles
            }
        }

        val rows = PrimarySource.ACTIVE_PRIMARY_SOURCES.flatMap { source ->
            products.map { product ->
                val key = source to product.productId
                summarize(
                    source = source,
                    productId = product.productId,
                    captureCount = rowCaptureCounts[key] ?: 0,
                    captures = parsedBySourceProduct[key].orEmpty(),
                    parseFailureCount = rowParseFailures[key] ?: 0,
                    accessThrottleCaptureCount = rowThrottleCounts[key] ?: 0
                )
            }
        }

        val productCoverage = products.map { product ->
            summarizeProduct(
                productId = product.productId,
                captures = PrimarySource.ACTIVE_PRIMARY_SOURCES.flatMap { source ->
                    parsedBySourceProduct[source to product.productId].orEmpty()
                }
            )
        }

        val fileStore = store as? FileRawWebsiteCaptureRepository
        return RawWebsiteCaptureInventoryReport(
            totalStoredCaptureFiles = ids.size,
            readableCaptureCount = captures.size,
            unreadableCaptureCount = unreadable,
            discoveryCaptureCount = discovery.size,
            datedResultCaptureCount = dated,
            legacyOrMissingProvenanceCount = legacy,
            rawBodyBlobCount = fileStore?.bodyBlobCount() ?: 0,
            rawStorageBytes = fileStore?.storageBytes() ?: 0L,
            rows = rows,
            products = productCoverage
        )
    }

    private fun summarize(
        source: PrimarySource,
        productId: String,
        captureCount: Int,
        captures: List<PrimarySourceCapture>,
        parseFailureCount: Int,
        accessThrottleCaptureCount: Int
    ): RawWebsiteCaptureInventoryRow {
        val candidates = naturalCandidates(captures)
        val byNumericId = candidates.groupBy {
            it.observation.identity.drawId.toBigInteger()
        }
        val ambiguous = ambiguousIds(byNumericId)
        val unambiguous = byNumericId.keys.filterNot { it in ambiguous }.toSet()
        // RAW coverage measures whether a natural provider Draw ID was observed.
        // Identity/payload conflicts remain visible in separate audit fields and
        // are filtered before Canonical admission, not during RAW depth counting.
        val contiguous = contiguousLatestCount(byNumericId.keys)
        val latestId = latestDrawId(candidates)
        return RawWebsiteCaptureInventoryRow(
            source = source,
            productId = productId,
            captureCount = captureCount,
            parsedCandidateCount = candidates.size,
            distinctNaturalDrawIdCount = byNumericId.size,
            unambiguousNaturalDrawIdCount = unambiguous.size,
            contiguousLatestDrawCount = contiguous,
            latestNaturalDrawId = latestId,
            ambiguousNaturalDrawIds = labelsForIds(byNumericId, ambiguous),
            conflictingPayloadDrawIds = conflictingPayloadIds(candidates),
            parseFailureCount = parseFailureCount,
            accessThrottleCaptureCount = accessThrottleCaptureCount
        )
    }

    private fun summarizeProduct(
        productId: String,
        captures: List<PrimarySourceCapture>
    ): RawWebsiteCaptureProductCoverage {
        val candidates = naturalCandidates(captures)
        val byNumericId = candidates.groupBy {
            it.observation.identity.drawId.toBigInteger()
        }
        val ambiguous = ambiguousIds(byNumericId)
        val unambiguous = byNumericId.keys.filterNot { it in ambiguous }.toSet()
        return RawWebsiteCaptureProductCoverage(
            productId = productId,
            candidateObservationCount = candidates.size,
            distinctNaturalDrawIdCount = byNumericId.size,
            unambiguousNaturalDrawIdCount = unambiguous.size,
            latestNaturalDrawId = latestDrawId(candidates),
            // Conflict flags do not reduce RAW sequence depth; they remain
            // independent blockers for the later Canonical verification gate.
            contiguousLatestDrawCount = contiguousLatestCount(byNumericId.keys),
            ambiguousNaturalDrawIds = labelsForIds(byNumericId, ambiguous),
            conflictingPayloadDrawIds = conflictingPayloadIds(candidates)
        )
    }

    private fun naturalCandidates(
        captures: List<PrimarySourceCapture>
    ): List<PrimarySourceCapture> = captures.filter {
        DrawIdSequenceAuditor.isNaturalDrawId(it.observation.identity.drawId)
    }

    /**
     * A numeric Draw ID is ambiguous when approved providers assign it to
     * different exact product/date/session identities. Leading-zero strings
     * are preserved in labels and are not rewritten.
     */
    private fun ambiguousIds(
        byNumericId: Map<BigInteger, List<PrimarySourceCapture>>
    ): Set<BigInteger> = byNumericId.filterValues { entries ->
        entries.map { it.observation.identity }.distinct().size > 1
    }.keys

    private fun labelsForIds(
        byNumericId: Map<BigInteger, List<PrimarySourceCapture>>,
        ambiguous: Set<BigInteger>
    ): List<String> = ambiguous.flatMap { numericId ->
        byNumericId[numericId].orEmpty().map { it.observation.identity.drawId }
    }.distinct().sortedWith(DrawIdSequenceAuditor::compareNaturalDrawIds)

    private fun conflictingPayloadIds(
        captures: List<PrimarySourceCapture>
    ): List<String> = captures.groupBy { it.observation.identity }
        .filterValues { entries ->
            entries.map { it.observation.normalizedResult }.distinct().size > 1
        }
        .keys.map { it.drawId }
        .distinct()
        .sortedWith(DrawIdSequenceAuditor::compareNaturalDrawIds)

    private fun latestDrawId(captures: List<PrimarySourceCapture>): String? =
        captures.maxByOrNull {
            it.observation.identity.drawId.toBigInteger()
        }?.observation?.identity?.drawId

    private fun contiguousLatestCount(ids: Set<BigInteger>): Int {
        val newest = ids.maxOrNull() ?: return 0
        var expected = newest
        var count = 0
        while (expected in ids && count < RawWebsiteCaptureInventoryPolicy.MAXIMUM_RAW_DRAW_COUNT) {
            count++
            expected -= BigInteger.ONE
        }
        return count
    }

}
