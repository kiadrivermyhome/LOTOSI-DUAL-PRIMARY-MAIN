package com.lotosi.app.data

import com.lotosi.app.domain.LotteryResultPayloadCanonicalizer
import com.lotosi.app.domain.DatasetSnapshotScope
import com.lotosi.app.domain.DrawIdSequenceAuditor
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LOTOSITime
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.SourceEvidenceStore
import com.lotosi.app.domain.StoredSourceEvidence
import com.lotosi.app.domain.TwoOfThreeVerifier
import com.lotosi.app.domain.VerificationStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Clock
import java.time.LocalDate

/**
 * Local bulk source reservoir acquisition.
 *
 * Reads the existing product index once per approved source/product and parses
 * every visible natural Draw ID (up to 200 distinct IDs per product). For
 * candidates missing a second source, it queries only the exact date/ID already
 * observed from an approved provider.
 *
 * The existing ManualRefreshCoordinator remains the sole Canonical History
 * write path. Unverified candidates stay in immutable Raw Evidence + Audit and
 * are never exposed to forecast/training readers.
 */
private data class PersistedRawCaptureReplay(
    val storedCaptureCount: Int,
    val parsedCaptureCount: Int,
    val parseFailureCount: Int,
    val throttleCaptures: List<RawWebsiteCapture>,
    val candidates: List<PrimarySourceCapture>
)

