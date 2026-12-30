package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.SourceObservation
import com.lotosi.app.domain.TwoOfThreeVerifier
import com.lotosi.app.domain.VerificationStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
            rawCaptureRunner = FakeRawWebsiteCaptureRunner(object : PrimarySourceHttpFetcher {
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
            }),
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
            rawCaptureRunner = FakeRawWebsiteCaptureRunner(fetcher),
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
            rawCaptureRunner = FakeRawWebsiteCaptureRunner(fetcher),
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
    fun resolvesNaturalDrawIdWithTwoOfFourAndExcludesInternallyConflictingProvider() = runBlocking {
        val requests = mutableListOf<Pair<PrimarySource, String>>()
        val fetcher = object : PrimarySourceHttpFetcher {
            override suspend fun fetch(source: PrimarySource, requestedUrl: String): PrimarySourceHttpResult {
                requests += source to requestedUrl
                val isVietVuDanh = source == PrimarySource.VIETVUDANH_GITHUB
                val productId = when {
                    requestedUrl.endsWith("power645.jsonl") -> "MEGA_6_45"
                    requestedUrl.endsWith("power655.jsonl") -> "POWER_6_55"
                    requestedUrl.endsWith("power535.jsonl") -> "LOTTO_5_35"
                    requestedUrl.endsWith("3d_pro.jsonl") -> "MAX_3D_PRO"
                    requestedUrl.endsWith("3d.jsonl") -> "MAX_3D"
                    else -> null
                }
                val body = if (isVietVuDanh && productId != null) {
                    val drawIds = if (productId == "LOTTO_5_35") {
                        listOf("01040", "01041")
                    } else {
                        listOf(idFor(productId))
                    }
                    drawIds.joinToString("\n") { drawId ->
                        val resultJson = when (val result = payload(productId)) {
                            is LotteryResultPayload.NumberDraw ->
                                (result.mainNumbers + listOfNotNull(result.specialNumber))
                                    .joinToString(",", prefix = "[", postfix = "]") { it }
                            is LotteryResultPayload.ThreeDigitDraw ->
                                result.prizeGroups.toSortedMap().entries.joinToString(
                                    ",", prefix = "{", postfix = "}"
                                ) { (prize, values) ->
                                    "\"$prize\":[${values.joinToString(",") { value -> "\"$value\"" }}]"
                                }
                        }
                        """{"id":"${drawId.trimStart('0')}","date":"2026-12-11","result":$resultJson}"""
                    }.toByteArray(Charsets.UTF_8)
                } else {
                    "<html>raw index</html>".toByteArray()
                }
                return PrimarySourceHttpResult.Success(
                    PrimarySourceHttpResponse(
                        requestedUrl = requestedUrl,
                        finalUrl = requestedUrl,
                        statusCode = 200,
                        contentType = if (isVietVuDanh) "application/x-ndjson" else "text/html",
                        body = body,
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
                return candidates.flatMap { base ->
                    val draw = when {
                        query.productId == "MEGA_6_45" &&
                            source == PrimarySource.XSKT_COM_VN ->
                            // Provider/UI-style hash prefix is accepted as the
                            // same official mã kỳ; raw evidence remains untouched.
                            base.copy(drawId = "#${base.drawId}")
                        query.productId == "MEGA_6_45" &&
                            source == PrimarySource.MINH_CHINH ->
                            base.copy(drawAt = base.drawAt.minusSeconds(24 * 60 * 60L))
                        else -> base
                    }
                    val primary = capture(
                        source, draw, sourceUrl, rawEvidence, retrievedAt,
                        requestedUrl, httpStatusCode, responseHeaders
                    )
                    if (
                        query.productId == "MEGA_6_45" &&
                        source == PrimarySource.MINH_NGOC_NET_VN
                    ) {
                        // Same provider publishes conflicting payloads for one
                        // natural ID. It must lose its vote and stay excluded
                        // from the exact captures passed to Manual Refresh.
                        listOf(
                            primary,
                            primary.copy(
                                observation = primary.observation.copy(
                                    normalizedResult = "6,5,4,3,2,1"
                                )
                            )
                        )
                    } else {
                        listOf(primary)
                    }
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
            rawCaptureRunner = FakeRawWebsiteCaptureRunner(fetcher),
            parser = batchParser,
            evidenceStore = RecordingEvidenceStore(),
            manualRefresh = manual,
            historyReader = EmptyCanonicalHistoryReader(),
            clock = clock,
            maxRecordsPerProduct = 200,
            // This coordinator test runs on the plain JVM, where Android's
            // platform org.json stubs intentionally return null. The actual
            // JSONL parser is covered by androidTest; inject equivalent typed
            // records here so this test focuses on source quorum and ID binding.
            vietVuDanhRecordsReader = { productId, body ->
                val drawIds = if (productId == "LOTTO_5_35") {
                    listOf("01040", "01041")
                } else {
                    listOf(idFor(productId))
                }
                val rawLines = body.toString(Charsets.UTF_8).lineSequence()
                    .filter { it.isNotBlank() }
                    .toList()
                require(rawLines.size == drawIds.size) {
                    "Test JSONL fixture row count does not match the selected product draws."
                }
                drawIds.mapIndexed { index, drawId ->
                    val rowPayload = payload(productId)
                    VietVuDanhJsonlParser.Record(
                        productId = productId,
                        drawId = drawId,
                        drawDate = java.time.LocalDate.parse("2026-12-11"),
                        payload = rowPayload,
                        normalizedResult = normalized(rowPayload),
                        rawLine = rawLines[index].toByteArray(Charsets.UTF_8)
                    )
                }
            }
        )

        val result = coordinator.run { event ->
            if (event is UpdateAllGamesEvent.SessionCompleted) {
                completedSessions += event.task.productId to event.outcome.summaryMessage
            }
        }
        val summary = (result as UpdateAllGamesRunResult.Completed).summary

        assertEquals(5, summary.completedTasks)
        assertEquals(0, summary.counts.failed)
        // Two independent providers agree on MEGA's exact date/slot. One
        // provider has an identity outlier and another has internally conflicting
        // payloads; neither may vote or leak into Manual Refresh.
        val diagnostic = manual.calls.joinToString("; ") { call ->
            val observations = call.captures.map { it.observation }
            val decision = TwoOfThreeVerifier().verify(call.identity, observations)
            "${call.identity.productId}#${call.identity.officialDrawIdLabel}@" +
                "${call.identity.drawSlot}: sources=${observations.map { it.source.name }.distinct().sorted()}," +
                " keys=${observations.map { it.normalizedResult }.distinct()}," +
                " status=${decision.status}, agreeing=${decision.agreeingSources.map { it.name }.sorted()}," +
                " unusable=${decision.unusableSources.map { it.name }.sorted()}," +
                " outcomes=${call.outcomes.entries.sortedBy { it.key.name }.associate { it.key.name to it.value }}"
        }
        assertEquals(
            "saved=${summary.counts.saved}; pending=${summary.counts.pending}; conflicts=${summary.counts.conflicts}; " +
                "failed=${summary.counts.failed}; calls=${manual.calls.size}; perDraw=[$diagnostic]; " +
                "requests=${requests.joinToString { "${it.first.name}:${it.second}" }}; " +
                "sessions=${completedSessions.joinToString(" || ") { "${it.first}=${it.second}" }}",
            6,
            summary.counts.saved
        )
        assertEquals(diagnostic, 6, manual.calls.size)
        val megaCall = manual.calls.single { it.identity.productId == "MEGA_6_45" }
        assertEquals(
            setOf(PrimarySource.XSKT_COM_VN, PrimarySource.VIETVUDANH_GITHUB),
            megaCall.captures.map { it.observation.source }.toSet()
        )
        // Four active providers are queried once for each of the five product streams.
        assertEquals(20, requests.size)
        assertEquals(
            PrimarySource.ACTIVE_PRIMARY_SOURCES.associateWith { 5 },
            PrimarySource.ACTIVE_PRIMARY_SOURCES.associateWith { source ->
                requests.count { it.first == source }
            }
        )
        val megaSummary = completedSessions.single { it.first == "MEGA_6_45" }.second.orEmpty()
        assertTrue(megaSummary.contains("định danh đã đưa qua bộ lọc 2/4"))
        assertTrue(!megaSummary.contains("mã kỳ mơ hồ bị loại=01595"))
    }

    @Test
    fun lottoMetadataQuorumExcludesVietVuDanhAndRequiresTwoIndependentMetadataSources() {
        val draw = identity("LOTTO_5_35", "01041", "NIGHT_21")
        val raw = "metadata-quorum".toByteArray()
        val xskt = capture(
            PrimarySource.XSKT_COM_VN, draw,
            "https://xskt.com.vn/xslotto535", raw, now,
            "https://xskt.com.vn/xslotto535", 200, emptyMap()
        )
        val vietVuDanh = capture(
            PrimarySource.VIETVUDANH_GITHUB, draw,
            "https://raw.githubusercontent.com/lottery.jsonl", raw, now,
            "https://raw.githubusercontent.com/lottery.jsonl", 200, emptyMap()
        )
        val minhChinh = capture(
            PrimarySource.MINH_CHINH, draw,
            "https://minhchinh.com/lotto535", raw, now,
            "https://minhchinh.com/lotto535", 200, emptyMap()
        )

        assertFalse(independentDrawMetadataQuorum(listOf(xskt, vietVuDanh)))
        assertTrue(independentDrawMetadataQuorum(listOf(xskt, minhChinh, vietVuDanh)))

        val megaDraw = identity("MEGA_6_45", "01595", "EVENING")
        val megaXskt = capture(
            PrimarySource.XSKT_COM_VN, megaDraw,
            "https://xskt.com.vn/xsmega645", raw, now,
            "https://xskt.com.vn/xsmega645", 200, emptyMap()
        )
        val megaVietVuDanh = capture(
            PrimarySource.VIETVUDANH_GITHUB, megaDraw,
            "https://raw.githubusercontent.com/lottery/mega.jsonl", raw, now,
            "https://raw.githubusercontent.com/lottery/mega.jsonl", 200, emptyMap()
        )
        assertTrue(
            "VietVuDanh may contribute independent metadata for Mega 6/45.",
            independentDrawMetadataQuorum(listOf(megaXskt, megaVietVuDanh))
        )
        assertFalse(independentDrawMetadataQuorum(listOf(
            xskt,
            capture(
                PrimarySource.MINH_CHINH, draw.copy(drawAt = draw.drawAt.plusSeconds(8 * 3600)),
                "https://minhchinh.com/lotto535", raw, now,
                "https://minhchinh.com/lotto535", 200, emptyMap()
            )
        )))
    }

    private fun idFor(productId: String): String = when (productId) {
        "POWER_6_55" -> "01431"
        "MAX_3D_PRO" -> "00812"
        "MEGA_6_45" -> "01595"
        "MAX_3D" -> "01165"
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
        val captures: List<PrimarySourceCapture>,
        val outcomes: Map<PrimarySource, String>
    )

    private class RecordingManualRefreshRunner : ManualRefreshRunner {
        val calls = mutableListOf<RecordedCall>()
        override suspend fun refresh(
            identity: DrawIdentity,
            preFetchedCaptures: List<PrimarySourceCapture>,
            preFetchedOutcomes: Map<PrimarySource, String>
        ): ManualRefreshReport {
            calls += RecordedCall(identity, preFetchedCaptures, preFetchedOutcomes)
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

    @Test
    fun rawCaptureRunnerFailsClosedWhenRawStoreIsMissing() = runBlocking {
        val runner = RawWebsiteCaptureClientRunner(RawWebsiteCaptureClient(captureStore = null))
        val result = runner.fetch(
            url = "https://xskt.com.vn/xsmega645",
            source = PrimarySource.XSKT_COM_VN,
            productId = "MEGA_6_45",
            role = RawWebsiteCaptureRole.DISCOVERY_INDEX
        )
        assertTrue(result is RawWebsiteFetchResult.Failure)
        assertTrue((result as RawWebsiteFetchResult.Failure).reason.contains("RAW persistence is required"))
    }

    private class FakeRawWebsiteCaptureRunner(
        private val fetcher: PrimarySourceHttpFetcher
    ) : RawWebsiteCaptureRunner {
        private val store = InMemoryRawWebsiteCaptureStore()

        override suspend fun fetch(
            url: String,
            source: PrimarySource,
            productId: String,
            role: RawWebsiteCaptureRole,
            identity: DrawIdentity?
        ): RawWebsiteFetchResult {
            if (!isValidRawCaptureProvenance(source, productId, role, identity)) {
                return RawWebsiteFetchResult.Failure("Invalid fake RAW capture provenance.")
            }
            return when (val fetched = fetcher.fetch(source, url)) {
                is PrimarySourceHttpResult.Unavailable -> RawWebsiteFetchResult.Failure(fetched.reason)
                is PrimarySourceHttpResult.NotPublished ->
                    RawWebsiteFetchResult.Failure("Provider has not published this response.")
                is PrimarySourceHttpResult.Invalid -> RawWebsiteFetchResult.Failure(fetched.reason)
                is PrimarySourceHttpResult.Success -> {
                    val response = fetched.response
                    val digest = MessageDigest.getInstance("SHA-256").digest(response.body)
                        .joinToString("") { "%02x".format(it) }
                    val capture = RawWebsiteCapture(
                        requestedUrl = response.requestedUrl,
                        finalUrl = response.finalUrl,
                        retrievedAt = Instant.now(),
                        httpStatus = response.statusCode,
                        contentType = response.contentType,
                        responseHeaders = response.responseHeaders,
                        body = response.body.copyOf(),
                        sha256 = digest,
                        source = source,
                        productId = productId,
                        role = role,
                        identity = identity
                    )
                    val captureId = store.append(capture)
                    val persisted = store.read(captureId)
                        ?: return RawWebsiteFetchResult.Failure("Fake RAW read-back verification failed.")
                    if (persisted.requestedUrl != capture.requestedUrl ||
                        persisted.finalUrl != capture.finalUrl ||
                        persisted.retrievedAt != capture.retrievedAt ||
                        persisted.httpStatus != capture.httpStatus ||
                        persisted.contentType != capture.contentType ||
                        persisted.responseHeaders != capture.responseHeaders ||
                        persisted.sha256 != capture.sha256 ||
                        !persisted.body.contentEquals(capture.body) ||
                        persisted.source != source ||
                        persisted.productId != productId ||
                        persisted.role != role ||
                        persisted.identity != identity
                    ) return RawWebsiteFetchResult.Failure("Fake RAW read-back metadata, provenance or content mismatch.")
                    RawWebsiteFetchResult.Success(persisted)
                }
            }
        }

        override fun readDiscoveryCaptures(productId: String): List<RawWebsiteCapture> =
            store.listCaptureIds().mapNotNull(store::read).filter {
                it.productId == productId && it.role == RawWebsiteCaptureRole.DISCOVERY_INDEX && it.identity == null
            }.sortedBy { it.retrievedAt }
    }

    private class InMemoryRawWebsiteCaptureStore : RawWebsiteCaptureStore {
        private val records = linkedMapOf<String, RawWebsiteCapture>()
        private var nextId = 0

        override fun append(capture: RawWebsiteCapture): String {
            val id = "fake-raw-${++nextId}"
            records[id] = capture.copy(body = capture.body.copyOf())
            return id
        }

        override fun read(captureId: String): RawWebsiteCapture? =
            records[captureId]?.let { it.copy(body = it.body.copyOf()) }

        override fun listCaptureIds(): List<String> = records.keys.toList()
    }


}
