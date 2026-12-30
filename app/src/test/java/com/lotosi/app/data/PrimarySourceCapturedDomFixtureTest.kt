package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.zip.ZipInputStream

/** DOM excerpts generated from the immutable, SHA-256-verified raw capture in CI. */
class PrimarySourceCapturedDomFixtureTest {
    private val parser = PrimarySourceHtmlParser()
    private val retrievedAt = Instant.parse("2026-12-04T12:00:00Z")

    private data class FixtureCase(
        val source: PrimarySource,
        val fixture: String,
        val identity: DrawIdentity,
        val sourceUrl: String,
        val expected: String
    )

    private fun id(product: String, drawId: String, at: String, slot: String) =
        DrawIdentity(product, drawId, Instant.parse(at), slot)

    private val cases = listOf(
        FixtureCase(PrimarySource.XSKT_COM_VN, "xskt_27.html",
            id("MEGA_6_45", "01594", "2026-11-27T11:00:00Z", "EVENING"),
            "https://xskt.com.vn/ngay/27-11-2026", "5,23,27,35,38,45"),
        FixtureCase(PrimarySource.XSKT_COM_VN, "xskt_28.html",
            id("POWER_6_55", "01430", "2026-11-28T11:00:00Z", "EVENING"),
            "https://xskt.com.vn/ngay/28-11-2026", "4,27,37,39,42,49|S:23"),
        FixtureCase(PrimarySource.XSKT_COM_VN, "xskt_lotto_13h.html",
            id("LOTTO_5_35", "01033", "2026-11-27T06:00:00Z", "DAY_13"),
            "https://xskt.com.vn/xslotto-13h/ngay-27-11-2026", "3,12,18,28,33|S:7"),
        FixtureCase(PrimarySource.XSKT_COM_VN, "xskt_lotto_21h.html",
            id("LOTTO_5_35", "01034", "2026-11-27T14:00:00Z", "NIGHT_21"),
            "https://xskt.com.vn/xslotto-21h/ngay-27-11-2026", "2,13,23,32,33|S:8"),
        FixtureCase(PrimarySource.XSKT_COM_VN, "xskt_27.html",
            id("MAX_3D", "01164", "2026-11-27T11:00:00Z", "EVENING"),
            "https://xskt.com.vn/ngay/27-11-2026",
            "FIRST:298,445,542,998|SECOND:007,093,139,176,207,526|SPECIAL:827,953|THIRD:151,189,276,378,560,658,733,844"),
        FixtureCase(PrimarySource.XSKT_COM_VN, "xskt_28.html",
            id("MAX_3D_PRO", "00811", "2026-11-28T11:00:00Z", "EVENING"),
            "https://xskt.com.vn/ngay/28-11-2026",
            "FIRST:160,460,803,900|SECOND:430,506,526,924,972,983|SPECIAL:414,649|THIRD:053,131,236,237,579,621,828,878"),

        FixtureCase(PrimarySource.MINH_CHINH, "minhchinh_27.html",
            id("MEGA_6_45", "01594", "2026-11-27T11:00:00Z", "EVENING"),
            "https://www.minhchinh.com/xo-so-dien-toan/27-11-2026.html", "5,23,27,35,38,45"),
        FixtureCase(PrimarySource.MINH_CHINH, "minhchinh_28.html",
            id("POWER_6_55", "01430", "2026-11-28T11:00:00Z", "EVENING"),
            "https://www.minhchinh.com/xo-so-dien-toan/28-11-2026.html", "4,27,37,39,42,49|S:23"),
        FixtureCase(PrimarySource.MINH_CHINH, "minhchinh_27.html",
            id("LOTTO_5_35", "01033", "2026-11-27T06:00:00Z", "DAY_13"),
            "https://www.minhchinh.com/xo-so-dien-toan/27-11-2026.html", "3,12,18,28,33|S:7"),
        FixtureCase(PrimarySource.MINH_CHINH, "minhchinh_27.html",
            id("LOTTO_5_35", "01034", "2026-11-27T14:00:00Z", "NIGHT_21"),
            "https://www.minhchinh.com/xo-so-dien-toan/27-11-2026.html", "2,13,23,32,33|S:8"),
        FixtureCase(PrimarySource.MINH_CHINH, "minhchinh_27.html",
            id("MAX_3D", "01164", "2026-11-27T11:00:00Z", "EVENING"),
            "https://www.minhchinh.com/xo-so-dien-toan/27-11-2026.html",
            "FIRST:298,445,542,998|SECOND:007,093,139,176,207,526|SPECIAL:827,953|THIRD:151,189,276,378,560,658,733,844"),
        FixtureCase(PrimarySource.MINH_CHINH, "minhchinh_28.html",
            id("MAX_3D_PRO", "00811", "2026-11-28T11:00:00Z", "EVENING"),
            "https://www.minhchinh.com/xo-so-dien-toan/28-11-2026.html",
            "FIRST:160,460,803,900|SECOND:430,506,526,924,972,983|SPECIAL:414,649|THIRD:053,131,236,237,579,621,828,878"),

        FixtureCase(PrimarySource.MINH_NGOC_NET_VN, "mn_mega.html",
            id("MEGA_6_45", "01594", "2026-11-27T11:00:00Z", "EVENING"),
            "https://xosominhngoc.net.vn/kqxs-mega-645-ngay-27-11-2026", "5,23,27,35,38,45"),
        FixtureCase(PrimarySource.MINH_NGOC_NET_VN, "mn_power.html",
            id("POWER_6_55", "01430", "2026-11-28T11:00:00Z", "EVENING"),
            "https://xosominhngoc.net.vn/kqxs-power-655-ngay-28-11-2026", "4,27,37,39,42,49|S:23"),
        FixtureCase(PrimarySource.MINH_NGOC_NET_VN, "mn_lotto.html",
            id("LOTTO_5_35", "01033", "2026-11-27T06:00:00Z", "DAY_13"),
            "https://xosominhngoc.net.vn/kqxs-lotto-535-ngay-27-11-2026", "3,12,18,28,33|S:7"),
        FixtureCase(PrimarySource.MINH_NGOC_NET_VN, "mn_lotto.html",
            id("LOTTO_5_35", "01034", "2026-11-27T14:00:00Z", "NIGHT_21"),
            "https://xosominhngoc.net.vn/kqxs-lotto-535-ngay-27-11-2026", "2,13,23,32,33|S:8"),
        FixtureCase(PrimarySource.MINH_NGOC_NET_VN, "mn_max3d.html",
            id("MAX_3D", "01164", "2026-11-27T11:00:00Z", "EVENING"),
            "https://xosominhngoc.net.vn/kqxs-max3d-ngay-27-11-2026",
            "FIRST:298,445,542,998|SECOND:007,093,139,176,207,526|SPECIAL:827,953|THIRD:151,189,276,378,560,658,733,844"),
        FixtureCase(PrimarySource.MINH_NGOC_NET_VN, "mn_max3dpro.html",
            id("MAX_3D_PRO", "00811", "2026-11-28T11:00:00Z", "EVENING"),
            "https://xosominhngoc.net.vn/kqxs-max3d-pro-ngay-28-11-2026",
            "FIRST:160,460,803,900|SECOND:430,506,526,924,972,983|SPECIAL:414,649|THIRD:053,131,236,237,579,621,828,878")
    )

