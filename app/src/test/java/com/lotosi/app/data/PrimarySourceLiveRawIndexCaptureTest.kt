package com.lotosi.app.data

import com.lotosi.app.domain.DatasetSnapshotScope
import com.lotosi.app.domain.DiscoverLatestDrawUseCase
import com.lotosi.app.domain.LatestDrawDiscoveryQuery
import com.lotosi.app.domain.LatestDrawDiscoveryStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.zip.ZipInputStream

/**
 * Parses the exact production-UA Discovery Index response bodies captured by
 * the PR workflow. The archive is generated from SHA-256-verified raw evidence
 * at CI time; these tests never write to Canonical History or start training.
 */
class PrimarySourceLiveRawIndexCaptureTest {
    private data class Fixture(
        val fileName: String,
        val baseTarget: String,
        val source: PrimarySource,
        val productIds: Set<String>,
        val requestedUrl: String,
        val finalUrl: String,
        val retrievedAtEpoch: Long,
        val expectedSha256: String,
        val expectedBytes: Int,
        val httpStatus: Int,
        val contentType: String,
        val body: ByteArray
    )

    private val parser = PrimarySourceHtmlParser()
    private val discovery = DiscoverLatestDrawUseCase()
    private val fixtures: List<Fixture> by lazy { loadFixtures() }

    @Test
    fun allElevenProductionDiscoveryIndexResponsesRetainExactRawProvenance() {
        assertEquals(11, fixtures.size)
        assertEquals(5, fixtures.count { it.source == PrimarySource.XSKT_COM_VN })
        assertEquals(1, fixtures.count { it.source == PrimarySource.MINH_CHINH })
        assertEquals(5, fixtures.count { it.source == PrimarySource.MINH_NGOC_NET_VN })

        fixtures.forEach { fixture ->
            assertEquals(200, fixture.httpStatus)
            assertTrue(fixture.contentType.contains("text/html", ignoreCase = true))
            assertTrue(fixture.requestedUrl.startsWith("https://"))
            assertTrue(fixture.finalUrl.startsWith("https://"))
            assertEquals(fixture.expectedBytes, fixture.body.size)
            assertEquals(fixture.expectedSha256, sha256(fixture.body))
            assertTrue(fixture.productIds.isNotEmpty())
        }
    }

    @Test
    fun productionIndexDomParsesAndFormsARealTwoOfThreeFrontierForEveryProduct() {
        val products = listOf(
            "MEGA_6_45",
            "POWER_6_55",
            "MAX_3D",
            "MAX_3D_PRO",
            "LOTTO_5_35"
        )

        products.forEach { productId ->
            val drawSlot = if (productId == "LOTTO_5_35") {
                DatasetSnapshotScope.ALL_SESSIONS
            } else {
                "EVENING"
            }
            val query = LatestDrawDiscoveryQuery(productId, drawSlot)
            val relevant = fixtures.filter { productId in it.productIds }
            assertTrue("$productId: no raw index page was captured.", relevant.isNotEmpty())

            val captures = mutableListOf<PrimarySourceCapture>()
            val invalid = mutableListOf<String>()
            relevant.forEach { fixture ->
                val result = parser.parseDiscovery(
                    source = fixture.source,
                    query = PrimarySourceDiscoveryQuery(
                        productId = productId,
                        localDate = null,
                        drawSlot = drawSlot
                    ),
                    sourceUrl = fixture.finalUrl,
                    rawEvidence = fixture.body,
                    retrievedAt = Instant.ofEpochSecond(fixture.retrievedAtEpoch),
                    requestedUrl = fixture.requestedUrl,
                    httpStatusCode = fixture.httpStatus
                )
                when (result) {
                    is SourceFetchResult.Found -> {
                        val capture = result.capture
                        assertEquals(fixture.source, capture.observation.source)
                        assertEquals(productId, capture.observation.identity.productId)
                        assertEquals(sha256(fixture.body), capture.observation.sha256)
                        assertEquals(fixture.body.toList(), capture.rawEvidence.toList())
                        assertEquals("approved-html-dom-v2", capture.observation.parserVersion)
                        captures += capture
                    }
                    is SourceFetchResult.Invalid ->
                        invalid += fixture.source.name + ": " + result.reason
                    is SourceFetchResult.Unavailable ->
                        invalid += fixture.source.name + ": " + result.reason
                    SourceFetchResult.NotPublished ->
                        invalid += fixture.source.name + ": NOT_PUBLISHED"
                }
            }

            val capturedSources = captures.map { it.observation.source }.toSet()
            assertTrue(
                "$productId: fewer than two independent sources parsed successfully. captured=$capturedSources; rejected=$invalid",
                capturedSources.size >= PrimarySource.MINIMUM_PRIMARY_QUORUM
            )
            assertTrue(
                "$productId: captured evidence contains an inactive provider: $capturedSources",
                capturedSources.all { it in PrimarySource.ACTIVE_PRIMARY_SOURCES }
            )

            val report = discovery.execute(query, captures.map { it.observation })
            assertEquals(
                "$productId: production index captures did not produce an exact 2-of-3 frontier. " +
                    "status=${report.status}; reason=${report.reason}; rejected=$invalid",
                LatestDrawDiscoveryStatus.QUORUM_TRUE,
                report.status
            )
            assertEquals(1, report.candidateIdentities.size)
            assertTrue(report.latestObservations.size >= 2)
            assertTrue((report.verification?.agreeingSources?.size ?: 0) >= 2)
        }
    }

    private fun loadFixtures(): List<Fixture> {
        val stream = javaClass.classLoader?.getResourceAsStream(
            "provider-fixtures/LOTOSI_Live_Index_Fixtures_2026-12-12.bin"
        )
        assumeTrue(
            "Live index fixture archive is supplied by PR/main-push CI capture workflow.",
            stream != null
        )
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(requireNotNull(stream)).use { zip ->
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
                    "Duplicate live-index fixture entry: " + entry.name
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }

        val manifest = requireNotNull(entries["manifest.tsv"]).decodeToString()
        val rows = manifest.lineSequence().filter { it.isNotBlank() }.toList()
        assertEquals(12, rows.size)
        assertTrue(
            rows.first().startsWith(
                "fixture\tbaseTarget\tsource\tproductIds\trequestedUrl\tfinalUrl"
            )
        )

        val fixtures = rows.drop(1).map { row ->
            val fields = row.split('\t')
            assertEquals(11, fields.size)
            val body = requireNotNull(entries[fields[0]])
            Fixture(
                fileName = fields[0],
                baseTarget = fields[1],
                source = PrimarySource.valueOf(fields[2]),
                productIds = fields[3].split(',').filter { it.isNotBlank() }.toSet(),
                requestedUrl = fields[4],
                finalUrl = fields[5],
                retrievedAtEpoch = fields[6].toLong(),
                expectedSha256 = fields[7],
                expectedBytes = fields[8].toInt(),
                httpStatus = fields[9].toInt(),
                contentType = fields[10],
                body = body
            )
        }
        assertEquals(11, fixtures.map { it.baseTarget }.toSet().size)
        assertEquals(12, entries.size)
        return fixtures
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
