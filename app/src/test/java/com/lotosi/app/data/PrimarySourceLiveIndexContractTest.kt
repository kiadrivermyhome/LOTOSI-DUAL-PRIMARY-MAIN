package com.lotosi.app.data

import com.lotosi.app.domain.DatasetSnapshotScope
import com.lotosi.app.domain.LotteryResultPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * Regression contract extracted from the live XSKT product-index responses
 * captured on 2026-12-12 (PR #29 raw artifact 16603246961).
 *
 * The exact production-app User-Agent was used. The source-response SHA-256
 * values are recorded beside each fixture; only the first result card/table
 * is retained here, without altering its identifying DOM structure.
 */
class PrimarySourceLiveIndexContractTest {
    private val parser = PrimarySourceHtmlParser()
    private val retrievedAt = Instant.parse("2026-12-12T06:36:00Z")

    private data class IndexCase(
        val productId: String,
        val drawId: String,
        val drawAt: String,
        val drawSlot: String,
        val indexUrl: String,
        val expectedPayload: String,
        val html: String
    )

    private val cases = listOf(
        IndexCase(
            productId = "MEGA_6_45",
            drawId = "01600",
            drawAt = "2026-12-11T11:00:00Z",
            drawSlot = "EVENING",
            indexUrl = "https://xskt.com.vn/xsmega645/200-ngay",
            expectedPayload = "3,8,9,13,15,38",
            // Raw response SHA-256: 4aa5e3cdcf843005418ba10f93cf782739e410f44bd459daf593f49a9c9bedbe
            html = """
                <html><body><section id="center-content"><div class="box-kq-toanquoc"><h1>Xổ số Mega 6/45 200 ngày</h1></div><div class="box-ketqua">
                  <h2>1. <a href="/xsmega645">Xổ số Mega</a> <a href="/xsmega645/ngay-11-12">ngày 11/12</a> (Thứ Sáu)</h2>
                  <table class="result">
                    <tr><td class="kmt" colspan="2"><span>Kỳ mở thưởng:</span><a href="/xsmega645/ngay-11-12-2026"><b>#01600</b></a></td></tr>
                    <tr><td class="ketquatxt">Kết quả</td><td class="megaresult"><em>03 08 09 13 15 38</em></td></tr>
                  </table>
                </div></section>
                </body></html>
            """.trimIndent()
        ),
        IndexCase(
            productId = "POWER_6_55",
            drawId = "01435",
            drawAt = "2026-12-10T11:00:00Z",
            drawSlot = "EVENING",
            indexUrl = "https://xskt.com.vn/xspower/200-ngay",
            expectedPayload = "3,16,37,41,43,54|S:9",
            // Raw response SHA-256: 32fe8e441608b9696b3aaadfbbc2a7ee2d8c98ccf370aee9c39f9e639f139302
            html = """
                <html><body><section id="center-content"><div class="box-kq-toanquoc"><h1>Xổ số Power 6/55 200 ngày</h1></div><div class="box-ketqua">
                  <h2>1. <a href="/xspower">Xổ số Power</a> <a href="/xspower/ngay-10-12">ngày 10/12</a> (Thứ Năm)</h2>
                  <table class="result">
                    <tr><td class="kmt" colspan="2"><span>Kỳ mở thưởng:</span><a href="/xspower/ngay-10-12-2026"><b>#01435</b></a></td></tr>
                    <tr><td class="ketquatxt">Kết quả</td><td class="megaresult"><em>03 16 37 41 43 54</em></td></tr>
                    <tr class="jp2"><td>Số JP2</td><td class="megaresult">09</td></tr>
                  </table>
                </div></section>
                </body></html>
            """.trimIndent()
        ),
        IndexCase(
            productId = "MAX_3D",
            drawId = "01170",
            drawAt = "2026-12-11T11:00:00Z",
            drawSlot = "EVENING",
            indexUrl = "https://xskt.com.vn/xsmax3d/200-ngay",
            expectedPayload = "FIRST:548,564,679,799|SECOND:059,329,456,693,765,931|SPECIAL:387,772|THIRD:136,337,371,421,469,628,674,675",
            // Raw response SHA-256: be3f04c7b15817b8314d2e33c7ff103617ee9a2e6b1c148bfdfce8a499fbad73
            html = """
                <html><body><section id="center-content"><div class="box-kq-toanquoc"><h1>Xổ số Max 3D 200 ngày</h1></div><div class="box-ketqua">
                  <h2>1. <a href="/xsmax3d">Xổ số Max 3D</a> <a href="/xsmax3d/ngay-11-12">ngày 11/12</a> (Thứ Sáu)</h2>
                  <table class="max3d">
                    <tr><th>Max 3D</th><th class="kmt">Kỳ MT: <a href="/xsmax3d/ngay-11-12-2026"><b>#01170</b></a></th><th>MAX 3D+</th></tr>
                    <tr><td class="name">Giải nhất</td><td><b>772 387</b></td><td></td></tr>
                    <tr><td class="name">Giải nhì</td><td><b>548 679</b><br/><b>564 799</b></td><td></td></tr>
                    <tr><td class="name">Giải ba</td><td><b>456 765</b><br/><b>693 059</b><br/><b>931 329</b></td><td></td></tr>
                    <tr><td class="name">Giải tư (KK)</td><td><b>337 371</b><br/><b>421 675</b><br/><b>628 674</b><br/><b>469 136</b></td><td></td></tr>
                  </table>
                </div></section>
                </body></html>
            """.trimIndent()
        ),
        IndexCase(
            productId = "MAX_3D_PRO",
            drawId = "00816",
            drawAt = "2026-12-10T11:00:00Z",
            drawSlot = "EVENING",
            indexUrl = "https://xskt.com.vn/xsmax3dpro/200-ngay",
            expectedPayload = "FIRST:391,438,497,779|SECOND:291,620,740,777,910,978|SPECIAL:287,378|THIRD:060,119,489,716,766,810,851,918",
            // Raw response SHA-256: cccdd7b62ac8fc30e75b39b50faa59e1f0e6c050bdd6422cfe7528c1d8a3cf2c
            html = """
                <html><body><section id="center-content"><div class="box-kq-toanquoc"><h1>Xổ số Max 3D Pro 200 ngày</h1></div><div class="box-ketqua">
                  <h2>1. <a href="/xsmax3dpro">Xổ số Max 3D Pro</a> <a href="/xsmax3dpro/ngay-10-12">ngày 10/12</a> (Thứ Năm)</h2>
                  <table class="max3d">
                    <tr><th>Giải</th><th class="kmt">Kỳ MT: <a href="/xsmax3dpro/ngay-10-12-2026"><b>#00816</b></a></th><th>Trúng giải</th></tr>
                    <tr><td class="name">Giải ĐB</td><td><b class="red">378 287</b></td><td class="name">0</td></tr>
                    <tr><td class="name">G. phụ ĐB</td><td><b class="red">287 378</b></td><td class="name">1</td></tr>
                    <tr><td class="name">Giải nhất</td><td><b>497 391</b><br/><b>438 779</b></td><td class="name">0</td></tr>
                    <tr><td class="name">Giải nhì</td><td><b>740 777</b><br/><b>910 620</b><br/><b>978 291</b></td><td class="name">2</td></tr>
                    <tr><td class="name">Giải ba</td><td><b>851 119</b><br/><b>918 060</b><br/><b>766 716</b><br/><b>810 489</b></td><td class="name">7</td></tr>
                  </table>
                </div></section>
                </body></html>
            """.trimIndent()
        ),
        IndexCase(
            productId = "LOTTO_5_35",
            drawId = "01063",
            drawAt = "2026-12-12T06:00:00Z",
            drawSlot = "DAY_13",
            indexUrl = "https://xskt.com.vn/xslotto-5-35/200-ngay",
            expectedPayload = "7,17,20,27,34|S:3",
            // Raw response SHA-256: ea0f7365b3fa445eaef9b254835079ec2536e6e32428bed4d11646af807b50e0
            html = """
                <html><body><section id="center-content"><div class="box-kq-toanquoc"><h1>Xổ số Lotto 5/35 200 ngày</h1></div><div class="box-ketqua">
                  <h2>1. <a href="/xslotto-5-35">Xổ số Lotto 5/35</a> <a href="/xslotto-5-35/ngay-12-12">ngày 12/12</a> (Thứ Bảy)</h2>
                  <table class="result">
                    <tr><td class="kmt" colspan="2"><span>Kỳ mở thưởng:</span><a href="/xslotto-13h/ngay-12-12-2026"><b>#01063 (13h)</b></a></td></tr>
                    <tr><td class="ketquatxt">Kết quả</td><td class="megaresult"><em>07 17 20 27 34 <span>03</span></em></td></tr>
                  </table>
                </div></section>
                </body></html>
            """.trimIndent()
        )
    )

    @Test
    fun liveXsktIndexCardsResolveProductDrawIdFullDateSlotAndPayload() {
        assertEquals(5, cases.size)
        cases.forEach { item ->
            val result = parser.parseDiscovery(
                source = PrimarySource.XSKT_COM_VN,
                query = PrimarySourceDiscoveryQuery(
                    productId = item.productId,
                    localDate = null,
                    drawSlot = item.drawSlot
                ),
                sourceUrl = item.indexUrl,
                rawEvidence = item.html.toByteArray(Charsets.UTF_8),
                retrievedAt = retrievedAt
            )
            assertTrue(
                "XSKT live index ${item.productId}/${item.drawSlot}: $result",
                result is SourceFetchResult.Found
            )
            val capture = (result as SourceFetchResult.Found).capture
            assertEquals(item.productId, capture.observation.identity.productId)
            assertEquals(item.drawId, capture.observation.identity.drawId)
            assertEquals(Instant.parse(item.drawAt), capture.observation.identity.drawAt)
            assertEquals(item.drawSlot, capture.observation.identity.drawSlot)
            assertEquals(item.expectedPayload, capture.observation.normalizedResult)
        }
    }

    @Test
    fun liveXsktLottoIndexKeepsDayAndNightSlotsSeparate() {
        val html = """
            <html><body><section id="center-content">
              <div class="box-kq-toanquoc"><h1>Xổ số Lotto 5/35 200 ngày</h1></div>
              <div class="box-ketqua">
                <h2>1. Xổ số Lotto 5/35 ngày 12/12 (Thứ Bảy)</h2>
                <table class="result">
                  <tr><td class="kmt"><span>Kỳ mở thưởng:</span><a href="/xslotto-13h/ngay-12-12-2026"><b>#01063 (13h)</b></a></td></tr>
                  <tr><td class="megaresult"><em>07 17 20 27 34 <span>03</span></em></td></tr>
                </table>
              </div>
              <div class="box-ketqua">
                <h2>2. Xổ số Lotto Vietlott ngày 11/12 (Thứ Sáu)</h2>
                <table class="result">
                  <tr><td class="kmt"><span>Kỳ mở thưởng:</span><a href="/xslotto-21h/ngay-11-12-2026"><b>#01062 (21h)</b></a></td></tr>
                  <tr><td class="megaresult"><em>02 03 06 16 26 <span>11</span></em></td></tr>
                </table>
              </div>
            </section></body></html>
        """.trimIndent()
        val expectations = listOf(
            Triple("DAY_13", "01063", "2026-12-12T06:00:00Z"),
            Triple("NIGHT_21", "01062", "2026-12-11T14:00:00Z")
        )
        expectations.forEach { (slot, drawId, drawAt) ->
            val result = parser.parseDiscovery(
                source = PrimarySource.XSKT_COM_VN,
                query = PrimarySourceDiscoveryQuery(
                    productId = "LOTTO_5_35",
                    localDate = null,
                    drawSlot = slot
                ),
                sourceUrl = "https://xskt.com.vn/xslotto-5-35/200-ngay",
                rawEvidence = html.toByteArray(Charsets.UTF_8),
                retrievedAt = retrievedAt
            )
            assertTrue("XSKT Lotto index $slot: $result", result is SourceFetchResult.Found)
            val capture = (result as SourceFetchResult.Found).capture
            assertEquals(drawId, capture.observation.identity.drawId)
            assertEquals(Instant.parse(drawAt), capture.observation.identity.drawAt)
            assertEquals(slot, capture.observation.identity.drawSlot)
        }
    }

    @Test
    fun lottoAllSessionsSelectsHighestNaturalDrawIdAndRetainsBothSlots() {
        val html = """
            <html><body><section id="center-content">
              <div class="box-kq-toanquoc"><h1>Xổ số Lotto 5/35 200 ngày</h1></div>
              <div class="box-ketqua">
                <h2>1. Xổ số Lotto 5/35 ngày 12/12 (Thứ Bảy)</h2>
                <table class="result">
                  <tr><td class="kmt"><span>Kỳ mở thưởng:</span><a href="/xslotto-13h/ngay-12-12-2026"><b>#01063 (13h)</b></a></td></tr>
                  <tr><td class="megaresult"><em>07 17 20 27 34 <span>03</span></em></td></tr>
                </table>
              </div>
              <div class="box-ketqua">
                <h2>2. Xổ số Lotto Vietlott ngày 11/12 (Thứ Sáu)</h2>
                <table class="result">
                  <tr><td class="kmt"><span>Kỳ mở thưởng:</span><a href="/xslotto-21h/ngay-11-12-2026"><b>#01062 (21h)</b></a></td></tr>
                  <tr><td class="megaresult"><em>02 03 06 16 26 <span>11</span></em></td></tr>
                </table>
              </div>
            </section></body></html>
        """.trimIndent()
        val bytes = html.toByteArray(Charsets.UTF_8)
        val sourceUrl = "https://xskt.com.vn/xslotto-5-35/200-ngay"

        val latest = parser.parseDiscovery(
            source = PrimarySource.XSKT_COM_VN,
            query = PrimarySourceDiscoveryQuery(
                productId = "LOTTO_5_35",
                localDate = null,
                drawSlot = DatasetSnapshotScope.ALL_SESSIONS
            ),
            sourceUrl = sourceUrl,
            rawEvidence = bytes,
            retrievedAt = retrievedAt
        )
        assertTrue(latest is SourceFetchResult.Found)
        val selected = (latest as SourceFetchResult.Found).capture
        assertEquals("01063", selected.observation.identity.drawId)
        assertEquals("DAY_13", selected.observation.identity.drawSlot)
        assertEquals("7,17,20,27,34|S:3", selected.observation.normalizedResult)

        val batch = parser.parseDiscoveryBatchWithReport(
            source = PrimarySource.XSKT_COM_VN,
            query = PrimarySourceDiscoveryQuery(
                productId = "LOTTO_5_35",
                localDate = null,
                drawSlot = DatasetSnapshotScope.ALL_SESSIONS
            ),
            sourceUrl = sourceUrl,
            rawEvidence = bytes,
            retrievedAt = retrievedAt
        )
        assertEquals(2, batch.captures.size)
        assertEquals(0, batch.rejectedCandidateCount)
        assertEquals(
            setOf("01063" to "DAY_13", "01062" to "NIGHT_21"),
            batch.captures.map {
                it.observation.identity.drawId to it.observation.identity.drawSlot
            }.toSet()
        )
    }

    @Test
    fun xsktIndexDoesNotInferMissingYearWhenIssueLinkIsAbsentOrUntrusted() {
        val mega = cases.first()
        val trustedHref = "/xsmega645/ngay-11-12-2026"
        val untrusted = mega.html.replace(
            trustedHref,
            "https://attacker.example/ngay-11-12-2026"
        )
        val missing = mega.html.replace(
            "href=\"$trustedHref\"",
            ""
        )
        listOf(untrusted, missing).forEach { html ->
            val result = parser.parseDiscovery(
                source = PrimarySource.XSKT_COM_VN,
                query = PrimarySourceDiscoveryQuery(
                    productId = mega.productId,
                    localDate = null,
                    drawSlot = mega.drawSlot
                ),
                sourceUrl = mega.indexUrl,
                rawEvidence = html.toByteArray(Charsets.UTF_8),
                retrievedAt = retrievedAt
            )
            assertTrue(
                "An absent or untrusted date link must fail closed: $result",
                result is SourceFetchResult.Invalid
            )
        }
    }

    @Test
    fun liveXsktIndexHeadingCannotBeUsedForAnotherProduct() {
        val mega = cases.first()
        val result = parser.parseDiscovery(
            source = PrimarySource.XSKT_COM_VN,
            query = PrimarySourceDiscoveryQuery(
                productId = "POWER_6_55",
                localDate = null,
                drawSlot = "EVENING"
            ),
            sourceUrl = mega.indexUrl,
            rawEvidence = mega.html.toByteArray(Charsets.UTF_8),
            retrievedAt = retrievedAt
        )
        assertTrue(result is SourceFetchResult.Invalid)
    }

    @Test
    fun liveXsktIndexRejectsDuplicateDrawIdWithDifferentIssueDatesAndPayloads() {
        // Exact conflicting card identity observed in the raw 2026-12-12 capture:
        // artifact 16613540768, XSKT Mega index response SHA-256:
        // 4aa5e3cdcf843005418ba10f93cf782739e410f44bd459daf593f49a9c9bedbe.
        // This excerpt is a read-only test input; provider data is not rewritten.
        val html = """
            <html><body><section id="center-content">
              <div class="box-kq-toanquoc"><h1>Xổ số Mega 6/45 200 ngày</h1></div>
              <div class="box-ketqua">
                <h2>1. Xổ số Mega ngày 11/12 (Thứ Sáu)</h2>
                <table class="result">
                  <tr><td class="kmt"><span>Kỳ mở thưởng:</span><a href="/xsmega645/ngay-11-12-2026"><b>#01600</b></a></td></tr>
                  <tr><td class="megaresult"><em>03 08 09 13 15 38</em></td></tr>
                </table>
              </div>
              <div class="box-ketqua">
                <h2>2. XS Mega ngày 09/12 (Thứ Tư)</h2>
                <table class="result">
                  <tr><td class="kmt"><span>Kỳ mở thưởng:</span><a href="/xsmega645/ngay-9-12-2026"><b>#01600</b></a></td></tr>
                  <tr><td class="megaresult"><em>20 22 30 33 34 44</em></td></tr>
                </table>
              </div>
            </section></body></html>
        """.trimIndent()

        val result = parser.parseDiscovery(
            source = PrimarySource.XSKT_COM_VN,
            query = PrimarySourceDiscoveryQuery(
                productId = "MEGA_6_45",
                localDate = null,
                drawSlot = "EVENING"
            ),
            sourceUrl = "https://xskt.com.vn/xsmega645/200-ngay",
            rawEvidence = html.toByteArray(Charsets.UTF_8),
            retrievedAt = retrievedAt
        )

        assertTrue(
            "Conflicting duplicate provider Draw ID must fail closed: $result",
            result is SourceFetchResult.Invalid
        )
    }

    @Test
    fun bulkIndexBatchPreservesAmbiguousDrawIdsForCoordinatorAudit() {
        // XSKT has two different cards claiming #01600. RAW batch parsing
        // preserves both observations; the coordinator later excludes this
        // conflicting numeric ID before Canonical admission.
        val html = """
            <html><body><section id="center-content">
              <div class="box-kq-toanquoc"><h1>Xổ số Mega 6/45 200 ngày</h1></div>
              <div class="box-ketqua">
                <h2>1. Xổ số Mega ngày 11/12 (Thứ Sáu)</h2>
                <table class="result">
                  <tr><td class="kmt"><a href="/xsmega645/ngay-11-12-2026"><b>#01600</b></a></td></tr>
                  <tr><td class="megaresult"><em>03 08 09 13 15 38</em></td></tr>
                </table>
              </div>
              <div class="box-ketqua">
                <h2>2. Xổ số Mega ngày 09/12 (Thứ Tư)</h2>
                <table class="result">
                  <tr><td class="kmt"><a href="/xsmega645/ngay-09-12-2026"><b>#01600</b></a></td></tr>
                  <tr><td class="megaresult"><em>20 22 30 33 34 44</em></td></tr>
                </table>
              </div>
              <div class="box-ketqua">
                <h2>3. Xổ số Mega ngày 07/12 (Thứ Hai)</h2>
                <table class="result">
                  <tr><td class="kmt"><a href="/xsmega645/ngay-07-12-2026"><b>#01599</b></a></td></tr>
                  <tr><td class="megaresult"><em>01 04 10 18 31 42</em></td></tr>
                </table>
              </div>
            </section></body></html>
        """.trimIndent()

        val captures = parser.parseDiscoveryBatch(
            source = PrimarySource.XSKT_COM_VN,
            query = PrimarySourceDiscoveryQuery(
                productId = "MEGA_6_45",
                localDate = null,
                drawSlot = "EVENING"
            ),
            sourceUrl = "https://xskt.com.vn/xsmega645/200-ngay",
            rawEvidence = html.toByteArray(Charsets.UTF_8),
            retrievedAt = Instant.parse("2026-12-12T06:36:00Z"),
            requestedUrl = "https://xskt.com.vn/xsmega645/200-ngay",
            httpStatusCode = 200,
            responseHeaders = mapOf("age" to "0")
        )

        assertEquals(3, captures.size)
        assertEquals(2, captures.count { it.observation.identity.drawId == "01600" })
        assertEquals(1, captures.count { it.observation.identity.drawId == "01599" })
        assertEquals(
            2,
            captures.filter { it.observation.identity.drawId == "01600" }
                .map { it.observation.identity.drawAt }.distinct().size
        )
        assertEquals(
            "2026-12-07T11:00:00Z",
            captures.single { it.observation.identity.drawId == "01599" }
                .observation.identity.drawAt.toString()
        )
    }

}