    private val archive: Map<String, ByteArray> by lazy { loadArchive() }

    @Test
    fun capturedFixtureManifestRetainsOriginalResponseProvenanceAndFixtureHashes() {
        val rows = requireNotNull(archive["manifest.tsv"]).decodeToString()
            .lineSequence().filter { it.isNotBlank() }.toList()
        assertEquals(12, rows.size)
        assertTrue(rows.first().startsWith("fixture\toriginalBodyFile\trequestedUrl"))
        rows.drop(1).forEach { row ->
            val fields = row.split('\t')
            assertEquals(7, fields.size)
            assertTrue(fields[2].startsWith("https://"))
            assertTrue(fields[3].matches(Regex("[a-f0-9]{64}")))
            val fixture = requireNotNull(archive[fields[0]])
            assertEquals(fields[6].toInt(), fixture.size)
            assertEquals(fields[5], sha256(fixture))
        }
        assertEquals(12, archive.size)
    }

    @Test
    fun parserAcceptsCapturedProviderDomForEveryProductAndLottoSession() {
        assertEquals(18, cases.size)
        cases.forEach { item ->
            val body = requireNotNull(archive[item.fixture])
            val result = parser.parse(item.source, item.identity, item.sourceUrl, body, retrievedAt)
            assertTrue(
                item.source.toString() + " " + item.identity.productId + " " +
                    item.identity.drawSlot + " rejected: " + result,
                result is SourceFetchResult.Found
            )
            val capture = (result as SourceFetchResult.Found).capture
            assertEquals(item.source, capture.observation.source)
            assertEquals(item.identity, capture.observation.identity)
            assertEquals(item.expected, capture.observation.normalizedResult)
            assertEquals(sha256(body), capture.observation.sha256)
            assertArrayEquals(body, capture.rawEvidence)
            assertEquals("approved-html-dom-v2", capture.observation.parserVersion)
        }
    }

