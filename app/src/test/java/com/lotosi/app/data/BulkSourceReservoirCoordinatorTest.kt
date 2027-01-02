package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.SourceObservation
import com.lotosi.app.domain.TwoOfThreeVerifier
import com.lotosi.app.domain.VerificationStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class BulkSourceReservoirCoordinatorTest {
    private val now = Instant.parse("2026-12-12T16:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    @Test
    fun foregroundAttemptObservesAnActiveBackgroundRunInsteadOfReplacingItsProgress() = runBlocking {
        val enteredFetch = CompletableDeferred<Unit>()
        val releaseFetch = CompletableDeferred<Unit>()
        val body = "<html><body>fixture</body></html>".toByteArray()
        val coordinator = BulkSourceReservoirCoordinator(
            getProductCatalog = GetProductCatalogUseCase(),
            httpFetcher = object : PrimarySourceHttpFetcher {
                override suspend fun fetch(source: PrimarySource, requestedUrl: String): PrimarySourceHttpResult {
                    enteredFetch.complete(Unit)
                    releaseFetch.await()
                    return PrimarySourceHttpResult.Success(
                        PrimarySourceHttpResponse(
                            requestedUrl = requestedUrl,
                            finalUrl = requestedUrl,
                            statusCode = 200,
                            contentType = "text/html",
                            body = body,
                            responseHeaders = emptyMap()
                        )
                    )
                }
            },
            parser = object : PrimarySourceBatchParser {
                override fun parseDiscoveryBatch(
                    source: PrimarySource,
                    query: PrimarySourceDiscoveryQuery,
                    sourceUrl: String,
                    rawEvidence: ByteArray,
                    retrievedAt: Instant,
                    requestedUrl: String,
                    httpStatusCode: Int,
                    responseHeaders: Map<String, String>
                ): List<PrimarySourceCapture> = emptyList()

                override fun parseDiscovery(
                    source: PrimarySource,
                    query: PrimarySourceDiscoveryQuery,
                    sourceUrl: String,
                    rawEvidence: ByteArray,
                    retrievedAt: Instant,
                    requestedUrl: String,
                    httpStatusCode: Int,
                    responseHeaders: Map<String, String>
                ): SourceFetchResult = error("Exact draw parsing is not expected for an empty index fixture.")
            },
            evidenceStore = RecordingEvidenceStore(),
            manualRefresh = RecordingManualRefreshRunner(),
            historyReader = EmptyCanonicalHistoryReader(),
            clock = clock,
            maxRecordsPerProduct = 200
        )

        val background = async { coordinator.run() }
        withTimeout(5_000) { enteredFetch.await() }
        assertTrue(coordinator.runProgress.value.isRunning)
        assertEquals(0, coordinator.runProgress.value.completedTasks)
        assertEquals(
            UpdateAllGamesRunResult.AlreadyRunning,
            coordinator.run()
        )
        assertTrue("The rejected overlapping attempt must not clear the active run snapshot.", coordinator.runProgress.value.isRunning)

        releaseFetch.complete(Unit)
        assertTrue(background.await() is UpdateAllGamesRunResult.Completed)
        assertTrue(!coordinator.runProgress.value.isRunning)
        assertEquals(5, coordinator.runProgress.value.completedTasks)
        assertTrue(coordinator.runProgress.value.completedAt != null)
    }

    @Test
    fun initialBootstrapReplaysPersistedRawBeforeHtmlProviderRequests() = runBlocking {
        val persisted = mutableListOf<RawWebsiteCapture>()
        PrimarySource.ACTIVE_PRIMARY_SOURCES
            .filter { it != PrimarySource.VIETVUDANH_GITHUB }
            .forEach { source ->
                LotteryProduct.entries.forEach { product ->
                    val body = "persisted-index:${source.name}:${product.productId}".toByteArray()
                    val digest = MessageDigest.getInstance("SHA-256").digest(body)
                        .joinToString("") { "%02x".format(it) }
                    persisted += RawWebsiteCapture(
                        requestedUrl = "https://example.invalid/${product.productId}",
                        finalUrl = "https://example.invalid/${product.productId}",
                        retrievedAt = now,
                        httpStatus = 200,
                        contentType = "text/html",
                        responseHeaders = emptyMap(),
                        body = body,
                        sha256 = digest,
                        source = source,
                        productId = product.productId,
                        role = RawWebsiteCaptureRole.DISCOVERY_INDEX,
                        identity = null
                    )
                }
            }
        val rawStore = RecordingRawCaptureStore(persisted)
        val rawClient = RawWebsiteCaptureClient(captureStore = rawStore)
        val providerRequests = mutableListOf<PrimarySource>()
        val fetcher = object : PrimarySourceHttpFetcher {
            override suspend fun fetch(
                source: PrimarySource,
                requestedUrl: String
            ): PrimarySourceHttpResult {
                providerRequests += source
                return PrimarySourceHttpResult.Unavailable("Unexpected provider request during offline RAW replay.")
            }
        }
        val parser = object : PrimarySourceBatchParser {
            override fun parseDiscoveryBatch(
                source: PrimarySource,
                query: PrimarySourceDiscoveryQuery,
                sourceUrl: String,
                rawEvidence: ByteArray,
                retrievedAt: Instant,
                requestedUrl: String,
                httpStatusCode: Int,
                responseHeaders: Map<String, String>
            ): List<PrimarySourceCapture> {
                val slot = if (query.productId == "LOTTO_5_35") "NIGHT_21" else "EVENING"
                val draw = identity(query.productId, idFor(query.productId), slot)
                return listOf(capture(
                    source, draw, sourceUrl, rawEvidence, retrievedAt,
                    requestedUrl, httpStatusCode, responseHeaders
                ))
            }

            override fun parseDiscovery(
                source: PrimarySource,
                query: PrimarySourceDiscoveryQuery,
                sourceUrl: String,
                rawEvidence: ByteArray,
                retrievedAt: Instant,
                requestedUrl: String,
                httpStatusCode: Int,
                responseHeaders: Map<String, String>
            ): SourceFetchResult = error("Exact draw parsing is not expected during bootstrap RAW replay.")
        }
        val gate = InMemorySourceIndexPollingGate().apply {
            // VietVuDanh uses its dedicated JSONL path; represent its bootstrap as already captured.
            LotteryProduct.entries.forEach { product ->
                markInitialBootstrapCaptured(product.productId, PrimarySource.VIETVUDANH_GITHUB)
            }
            // Provider cooldown must not suppress the already-persisted local RAW replay.
            PrimarySource.ACTIVE_PRIMARY_SOURCES
                .filter { it != PrimarySource.VIETVUDANH_GITHUB }
                .forEach { source -> markSourceThrottled(source, clock.millis()) }
        }
        val manual = RecordingManualRefreshRunner()
        val coordinator = BulkSourceReservoirCoordinator(
            getProductCatalog = GetProductCatalogUseCase(),
            httpFetcher = fetcher,
            rawCaptureClient = rawClient,
            parser = parser,
            evidenceStore = RecordingEvidenceStore(),
            manualRefresh = manual,
            historyReader = EmptyCanonicalHistoryReader(),
            clock = clock,
            maxRecordsPerProduct = 200,
            sourceIndexPollingGate = gate
        )

        val result = coordinator.run()

        assertTrue(result is UpdateAllGamesRunResult.Completed)
        // The dedicated VietVuDanh JSONL path is intentionally fetched separately;
        // no HTML provider may be called while its complete local RAW inventory is replayed.
        assertEquals(5, providerRequests.size)
        assertTrue(providerRequests.all { it == PrimarySource.VIETVUDANH_GITHUB })
        assertEquals(5, manual.calls.size)
        assertTrue(manual.calls.all { it.captures.size == 3 })
    }

    @Test
    fun initialBootstrapReplaysPersistedDatedResultCapturesWithoutNetworkRequests() = runBlocking {
        val persisted = mutableListOf<RawWebsiteCapture>()
        val sourceHosts = mapOf(
            PrimarySource.XSKT_COM_VN to "https://xskt.com.vn",
            PrimarySource.MINH_CHINH to "https://minhchinh.com",
            PrimarySource.MINH_NGOC_NET_VN to "https://xosominhngoc.net.vn"
        )
        LotteryProduct.entries.forEach { product ->
            val slot = if (product == LotteryProduct.LOTTO_5_35) "NIGHT_21" else "EVENING"
            val draw = identity(product.productId, idFor(product.productId), slot)
            sourceHosts.forEach { (source, host) ->
                val url = host + "/lotosi/" + product.productId + "/" + draw.drawId
                val body = ("persisted-dated-result:" + source.name + ":" + draw.productId + ":" + draw.drawId).toByteArray()
                val digest = MessageDigest.getInstance("SHA-256").digest(body)
                    .joinToString("") { "%02x".format(it) }
                persisted += RawWebsiteCapture(
                    requestedUrl = url,
                    finalUrl = url,
                    retrievedAt = now,
                    httpStatus = 200,
                    contentType = "text/html",
                    responseHeaders = mapOf("age" to "0"),
                    body = body,
                    sha256 = digest,
                    source = source,
                    productId = product.productId,
                    role = RawWebsiteCaptureRole.DATED_RESULT,
                    identity = draw
                )
            }
        }

        val rawClient = RawWebsiteCaptureClient(
            captureStore = RecordingRawCaptureStore(persisted)
        )
        val providerRequests = mutableListOf<Pair<PrimarySource, String>>()
        val fetcher = object : PrimarySourceHttpFetcher {
            override suspend fun fetch(
                source: PrimarySource,
                requestedUrl: String
            ): PrimarySourceHttpResult {
                providerRequests += source to requestedUrl
                return PrimarySourceHttpResult.Unavailable("Unexpected provider request during DATED_RESULT replay test.")
            }
        }
        val parser = object : PrimarySourceBatchParser {
            override fun parseDiscoveryBatch(
                source: PrimarySource,
                query: PrimarySourceDiscoveryQuery,
                sourceUrl: String,
                rawEvidence: ByteArray,
                retrievedAt: Instant,
                requestedUrl: String,
                httpStatusCode: Int,
                responseHeaders: Map<String, String>
            ): List<PrimarySourceCapture> = emptyList()

            override fun parseDiscovery(
                source: PrimarySource,
                query: PrimarySourceDiscoveryQuery,
                sourceUrl: String,
                rawEvidence: ByteArray,
                retrievedAt: Instant,
                requestedUrl: String,
                httpStatusCode: Int,
                responseHeaders: Map<String, String>
            ): SourceFetchResult {
                val draw = identity(query.productId, query.targetDrawId!!, query.drawSlot)
                return SourceFetchResult.Found(
                    capture(
                        source = source,
                        identity = draw,
                        url = sourceUrl,
                        raw = rawEvidence,
                        retrievedAt = retrievedAt,
                        requestedUrl = requestedUrl,
                        status = httpStatusCode,
                        headers = responseHeaders
                    )
                )
            }
        }
        val gate = InMemorySourceIndexPollingGate().apply {
            LotteryProduct.entries.forEach { product ->
                markInitialBootstrapCaptured(product.productId, PrimarySource.VIETVUDANH_GITHUB)
            }
            sourceHosts.keys.forEach { source -> markSourceThrottled(source, clock.millis()) }
        }
        val manual = RecordingManualRefreshRunner()
        val coordinator = BulkSourceReservoirCoordinator(
            getProductCatalog = GetProductCatalogUseCase(),
            httpFetcher = fetcher,
            rawCaptureClient = rawClient,
            parser = parser,
            evidenceStore = RecordingEvidenceStore(),
            manualRefresh = manual,
            historyReader = EmptyCanonicalHistoryReader(),
            clock = clock,
            maxRecordsPerProduct = 200,
            sourceIndexPollingGate = gate
        )

        val result = coordinator.run()

        assertTrue(result is UpdateAllGamesRunResult.Completed)
        // Bootstrap may still request a missing DISCOVERY_INDEX. The persisted
        // DATED_RESULT must be reused and must never trigger its own dated-page URL.
        assertTrue(
            "Persisted DATED_RESULT must not be fetched again.",
            providerRequests.none { (_, url) -> sourceHosts.values.any { host -> url.startsWith(host + "/lotosi/") } }
        )
        assertEquals(LotteryProduct.entries.size, manual.calls.size)
        assertTrue(manual.calls.all { it.captures.size == sourceHosts.size })
        assertTrue(manual.calls.all { call ->
            call.captures.all { it.observation.identity == call.identity }
        })
    }
    @Test
    fun fetchesDedicatedVietVuDanhJsonlEndpointDuringInitialIntake() = runBlocking {
        val requests = mutableListOf<Pair<PrimarySource, String>>()
        val fetcher = object : PrimarySourceHttpFetcher {
            override suspend fun fetch(source: PrimarySource, requestedUrl: String): PrimarySourceHttpResult {
                requests += source to requestedUrl
                val responseBody = when {
                    source == PrimarySource.VIETVUDANH_GITHUB -> "\n".toByteArray()
                    else -> "<html><body>fixture</body></html>".toByteArray()
                }
                return PrimarySourceHttpResult.Success(
                    PrimarySourceHttpResponse(
                        requestedUrl = requestedUrl,
                        finalUrl = requestedUrl,
                        statusCode = 200,
                        contentType = if (source == PrimarySource.VIETVUDANH_GITHUB) {
                            "application/x-ndjson"
                        } else {
                            "text/html"
                        },
                        body = responseBody,
                        responseHeaders = mapOf("age" to "0")
                    )
                )
            }
        }
        val batchParser = object : PrimarySourceBatchParser {
            override fun parseDiscoveryBatch(
                source: PrimarySource,
                query: PrimarySourceDiscoveryQuery,
                sourceUrl: String,
                rawEvidence: ByteArray,
                retrievedAt: Instant,
                requestedUrl: String,
                httpStatusCode: Int,
                responseHeaders: Map<String, String>
            ): List<PrimarySourceCapture> {
                if (source != PrimarySource.MINH_NGOC_NET_VN) return emptyList()
                val identities = when (query.productId) {
                    "LOTTO_5_35" -> listOf(
                        identity(query.productId, "01040", "DAY_13"),
                        identity(query.productId, "01041", "NIGHT_21")
                    )
                    else -> listOf(identity(query.productId, idFor(query.productId), "EVENING"))
                }
                return identities.map { draw ->
                    capture(source, draw, sourceUrl, rawEvidence, retrievedAt, requestedUrl, httpStatusCode, responseHeaders)
                }
            }

            override fun parseDiscovery(
                source: PrimarySource,
                query: PrimarySourceDiscoveryQuery,
                sourceUrl: String,
                rawEvidence: ByteArray,
                retrievedAt: Instant,
                requestedUrl: String,
                httpStatusCode: Int,
                responseHeaders: Map<String, String>
            ): SourceFetchResult = SourceFetchResult.Found(
                capture(
                    source = source,
                    identity = identity(query.productId, query.targetDrawId!!, query.drawSlot),
                    url = sourceUrl,
                    raw = rawEvidence,
                    retrievedAt = retrievedAt,
                    requestedUrl = requestedUrl,
                    status = httpStatusCode,
                    headers = responseHeaders
                )
            )
        }
        val manual = RecordingManualRefreshRunner()
        val evidenceStore = RecordingEvidenceStore()
        val coordinator = BulkSourceReservoirCoordinator(
            getProductCatalog = GetProductCatalogUseCase(),
            httpFetcher = fetcher,
            parser = batchParser,
            evidenceStore = evidenceStore,
            manualRefresh = manual,
            historyReader = EmptyCanonicalHistoryReader(),
            clock = clock,
            maxRecordsPerProduct = 200
        )

        val result = coordinator.run()
        val summary = (result as UpdateAllGamesRunResult.Completed).summary

        assertEquals(5, summary.completedTasks)
        // Three HTML indexes plus one separate read-only VietVuDanh JSONL request per product.
        // This JVM test checks endpoint acquisition; JSONL parsing/admission is covered
        // end-to-end by Android instrumentation using the platform org.json runtime.
        assertEquals(26, requests.size)
        assertEquals(11, requests.count { it.first == PrimarySource.XSKT_COM_VN })
        assertEquals(5, requests.count { it.first == PrimarySource.MINH_NGOC_NET_VN })
        assertEquals(5, requests.count { it.first == PrimarySource.MINH_CHINH })
        assertEquals(5, requests.count { it.first == PrimarySource.VIETVUDANH_GITHUB })
        assertTrue(requests.filter { it.first == PrimarySource.VIETVUDANH_GITHUB }
            .all { (_, url) -> url.startsWith(VietVuDanhJsonlParser.SOURCE_URL_BASE) })
        assertTrue(requests.all { (_, url) -> url.startsWith("https://") })
        assertEquals(6, manual.calls.size) // four single-draw products plus two Lotto sessions
        assertTrue(manual.calls.all { it.captures.size == 2 })
        assertTrue(manual.calls.all { call ->
            call.captures.map { it.observation.source }.toSet() ==
                setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_NGOC_NET_VN)
        })
        assertTrue(manual.calls.all {
            TwoOfThreeVerifier().verify(it.identity, it.captures.map { c -> c.observation }).status ==
                VerificationStatus.TRUE
        })
        assertEquals(6, summary.counts.saved)
        // Only the parsed peer-provider index observations are admitted in this JVM fixture.
        assertEquals(6, evidenceStore.appendedRecords.size)
        assertTrue(evidenceStore.appendedRecords.all {
            it.observation.source == PrimarySource.MINH_NGOC_NET_VN
        })
        assertEquals(0, summary.counts.failed)
        assertEquals(1, manual.calls.count {
            it.identity.productId == "LOTTO_5_35" && it.identity.drawSlot == "DAY_13"
        })
        assertEquals(1, manual.calls.count {
            it.identity.productId == "LOTTO_5_35" && it.identity.drawSlot == "NIGHT_21"
        })
    }


    @Test
    fun evidenceOnlyEnrichmentDeduplicatesRawEvidenceAndSchedulesOneSyncAfterWholeRun() = runBlocking {
        val targetIdentity = identity("MEGA_6_45", "01595", "EVENING")
        val secondIdentity = identity("POWER_6_55", "01431", "EVENING")
        val identities = listOf(targetIdentity, secondIdentity)
        val rawIndexBody = "<html><body>fixture</body></html>".toByteArray()
        fun xsktIndexUrl(productId: String): String = when (productId) {
            "MEGA_6_45" -> "https://xskt.com.vn/xsmega645/200-ngay"
            "POWER_6_55" -> "https://xskt.com.vn/xspower/200-ngay"
            else -> error("Unexpected test product: $productId")
        }
        val priorXsktCaptures = identities.map { draw ->
            val url = xsktIndexUrl(draw.productId)
            capture(
                source = PrimarySource.XSKT_COM_VN,
                identity = draw,
                url = url,
                raw = rawIndexBody,
                retrievedAt = now.minusSeconds(3_600),
                requestedUrl = url,
                status = 200,
                headers = mapOf("age" to "0")
            )
        }
        val initialEvidence = priorXsktCaptures.map { previous ->
            com.lotosi.app.domain.StoredSourceEvidence(
                observation = previous.observation,
                sourceUrl = previous.sourceUrl,
                rawEvidence = previous.rawEvidence,
                requestedUrl = previous.requestedUrl,
                httpStatusCode = previous.httpStatusCode,
                responseHeaders = previous.responseHeaders
            )
        }
        val evidenceStore = RecordingEvidenceStore(initialEvidence)
        val callbackObservedEvidenceCounts = mutableListOf<Int>()
        val requests = mutableListOf<Pair<PrimarySource, String>>()
        val fetcher = object : PrimarySourceHttpFetcher {
            override suspend fun fetch(source: PrimarySource, requestedUrl: String): PrimarySourceHttpResult {
                requests += source to requestedUrl
                return PrimarySourceHttpResult.Success(
                    PrimarySourceHttpResponse(
                        requestedUrl = requestedUrl,
                        finalUrl = requestedUrl,
                        statusCode = 200,
                        contentType = "text/html",
                        body = rawIndexBody,
                        responseHeaders = mapOf("age" to "0")
                    )
                )
            }
        }
        val parser = object : PrimarySourceBatchParser {
            override fun parseDiscoveryBatch(
                source: PrimarySource,
                query: PrimarySourceDiscoveryQuery,
                sourceUrl: String,
                rawEvidence: ByteArray,
                retrievedAt: Instant,
                requestedUrl: String,
                httpStatusCode: Int,
                responseHeaders: Map<String, String>
            ): List<PrimarySourceCapture> {
                val draws = when (query.productId) {
                    "LOTTO_5_35" -> listOf(
                        identity(query.productId, "01040", "DAY_13"),
                        identity(query.productId, "01041", "NIGHT_21")
                    )
                    else -> listOf(identity(query.productId, idFor(query.productId), "EVENING"))
                }
                return draws.map { draw ->
                    capture(source, draw, sourceUrl, rawEvidence, retrievedAt, requestedUrl, httpStatusCode, responseHeaders)
                }
            }

            override fun parseDiscovery(
                source: PrimarySource,
                query: PrimarySourceDiscoveryQuery,
                sourceUrl: String,
                rawEvidence: ByteArray,
                retrievedAt: Instant,
                requestedUrl: String,
                httpStatusCode: Int,
                responseHeaders: Map<String, String>
            ): SourceFetchResult {
                // Existing-history incremental refresh supplies an exact local date,
                // not targetDrawId. The provider-issued Draw ID comes from the
                // dated-page fixture; the date/slot remain separate identity fields.
                val drawIdentity = if (query.localDate != null) {
                    DrawIdentity(
                        productId = query.productId,
                        drawId = "01432",
                        drawAt = query.localDate.atTime(18, 0)
                            .atZone(com.lotosi.app.domain.LOTOSITime.zoneId)
                            .toInstant(),
                        drawSlot = query.drawSlot
                    )
                } else {
                    identity(query.productId, requireNotNull(query.targetDrawId), query.drawSlot)
                }
                return SourceFetchResult.Found(
                    capture(
                        source = source,
                        identity = drawIdentity,
                        url = sourceUrl,
                        raw = rawEvidence,
                        retrievedAt = retrievedAt,
                        requestedUrl = requestedUrl,
                        status = httpStatusCode,
                        headers = responseHeaders
                    )
                )
            }
        }
        val manual = RecordingManualRefreshRunner()
        val history = CanonicalHistoryFixtureReader(
            identities.map { draw ->
                val prior = priorXsktCaptures.single { it.observation.identity == draw }
                CanonicalDrawHistoryEntry(
                    identity = draw,
                    poolId = draw.productId,
                    payload = payload(draw.productId),
                    verificationStatus = VerificationStatus.TRUE.name,
                    evidenceSha256BySource = mapOf(
                        PrimarySource.XSKT_COM_VN.name to prior.observation.sha256
                    )
                )
            }
        )
        val completedBootstrapGate = InMemorySourceIndexPollingGate().apply {
            // This fixture represents a device that already has the required
            // historical index captures; the test below exercises daily enrichment.
            listOf("MEGA_6_45", "POWER_6_55").forEach { productId ->
                PrimarySource.ACTIVE_PRIMARY_SOURCES.forEach { source ->
                    markInitialBootstrapCaptured(productId, source)
                }
            }
        }
        val coordinator = BulkSourceReservoirCoordinator(
            getProductCatalog = GetProductCatalogUseCase(),
            httpFetcher = fetcher,
            parser = parser,
            evidenceStore = evidenceStore,
            manualRefresh = manual,
            historyReader = history,
            clock = clock,
            maxRecordsPerProduct = 200,
            sourceIndexPollingGate = completedBootstrapGate,
            onDataChanged = {
                // One callback after the complete run must see every persisted record.
                callbackObservedEvidenceCounts += evidenceStore.listRecordIds().size
            }
        )

        val result = coordinator.run()
        val summary = (result as UpdateAllGamesRunResult.Completed).summary

        assertEquals(5, summary.completedTasks)
        // Existing Canonical products never re-download their 200-draw indexes.
        // Only Saturday Power receives one dated result-page request per provider.
        // Products without local history still perform their one-time initial intake.
        assertEquals(5, summary.counts.saved)
        assertEquals(0, summary.counts.alreadyCurrent)
        assertEquals(0, summary.counts.failed)
        assertEquals(5, manual.calls.size)
        assertTrue(manual.calls.none { it.identity in identities })
        assertTrue(manual.calls.any {
            it.identity.productId == "POWER_6_55" && it.identity.drawId == "01432"
        })

        // Raw source observations are retained before the unchanged 2-of-3 gate.
        // Three remaining products bootstrap their indexes; Power uses the
        // three dated result pages only; Mega is not scheduled on Saturday.
        assertEquals(15, evidenceStore.appendedRecords.size)
        assertEquals(
            setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH, PrimarySource.MINH_NGOC_NET_VN),
            evidenceStore.appendedRecords.map { it.observation.source }.toSet()
        )
        assertEquals(17, evidenceStore.listRecordIds().size)
        assertEquals(listOf(17), callbackObservedEvidenceCounts)
        assertEquals(4, requests.count { it.first == PrimarySource.MINH_CHINH })
        assertTrue(requests.none { (_, url) -> url.contains("xsmega645/200-ngay") })
        assertTrue(requests.none { (_, url) -> url.contains("xspower/200-ngay") })

        // The second scheduler wake may find another product/session due, but it
        // must not repeat the already attempted Power draw or duplicate any
        // identical source-evidence record from the first run.
        val firstRunEvidenceKeys = evidenceStore.appendedRecords.map { record ->
            listOf(
                record.observation.source.name,
                record.observation.identity.productId,
                record.observation.identity.drawId,
                record.observation.identity.drawSlot,
                record.observation.sha256
            ).joinToString("|")
        }
        assertEquals(
            1,
            manual.calls.count {
                it.identity.productId == "POWER_6_55" && it.identity.drawId == "01432"
            }
        )
        val repeatedRun = coordinator.run()
        assertTrue(repeatedRun is UpdateAllGamesRunResult.Completed)
        assertEquals(
            "The same Power draw must not be admitted twice after its daily checkpoint.",
            1,
            manual.calls.count {
                it.identity.productId == "POWER_6_55" && it.identity.drawId == "01432"
            }
        )
        val allEvidenceKeys = evidenceStore.appendedRecords.map { record ->
            listOf(
                record.observation.source.name,
                record.observation.identity.productId,
                record.observation.identity.drawId,
                record.observation.identity.drawSlot,
                record.observation.sha256
            ).joinToString("|")
        }
        assertEquals(allEvidenceKeys.size, allEvidenceKeys.toSet().size)
        assertTrue(allEvidenceKeys.containsAll(firstRunEvidenceKeys))
    }

    @Test
    fun excludesAndReportsNaturalDrawIdWhenApprovedIndexesDisagreeOnExactDate() = runBlocking {
        val requests = mutableListOf<Pair<PrimarySource, String>>()
        val fetcher = object : PrimarySourceHttpFetcher {
            override suspend fun fetch(source: PrimarySource, requestedUrl: String): PrimarySourceHttpResult {
                requests += source to requestedUrl
                return PrimarySourceHttpResult.Success(
                    PrimarySourceHttpResponse(
                        requestedUrl = requestedUrl,
                        finalUrl = requestedUrl,
                        statusCode = 200,
                        contentType = "text/html",
                        body = "<html>raw index</html>".toByteArray(),
                        responseHeaders = mapOf("age" to "0")
                    )
                )
            }
        }
        val batchParser = object : PrimarySourceBatchParser {
            override fun parseDiscoveryBatch(
                source: PrimarySource,
                query: PrimarySourceDiscoveryQuery,
                sourceUrl: String,
                rawEvidence: ByteArray,
                retrievedAt: Instant,
                requestedUrl: String,
                httpStatusCode: Int,
                responseHeaders: Map<String, String>
            ): List<PrimarySourceCapture> {
                val candidates = when (query.productId) {
                    "LOTTO_5_35" -> listOf(
                        identity(query.productId, "01040", "DAY_13"),
                        identity(query.productId, "01041", "NIGHT_21")
                    )
                    else -> listOf(identity(query.productId, idFor(query.productId), "EVENING"))
                }
                return candidates.map { base ->
                    val draw = if (
                        query.productId == "MEGA_6_45" &&
                        source == PrimarySource.MINH_CHINH
                    ) {
                        base.copy(drawAt = base.drawAt.minusSeconds(24 * 60 * 60L))
                    } else base
                    capture(
                        source, draw, sourceUrl, rawEvidence, retrievedAt,
                        requestedUrl, httpStatusCode, responseHeaders
                    )
                }
            }

            override fun parseDiscovery(
                source: PrimarySource,
                query: PrimarySourceDiscoveryQuery,
                sourceUrl: String,
                rawEvidence: ByteArray,
                retrievedAt: Instant,
                requestedUrl: String,
                httpStatusCode: Int,
                responseHeaders: Map<String, String>
            ): SourceFetchResult {
                throw AssertionError("Conflicting candidate must not trigger a guessed exact-date fetch.")
            }
        }
        val manual = RecordingManualRefreshRunner()
        val completedSessions = mutableListOf<Pair<String, String?>>()
        val coordinator = BulkSourceReservoirCoordinator(
            getProductCatalog = GetProductCatalogUseCase(),
            httpFetcher = fetcher,
            parser = batchParser,
            evidenceStore = RecordingEvidenceStore(),
            manualRefresh = manual,
            historyReader = EmptyCanonicalHistoryReader(),
            clock = clock,
            maxRecordsPerProduct = 200
        )

        val result = coordinator.run { event ->
            if (event is UpdateAllGamesEvent.SessionCompleted) {
                completedSessions += event.task.productId to event.outcome.summaryMessage
            }
        }
        val summary = (result as UpdateAllGamesRunResult.Completed).summary

        assertEquals(5, summary.completedTasks)
        assertEquals(1, summary.counts.failed)
        // MEGA's conflicted identity is excluded; the other four products
        // contribute five draw identities because Lotto retains both sessions.
        assertEquals(5, summary.counts.saved)
        assertEquals(5, manual.calls.size)
        assertTrue(manual.calls.none { it.identity.productId == "MEGA_6_45" })
        // Four active providers are queried once for each of the five product streams.
        assertEquals(20, requests.size)
        assertEquals(
            PrimarySource.ACTIVE_PRIMARY_SOURCES.associateWith { 5 },
            PrimarySource.ACTIVE_PRIMARY_SOURCES.associateWith { source ->
                requests.count { it.first == source }
            }
        )
        val megaSummary = completedSessions.single { it.first == "MEGA_6_45" }.second.orEmpty()
        assertTrue(megaSummary.contains("mã kỳ mơ hồ bị loại"))
        assertTrue(megaSummary.contains(idFor("MEGA_6_45")))
    }

    @Test
    fun persistedProviderChallengePagesAreRejectedFromRawReplay() {
        val challengeBodies = listOf(
            """
                <html><body>
                Đang kiểm tra truy cập
                Phát hiện nhiều truy cập cùng lúc từ thiết bị của bạn
                </body></html>
            """.trimIndent(),
            "<html><body>Verify you are human</body></html>",
            "<html><body>Checking your browser</body></html>",
            "<html><body>Access denied: CAPTCHA required</body></html>"
        )
        challengeBodies.forEach { body ->
            assertTrue(
                "Provider challenge must remain unparsed RAW evidence and never become a draw candidate.",
                isProviderAccessThrottlePage(body.toByteArray(Charsets.UTF_8))
            )
        }

        val ordinaryDrawPage = "<html><body>Ket qua ky quay 01595</body></html>"
        assertTrue(!isProviderAccessThrottlePage(ordinaryDrawPage.toByteArray(Charsets.UTF_8)))
    }

    private fun idFor(productId: String): String = when (productId) {
        "POWER_6_55" -> "01431"
        "MAX_3D_PRO" -> "00812"
        "MEGA_6_45" -> "01595"
        "MAX_3D" -> "01165"
        "LOTTO_5_35" -> "01041"
        else -> error("Unexpected product $productId")
    }

    private fun identity(productId: String, drawId: String, slot: String): DrawIdentity {
        val drawAt = when (slot) {
            "DAY_13" -> Instant.parse("2026-12-11T06:00:00Z")
            "NIGHT_21" -> Instant.parse("2026-12-11T14:00:00Z")
            else -> Instant.parse("2026-12-11T11:00:00Z")
        }
        return DrawIdentity(productId, drawId, drawAt, slot)
    }

    private fun payload(productId: String): LotteryResultPayload = when (productId) {
        "MEGA_6_45" -> LotteryResultPayload.NumberDraw(productId, listOf("1", "2", "3", "4", "5", "6"))
        "POWER_6_55" -> LotteryResultPayload.NumberDraw(productId, listOf("1", "2", "3", "4", "5", "6"), "30")
        "LOTTO_5_35" -> LotteryResultPayload.NumberDraw(productId, listOf("1", "2", "3", "4", "5"), "12")
        else -> LotteryResultPayload.ThreeDigitDraw(
            productId,
            mapOf(
                "SPECIAL" to listOf("000", "001"),
                "FIRST" to listOf("002", "003", "004", "005"),
                "SECOND" to listOf("006", "007", "008", "009", "010", "011"),
                "THIRD" to listOf("012", "013", "014", "015", "016", "017", "018", "019")
            )
        )
    }

    private fun normalized(payload: LotteryResultPayload): String = when (payload) {
        is LotteryResultPayload.NumberDraw -> payload.mainNumbers.joinToString(",") +
            (payload.specialNumber?.let { "|S:$it" } ?: "")
        is LotteryResultPayload.ThreeDigitDraw -> payload.prizeGroups.toSortedMap()
            .entries.joinToString("|") { it.key + ":" + it.value.joinToString(",") }
    }

    private fun capture(
        source: PrimarySource,
        identity: DrawIdentity,
        url: String,
        raw: ByteArray,
        retrievedAt: Instant,
        requestedUrl: String,
        status: Int,
        headers: Map<String, String>
    ): PrimarySourceCapture {
        val payload = payload(identity.productId)
        val rawBytes = raw + (source.name + identity.drawId).toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(rawBytes)
            .joinToString("") { "%02x".format(it) }
        return PrimarySourceCapture(
            observation = SourceObservation(
                source = source,
                identity = identity,
                normalizedResult = normalized(payload),
                retrievedAt = retrievedAt,
                parserVersion = "bulk-test-v1",
                sha256 = digest
            ),
            sourceUrl = url,
            rawEvidence = rawBytes,
            payload = payload,
            requestedUrl = requestedUrl,
            httpStatusCode = status,
            responseHeaders = headers
        )
    }

    private data class RecordedCall(
        val identity: DrawIdentity,
        val captures: List<PrimarySourceCapture>
    )

    private class RecordingRawCaptureStore(
        captures: List<RawWebsiteCapture>
    ) : RawWebsiteCaptureStore {
        private val records = captures.mapIndexed { index, capture ->
            "persisted-$index" to capture
        }.toMap()

        override fun append(capture: RawWebsiteCapture): String =
            error("The offline replay fixture must not append RAW captures.")

        override fun read(captureId: String): RawWebsiteCapture? = records[captureId]

        override fun listCaptureIds(): List<String> = records.keys.toList()
    }

    private class RecordingManualRefreshRunner : ManualRefreshRunner {
        val calls = mutableListOf<RecordedCall>()
        override suspend fun refresh(
            identity: DrawIdentity,
            preFetchedCaptures: List<PrimarySourceCapture>,
            preFetchedOutcomes: Map<PrimarySource, String>
        ): ManualRefreshReport {
            calls += RecordedCall(identity, preFetchedCaptures)
            val verification = TwoOfThreeVerifier().verify(identity, preFetchedCaptures.map { it.observation })
            return ManualRefreshReport(
                identity = identity,
                status = if (verification.status == VerificationStatus.TRUE) {
                    ManualRefreshStatus.SAVED
                } else {
                    ManualRefreshStatus.PENDING
                },
                verification = verification,
                sourceOutcomes = preFetchedOutcomes,
                evidenceRecordIds = emptyMap(),
                detail = verification.reason
            )
        }
    }

    private class RecordingEvidenceStore(
        initialRecords: List<com.lotosi.app.domain.StoredSourceEvidence> = emptyList()
    ) : com.lotosi.app.domain.SourceEvidenceStore {
        private val records = initialRecords.toMutableList()
        val appendedRecords = mutableListOf<com.lotosi.app.domain.StoredSourceEvidence>()

        override fun append(record: com.lotosi.app.domain.StoredSourceEvidence): String {
            records += record
            appendedRecords += record
            return record.observation.sha256
        }
        override fun read(recordId: String): com.lotosi.app.domain.StoredSourceEvidence? =
            records.firstOrNull { it.observation.sha256 == recordId }
        override fun listRecordIds(): List<String> = records.map { it.observation.sha256 }.distinct()
    }

    private class EmptyCanonicalHistoryReader : ProductSlotCanonicalHistoryReader {
        override fun readSessionHistory(productId: String, drawSlot: String): List<CanonicalDrawHistoryEntry> =
            emptyList()
    }

    private class CanonicalHistoryFixtureReader(
        private val entries: List<CanonicalDrawHistoryEntry>
    ) : ProductSlotCanonicalHistoryReader {
        override fun readSessionHistory(
            productId: String,
            drawSlot: String
        ): List<CanonicalDrawHistoryEntry> = entries.filter {
            it.identity.productId == productId && it.identity.drawSlot == drawSlot
        }
    }
}
