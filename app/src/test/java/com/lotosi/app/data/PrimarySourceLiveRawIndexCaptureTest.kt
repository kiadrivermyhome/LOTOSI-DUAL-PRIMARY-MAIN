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
    fun activeBulkIntakeUsesXskTIndexBatchAndRejectsDuplicateNumericDrawIds() {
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
            val fixture = fixtures.single {
                it.source == PrimarySource.XSKT_COM_VN && productId in it.productIds
            }
            val captures = parser.parseDiscoveryBatch(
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

            assertTrue("$productId: active XSKT batch parser returned no valid identities.", captures.isNotEmpty())
            assertTrue(captures.all { it.observation.source == PrimarySource.XSKT_COM_VN })
            assertTrue(captures.all { it.observation.identity.productId == productId })
            assertTrue(captures.all { it.observation.identity.drawSlot in
                if (productId == "LOTTO_5_35") setOf("DAY_13", "NIGHT_21") else setOf("EVENING")
            })
            assertTrue(captures.all { it.observation.sha256 == sha256(fixture.body) })
            assertTrue(captures.all { it.rawEvidence.contentEquals(fixture.body) })

            val numericIds = captures.map { it.observation.identity.drawId.toBigInteger() }
            assertEquals(
                "$productId: active bulk parser must return each numeric Draw ID at most once.",
                numericIds.size,
                numericIds.toSet().size
            )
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
