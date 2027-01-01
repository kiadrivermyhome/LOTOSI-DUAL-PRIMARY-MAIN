package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.DrawIdSequenceAuditor
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.LOTOSITime
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.SourceObservation
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate

/**
 * Strict reader for VietVuDanh's published NDJSON history files.
 *
 * It parses source facts only. A row's Draw ID is the official mã kỳ. A row
 * becomes a source observation only after its date and, for Lotto, its actual
 * session are bound to independently observed metadata from another provider.
 */
object VietVuDanhJsonlParser {
    const val SOURCE_URL_BASE =
        "https://raw.githubusercontent.com/vietvudanh/vietlott-data/main/data/"

    private val fileByProduct = mapOf(
        "POWER_6_55" to "power655.jsonl",
        "MEGA_6_45" to "power645.jsonl",
        "LOTTO_5_35" to "power535.jsonl",
        "MAX_3D" to "3d.jsonl",
        "MAX_3D_PRO" to "3d_pro.jsonl"
    )

    data class Record(
        val productId: String,
        val drawId: String,
        val drawDate: LocalDate,
        val payload: LotteryResultPayload,
        val normalizedResult: String,
        val rawLine: ByteArray
    )

    fun urlFor(productId: String): String =
        SOURCE_URL_BASE + (fileByProduct[productId]
            ?: throw IllegalArgumentException("Unsupported VietVuDanh product: $productId"))

    fun parse(productId: String, body: ByteArray): List<Record> {
        require(productId in fileByProduct) { "Unsupported VietVuDanh product: $productId" }
        require(body.isNotEmpty()) { "VietVuDanh JSONL response is empty." }
        val text = body.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        val records = mutableListOf<Record>()
        val seen = mutableSetOf<String>()
        text.lineSequence().forEachIndexed { index, sourceLine ->
            if (sourceLine.isBlank()) return@forEachIndexed
            val json = try {
                JSONObject(sourceLine)
            } catch (error: Exception) {
                throw IllegalArgumentException("Invalid VietVuDanh JSON at line ${index + 1}.", error)
            }
            val id = json.optString("id").trim()
            require(id.matches(Regex("[0-9]+")) && id.toLongOrNull()?.let { it > 0 } == true) {
                "VietVuDanh line ${index + 1} has an invalid natural draw ID."
            }
            val drawId = id.toLong().toString().padStart(5, '0')
            val date = try {
                LocalDate.parse(json.optString("date"))
            } catch (error: Exception) {
                throw IllegalArgumentException("VietVuDanh line ${index + 1} has an invalid ISO date.", error)
            }
            require(seen.add(drawId)) {
                "VietVuDanh repeats the official natural Draw ID $drawId, even if its date differs."
            }
            val result = json.opt("result")
            val payload = when (productId) {
                "MEGA_6_45", "POWER_6_55", "LOTTO_5_35" ->
                    parseNumberPayload(productId, result)
                "MAX_3D", "MAX_3D_PRO" ->
                    parseThreeDigitPayload(productId, result)
                else -> error("Unsupported product.")
            }
            records += Record(
                productId = productId,
                drawId = drawId,
                drawDate = date,
                payload = payload,
                normalizedResult = canonicalResult(payload),
                rawLine = sourceLine.toByteArray(Charsets.UTF_8)
            )
        }
        return records.sortedBy { it.drawId.toLong() }.takeLast(200)
    }

    fun bindToKnownIdentity(
        record: Record,
        knownIdentities: List<DrawIdentity>,
        retrievedAt: Instant,
        sourceUrl: String = urlFor(record.productId),
        requestedUrl: String = sourceUrl,
        httpStatusCode: Int = 200,
        responseHeaders: Map<String, String> = mapOf("content-type" to "application/x-ndjson")
    ): PrimarySourceCapture? {
        val sameNaturalId = knownIdentities.filter {
            it.productId == record.productId && it.drawId == record.drawId
        }.distinct()
        // One provider's conflicting date/session identities for a natural Draw
        // ID must not be resolved by choosing whichever one matches this JSONL date.
        val identity = when {
            sameNaturalId.size == 1 -> sameNaturalId.single().takeIf {
                it.drawAt.atZone(LOTOSITime.zoneId).toLocalDate() == record.drawDate
            } ?: return null
            sameNaturalId.isNotEmpty() -> return null
            else -> {
                val product = LotteryProduct.entries.singleOrNull {
                    it.productId == record.productId
                } ?: return null
                val slot = product.drawSlots.singleOrNull() ?: return null
                DrawIdentity(
                    productId = record.productId,
                    drawId = record.drawId,
                    drawAt = record.drawDate.atTime(slot.windowStart)
                        .atZone(LOTOSITime.zoneId).toInstant(),
                    drawSlot = slot.slotId
                )
            }
        }
        return toCapture(
            record = record,
            identity = identity,
            retrievedAt = retrievedAt,
            sourceUrl = sourceUrl,
            requestedUrl = requestedUrl,
            httpStatusCode = httpStatusCode,
            responseHeaders = responseHeaders
        )
    }