    @Test
    fun capturedProviderDomRejectsWrongDrawAndWrongLottoSlot() {
        val mega = cases.first()
        val wrongId = mega.identity.copy(drawId = "01595")
        assertTrue(
            parser.parse(mega.source, wrongId, mega.sourceUrl,
                requireNotNull(archive[mega.fixture]), retrievedAt) is SourceFetchResult.Invalid
        )
        val lotto = cases.first {
            it.source == PrimarySource.XSKT_COM_VN && it.identity.drawSlot == "DAY_13"
        }
        val wrongSlot = lotto.identity.copy(drawSlot = "NIGHT_21")
        assertTrue(
            parser.parse(lotto.source, wrongSlot, lotto.sourceUrl,
                requireNotNull(archive[lotto.fixture]), retrievedAt) is SourceFetchResult.Invalid
        )
        val wrongProduct = mega.identity.copy(productId = "POWER_6_55")
        assertTrue(
            parser.parse(mega.source, wrongProduct, mega.sourceUrl,
                requireNotNull(archive[mega.fixture]), retrievedAt) is SourceFetchResult.Invalid
        )
    }

    @Test
    fun dateScopedDiscoveryMatchesCapturedIdentityAcrossAllThreeProvidersAndFiveProducts() {
        assertEquals(18, cases.size)
        cases.forEach { item ->
            val drawDate = item.identity.drawAt
                .atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh"))
                .toLocalDate()
            val query = PrimarySourceDiscoveryQuery(
                productId = item.identity.productId,
                localDate = drawDate,
                drawSlot = item.identity.drawSlot
            )
            val body = requireNotNull(archive[item.fixture])
            val result = parser.parseDiscovery(
                source = item.source,
                query = query,
                sourceUrl = item.sourceUrl,
                rawEvidence = body,
                retrievedAt = retrievedAt
            )
            assertTrue(
                item.source.toString() + " " + item.identity.productId + " " +
                    item.identity.drawSlot + " discovery rejected: " + result,
                result is SourceFetchResult.Found
            )
            val capture = (result as SourceFetchResult.Found).capture
            assertEquals(item.identity, capture.observation.identity)
            assertEquals(item.expected, capture.observation.normalizedResult)
            assertEquals(sha256(body), capture.observation.sha256)
        }
    }

    private fun loadArchive(): Map<String, ByteArray> {
        val stream = javaClass.classLoader?.getResourceAsStream(
            "provider-fixtures/LOTOSI_Parser_DOM_Fixtures_2026-12-04.bin"
        )
        assumeTrue(
            "Approved immutable provider DOM fixture archive is not packaged; " +
                "captured-provider integration checks are skipped, not treated as PASS.",
            stream != null
        )
        requireNotNull(stream)
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(stream).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val count = zip.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
                require(entries.put(entry.name, output.toByteArray()) == null) {
                    "Duplicate captured fixture entry: " + entry.name
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return entries
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
