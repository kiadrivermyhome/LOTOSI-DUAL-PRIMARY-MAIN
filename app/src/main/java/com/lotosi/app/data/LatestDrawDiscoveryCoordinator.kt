package com.lotosi.app.data

import kotlinx.coroutines.CancellationException
import com.lotosi.app.domain.DiscoverLatestDrawUseCase
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LatestDrawDiscoveryReport
import com.lotosi.app.domain.LatestDrawDiscoveryStatus
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.LOTOSITime
import com.lotosi.app.domain.DrawIdSequenceAuditor
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

data class LatestDrawDiscoveryRun(
    val query: LatestDrawDiscoveryQuery,
    val status: LatestDrawDiscoveryStatus,
    val inspectedDate: LocalDate?,
    val report: LatestDrawDiscoveryReport?,
    val sourceOutcomes: Map<PrimarySource, String>,
    val reason: String,
    /** Raw captures are passed into admission so discovery is not downloaded twice. */
    val captures: List<PrimarySourceCapture> = emptyList(),
    /** Union of natural IDs visible on the queried product index pages. */
    val observedDrawIds: List<String> = emptyList()
) {
    /** A candidate can be refreshed only after the configured 2-of-4 quorum on the newest observed draw. */
    val refreshCandidate: DrawIdentity?
        get() = if (status == LatestDrawDiscoveryStatus.QUORUM_TRUE) {
            report?.candidateIdentities?.singleOrNull()
        } else {
            null
        }
}

/**
 * Latest discovery reads one product history/index page per active provider.
 * The provider-issued natural draw ID selects the frontier. Timestamps and
 * weekdays never determine which observation is newest.
 *
 * Exact-date lookup remains a separate compatibility path for retrieving a
 * known historical record, but it is not used to discover the latest draw.
 * Any invalid response or transport failure fails closed. This coordinator
 * only discovers; it never writes history or starts training.
 */