class BulkSourceReservoirCoordinator(
    private val getProductCatalog: GetProductCatalogUseCase,
    private val httpFetcher: PrimarySourceHttpFetcher,
    private val rawCaptureClient: RawWebsiteCaptureClient? = null,
    private val parser: PrimarySourceBatchParser,
    private val evidenceStore: SourceEvidenceStore,
    private val manualRefresh: ManualRefreshRunner,
    private val historyReader: ProductSlotCanonicalHistoryReader,
    private val clock: Clock = LOTOSITime.systemClock(),
    private val maxRecordsPerProduct: Int = DEFAULT_RECORDS_PER_PRODUCT,
    private val onDataChanged: () -> Unit = {},
    private val sourceIndexPollingGate: SourceIndexPollingGate = InMemorySourceIndexPollingGate(),
    private val exactDrawLookupGate: ExactDrawLookupGate = InMemoryExactDrawLookupGate()
) : UpdateAllGamesRunner, UpdateAllGamesRunProgressSource {
    private val runMutex = Mutex()
    private val _runProgress = MutableStateFlow(UpdateAllGamesRunProgress())
    override val runProgress: StateFlow<UpdateAllGamesRunProgress> = _runProgress.asStateFlow()

    init {
        require(maxRecordsPerProduct == DEFAULT_RECORDS_PER_PRODUCT) {
            "LOTOSI intake is capped at exactly 200 latest candidate draws per product stream."
        }
    }

    override suspend fun run(onEvent: suspend (UpdateAllGamesEvent) -> Unit): UpdateAllGamesRunResult {
        if (!runMutex.tryLock()) {
            onEvent(UpdateAllGamesEvent.AlreadyRunning)
            return UpdateAllGamesRunResult.AlreadyRunning
        }
        var dataChangedDuringRun = false
        try {
            val publishEvent: suspend (UpdateAllGamesEvent) -> Unit = { event ->
                updateRunProgress(event)
                onEvent(event)
            }
            val tasks = getProductCatalog().map { product ->
                val scope = if (product == LotteryProduct.LOTTO_5_35) {
                    DatasetSnapshotScope.ALL_SESSIONS
                } else {
                    product.drawSlots.singleOrNull()?.slotId
                        ?: return UpdateAllGamesRunResult.Rejected(
                            "TỪ CHỐI: ${product.productId} phải có đúng một slot quay đã cấu hình."
                        )
                }
                UpdateAllGamesTask(product.productId, product.displayName, scope)
            }.distinctBy { it.rowId }
            if (tasks.size != REQUIRED_PRODUCT_SCOPE_COUNT) {
                val reason = "TỪ CHỐI: danh mục phải có đúng ${REQUIRED_PRODUCT_SCOPE_COUNT} luồng sản phẩm."
                publishEvent(UpdateAllGamesEvent.Rejected(reason))
                return UpdateAllGamesRunResult.Rejected(reason)
            }

            val startedAt = clock.instant()
            publishEvent(UpdateAllGamesEvent.RunStarted(tasks, startedAt))
            var allCounts = UpdateAllGamesCounts()
            var completed = 0
            var allRemaining = 0
            tasks.forEachIndexed { index, task ->
                publishEvent(UpdateAllGamesEvent.SessionStarted(task, index + 1, tasks.size))
                val outcome = withContext(Dispatchers.IO) {
                    collectProduct(task, publishEvent) { dataChangedDuringRun = true }
                }
                completed++
                allCounts = allCounts.plus(outcome.backfillCounts)
                allRemaining += outcome.remainingBackfillDraws
                publishEvent(
                    UpdateAllGamesEvent.SessionCompleted(
                        task = task,
                        outcome = outcome,
                        completedTasks = completed,
                        totalTasks = tasks.size,
                        counts = allCounts
                    )
                )
            }
            val summary = UpdateAllGamesRunSummary(
                tasks = tasks,
                completedTasks = completed,
                counts = allCounts,
                startedAt = startedAt,
                finishedAt = clock.instant(),
                remainingBackfillDraws = allRemaining
            )
            publishEvent(UpdateAllGamesEvent.RunCompleted(summary))
            return UpdateAllGamesRunResult.Completed(summary)
        } finally {
            if (_runProgress.value.isRunning) {
                _runProgress.value = _runProgress.value.copy(
                    isRunning = false,
                    currentTask = null,
                    summary = "ĐỒNG BỘ BỊ DỪNG TRƯỚC KHI XÁC NHẬN HOÀN TẤT. VUI LÒNG KIỂM TRA LẠI."
                )
            }
            // One device-sync upload is enough for a whole intake run. Individual
            // draws can append evidence or Canonical rows, but scheduling per row
            // causes WorkManager REPLACE churn and partial-snapshot uploads.
            if (dataChangedDuringRun) runCatching { onDataChanged() }
            runMutex.unlock()
        }
    }

    private fun updateRunProgress(event: UpdateAllGamesEvent) {
        val current = _runProgress.value
        _runProgress.value = when (event) {
            is UpdateAllGamesEvent.RunStarted -> UpdateAllGamesRunProgress(
                isRunning = true,
                totalTasks = event.tasks.size,
                completedTasks = 0,
                startedAt = event.startedAt,
                summary = "BẮT ĐẦU ĐỒNG BỘ NỀN · ${event.tasks.size} PHIÊN..."
            )
            is UpdateAllGamesEvent.SessionStarted -> current.copy(
                isRunning = true,
                totalTasks = event.total,
                completedTasks = event.index - 1,
                currentTask = event.task,
                summary = "ĐANG XỬ LÝ ${event.index}/${event.total}: ${event.task.displayName} · ${event.task.drawSlot}"
            )
            is UpdateAllGamesEvent.SessionCompleted -> current.copy(
                isRunning = true,
                totalTasks = event.totalTasks,
                completedTasks = event.completedTasks,
                currentTask = null,
                counts = event.counts,
                summary = "ĐÃ XỬ LÝ ${event.completedTasks}/${event.totalTasks} PHIÊN · " +
                    "LƯU MỚI ${event.counts.saved} · ĐÃ CÓ SẴN ${event.counts.alreadyCurrent} · " +
                    "CHỜ ${event.counts.pending} · CHƯA CÔNG BỐ ${event.counts.noData} · " +
                    "MÂU THUẪN ${event.counts.conflicts} · LỖI ${event.counts.failed}"
            )
            is UpdateAllGamesEvent.RunCompleted -> current.copy(
                isRunning = false,
                totalTasks = event.summary.tasks.size,
                completedTasks = event.summary.completedTasks,
                currentTask = null,
                startedAt = event.summary.startedAt,
                completedAt = event.summary.finishedAt,
                counts = event.summary.counts,
                summary = "HOÀN TẤT ${event.summary.completedTasks}/${event.summary.tasks.size} PHIÊN · " +
                    "LƯU MỚI ${event.summary.counts.saved} · ĐÃ CÓ SẴN ${event.summary.counts.alreadyCurrent} · " +
                    "CHỜ ${event.summary.counts.pending} · CHƯA CÔNG BỐ ${event.summary.counts.noData} · " +
                    "MÂU THUẪN ${event.summary.counts.conflicts} · LỖI ${event.summary.counts.failed} · " +
                    "CÒN THIẾU ${event.summary.remainingBackfillDraws} MÃ KỲ"
            )
            is UpdateAllGamesEvent.Rejected -> current.copy(
                isRunning = false,
                currentTask = null,
                summary = event.reason
            )
            else -> current
        }
    }

    private suspend fun collectProduct(
        task: UpdateAllGamesTask,
        onEvent: suspend (UpdateAllGamesEvent) -> Unit,
        onDataChanged: () -> Unit
    ): UpdateAllGamesSessionOutcome {
        val product = LotteryProduct.entries.singleOrNull { it.productId == task.productId }
            ?: return failed("Unknown LOTOSI product: ${task.productId}")
        val query = LatestDrawDiscoveryQuery(
            productId = product.productId,
            drawSlot = if (product == LotteryProduct.LOTTO_5_35) {
                DatasetSnapshotScope.ALL_SESSIONS
            } else {
                task.drawSlot
            }
        )
        var records = try {
            readProductHistory(product)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return failed("Không đọc được Canonical History: ${error.message ?: error.javaClass.simpleName}")
        }
        val initialPlan = SyncDatePlanner().plan(query, records, clock.instant())
        onEvent(UpdateAllGamesEvent.PlanResolved(task, initialPlan))

        val indexCaptures = mutableListOf<PrimarySourceCapture>()
        val indexOutcomes = linkedMapOf<PrimarySource, String>()
        var indexPagesRequested = 0
        var indexPagesParsed = 0

        // RAW bootstrap readiness is independent of Canonical History. A single
        // Canonical row must never suppress the initial 200-draw reservoir capture.
        // Each provider/product has its own durable checkpoint and 24-hour retry
        // cooldown, so an unavailable source does not trigger repeated requests.
        val isInitialBootstrap = sourceIndexPollingGate.hasPendingInitialBootstrap(product.productId)
        val dailyTarget = if (isInitialBootstrap) null else {
            val localNow = clock.instant().atZone(LOTOSITime.zoneId)
            DailySourcePollPlanner.resolve(product, localNow.toLocalDate(), localNow.toLocalTime())
        }
        val dailyDatedResultMode = !isInitialBootstrap && dailyTarget != null

        // Replay saved history on every run, not only during the one-time
        // bootstrap. A completed bootstrap marker must never make historical
        // captures invisible to later backfill/Canonical reconciliation.
        val persistedReplayBySource = if (isInitialBootstrap) {
            emptyMap()
        } else {
            PrimarySource.ACTIVE_PRIMARY_SOURCES
                .filter { it != PrimarySource.VIETVUDANH_GITHUB }
                .associateWith { source ->
                    replayPersistedCaptures(source, product, query)
                }
        }
        persistedReplayBySource.forEach { (source, replay) ->
            indexCaptures += replay.candidates
            indexPagesParsed += replay.parsedCaptureCount
            if (replay.storedCaptureCount > 0) {
                indexOutcomes[source] =
                    "STORED_RAW_REPLAY:${replay.storedCaptureCount}:PARSED:${replay.parsedCaptureCount}:" +
                        "CANDIDATES:${replay.candidates.size}:FAILURES:${replay.parseFailureCount}:" +
                        "THROTTLES:${replay.throttleCaptures.size}"
            }
            replay.throttleCaptures.maxByOrNull { it.retrievedAt }?.let { latestThrottle ->
                val retryNotBefore = latestThrottle.retrievedAt
                    .plusMillis(INITIAL_BOOTSTRAP_BASE_COOLDOWN_MS)
                if (clock.instant().isBefore(retryNotBefore)) {
                    sourceIndexPollingGate.markSourceThrottled(source, latestThrottle.retrievedAt.toEpochMilli())
                }
            }
        }

        if (isInitialBootstrap) {
            for (source in PrimarySource.ACTIVE_PRIMARY_SOURCES) {
                if (source == PrimarySource.VIETVUDANH_GITHUB) {
                    // VietVuDanh is a raw NDJSON dataset, not an HTML history page.
                    continue
                }
                // Reuse all locally persisted captures before applying the source
                // cooldown. A cooldown blocks network, never local evidence replay.
                val replay = replayPersistedCaptures(source, product, query)
                indexCaptures += replay.candidates
                indexPagesParsed += replay.parsedCaptureCount

                val latestThrottle = replay.throttleCaptures.maxByOrNull { it.retrievedAt }
                val throttleActive = latestThrottle?.let {
                    clock.instant().isBefore(it.retrievedAt.plusMillis(INITIAL_BOOTSTRAP_BASE_COOLDOWN_MS))
                } == true
                if (throttleActive) {
                    sourceIndexPollingGate.markSourceThrottled(source, requireNotNull(latestThrottle).retrievedAt.toEpochMilli())
                }

                if (replay.candidates.isNotEmpty()) {
                    sourceIndexPollingGate.markInitialBootstrapCaptured(product.productId, source)
                    indexOutcomes[source] =
                        "STORED_RAW_REUSED:${replay.storedCaptureCount}:PARSED:${replay.parsedCaptureCount}:" +
                            "CANDIDATES:${replay.candidates.size}:FAILURES:${replay.parseFailureCount}:" +
                            "THROTTLES:${replay.throttleCaptures.size}"
                    continue
                }
                if (throttleActive) {
                    indexOutcomes[source] = "STORED_RAW_ACCESS_THROTTLE_ONLY"
                    continue
                }
                if (replay.storedCaptureCount > 0 && replay.throttleCaptures.isEmpty()) {
                    // Keep malformed historical captures for audit, but do not
                    // repeatedly request the same provider pages.
                    sourceIndexPollingGate.markInitialBootstrapCaptured(product.productId, source)
                    indexOutcomes[source] =
                        "STORED_RAW_PARSE_EMPTY:${replay.storedCaptureCount}:FAILURES:${replay.parseFailureCount}"
                    continue
                }
                if (sourceIndexPollingGate.isSourceCoolingDown(source, clock.millis())) {
                    indexOutcomes[source] = "SOURCE_THROTTLE_COOLDOWN_ACTIVE"
                    continue
                }
                // If the completion marker survived but the raw body did not,
                // invalidate only that source/product checkpoint and reacquire
                // after the persistent cooldown. Never infer data from Canonical.
                if (rawCaptureClient != null &&
                    sourceIndexPollingGate.isInitialBootstrapCaptured(product.productId, source)
                ) {
                    sourceIndexPollingGate.resetInitialBootstrapCaptured(product.productId, source)
                } else if (rawCaptureClient == null &&
                    sourceIndexPollingGate.isInitialBootstrapCaptured(product.productId, source)
                ) {
                    indexOutcomes[source] = "INITIAL_BOOTSTRAP_ALREADY_CAPTURED"
                    continue
                }

                if (!sourceIndexPollingGate.tryBeginInitialBootstrap(
                        product.productId,
                        source,
                        clock.millis()
                    )
                ) {
                    indexOutcomes[source] = "INITIAL_BOOTSTRAP_COOLDOWN"
                    continue
                }

                val route = PrimarySourceEndpointResolver.resolveDiscovery(
                    source = source,
                    productId = product.productId,
                    localDate = null,
                    drawSlot = query.drawSlot
                )
                val url = when (route) {
                    is PrimarySourceEndpointResolution.Resolved -> route.url
                    is PrimarySourceEndpointResolution.Rejected -> {
                        indexOutcomes[source] = "INVALID_INDEX_ROUTE: ${route.reason}"
                        continue
                    }
                }
                indexPagesRequested++
                val fetch = try {
                    fetchSource(source, product.productId, url, RawWebsiteCaptureRole.DISCOVERY_INDEX, null)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    indexOutcomes[source] = "INDEX_UNAVAILABLE: ${error.message ?: error.javaClass.simpleName}"
                    continue
                }
                when (fetch) {
                    is PrimarySourceHttpResult.Success -> {
                        // The raw client has already committed the exact HTTP response
                        // (including challenge pages) into UNPARSED. Request one end-of-run
                        // GitHub snapshot even when parsing produces zero candidates.
                        if (rawCaptureClient != null) onDataChanged()
                        // HTTP 200 may still be a provider challenge/throttle page.
                        // It is preserved in UNPARSED but never counts as a completed
                        // history index or a lottery result.
                        if (isProviderAccessThrottlePage(fetch.response.body)) {
                            sourceIndexPollingGate.markSourceThrottled(source, clock.millis())
                            indexOutcomes[source] = "SOURCE_ACCESS_THROTTLED_HTTP200"
                            continue
                        }
                        // RawWebsiteCaptureClient commits bytes + metadata before
                        // returning Success. Mark capture-complete before parsing:
                        // parser failures must not cause another anti-bot-prone fetch.
                        sourceIndexPollingGate.markInitialBootstrapCaptured(product.productId, source)
                        if (HttpAgeHeaderValidator.inspect(fetch.response.responseHeaders) is HttpAgeHeaderStatus.Invalid) {
                            indexOutcomes[source] = "RAW_CAPTURED_INVALID_AGE_METADATA"
                            continue
                        }
                        val batch = parseDiscoveryIndexCapture(
                            source = source,
                            query = query,
                            requestedUrl = fetch.response.requestedUrl,
                            finalUrl = fetch.response.finalUrl,
                            retrievedAt = clock.instant(),
                            statusCode = fetch.response.statusCode,
                            responseHeaders = fetch.response.responseHeaders,
                            body = fetch.response.body
                        )
                        if (batch.isEmpty()) {
                            indexOutcomes[source] = "RAW_CAPTURED_PARSE_EMPTY"
                        } else {
                            indexPagesParsed++
                            indexCaptures += batch
                            indexOutcomes[source] = "INITIAL_RAW_CANDIDATES_CAPTURED:${batch.size}"
                        }
                    }
                    PrimarySourceHttpResult.NotPublished ->
                        indexOutcomes[source] = "INDEX_NOT_PUBLISHED"
                    is PrimarySourceHttpResult.Unavailable -> {
                        markSourceCooldownForHttpRefusal(source, fetch.reason)
                        indexOutcomes[source] = "INDEX_UNAVAILABLE: ${fetch.reason}"
                    }
                    is PrimarySourceHttpResult.Invalid ->
                        indexOutcomes[source] = "INDEX_INVALID: ${fetch.reason}"
                }
            }
        } else if (dailyTarget != null) {
            // Incremental mode never downloads the 200-draw historical indexes.
            // It asks each approved provider only for today's dated result page,
            // on the configured draw day and after the result-available time.
            for (source in PrimarySource.ACTIVE_PRIMARY_SOURCES) {
                if (source == PrimarySource.VIETVUDANH_GITHUB) continue
                if (sourceIndexPollingGate.isSourceCoolingDown(source, clock.millis())) {
                    indexOutcomes[source] = "SOURCE_THROTTLE_COOLDOWN_ACTIVE"
                    continue
                }
                if (!sourceIndexPollingGate.tryAcquire(
                        productId = product.productId,
                        source = source,
                        window = dailyTarget.drawSlot,
                        date = dailyTarget.localDate
                    )
                ) {
                    indexOutcomes[source] = "SKIPPED_DAILY_LIMIT:${dailyTarget.drawSlot}:${dailyTarget.localDate}"
                    continue
                }
                val route = PrimarySourceEndpointResolver.resolveDiscovery(
                    source = source,
                    productId = product.productId,
                    localDate = dailyTarget.localDate,
                    drawSlot = dailyTarget.drawSlot
                )
                val url = when (route) {
                    is PrimarySourceEndpointResolution.Resolved -> route.url
                    is PrimarySourceEndpointResolution.Rejected -> {
                        indexOutcomes[source] = "INVALID_DAILY_RESULT_ROUTE: ${route.reason}"
                        continue
                    }
                }
                indexPagesRequested++
                val fetch = try {
                    fetchSource(source, product.productId, url, RawWebsiteCaptureRole.DISCOVERY_INDEX, null)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    indexOutcomes[source] = "DAILY_RESULT_UNAVAILABLE: ${error.message ?: error.javaClass.simpleName}"
                    continue
                }
                when (fetch) {
                    is PrimarySourceHttpResult.Success -> {
                        if (rawCaptureClient != null) onDataChanged()
                        if (isProviderAccessThrottlePage(fetch.response.body)) {
                            sourceIndexPollingGate.markSourceThrottled(source, clock.millis())
                            indexOutcomes[source] = "DAILY_SOURCE_ACCESS_THROTTLED_HTTP200"
                            continue
                        }
                        val parsed = parser.parseDiscovery(
                            source = source,
                            query = PrimarySourceDiscoveryQuery(
                                productId = product.productId,
                                localDate = dailyTarget.localDate,
                                drawSlot = dailyTarget.drawSlot
                            ),
                            sourceUrl = fetch.response.finalUrl,
                            rawEvidence = fetch.response.body,
                            retrievedAt = clock.instant(),
                            requestedUrl = fetch.response.requestedUrl,
                            httpStatusCode = fetch.response.statusCode,
                            responseHeaders = fetch.response.responseHeaders
                        )
                        when (parsed) {
                            is SourceFetchResult.Found -> {
                                val identity = parsed.capture.observation.identity
                                if (identity.productId == product.productId &&
                                    identity.drawSlot == dailyTarget.drawSlot &&
                                    identity.drawAt.atZone(LOTOSITime.zoneId).toLocalDate() == dailyTarget.localDate &&
                                    parsed.capture.observation.source == source
                                ) {
                                    indexPagesParsed++
                                    indexCaptures += parsed.capture
                                    indexOutcomes[source] = "DAILY_RESULT_CAPTURED:${identity.drawId}"
                                } else {
                                    indexOutcomes[source] = "DAILY_RESULT_IDENTITY_MISMATCH"
                                }
                            }
                            SourceFetchResult.NotPublished ->
                                indexOutcomes[source] = "DAILY_RESULT_NOT_PUBLISHED"
                            is SourceFetchResult.Unavailable ->
                                indexOutcomes[source] = "DAILY_RESULT_UNAVAILABLE: ${parsed.reason}"
                            is SourceFetchResult.Invalid ->
                                indexOutcomes[source] = "DAILY_RESULT_INVALID: ${parsed.reason}"
                        }
                    }
                    PrimarySourceHttpResult.NotPublished ->
                        indexOutcomes[source] = "DAILY_RESULT_NOT_PUBLISHED"
                    is PrimarySourceHttpResult.Unavailable -> {
                        markSourceCooldownForHttpRefusal(source, fetch.reason)
                        indexOutcomes[source] = "DAILY_RESULT_UNAVAILABLE: ${fetch.reason}"
                    }
                    is PrimarySourceHttpResult.Invalid ->
                        indexOutcomes[source] = "DAILY_RESULT_INVALID: ${fetch.reason}"
                }
            }
        } else if (indexCaptures.isEmpty()) {
            return UpdateAllGamesSessionOutcome(
                disposition = UpdateAllGamesDisposition.ALREADY_CURRENT,
                plan = initialPlan,
                summaryMessage = "CHƯA ĐẾN NGÀY/GIỜ CÔNG BỐ KẾT QUẢ; không gọi website."
            )
        }

        // VietVuDanh's product JSONL is also persisted in UNPARSED. This
        // keeps the fourth source reusable offline after bootstrap/restart.
        // Lotto rows do not carry DAY_13/NIGHT_21; they are bound only to an
        // independent provider's exact natural Draw ID + date + session.
        run {
            val source = PrimarySource.VIETVUDANH_GITHUB
            val url = VietVuDanhJsonlParser.urlFor(product.productId)
            val storedVietVuDanh = rawCaptureClient
                ?.readPersistedCaptures(source, product.productId)
                ?.filter {
                    it.role == RawWebsiteCaptureRole.DISCOVERY_INDEX && it.identity == null
                }
                ?.maxByOrNull { it.retrievedAt }

            val shouldFetch = (isInitialBootstrap && storedVietVuDanh == null) ||
                (dailyTarget != null && indexPagesRequested > 0)
            val fetched = if (shouldFetch) {
                indexPagesRequested++
                try {
                    fetchSource(
                        source = source,
                        productId = product.productId,
                        url = url,
                        role = RawWebsiteCaptureRole.DISCOVERY_INDEX,
                        identity = null
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    PrimarySourceHttpResult.Unavailable(error.message ?: error.javaClass.simpleName)
                }
            } else null

            val selectedResponse: PrimarySourceHttpResult? = when {
                fetched is PrimarySourceHttpResult.Success -> {
                    if (rawCaptureClient != null) onDataChanged()
                    fetched
                }
                storedVietVuDanh != null -> PrimarySourceHttpResult.Success(
                    PrimarySourceHttpResponse(
                        requestedUrl = storedVietVuDanh.requestedUrl,
                        finalUrl = storedVietVuDanh.finalUrl,
                        statusCode = storedVietVuDanh.httpStatus,
                        contentType = storedVietVuDanh.contentType,
                        body = storedVietVuDanh.body,
                        responseHeaders = storedVietVuDanh.responseHeaders
                    )
                )
                fetched != null -> fetched
                else -> null
            }
            val selectedRetrievedAt = if (fetched is PrimarySourceHttpResult.Success) {
                clock.instant()
            } else {
                storedVietVuDanh?.retrievedAt ?: clock.instant()
            }

            when (val response = selectedResponse) {
                is PrimarySourceHttpResult.Success -> {
                    if (HttpAgeHeaderValidator.inspect(response.response.responseHeaders) is HttpAgeHeaderStatus.Invalid) {
                        indexOutcomes[source] = "VIETVUDANH_INVALID_AGE_METADATA"
                    } else if (isProviderAccessThrottlePage(response.response.body)) {
                        sourceIndexPollingGate.markSourceThrottled(source, clock.millis())
                        indexOutcomes[source] = "VIETVUDANH_ACCESS_THROTTLED_HTTP200"
                    } else {
                        val parsedRows = runCatching {
                            VietVuDanhJsonlParser.parse(product.productId, response.response.body)
                        }.getOrElse { error ->
                            indexOutcomes[source] = "VIETVUDANH_JSONL_INVALID: ${error.message}"
                            emptyList()
                        }
                        val knownIdentities = indexCaptures
                            .asSequence()
                            .filter { it.observation.source != source }
                            .map { it.observation.identity }
                            .distinct()
                            .toList()
                        val matched = parsedRows.mapNotNull { row ->
                            VietVuDanhJsonlParser.bindToKnownIdentity(
                                record = row,
                                knownIdentities = knownIdentities,
                                retrievedAt = selectedRetrievedAt,
                                sourceUrl = response.response.finalUrl,
                                requestedUrl = response.response.requestedUrl,
                                httpStatusCode = response.response.statusCode,
                                responseHeaders = response.response.responseHeaders
                            )
                        }
                        indexCaptures += matched
                        indexPagesParsed += if (matched.isNotEmpty()) 1 else 0
                        if (isInitialBootstrap && (storedVietVuDanh != null || fetched is PrimarySourceHttpResult.Success)) {
                            sourceIndexPollingGate.markInitialBootstrapCaptured(product.productId, source)
                        }
                        indexOutcomes[source] =
                            "VIETVUDANH_JSONL_PARSED:${parsedRows.size}:BOUND:${matched.size}:" +
                                "UNBOUND:${parsedRows.size - matched.size}:" +
                                if (storedVietVuDanh != null && fetched !is PrimarySourceHttpResult.Success) {
                                    "REUSED_RAW"
                                } else {
                                    "CAPTURED_RAW"
                                }
                    }
                }
                PrimarySourceHttpResult.NotPublished ->
                    indexOutcomes[source] = "VIETVUDANH_DATASET_NOT_PUBLISHED"
                is PrimarySourceHttpResult.Unavailable -> {
                    markSourceCooldownForHttpRefusal(source, response.reason)
                    indexOutcomes[source] =
                        if (storedVietVuDanh != null) {
                            "VIETVUDANH_UNAVAILABLE_REUSED_RAW: ${response.reason}"
                        } else {
                            "VIETVUDANH_UNAVAILABLE: ${response.reason}"
                        }
                }
                is PrimarySourceHttpResult.Invalid ->
                    indexOutcomes[source] = "VIETVUDANH_INVALID: ${response.reason}"
                null -> indexOutcomes[source] = "VIETVUDANH_NOT_REQUESTED_NO_STORED_CAPTURE"
            }
        }

        // A repeated manual tap or a second scheduler wake in the same source window
        // is a no-network result, not a failed intake.
        if (indexPagesRequested == 0 && indexCaptures.isEmpty() &&
            (isInitialBootstrap || dailyTarget != null)
        ) {
            return UpdateAllGamesSessionOutcome(
                disposition = UpdateAllGamesDisposition.ALREADY_CURRENT,
                plan = initialPlan,
                summaryMessage = if (isInitialBootstrap) {
                    "RAW BOOTSTRAP ĐANG CHỜ: các nguồn đã được lưu hoặc còn trong thời gian nghỉ; không gọi website lặp lại."
                } else {
                    "ĐÃ GIỚI HẠN TẦN SUẤT: cửa sổ nguồn này đã được lấy; không gọi website lặp lại."
                }
            )
        }

        // Persist every successfully parsed discovery capture into the existing Raw Evidence
        // store BEFORE the 2-of-4 canonical admission gate. This keeps source-proven but unverified draws
        // available for later corroboration without allowing them into Canonical History.
        var rawEvidenceRecordsAppended = 0
        indexCaptures.forEach { capture ->
            val alreadyStored = evidenceStore.findRecords { observation ->
                observation.source == capture.observation.source &&
                    observation.identity == capture.observation.identity &&
                    observation.sha256.equals(capture.observation.sha256, ignoreCase = true) &&
                    LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                        capture.observation.identity.productId,
                        observation.normalizedResult
                    ) == LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                        capture.observation.identity.productId,
                        capture.observation.normalizedResult
                    )
            }.isNotEmpty()
            if (!alreadyStored) {
                evidenceStore.append(
                    StoredSourceEvidence(
                        observation = capture.observation,
                        sourceUrl = capture.sourceUrl,
                        rawEvidence = capture.rawEvidence,
                        requestedUrl = capture.requestedUrl,
                        httpStatusCode = capture.httpStatusCode,
                        responseHeaders = capture.responseHeaders
                    )
                )
                rawEvidenceRecordsAppended++
            }
        }
        if (rawEvidenceRecordsAppended > 0) onDataChanged()

        // Resolve each numeric provider Draw ID by a source-level identity quorum.
        // One provider with a bad date/slot must not erase a draw corroborated by
        // two independent providers. Each source gets one vote only if its own
        // records for that numeric ID agree on exactly one DrawIdentity.
        val candidateIndexCaptures = indexCaptures.filter {
            it.observation.source in PrimarySource.ACTIVE_PRIMARY_SOURCES
        }
        val identitiesByNumericDrawId = candidateIndexCaptures
            .filter { DrawIdSequenceAuditor.isNaturalDrawId(it.observation.identity.drawId) }
            .groupBy { it.observation.identity.drawId.toBigInteger() }
        val resolvedIdentityByNumericDrawId = identitiesByNumericDrawId.mapNotNull { (numericId, captures) ->
            val sourceVotes = captures.groupBy { it.observation.source }.mapNotNull { (source, providerCaptures) ->
                val providerRecords = providerCaptures.map { capture ->
                    val canonicalKey = LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                        product.productId,
                        capture.observation.normalizedResult
                    )
                    canonicalKey?.let { capture.observation.identity to it }
                }.filterNotNull().distinct()
                if (providerRecords.size == 1) source to providerRecords.single().first else null
            }
            val ranked = sourceVotes.groupBy({ it.second }, { it.first })
                .mapValues { (_, sources) -> sources.distinct().size }
                .entries.sortedByDescending { it.value }
            val winner = ranked.firstOrNull()
            val hasIdentityConflict = ranked.size > 1
            val accepted = winner != null && (
                !hasIdentityConflict ||
                    (winner.value >= PrimarySource.MINIMUM_PRIMARY_QUORUM &&
                        ranked.count { it.value == winner.value } == 1)
                )
            if (accepted) numericId to winner!!.key else null
        }.toMap()
        val ambiguousNumericDrawIds = identitiesByNumericDrawId.keys - resolvedIdentityByNumericDrawId.keys
        // Numeric keys are for conflict grouping only. Keep provider-issued ID strings
        // unchanged in diagnostics so leading zeroes remain visible to operators.
        val ambiguousDrawIdLabels = identitiesByNumericDrawId
            .filterKeys { it in ambiguousNumericDrawIds }
            .values
            .flatten()
            .map { it.observation.identity.drawId }
            .distinct()
            .sortedWith(DrawIdSequenceAuditor::compareNaturalDrawIds)
        val selectedNumericDrawIdsLatestFirst = identitiesByNumericDrawId.keys
            .filterNot { it in ambiguousNumericDrawIds }
            .sorted()
            .asReversed()
            .take(maxRecordsPerProduct)

        if (selectedNumericDrawIdsLatestFirst.isEmpty()) {
            if (dailyDatedResultMode && indexCaptures.isEmpty()) {
                return UpdateAllGamesSessionOutcome(
                    disposition = UpdateAllGamesDisposition.NO_DATA,
                    plan = initialPlan,
                    summaryMessage = "Không có trang kết quả hợp lệ trong cửa sổ hôm nay; dữ liệu hiện có được giữ nguyên. " +
                        PrimarySource.ACTIVE_PRIMARY_SOURCES.joinToString { source ->
                            "${source.name}=${indexOutcomes[source] ?: "NOT_REQUESTED"}"
                        }
                )
            }
            return UpdateAllGamesSessionOutcome(
                disposition = UpdateAllGamesDisposition.FAILED,
                plan = initialPlan,
                errorMessage = "Không nguồn nào cung cấp được mã kỳ tự nhiên, không mơ hồ để phân tích.",
                backfillCounts = UpdateAllGamesCounts(failed = 1),
                summaryMessage = "BỂ DỮ LIỆU DỪNG: không có mã kỳ hợp lệ. " +
                    indexOutcomes.entries.joinToString { "${it.key.name}=${it.value}" } +
                    "; mã kỳ mơ hồ bị loại: " + ambiguousDrawIdLabels.joinToString(",").ifBlank { "none" }
            )
        }

        val identities = selectedNumericDrawIdsLatestFirst.mapNotNull { numericDrawId ->
            resolvedIdentityByNumericDrawId[numericDrawId]
        }.distinct()
        // SyncDatePlanner consumes provider Draw ID strings, not numeric sort keys.
        // Keep the normalized source IDs here after numeric ordering/deduplication.
        val drawIdsLatestFirst = identities
            .map { it.drawId }
            .distinctBy { it.toBigInteger() }
        val capturesByIdentity = identities.associateWith { identity ->
            indexCaptures
                .filter { it.observation.identity == identity }
                .groupBy { it.observation.source }
                .mapNotNull { (source, sourceCaptures) ->
                    // One provider receives one vote. If its persisted pages
                    // disagree on the payload for this exact identity, exclude
                    // that provider instead of letting associateBy() pick the
                    // last page and hide the internal conflict.
                    val providerResults = sourceCaptures
                        .map { it.observation.normalizedResult }
                        .distinct()
                    if (providerResults.size != 1) {
                        null
                    } else {
                        source to sourceCaptures.maxByOrNull { it.observation.retrievedAt }
                    }
                }
                .mapNotNull { (source, capture) -> capture?.let { source to it } }
                .toMap()
                .toMutableMap()
        }

        var aggregate = UpdateAllGamesCounts()
        var lastReport: ManualRefreshReport? = null
        var latestVerifiedDrawId: String? = null
        identities.forEachIndexed { index, identity ->
            // Incremental mode: a Canonical TRUE row with two independently
            // persisted, matching immutable source records is complete. Do not
            // re-fetch its dated provider pages on every daily run.
            val existingCanonical = records.firstOrNull {
                it.identity == identity && it.verificationStatus == VerificationStatus.TRUE.name
            }
            if (existingCanonical != null) {
                val existingNormalized = canonicalResult(existingCanonical.payload)
                val storedObservations = evidenceStore.findRecords { observation ->
                    observation.identity == identity &&
                        LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                            identity.productId,
                            observation.normalizedResult
                        ) == existingNormalized &&
                        observation.source in PrimarySource.ACTIVE_PRIMARY_SOURCES
                }.map { it.observation }
                if (VerifiedCanonicalEvidenceSkipPolicy.canSkip(
                        identity = identity,
                        canonicalStatus = existingCanonical.verificationStatus,
                        canonicalNormalizedResult = existingNormalized,
                        storedObservations = storedObservations
                    )
                ) {
                    aggregate = aggregate.include(UpdateAllGamesDisposition.ALREADY_CURRENT)
                    latestVerifiedDrawId = maxDrawId(latestVerifiedDrawId, identity.drawId)
                    return@forEachIndexed
                }
            }

            val drawDate = identity.drawAt.atZone(LOTOSITime.zoneId).toLocalDate()
            onEvent(
                UpdateAllGamesEvent.BackfillProgress(
                    task = task,
                    currentDate = drawDate,
                    index = index + 1,
                    total = identities.size
                )
            )
            val captures = capturesByIdentity.getValue(identity)
            val outcomes = PrimarySource.ACTIVE_PRIMARY_SOURCES.associateWith { source ->
                if (source in captures) "CAPTURED_FROM_BULK_INDEX"
                else indexOutcomes[source] ?: "NOT_PRESENT_IN_BULK_INDEX"
            }.toMutableMap()

            var verification = TwoOfThreeVerifier().verify(
                identity,
                captures.values.map { it.observation }
            )

            // If not already at quorum, fill missing observations only from the
            // source-proven draw date, concrete slot and natural Draw ID.
            // Retry the exact identity against every approved source missing evidence.
            for (source in listOf(
                PrimarySource.XSKT_COM_VN,
                PrimarySource.MINH_CHINH,
                PrimarySource.MINH_NGOC_NET_VN,
                PrimarySource.VIETVUDANH_GITHUB
            )) {
                if (verification.status == VerificationStatus.TRUE) break
                if (source in captures) continue
                if (source == PrimarySource.VIETVUDANH_GITHUB) {
                    outcomes[source] = "VIETVUDANH_JSONL_ALREADY_CHECKED"
                    continue
                }
                if (sourceIndexPollingGate.isSourceCoolingDown(source, clock.millis())) {
                    outcomes[source] = "SOURCE_THROTTLE_COOLDOWN_ACTIVE"
                    continue
                }
                // In daily dated-result mode all providers were already requested once.
                // Never issue a second page request for the same product/session/day.
                if (dailyDatedResultMode) {
                    outcomes[source] = outcomes[source] ?: "DAILY_PAGE_ALREADY_ATTEMPTED"
                    continue
                }
                // Historical identities are admitted only from the bounded initial
                // indexes. Dated-page corroboration is reserved for current/recent draws;
                // it is never used to crawl the 200-row history one page at a time.
                val currentLocalDate = clock.instant().atZone(LOTOSITime.zoneId).toLocalDate()
                if (drawDate.isBefore(currentLocalDate.minusDays(1))) {
                    outcomes[source] = "HISTORICAL_EXACT_LOOKUP_SUPPRESSED"
                    continue
                }
                if (!exactDrawLookupGate.tryAcquire(identity, source)) {
                    outcomes[source] = "EXACT_LOOKUP_ALREADY_ATTEMPTED"
                    continue
                }
                val route = PrimarySourceEndpointResolver.resolveDiscovery(
                    source = source,
                    productId = identity.productId,
                    localDate = drawDate,
                    drawSlot = identity.drawSlot,
                    targetDrawId = identity.drawId
                )
                val url = when (route) {
                    is PrimarySourceEndpointResolution.Resolved -> route.url
                    is PrimarySourceEndpointResolution.Rejected -> {
                        outcomes[source] = "INVALID_EXACT_ROUTE: ${route.reason}"
                        continue
                    }
                }
                val fetch = try {
                    fetchSource(source, identity.productId, url, RawWebsiteCaptureRole.DATED_RESULT, identity)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    outcomes[source] = "EXACT_ID_UNAVAILABLE: ${error.message ?: error.javaClass.simpleName}"
                    continue
                }
                when (fetch) {
                    is PrimarySourceHttpResult.Success -> {
                        if (rawCaptureClient != null) onDataChanged()
                        if (isProviderAccessThrottlePage(fetch.response.body)) {
                            sourceIndexPollingGate.markSourceThrottled(source, clock.millis())
                            outcomes[source] = "EXACT_SOURCE_ACCESS_THROTTLED_HTTP200"
                            continue
                        }
                        val parsed = parser.parseDiscovery(
                            source = source,
                            query = PrimarySourceDiscoveryQuery(
                                productId = identity.productId,
                                localDate = drawDate,
                                drawSlot = identity.drawSlot,
                                targetDrawId = identity.drawId
                            ),
                            sourceUrl = fetch.response.finalUrl,
                            rawEvidence = fetch.response.body,
                            retrievedAt = clock.instant(),
                            requestedUrl = fetch.response.requestedUrl,
                            httpStatusCode = fetch.response.statusCode,
                            responseHeaders = fetch.response.responseHeaders
                        )
                        when (parsed) {
                            is SourceFetchResult.Found -> {
                                if (parsed.capture.observation.identity == identity &&
                                    HttpAgeHeaderValidator.inspect(parsed.capture.responseHeaders) !is HttpAgeHeaderStatus.Invalid
                                ) {
                                    captures[source] = parsed.capture
                                    outcomes[source] = "CAPTURED_BY_EXACT_ID"
                                } else {
                                    outcomes[source] = "INVALID_EXACT_IDENTITY_OR_METADATA"
                                }
                            }
                            SourceFetchResult.NotPublished ->
                                outcomes[source] = "EXACT_ID_NOT_PUBLISHED"
                            is SourceFetchResult.Unavailable ->
                                outcomes[source] = "EXACT_ID_UNAVAILABLE: ${parsed.reason}"
                            is SourceFetchResult.Invalid ->
                                outcomes[source] = "EXACT_ID_INVALID: ${parsed.reason}"
                        }
                    }
                    PrimarySourceHttpResult.NotPublished ->
                        outcomes[source] = "EXACT_ID_NOT_PUBLISHED"
                    is PrimarySourceHttpResult.Unavailable -> {
                        markSourceCooldownForHttpRefusal(source, fetch.reason)
                        outcomes[source] = "EXACT_ID_UNAVAILABLE: ${fetch.reason}"
                    }
                    is PrimarySourceHttpResult.Invalid ->
                        outcomes[source] = "EXACT_ID_INVALID: ${fetch.reason}"
                }
                verification = TwoOfThreeVerifier().verify(
                    identity,
                    captures.values.map { it.observation }
                )
            }

            val canonicalPayloadAgrees = existingCanonical != null &&
                verification.status == VerificationStatus.TRUE &&
                captures.values.filter { it.observation.source in verification.agreeingSources }
                    .all {
                        LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                            identity.productId,
                            it.observation.normalizedResult
                        ) == canonicalResult(existingCanonical.payload)
                    }

            if (canonicalPayloadAgrees) {
                // Existing Canonical rows stay immutable. Add a new evidence version
                // only when this source + exact identity + raw SHA-256 + normalized
                // payload has not already been persisted. Repeated polling of the
                // same provider response must not create duplicate metadata records.
                var appendedEvidence = false
                captures.values.forEach { capture ->
                    val alreadyStored = evidenceStore.findRecords { observation ->
                        observation.source == capture.observation.source &&
                            observation.identity == capture.observation.identity &&
                            observation.sha256.equals(capture.observation.sha256, ignoreCase = true) &&
                            LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                                capture.observation.identity.productId,
                                observation.normalizedResult
                            ) == LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                                capture.observation.identity.productId,
                                capture.observation.normalizedResult
                            )
                    }.isNotEmpty()
                    if (!alreadyStored) {
                        evidenceStore.append(
                            StoredSourceEvidence(
                                observation = capture.observation,
                                sourceUrl = capture.sourceUrl,
                                rawEvidence = capture.rawEvidence,
                                requestedUrl = capture.requestedUrl,
                                httpStatusCode = capture.httpStatusCode,
                                responseHeaders = capture.responseHeaders
                            )
                        )
                        appendedEvidence = true
                    }
                }
                if (appendedEvidence) onDataChanged()
                aggregate = aggregate.include(UpdateAllGamesDisposition.ALREADY_CURRENT)
                latestVerifiedDrawId = maxDrawId(latestVerifiedDrawId, identity.drawId)
            } else {
                val stableCaptures = captures.values.map(::reuseExistingEvidence)
                val report = try {
                    manualRefresh.refresh(
                        identity = identity,
                        preFetchedCaptures = stableCaptures,
                        preFetchedOutcomes = outcomes
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                if (report != null) {
                    lastReport = report
                    // ManualRefresh persists immutable evidence before the 2-of-4
                    // Canonical admission gate. Propagate its actual durable changes
                    // to the single end-of-run device-sync signal.
                    if (report.status == ManualRefreshStatus.SAVED ||
                        report.auditRecordId != null ||
                        report.evidenceRecordIds.isNotEmpty()
                    ) onDataChanged()
                }
                aggregate = aggregate.include(report.toDisposition())
                if (report?.verification?.status == VerificationStatus.TRUE &&
                    report.status in setOf(ManualRefreshStatus.SAVED, ManualRefreshStatus.ALREADY_CURRENT)
                ) {
                    latestVerifiedDrawId = maxDrawId(latestVerifiedDrawId, identity.drawId)
                }
            }
            yield()
        }

        records = try {
            readProductHistory(product)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return failed("Không đọc lại được Canonical History: ${error.message ?: error.javaClass.simpleName}")
        }
        val finalPlan = SyncDatePlanner().plan(
            query = query,
            records = records,
            now = clock.instant(),
            observedProviderDrawIds = drawIdsLatestFirst,
            quorumLatestDrawId = latestVerifiedDrawId
        )
        val remaining = finalPlan.missingDrawIds.size
        val disposition = when {
            aggregate.failed > 0 -> UpdateAllGamesDisposition.FAILED
            aggregate.conflicts > 0 -> UpdateAllGamesDisposition.CONFLICT
            aggregate.pending > 0 || !finalPlan.windowComplete -> UpdateAllGamesDisposition.PENDING
            aggregate.saved > 0 -> UpdateAllGamesDisposition.SAVED
            aggregate.alreadyCurrent > 0 -> UpdateAllGamesDisposition.ALREADY_CURRENT
            aggregate.noData > 0 -> UpdateAllGamesDisposition.NO_DATA
            else -> UpdateAllGamesDisposition.PENDING
        }
        val detail = buildString {
            append(if (isInitialBootstrap) "KHỞI TẠO BỂ RAW 200 KỲ: " else "CẬP NHẬT THEO NGÀY: ")
            append("BỂ RAW RESERVOIR: ")
            append(indexPagesParsed)
            append("/")
            append(indexPagesRequested)
            append(" trang discovery index đã phân tích/đã yêu cầu; ")
            append(PrimarySource.ACTIVE_PRIMARY_SOURCES.joinToString { source ->
                "${source.name}=${indexOutcomes[source] ?: "NOT_REQUESTED"}"
            })
            append("; ")
            append(drawIdsLatestFirst.size)
            append(" mã kỳ tự nhiên duy nhất; ")
            append(identities.size)
            append(" định danh đã đưa qua bộ lọc 2/4; ")
            append("mã kỳ mơ hồ bị loại=${ambiguousDrawIdLabels.joinToString(",").ifBlank { "none" }}. ")
            append("Lưu mới ${aggregate.saved}, đã có ${aggregate.alreadyCurrent}, chờ ${aggregate.pending}, ")
            append("mâu thuẫn ${aggregate.conflicts}, lỗi ${aggregate.failed}. ")
            append("Cửa sổ Canonical: ${finalPlan.verifiedWindowDrawCount}/161; còn thiếu $remaining mã kỳ. ")
            append(finalPlan.reason)
        }
        return UpdateAllGamesSessionOutcome(
            disposition = disposition,
            plan = finalPlan,
            refreshReport = lastReport,
            backfillTargetCount = identities.size,
            backfillProcessedCount = identities.size,
            remainingBackfillDraws = remaining,
            backfillCounts = aggregate,
            summaryMessage = detail
        )
    }

    private fun replayPersistedCaptures(
        source: PrimarySource,
        product: LotteryProduct,
        query: LatestDrawDiscoveryQuery
    ): PersistedRawCaptureReplay {
        val stored = rawCaptureClient?.readPersistedCaptures(source, product.productId).orEmpty()
        if (stored.isEmpty()) {
            return PersistedRawCaptureReplay(0, 0, 0, emptyList(), emptyList())
        }
        val candidates = mutableListOf<PrimarySourceCapture>()
        val throttles = mutableListOf<RawWebsiteCapture>()
        var parsedCount = 0
        var failures = 0

        stored.forEach { capture ->
            if (isProviderAccessThrottlePage(capture.body)) {
                throttles += capture
                return@forEach
            }
            if (HttpAgeHeaderValidator.inspect(capture.responseHeaders) is HttpAgeHeaderStatus.Invalid) {
                failures++
                return@forEach
            }
            when (capture.role) {
                RawWebsiteCaptureRole.DISCOVERY_INDEX -> {
                    val batch = runCatching {
                        parseDiscoveryIndexCapture(
                            source = source,
                            query = query,
                            requestedUrl = capture.requestedUrl,
                            finalUrl = capture.finalUrl,
                            retrievedAt = capture.retrievedAt,
                            statusCode = capture.httpStatus,
                            responseHeaders = capture.responseHeaders,
                            body = capture.body
                        )
                    }.getOrElse {
                        failures++
                        emptyList()
                    }
                    if (batch.isEmpty()) failures++ else {
                        parsedCount++
                        candidates += batch
                    }
                }
                RawWebsiteCaptureRole.DATED_RESULT -> {
                    val identity = capture.identity
                    if (identity == null) {
                        failures++
                        return@forEach
                    }
                    val date = identity.drawAt.atZone(LOTOSITime.zoneId).toLocalDate()
                    val parsed = runCatching {
                        parser.parseDiscovery(
                            source = source,
                            query = PrimarySourceDiscoveryQuery(
                                productId = product.productId,
                                localDate = date,
                                drawSlot = identity.drawSlot,
                                targetDrawId = identity.drawId
                            ),
                            sourceUrl = capture.finalUrl,
                            rawEvidence = capture.body,
                            retrievedAt = capture.retrievedAt,
                            requestedUrl = capture.requestedUrl,
                            httpStatusCode = capture.httpStatus,
                            responseHeaders = capture.responseHeaders
                        )
                    }.getOrNull()
                    if (parsed is SourceFetchResult.Found &&
                        parsed.capture.observation.identity == identity &&
                        parsed.capture.observation.source == source
                    ) {
                        parsedCount++
                        candidates += parsed.capture
                    } else {
                        failures++
                    }
                }
                null -> failures++
            }
        }
        return PersistedRawCaptureReplay(
            storedCaptureCount = stored.size,
            parsedCaptureCount = parsedCount,
            parseFailureCount = failures,
            throttleCaptures = throttles,
            candidates = candidates
        )
    }

    private fun markSourceCooldownForHttpRefusal(source: PrimarySource, reason: String) {
        if (Regex("""HTTP\s*(403|429|503)\b""", RegexOption.IGNORE_CASE).containsMatchIn(reason)) {
            sourceIndexPollingGate.markSourceThrottled(source, clock.millis())
        }
    }
    private fun parseDiscoveryIndexCapture(
        source: PrimarySource,
        query: LatestDrawDiscoveryQuery,
        requestedUrl: String,
        finalUrl: String,
        retrievedAt: java.time.Instant,
        statusCode: Int,
        responseHeaders: Map<String, String>,
        body: ByteArray
    ): List<PrimarySourceCapture> = parser.parseDiscoveryBatch(
        source = source,
        query = PrimarySourceDiscoveryQuery(
            productId = query.productId,
            localDate = null,
            drawSlot = query.drawSlot
        ),
        sourceUrl = finalUrl,
        rawEvidence = body,
        retrievedAt = retrievedAt,
        requestedUrl = requestedUrl,
        httpStatusCode = statusCode,
        responseHeaders = responseHeaders
    )

    /**
     * Persist every HTTP response in the UNPARSED Raw Lake before parser admission.
     * The legacy fetcher remains the test/fallback transport when no raw client is injected.
     */
    private suspend fun fetchSource(
        source: PrimarySource,
        productId: String,
        url: String,
        role: RawWebsiteCaptureRole,
        identity: com.lotosi.app.domain.DrawIdentity?
    ): PrimarySourceHttpResult {
        val rawClient = rawCaptureClient
            ?: return httpFetcher.fetch(source, url)
        return when (val raw = rawClient.fetch(url, source, productId, role, identity)) {
            is RawWebsiteFetchResult.Success -> PrimarySourceHttpResult.Success(
                PrimarySourceHttpResponse(
                    requestedUrl = raw.capture.requestedUrl,
                    finalUrl = raw.capture.finalUrl,
                    statusCode = raw.capture.httpStatus,
                    contentType = raw.capture.contentType,
                    body = raw.capture.body,
                    responseHeaders = raw.capture.responseHeaders
                )
            )
            is RawWebsiteFetchResult.Failure -> PrimarySourceHttpResult.Unavailable(raw.reason)
        }
    }

    private fun reuseExistingEvidence(capture: PrimarySourceCapture): PrimarySourceCapture {
        val existing = evidenceStore.findRecords { observation ->
            observation.source == capture.observation.source &&
                observation.identity == capture.observation.identity &&
                observation.sha256.equals(capture.observation.sha256, ignoreCase = true) &&
                LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                    capture.observation.identity.productId,
                    observation.normalizedResult
                ) == LotteryResultPayloadCanonicalizer.canonicalizeStoredResultKey(
                    capture.observation.identity.productId,
                    capture.observation.normalizedResult
                )
        }.maxByOrNull { it.observation.retrievedAt } ?: return capture
        return capture.copy(
            observation = existing.observation,
            sourceUrl = existing.sourceUrl,
            rawEvidence = existing.rawEvidence,
            requestedUrl = existing.requestedUrl,
            httpStatusCode = existing.httpStatusCode,
            responseHeaders = existing.responseHeaders
        )
    }

    private fun readProductHistory(product: LotteryProduct): List<CanonicalDrawHistoryEntry> =
        product.drawSlots.flatMap { slot ->
            historyReader.readSessionHistory(product.productId, slot.slotId)
        }.sortedWith { first, second ->
            val a = DrawIdSequenceAuditor.isNaturalDrawId(first.identity.drawId)
            val b = DrawIdSequenceAuditor.isNaturalDrawId(second.identity.drawId)
            when {
                a && b -> DrawIdSequenceAuditor.compareNaturalDrawIds(first.identity.drawId, second.identity.drawId)
                a -> -1
                b -> 1
                else -> first.identity.drawId.compareTo(second.identity.drawId)
            }
        }

    private fun canonicalResult(payload: LotteryResultPayload): String =
        LotteryResultPayloadCanonicalizer.normalizedResult(payload)

    private fun maxDrawId(current: String?, candidate: String): String =
        if (current == null || DrawIdSequenceAuditor.compareNaturalDrawIds(candidate, current) > 0) candidate
        else current

    private fun ManualRefreshReport?.toDisposition(): UpdateAllGamesDisposition = when (this?.status) {
        ManualRefreshStatus.SAVED -> UpdateAllGamesDisposition.SAVED
        ManualRefreshStatus.ALREADY_CURRENT -> UpdateAllGamesDisposition.ALREADY_CURRENT
        ManualRefreshStatus.PENDING -> UpdateAllGamesDisposition.PENDING
        ManualRefreshStatus.CONFLICT -> UpdateAllGamesDisposition.CONFLICT
        ManualRefreshStatus.STORAGE_REJECTED,
        ManualRefreshStatus.INVALID_SOURCE_SET,
        ManualRefreshStatus.INVALID_CAPTURE,
        ManualRefreshStatus.ADMISSION_REJECTED,
        null -> UpdateAllGamesDisposition.FAILED
    }

    private fun failed(message: String) = UpdateAllGamesSessionOutcome(
        disposition = UpdateAllGamesDisposition.FAILED,
        errorMessage = message,
        backfillCounts = UpdateAllGamesCounts(failed = 1),
        summaryMessage = message
    )

    private companion object {
        const val REQUIRED_PRODUCT_SCOPE_COUNT = 5
        const val DEFAULT_RECORDS_PER_PRODUCT = 200
    }
}
/**
 * Recognizes an explicit access-throttling/challenge document returned with
 * HTTP 200. Such a body remains immutable UNPARSED evidence but is not a draw
 * index and must never close the bootstrap checkpoint.
 */
internal fun isProviderAccessThrottlePage(body: ByteArray): Boolean {
    if (body.isEmpty()) return false
    val text = String(body, Charsets.UTF_8).lowercase()
    val minhChinhChallenge = text.contains("đang kiểm tra truy cập") &&
        text.contains("phát hiện nhiều truy cập cùng lúc từ thiết bị của bạn")
    val commonChallenge = text.contains("verify you are human") ||
        text.contains("checking your browser") ||
        text.contains("access denied") && text.contains("captcha")
    return minhChinhChallenge || commonChallenge
}

