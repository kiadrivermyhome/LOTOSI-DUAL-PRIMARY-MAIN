package com.lotosi.app.data

import com.lotosi.app.domain.DatasetSnapshotScope
import com.lotosi.app.domain.DrawIdSequenceAuditor
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.hasIndependentDrawMetadataQuorum
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LOTOSITime
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.SourceEvidenceStore
import com.lotosi.app.domain.SourceObservation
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
import java.math.BigInteger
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
internal data class OfficialDrawMetadataKey(
    val drawDate: LocalDate,
    val drawSlot: String
)

private data class OfficialDrawSourceVote(
    val source: PrimarySource,
    val normalizedResult: String,
    val metadataKey: OfficialDrawMetadataKey?,
    val canInheritResolvedMetadata: Boolean,
    val captures: List<PrimarySourceCapture>
)

class BulkSourceReservoirCoordinator(
    private val getProductCatalog: GetProductCatalogUseCase,
    private val rawCaptureRunner: RawWebsiteCaptureRunner,
    private val parser: PrimarySourceBatchParser,
    private val evidenceStore: SourceEvidenceStore,
    private val manualRefresh: ManualRefreshRunner,
    private val historyReader: ProductSlotCanonicalHistoryReader,
    private val clock: Clock = LOTOSITime.systemClock(),
    private val maxRecordsPerProduct: Int = DEFAULT_RECORDS_PER_PRODUCT,
    private val onDataChanged: () -> Unit = {},
    private val sourceIndexPollingGate: SourceIndexPollingGate = InMemorySourceIndexPollingGate(),
    private val exactDrawLookupGate: ExactDrawLookupGate = InMemoryExactDrawLookupGate(),
    private val vietVuDanhRecordsReader: (String, ByteArray) -> List<VietVuDanhJsonlParser.Record> =
        VietVuDanhJsonlParser::parse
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
            // Phase 1: persist RAW responses for all five products before any parsing/admission.
            val intakeResults = tasks.mapIndexed { index, task ->
                publishEvent(UpdateAllGamesEvent.SessionStarted(task, index + 1, tasks.size))
                withContext(Dispatchers.IO) { collectRawIntake(task) }
                    .also { result -> if (result.captureIds.isNotEmpty() && result.sourceOutcomes.values.any { it == "RAW_CAPTURED" }) dataChangedDuringRun = true }
            }
            val intakeBarrier = FiveProductRawIntakeBarrier(tasks.map { it.productId }.toSet())
            if (!intakeBarrier.isOpen(intakeResults)) {
                val missing = intakeBarrier.missingProductIds(intakeResults).sorted()
                val reason = "RAW_INTAKE_BARRIER_CLOSED: missing/non-terminal products=" + missing.joinToString()
                publishEvent(UpdateAllGamesEvent.Rejected(reason))
                return UpdateAllGamesRunResult.Rejected(reason)
            }

            // Phase 2: replay persisted RAW captures, then parse/reconcile/admit.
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

    /**
     * Phase-one RAW-only intake. No parsing, Evidence persistence, quorum or
     * Canonical write is allowed in this method. Existing captures are reused.
     */
    private suspend fun collectRawIntake(task: UpdateAllGamesTask): RawIntakeResult {
        val product = LotteryProduct.entries.singleOrNull { it.productId == task.productId }
            ?: return RawIntakeResult(task.productId, true, emptySet(), emptyMap(), "Unknown product")
        val querySlot = if (product.productId == "LOTTO_5_35") {
            DatasetSnapshotScope.ALL_SESSIONS
        } else task.drawSlot
        val outcomes = linkedMapOf<String, String>()
        val captureIds = linkedSetOf<String>()
        val persisted = try {
            rawCaptureRunner.readDiscoveryCaptures(product.productId)
        } catch (error: Exception) {
            return RawIntakeResult(
                productId = product.productId,
                terminal = true,
                captureIds = emptySet(),
                sourceOutcomes = mapOf("RAW_STORE" to "READ_FAILED"),
                failureReason = error.message ?: error.javaClass.simpleName
            )
        }
        val existingBySource = persisted.groupBy { it.source }
        for (source in PrimarySource.ACTIVE_PRIMARY_SOURCES) {
            val existing = existingBySource[source].orEmpty()
            if (existing.isNotEmpty()) {
                // The RAW store exposes immutable SHA-256 fingerprints as stable
                // capture references; record them in the intake receipt so the
                // barrier can audit exactly which persisted bytes were reused.
                existing.forEach { captureIds += it.sha256 }
                outcomes[source.name] = "REUSED_RAW:${existing.size}"
                // RAW intake only records/reuses bytes. The replay/admission phase
                // owns the bootstrap-complete checkpoint after it has parsed the
                // persisted capture, so keep the initial-bootstrap state pending here.
                continue
            }
            if (sourceIndexPollingGate.isSourceCoolingDown(source, clock.millis())) {
                outcomes[source.name] = "COOLDOWN_NO_FETCH"
                continue
            }
            if (!sourceIndexPollingGate.tryBeginInitialBootstrap(product.productId, source, clock.millis())) {
                outcomes[source.name] = "BOOTSTRAP_ALREADY_CLAIMED"
                continue
            }
            val route = if (source == PrimarySource.VIETVUDANH_GITHUB) {
                PrimarySourceEndpointResolution.Resolved(VietVuDanhJsonlParser.urlFor(product.productId))
            } else {
                PrimarySourceEndpointResolver.resolveDiscovery(
                    source = source,
                    productId = product.productId,
                    localDate = null,
                    drawSlot = querySlot
                )
            }
            when (route) {
                is PrimarySourceEndpointResolution.Rejected ->
                    outcomes[source.name] = "ROUTE_REJECTED:${route.reason}"
                is PrimarySourceEndpointResolution.Resolved -> {
                    val result = try {
                        rawCaptureRunner.fetch(
                            url = route.url,
                            source = source,
                            productId = product.productId,
                            role = RawWebsiteCaptureRole.DISCOVERY_INDEX,
                            identity = null
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        RawWebsiteFetchResult.Failure(error.message ?: error.javaClass.simpleName)
                    }
                    when (result) {
                        is RawWebsiteFetchResult.Success -> {
                            captureIds += result.capture.sha256
                            outcomes[source.name] = "RAW_CAPTURED"
                            // Do not mark bootstrap complete during RAW-only intake.
                            // collectProduct() marks it after replaying persisted RAW.
                        }
                        is RawWebsiteFetchResult.Failure -> {
                            outcomes[source.name] = "RAW_INTAKE_UNAVAILABLE:${result.reason}"
                            sourceIndexPollingGate.markSourceThrottled(source, clock.millis())
                        }
                    }
                }
            }
        }
        return RawIntakeResult(
            productId = product.productId,
            terminal = true,
            captureIds = captureIds,
            sourceOutcomes = outcomes
        )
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

        if (isInitialBootstrap) {
            // One inventory read per product avoids rescanning the entire RAW
            // capture store once for each of the four active sources.
            val persistedDiscoveryCapturesBySource = rawCaptureRunner.readDiscoveryCaptures(product.productId)
                .groupBy { it.source }
            for (source in PrimarySource.ACTIVE_PRIMARY_SOURCES) {
                if (source == PrimarySource.VIETVUDANH_GITHUB) {
                    // VietVuDanh is a raw NDJSON dataset, not an HTML history page.
                    continue
                }
                // Replay ALL persisted discovery captures before consulting the
                // network cooldown. A cooldown must never hide stored history.
                val storedRawCaptures = persistedDiscoveryCapturesBySource[source].orEmpty()
                if (storedRawCaptures.isNotEmpty()) {
                    val throttleCaptures = storedRawCaptures.filter {
                        isProviderAccessThrottlePage(it.body)
                    }
                    val replayableCaptures = storedRawCaptures.filterNot {
                        isProviderAccessThrottlePage(it.body)
                    }
                    if (replayableCaptures.isNotEmpty()) {
                        sourceIndexPollingGate.markInitialBootstrapCaptured(product.productId, source)
                        val ageValidCaptures = replayableCaptures.filter {
                            HttpAgeHeaderValidator.inspect(it.responseHeaders) !is HttpAgeHeaderStatus.Invalid
                        }
                        val invalidAgeCaptureCount = replayableCaptures.size - ageValidCaptures.size
                        var replayedCandidates = 0
                        ageValidCaptures.forEach { storedRaw ->
                            val batch = parseDiscoveryIndexCapture(
                                source = source,
                                query = query,
                                requestedUrl = storedRaw.requestedUrl,
                                finalUrl = storedRaw.finalUrl,
                                retrievedAt = storedRaw.retrievedAt,
                                statusCode = storedRaw.httpStatus,
                                responseHeaders = storedRaw.responseHeaders,
                                body = storedRaw.body
                            )
                            if (batch.isNotEmpty()) {
                                indexPagesParsed++
                                replayedCandidates += batch.size
                                indexCaptures += batch
                            }
                        }
                        indexOutcomes[source] =
                            "STORED_RAW_REPLAYED:" + ageValidCaptures.size +
                                "_captures/" + replayedCandidates + "_candidates" +
                                if (invalidAgeCaptureCount > 0) {
                                    ";INVALID_AGE:" + invalidAgeCaptureCount
                                } else ""
                        throttleCaptures.maxByOrNull { it.retrievedAt }?.let { latestThrottle ->
                            sourceIndexPollingGate.markSourceThrottled(
                                source,
                                latestThrottle.retrievedAt.toEpochMilli()
                            )
                        }
                        continue
                    }
                    val latestThrottle = throttleCaptures.maxByOrNull { it.retrievedAt }
                    if (latestThrottle != null) {
                        indexOutcomes[source] = "STORED_RAW_ACCESS_THROTTLE_PAGE"
                        val retryNotBefore = latestThrottle.retrievedAt
                            .plusMillis(INITIAL_BOOTSTRAP_BASE_COOLDOWN_MS)
                        if (clock.instant().isBefore(retryNotBefore)) {
                            sourceIndexPollingGate.markSourceThrottled(
                                source,
                                latestThrottle.retrievedAt.toEpochMilli()
                            )
                            continue
                        }
                    }
                }
                if (sourceIndexPollingGate.isSourceCoolingDown(source, clock.millis())) {
                    indexOutcomes[source] = "SOURCE_THROTTLE_COOLDOWN_ACTIVE"
                    continue
                }

                // If the completion marker survived but the raw body did not,
                // invalidate only that source/product checkpoint and reacquire
                // after the persistent cooldown. Never infer data from Canonical.
                if (sourceIndexPollingGate.isInitialBootstrapCaptured(product.productId, source)) {
                    sourceIndexPollingGate.resetInitialBootstrapCaptured(product.productId, source)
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
                        onDataChanged()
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
                        onDataChanged()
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
        } else {
            return UpdateAllGamesSessionOutcome(
                disposition = UpdateAllGamesDisposition.ALREADY_CURRENT,
                plan = initialPlan,
                summaryMessage = "CHƯA ĐẾN NGÀY/GIỜ CÔNG BỐ KẾT QUẢ; không gọi website."
            )
        }

        // VietVuDanh is fetched as one read-only NDJSON file. Its Lotto 5/35
        // rows have no session field, so they are bound only when an exact
        // product + natural Draw ID + date + result match supplies DAY_13/NIGHT_21.
        if (isInitialBootstrap || (dailyTarget != null && indexPagesRequested > 0)) {
            val source = PrimarySource.VIETVUDANH_GITHUB
            val url = VietVuDanhJsonlParser.urlFor(product.productId)
            indexPagesRequested++
            // Phase one already captured this source for all products. Replay
            // the persisted NDJSON bytes here; never issue a second request in
            // the verification phase when a RAW capture is available.
            val storedVietVuDanh = rawCaptureRunner.readDiscoveryCaptures(product.productId)
                .filter { it.source == source }
                .maxByOrNull { it.retrievedAt }
            val vietVuResponse = if (storedVietVuDanh != null) {
                PrimarySourceHttpResult.Success(
                    PrimarySourceHttpResponse(
                        requestedUrl = storedVietVuDanh.requestedUrl,
                        finalUrl = storedVietVuDanh.finalUrl,
                        statusCode = storedVietVuDanh.httpStatus,
                        contentType = storedVietVuDanh.contentType,
                        body = storedVietVuDanh.body,
                        responseHeaders = storedVietVuDanh.responseHeaders
                    )
                )
            } else {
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
            }
            when (val response = vietVuResponse) {
                is PrimarySourceHttpResult.Success -> {
                    if (HttpAgeHeaderValidator.inspect(response.response.responseHeaders) is HttpAgeHeaderStatus.Invalid) {
                        indexOutcomes[source] = "VIETVUDANH_INVALID_AGE_METADATA"
                    } else {
                        val parseResult = runCatching {
                            vietVuDanhRecordsReader(product.productId, response.response.body)
                        }
                        if (parseResult.isFailure) {
                            val error = requireNotNull(parseResult.exceptionOrNull())
                            // Do not overwrite the parse failure with a synthetic
                            // PARSED:0 status. Preserve the actual provider contract
                            // violation for per-source diagnostics and retry policy.
                            indexOutcomes[source] =
                                "VIETVUDANH_JSONL_INVALID: ${error.message ?: error.javaClass.simpleName}"
                        } else {
                            val parsedRows = parseResult.getOrThrow()
                            val matched = parsedRows.mapNotNull { row ->
                                val matches = indexCaptures.filter { candidate ->
                                    val identity = candidate.observation.identity
                                    identity.productId == row.productId &&
                                        identity.officialDrawCode == DrawIdSequenceAuditor.canonicalDrawId(row.drawId) &&
                                        identity.drawAt.atZone(LOTOSITime.zoneId).toLocalDate() == row.drawDate &&
                                        canonicalResult(candidate.payload) == row.normalizedResult
                                }.distinctBy { it.observation.identity.canonicalized() }
                                matches.singleOrNull()?.let { matchedIdentity ->
                                    VietVuDanhJsonlParser.toCapture(
                                        record = row,
                                        identity = matchedIdentity.observation.identity,
                                        retrievedAt = clock.instant()
                                    )
                                }
                            }
                            indexCaptures += matched
                            indexPagesParsed += if (matched.isNotEmpty()) 1 else 0
                            if (isInitialBootstrap) {
                                sourceIndexPollingGate.markInitialBootstrapCaptured(product.productId, source)
                            }
                            indexOutcomes[source] =
                                "VIETVUDANH_JSONL_PARSED:${parsedRows.size}:BOUND:${matched.size}"
                        }
                    }
                }
                PrimarySourceHttpResult.NotPublished ->
                    indexOutcomes[source] = "VIETVUDANH_DATASET_NOT_PUBLISHED"
                is PrimarySourceHttpResult.Unavailable -> {
                    markSourceCooldownForHttpRefusal(source, response.reason)
                    indexOutcomes[source] = "VIETVUDANH_UNAVAILABLE: ${response.reason}"
                }
                is PrimarySourceHttpResult.Invalid ->
                    indexOutcomes[source] = "VIETVUDANH_INVALID: ${response.reason}"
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
        // store BEFORE the 2-of-4 result and metadata admission gates. This keeps source-proven but unverified draws
        // available for later corroboration without allowing them into Canonical History.
        val rawEvidenceRecordsAppended = persistSourceEvidence(indexCaptures)
        if (rawEvidenceRecordsAppended > 0) onDataChanged()

        // Draw ID is the official product-scoped mã kỳ. Result votes are
        // grouped by this code alone. Date/session are a separate metadata quorum.
        val candidateIndexCaptures: List<PrimarySourceCapture> = indexCaptures
            .filter { it.observation.source in PrimarySource.ACTIVE_PRIMARY_SOURCES }
            .mapNotNull { capture: PrimarySourceCapture ->
                val canonicalCode = DrawIdSequenceAuditor.parseDrawIdInput(
                    capture.observation.identity.drawId
                ) ?: return@mapNotNull null
                // Normalize only the parsed identity used for matching/quorum.
                // The original HTTP body and SHA-256 evidence remain unchanged.
                capture.copy(
                    observation = capture.observation.copy(
                        identity = capture.observation.identity.copy(drawId = canonicalCode)
                    )
                )
            }
        val identitiesByNumericDrawId: Map<BigInteger, List<PrimarySourceCapture>> =
            candidateIndexCaptures.groupBy {
                BigInteger(it.observation.identity.drawId)
            }

        val eligibleCapturesByNumericDrawId =
            linkedMapOf<BigInteger, List<PrimarySourceCapture>>()
        val resolvedIdentityByNumericDrawId =
            linkedMapOf<BigInteger, com.lotosi.app.domain.DrawIdentity>()

        for ((numericId, idCaptures) in identitiesByNumericDrawId) {
            // Each provider may cast one result vote for a natural mã kỳ.
            // Multiple captures are acceptable only if their result payload agrees.
            val sourceVotes = mutableListOf<OfficialDrawSourceVote>()
            for ((source, providerCaptures) in idCaptures.groupBy { it.observation.source }) {
                val resultKeys = providerCaptures
                    .map { it.observation.normalizedResult }
                    .distinct()
                if (resultKeys.size != 1) continue

                val metadataKeys: List<OfficialDrawMetadataKey> =
                    if (product.productId == "LOTTO_5_35" &&
                        source == PrimarySource.VIETVUDANH_GITHUB
                    ) {
                        // The JSONL source does not publish DAY_13/NIGHT_21.
                        emptyList()
                    } else {
                        providerCaptures.map { capture ->
                            OfficialDrawMetadataKey(
                                drawDate = capture.observation.identity.drawAt
                                    .atZone(LOTOSITime.zoneId).toLocalDate(),
                                drawSlot = capture.observation.identity.drawSlot
                            )
                        }.distinct()
                    }

                sourceVotes += OfficialDrawSourceVote(
                    source = source,
                    normalizedResult = resultKeys.single(),
                    metadataKey = metadataKeys.singleOrNull(),
                    canInheritResolvedMetadata =
                        product.productId == "LOTTO_5_35" &&
                            source == PrimarySource.VIETVUDANH_GITHUB &&
                            metadataKeys.isEmpty(),
                    captures = providerCaptures
                )
            }

            // A single source may seed a candidate official mã kỳ. It is
            // retained in RAW and then used for exact-ID lookups against missing
            // providers. Canonical admission still requires the 2-of-4 result
            // quorum in ManualRefresh; no one-source candidate becomes verified.
            val metadataRanking: Map<OfficialDrawMetadataKey, List<OfficialDrawSourceVote>> =
                sourceVotes
                    .filter { it.metadataKey != null }
                    .groupBy { requireNotNull(it.metadataKey) }
            val rankedMetadata = metadataRanking.entries
                .sortedByDescending { it.value.map(OfficialDrawSourceVote::source).distinct().size }
            val winningMetadata = rankedMetadata.firstOrNull()
            val metadataCandidateIsUnique = winningMetadata != null &&
                rankedMetadata.count {
                    it.value.map(OfficialDrawSourceVote::source).distinct().size ==
                        winningMetadata.value.map(OfficialDrawSourceVote::source).distinct().size
                } == 1
            if (!metadataCandidateIsUnique) continue

            val selectedMetadataKey = winningMetadata!!.key
            val firstMetadataCapture = winningMetadata.value.first().captures.first()
            val canonicalDrawId = DrawIdSequenceAuditor.canonicalDrawId(
                firstMetadataCapture.observation.identity.drawId
            ) ?: continue
            val resolvedIdentity = firstMetadataCapture.observation.identity.copy(
                drawId = canonicalDrawId
            )

            // Keep sources whose date/session metadata agrees with the
            // leading metadata candidate, plus VietVuDanh Lotto where session is
            // absent by source design. A provider with conflicting metadata is
            // not silently rewritten into the winning session. These are only
            // candidate captures; ManualRefresh still enforces the 2-of-4 result
            // quorum before creating a Canonical TRUE row.
            val canonicalSourceVotes: List<OfficialDrawSourceVote> = sourceVotes.filter { vote ->
                vote.metadataKey == selectedMetadataKey || vote.canInheritResolvedMetadata
            }
            val canonicalCaptures: List<PrimarySourceCapture> =
                canonicalSourceVotes
                    .flatMap { vote: OfficialDrawSourceVote -> vote.captures }
                    .map { capture: PrimarySourceCapture ->
                        capture.copy(
                            observation = capture.observation.copy(identity = resolvedIdentity)
                        )
                    }
            eligibleCapturesByNumericDrawId[numericId] = canonicalCaptures
            resolvedIdentityByNumericDrawId[numericId] = resolvedIdentity
        }
        val ambiguousNumericDrawIds = identitiesByNumericDrawId.keys - resolvedIdentityByNumericDrawId.keys
        // All observed official mã kỳ remain in the RAW sequence, including IDs
        // whose result/date metadata is unresolved. Only resolved identities may
        // proceed to Canonical admission.
        val ambiguousDrawIdLabels = identitiesByNumericDrawId
            .filterKeys { it in ambiguousNumericDrawIds }
            .keys
            .sorted()
            .mapNotNull { DrawIdSequenceAuditor.displayDrawId(it.toString()) }
        val selectedNumericDrawIdsLatestFirst = identitiesByNumericDrawId.keys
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
                errorMessage = "Không nguồn nào cung cấp được mã kỳ chính thức hợp lệ.",
                backfillCounts = UpdateAllGamesCounts(failed = 1),
                summaryMessage = "BỂ DỮ LIỆU DỪNG: không có mã kỳ chính thức hợp lệ. " +
                    indexOutcomes.entries.joinToString { "${it.key.name}=${it.value}" } +
                    "; mã kỳ chờ xác minh kết quả/ngày/phiên: " + ambiguousDrawIdLabels.joinToString(",").ifBlank { "none" }
            )
        }

        val rawDrawIdsAscending = selectedNumericDrawIdsLatestFirst
            .sorted()
            .mapNotNull { DrawIdSequenceAuditor.canonicalDrawId(it.toString()) }
        val rawSequenceAudit = DrawIdSequenceAuditor.audit(product.productId, rawDrawIdsAscending)
        val rawReservoirComplete = selectedNumericDrawIdsLatestFirst.size ==
            RawWebsiteCaptureInventoryPolicy.MAXIMUM_RAW_DRAW_COUNT && rawSequenceAudit.isContiguous

        val identities = selectedNumericDrawIdsLatestFirst.mapNotNull { numericDrawId ->
            resolvedIdentityByNumericDrawId[numericDrawId]
        }.distinct()
        // SyncDatePlanner consumes the observed official mã kỳ sequence, not
        // only identities whose date/slot metadata already reached quorum.
        val drawIdsLatestFirst = selectedNumericDrawIdsLatestFirst.mapNotNull {
            DrawIdSequenceAuditor.canonicalDrawId(it.toString())
        }
        val capturesByIdentity = identities.associateWith { identity ->
            eligibleCapturesByNumericDrawId[identity.drawId.toBigInteger()]
                .orEmpty()
                .filter { it.observation.identity.identifiesSameScheduledDraw(identity) }
                .groupBy { it.observation.source }
                .mapNotNull { (source, sourceCaptures) ->
                    // Exact duplicate captures from one consistent provider are
                    // one vote. Conflicting records were excluded before quorum.
                    sourceCaptures.firstOrNull()?.let { source to it }
                }
                .toMap()
                .toMutableMap()
        }

        // Exact dated-result responses are immutable RAW too. Replay them before
        // consulting the one-shot lookup gate; otherwise a prior persisted fetch
        // would be suppressed on the next run but its evidence would be invisible.
        val persistedExactByIdentity = rawCaptureRunner.readDatedResultCaptures(product.productId)
            .filter { capture ->
                capture.source in PrimarySource.ACTIVE_PRIMARY_SOURCES &&
                    capture.identity != null &&
                    capture.identity.productId == product.productId
            }
            .groupBy { requireNotNull(it.identity).canonicalized() }
        identities.forEach identityLoop@ { identity ->
            val destination = capturesByIdentity[identity] ?: return@identityLoop
            val storedExact = persistedExactByIdentity[identity.canonicalized()].orEmpty()
            storedExact.forEach captureLoop@ { stored ->
                val source = stored.source ?: return@captureLoop
                if (source !in PrimarySource.ACTIVE_PRIMARY_SOURCES || source in destination) return@captureLoop
                if (HttpAgeHeaderValidator.inspect(stored.responseHeaders) is HttpAgeHeaderStatus.Invalid) {
                    return@captureLoop
                }
                val parsed = parser.parseDiscovery(
                    source = source,
                    query = PrimarySourceDiscoveryQuery(
                        productId = product.productId,
                        localDate = identity.drawAt.atZone(LOTOSITime.zoneId).toLocalDate(),
                        drawSlot = identity.drawSlot,
                        targetDrawId = identity.drawId
                    ),
                    sourceUrl = stored.finalUrl,
                    rawEvidence = stored.body,
                    retrievedAt = stored.retrievedAt,
                    requestedUrl = stored.requestedUrl,
                    httpStatusCode = stored.httpStatus,
                    responseHeaders = stored.responseHeaders
                )
                if (parsed is SourceFetchResult.Found &&
                    parsed.capture.observation.identity.identifiesSameScheduledDraw(identity)
                ) {
                    destination[source] = parsed.capture
                }
            }
        }

        var aggregate = UpdateAllGamesCounts()
        var lastReport: ManualRefreshReport? = null
        var latestVerifiedDrawId: String? = null
        val metadataQuorumPendingDrawIds = mutableListOf<String>()
        identities.forEachIndexed { index, identity ->
            // Incremental mode: a Canonical TRUE row with two independently
            // persisted, matching immutable source records is complete. Do not
            // re-fetch its dated provider pages on every daily run.
            val existingCanonical = records.firstOrNull {
                it.identity.identifiesSameScheduledDraw(identity) && it.verificationStatus == VerificationStatus.TRUE.name
            }
            if (existingCanonical != null) {
                val existingNormalized = canonicalResult(existingCanonical.payload)
                val storedObservations = evidenceStore.findRecords { observation ->
                    observation.identity.identifiesSameScheduledDraw(identity) &&
                        observation.normalizedResult == existingNormalized &&
                        observation.source in PrimarySource.ACTIVE_PRIMARY_SOURCES
                }.map { it.observation }
                if (VerifiedCanonicalEvidenceSkipPolicy.canSkip(
                        identity = identity,
                        canonicalStatus = existingCanonical.verificationStatus,
                        canonicalNormalizedResult = existingNormalized,
                        storedObservations = storedObservations
                    ) && independentObservationMetadataQuorum(storedObservations)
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
                if (verification.status == VerificationStatus.TRUE &&
                    hasIndependentDrawMetadataQuorum(captures.values)
                ) break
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
                        onDataChanged()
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
                                if (parsed.capture.observation.identity.identifiesSameScheduledDraw(identity) &&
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

            if (!hasIndependentDrawMetadataQuorum(captures.values)) {
                metadataQuorumPendingDrawIds +=
                    DrawIdSequenceAuditor.displayDrawId(identity.drawId) ?: identity.drawId
                aggregate = aggregate.include(UpdateAllGamesDisposition.PENDING)
                yield()
                return@forEachIndexed
            }

            val canonicalPayloadAgrees = existingCanonical != null &&
                verification.status == VerificationStatus.TRUE &&
                captures.values.filter { it.observation.source in verification.agreeingSources }
                    .all { it.observation.normalizedResult == canonicalResult(existingCanonical.payload) }

            if (canonicalPayloadAgrees) {
                // Existing Canonical rows stay immutable. Add a new evidence version
                // only when this source + exact identity + raw SHA-256 + normalized
                // payload has not already been persisted. Repeated polling of the
                // same provider response must not create duplicate metadata records.
                val appendedEvidence = persistSourceEvidence(captures.values) > 0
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
            (isInitialBootstrap && !rawReservoirComplete) ||
                aggregate.pending > 0 || !finalPlan.windowComplete -> UpdateAllGamesDisposition.PENDING
            aggregate.saved > 0 -> UpdateAllGamesDisposition.SAVED
            aggregate.alreadyCurrent > 0 -> UpdateAllGamesDisposition.ALREADY_CURRENT
            aggregate.noData > 0 -> UpdateAllGamesDisposition.NO_DATA
            else -> UpdateAllGamesDisposition.PENDING
        }
        val detail = buildString {
            append(if (isInitialBootstrap) "KHỞI TẠO BỂ RAW 200 KỲ: " else "CẬP NHẬT THEO NGÀY: ")
            if (isInitialBootstrap) {
                append("RAW RESERVOIR: " + rawDrawIdsAscending.size + "/200 mã kỳ liên tiếp; ")
                append(if (rawReservoirComplete) "COMPLETE; " else "PARTIAL; ")
            } else {
                append("RAW DAILY INTAKE: " + drawIdsLatestFirst.size + " mã kỳ trong lượt này; ")
            }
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
            append("mã kỳ mơ hồ bị loại=" + ambiguousDrawIdLabels.joinToString(",").ifBlank { "none" } + ". ")
            if (metadataQuorumPendingDrawIds.isNotEmpty()) {
                append("metadata quorum chưa đạt tại " + metadataQuorumPendingDrawIds.distinct().joinToString(",") + ". ")
            }
            append("Lưu mới " + aggregate.saved + ", đã có " + aggregate.alreadyCurrent + ", chờ " + aggregate.pending + ", ")
            append("mâu thuẫn ${aggregate.conflicts}, lỗi ${aggregate.failed}. ")
            append("Cửa sổ Canonical: ${finalPlan.verifiedWindowDrawCount}/161; " +
                "thiếu tổng cộng " + finalPlan.missingDrawIdCount + " mã kỳ, " +
                "đã có định danh backfill " + remaining + ". ")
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

    private fun hasIndependentDrawMetadataQuorum(
        captures: Collection<PrimarySourceCapture>
    ): Boolean = independentDrawMetadataQuorum(captures)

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

    /**
     * Idempotently persists parsed provider observations as immutable evidence.
     * This helper deliberately does not perform verification or Canonical writes.
     * Call-site phase ownership is enforced by the coordinator orchestration.
     */
    private fun persistSourceEvidence(captures: Iterable<PrimarySourceCapture>): Int {
        var appended = 0
        captures.forEach { capture ->
            val alreadyStored = evidenceStore.findRecords { observation ->
                observation.source == capture.observation.source &&
                    observation.identity.identifiesSameScheduledDraw(capture.observation.identity) &&
                    observation.sha256.equals(capture.observation.sha256, ignoreCase = true) &&
                    observation.normalizedResult == capture.observation.normalizedResult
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
                appended++
            }
        }
        return appended
    }


    private suspend fun fetchSource(
        source: PrimarySource,
        productId: String,
        url: String,
        role: RawWebsiteCaptureRole,
        identity: com.lotosi.app.domain.DrawIdentity?
    ): PrimarySourceHttpResult {
        return when (val raw = rawCaptureRunner.fetch(url, source, productId, role, identity)) {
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
                observation.identity.identifiesSameScheduledDraw(capture.observation.identity) &&
                observation.sha256.equals(capture.observation.sha256, ignoreCase = true) &&
                observation.normalizedResult == capture.observation.normalizedResult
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

    private fun canonicalResult(payload: LotteryResultPayload): String = when (payload) {
        is LotteryResultPayload.NumberDraw -> payload.mainNumbers.joinToString(",") +
            (payload.specialNumber?.let { "|S:$it" } ?: "")
        is LotteryResultPayload.ThreeDigitDraw -> payload.prizeGroups.toSortedMap()
            .entries.joinToString("|") { it.key + ":" + it.value.joinToString(",") }
    }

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
 * Compatibility adapters for existing callers. All admission paths delegate
 * to the single product-scoped policy in the domain layer.
 */
internal fun independentObservationMetadataQuorum(
    observations: Collection<SourceObservation>
): Boolean = hasIndependentDrawMetadataQuorum(observations)

internal fun independentDrawMetadataQuorum(
    captures: Collection<PrimarySourceCapture>
): Boolean = hasIndependentDrawMetadataQuorum(captures.map { it.observation })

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

