package com.lotosi.app.data

import com.lotosi.app.domain.LotteryResultPayloadCanonicalizer
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.LOTOSITime
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.DrawIdSequenceAuditor
import com.lotosi.app.domain.SourceEvidenceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant

/**
 * Production adapter for one allowlisted provider. It never normalizes or
 * persists results itself: the parser returns a capture for quorum admission.
 */
class HttpPrimarySourceAdapter(
    override val source: PrimarySource,
    private val http: PrimarySourceHttpFetcher,
    private val parser: PrimarySourceHtmlParser,
    private val clock: () -> Instant = Instant::now,
    private val evidenceStore: SourceEvidenceStore? = null,
    private val rawCaptureClient: RawWebsiteCaptureClient? = null
) : PrimarySourceAdapter, PrimarySourceDiscoveryAdapter {
    init {
        require(source in PrimarySource.ACTIVE_PRIMARY_SOURCES) {
            "Only active primary providers can be instantiated as HTTP adapters."
        }
    }

    override suspend fun discover(query: PrimarySourceDiscoveryQuery): SourceFetchResult {
        if (source == PrimarySource.VIETVUDANH_GITHUB) {
            return discoverVietVuDanh(query)
        }
        withContext(Dispatchers.IO) { persistedTargetCapture(query) }?.let { return it }
        val endpoint = when (val resolution = PrimarySourceEndpointResolver.resolveDiscovery(
            source = source,
            productId = query.productId,
            localDate = query.localDate,
            drawSlot = query.drawSlot,
            targetDrawId = query.targetDrawId
        )) {
            is PrimarySourceEndpointResolution.Resolved -> resolution.url
            is PrimarySourceEndpointResolution.Rejected -> return SourceFetchResult.Invalid(resolution.reason)
        }
        return when (val response = http.fetch(source, endpoint)) {
            is PrimarySourceHttpResult.Success -> parser.parseDiscovery(
                source = source,
                query = query,
                sourceUrl = response.response.finalUrl,
                rawEvidence = response.response.body,
                retrievedAt = clock(),
                requestedUrl = response.response.requestedUrl,
                httpStatusCode = response.response.statusCode,
                responseHeaders = response.response.responseHeaders
            )
            PrimarySourceHttpResult.NotPublished -> SourceFetchResult.NotPublished
            is PrimarySourceHttpResult.Unavailable -> SourceFetchResult.Unavailable(response.reason)
            is PrimarySourceHttpResult.Invalid -> SourceFetchResult.Invalid(response.reason)
        }
    }

    /**
     * Reuse a previously verified immutable capture for an exact natural draw ID.
     * A product-index observation alone is not enough: the stored raw body is
     * re-parsed against its persisted exact identity before it is returned.
     */
    private fun persistedTargetCapture(
        query: PrimarySourceDiscoveryQuery
    ): SourceFetchResult? {
        val targetDrawId = query.targetDrawId ?: return null
        val store = evidenceStore ?: return null
        if (!DrawIdSequenceAuditor.isNaturalDrawId(targetDrawId)) return null

        val product = com.lotosi.app.domain.LotteryProduct.entries
            .singleOrNull { it.productId == query.productId } ?: return null
        val lottoAllSessions = product.productId == "LOTTO_5_35" &&
            query.drawSlot == com.lotosi.app.domain.DatasetSnapshotScope.ALL_SESSIONS

        val matches = store.findRecords { observation ->
            val identity = observation.identity
            observation.source == source &&
                identity.productId == query.productId &&
                DrawIdSequenceAuditor.isNaturalDrawId(identity.drawId) &&
                DrawIdSequenceAuditor.compareNaturalDrawIds(identity.drawId, targetDrawId) == 0 &&
                (lottoAllSessions || identity.drawSlot == query.drawSlot) &&
                (query.localDate == null ||
                    identity.drawAt.atZone(PrimarySourceEndpointResolver.LOTOSI_ZONE).toLocalDate() == query.localDate)
        }

        if (matches.isEmpty()) return null
        val canonicalEvidence = matches.map { stored ->
            LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                query.productId,
                stored.observation.normalizedResult
            )?.let { normalizedKey -> stored.observation.identity to normalizedKey }
        }
        // Do not silently discard malformed persisted observations: an invalid
        // duplicate beside a valid record is still conflicting evidence.
        if (canonicalEvidence.any { it == null } ||
            canonicalEvidence.filterNotNull().distinct().size != 1
        ) {
            return SourceFetchResult.Invalid(
                "Persisted source evidence contains conflicting identities or payloads for this exact draw ID."
            )
        }

        val stored = matches.maxByOrNull { it.observation.retrievedAt } ?: return null
        return when (val parsed = parser.parse(
            source = source,
            identity = stored.observation.identity,
            sourceUrl = stored.sourceUrl,
            rawEvidence = stored.rawEvidence,
            retrievedAt = stored.observation.retrievedAt,
            requestedUrl = stored.requestedUrl,
            httpStatusCode = stored.httpStatusCode,
            responseHeaders = stored.responseHeaders
        )) {
            is SourceFetchResult.Found -> {
                val parsedKey = LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                    query.productId,
                    parsed.capture.observation.normalizedResult
                )
                val storedKey = LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                    query.productId,
                    stored.observation.normalizedResult
                )
                if (parsedKey == null || parsedKey != storedKey ||
                    parsed.capture.observation.sha256 != stored.observation.sha256
                ) {
                    SourceFetchResult.Invalid(
                        "Persisted raw evidence no longer reproduces its immutable identity, payload or digest."
                    )
                } else {
                    SourceFetchResult.Found(
                        parsed.capture.copy(visibleDrawIds = listOf(stored.observation.identity.drawId))
                    )
                }
            }
            SourceFetchResult.NotPublished ->
                SourceFetchResult.Invalid("Persisted exact-draw evidence unexpectedly parsed as NOT_PUBLISHED.")
            is SourceFetchResult.Unavailable -> parsed
            is SourceFetchResult.Invalid -> parsed
        }
    }

    override suspend fun fetch(identity: DrawIdentity): SourceFetchResult {
        if (source == PrimarySource.VIETVUDANH_GITHUB) {
            persistedVietVuDanhCapture(identity)?.let { return it }
            return when (val response = fetchVietVuDanhFile(identity.productId)) {
                is PrimarySourceHttpResult.Success -> {
                    if (HttpAgeHeaderValidator.inspect(response.response.responseHeaders) is HttpAgeHeaderStatus.Invalid) {
                        SourceFetchResult.Invalid("VietVuDanh response has invalid Age metadata.")
                    } else {
                        parseVietVuDanhForIdentity(
                            productId = identity.productId,
                            targetIdentity = identity,
                            body = response.response.body,
                            retrievedAt = clock(),
                            sourceUrl = response.response.finalUrl,
                            requestedUrl = response.response.requestedUrl,
                            httpStatusCode = response.response.statusCode,
                            responseHeaders = response.response.responseHeaders
                        )
                    }
                }
                PrimarySourceHttpResult.NotPublished -> SourceFetchResult.NotPublished
                is PrimarySourceHttpResult.Unavailable -> SourceFetchResult.Unavailable(response.reason)
                is PrimarySourceHttpResult.Invalid -> SourceFetchResult.Invalid(response.reason)
            }
        }
        val endpoint = when (val resolution = PrimarySourceEndpointResolver.resolve(source, identity)) {
            is PrimarySourceEndpointResolution.Resolved -> resolution.url
            is PrimarySourceEndpointResolution.Rejected -> return SourceFetchResult.Invalid(resolution.reason)
        }
        return when (val response = http.fetch(source, endpoint)) {
            is PrimarySourceHttpResult.Success -> parser.parse(
                source = source,
                identity = identity,
                sourceUrl = response.response.finalUrl,
                rawEvidence = response.response.body,
                retrievedAt = clock(),
                requestedUrl = response.response.requestedUrl,
                httpStatusCode = response.response.statusCode,
                responseHeaders = response.response.responseHeaders
            )
            PrimarySourceHttpResult.NotPublished -> SourceFetchResult.NotPublished
            is PrimarySourceHttpResult.Unavailable -> SourceFetchResult.Unavailable(response.reason)
            is PrimarySourceHttpResult.Invalid -> SourceFetchResult.Invalid(response.reason)
        }
    }

    private suspend fun discoverVietVuDanh(query: PrimarySourceDiscoveryQuery): SourceFetchResult {
        val product = LotteryProduct.entries.singleOrNull { it.productId == query.productId }
            ?: return SourceFetchResult.Invalid("Unknown LOTOSI product for VietVuDanh JSONL.")
        val lotto = product == LotteryProduct.LOTTO_5_35
        if (lotto && (query.targetDrawId == null || query.localDate == null ||
                product.drawSlots.none { it.slotId == query.drawSlot }
        )) {
            return SourceFetchResult.Invalid(
                "VietVuDanh JSONL does not publish Lotto session; an exact Draw ID, date and independently selected slot are required."
            )
        }

        if (query.targetDrawId != null) {
            persistedVietVuDanhCaptureForQuery(query)?.let { return it }
        }

        val requestedIdentity = if (lotto) {
            val slot = product.drawSlots.single { it.slotId == query.drawSlot }
            DrawIdentity(
                productId = product.productId,
                drawId = requireNotNull(query.targetDrawId),
                drawAt = requireNotNull(query.localDate).atTime(slot.windowStart)
                    .atZone(LOTOSITime.zoneId).toInstant(),
                drawSlot = slot.slotId
            )
        } else null

        val response = fetchVietVuDanhFile(product.productId)
        return when (response) {
            is PrimarySourceHttpResult.Success -> {
                if (HttpAgeHeaderValidator.inspect(response.response.responseHeaders) is HttpAgeHeaderStatus.Invalid) {
                    return SourceFetchResult.Invalid("VietVuDanh response has invalid Age metadata.")
                }
                val records = runCatching {
                    VietVuDanhJsonlParser.parse(product.productId, response.response.body)
                }.getOrElse { error ->
                    return SourceFetchResult.Invalid(
                        "VietVuDanh JSONL parse failed: ${error.message ?: error.javaClass.simpleName}"
                    )
                }
                val candidates = records.filter { record ->
                    (query.targetDrawId == null ||
                        DrawIdSequenceAuditor.compareNaturalDrawIds(record.drawId, query.targetDrawId) == 0) &&
                        (query.localDate == null || record.drawDate == query.localDate)
                }
                val record = when {
                    requestedIdentity != null -> candidates.singleOrNull()
                    query.targetDrawId != null -> candidates.singleOrNull()
                    else -> candidates.maxByOrNull { it.drawId.toLong() }
                } ?: return if (candidates.isEmpty()) SourceFetchResult.NotPublished
                else SourceFetchResult.Invalid("VietVuDanh JSONL has an ambiguous target draw.")
                val identity = requestedIdentity ?: VietVuDanhJsonlParser
                    .bindToKnownIdentity(record, emptyList(), clock())
                    ?.observation?.identity
                    ?: return SourceFetchResult.Invalid(
                        "VietVuDanh JSONL cannot infer a multi-session draw identity without another provider."
                    )
                runCatching {
                    SourceFetchResult.Found(
                        VietVuDanhJsonlParser.toCapture(
                            record = record,
                            identity = identity.copy(drawId = record.drawId),
                            retrievedAt = clock(),
                            sourceUrl = response.response.finalUrl,
                            requestedUrl = response.response.requestedUrl,
                            httpStatusCode = response.response.statusCode,
                            responseHeaders = response.response.responseHeaders
                        )
                    )
                }.getOrElse { error ->
                    SourceFetchResult.Invalid("VietVuDanh exact identity binding failed: ${error.message}")
                }
            }
            PrimarySourceHttpResult.NotPublished -> SourceFetchResult.NotPublished
            is PrimarySourceHttpResult.Unavailable -> SourceFetchResult.Unavailable(response.reason)
            is PrimarySourceHttpResult.Invalid -> SourceFetchResult.Invalid(response.reason)
        }
    }

    private fun persistedVietVuDanhCaptureForQuery(
        query: PrimarySourceDiscoveryQuery
    ): SourceFetchResult? {
        val store = evidenceStore ?: return null
        val product = LotteryProduct.entries.singleOrNull { it.productId == query.productId } ?: return null
        val slotId = when {
            product == LotteryProduct.LOTTO_5_35 -> query.drawSlot
            else -> product.drawSlots.singleOrNull()?.slotId ?: return null
        }
        if (product == LotteryProduct.LOTTO_5_35 &&
            product.drawSlots.none { it.slotId == slotId }
        ) return null
        val matches = store.findRecords { observation ->
            observation.source == PrimarySource.VIETVUDANH_GITHUB &&
                observation.identity.productId == query.productId &&
                DrawIdSequenceAuditor.compareNaturalDrawIds(
                    observation.identity.drawId, requireNotNull(query.targetDrawId)
                ) == 0 &&
                observation.identity.drawSlot == slotId &&
                (query.localDate == null ||
                    observation.identity.drawAt.atZone(LOTOSITime.zoneId).toLocalDate() == query.localDate)
        }
        if (matches.isEmpty()) return null
        val identities = matches.map { it.observation.identity }.distinct()
        if (identities.size != 1) {
            return SourceFetchResult.Invalid("Persisted VietVuDanh evidence has conflicting identities for this Draw ID.")
        }
        return persistedVietVuDanhCapture(identities.single())
    }

    private suspend fun fetchVietVuDanhFile(productId: String): PrimarySourceHttpResult {
        val url = VietVuDanhJsonlParser.urlFor(productId)
        val rawClient = rawCaptureClient
        if (rawClient == null) return http.fetch(source, url)
        return when (val result = rawClient.fetch(
            url = url,
            source = PrimarySource.VIETVUDANH_GITHUB,
            productId = productId,
            role = RawWebsiteCaptureRole.DISCOVERY_INDEX
        )) {
            is RawWebsiteFetchResult.Success -> PrimarySourceHttpResult.Success(
                PrimarySourceHttpResponse(
                    requestedUrl = result.capture.requestedUrl,
                    finalUrl = result.capture.finalUrl,
                    statusCode = result.capture.httpStatus,
                    contentType = result.capture.contentType,
                    body = result.capture.body,
                    responseHeaders = result.capture.responseHeaders
                )
            )
            is RawWebsiteFetchResult.Failure -> PrimarySourceHttpResult.Unavailable(result.reason)
        }
    }

    private fun parseVietVuDanhForIdentity(
        productId: String,
        targetIdentity: DrawIdentity,
        body: ByteArray,
        retrievedAt: Instant,
        sourceUrl: String,
        requestedUrl: String,
        httpStatusCode: Int,
        responseHeaders: Map<String, String>
    ): SourceFetchResult {
        val records = runCatching { VietVuDanhJsonlParser.parse(productId, body) }
            .getOrElse { error ->
                return SourceFetchResult.Invalid(
                    "VietVuDanh JSONL parse failed: ${error.message ?: error.javaClass.simpleName}"
                )
            }
        val localDate = targetIdentity.drawAt.atZone(LOTOSITime.zoneId).toLocalDate()
        val matches = records.filter { record ->
            DrawIdSequenceAuditor.compareNaturalDrawIds(record.drawId, targetIdentity.drawId) == 0 &&
                record.drawDate == localDate
        }
        val record = matches.singleOrNull()
            ?: return if (matches.isEmpty()) SourceFetchResult.NotPublished
            else SourceFetchResult.Invalid("VietVuDanh JSONL contains an ambiguous exact Draw ID.")
        return runCatching {
            SourceFetchResult.Found(
                VietVuDanhJsonlParser.toCapture(
                    record = record,
                    identity = targetIdentity.copy(drawId = record.drawId),
                    retrievedAt = retrievedAt,
                    sourceUrl = sourceUrl,
                    requestedUrl = requestedUrl,
                    httpStatusCode = httpStatusCode,
                    responseHeaders = responseHeaders
                )
            )
        }.getOrElse { error ->
            SourceFetchResult.Invalid("VietVuDanh exact identity binding failed: ${error.message}")
        }
    }

    private fun persistedVietVuDanhCapture(identity: DrawIdentity): SourceFetchResult? {
        val store = evidenceStore ?: return null
        val matches = store.findRecords { observation ->
            observation.source == PrimarySource.VIETVUDANH_GITHUB &&
                observation.identity.productId == identity.productId &&
                DrawIdSequenceAuditor.compareNaturalDrawIds(
                    observation.identity.drawId, identity.drawId
                ) == 0 &&
                observation.identity.drawSlot == identity.drawSlot &&
                observation.identity.drawAt.atZone(LOTOSITime.zoneId).toLocalDate() ==
                    identity.drawAt.atZone(LOTOSITime.zoneId).toLocalDate()
        }
        if (matches.isEmpty()) return null
        val normalized = matches.mapNotNull { record ->
            LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                identity.productId, record.observation.normalizedResult
            )
        }.distinct()
        val identities = matches.map { it.observation.identity }.distinct()
        val storedIdentity = identities.singleOrNull()
        if (normalized.size != 1 || storedIdentity == null ||
            storedIdentity.productId != identity.productId ||
            DrawIdSequenceAuditor.compareNaturalDrawIds(storedIdentity.drawId, identity.drawId) != 0 ||
            storedIdentity.drawSlot != identity.drawSlot ||
            storedIdentity.drawAt.atZone(LOTOSITime.zoneId).toLocalDate() !=
                identity.drawAt.atZone(LOTOSITime.zoneId).toLocalDate()
        ) {
            return SourceFetchResult.Invalid("Persisted VietVuDanh evidence conflicts for this exact draw identity.")
        }
        val stored = matches.maxByOrNull { it.observation.retrievedAt } ?: return null
        val record = runCatching {
            VietVuDanhJsonlParser.parse(identity.productId, stored.rawEvidence).single()
        }.getOrElse {
            return SourceFetchResult.Invalid("Persisted VietVuDanh JSONL line is malformed.")
        }
        val parsedKey = record.normalizedResult
        val storedKey = LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
            identity.productId, stored.observation.normalizedResult
        )
        if (parsedKey != storedKey) {
            return SourceFetchResult.Invalid("Persisted VietVuDanh line no longer reproduces its source result.")
        }
        return runCatching {
            val restored = VietVuDanhJsonlParser.toCapture(
                record = record,
                identity = stored.observation.identity,
                retrievedAt = stored.observation.retrievedAt,
                sourceUrl = stored.sourceUrl,
                requestedUrl = stored.requestedUrl,
                httpStatusCode = stored.httpStatusCode,
                responseHeaders = stored.responseHeaders
            )
            if (restored.observation.sha256 != stored.observation.sha256 ||
                restored.observation.identity != stored.observation.identity
            ) {
                SourceFetchResult.Invalid("Persisted VietVuDanh raw-line digest or identity does not match.")
            } else {
                SourceFetchResult.Found(restored)
            }
        }.getOrElse {
            SourceFetchResult.Invalid("Persisted VietVuDanh identity could not be restored.")
        }
    }
}
