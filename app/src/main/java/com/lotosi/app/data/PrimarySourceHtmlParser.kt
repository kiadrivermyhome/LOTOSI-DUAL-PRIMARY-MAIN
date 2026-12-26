package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.DatasetSnapshotScope
import com.lotosi.app.domain.DrawIdSequenceAuditor
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.LOTOSITime
import com.lotosi.app.domain.LotteryResultPayloadValidator
import com.lotosi.app.domain.PayloadValidation
import com.lotosi.app.domain.SourceObservation
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** Read-only parser: verifies exact draw identity and returns raw source evidence. */
class PrimarySourceHtmlParser : PrimarySourceBatchParser {
    /**
     * Parses a date-scoped provider page before the draw ID is known.
     * Cross-provider identity is Product ID + Draw ID + local date + slot.
     * DrawIdentity.drawAt carries a deterministic slot anchor (configured
     * window start) for compatibility; it is not the provider's actual
     * broadcast timestamp.
     */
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
        if (rawEvidence.isEmpty()) return SourceFetchResult.Invalid("Raw HTML response is empty.")
        if (source !in PrimarySource.ACTIVE_PRIMARY_SOURCES) {
            return SourceFetchResult.Invalid("Historical sources cannot be parsed for active discovery.")
        }
        return try {
            requireAllowedSourceUrl(source, sourceUrl)
            val document = Jsoup.parse(String(rawEvidence, StandardCharsets.UTF_8), sourceUrl)
            val dateScopedResult = if (query.localDate != null) {
                classifyDateScopedNoResult(
                    source, query, requestedUrl, sourceUrl, retrievedAt, document
                )
            } else null
            if (dateScopedResult != null) return dateScopedResult
            val discovered = discoverIdentity(source, query, document)
            when (
                val parsed = parse(
                    source = source,
                    identity = discovered.identity,
                    sourceUrl = sourceUrl,
                    rawEvidence = rawEvidence,
                    retrievedAt = retrievedAt,
                    requestedUrl = requestedUrl,
                    httpStatusCode = httpStatusCode,
                    responseHeaders = responseHeaders
                )
            ) {
                is SourceFetchResult.Found -> SourceFetchResult.Found(
                    parsed.capture.copy(visibleDrawIds = discovered.visibleDrawIds)
                )
                SourceFetchResult.NotPublished -> SourceFetchResult.NotPublished
                is SourceFetchResult.Unavailable -> parsed
                is SourceFetchResult.Invalid -> parsed
            }
        } catch (error: ParseRejected) {
            SourceFetchResult.Invalid(error.message ?: "Provider discovery DOM contract was not satisfied.")
        } catch (error: Exception) {
            SourceFetchResult.Invalid("Provider discovery parse failed: " + (error.message ?: error.javaClass.simpleName))
        }
    }


    /**
     * Classifies only structurally valid, exact-date provider pages with a
     * known no-result contract. Publication time and weekday are not used to
     * infer missing draw IDs. Ambiguous or malformed pages remain unavailable
     * or invalid and cannot authorize fallback.
     */
    private fun classifyDateScopedNoResult(
        source: PrimarySource,
        query: PrimarySourceDiscoveryQuery,
        requestedUrl: String,
        sourceUrl: String,
        retrievedAt: Instant,
        document: Document
    ): SourceFetchResult? {
        val product = LotteryProduct.entries.singleOrNull { it.productId == query.productId } ?: return null
        if (product.drawSlots.none { it.slotId == query.drawSlot }) return null

        return when (source) {
            PrimarySource.XSKT_COM_VN ->
                classifyXsktEmptyDatePage(query, requestedUrl, sourceUrl, retrievedAt, document)
            PrimarySource.MINH_NGOC_NET_VN ->
                if (isMinhNgocExplicitNoResult(query, requestedUrl, sourceUrl, document)) {
                    SourceFetchResult.NotPublished
                } else null
            PrimarySource.VIETVUDANH_GITHUB -> null // JSONL handled by the dedicated dataset parser.
            PrimarySource.MINH_CHINH ->
                if (
                    isMinhChinhPriorDayRedirect(query, requestedUrl, sourceUrl, document) ||
                    isMinhChinhExactDateNoResult(query, requestedUrl, sourceUrl, document)
                ) {
                    SourceFetchResult.NotPublished
                } else null
            PrimarySource.VIETVUDANH_GITHUB -> reject("VietVuDanh JSONL must use the dedicated dataset parser.")
            PrimarySource.XOSO_XYZ,
            PrimarySource.XOSO_XYZ_ARCHIVED -> null
        }
    }

    private fun classifyXsktEmptyDatePage(
        query: PrimarySourceDiscoveryQuery,
        requestedUrl: String,
        sourceUrl: String,
        retrievedAt: Instant,
        document: Document
    ): SourceFetchResult? {
        val queryDate = query.localDate ?: return null
        val product = LotteryProduct.entries.singleOrNull { it.productId == query.productId } ?: return null
        val slot = product.drawSlots.singleOrNull { it.slotId == query.drawSlot } ?: return null
        val sourceDate = queryDate.dayOfMonth.toString() + "-" +
            queryDate.monthValue + "-" + queryDate.year
        val expectedPath = if (query.productId == "LOTTO_5_35") {
            val session = when (query.drawSlot) {
                "DAY_13" -> "13h"
                "NIGHT_21" -> "21h"
                else -> return null
            }
            "/xslotto-" + session + "/ngay-" + sourceDate
        } else {
            "/ngay/" + sourceDate
        }

        fun approvedXsktPath(url: String): String? {
            val uri = runCatching { URI(url) }.getOrNull() ?: return null
            val host = uri.host?.lowercase(Locale.ROOT) ?: return null
            if (!uri.scheme.equals("https", true) ||
                (host != "xskt.com.vn" && !host.endsWith(".xskt.com.vn"))
            ) return null
            return uri.path
        }

        if (approvedXsktPath(requestedUrl) != expectedPath ||
            approvedXsktPath(sourceUrl) != expectedPath
        ) return null

        val displayDate = queryDate.dayOfMonth.toString() + "/" +
            queryDate.monthValue + "/" + queryDate.year

        if (query.productId == "LOTTO_5_35") {
            val session = if (query.drawSlot == "DAY_13") "13h" else "21h"
            val title = document.title()
            val bodyText = document.text()
            if (!title.contains("Lotto 5/35 " + session, ignoreCase = true) ||
                !title.contains(displayDate) ||
                hasXsktResultForQuery(query, document)
            ) return null

            val legacyNoResultExplanation = bodyText.contains(
                "Nếu kqxs Lotto 5/35 " + session + " không được tìm thấy",
                ignoreCase = true
            ) && bodyText.contains(
                "Lotto 5/35 " + session + " ngày " + displayDate + " chưa có kết quả",
                ignoreCase = true
            )

            val sessionToken = session.uppercase(Locale.ROOT)
            val pageHeading = document.selectFirst("#center-content > .box-kq-toanquoc > h1")
                ?.text().orEmpty()
            val expectedPageHeading =
                "XỔ SỐ LOTTO 5/35 " + sessionToken + " NGÀY " + displayDate
            val anchorSuffix = if (query.drawSlot == "DAY_13") "xsl13" else "xsl21"
            val resultAnchorId = "lotto-5/35-" + session + "-" + anchorSuffix
            val resultAnchor = document.select("#center-content a[id]")
                .firstOrNull { it.id() == resultAnchorId }
            val resultHeading = resultAnchor?.nextElementSibling()?.takeIf { it.tagName() == "h2" }
            val sourceDate = queryDate.dayOfMonth.toString() + "-" +
                queryDate.monthValue + "-" + queryDate.year
            val androidStructureMatches =
                pageHeading.equals(expectedPageHeading, ignoreCase = true) &&
                    resultHeading != null &&
                    resultHeading.text().contains("Lotto 5/35 " + session, ignoreCase = true) &&
                    resultHeading.text().contains(sourceDate)

            // Keep two explicit provider contracts: current Android uses a
            // slot anchor + dated H1/H2 and a generic no-result message; the
            // supported desktop DOM uses its product/session/date-specific text.
            val androidNoResultMessage = document.selectFirst("#center-content")
                ?.text().orEmpty()
                .contains("Không có kết quả nào được tìm thấy!", ignoreCase = true)
            val androidNoResultPage = androidStructureMatches && androidNoResultMessage
            val legacyDesktopNoResultPage = legacyNoResultExplanation
            if (!androidNoResultPage && !legacyDesktopNoResultPage) return null
        } else {
            val title = document.title()
            if (!title.contains("Kết quả xổ số toàn quốc", ignoreCase = true) ||
                !title.contains(displayDate) ||
                hasXsktResultForQuery(query, document)
            ) return null
        }

        // A structurally valid exact-date page without this product/slot is
        // source-confirmed NOT_PUBLISHED. The date is not assumed to be a draw day.
        return SourceFetchResult.NotPublished
    }

    private fun hasXsktResultForQuery(
        query: PrimarySourceDiscoveryQuery,
        document: Document
    ): Boolean {
        val queryDate = query.localDate ?: return false
        if (query.productId == "LOTTO_5_35") {
            return document.select("table.result").any { table ->
                val meta = table.selectFirst(".kmt")?.text().orEmpty()
                val context = candidateContext(table, document)
                productFromText(context) == query.productId &&
                    runCatching {
                        drawDate(context) == queryDate &&
                            lottoSlot(meta + " " + context) == query.drawSlot
                    }.getOrDefault(false)
            }
        }
        return document.select("div.box-ketqua").any { container ->
            productFromText(container.text()) == query.productId &&
                runCatching { drawDate(container.text()) == queryDate }.getOrDefault(false)
        }
    }

    private fun isMinhNgocExplicitNoResult(
        query: PrimarySourceDiscoveryQuery,
        requestedUrl: String,
        sourceUrl: String,
        document: Document
    ): Boolean {
        val queryDate = query.localDate ?: return false
        val contract = when (query.productId) {
            "MEGA_6_45" -> Triple("kqxs-mega-645", "Mega 6/45", "vkt-mega")
            "POWER_6_55" -> Triple("kqxs-power-655", "Power 6/55", "vkt-power")
            "LOTTO_5_35" -> Triple("kqxs-lotto-535", "Lotto 5/35", "vkt-lotto")
            "MAX_3D" -> Triple("kqxs-max3d", "Max3D", "vkt-max3d")
            "MAX_3D_PRO" -> Triple("kqxs-max3d-pro", "Max3D PRO", "vkt-max3dpro")
            else -> return false
        }
        val pathDate = String.format(
            Locale.ROOT, "%02d-%02d-%04d",
            queryDate.dayOfMonth, queryDate.monthValue, queryDate.year
        )
        val expectedPath = "/" + contract.first + "-ngay-" + pathDate

        fun approvedMinhNgocPath(url: String): String? {
            val uri = runCatching { URI(url) }.getOrNull() ?: return null
            val host = uri.host?.lowercase(Locale.ROOT) ?: return null
            if (!uri.scheme.equals("https", true) ||
                (host != "xosominhngoc.net.vn" && !host.endsWith(".xosominhngoc.net.vn"))
            ) return null
            return uri.path
        }

        if (approvedMinhNgocPath(requestedUrl) != expectedPath ||
            approvedMinhNgocPath(sourceUrl) != expectedPath
        ) return false

        val displayDate = String.format(
            Locale.ROOT, "%02d/%02d/%04d",
            queryDate.dayOfMonth, queryDate.monthValue, queryDate.year
        )
        val title = document.title()
        val content = document.selectFirst("#contentmodule")?.text().orEmpty()
        if (!title.contains(contract.second, ignoreCase = true) ||
            !content.contains(contract.second, ignoreCase = true) ||
            !title.contains(displayDate) ||
            !content.contains(displayDate)
        ) return false

        val explicitNoResult = Regex(
            "Không tìm thấy kết quả:\\s*Ngày bạn chọn không hợp lệ hoặc chưa mở thưởng",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(content)
        if (!explicitNoResult) return false

        val hasResultForRequestedDate = document
            .select("article.vk-niemyet." + contract.third)
            .any { article ->
                runCatching { drawDate(article.text()) == queryDate }.getOrDefault(false)
            }
        return !hasResultForRequestedDate
    }

    private fun isMinhChinhPriorDayRedirect(
        query: PrimarySourceDiscoveryQuery,
        requestedUrl: String,
        sourceUrl: String,
        document: Document
    ): Boolean {
        val queryDate = query.localDate ?: return false
        val requestedDate = minhChinhDailyUrlDate(requestedUrl) ?: return false
        val finalDate = minhChinhDailyUrlDate(sourceUrl) ?: return false
        if (requestedDate != queryDate ||
            !finalDate.isBefore(queryDate) ||
            document.select("div.content_vl").isEmpty()
        ) return false

        return runCatching { drawDate(document.title()) }.getOrNull() == finalDate
    }

    /**
     * A valid dated Minh Chính daily page often contains results for some
     * products but no card for the queried product/session. That is an
     * explicit source-level no-result observation only when the page date is
     * exact, its result-card structure is valid, and at least one other
     * LOTOSI result card confirms the page is populated for that date.
     */
    private fun isMinhChinhExactDateNoResult(
        query: PrimarySourceDiscoveryQuery,
        requestedUrl: String,
        sourceUrl: String,
        document: Document
    ): Boolean {
        val queryDate = query.localDate ?: return false
        if (minhChinhDailyUrlDate(requestedUrl) != queryDate ||
            minhChinhDailyUrlDate(sourceUrl) != queryDate
        ) return false

        data class DateCard(val productId: String, val slotId: String?)

        val displayDate = queryDate.dayOfMonth.toString() + "/" +
            queryDate.monthValue + "/" + queryDate.year
        val cards = document.select("div.content_vl").mapNotNull { content ->
            val title = content.parent()?.selectFirst(".title")?.text().orEmpty()
            val productId = productFromText(title) ?: return@mapNotNull null
            val dateText = content.selectFirst(".ngay")?.text().orEmpty()
            val parsedDate = runCatching { drawDate(dateText) }.getOrNull()
                ?: return@mapNotNull null
            if (parsedDate != queryDate) return@mapNotNull null
            val slotId = if (productId == LotteryProduct.LOTTO_5_35.productId) {
                runCatching { lottoSlot(dateText) }.getOrNull()
            } else {
                "EVENING"
            }
            DateCard(productId, slotId)
        }

        // A card for the requested identity exists: malformed/incomplete
        // payload must remain INVALID, never be recast as no draw.
        val matchingProductCards = cards.filter { it.productId == query.productId }
        if (query.productId == LotteryProduct.LOTTO_5_35.productId) {
            if (matchingProductCards.any { it.slotId == null }) return false
            if (matchingProductCards.any { it.slotId == query.drawSlot }) return false
        } else if (matchingProductCards.isNotEmpty()) {
            return false
        }

        if (cards.isNotEmpty()) return true

        // If no result cards exist at all, require an explicit exact-date
        // no-result message; an empty/anti-bot page is not publication proof.
        val visibleText = document.selectFirst("#content, #contentmodule, main")
            ?.text().orEmpty()
        return visibleText.contains(displayDate) &&
            Regex(
                "(?:chưa có kết quả|không có kết quả|không tìm thấy kết quả)",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(visibleText)
    }

    private fun minhChinhDailyUrlDate(url: String): LocalDate? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (!uri.scheme.equals("https", true) ||
            (host != "minhchinh.com" && !host.endsWith(".minhchinh.com"))
        ) return null
        val match = Regex("""/xo-so-dien-toan/(\d{2})-(\d{2})-(\d{4})\.html""")
            .matchEntire(uri.path ?: "") ?: return null
        return runCatching {
            LocalDate.of(
                match.groupValues[3].toInt(),
                match.groupValues[2].toInt(),
                match.groupValues[1].toInt()
            )
        }.getOrNull()
    }

    private data class DiscoveredIndexIdentity(
        val identity: DrawIdentity,
        val visibleDrawIds: List<String>,
        val visibleIdentities: List<DrawIdentity>,
        val rejectedCandidateCount: Int = 0,
        val rejectedDrawIds: List<String> = emptyList(),
        val rejectionMessages: List<String> = emptyList()
    )

    private fun discoverIdentity(
        source: PrimarySource,
        query: PrimarySourceDiscoveryQuery,
        document: Document,
        excludeAmbiguousDrawIds: Boolean = false,
        allowAmbiguousMaximumForBatch: Boolean = false,
        strictBatch: Boolean = false
    ): DiscoveredIndexIdentity {
        val product = LotteryProduct.entries.singleOrNull { it.productId == query.productId }
            ?: reject("Unknown LOTOSI product.")
        val lottoAllSessions = product.productId == LotteryProduct.LOTTO_5_35.productId &&
            query.drawSlot == DatasetSnapshotScope.ALL_SESSIONS
        val requestedSlot = if (lottoAllSessions) null else product.drawSlots.singleOrNull {
            it.slotId == query.drawSlot
        } ?: reject("Draw slot is not configured for this product.")
        var rejectedCandidateCount = 0
        val rejectedDrawIds = mutableListOf<String>()
        val rejectionMessages = mutableListOf<String>()

        data class Candidate(
            val header: String,
            val drawId: String,
            val drawDate: LocalDate,
            val drawSlot: String
        )

        fun candidate(
            header: String,
            requiredProductId: String,
            linkedDate: LocalDate? = null
        ): Candidate? {
            if (requiredProductId != product.productId) return null
            val parsed = try {
                val id = drawId(header)
                // XSKT index cards show dd/MM without a year. Their .kmt issue
                // link carries the provider-issued full date and is authoritative.
                val date = linkedDate ?: drawDate(header)
                val actualSlot = if (product.productId == "LOTTO_5_35") lottoSlot(header) else "EVENING"
                Candidate(header, id, date, actualSlot)
            } catch (error: Exception) {
                if (strictBatch) {
                    rejectedCandidateCount++
                    runCatching { drawId(header) }.getOrNull()?.let(rejectedDrawIds::add)
                    rejectionMessages +=
                        "A matching ${product.productId} result card has incomplete identity metadata: " +
                            (error.message ?: error.javaClass.simpleName)
                }
                return null
            }
            if (!lottoAllSessions && parsed.drawSlot != requestedSlot?.slotId) return null
            if (query.localDate != null && parsed.drawDate != query.localDate) return null
            if (query.targetDrawId != null && parsed.drawId != normalizeDrawId(query.targetDrawId)) return null
            return parsed
        }

        val candidates = when (source) {
            PrimarySource.XSKT_COM_VN -> {
                val pageProductId = productFromText(
                    document.selectFirst("#center-content > .box-kq-toanquoc > h1")?.text().orEmpty()
                )
                if (pageProductId != null && pageProductId != product.productId) {
                    reject("XSKT index heading identifies " + pageProductId + ", not " + product.productId + ".")
                }
                if (product.productId == "LOTTO_5_35") {
                    document.select("table.result").mapNotNull { table ->
                        val meta = table.selectFirst(".kmt")?.text().orEmpty()
                        val context = candidateContext(table, document)
                        val cardProductId = pageProductId ?: productFromText(context)
                        candidate(
                            meta + " " + context,
                            cardProductId.orEmpty(),
                            xsktIssueDate(table, document.location())
                        )
                    }
                } else {
                    document.select("div.box-ketqua").mapNotNull { container ->
                        val context = candidateContext(container.selectFirst("table") ?: container, document)
                        val header = container.selectFirst(".kmt")?.text().orEmpty() + " " +
                            container.selectFirst("h2")?.text().orEmpty() + " " + container.text()
                        val cardProductId = pageProductId ?: productFromText(context + " " + container.text())
                        candidate(
                            header,
                            cardProductId.orEmpty(),
                            xsktIssueDate(container, document.location())
                        )
                    }
                }
            }
            PrimarySource.MINH_CHINH -> document.select("div.content_vl").mapNotNull { content ->
                val title = content.parent()?.selectFirst(".title")?.text().orEmpty()
                val meta = content.selectFirst(".ngay")?.text().orEmpty()
                candidate(meta, productFromText(title).orEmpty())
            }
            PrimarySource.MINH_NGOC_NET_VN -> {
                val articleClass = when (product) {
                    LotteryProduct.MEGA_6_45 -> "vkt-mega"
                    LotteryProduct.POWER_6_55 -> "vkt-power"
                    LotteryProduct.LOTTO_5_35 -> "vkt-lotto"
                    LotteryProduct.MAX_3D -> "vkt-max3d"
                    LotteryProduct.MAX_3D_PRO -> "vkt-max3dpro"
                }
                document.select("article.vk-niemyet.$articleClass").mapNotNull { article ->
                    candidate(article.text(), product.productId)
                }
            }
            PrimarySource.VIETVUDANH_GITHUB -> reject("VietVuDanh JSONL must use the dedicated dataset parser.")
            PrimarySource.XOSO_XYZ,
            PrimarySource.XOSO_XYZ_ARCHIVED -> reject("Historical sources are inactive.")
        }

        requireData(candidates.isNotEmpty(), buildString {
            append("Provider index contains no valid ")
            append(if (query.targetDrawId == null) "published draw ID" else "requested draw ID " + query.targetDrawId)
            append(" for ")
            append(query.productId)
            append("/")
            append(query.drawSlot)
            append(".")
        })

        // Each provider index can seed bulk intake. When one index contains duplicate
        // cards for a natural Draw ID, the batch path excludes that ambiguous ID rather
        // than creating multiple backfill identities. Exact/latest discovery remains
        // fail-closed when the newest ID is ambiguous.
        val duplicateDrawIds = candidates
            .groupBy { it.drawId.toBigInteger() }
            .filterValues { it.size > 1 }
            .keys
        val visibleCandidates = if (excludeAmbiguousDrawIds) {
            candidates.filterNot { it.drawId.toBigInteger() in duplicateDrawIds }
        } else {
            candidates
        }
        requireData(
            visibleCandidates.isNotEmpty(),
            "Provider index contains no unambiguous natural Draw IDs."
        )
        val selected = if (query.targetDrawId != null) {
            val exact = visibleCandidates.filter { it.drawId == normalizeDrawId(query.targetDrawId) }
            requireData(exact.size == 1, "Provider index must expose exactly one record for requested draw ID.")
            exact.single()
        } else {
            val maximumId = visibleCandidates.maxOf { it.drawId.toBigInteger() }
            val maximumCandidates = visibleCandidates.filter { it.drawId.toBigInteger() == maximumId }
            if (!allowAmbiguousMaximumForBatch) {
                requireData(
                    maximumCandidates.size == 1,
                    "Provider index exposes duplicate or conflicting records for the maximum draw ID."
                )
            }
            // In batch mode this value is only a required structural anchor;
            // parseDiscoveryBatch consumes visibleIdentities, not this selection.
            maximumCandidates.first()
        }

        // Draw date/slot remain source-provenance metadata. They do not select
        // the newest result: the numeric provider-issued draw ID did that above.
        fun identityFor(candidate: Candidate): DrawIdentity {
            val canonicalSlotAnchor = candidate.drawDate.atTime(
                product.drawSlots.single { it.slotId == candidate.drawSlot }.windowStart
            ).atZone(LOTOSI_ZONE).toInstant()
            return DrawIdentity(
                productId = product.productId,
                drawId = candidate.drawId,
                drawAt = canonicalSlotAnchor,
                drawSlot = candidate.drawSlot
            )
        }
        val visibleDrawIds = visibleCandidates.map { it.drawId }
            .distinct()
            .sortedWith(DrawIdSequenceAuditor::compareNaturalDrawIds)
        return DiscoveredIndexIdentity(
            identity = identityFor(selected),
            visibleDrawIds = visibleDrawIds,
            visibleIdentities = visibleCandidates.map(::identityFor),
            rejectedCandidateCount = rejectedCandidateCount,
            rejectedDrawIds = rejectedDrawIds.distinct(),
            rejectionMessages = rejectionMessages
        )
    }

    /**
     * Parse each exact draw represented on an approved provider history/index page.
     * Candidates share the response body; evidence storage content-addresses the
     * raw response once and stores separate immutable identity/provenance records.
     * This stage never writes Canonical History and never starts training.
     */
    override fun parseDiscoveryBatch(
        source: PrimarySource,
        query: PrimarySourceDiscoveryQuery,
        sourceUrl: String,
        rawEvidence: ByteArray,
        retrievedAt: Instant,
        requestedUrl: String,
        httpStatusCode: Int,
        responseHeaders: Map<String, String>
    ): List<PrimarySourceCapture> = parseDiscoveryBatchWithReport(
        source, query, sourceUrl, rawEvidence, retrievedAt,
        requestedUrl, httpStatusCode, responseHeaders
    ).captures

    override fun parseDiscoveryBatchWithReport(
        source: PrimarySource,
        query: PrimarySourceDiscoveryQuery,
        sourceUrl: String,
        rawEvidence: ByteArray,
        retrievedAt: Instant,
        requestedUrl: String,
        httpStatusCode: Int,
        responseHeaders: Map<String, String>
    ): PrimarySourceBatchParseReport {
        if (rawEvidence.isEmpty() || source !in PrimarySource.ACTIVE_PRIMARY_SOURCES) {
            return PrimarySourceBatchParseReport(
                captures = emptyList(),
                rejectedCandidateCount = 1,
                rejectionMessages = listOf("Raw index body is empty or source is inactive.")
            )
        }
        return try {
            requireAllowedSourceUrl(source, sourceUrl)
            val document = Jsoup.parse(String(rawEvidence, StandardCharsets.UTF_8), sourceUrl)
            val discovered = discoverIdentity(
                source,
                query.copy(localDate = null, targetDrawId = null),
                document,
                // Preserve ambiguous provider observations for the caller's audit.
                // The index-page maximum is only an unused structural anchor here.
                excludeAmbiguousDrawIds = false,
                allowAmbiguousMaximumForBatch = true,
                strictBatch = true
            )
            val captures = mutableListOf<PrimarySourceCapture>()
            val rejectedDrawIds = discovered.rejectedDrawIds.toMutableList()
            val rejectionMessages = discovered.rejectionMessages.toMutableList()
            var rejectedCount = discovered.rejectedCandidateCount

            discovered.visibleIdentities.forEach { identity ->
                when (val parsed = parse(
                    source = source,
                    identity = identity,
                    sourceUrl = sourceUrl,
                    rawEvidence = rawEvidence,
                    retrievedAt = retrievedAt,
                    requestedUrl = requestedUrl,
                    httpStatusCode = httpStatusCode,
                    responseHeaders = responseHeaders,
                    copyRawEvidence = false
                )) {
                    is SourceFetchResult.Found -> captures += parsed.capture
                    SourceFetchResult.NotPublished -> {
                        rejectedCount++
                        rejectedDrawIds += identity.drawId
                        rejectionMessages +=
                            "Visible ${identity.productId}/${identity.drawId} index card was not published as a result."
                    }
                    is SourceFetchResult.Unavailable -> {
                        rejectedCount++
                        rejectedDrawIds += identity.drawId
                        rejectionMessages +=
                            "Visible ${identity.productId}/${identity.drawId} index card is unavailable: ${parsed.reason}"
                    }
                    is SourceFetchResult.Invalid -> {
                        rejectedCount++
                        rejectedDrawIds += identity.drawId
                        rejectionMessages +=
                            "Visible ${identity.productId}/${identity.drawId} index card is invalid: ${parsed.reason}"
                    }
                }
            }
            PrimarySourceBatchParseReport(
                captures = captures,
                rejectedCandidateCount = rejectedCount,
                rejectedDrawIds = rejectedDrawIds.distinct(),
                rejectionMessages = rejectionMessages
            )
        } catch (error: Exception) {
            PrimarySourceBatchParseReport(
                captures = emptyList(),
                rejectedCandidateCount = 1,
                rejectionMessages = listOf(error.message ?: error.javaClass.simpleName)
            )
        }
    }

    fun parse(
        source: PrimarySource,
        identity: DrawIdentity,
        sourceUrl: String,
        rawEvidence: ByteArray,
        retrievedAt: Instant,
        requestedUrl: String = sourceUrl,
        httpStatusCode: Int = 200,
        responseHeaders: Map<String, String> = emptyMap(),
        copyRawEvidence: Boolean = true
    ): SourceFetchResult {
        if (rawEvidence.isEmpty()) return SourceFetchResult.Invalid("Raw HTML response is empty.")
        if (source !in PrimarySource.ACTIVE_PRIMARY_SOURCES) {
            return SourceFetchResult.Invalid("Historical sources cannot be parsed for active ingestion.")
        }
        return try {
            requireAllowedSourceUrl(source, sourceUrl)
            requireData(!retrievedAt.isBefore(identity.drawAt), "Raw response retrieval predates the requested draw.")
            val document = Jsoup.parse(String(rawEvidence, StandardCharsets.UTF_8), sourceUrl)
            val parsed = when (source) {
                PrimarySource.XSKT_COM_VN -> parseXskt(identity, document)
                PrimarySource.MINH_CHINH -> parseMinhChinh(identity, document)
                PrimarySource.MINH_NGOC_NET_VN -> parseMinhNgoc(identity, document)
                PrimarySource.VIETVUDANH_GITHUB -> reject("VietVuDanh JSONL must use the dedicated dataset parser.")
                PrimarySource.XOSO_XYZ,
                PrimarySource.XOSO_XYZ_ARCHIVED -> reject("Historical source is inactive.")
            }
            validateIdentity(identity, parsed)
            if (LotteryResultPayloadValidator.validate(parsed.payload) != PayloadValidation.Valid) {
                return SourceFetchResult.Invalid("Parsed result does not satisfy the LOTOSI product schema.")
            }
            val observation = SourceObservation(
                source = source,
                identity = identity,
                normalizedResult = canonicalResult(parsed.payload),
                retrievedAt = retrievedAt,
                parserVersion = PARSER_VERSION,
                sha256 = sha256(rawEvidence)
            )
            SourceFetchResult.Found(
                PrimarySourceCapture(
                    observation = observation,
                    sourceUrl = sourceUrl,
                    rawEvidence = if (copyRawEvidence) rawEvidence.copyOf() else rawEvidence,
                    payload = parsed.payload,
                    requestedUrl = requestedUrl,
                    httpStatusCode = httpStatusCode,
                    responseHeaders = responseHeaders.toMap()
                )
            )
        } catch (error: ParseRejected) {
            SourceFetchResult.Invalid(error.message ?: "Provider HTML did not match the expected DOM contract.")
        } catch (error: Exception) {
            SourceFetchResult.Invalid("Provider HTML parse failed: " + (error.message ?: error.javaClass.simpleName))
        }
    }

    private data class ParsedDraw(
        val drawId: String,
        val drawDate: LocalDate,
        val drawSlot: String,
        val payload: LotteryResultPayload
    )

    private fun parseXskt(identity: DrawIdentity, document: Document): ParsedDraw {
        val product = identity.productId
        val pageProductId = productFromText(
            document.selectFirst("#center-content > .box-kq-toanquoc > h1")?.text().orEmpty()
        )
        if (pageProductId != null && pageProductId != product) {
            reject("XSKT page heading identifies " + pageProductId + ", not " + product + ".")
        }
        if (product == "LOTTO_5_35") {
            val expectedId = normalizeDrawId(identity.drawId)
            val table = document.select("table.result").firstOrNull { candidate ->
                val candidateMeta = candidate.selectFirst(".kmt")?.text().orEmpty()
                val candidateId = DRAW_ID.find(candidateMeta)?.groupValues?.get(1)
                    ?.let { runCatching { normalizeDrawId(it) }.getOrNull() }
                val context = candidateContext(candidate, document)
                val candidateSlot = runCatching { lottoSlot(candidateMeta + " " + context) }.getOrNull()
                val candidateDate = runCatching {
                    xsktIssueDate(candidate, document.location()) ?: drawDate(context)
                }.getOrNull()
                val cardProductId = pageProductId ?: productFromText(context)
                cardProductId == product &&
                    candidateId == expectedId &&
                    candidateSlot == identity.drawSlot &&
                    candidateDate == expectedDate(identity)
            } ?: reject("XSKT Lotto has no result table for the requested draw ID and slot.")
            val meta = table.selectFirst(".kmt")?.text().orEmpty()
            val context = candidateContext(table, document)
            val id = drawId(meta)
            val date = xsktIssueDate(table, document.location()) ?: drawDate(context)
            val slot = lottoSlot(meta + " " + context)
            val numbers = twoDigitTokens(table.selectFirst("td.megaresult")?.text().orEmpty())
            requireData(numbers.size == 6, "XSKT Lotto requires five main numbers and one special number.")
            return ParsedDraw(id, date, slot, numberPayload(product, numbers.take(5), numbers.last()))
        }

        val expectedId = normalizeDrawId(identity.drawId)
        val container = document.select("div.box-ketqua")
            .firstOrNull { candidate ->
                val cardProductId = pageProductId ?: productFromText(candidate.text())
                cardProductId == product &&
                    runCatching {
                        val candidateId = drawId(candidate.selectFirst(".kmt")?.text().orEmpty())
                        val candidateDate = xsktIssueDate(candidate, document.location())
                            ?: drawDate(candidate.text())
                        candidateId == expectedId && candidateDate == expectedDate(identity)
                    }.getOrDefault(false)
            }
            ?: reject("XSKT page has no result block for draw ID " + expectedId + ".")
        val table = when (product) {
            "MAX_3D", "MAX_3D_PRO" -> container.selectFirst("table.max3d")
            else -> container.selectFirst("table.result")
        } ?: reject("XSKT result table is missing.")
        val id = drawId(table.selectFirst(".kmt")?.text().orEmpty())
        val date = xsktIssueDate(container, document.location()) ?: drawDate(container.text())
        val payload = when (product) {
            "MEGA_6_45" -> {
                val cell = table.select("td.megaresult")
                    .firstOrNull { it.parent()?.hasClass("jp2") != true }
                    ?: reject("XSKT Mega main-number cell is missing.")
                numberPayload(product, twoDigitTokens(cell.text()), null)
            }
            "POWER_6_55" -> {
                val mainCell = table.select("td.megaresult")
                    .firstOrNull { it.parent()?.hasClass("jp2") != true }
                    ?: reject("XSKT Power main-number cell is missing.")
                val specialCell = table.selectFirst("tr.jp2 td.megaresult")
                    ?: reject("XSKT Power special-number cell is missing.")
                val special = twoDigitTokens(specialCell.text())
                requireData(special.size == 1, "XSKT Power requires one special number.")
                numberPayload(product, twoDigitTokens(mainCell.text()), special.single())
            }
            "MAX_3D", "MAX_3D_PRO" ->
                threeDigitPayload(product, parseXsktThreeDigitGroups(table, product))
            else -> reject("Unsupported XSKT product.")
        }
        return ParsedDraw(id, date, "EVENING", payload)
    }

    /**
     * XSKT index cards display a short dd/MM heading, but their issue link
     * carries the full provider date. Never infer the missing year from the
     * device clock; resolve and validate the link against the approved host.
     */
    private fun xsktIssueDate(element: Element, sourceUrl: String): LocalDate? {
        val href = element.selectFirst(".kmt a[href]")?.attr("href")?.takeIf { it.isNotBlank() }
            ?: return null
        val base = runCatching { URI(sourceUrl) }.getOrNull() ?: return null
        val target = runCatching { base.resolve(URI(href)) }.getOrNull() ?: return null
        val host = target.host?.lowercase(Locale.ROOT) ?: return null
        if (!target.scheme.equals("https", true) ||
            target.rawUserInfo != null ||
            (target.port != -1 && target.port != 443) ||
            (host != "xskt.com.vn" && !host.endsWith(".xskt.com.vn"))
        ) return null
        val match = Regex("""(?:^|/)ngay-(\d{1,2})-(\d{1,2})-(\d{4})$""")
            .find(target.path ?: "") ?: return null
        return runCatching {
            LocalDate.of(
                match.groupValues[3].toInt(),
                match.groupValues[2].toInt(),
                match.groupValues[1].toInt()
            )
        }.getOrNull()
    }

    private fun candidateContext(table: Element, document: Document): String {
        val resultCard = table.parents().firstOrNull { it.hasClass("box-ketqua") }
        if (resultCard != null) {
            val heading = resultCard.selectFirst("h2")?.text().orEmpty()
            return heading + " " + resultCard.text()
        }

        // Android pages may omit .box-ketqua. Bind a table only to the nearest
        // section whose own heading identifies the Lotto product; do not append
        // the global document title, which may describe another result slot.
        val lottoSection = table.parents().firstOrNull { ancestor ->
            ancestor.select("h1, h2").any {
                productFromText(it.text()) == "LOTTO_5_35"
            }
        }
        val heading = lottoSection?.select("h1, h2")
            ?.firstOrNull { productFromText(it.text()) == "LOTTO_5_35" }
            ?.text().orEmpty()
        return heading + " " + table.text()
    }

    private fun parseMinhChinh(identity: DrawIdentity, document: Document): ParsedDraw {
        val product = identity.productId
        val candidates = document.select("div.content_vl").filter { content ->
            productFromText(content.parent()?.selectFirst(".title")?.text().orEmpty()) == product
        }
        val matching = candidates.filter { content ->
            val meta = content.selectFirst(".ngay")?.text().orEmpty()
            val date = runCatching { drawDate(meta) }.getOrNull()
            val slot = if (product == "LOTTO_5_35") runCatching { lottoSlot(meta) }.getOrNull() else "EVENING"
            date == expectedDate(identity) && slot == identity.drawSlot &&
                runCatching { drawId(meta) == normalizeDrawId(identity.drawId) }.getOrDefault(false)
        }
        requireData(matching.size == 1, "Minh Chính must expose exactly one card for the requested product/date/slot.")
        val content = matching.single()
        val meta = content.selectFirst(".ngay")?.text().orEmpty()
        val id = drawId(meta)
        val date = drawDate(meta)
        val slot = if (product == "LOTTO_5_35") lottoSlot(meta) else "EVENING"

        val payload = when (product) {
            "MEGA_6_45" -> numberPayload(
                product,
                content.select(".box_ketqua span.ball_mega").map { it.text() },
                null
            )
            "POWER_6_55" -> {
                val main = content.select(".box_ketqua span.ball_power").map { it.text() }
                val special = content.select(".box_ketqua span.ball_power2").map { it.text() }
                requireData(special.size == 1, "Minh Chính Power requires one special number.")
                numberPayload(product, main, special.single())
            }
            "LOTTO_5_35" -> {
                val main = content.select(".box_ketqua span.ball_lotto").map { it.text() }
                val special = content.select(".box_ketqua span.ball_lotto_2").map { it.text() }
                requireData(special.size == 1, "Minh Chính Lotto requires one special number.")
                numberPayload(product, main, special.single())
            }
            "MAX_3D", "MAX_3D_PRO" -> {
                val table = content.selectFirst("table.table_max3d")
                    ?: reject("Minh Chính 3D prize table is missing.")
                threeDigitPayload(product, parseMinhChinhThreeDigitGroups(table))
            }
            else -> reject("Unsupported Minh Chính product.")
        }
        return ParsedDraw(id, date, slot, payload)
    }

    private fun parseMinhNgoc(identity: DrawIdentity, document: Document): ParsedDraw {
        val product = identity.productId
        val articleClass = when (product) {
            "MEGA_6_45" -> "vkt-mega"
            "POWER_6_55" -> "vkt-power"
            "LOTTO_5_35" -> "vkt-lotto"
            "MAX_3D" -> "vkt-max3d"
            "MAX_3D_PRO" -> "vkt-max3dpro"
            else -> reject("Unsupported Minh Ngọc product.")
        }
        val candidates = document.select("article.vk-niemyet." + articleClass)
        val matching = candidates.filter { article ->
            val text = article.text()
            val date = runCatching { drawDate(text) }.getOrNull()
            val slot = if (product == "LOTTO_5_35") runCatching { lottoSlot(text) }.getOrNull() else "EVENING"
            date == expectedDate(identity) && slot == identity.drawSlot &&
                runCatching { drawId(text) == normalizeDrawId(identity.drawId) }.getOrDefault(false)
        }
        requireData(matching.size == 1, "Minh Ngọc must expose exactly one article for the requested product/date/slot.")
        val article = matching.single()
        val text = article.text()
        val id = drawId(text)
        val date = drawDate(text)
        val slot = if (product == "LOTTO_5_35") lottoSlot(text) else "EVENING"

        val payload = when (product) {
            "MEGA_6_45" -> numberPayload(
                product,
                article.select(".vk-so ul li").map { it.text() },
                null
            )
            "POWER_6_55", "LOTTO_5_35" -> {
                val balls = article.select(".vk-so ul li")
                val main = balls.filterNot { it.hasClass("db") }.map { it.text() }
                val special = balls.filter { it.hasClass("db") }.map { it.text() }
                requireData(special.size == 1, "Minh Ngọc requires exactly one special number.")
                numberPayload(product, main, special.single())
            }
            "MAX_3D", "MAX_3D_PRO" -> {
                val table = article.selectFirst("table.vk-bo")
                    ?: reject("Minh Ngọc 3D prize-group table is missing.")
                threeDigitPayload(product, parseMinhNgocThreeDigitGroups(table))
            }
            else -> reject("Unsupported Minh Ngọc product.")
        }
        return ParsedDraw(id, date, slot, payload)
    }

    private fun parseXsktThreeDigitGroups(table: Element, product: String): Map<String, List<String>> {
        val groups = linkedMapOf<String, List<String>>()
        table.select("tr").forEach { row ->
            val cells = row.children().filter { it.tagName() == "td" }
            if (cells.size < 2) return@forEach
            val label = cells[0].text().lowercase(Locale.ROOT)
            if (cells[0].hasAttr("colspan") || label.contains("max 3d+") || label.contains("trùng")) return@forEach
            val group = if (product == "MAX_3D") {
                when {
                    label.contains("giải nhất") -> "SPECIAL"
                    label.contains("giải nhì") -> "FIRST"
                    label.contains("giải ba") -> "SECOND"
                    label.contains("giải tư") -> "THIRD"
                    else -> null
                }
            } else {
                when {
                    label.contains("đb phụ") || label.contains("phụ đb") -> null
                    label.contains("giải đb") || label == "đb" -> "SPECIAL"
                    label.contains("giải nhất") -> "FIRST"
                    label.contains("giải nhì") -> "SECOND"
                    label.contains("giải ba") -> "THIRD"
                    else -> null
                }
            }
            if (group != null) {
                val values = threeDigitTokens(cells[1].text())
                if (values.isNotEmpty()) {
                    requireData(group !in groups, "XSKT contains a duplicate 3D prize group.")
                    groups[group] = values
                }
            }
        }
        return groups
    }

    private fun parseMinhChinhThreeDigitGroups(table: Element): Map<String, List<String>> {
        val groups = linkedMapOf<String, List<String>>()
        table.select("tbody tr").forEach { row ->
            val cells = row.children().filter { it.tagName() == "td" }
            if (cells.size < 2) return@forEach
            val label = cells[0].text().lowercase(Locale.ROOT)
            if (label.contains("trùng") || label.contains("phụ")) return@forEach
            val group = when {
                label.contains("đặc biệt") -> "SPECIAL"
                label.contains("giải nhất") -> "FIRST"
                label.contains("giải nhì") -> "SECOND"
                label.contains("giải ba") -> "THIRD"
                else -> null
            }
            if (group != null) {
                val values = threeDigitTokens(cells[1].text())
                if (values.isNotEmpty()) {
                    requireData(group !in groups, "Minh Chính contains a duplicate 3D prize group.")
                    groups[group] = values
                }
            }
        }
        return groups
    }

    private fun parseMinhNgocThreeDigitGroups(table: Element): Map<String, List<String>> {
        val groups = linkedMapOf<String, List<String>>()
        table.select("tbody tr").forEach { row ->
            val heading = row.selectFirst("th") ?: return@forEach
            val valueCell = row.selectFirst("td") ?: return@forEach
            val label = heading.text().lowercase(Locale.ROOT)
            val group = when {
                label.contains("đặc biệt") -> "SPECIAL"
                label.contains("giải nhất") || label == "nhất" -> "FIRST"
                label.contains("giải nhì") || label == "nhì" -> "SECOND"
                label.contains("giải ba") || label == "ba" -> "THIRD"
                else -> null
            }
            if (group != null) {
                val values = valueCell.select("span").map { it.text() }
                requireData(group !in groups, "Minh Ngọc contains a duplicate 3D prize group.")
                groups[group] = values
            }
        }
        return groups
    }

    private fun numberPayload(product: String, rawMain: List<String>, rawSpecial: String?): LotteryResultPayload.NumberDraw {
        val (count, maximum, specialMaximum) = when (product) {
            "MEGA_6_45" -> Triple(6, 45, 0)
            "POWER_6_55" -> Triple(6, 55, 55)
            "LOTTO_5_35" -> Triple(5, 35, 12)
            else -> reject("Not a number-draw product.")
        }
        requireData(rawMain.size == count, product + " requires exactly " + count + " main numbers.")
        val main = rawMain.map { canonicalNumber(it, maximum) }.sortedBy { it.toInt() }
        requireData(main.distinct().size == count, product + " has duplicate main numbers.")
        val special = rawSpecial?.let { canonicalNumber(it, specialMaximum) }
        requireData((specialMaximum != 0) == (special != null), product + " special-number presence is invalid.")
        return LotteryResultPayload.NumberDraw(product, main, special)
    }

    private fun threeDigitPayload(product: String, rawGroups: Map<String, List<String>>): LotteryResultPayload.ThreeDigitDraw {
        val expected = linkedMapOf("SPECIAL" to 2, "FIRST" to 4, "SECOND" to 6, "THIRD" to 8)
        requireData(rawGroups.keys == expected.keys, "3D result must contain exactly SPECIAL/FIRST/SECOND/THIRD groups.")
        val groups = expected.mapValues { (name, count) ->
            val values = rawGroups.getValue(name)
            requireData(values.size == count, "3D group " + name + " requires exactly " + count + " values.")
            val canonical = values.map { token ->
                requireData(THREE_DIGIT.matches(token), "3D values must remain exact three-digit strings.")
                token
            }.sorted()
            canonical
        }
        return LotteryResultPayload.ThreeDigitDraw(product, groups)
    }

    private fun validateIdentity(identity: DrawIdentity, parsed: ParsedDraw) {
        requireData(parsed.drawId == normalizeDrawId(identity.drawId), "Provider draw ID does not match the requested draw.")
        requireData(parsed.drawDate == expectedDate(identity), "Provider draw date " + parsed.drawDate + " does not match requested date " + expectedDate(identity) + ".")
        requireData(parsed.drawSlot == identity.drawSlot, "Provider draw slot does not match the requested slot.")
    }

    private fun expectedDate(identity: DrawIdentity): LocalDate =
        identity.drawAt.atZone(LOTOSI_ZONE).toLocalDate()

    private fun productFromText(raw: String): String? {
        val text = raw.lowercase(Locale.ROOT).replace("max3d", "max 3d")
        return when {
            text.contains("max 3d pro") -> "MAX_3D_PRO"
            text.contains("max 3d") -> "MAX_3D"
            text.contains("mega 6/45") -> "MEGA_6_45"
            text.contains("power 6/55") -> "POWER_6_55"
            text.contains("lotto 5/35") -> "LOTTO_5_35"
            else -> null
        }
    }

    private fun drawId(text: String): String {
        val value = DRAW_ID.find(text)?.groupValues?.get(1) ?: reject("Provider draw ID is missing.")
        return normalizeDrawId(value)
    }

    private fun normalizeDrawId(value: String): String {
        requireData(value.matches(Regex("[0-9]+")), "Provider draw ID must contain ASCII digits only.")
        val number = value.toBigIntegerOrNull() ?: reject("Provider draw ID is not numeric.")
        requireData(number.signum() > 0, "Provider draw ID must be a positive natural number.")
        return number.toString().padStart(5, '0')
    }

    private fun drawDate(text: String): LocalDate {
        val match = DRAW_DATE.find(text) ?: reject("Provider draw date is missing.")
        return runCatching {
            LocalDate.of(match.groupValues[3].toInt(), match.groupValues[2].toInt(), match.groupValues[1].toInt())
        }.getOrElse { reject("Provider draw date is invalid.") }
    }

    private fun lottoSlot(text: String): String {
        val match = LOTTO_TIME.find(text) ?: reject("Lotto source does not label a 13:00 or 21:00 draw slot.")
        return when (match.groupValues[1].toInt()) {
            13 -> "DAY_13"
            21 -> "NIGHT_21"
            else -> reject("Unsupported Lotto draw time.")
        }
    }

    private fun twoDigitTokens(text: String): List<String> =
        TWO_DIGIT_TOKEN.findAll(text).map { it.value }.toList()

    private fun threeDigitTokens(text: String): List<String> =
        THREE_DIGIT_TOKEN.findAll(text).map { it.value }.toList()

    private fun canonicalNumber(raw: String, maximum: Int): String {
        requireData(NUMBER_TOKEN.matches(raw), "Number token is malformed.")
        val value = raw.toIntOrNull() ?: reject("Number token is not numeric.")
        requireData(value in 1..maximum, "Number token is outside the configured product range.")
        return value.toString()
    }

    private fun canonicalResult(payload: LotteryResultPayload): String = when (payload) {
        is LotteryResultPayload.NumberDraw -> payload.mainNumbers.joinToString(",") +
            (payload.specialNumber?.let { "|S:" + it } ?: "")
        is LotteryResultPayload.ThreeDigitDraw -> payload.prizeGroups.toSortedMap()
            .entries.joinToString("|") { it.key + ":" + it.value.joinToString(",") }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun requireAllowedSourceUrl(source: PrimarySource, sourceUrl: String) {
        val uri = runCatching { URI(sourceUrl) }.getOrNull() ?: reject("Source URL is malformed.")
        val hosts = when (source) {
            PrimarySource.XSKT_COM_VN -> setOf("xskt.com.vn")
            PrimarySource.MINH_CHINH -> setOf("minhchinh.com")
            PrimarySource.MINH_NGOC_NET_VN -> setOf("xosominhngoc.net.vn")
            PrimarySource.VIETVUDANH_GITHUB -> setOf("raw.githubusercontent.com")
            else -> emptySet()
        }
        val host = uri.host?.lowercase(Locale.ROOT)
        requireData(
            uri.scheme.equals("https", true) && uri.rawUserInfo == null &&
                (uri.port == -1 || uri.port == 443) && host != null &&
                hosts.any { host == it || host.endsWith("." + it) },
            "Source URL is outside the approved HTTPS host."
        )
    }

    private fun requireData(condition: Boolean, message: String) {
        if (!condition) reject(message)
    }

    private fun reject(message: String): Nothing = throw ParseRejected(message)
    private class ParseRejected(message: String) : IllegalArgumentException(message)

    private companion object {
        const val PARSER_VERSION = "approved-html-dom-v2"
        val LOTOSI_ZONE: ZoneId = LOTOSITime.zoneId
        val DRAW_ID = Regex("""#\s*(\d+)""")
        val DRAW_DATE = Regex("""(?<!\d)(\d{1,2})[/-](\d{1,2})[/-](\d{4})(?!\d)""")
        val LOTTO_TIME = Regex("""(?i)(?:lúc\s*)?(13|21)\s*(?::00|h|giờ)""")
        val NUMBER_TOKEN = Regex("""\d{1,3}""")
        val TWO_DIGIT_TOKEN = Regex("""(?<!\d)\d{1,2}(?!\d)""")
        val THREE_DIGIT = Regex("""\d{3}""")
        val THREE_DIGIT_TOKEN = Regex("""(?<!\d)\d{3}(?!\d)""")
    }
}

private class ProviderPrimarySourceAdapter(
    override val source: PrimarySource,
    private val httpClient: ApprovedPrimarySourceHttpClient,
    private val parser: PrimarySourceHtmlParser,
    private val clock: () -> Instant
) : PrimarySourceAdapter {
    override suspend fun fetch(identity: DrawIdentity): SourceFetchResult {
        val endpoint = when (val resolution = PrimarySourceEndpointResolver.resolve(source, identity)) {
            is PrimarySourceEndpointResolution.Resolved -> resolution.url
            is PrimarySourceEndpointResolution.Rejected -> return SourceFetchResult.Invalid(resolution.reason)
        }
        return when (val result = httpClient.fetch(source, endpoint)) {
            is PrimarySourceHttpResult.Success -> parser.parse(
                source, identity, result.response.finalUrl, result.response.body, clock()
            )
            PrimarySourceHttpResult.NotPublished -> SourceFetchResult.NotPublished
            is PrimarySourceHttpResult.Unavailable -> SourceFetchResult.Unavailable(result.reason)
            is PrimarySourceHttpResult.Invalid -> SourceFetchResult.Invalid(result.reason)
        }
    }
}

class XsktPrimarySourceAdapter(
    httpClient: ApprovedPrimarySourceHttpClient,
    parser: PrimarySourceHtmlParser = PrimarySourceHtmlParser(),
    clock: () -> Instant = Instant::now
) : PrimarySourceAdapter by ProviderPrimarySourceAdapter(PrimarySource.XSKT_COM_VN, httpClient, parser, clock)

class MinhChinhPrimarySourceAdapter(
    httpClient: ApprovedPrimarySourceHttpClient,
    parser: PrimarySourceHtmlParser = PrimarySourceHtmlParser(),
    clock: () -> Instant = Instant::now
) : PrimarySourceAdapter by ProviderPrimarySourceAdapter(PrimarySource.MINH_CHINH, httpClient, parser, clock)

class MinhNgocPrimarySourceAdapter(
    httpClient: ApprovedPrimarySourceHttpClient,
    parser: PrimarySourceHtmlParser = PrimarySourceHtmlParser(),
    clock: () -> Instant = Instant::now
) : PrimarySourceAdapter by ProviderPrimarySourceAdapter(PrimarySource.MINH_NGOC_NET_VN, httpClient, parser, clock)
