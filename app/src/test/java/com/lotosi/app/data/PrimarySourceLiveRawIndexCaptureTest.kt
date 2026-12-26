package com.lotosi.app.data

import com.lotosi.app.domain.DatasetSnapshotScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.zip.ZipInputStream

/**
 * Parses the exact production-UA live discovery-index bodies for all three
 * approved providers, captured by CI before unit tests. These tests never write
 * to Canonical History or start AI training.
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
    private val fixtures: List<Fixture> by lazy { loadFixtures() }

    @Test
    fun allFifteenActiveSeedIndexResponsesRetainExactRawProvenance() {
        assertEquals(15, fixtures.size)
        assertEquals(
            setOf(
                PrimarySource.XSKT_COM_VN,
                PrimarySource.MINH_CHINH,
                PrimarySource.MINH_NGOC_NET_VN
            ),
            fixtures.map { it.source }.toSet()
        )
        assertEquals(
            setOf("MEGA_6_45", "POWER_6_55", "MAX_3D", "MAX_3D_PRO", "LOTTO_5_35"),
            fixtures.flatMap { it.productIds }.toSet()
        )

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
    fun activeBulkIntakePreservesAllVisibleNaturalDrawIdsForAudit() {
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
            val matchingFixtures = fixtures.filter { productId in it.productIds }
            assertEquals("$productId: all three candidate indexes must be captured.", 3, matchingFixtures.size)
            assertEquals(
                setOf(
                    PrimarySource.XSKT_COM_VN,
                    PrimarySource.MINH_CHINH,
                    PrimarySource.MINH_NGOC_NET_VN
                ),
                matchingFixtures.map { it.source }.toSet()
            )
            matchingFixtures.forEach { fixture ->
                val batchReport = parser.parseDiscoveryBatchWithReport(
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
                    httpStatusCode = fixture.httpStatus,
                    responseHeaders = mapOf("age" to "0")
                )
                val captures = batchReport.captures

                assertTrue(
                    "$productId/${fixture.source}: live index parser returned no valid identities.",
                    captures.isNotEmpty()
                )
                if (productId == "LOTTO_5_35" && fixture.source == PrimarySource.XSKT_COM_VN) {
                    assertEquals("XSKT Lotto fixture retains 199 valid draws.", 199, captures.size)
                    assertEquals("XSKT Lotto fixture reports one rejected draw.", 1, batchReport.rejectedCandidateCount)
                    assertEquals(listOf("00964"), batchReport.rejectedDrawIds)
                    assertTrue(captures.none { it.observation.identity.drawId == "00964" })
                } else {
                    assertEquals(
                        "$productId/${fixture.source}: no partial candidate rejection expected.",
                        0,
                        batchReport.rejectedCandidateCount
                    )
                }
                assertTrue(captures.all { it.observation.source == fixture.source })
                assertTrue(captures.all { it.observation.identity.productId == productId })
                assertTrue(captures.all { it.observation.identity.drawSlot in
                    if (productId == "LOTTO_5_35") setOf("DAY_13", "NIGHT_21") else setOf("EVENING")
                })
                assertTrue(captures.all { it.observation.sha256 == sha256(fixture.body) })
                assertTrue(captures.all { it.rawEvidence.contentEquals(fixture.body) })

                assertTrue(
                    "$productId/${fixture.source}: RAW candidates must retain provider-issued natural Draw IDs.",
                    captures.all {
                        it.observation.identity.drawId.matches(Regex("[0-9]+"))
                    }
                )
            }
        }
    }

    private fun loadFixtures(): List<Fixture> {
        val stream = javaClass.classLoader?.getResourceAsStream(
            "provider-fixtures/LOTOSI_Live_Discovery_Index_Fixtures.bin"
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
        assertEquals(16, rows.size)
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
        assertEquals(15, fixtures.map { it.baseTarget }.toSet().size)
        assertEquals(16, entries.size)
        return fixtures
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
