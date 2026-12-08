package com.lotosi.app.data

import com.lotosi.app.domain.DiscoverLatestDrawUseCase
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LatestDrawDiscoveryReport
import com.lotosi.app.domain.LatestDrawDiscoveryStatus
import com.lotosi.app.domain.LotteryProduct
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
    val captures: List<PrimarySourceCapture> = emptyList()
) {
    /** A candidate can be refreshed only after exact 2-of-3 on the newest observed draw. */
    val refreshCandidate: DrawIdentity?
        get() = if (status == LatestDrawDiscoveryStatus.QUORUM_TRUE) {
            report?.candidateIdentities?.singleOrNull()
        } else {
            null
        }
}

/**
 * Scans scheduled dates newest-first, querying at least two unique configured
 * adapters from the active three-provider set for the same product/date/slot.
 * It moves to an older date only when all three providers are configured and
 * explicitly say that date is not published (HTTP 404/410).
 *
 * Any capture, invalid response or transport failure closes the date frontier:
 * the coordinator never substitutes an older quorum for a newer uncertain draw.
 * This coordinator only discovers; it never writes history or starts training.
 */
class LatestDrawDiscoveryCoordinator(
    private val adapters: List<PrimarySourceDiscoveryAdapter>,
    private val discovery: DiscoverLatestDrawUseCase = DiscoverLatestDrawUseCase(),
    private val zoneId: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh"),
    private val maxLookbackDays: Int = 14,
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
    ): LatestDrawDiscoveryRun = discoverInternal(query, fromDate, now, exactDateOnly = false)

    override suspend fun discoverExact(
        query: LatestDrawDiscoveryQuery,
        drawDate: LocalDate,
        now: Instant
    ): LatestDrawDiscoveryRun = discoverInternal(query, drawDate, now, exactDateOnly = true)

    private suspend fun discoverInternal(
        query: LatestDrawDiscoveryQuery,
        fromDate: LocalDate,
        now: Instant,
        exactDateOnly: Boolean
    ): LatestDrawDiscoveryRun {
        val product = LotteryProduct.entries.singleOrNull { it.productId == query.productId }
            ?: return noData(query, null, "Unknown LOTOSI product.", LatestDrawDiscoveryStatus.INVALID_QUERY)
        val slot = product.drawSlots.singleOrNull { it.slotId == query.drawSlot }
            ?: return noData(query, null, "Draw slot is not configured for this product.", LatestDrawDiscoveryStatus.INVALID_QUERY)

        // The caller may pass the exact instant already used for planning/checkpointing.
        // Do not re-read wall time between selecting and discovering the same draw.
        val localNow = LocalDateTime.ofInstant(now, zoneId)
        val today = localNow.toLocalDate()
        if (exactDateOnly && fromDate.isBefore(product.firstDrawDate)) {
            return noData(query, fromDate, "Requested date precedes the product's first draw.", LatestDrawDiscoveryStatus.INVALID_QUERY)
        }
        if (exactDateOnly && fromDate.dayOfWeek !in product.drawDays) {
            return noData(query, fromDate, "Requested date is not a configured draw date.", LatestDrawDiscoveryStatus.INVALID_QUERY)
        }
        if (fromDate.isAfter(today)) {
            return noData(
                query, fromDate,
                "Future draw dates cannot be queried before their scheduled result cutoff.",
                LatestDrawDiscoveryStatus.INVALID_QUERY
            )
        }
        val currentDateEligible = fromDate == today &&
            !localNow.toLocalTime().isBefore(slot.resultAvailableAt)
        if (exactDateOnly && fromDate == today && !currentDateEligible) {
            return noData(
                query, fromDate,
                "The current draw has not reached its result-availability cutoff.",
                LatestDrawDiscoveryStatus.PENDING
            )
        }
        val scanFromDate = if (!exactDateOnly && fromDate == today && !currentDateEligible) {
            today.minusDays(1)
        } else {
            fromDate
        }

        val configuredSources = adapters.map { it.source }
        if (configuredSources.size < PrimarySource.MINIMUM_PRIMARY_QUORUM ||
            configuredSources.toSet().size != configuredSources.size ||
            configuredSources.any { it !in PrimarySource.ACTIVE_PRIMARY_SOURCES }
        ) {
            return noData(
                query, null,
                "Discovery requires at least two unique adapters from the three active primary sources.",
                LatestDrawDiscoveryStatus.PENDING
            )
        }
        // A missing adapter is unavailable evidence, never proof that a draw was not published.
        val missingSources = PrimarySource.ACTIVE_PRIMARY_SOURCES - configuredSources.toSet()

        var lastOutcomes: Map<PrimarySource, String> = emptyMap()
        val scanLimit = if (exactDateOnly) 1 else maxLookbackDays
        for (offset in 0 until scanLimit) {
            val date = scanFromDate.minusDays(offset.toLong())
            if (date.dayOfWeek !in product.drawDays) continue

            val results = coroutineScope {
                adapters.map { adapter ->
                    async {
                        adapter.source to runCatching {
                            adapter.discover(
                                PrimarySourceDiscoveryQuery(
                                    productId = product.productId,
                                    localDate = date,
                                    drawSlot = slot.slotId
                                )
                            )
                        }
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
                        val identity = fetch.capture.observation.identity
                        val drawLocal = identity.drawAt.atZone(zoneId)
                        val exactRequestedDraw = identity.productId == product.productId &&
                            identity.drawSlot == slot.slotId &&
                            drawLocal.toLocalDate() == date &&
                            !drawLocal.toLocalTime().isBefore(slot.windowStart) &&
                            !drawLocal.toLocalTime().isAfter(slot.windowEnd)
                        if (!exactRequestedDraw) {
                            hasUncertainResponse = true
                            outcomes[source] =
                                "INVALID: provider returned a different product, date, slot or scheduled draw time"
                        } else if (HttpAgeHeaderValidator.inspect(fetch.capture.responseHeaders) is HttpAgeHeaderStatus.Invalid) {
                            hasUncertainResponse = true
                            outcomes[source] = "INVALID: malformed Age response metadata; cache freshness is uncertain"
                        } else {
                            captures += fetch.capture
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
                    inspectedDate = date,
                    report = report,
                    sourceOutcomes = outcomes,
                    reason = report.reason,
                    captures = captures.toList()
                )
            }

            if (hasUncertainResponse || !everySourceNotPublished) {
                return LatestDrawDiscoveryRun(
                    query = query,
                    status = LatestDrawDiscoveryStatus.PENDING,
                    inspectedDate = date,
                    report = null,
                    sourceOutcomes = outcomes,
                    reason = "The newest scheduled date has an unavailable or invalid provider response. Older draws were not substituted."
                )
            }
            if (date == today && currentDateEligible) {
                return LatestDrawDiscoveryRun(
                    query = query,
                    status = LatestDrawDiscoveryStatus.PENDING,
                    inspectedDate = date,
                    report = null,
                    sourceOutcomes = outcomes,
                    reason = "The current draw has passed its result-availability cutoff, but all providers still report NOT_PUBLISHED. Older draws were not substituted."
                )
            }
            // Only three explicit NOT_PUBLISHED responses permit looking back.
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
                "No published draw was found within the configured $maxLookbackDays-day discovery window."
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
