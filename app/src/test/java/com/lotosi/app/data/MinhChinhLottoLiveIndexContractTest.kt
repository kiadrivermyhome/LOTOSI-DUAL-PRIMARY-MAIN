package com.lotosi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * Minh Chính Lotto 5/35 live-index regression.
 *
 * The 13:00 DOM fragment is extracted from the owner-supplied raw HTML capture
 * (full-response SHA-256:
 * b805ebdde72a4f41848be7c29af8ff88811f98d9edf70be08de0aa9b9231be2c).
 *
 * The 21:00 values (#1070, 05 07 26 28 35 + 02) are independently visible in
 * the owner's screenshot and the current live page's extracted result block.
 * Its test markup uses the same provider DOM contract as the supplied 13:00
 * raw capture. It is a parser contract test, not a replacement raw evidence
 * capture and must not be inserted into Canonical History.
 */
class MinhChinhLottoLiveIndexContractTest {
    private val parser = PrimarySourceHtmlParser()
    private val indexUrl =
        "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-lotto-535.html"
    private val retrievedAt = Instant.parse("2026-12-15T14:30:00Z")

    private fun liveIndexHtml(
        drawId: String,
        time: String,
        numbers: List<String>,
        special: String
    ): String {
        require(numbers.size == 5)
        return """
            <html><head><title>Lotto 5/35 - Trực tiếp Vietlott Lotto 5/35 hôm nay</title></head>
            <body>
              <div class="boxketqua_vl box_tructiep_vietlott_10">
                <div class="title">Kết quả Lotto 5/35</div>
                <div class="content_vl">
                  <div class="ngay">
                    Kết quả QSMT kỳ
                    <a href="/xs-lotto-535-ket-qua-lotto-535-ngay-15-12-2026.html"
                       title="Kết quả xổ số Lotto 5/35 ngày 15/12/2026 - Lúc $time">#$drawId</a>
                    ngày
                    <a href="/xs-lotto-535-ket-qua-lotto-535-ngay-15-12-2026.html"
                       title="Kết quả xổ số Lotto 5/35 ngày 15/12/2026 - Lúc $time">15/12/2026</a>
                    - Lúc $time
                  </div>
                  <div class="box_ketqua">
                    <span class="ball ball_lotto" id="lotto535_G1">${numbers[0]}</span>
                    <span class="ball ball_lotto" id="lotto535_G2">${numbers[1]}</span>
                    <span class="ball ball_lotto" id="lotto535_G3">${numbers[2]}</span>
                    <span class="ball ball_lotto" id="lotto535_G4">${numbers[3]}</span>
                    <span class="ball ball_lotto" id="lotto535_G5">${numbers[4]}</span>
                    <span class="ball ball_lotto_2" id="lotto535_G6">$special</span>
                  </div>
                </div>
              </div>
            </body></html>
        """.trimIndent()
    }

    private fun parse(
        html: String,
        slot: String,
        drawId: String
    ): SourceFetchResult = parser.parseDiscovery(
        source = PrimarySource.MINH_CHINH,
        query = PrimarySourceDiscoveryQuery(
            productId = "LOTTO_5_35",
            localDate = null,
            drawSlot = slot,
            targetDrawId = drawId
        ),
        sourceUrl = indexUrl,
        rawEvidence = html.toByteArray(Charsets.UTF_8),
        retrievedAt = retrievedAt,
        requestedUrl = indexUrl,
        httpStatusCode = 200,
        responseHeaders = mapOf("content-type" to "text/html")
    )

    @Test
    fun suppliedMinhChinhLottoDayResultUsesNaturalDrawIdAndExactPayload() {
        val html = liveIndexHtml(
            drawId = "1069",
            time = "13:00",
            numbers = listOf("01", "05", "10", "14", "35"),
            special = "09"
        )
        val result = parse(html, "DAY_13", "01069")
        assertTrue("Expected exact 13:00 Minh Chính result, got $result", result is SourceFetchResult.Found)
        val capture = (result as SourceFetchResult.Found).capture
        assertEquals("MINH_CHINH", capture.observation.source.name)
        assertEquals("LOTTO_5_35", capture.observation.identity.productId)
        assertEquals("01069", capture.observation.identity.drawId)
        assertEquals("DAY_13", capture.observation.identity.drawSlot)
        assertEquals(Instant.parse("2026-12-15T06:00:00Z"), capture.observation.identity.drawAt)
        assertEquals("1,5,10,14,35|S:9", capture.observation.normalizedResult)
    }

    @Test
    fun ownerScreenshotAndLivePageNightResultParseAsDraw1070() {
        val html = liveIndexHtml(
            drawId = "1070",
            time = "21:00",
            numbers = listOf("05", "07", "26", "28", "35"),
            special = "02"
        )
        val result = parse(html, "NIGHT_21", "01070")
        assertTrue("Expected exact 21:00 Minh Chính result, got $result", result is SourceFetchResult.Found)
        val capture = (result as SourceFetchResult.Found).capture
        assertEquals("01070", capture.observation.identity.drawId)
        assertEquals("NIGHT_21", capture.observation.identity.drawSlot)
        assertEquals(Instant.parse("2026-12-15T14:00:00Z"), capture.observation.identity.drawAt)
        assertEquals("5,7,26,28,35|S:2", capture.observation.normalizedResult)
        assertEquals("MINH_CHINH", capture.observation.source.name)
    }

    @Test
    fun http200AccessGateIsNotAResultOrNotPublishedEvidence() {
        val blocked = """
            <html><head><title>Security verification</title></head>
            <body><div id="challenge">Access denied. Please verify your browser.</div></body></html>
        """.trimIndent()
        val result = parser.parseDiscovery(
            source = PrimarySource.MINH_CHINH,
            query = PrimarySourceDiscoveryQuery(
                productId = "LOTTO_5_35",
                localDate = null,
                drawSlot = "NIGHT_21"
            ),
            sourceUrl = indexUrl,
            rawEvidence = blocked.toByteArray(Charsets.UTF_8),
            retrievedAt = retrievedAt,
            requestedUrl = indexUrl,
            httpStatusCode = 200
        )
        assertTrue("HTTP 200 access page must fail parsing: $result", result is SourceFetchResult.Invalid)
    }
}