    fun toCapture(
        record: Record,
        identity: DrawIdentity,
        retrievedAt: Instant,
        sourceUrl: String = urlFor(record.productId),
        requestedUrl: String = sourceUrl,
        httpStatusCode: Int = 200,
        responseHeaders: Map<String, String> = mapOf("content-type" to "application/x-ndjson")
    ): PrimarySourceCapture {
        require(identity.productId == record.productId)
        require(identity.officialDrawCode == DrawIdSequenceAuditor.canonicalDrawId(record.drawId)) {
            "VietVuDanh record does not match the official product-scoped mã kỳ."
        }
        require(identity.drawAt.atZone(com.lotosi.app.domain.LOTOSITime.zoneId).toLocalDate() == record.drawDate) {
            "VietVuDanh date metadata does not match the independently resolved draw date."
        }
        val boundIdentity = identity.copy(drawId = requireNotNull(identity.officialDrawCode))
        val digest = sha256(record.rawLine)
        return PrimarySourceCapture(
            observation = SourceObservation(
                source = PrimarySource.VIETVUDANH_GITHUB,
                identity = boundIdentity,
                normalizedResult = record.normalizedResult,
                retrievedAt = retrievedAt,
                parserVersion = "vietvudanh-ndjson-v1",
                sha256 = digest
            ),
            sourceUrl = sourceUrl,
            rawEvidence = record.rawLine,
            payload = record.payload,
            requestedUrl = requestedUrl,
            httpStatusCode = httpStatusCode,
            responseHeaders = responseHeaders.toMap(),
            visibleDrawIds = listOf(record.drawId)
        )
    }

    private fun parseNumberPayload(productId: String, value: Any?): LotteryResultPayload.NumberDraw {
        require(value is JSONArray) { "$productId result must be a JSON array." }
        val numbers = (0 until value.length()).map { index ->
            value.optInt(index, Int.MIN_VALUE).also {
                require(it != Int.MIN_VALUE) { "$productId result contains a non-integer value." }
            }
        }
        val mainCount = when (productId) {
            "MEGA_6_45", "POWER_6_55" -> 6
            "LOTTO_5_35" -> 5
            else -> error("Unsupported number product.")
        }
        require(numbers.size == mainCount || (productId == "POWER_6_55" && numbers.size == 7) ||
            (productId == "LOTTO_5_35" && numbers.size == 6)) {
            "$productId result has an invalid number of values."
        }
        val main = numbers.take(mainCount)
        val max = when (productId) {
            "MEGA_6_45" -> 45
            "POWER_6_55" -> 55
            else -> 35
        }
        require(main == main.sorted() && main.toSet().size == main.size && main.all { it in 1..max }) {
            "$productId main numbers must be unique, sorted and in range."
        }
        val special = if (numbers.size == mainCount + 1) numbers.last() else null
        if (special != null) {
            val specialMax = if (productId == "LOTTO_5_35") 12 else 55
            require(special in 1..specialMax) { "$productId special number is out of range." }
        }
        return LotteryResultPayload.NumberDraw(
            productId = productId,
            mainNumbers = main.map(Int::toString),
            specialNumber = special?.toString()
        )
    }

    private fun parseThreeDigitPayload(productId: String, value: Any?): LotteryResultPayload.ThreeDigitDraw {
        require(value is JSONObject) { "$productId result must be a prize-tier object." }
        val aliases = mapOf(
            "SPECIAL" to setOf("giải đặc biệt", "giai dac biet", "special"),
            "FIRST" to setOf("giải nhất", "giai nhat", "first"),
            "SECOND" to setOf("giải nhì", "giai nhi", "second"),
            "THIRD" to setOf("giải ba", "giai ba", "third")
        )
        val expectedCounts = mapOf("SPECIAL" to 2, "FIRST" to 4, "SECOND" to 6, "THIRD" to 8)
        val keys = value.keys().asSequence().map { it.trim().lowercase() }.toSet()
        require(keys.size == 4) { "$productId contains missing, duplicate or unknown prize groups." }
        val groups = aliases.mapValues { (canonical, names) ->
            val keysForGroup = value.keys().asSequence().filter { it.trim().lowercase() in names }.toList()
            require(keysForGroup.size == 1) { "$productId is missing prize group $canonical." }
            val array = value.optJSONArray(keysForGroup.single())
                ?: throw IllegalArgumentException("$productId prize group $canonical must be an array.")
            require(array.length() == expectedCounts.getValue(canonical)) {
                "$productId prize group $canonical has an invalid count."
            }
            (0 until array.length()).map { array.getString(it) }.also { lots ->
                require(lots.all { it.matches(Regex("[0-9]{3}")) }) {
                    "$productId prize group $canonical contains an invalid 3-digit lot."
                }
            }.sorted()
        }
        return LotteryResultPayload.ThreeDigitDraw(productId, groups)
    }

    private fun canonicalResult(payload: LotteryResultPayload): String = when (payload) {
        is LotteryResultPayload.NumberDraw -> payload.mainNumbers.joinToString(",") +
            (payload.specialNumber?.let { "|S:$it" } ?: "")
        is LotteryResultPayload.ThreeDigitDraw -> payload.prizeGroups.toSortedMap()
            .entries.joinToString("|") { (group, values) -> "$group:${values.joinToString(",")}" }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