class LatestDrawDiscoveryCoordinator(
    private val adapters: List<PrimarySourceDiscoveryAdapter>,
    private val discovery: DiscoverLatestDrawUseCase = DiscoverLatestDrawUseCase(),
    private val zoneId: ZoneId = LOTOSITime.zoneId,
    private val maxLookbackDays: Int = 31,
    private val clock: Clock = Clock.system(zoneId)
) : LatestDrawDiscoveryRunner {
    init {
        require(maxLookbackDays in 1..31)
    }

    suspend fun discover(query: LatestDrawDiscoveryQuery): LatestDrawDiscoveryRun =
        discover(query, LocalDate.now(clock.withZone(zoneId)), clock.instant())

    suspend fun discover(
        query: LatestDrawDiscoveryQuery,
        fromDate: LocalDate
    ): LatestDrawDiscoveryRun = discover(query, fromDate, clock.instant())

    override suspend fun discover(
        query: LatestDrawDiscoveryQuery,
        fromDate: LocalDate,
        now: Instant
    ): LatestDrawDiscoveryRun = discoverInternal(
        query, fromDate, now, exactDateOnly = false, targetDrawId = null
    )

    override suspend fun discoverExact(
        query: LatestDrawDiscoveryQuery,
        drawDate: LocalDate,
        now: Instant
    ): LatestDrawDiscoveryRun = discoverInternal(
        query, drawDate, now, exactDateOnly = true, targetDrawId = null
    )

    override suspend fun discoverByDrawId(
        query: LatestDrawDiscoveryQuery,
        targetDrawId: String,
        now: Instant
    ): LatestDrawDiscoveryRun {
        val canonicalTargetDrawId = DrawIdSequenceAuditor.parseDrawIdInput(targetDrawId)
            ?: return noData(
                query, null,
                "Target must be a positive official mã kỳ (display form #xxxxx is accepted).",
                LatestDrawDiscoveryStatus.INVALID_QUERY
            )

        // First use the existing product-index routes. A provider page may
        // contain the target ID even when the other providers' current indexes
        // have rolled past it. Its own published date/slot is the only allowed
        // locator for the follow-up exact-date lookups.
        val indexed = discoverInternal(
            query,
            LocalDate.now(clock.withZone(zoneId)),
            now,
            exactDateOnly = false,
            targetDrawId = canonicalTargetDrawId
        )
        if (indexed.status == LatestDrawDiscoveryStatus.QUORUM_TRUE) return indexed

        val seedCaptures = indexed.captures.mapNotNull { capture ->
            val canonicalCode = DrawIdSequenceAuditor.parseDrawIdInput(capture.observation.identity.drawId)
                ?: return@mapNotNull null
            capture.copy(
                observation = capture.observation.copy(
                    identity = capture.observation.identity.copy(drawId = canonicalCode)
                )
            )
        }.distinctBy { it.observation.source }
        if (seedCaptures.isEmpty()) return indexed

        // Multiple index captures may disagree on payload while agreeing on
        // the exact draw identity. In that case the one remaining provider can
        // still establish or reject a 2-of-4 quorum on the source-proven date.
        // Different dates/slots for the same natural ID remain fail-closed.
        val seedIdentity = seedCaptures.first().observation.identity
        if (seedCaptures.any { it.observation.identity != seedIdentity }) return indexed
        val product = LotteryProduct.entries.singleOrNull { it.productId == query.productId }
            ?: return indexed
        val lottoAllSessions = product.productId == LotteryProduct.LOTTO_5_35.productId &&
            query.drawSlot == com.lotosi.app.domain.DatasetSnapshotScope.ALL_SESSIONS
        val validSeedSlot = product.drawSlots.any { it.slotId == seedIdentity.drawSlot }
        if (seedIdentity.productId != query.productId ||
            DrawIdSequenceAuditor.parseDrawIdInput(seedIdentity.drawId) == null ||
            DrawIdSequenceAuditor.compareNaturalDrawIds(seedIdentity.drawId, canonicalTargetDrawId) != 0 ||
            !validSeedSlot ||
            (!lottoAllSessions && seedIdentity.drawSlot != query.drawSlot)
        ) return indexed

        val sourceDate = seedIdentity.drawAt.atZone(zoneId).toLocalDate()
        val alreadyCaptured = seedCaptures.mapTo(mutableSetOf()) { it.observation.source }
        val captures = seedCaptures.toMutableList()
        val outcomes = linkedMapOf<PrimarySource, String>().apply {
            putAll(indexed.sourceOutcomes)
        }

        // Retry only providers that did not yield a valid capture on the index
        // pass. The exact route is formed by the unchanged resolver from the
        // source-proven date and concrete slot; Lotto ALL_SESSIONS is narrowed
        // to the seed's actual DAY_13 or NIGHT_21 slot for this request.
        for (adapter in adapters.filter { it.source !in alreadyCaptured }) {
            val exactQuery = PrimarySourceDiscoveryQuery(
                productId = query.productId,
                localDate = sourceDate,
                drawSlot = if (lottoAllSessions) seedIdentity.drawSlot else query.drawSlot,
                targetDrawId = canonicalTargetDrawId
            )
            val fetch = try {
                adapter.discover(exactQuery)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                outcomes[adapter.source] =
                    "UNAVAILABLE: " + (error.message ?: error.javaClass.simpleName)
                continue
            }

            when (fetch) {
                is SourceFetchResult.Found -> {
                    val sourceCapture = fetch.capture
                    val sourceIdentity = sourceCapture.observation.identity
                    val sourceDrawCode = DrawIdSequenceAuditor.parseDrawIdInput(sourceIdentity.drawId)
                    val normalizedCapture = sourceDrawCode?.let { canonicalCode ->
                        sourceCapture.copy(
                            observation = sourceCapture.observation.copy(
                                identity = sourceIdentity.copy(drawId = canonicalCode)
                            )
                        )
                    }
                    val identity = normalizedCapture?.observation?.identity
                    val exactIdentity = identity != null &&
                        sourceCapture.observation.source == adapter.source &&
                        identity.productId == seedIdentity.productId &&
                        identity.drawId == canonicalTargetDrawId &&
                        identity.drawSlot == seedIdentity.drawSlot &&
                        identity.drawAt.atZone(zoneId).toLocalDate() == sourceDate &&
                        sourceCapture.httpStatusCode == 200 &&
                        sourceCapture.requestedUrl.isNotBlank() &&
                        sourceCapture.sourceUrl.isNotBlank() &&
                        sourceCapture.rawEvidence.isNotEmpty() &&
                        sourceCapture.observation.sha256.isNotBlank()
                    if (!exactIdentity) {
                        outcomes[adapter.source] =
                            "INVALID: exact-date response did not match the source-proven draw identity or raw evidence"
                    } else if (HttpAgeHeaderValidator.inspect(sourceCapture.responseHeaders) is HttpAgeHeaderStatus.Invalid) {
                        outcomes[adapter.source] =
                            "INVALID: malformed Age response metadata; cache freshness is uncertain"
                    } else {
                        captures += requireNotNull(normalizedCapture)
                        outcomes[adapter.source] = "CAPTURED"
                    }
                }
                SourceFetchResult.NotPublished -> outcomes[adapter.source] = "NOT_PUBLISHED"
                is SourceFetchResult.Unavailable ->
                    outcomes[adapter.source] = "UNAVAILABLE: " + fetch.reason
                is SourceFetchResult.Invalid ->
                    outcomes[adapter.source] = "INVALID: " + fetch.reason
            }
        }

        val report = if (captures.isEmpty()) null else {
            discovery.execute(query, captures.map { it.observation })
        }
        val status = report?.status ?: LatestDrawDiscoveryStatus.PENDING
        val visibleIds = (indexed.observedDrawIds + captures.flatMap { it.visibleDrawIds })
            .mapNotNull(DrawIdSequenceAuditor::parseDrawIdInput)
            .distinct()
            .sortedWith(DrawIdSequenceAuditor::compareNaturalDrawIds)
        return LatestDrawDiscoveryRun(
            query = query,
            status = status,
            inspectedDate = sourceDate,
            report = report,
            sourceOutcomes = outcomes,
            reason = report?.reason
                ?: "No source returned a valid raw capture for the source-proven exact draw date.",
            captures = captures.distinctBy { it.observation.source },
            observedDrawIds = visibleIds
        )
    }

    private suspend fun discoverInternal(
        query: LatestDrawDiscoveryQuery,
        fromDate: LocalDate,
        now: Instant,
        exactDateOnly: Boolean,
        targetDrawId: String?
    ): LatestDrawDiscoveryRun {
        val product = LotteryProduct.entries.singleOrNull { it.productId == query.productId }
            ?: return noData(query, null, "Unknown LOTOSI product.", LatestDrawDiscoveryStatus.INVALID_QUERY)
        val lottoAllSessions = product.productId == LotteryProduct.LOTTO_5_35.productId &&
            query.drawSlot == com.lotosi.app.domain.DatasetSnapshotScope.ALL_SESSIONS
        val slot = if (lottoAllSessions) null else product.drawSlots.singleOrNull {
            it.slotId == query.drawSlot
        } ?: return noData(query, null, "Draw slot is not configured for this product.", LatestDrawDiscoveryStatus.INVALID_QUERY)

        // The caller may pass the exact instant already used for planning/checkpointing.
        // Do not re-read wall time between selecting and discovering the same draw.
        val localNow = LocalDateTime.ofInstant(now, zoneId)
        val today = localNow.toLocalDate()
        if (exactDateOnly && fromDate.isBefore(product.firstDrawDate)) {
            return noData(query, fromDate, "Requested date precedes the product's first draw.", LatestDrawDiscoveryStatus.INVALID_QUERY)
        }
        if (fromDate.isAfter(today)) {
            return noData(
                query, fromDate,
                "Future calendar dates cannot be queried.",
                LatestDrawDiscoveryStatus.INVALID_QUERY
            )
        }
        // Query the requested calendar date even when it is not a draw date.
        // The provider result decides NOT_PUBLISHED versus a published draw ID.
        val scanFromDate = fromDate

        val configuredSources = adapters.map { it.source }
        if (configuredSources.size < PrimarySource.MINIMUM_PRIMARY_QUORUM ||
            configuredSources.toSet().size != configuredSources.size ||
            configuredSources.any { it !in PrimarySource.ACTIVE_PRIMARY_SOURCES }
        ) {
            return noData(
                query, null,
                "Discovery requires at least two unique adapters from the four active primary sources.",
                LatestDrawDiscoveryStatus.PENDING
            )
        }
        // A missing adapter is unavailable evidence, never proof that a draw was not published.
        val missingSources = PrimarySource.ACTIVE_PRIMARY_SOURCES - configuredSources.toSet()

        var lastOutcomes: Map<PrimarySource, String> = emptyMap()
        val scanLimit = 1
        for (offset in 0 until scanLimit) {
            val date = scanFromDate.minusDays(offset.toLong())

            val results = coroutineScope {
                adapters.map { adapter ->
                    async {
                        val result: Result<SourceFetchResult> = try {
                            Result.success(
                                adapter.discover(
                                    PrimarySourceDiscoveryQuery(
                                        productId = product.productId,
                                        localDate = if (exactDateOnly) date else null,
                                        drawSlot = query.drawSlot,
                                        targetDrawId = targetDrawId
                                    )
                                )
                            )
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            Result.failure(error)
                        }
                        adapter.source to result
                    }
                }.awaitAll()
            }

            val outcomes = linkedMapOf<PrimarySource, String>()
            missingSources.forEach { source ->
                outcomes[source] = "UNAVAILABLE: adapter not configured"
            }
            val captures = mutableListOf<PrimarySourceCapture>()
            var hasUncertainResponse = missingSources.isNotEmpty()
            var everySourceNotPublished = missingSources.isEmpty()

            results.forEach { (source, result) ->
                val fetch = result.getOrElse { error ->
                    everySourceNotPublished = false
                    hasUncertainResponse = true
                    outcomes[source] = "UNAVAILABLE: " + (error.message ?: error.javaClass.simpleName)
                    return@forEach
                }
                when (fetch) {
                    is SourceFetchResult.Found -> {
                        everySourceNotPublished = false
                        val sourceCapture = fetch.capture
                        val sourceIdentity = sourceCapture.observation.identity
                        val drawCode = DrawIdSequenceAuditor.parseDrawIdInput(sourceIdentity.drawId)
                        val normalizedCapture = drawCode?.let { canonicalCode ->
                            sourceCapture.copy(
                                observation = sourceCapture.observation.copy(
                                    identity = sourceIdentity.copy(drawId = canonicalCode)
                                )
                            )
                        }
                        val identity = normalizedCapture?.observation?.identity
                        val drawLocal = sourceIdentity.drawAt.atZone(zoneId)
                        val exactRequestedDraw = identity != null &&
                            identity.productId == product.productId &&
                            (if (lottoAllSessions) {
                                product.drawSlots.any { it.slotId == identity.drawSlot }
                            } else {
                                identity.drawSlot == slot?.slotId
                            }) &&
                            (!exactDateOnly || drawLocal.toLocalDate() == date) &&
                            (targetDrawId == null || identity.drawId == targetDrawId)
                        if (!exactRequestedDraw) {
                            hasUncertainResponse = true
                            outcomes[source] =
                                "INVALID: provider returned a different or invalid official mã kỳ, date or slot"
                        } else if (HttpAgeHeaderValidator.inspect(sourceCapture.responseHeaders) is HttpAgeHeaderStatus.Invalid) {
                            hasUncertainResponse = true
                            outcomes[source] = "INVALID: malformed Age response metadata; cache freshness is uncertain"
                        } else {
                            captures += requireNotNull(normalizedCapture)
                            outcomes[source] = "CAPTURED"
                        }
                    }
                    SourceFetchResult.NotPublished -> outcomes[source] = "NOT_PUBLISHED"
                    is SourceFetchResult.Unavailable -> {
                        everySourceNotPublished = false
                        hasUncertainResponse = true
                        outcomes[source] = "UNAVAILABLE: " + fetch.reason
                    }
                    is SourceFetchResult.Invalid -> {
                        everySourceNotPublished = false
                        hasUncertainResponse = true
                        outcomes[source] = "INVALID: " + fetch.reason
                    }
                }
            }
            lastOutcomes = outcomes

            if (captures.isNotEmpty()) {
                val report = discovery.execute(query, captures.map { it.observation })
                return LatestDrawDiscoveryRun(
                    query = query,
                    status = report.status,
                    inspectedDate = if (exactDateOnly) date else
                        report.candidateIdentities.singleOrNull()?.drawAt?.atZone(zoneId)?.toLocalDate(),
                    report = report,
                    sourceOutcomes = outcomes,
                    reason = report.reason,
                    captures = captures.toList(),
                    observedDrawIds = captures.flatMap { capture ->
                        capture.visibleDrawIds.ifEmpty { listOf(capture.observation.identity.drawId) }
                    }.mapNotNull(DrawIdSequenceAuditor::parseDrawIdInput)
                        .distinct()
                        .sortedWith(DrawIdSequenceAuditor::compareNaturalDrawIds)
                )
            }

            if (hasUncertainResponse || !everySourceNotPublished) {
                return LatestDrawDiscoveryRun(
                    query = query,
                    status = LatestDrawDiscoveryStatus.PENDING,
                    inspectedDate = date,
                    report = null,
                    sourceOutcomes = outcomes,
                    reason = if (exactDateOnly) {
                        "The requested historical record has an unavailable or invalid response."
                    } else {
                        "The product index has an unavailable or invalid response. No timestamp-based fallback was attempted."
                    }
                )
            }
            // Only NOT_PUBLISHED responses from all four active sources permit looking back.
            // A same-day negative is not a permanent no-draw decision; the caller
            // keeps it retryable until a later source ID is published.
        }

        return LatestDrawDiscoveryRun(
            query = query,
            status = LatestDrawDiscoveryStatus.NO_DATA,
            inspectedDate = if (exactDateOnly) scanFromDate else null,
            report = null,
            sourceOutcomes = lastOutcomes,
            reason = if (exactDateOnly) {
                "All configured sources report no published result for exact date $scanFromDate."
            } else {
                "No valid published draw ID was found on the provider product index page."
            }
        )
    }

    private fun noData(
        query: LatestDrawDiscoveryQuery,
        date: LocalDate?,
        reason: String,
        status: LatestDrawDiscoveryStatus
    ) = LatestDrawDiscoveryRun(
        query = query,
        status = status,
        inspectedDate = date,
        report = null,
        sourceOutcomes = emptyMap(),
        reason = reason
    )
}
