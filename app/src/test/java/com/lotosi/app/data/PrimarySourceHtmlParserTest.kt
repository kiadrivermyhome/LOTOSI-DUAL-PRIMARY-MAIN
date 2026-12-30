package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LotteryResultPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class PrimarySourceHtmlParserTest {
    private val parser = PrimarySourceHtmlParser()
    private val retrievedAt = Instant.parse("2026-12-04T12:00:00Z")

    // Representative DOM fragments extracted from the immutable 47-response
    // capture artifact; draw IDs and result values are from the captured pages.
    private val xsktFixture = """
        <html><head><title>Kết quả xổ số ngày 27/11/2026</title></head><body>
        <div class="box-ketqua">XS Mega 6/45 ngày 27-11-2026 Kỳ mở thưởng: #01594
          <table class="result">
            <tr><td class="kmt">Kỳ mở thưởng: <b>#01594</b></td></tr>
            <tr><td>Kết quả</td><td class="megaresult"><em>05 23 27 35 38 45</em></td></tr>
          </table>
        </div>
        <div class="box-ketqua">XS Max 3D ngày 27-11-2026 Kỳ MT: #01164
          <table class="max3d">
            <tr><th>Max 3D</th><th class="kmt">Kỳ MT: <a href="/xsmax3d/ngay-27-11-2026"><b>#01164</b></a></th><th>MAX 3D+</th></tr>
            <tr><td class="name">Giải nhất</td><td><b>953 827</b></td><td></td></tr>
            <tr><td class="name">Giải nhì</td><td><b>542 998</b><br/><b>298 445</b></td><td></td></tr>
            <tr><td class="name">Giải ba</td><td><b>093 139</b><br/><b>176 007</b><br/><b>526 207</b></td><td></td></tr>
            <tr><td class="name">Giải tư (KK)</td><td><b>844 276</b><br/><b>560 733</b><br/><b>151 658</b><br/><b>378 189</b></td><td></td></tr>
            <tr><td colspan="2"><p>Max 3D+: Trùng khớp 2 bộ số</p></td><td></td></tr>
          </table>
        </div>
        <div class="box-ketqua">XS power 6/55 ngày 28-11-2026 Kỳ mở thưởng: #01430
          <table class="result">
            <tr><td class="kmt">Kỳ mở thưởng: <b>#01430</b></td></tr>
            <tr><td>Kết quả</td><td class="megaresult"><em>04 27 37 39 42 49</em></td></tr>
            <tr class="jp2"><td>Số JP2</td><td class="megaresult">23</td></tr>
          </table>
        </div>
        <div class="box-ketqua">XS Max 3D Pro ngày 28-11-2026 Kỳ MT: #00811
          <table class="max3d">
            <tr><th>Giải</th><th class="kmt">Kỳ MT: <a href="/xsmax3dpro/ngay-28-11-2026"><b>#00811</b></a></th><th>Trúng giải</th></tr>
            <tr><td class="name">Giải ĐB</td><td><b class="red">649 414</b></td><td class="name">Trúng giải</td></tr>
            <tr><td class="name">G. phụ ĐB</td><td><b>414 649</b></td><td><em>0</em></td></tr>
            <tr><td class="name">Giải nhất</td><td><b>160 460</b><br/><b>803 900</b></td><td><em>4</em></td></tr>
            <tr><td class="name">Giải nhì</td><td><b>983 924</b><br/><b>526 972</b><br/><b>506 430</b></td><td><em>3</em></td></tr>
            <tr><td class="name">Giải ba</td><td><b>053 828</b><br/><b>131 237</b><br/><b>579 878</b><br/><b>621 236</b></td><td><em>6</em></td></tr>
          </table>
        </div>
        <section><h1>Kết quả xổ số Lotto 5/35 13h ngày 27/11/2026</h1>
          <table class="result"><tr><td class="kmt">Kỳ mở thưởng: <b>#01033 (13h)</b></td></tr>
          <tr><td class="megaresult"><em>03 12 18 28 33 <span>07</span></em></td></tr></table>
        </section>
        <section><h1>Kết quả xổ số Lotto 5/35 21h ngày 27/11/2026</h1>
          <table class="result"><tr><td class="kmt">Kỳ mở thưởng: <b>#01034 (21h)</b></td></tr>
          <tr><td class="megaresult"><em>02 13 23 32 33 <span>08</span></em></td></tr></table>
        </section>
        </body></html>
    """.trimIndent()

    private val minhChinhFixture = """
        <html><body>
        <section><div class="title">Kết quả Mega 6/45</div><div class="content_vl">
          <div class="ngay">Kết quả QSMT kỳ #1594 ngày 27/11/2026</div>
          <div class="box_ketqua"><span class="ball ball_mega">05</span><span class="ball ball_mega">23</span><span class="ball ball_mega">27</span><span class="ball ball_mega">35</span><span class="ball ball_mega">38</span><span class="ball ball_mega">45</span></div>
        </div></section>
        <section><div class="title">Kết quả Max 3D</div><div class="content_vl">
          <div class="ngay">Kết quả QSMT kỳ #1164 ngày 27/11/2026</div>
          <table class="table_max3d"><tbody>
            <tr><td>Đặc biệt 1Tr: 46</td><td class="max3d_number"><div>953</div><div>827</div></td><td>0</td></tr>
            <tr><td>Giải nhất 350K: 94</td><td class="max3d_number"><div>542</div><div>998</div><div>298</div><div>445</div></td><td>0</td></tr>
            <tr><td>Giải nhì 210K: 160</td><td class="max3d_number"><div>093</div><div>139</div><div>176</div><div>007</div><div>526</div><div>207</div></td><td>0</td></tr>
            <tr><td>Giải ba 100K: 290</td><td class="max3d_number"><div>844</div><div>276</div><div>560</div><div>733</div><div>151</div><div>658</div><div>378</div><div>189</div></td><td>0</td></tr>
            <tr><td>Trùng 2 bộ số bất kỳ</td><td>Giải tư 1Tr: 18</td></tr>
          </tbody></table>
        </div></section>
        <section><div class="title">Kết quả Lotto 5/35</div><div class="content_vl">
          <div class="ngay">Kết quả QSMT kỳ #1033 ngày 27/11/2026 - Lúc 13:00</div>
          <div class="box_ketqua"><span class="ball ball_lotto">03</span><span class="ball ball_lotto">12</span><span class="ball ball_lotto">18</span><span class="ball ball_lotto">28</span><span class="ball ball_lotto">33</span><span class="ball ball_lotto_2">07</span></div>
        </div></section>
        <section><div class="title">Kết quả Lotto 5/35</div><div class="content_vl">
          <div class="ngay">Kết quả QSMT kỳ #1034 ngày 27/11/2026 - Lúc 21:00</div>
          <div class="box_ketqua"><span class="ball ball_lotto">02</span><span class="ball ball_lotto">13</span><span class="ball ball_lotto">23</span><span class="ball ball_lotto">32</span><span class="ball ball_lotto">33</span><span class="ball ball_lotto_2">08</span></div>
        </div></section>
        <section><div class="title">Kết quả Power 6/55</div><div class="content_vl">
          <div class="ngay">Kết quả QSMT kỳ #1430 ngày 28/11/2026</div>
          <div class="box_ketqua"><span class="ball ball_power">04</span><span class="ball ball_power">27</span><span class="ball ball_power">37</span><span class="ball ball_power">39</span><span class="ball ball_power">42</span><span class="ball ball_power">49</span><span class="ball ball_power2">23</span></div>
        </div></section>
        <section><div class="title">Kết quả Max3D Pro</div><div class="content_vl">
          <div class="ngay">Kết quả QSMT kỳ #811 ngày 28/11/2026</div>
          <table class="table_max3d"><tbody>
            <tr><td><strong>Đặc biệt</strong></td><td class="max3d_number"><div>649</div><div>414</div></td><td><strong>2 Tỷ</strong></td><td>0</td></tr>
            <tr><td><strong>Giải nhất</strong></td><td class="max3d_number"><div>160</div><div>460</div><div>803</div><div>900</div></td><td><strong>30Tr</strong></td><td>4</td></tr>
            <tr><td><strong>Giải nhì</strong></td><td class="max3d_number"><div>983</div><div>924</div><div>526</div><div>972</div><div>506</div><div>430</div></td><td><strong>10Tr</strong></td><td>3</td></tr>
            <tr><td><strong>Giải ba</strong></td><td class="max3d_number"><div>053</div><div>828</div><div>131</div><div>237</div><div>579</div><div>878</div><div>621</div><div>236</div></td><td><strong>4Tr</strong></td><td>6</td></tr>
            <tr><td><strong>ĐB Phụ</strong></td><td><span class="noteGiai">Trùng 02 bộ số giải Đặc biệt ngược thứ tự quay</span></td><td>400Tr</td><td>0</td></tr>
          </tbody></table>
        </div></section>
        </body></html>
    """.trimIndent()

    private val minhNgocFixture = """
        <html><body>
        <article class="vk vk-niemyet vkt-mega">
          <p>Xổ số Mega 6/45 Mở thưởng 18 giờ, thứ sáu ngày 27/11/2026 Kỳ vé #01594</p>
          <div class="vk-so"><p>Bộ số trúng thưởng</p><ul class="vk-bong"><li>05</li><li>23</li><li>27</li><li>35</li><li>38</li><li>45</li></ul></div>
        </article>
        <article class="vk vk-niemyet vkt-power">
          <p>Xổ số Power 6/55 Mở thưởng 18 giờ, thứ bảy ngày 28/11/2026 Kỳ vé #01430 Bộ số trúng thưởng, số cuối là số đặc biệt</p>
          <div class="vk-so"><ul class="vk-bong"><li>04</li><li>27</li><li>37</li><li>39</li><li>42</li><li>49</li><li class="db">23</li></ul></div>
        </article>
        <article class="vk vk-niemyet vkt-lotto">
          <p>Xổ số Lotto 5/35 Mở thưởng 13 giờ, thứ sáu ngày 27/11/2026 Kỳ vé #01033</p>
          <div class="vk-so"><ul class="vk-bong"><li>03</li><li>12</li><li>18</li><li>28</li><li>33</li><li class="db">07</li></ul></div>
        </article>
        <article class="vk vk-niemyet vkt-lotto">
          <p>Xổ số Lotto 5/35 Mở thưởng 21 giờ, thứ sáu ngày 27/11/2026 Kỳ vé #01034</p>
          <div class="vk-so"><ul class="vk-bong"><li>02</li><li>13</li><li>23</li><li>32</li><li>33</li><li class="db">08</li></ul></div>
        </article>
        <article class="vk vk-niemyet vkt-max3d">
          <p>Xổ số Max 3D Mở thưởng 18 giờ, thứ sáu ngày 27/11/2026 Kỳ vé #01164 Bộ số trúng thưởng theo giải</p>
          <table class="vk-bo"><tbody>
            <tr class="db"><th>Giải Đặc biệt</th><td><span>953</span><span>827</span></td></tr>
            <tr><th>Giải Nhất</th><td><span>542</span><span>998</span><span>298</span><span>445</span></td></tr>
            <tr><th>Giải Nhì</th><td><span>093</span><span>139</span><span>176</span><span>007</span><span>526</span><span>207</span></td></tr>
            <tr><th>Giải Ba</th><td><span>844</span><span>276</span><span>560</span><span>733</span><span>151</span><span>658</span><span>378</span><span>189</span></td></tr>
          </tbody></table>
        </article>
        <article class="vk vk-niemyet vkt-max3dpro">
          <p>Xổ số Max 3D Pro Mở thưởng 18 giờ, thứ bảy ngày 28/11/2026 Kỳ vé #00811</p>
          <table class="vk-bo"><tbody>
            <tr class="db"><th>Giải Đặc biệt</th><td><span>649</span><span>414</span></td></tr>
            <tr><th>Giải Nhất</th><td><span>160</span><span>460</span><span>803</span><span>900</span></td></tr>
            <tr><th>Giải Nhì</th><td><span>983</span><span>924</span><span>526</span><span>972</span><span>506</span><span>430</span></td></tr>
            <tr><th>Giải Ba</th><td><span>053</span><span>828</span><span>131</span><span>237</span><span>579</span><span>878</span><span>621</span><span>236</span></td></tr>
          </tbody></table>
        </article>
        </body></html>
    """.trimIndent()

    private val cases = listOf(
        Case("MEGA_6_45", "01594", "2026-11-27T11:00:00Z", "EVENING"),
        Case("POWER_6_55", "01430", "2026-11-28T11:00:00Z", "EVENING"),
        Case("LOTTO_5_35", "01033", "2026-11-27T06:00:00Z", "DAY_13"),
        Case("LOTTO_5_35", "01034", "2026-11-27T14:00:00Z", "NIGHT_21"),
        Case("MAX_3D", "01164", "2026-11-27T11:00:00Z", "EVENING"),
        Case("MAX_3D_PRO", "00811", "2026-11-28T11:00:00Z", "EVENING")
    )

    @Test fun bulkIndexParserParsesEveryVisibleDrawForEachProductAndLottoSession() {
        val fixtures = mapOf(
            PrimarySource.XSKT_COM_VN to xsktFixture,
            PrimarySource.MINH_CHINH to minhChinhFixture,
            PrimarySource.MINH_NGOC_NET_VN to minhNgocFixture
        )
        val expectedCounts = mapOf(
            "MEGA_6_45" to 1,
            "POWER_6_55" to 1,
            "MAX_3D" to 1,
            "MAX_3D_PRO" to 1,
            "LOTTO_5_35" to 2
        )
        fixtures.forEach { (source, html) ->
            expectedCounts.forEach { (productId, expectedCount) ->
                val query = PrimarySourceDiscoveryQuery(
                    productId = productId,
                    localDate = null,
                    drawSlot = if (productId == "LOTTO_5_35") {
                        com.lotosi.app.domain.DatasetSnapshotScope.ALL_SESSIONS
                    } else {
                        "EVENING"
                    }
                )
                val captures = parser.parseDiscoveryBatch(
                    source = source,
                    query = query,
                    sourceUrl = sourceUrl(source),
                    rawEvidence = html.toByteArray(Charsets.UTF_8),
                    retrievedAt = retrievedAt
                )
                assertEquals("$source/$productId candidate count", expectedCount, captures.size)
                assertEquals(1, captures.map { it.observation.sha256 }.distinct().size)
                assertTrue(captures.all { it.observation.source == source })
            }
        }
    }

    @Test
    fun batchParserPreservesDuplicateNaturalDrawIdsForCoordinatorAudit() {
        val duplicateMegaIndex = """
            <html><body>
              <div id="center-content"><div class="box-kq-toanquoc">
                <h1>Xổ số Mega 6/45 200 ngày</h1>
              </div></div>
              <div class="box-ketqua">
                <h2>XS Mega 6/45 ngày 27-11-2026</h2>
                <table class="result">
                  <tr><td class="kmt">Kỳ mở thưởng:
                    <a href="/xsmega645/ngay-27-11-2026"><b>#01594</b></a>
                  </td></tr>
                  <tr><td class="megaresult">05 23 27 35 38 45</td></tr>
                </table>
              </div>
              <div class="box-ketqua">
                <h2>XS Mega 6/45 ngày 29-11-2026</h2>
                <table class="result">
                  <tr><td class="kmt">Kỳ mở thưởng:
                    <a href="/xsmega645/ngay-29-11-2026"><b>#01594</b></a>
                  </td></tr>
                  <tr><td class="megaresult">02 15 31 36 43 44</td></tr>
                </table>
              </div>
            </body></html>
        """.trimIndent()

        val captures = parser.parseDiscoveryBatch(
            source = PrimarySource.XSKT_COM_VN,
            query = PrimarySourceDiscoveryQuery(
                productId = "MEGA_6_45",
                localDate = null,
                drawSlot = "EVENING"
            ),
            sourceUrl = "https://xskt.com.vn/xsmega645/200-ngay",
            rawEvidence = duplicateMegaIndex.toByteArray(Charsets.UTF_8),
            retrievedAt = retrievedAt
        )

        assertEquals(2, captures.size)
        assertEquals(setOf("01594"), captures.map { it.observation.identity.drawId }.toSet())
        assertEquals(
            setOf("2026-11-27", "2026-11-29"),
            captures.map {
                it.observation.identity.drawAt.atZone(com.lotosi.app.domain.LOTOSITime.zoneId)
                    .toLocalDate().toString()
            }.toSet()
        )
        assertEquals(2, captures.map { it.observation.normalizedResult }.distinct().size)
    }

    @Test fun lottoFiveMainNumbersParseWhenBonusIsMissing() {
        val noBonusHtml = xsktFixture.replace("<span>07</span>", "")
        val result = parser.parse(
            PrimarySource.XSKT_COM_VN,
            DrawIdentity("LOTTO_5_35", "01033", Instant.parse("2026-11-27T06:00:00Z"), "DAY_13"),
            sourceUrl(PrimarySource.XSKT_COM_VN),
            noBonusHtml.toByteArray(Charsets.UTF_8),
            retrievedAt
        )
        assertTrue(result is SourceFetchResult.Found)
        val payload = (result as SourceFetchResult.Found).capture.payload as LotteryResultPayload.NumberDraw
        assertEquals(5, payload.mainNumbers.size)
        assertEquals(null, payload.specialNumber)
    }

    @Test fun lottoBonusIsOptionalAcrossAllHtmlProviders() {
        val identities = listOf(
            PrimarySource.XSKT_COM_VN to xsktFixture.replace("<span>07</span>", ""),
            PrimarySource.MINH_CHINH to minhChinhFixture.replace(
                """<span class="ball ball_lotto_2">07</span>""", ""
            ),
            PrimarySource.MINH_NGOC_NET_VN to minhNgocFixture.replace(
                """<li class="db">07</li>""", ""
            )
        )
        identities.forEach { (source, html) ->
            val result = parser.parse(
                source,
                cases[2].identity(),
                sourceUrl(source),
                html.toByteArray(Charsets.UTF_8),
                retrievedAt
            )
            assertTrue("$source must accept five Lotto main numbers without a bonus: $result",
                result is SourceFetchResult.Found)
            val capture = (result as SourceFetchResult.Found).capture
            val payload = capture.payload as LotteryResultPayload.NumberDraw
            assertEquals(5, payload.mainNumbers.size)
            assertEquals(null, payload.specialNumber)
            assertEquals("3,12,18,28,33", capture.observation.normalizedResult)
        }
    }

    @Test fun powerIgnoresJackpot2AcrossAllHtmlProviders() {
        val fixtures = listOf(
            PrimarySource.XSKT_COM_VN to xsktFixture,
            PrimarySource.MINH_CHINH to minhChinhFixture,
            PrimarySource.MINH_NGOC_NET_VN to minhNgocFixture
        )
        fixtures.forEach { (source, html) ->
            val result = parser.parse(
                source,
                cases[1].identity(),
                sourceUrl(source),
                html.toByteArray(Charsets.UTF_8),
                retrievedAt
            )
            assertTrue("$source Power six-number result should parse: $result", result is SourceFetchResult.Found)
            val capture = (result as SourceFetchResult.Found).capture
            val payload = capture.payload as LotteryResultPayload.NumberDraw
            assertEquals(6, payload.mainNumbers.size)
            assertEquals(null, payload.specialNumber)
            assertEquals("4,27,37,39,42,49", capture.observation.normalizedResult)
        }
    }

    @Test fun everyActiveProviderParsesAllFiveProductsAndBothLottoSlots() {
        val fixtures = mapOf(
            PrimarySource.XSKT_COM_VN to xsktFixture,
            PrimarySource.MINH_CHINH to minhChinhFixture,
            PrimarySource.MINH_NGOC_NET_VN to minhNgocFixture
        )
        fixtures.forEach { (source, html) ->
            cases.forEach { item ->
                val result = parser.parse(
                    source,
                    item.identity(),
                    sourceUrl(source),
                    html.toByteArray(Charsets.UTF_8),
                    retrievedAt
                )
                assertTrue(source.toString() + " case " + item.productId + " " + item.drawSlot + ": " + result, result is SourceFetchResult.Found)
                val capture = (result as SourceFetchResult.Found).capture
                assertEquals(source, capture.observation.source)
                assertEquals(item.identity(), capture.observation.identity)
                assertEquals(64, capture.observation.sha256.length)
                assertEquals("approved-html-dom-v2", capture.observation.parserVersion)
                assertEquals(item.expectedResult(), capture.observation.normalizedResult)
            }
        }
    }

    @Test fun rejectsWrongDrawIdAndWrongLottoSlot() {
        val wrongId = DrawIdentity("MEGA_6_45", "01595", Instant.parse("2026-11-27T11:00:00Z"), "EVENING")
        val idResult = parser.parse(
            PrimarySource.XSKT_COM_VN, wrongId, "https://xskt.com.vn/ngay/27-11-2026",
            xsktFixture.toByteArray(Charsets.UTF_8), retrievedAt
        )
        assertTrue(idResult is SourceFetchResult.Invalid)

        val wrongSlot = DrawIdentity("LOTTO_5_35", "01033", Instant.parse("2026-11-27T06:00:00Z"), "NIGHT_21")
        val slotResult = parser.parse(
            PrimarySource.MINH_NGOC_NET_VN, wrongSlot,
            "https://xosominhngoc.net.vn/kqxs-lotto-535-ngay-27-11-2026",
            minhNgocFixture.toByteArray(Charsets.UTF_8), retrievedAt
        )
        assertTrue(slotResult is SourceFetchResult.Invalid)
    }

    @Test fun rejectsHistoricalSourceAndPreservesThreeDigitLeadingZeroes() {
        val identity = cases.last().identity()
        val inactive = parser.parse(
            PrimarySource.XOSO_XYZ, identity, "https://example.org/",
            minhNgocFixture.toByteArray(Charsets.UTF_8), retrievedAt
        )
        assertTrue(inactive is SourceFetchResult.Invalid)
        val parsed = parser.parse(
            PrimarySource.MINH_NGOC_NET_VN,
            identity,
            "https://xosominhngoc.net.vn/kqxs-max3d-pro-ngay-28-11-2026",
            minhNgocFixture.toByteArray(Charsets.UTF_8),
            retrievedAt
        ) as SourceFetchResult.Found
        val threeDigit = parsed.capture.payload as LotteryResultPayload.ThreeDigitDraw
        assertTrue(threeDigit.prizeGroups.getValue("THIRD").contains("053"))
    }

    @Test fun dateScopedDiscoveryNormalizesCrossProviderIdentityByProductDateAndSlot() {
        val query = PrimarySourceDiscoveryQuery(
            productId = "MEGA_6_45",
            localDate = java.time.LocalDate.of(2026, 11, 27),
            drawSlot = "EVENING"
        )
        val xskt = parser.parseDiscovery(
            PrimarySource.XSKT_COM_VN,
            query,
            "https://xskt.com.vn/ngay/27-11-2026",
            xsktFixture.toByteArray(Charsets.UTF_8),
            retrievedAt
        )
        val minhChinh = parser.parseDiscovery(
            PrimarySource.MINH_CHINH,
            query,
            "https://www.minhchinh.com/xo-so-dien-toan/27-11-2026.html",
            minhChinhFixture.toByteArray(Charsets.UTF_8),
            retrievedAt
        )
        val minhNgoc = parser.parseDiscovery(
            PrimarySource.MINH_NGOC_NET_VN,
            query,
            "https://xosominhngoc.net.vn/kqxs-mega-645-ngay-27-11-2026",
            minhNgocFixture.toByteArray(Charsets.UTF_8),
            retrievedAt
        )

        assertTrue(xskt is SourceFetchResult.Found)
        assertTrue(minhChinh is SourceFetchResult.Found)
        assertTrue(minhNgoc is SourceFetchResult.Found)

        val xsktIdentity = (xskt as SourceFetchResult.Found).capture.observation.identity
        val minhChinhIdentity = (minhChinh as SourceFetchResult.Found).capture.observation.identity
        val minhNgocIdentity = (minhNgoc as SourceFetchResult.Found).capture.observation.identity

        assertEquals("01594", xsktIdentity.drawId)
        assertEquals(xsktIdentity, minhChinhIdentity)
        assertEquals(xsktIdentity, minhNgocIdentity)
        assertEquals(
            Instant.parse("2026-11-27T11:00:00Z"),
            xsktIdentity.drawAt
        )
    }

    @Test
    fun productIndexDiscoverySelectsLargestNaturalDrawIdForEveryProductAndLottoSession() {
        val sources = mapOf(
            PrimarySource.XSKT_COM_VN to xsktFixture,
            PrimarySource.MINH_CHINH to minhChinhFixture,
            PrimarySource.MINH_NGOC_NET_VN to minhNgocFixture
        )
        val indexUrls = mapOf(
            PrimarySource.XSKT_COM_VN to "https://xskt.com.vn",
            PrimarySource.MINH_CHINH to "https://www.minhchinh.com/tra-cuu-ket-qua-xo-so.html",
            PrimarySource.MINH_NGOC_NET_VN to "https://xosominhngoc.net.vn"
        )
        cases.forEach { item ->
            sources.forEach { (source, html) ->
                val route = when (source) {
                    PrimarySource.XSKT_COM_VN -> when (item.productId) {
                        "MEGA_6_45" -> "/xsmega645/200-ngay"
                        "POWER_6_55" -> "/xspower/200-ngay"
                        "LOTTO_5_35" -> "/xslotto-5-35/200-ngay"
                        "MAX_3D" -> "/xsmax3d/200-ngay"
                        else -> "/xsmax3dpro/200-ngay"
                    }
                    PrimarySource.MINH_CHINH -> "/tra-cuu-ket-qua-xo-so.html"
                    PrimarySource.MINH_NGOC_NET_VN -> when (item.productId) {
                        "MEGA_6_45" -> "/kqxs-mega-645"
                        "POWER_6_55" -> "/kqxs-power-655"
                        "LOTTO_5_35" -> "/kqxs-lotto-535"
                        "MAX_3D" -> "/kqxs-max3d"
                        else -> "/kqxs-max3d-pro"
                    }
                    else -> error("Inactive source.")
                }
                val query = PrimarySourceDiscoveryQuery(
                    productId = item.productId,
                    localDate = null,
                    drawSlot = item.drawSlot
                )
                val result = parser.parseDiscovery(
                    source = source,
                    query = query,
                    sourceUrl = indexUrls.getValue(source) + route,
                    rawEvidence = html.toByteArray(Charsets.UTF_8),
                    retrievedAt = retrievedAt
                )
                assertTrue(
                    "$source index for ${item.productId}/${item.drawSlot}: $result",
                    result is SourceFetchResult.Found
                )
                val identity = (result as SourceFetchResult.Found).capture.observation.identity
                assertEquals(item.productId, identity.productId)
                assertEquals(item.drawId, identity.drawId)
                assertEquals(item.drawSlot, identity.drawSlot)
            }
        }
    }

    @Test
    fun targetedIndexQueryReturnsOnlyTheRequestedNaturalDrawId() {
        val query = PrimarySourceDiscoveryQuery(
            productId = "MEGA_6_45",
            localDate = null,
            drawSlot = "EVENING",
            targetDrawId = "01594"
        )
        val result = parser.parseDiscovery(
            PrimarySource.MINH_NGOC_NET_VN,
            query,
            "https://xosominhngoc.net.vn/kqxs-mega-645",
            minhNgocFixture.toByteArray(Charsets.UTF_8),
            retrievedAt
        )
        assertTrue(result is SourceFetchResult.Found)
        assertEquals("01594", (result as SourceFetchResult.Found).capture.observation.identity.drawId)

        val missing = parser.parseDiscovery(
            PrimarySource.MINH_NGOC_NET_VN,
            query.copy(targetDrawId = "01593"),
            "https://xosominhngoc.net.vn/kqxs-mega-645",
            minhNgocFixture.toByteArray(Charsets.UTF_8),
            retrievedAt
        )
        assertTrue(missing is SourceFetchResult.Invalid)
    }

    @Test fun dateScopedDiscoveryKeepsLottoDayAndNightAsDistinctIdentityAnchors() {
        val dayQuery = PrimarySourceDiscoveryQuery(
            "LOTTO_5_35", java.time.LocalDate.of(2026, 11, 27), "DAY_13"
        )
        val nightQuery = dayQuery.copy(drawSlot = "NIGHT_21")

        val day = parser.parseDiscovery(
            PrimarySource.MINH_CHINH,
            dayQuery,
            "https://www.minhchinh.com/xo-so-dien-toan/27-11-2026.html",
            minhChinhFixture.toByteArray(Charsets.UTF_8),
            retrievedAt
        )
        val night = parser.parseDiscovery(
            PrimarySource.MINH_NGOC_NET_VN,
            nightQuery,
            "https://xosominhngoc.net.vn/kqxs-lotto-535-ngay-27-11-2026",
            minhNgocFixture.toByteArray(Charsets.UTF_8),
            retrievedAt
        )

        assertTrue(day is SourceFetchResult.Found)
        assertTrue(night is SourceFetchResult.Found)
        val dayIdentity = (day as SourceFetchResult.Found).capture.observation.identity
        val nightIdentity = (night as SourceFetchResult.Found).capture.observation.identity
        assertEquals("DAY_13", dayIdentity.drawSlot)
        assertEquals("NIGHT_21", nightIdentity.drawSlot)
        assertEquals(Instant.parse("2026-11-27T06:00:00Z"), dayIdentity.drawAt)
        assertEquals(Instant.parse("2026-11-27T14:00:00Z"), nightIdentity.drawAt)
        assertEquals("01033", dayIdentity.drawId)
        assertEquals("01034", nightIdentity.drawId)
    }


    @Test
    fun minhNgocExactProductDateNoResultNoticeIsNotPublished() {
        val cases = listOf(
            Triple("POWER_6_55", "kqxs-power-655", "Power 6/55"),
            Triple("MAX_3D_PRO", "kqxs-max3d-pro", "Max3D PRO")
        )
        cases.forEach { (productId, route, label) ->
            val query = PrimarySourceDiscoveryQuery(
                productId = productId,
                localDate = java.time.LocalDate.of(2026, 12, 5),
                drawSlot = "EVENING"
            )
            val url = "https://xosominhngoc.net.vn/" + route + "-ngay-05-12-2026"
            val html = """
                <html><head><title>KQXS $label Ngày 05/12/2026</title></head>
                <body><section id="contentmodule">
                  <h1>KQXS $label Ngày 05/12/2026</h1>
                  <p>Không tìm thấy kết quả: Ngày bạn chọn không hợp lệ hoặc chưa mở thưởng ! Vui lòng kiểm tra lại !</p>
                </section></body></html>
            """.trimIndent()
            val result = parser.parseDiscovery(
                PrimarySource.MINH_NGOC_NET_VN, query, url,
                html.toByteArray(Charsets.UTF_8), retrievedAt, requestedUrl = url
            )
            assertEquals("Expected an explicit no-result page to be NOT_PUBLISHED: $productId / $result",
                SourceFetchResult.NotPublished, result)
        }
    }

    @Test
    fun minhNgocNoResultNoticeOnWrongProductRouteRemainsInvalid() {
        val query = PrimarySourceDiscoveryQuery(
            productId = "POWER_6_55",
            localDate = java.time.LocalDate.of(2026, 12, 5),
            drawSlot = "EVENING"
        )
        val url = "https://xosominhngoc.net.vn/kqxs-mega-645-ngay-05-12-2026"
        val html = """
            <html><head><title>KQXS Mega 6/45 Ngày 05/12/2026</title></head>
            <body><section id="contentmodule">
              <h1>KQXS Mega 6/45 Ngày 05/12/2026</h1>
              <p>Không tìm thấy kết quả: Ngày bạn chọn không hợp lệ hoặc chưa mở thưởng !</p>
            </section></body></html>
        """.trimIndent()
        val result = parser.parseDiscovery(
            PrimarySource.MINH_NGOC_NET_VN, query, url,
            html.toByteArray(Charsets.UTF_8), retrievedAt, requestedUrl = url
        )
        assertTrue("Wrong-product page must stay INVALID: $result", result is SourceFetchResult.Invalid)
    }

    @Test
    fun minhChinhRedirectToImmediatelyPreviousDatedPageIsNotPublished() {
        val query = PrimarySourceDiscoveryQuery(
            productId = "POWER_6_55",
            localDate = java.time.LocalDate.of(2026, 12, 5),
            drawSlot = "EVENING"
        )
        val requested = "https://www.minhchinh.com/xo-so-dien-toan/05-12-2026.html"
        val final = "https://www.minhchinh.com/xo-so-dien-toan/04-12-2026.html"
        val html = """
            <html><head><title>Kết quả điện toán ngày 04/12/2026</title></head>
            <body><div class="content_vl"><div class="ngay">Ngày 04/12/2026</div></div></body></html>
        """.trimIndent()
        val result = parser.parseDiscovery(
            PrimarySource.MINH_CHINH, query, final,
            html.toByteArray(Charsets.UTF_8), retrievedAt, requestedUrl = requested
        )
        assertEquals(SourceFetchResult.NotPublished, result)
    }

    @Test
    fun minhChinhRedirectToAnyEarlierDatedPageIsNotPublished() {
        val query = PrimarySourceDiscoveryQuery(
            productId = "POWER_6_55",
            localDate = java.time.LocalDate.of(2026, 12, 5),
            drawSlot = "EVENING"
        )
        val requested = "https://www.minhchinh.com/xo-so-dien-toan/05-12-2026.html"
        val final = "https://www.minhchinh.com/xo-so-dien-toan/03-12-2026.html"
        val html = """
            <html><head><title>Kết quả điện toán ngày 03/12/2026</title></head>
            <body><div class="content_vl"><div class="ngay">Ngày 03/12/2026</div></div></body></html>
        """.trimIndent()
        val result = parser.parseDiscovery(
            PrimarySource.MINH_CHINH, query, final,
            html.toByteArray(Charsets.UTF_8), retrievedAt, requestedUrl = requested
        )
        assertEquals(SourceFetchResult.NotPublished, result)
    }


    @Test
    fun xsktEmptyDailyPageIsNotPublishedRegardlessOfWeekdayOrTime() {
        val html = """
            <html><head><title>Kết quả xổ số toàn quốc ngày 5/12/2026- KQXS 5/12</title></head>
            <body>
              <div class="box-ketqua">XS Mega 6/45 ngày 5-12-2026 Kỳ mở thưởng: #01599
                <table class="result"><tr><td class="kmt">#01599</td></tr>
                  <tr><td class="megaresult">05 12 21 30 33 41</td></tr></table>
              </div>
            </body></html>
        """.trimIndent()
        val retrievedBeforeWindow = Instant.parse("2026-12-04T17:00:00Z") // 00:00 local, before 18:00
        listOf("POWER_6_55", "MAX_3D_PRO").forEach { productId ->
            val query = PrimarySourceDiscoveryQuery(
                productId, java.time.LocalDate.of(2026, 12, 5), "EVENING"
            )
            val url = "https://xskt.com.vn/ngay/5-12-2026"
            val result = parser.parseDiscovery(
                PrimarySource.XSKT_COM_VN, query, url,
                html.toByteArray(Charsets.UTF_8), retrievedBeforeWindow, requestedUrl = url
            )
            assertEquals("$productId before the configured window must be NOT_PUBLISHED",
                SourceFetchResult.NotPublished, result)
        }
    }

    @Test
    fun xsktEmptyDailyPageAtOrAfterTheFormerWindowIsStillNotPublished() {
        val query = PrimarySourceDiscoveryQuery(
            "POWER_6_55", java.time.LocalDate.of(2026, 12, 5), "EVENING"
        )
        val url = "https://xskt.com.vn/ngay/5-12-2026"
        val html = """
            <html><head><title>Kết quả xổ số toàn quốc ngày 5/12/2026- KQXS 5/12</title></head>
            <body><main><h1>Kết quả xổ số toàn quốc ngày 5/12/2026</h1></main></body></html>
        """.trimIndent()
        val afterWindow = Instant.parse("2026-12-05T12:00:00Z") // 19:00 local, after 18:00 start
        val result = parser.parseDiscovery(
            PrimarySource.XSKT_COM_VN, query, url,
            html.toByteArray(Charsets.UTF_8), afterWindow, requestedUrl = url
        )
        assertEquals(SourceFetchResult.NotPublished, result)
    }

    @Test
    fun xsktLottoEmptyPagesAreNotPublishedWithoutUsingClockWindows() {
        val urlBySlot = mapOf(
            "DAY_13" to "https://xskt.com.vn/xslotto-13h/ngay-5-12-2026",
            "NIGHT_21" to "https://xskt.com.vn/xslotto-21h/ngay-5-12-2026"
        )
        val htmlBySlot = mapOf(
            "DAY_13" to """
                <html><head><title>Kết quả xổ số Lotto 5/35 13h ngày 5/12/2026- XSL13 5/12</title></head>
                <body>
                  <div class="box-ketqua">XS Mega 6/45 ngày 5-12-2026 Kỳ mở thưởng: #01599
                    <table class="result"><tr><td class="kmt">#01599</td></tr>
                      <tr><td class="megaresult">05 12 21 30 33 41</td></tr></table>
                  </div>
                  <p>Nếu kqxs Lotto 5/35 13h không được tìm thấy, có thể do 1 trong các nguyên nhân sau đây</p>
                  <p>Xổ số Lotto 5/35 13h ngày 5/12/2026 chưa có kết quả</p>
                </body></html>
            """.trimIndent(),
            "NIGHT_21" to """
                <html><head><title>Kết quả xổ số Lotto 5/35 21h ngày 5/12/2026- XSL21 5/12</title></head>
                <body>
                  <div class="box-ketqua">XS Mega 6/45 ngày 5-12-2026 Kỳ mở thưởng: #01599
                    <table class="result"><tr><td class="kmt">#01599</td></tr>
                      <tr><td class="megaresult">05 12 21 30 33 41</td></tr></table>
                  </div>
                  <p>Nếu kqxs Lotto 5/35 21h không được tìm thấy, có thể do 1 trong các nguyên nhân sau đây</p>
                  <p>Xổ số Lotto 5/35 21h ngày 5/12/2026 chưa có kết quả</p>
                </body></html>
            """.trimIndent()
        )
        val queryDate = java.time.LocalDate.of(2026, 12, 5)
        val beforeBothWindows = Instant.parse("2026-12-04T17:00:00Z")
        listOf("DAY_13", "NIGHT_21").forEach { slot ->
            val url = urlBySlot.getValue(slot)
            val result = parser.parseDiscovery(
                PrimarySource.XSKT_COM_VN,
                PrimarySourceDiscoveryQuery("LOTTO_5_35", queryDate, slot),
                url,
                htmlBySlot.getValue(slot).toByteArray(Charsets.UTF_8),
                beforeBothWindows,
                requestedUrl = url
            )
            assertEquals("$slot must be identified independently as not yet published",
                SourceFetchResult.NotPublished, result)
        }

        val dayQuery = PrimarySourceDiscoveryQuery("LOTTO_5_35", queryDate, "DAY_13")
        val dayAfterWindow = parser.parseDiscovery(
            PrimarySource.XSKT_COM_VN,
            dayQuery,
            urlBySlot.getValue("DAY_13"),
            htmlBySlot.getValue("DAY_13").toByteArray(Charsets.UTF_8),
            Instant.parse("2026-12-05T06:30:00Z"), // 13:30 local, after 13:00
            requestedUrl = urlBySlot.getValue("DAY_13")
        )
        assertEquals(SourceFetchResult.NotPublished, dayAfterWindow)
    }

    @Test
    fun xsktLottoAndroidNoResultDomIsRecognizedPerExactSlotRegardlessOfTime() {
        // Excerpts from the verified 2026-12-05 Android HTTP captures:
        // DAY_13 SHA-256 e36e60de3e5b2aeb239fd3b48f7a613e1ad3a39bcd602a27d602eedb3556f534
        // NIGHT_21 SHA-256 0aa880350868defd77c224f6f51f8d4fb57b7394ed198e493da7bede14ab9282
        // Both pages use "Không có kết quả nào được tìm thấy!", not the
        // desktop wording formerly required by the parser.
        val date = java.time.LocalDate.of(2026, 12, 5)
        val urls = mapOf(
            "DAY_13" to "https://xskt.com.vn/xslotto-13h/ngay-5-12-2026",
            "NIGHT_21" to "https://xskt.com.vn/xslotto-21h/ngay-5-12-2026"
        )
        val html = mapOf(
            "DAY_13" to """
                <html><head>
                  <title>Kết quả xổ số Lotto 5/35 13h ngày 5/12/2026- XSL13 5/12</title>
                </head><body>
                  <section id="center-content">
                    <div class="box-kq-toanquoc">
                      <h1>XỔ SỐ LOTTO 5/35 13H NGÀY 5/12/2026</h1>
                    </div>
                    <a id="lotto-5/35-13h-xsl13"></a>
                    <h2><a href="/xslotto-13h">Xổ số Lotto 5/35 13h</a>
                      <a href="/xslotto-13h/ngay-5-12-2026">XS Lotto LOTOSI 13h ngày 5-12-2026</a>
                    </h2>
                    Không có kết quả nào được tìm thấy!
                    <br/><br/>Click vào <a href="#calendar">đây</a> để xem kết quả xổ số vào ngày khác
                  </section>
                </body></html>
            """.trimIndent(),
            "NIGHT_21" to """
                <html><head>
                  <title>Kết quả xổ số Lotto 5/35 21h ngày 5/12/2026- XSL21 5/12</title>
                </head><body>
                  <section id="center-content">
                    <div class="box-kq-toanquoc">
                      <h1>XỔ SỐ LOTTO 5/35 21H NGÀY 5/12/2026</h1>
                    </div>
                    <a id="lotto-5/35-21h-xsl21"></a>
                    <h2><a href="/xslotto-21h">Xổ số Lotto 5/35 21h</a>
                      <a href="/xslotto-21h/ngay-5-12-2026">XS Lotto LOTOSI 21h ngày 5-12-2026</a>
                    </h2>
                    Không có kết quả nào được tìm thấy!
                    <br/><br/>Click vào <a href="#calendar">đây</a> để xem kết quả xổ số vào ngày khác
                  </section>
                </body></html>
            """.trimIndent()
        )
        val capturedAt = Instant.parse("2026-12-04T17:17:00Z") // 2026-12-05 00:17 local

        listOf("DAY_13", "NIGHT_21").forEach { slot ->
            val url = urls.getValue(slot)
            val result = parser.parseDiscovery(
                PrimarySource.XSKT_COM_VN,
                PrimarySourceDiscoveryQuery("LOTTO_5_35", date, slot),
                url,
                html.getValue(slot).toByteArray(Charsets.UTF_8),
                capturedAt,
                requestedUrl = url
            )
            assertEquals(
                "$slot exact Android no-result page should be NOT_PUBLISHED before its own slot",
                SourceFetchResult.NotPublished,
                result
            )
        }

        val dayUrl = urls.getValue("DAY_13")
        val afterDayWindow = parser.parseDiscovery(
            PrimarySource.XSKT_COM_VN,
            PrimarySourceDiscoveryQuery("LOTTO_5_35", date, "DAY_13"),
            dayUrl,
            html.getValue("DAY_13").toByteArray(Charsets.UTF_8),
            Instant.parse("2026-12-05T06:30:00Z"), // 13:30 local
            requestedUrl = dayUrl
        )
        assertEquals(SourceFetchResult.NotPublished, afterDayWindow)
    }

    @Test
    fun xsktLottoAndroidGenericNoResultWithoutExactSlotHeadingRemainsInvalid() {
        val date = java.time.LocalDate.of(2026, 12, 5)
        val url = "https://xskt.com.vn/xslotto-13h/ngay-5-12-2026"
        val html = """
            <html><head>
              <title>Kết quả xổ số Lotto 5/35 13h ngày 5/12/2026</title>
            </head><body>
              <section id="center-content">
                <div class="box-kq-toanquoc"><h1>XỔ SỐ LOTTO 5/35 21H NGÀY 5/12/2026</h1></div>
                <a id="lotto-5/35-21h-xsl21"></a>
                <h2>Xổ số Lotto 5/35 21h ngày 5-12-2026</h2>
                Không có kết quả nào được tìm thấy!
              </section>
            </body></html>
        """.trimIndent()
        val result = parser.parseDiscovery(
            PrimarySource.XSKT_COM_VN,
            PrimarySourceDiscoveryQuery("LOTTO_5_35", date, "DAY_13"),
            url,
            html.toByteArray(Charsets.UTF_8),
            Instant.parse("2026-12-04T17:17:00Z"),
            requestedUrl = url
        )
        assertTrue("Wrong page slot must remain INVALID: $result", result is SourceFetchResult.Invalid)
    }

    @Test
    fun xsktEmptyDailyPageWithWrongDateUrlRemainsInvalid() {
        val query = PrimarySourceDiscoveryQuery(
            "POWER_6_55", java.time.LocalDate.of(2026, 12, 5), "EVENING"
        )
        val requested = "https://xskt.com.vn/ngay/4-12-2026"
        val returned = "https://xskt.com.vn/ngay/4-12-2026"
        val html = """
            <html><head><title>Kết quả xổ số toàn quốc ngày 5/12/2026</title></head>
            <body><main><h1>Kết quả xổ số toàn quốc ngày 5/12/2026</h1></main></body></html>
        """.trimIndent()
        val result = parser.parseDiscovery(
            PrimarySource.XSKT_COM_VN, query, returned,
            html.toByteArray(Charsets.UTF_8),
            Instant.parse("2026-12-04T17:00:00Z"),
            requestedUrl = requested
        )
        assertTrue("A mismatched source URL/date must not be classified as NOT_PUBLISHED",
            result is SourceFetchResult.Invalid)
    }

    @Test
    fun minhChinhExactDatedPageWithOtherProductResultConfirmsRequestedProductNotPublished() {
        val date = java.time.LocalDate.of(2026, 12, 5)
        val url = "https://www.minhchinh.com/xo-so-dien-toan/05-12-2026.html"
        val html = """
            <html><head><title>Kết quả xổ số ngày 05/12/2026</title></head><body>
              <section>
                <div class="title">Kết quả Lotto 5/35</div>
                <div class="content_vl">
                  <div class="ngay">Kết quả QSMT kỳ #01046 ngày 05/12/2026 - Lúc 13:00</div>
                  <div class="box_ketqua">03 12 18 28 33 07</div>
                </div>
              </section>
            </body></html>
        """.trimIndent()
        val result = parser.parseDiscovery(
            PrimarySource.MINH_CHINH,
            PrimarySourceDiscoveryQuery("POWER_6_55", date, "EVENING"),
            url,
            html.toByteArray(Charsets.UTF_8),
            retrievedAt,
            requestedUrl = url
        )

        assertEquals(SourceFetchResult.NotPublished, result)
    }

    @Test
    fun minhChinhExactDatePageWithMalformedRequestedProductCardIsNotMisclassifiedAsNotPublished() {
        val date = java.time.LocalDate.of(2026, 12, 5)
        val url = "https://www.minhchinh.com/xo-so-dien-toan/05-12-2026.html"
        val html = """
            <html><head><title>Kết quả xổ số ngày 05/12/2026</title></head><body>
              <section>
                <div class="title">Kết quả Power 6/55</div>
                <div class="content_vl">
                  <div class="ngay">Kết quả QSMT kỳ #01431 ngày 05/12/2026</div>
                  <div class="box_ketqua">Kết quả đang cập nhật</div>
                </div>
              </section>
            </body></html>
        """.trimIndent()
        val result = parser.parseDiscovery(
            PrimarySource.MINH_CHINH,
            PrimarySourceDiscoveryQuery("POWER_6_55", date, "EVENING"),
            url,
            html.toByteArray(Charsets.UTF_8),
            retrievedAt,
            requestedUrl = url
        )

        assertTrue("A present but malformed target card must remain INVALID: $result",
            result is SourceFetchResult.Invalid)
    }

    private data class Case(
        val productId: String,
        val drawId: String,
        val at: String,
        val drawSlot: String
    ) {
        fun identity() = DrawIdentity(productId, drawId, Instant.parse(at), drawSlot)

        fun expectedResult(): String = when (productId + "|" + drawSlot) {
            "MEGA_6_45|EVENING" -> "5,23,27,35,38,45"
            "POWER_6_55|EVENING" -> "4,27,37,39,42,49"
            "LOTTO_5_35|DAY_13" -> "3,12,18,28,33"
            "LOTTO_5_35|NIGHT_21" -> "2,13,23,32,33"
            "MAX_3D|EVENING" ->
                "FIRST:298,445,542,998|SECOND:007,093,139,176,207,526|SPECIAL:827,953|THIRD:151,189,276,378,560,658,733,844"
            "MAX_3D_PRO|EVENING" ->
                "FIRST:160,460,803,900|SECOND:430,506,526,924,972,983|SPECIAL:414,649|THIRD:053,131,236,237,579,621,828,878"
            else -> error("No expected result for " + productId + " " + drawSlot)
        }
    }

    private fun sourceUrl(source: PrimarySource): String = when (source) {
        PrimarySource.XSKT_COM_VN -> "https://xskt.com.vn/ngay/27-11-2026"
        PrimarySource.MINH_CHINH -> "https://www.minhchinh.com/xo-so-dien-toan/27-11-2026.html"
        PrimarySource.MINH_NGOC_NET_VN -> "https://xosominhngoc.net.vn/kqxs-mega-645-ngay-27-11-2026"
        else -> "https://example.org/"
    }
}
