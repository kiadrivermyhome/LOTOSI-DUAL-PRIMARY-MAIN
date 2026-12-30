package com.lotosi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger

class RawWebsiteCaptureClientTest {
    private val client = RawWebsiteCaptureClient()

    @Test
    fun missingRawStoreFailsBeforeAnyDnsOrNetworkAttempt() {
        val dnsLookups = AtomicInteger(0)
        val noStoreClient = RawWebsiteCaptureClient(
            captureStore = null,
            dns = object : okhttp3.Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    dnsLookups.incrementAndGet()
                    error("DNS must not be consulted without RAW persistence: $hostname")
                }
            }
        )

        val result = kotlinx.coroutines.runBlocking {
            noStoreClient.fetch(
                url = "https://xskt.com.vn/xsmega645",
                source = PrimarySource.XSKT_COM_VN,
                productId = "MEGA_6_45",
                role = RawWebsiteCaptureRole.DISCOVERY_INDEX
            )
        }

        assertTrue(result is RawWebsiteFetchResult.Failure)
        assertTrue((result as RawWebsiteFetchResult.Failure).reason.contains("RAW persistence is required"))
        assertEquals("No DNS lookup or HTTP request may occur when RAW persistence is absent.", 0, dnsLookups.get())
    }

    @Test
    fun productionRunnerReplaysStoredDiscoveryCapturesUnchangedWithoutNetwork() {
        val root = java.nio.file.Files.createTempDirectory("lotosi-runner-replay").toFile()
        try {
            val store = FileRawWebsiteCaptureRepository(root)
            val body = "persisted-unparsed-provider-response".toByteArray()
            val digest = MessageDigest.getInstance("SHA-256").digest(body)
                .joinToString("") { "%02x".format(it) }
            val expected = RawWebsiteCapture(
                requestedUrl = "https://xskt.com.vn/xsmega645/200-ngay",
                finalUrl = "https://www.xskt.com.vn/xsmega645/200-ngay",
                retrievedAt = Instant.parse("2026-12-29T10:00:00Z"),
                httpStatus = 200,
                contentType = "text/html; charset=UTF-8",
                responseHeaders = mapOf("age" to "0", "cache-control" to "public"),
                body = body,
                sha256 = digest,
                source = PrimarySource.XSKT_COM_VN,
                productId = "MEGA_6_45",
                role = RawWebsiteCaptureRole.DISCOVERY_INDEX,
                identity = null
            )
            store.append(expected)

            val clientWithStore = RawWebsiteCaptureClient(captureStore = store)
            val runner = RawWebsiteCaptureClientRunner(clientWithStore)
            val replayed = runner.readDiscoveryCaptures("MEGA_6_45")

            assertEquals(1, replayed.size)
            val actual = replayed.single()
            assertEquals(expected.requestedUrl, actual.requestedUrl)
            assertEquals(expected.finalUrl, actual.finalUrl)
            assertEquals(expected.retrievedAt, actual.retrievedAt)
            assertEquals(expected.httpStatus, actual.httpStatus)
            assertEquals(expected.contentType, actual.contentType)
            assertEquals(expected.responseHeaders, actual.responseHeaders)
            assertTrue(expected.body.contentEquals(actual.body))
            assertEquals(expected.sha256, actual.sha256)
            assertEquals(expected.source, actual.source)
            assertEquals(expected.productId, actual.productId)
            assertEquals(expected.role, actual.role)
            assertEquals(expected.identity, actual.identity)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun replaysEveryStoredDiscoveryCaptureInChronologicalOrderWithoutNetwork() {
        fun capture(productId: String, at: Instant, token: String): RawWebsiteCapture {
            val body = token.toByteArray()
            val digest = MessageDigest.getInstance("SHA-256").digest(body)
                .joinToString("") { "%02x".format(it) }
            return RawWebsiteCapture(
                requestedUrl = "https://xskt.com.vn/xsmega645/200-ngay",
                finalUrl = "https://xskt.com.vn/xsmega645/200-ngay",
                retrievedAt = at,
                httpStatus = 200,
                contentType = "text/html",
                responseHeaders = emptyMap(),
                body = body,
                sha256 = digest,
                source = PrimarySource.XSKT_COM_VN,
                productId = productId,
                role = RawWebsiteCaptureRole.DISCOVERY_INDEX
            )
        }
        val older = capture("MEGA_6_45", Instant.parse("2026-12-01T00:00:00Z"), "older")
        val newer = capture("MEGA_6_45", Instant.parse("2026-12-02T00:00:00Z"), "newer")
        val unrelated = capture("POWER_6_55", Instant.parse("2026-12-03T00:00:00Z"), "other")
        val stored = mapOf("newer" to newer, "other" to unrelated, "older" to older)
        val store = object : RawWebsiteCaptureStore {
            override fun append(capture: RawWebsiteCapture): String = error("read-only")
            override fun read(captureId: String): RawWebsiteCapture? = stored[captureId]
            override fun listCaptureIds(): List<String> = listOf("newer", "other", "older")
        }

        val replayed = RawWebsiteCaptureClient(captureStore = store)
            .readDiscoveryCaptures(PrimarySource.XSKT_COM_VN, "MEGA_6_45")

        assertEquals(listOf(older.sha256, newer.sha256), replayed.map { it.sha256 })
        assertTrue(replayed.all { it.role == RawWebsiteCaptureRole.DISCOVERY_INDEX })
    }


    @Test
    fun persistsAndReplaysDiscoveryRawForEveryApprovedSourceAndProduct() {
        val root = java.nio.file.Files.createTempDirectory("lotosi-raw-source-replay").toFile()
        try {
            val store = FileRawWebsiteCaptureRepository(root)
            val clientWithStore = RawWebsiteCaptureClient(captureStore = store)
            val sourceUrls = mapOf(
                PrimarySource.XSKT_COM_VN to "https://xskt.com.vn/",
                PrimarySource.MINH_CHINH to "https://minhchinh.com/",
                PrimarySource.MINH_NGOC_NET_VN to "https://xosominhngoc.net.vn/",
                PrimarySource.VIETVUDANH_GITHUB to "https://raw.githubusercontent.com/"
            )
            val productIds = FiveProductRawReservoirStore.REQUIRED_PRODUCT_IDS

            sourceUrls.forEach { (source, baseUrl) ->
                productIds.forEach { productId ->
                    val body = "fixture|$source|$productId".toByteArray()
                    val digest = MessageDigest.getInstance("SHA-256").digest(body)
                        .joinToString("") { "%02x".format(it) }
                    val capture = RawWebsiteCapture(
                        requestedUrl = baseUrl,
                        finalUrl = baseUrl,
                        retrievedAt = Instant.parse("2026-12-29T00:00:00Z"),
                        httpStatus = 200,
                        contentType = if (source == PrimarySource.VIETVUDANH_GITHUB) {
                            "application/x-ndjson"
                        } else {
                            "text/html"
                        },
                        responseHeaders = mapOf("age" to "0"),
                        body = body,
                        sha256 = digest,
                        source = source,
                        productId = productId,
                        role = RawWebsiteCaptureRole.DISCOVERY_INDEX,
                        identity = null
                    )
                    val captureId = store.append(capture)
                    val restored = store.read(captureId)
                    assertTrue("Capture must read back for $source/$productId", restored != null)
                    assertTrue("RAW bytes must be unchanged for $source/$productId",
                        capture.body.contentEquals(requireNotNull(restored).body))
                    assertEquals(capture.sha256, restored.sha256)
                    assertEquals(source, restored.source)
                    assertEquals(productId, restored.productId)
                    assertEquals(RawWebsiteCaptureRole.DISCOVERY_INDEX, restored.role)

                    val replayed = clientWithStore.readDiscoveryCaptures(source, productId)
                    assertTrue("Offline replay must include $source/$productId",
                        replayed.any { it.sha256 == digest && it.body.contentEquals(body) })
                }
            }
            assertEquals(sourceUrls.size * productIds.size, store.listCaptureIds().size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun rejectsNonPublicIpv4AndIpv6LiteralsBeforeRequest() {
        listOf(
            "https://127.0.0.1/",
            "https://10.0.0.1/",
            "https://169.254.1.1/",
            "https://[::1]/",
            "https://[fe80::1]/",
            "https://[fd00::1]/"
        ).forEach { assertFalse("Must reject $it", client.isAllowedHttps(URI(it).toURL(), PrimarySource.XSKT_COM_VN)) }
    }

    @Test
    fun rawCaptureRequiresApprovedSourceProductRoleAndExactDrawIdentity() {
        val identity = com.lotosi.app.domain.DrawIdentity(
            "MEGA_6_45", "01600", java.time.Instant.parse("2026-12-11T11:00:00Z"), "EVENING"
        )
        assertTrue(isValidRawCaptureProvenance(
            PrimarySource.XSKT_COM_VN, "MEGA_6_45",
            RawWebsiteCaptureRole.DISCOVERY_INDEX, null
        ))
        assertTrue(isValidRawCaptureProvenance(
            PrimarySource.MINH_CHINH, "MEGA_6_45",
            RawWebsiteCaptureRole.DATED_RESULT, identity
        ))
        assertFalse(isValidRawCaptureProvenance(
            PrimarySource.XOSO_XYZ, "MEGA_6_45",
            RawWebsiteCaptureRole.DISCOVERY_INDEX, null
        ))
        assertFalse(isValidRawCaptureProvenance(
            PrimarySource.XSKT_COM_VN, "POWER_6_55",
            RawWebsiteCaptureRole.DATED_RESULT, identity
        ))
        assertFalse(isValidRawCaptureProvenance(
            PrimarySource.XSKT_COM_VN, "MEGA_6_45",
            RawWebsiteCaptureRole.DISCOVERY_INDEX, identity
        ))
        assertFalse(isValidRawCaptureProvenance(
            PrimarySource.XSKT_COM_VN, "MEGA_6_45",
            RawWebsiteCaptureRole.DATED_RESULT, identity.copy(drawId = "0000")
        ))
    }

    @Test fun rejectsNonCanonicalNumericIpv4LiteralForms() {
        listOf(
            "https://127.1/",
            "https://2130706433/",
            "https://0177.0.0.1/",
            "https://0x7f.0.0.1/"
        ).forEach { assertFalse("Must reject $it", client.isAllowedHttps(URI(it).toURL(), PrimarySource.XSKT_COM_VN)) }
    }

    @Test fun permitsOnlyTheDeclaredApprovedProviderHostFamily() {
        assertTrue(client.isAllowedHttps(URI("https://xskt.com.vn/").toURL(), PrimarySource.XSKT_COM_VN))
        assertTrue(client.isAllowedHttps(URI("https://www.xskt.com.vn/").toURL(), PrimarySource.XSKT_COM_VN))
        assertTrue(client.isAllowedHttps(URI("https://www.minhchinh.com/").toURL(), PrimarySource.MINH_CHINH))
        assertTrue(client.isAllowedHttps(URI("https://xosominhngoc.net.vn/").toURL(), PrimarySource.MINH_NGOC_NET_VN))
        assertFalse(client.isAllowedHttps(URI("https://example.org/").toURL(), PrimarySource.XSKT_COM_VN))
        assertFalse(client.isAllowedHttps(URI("https://8.8.8.8/").toURL(), PrimarySource.XSKT_COM_VN))
        assertFalse(client.isAllowedHttps(URI("https://minhchinh.com/").toURL(), PrimarySource.XSKT_COM_VN))
    }

    @Test fun rejectsScopedIpv6LiteralAndUnsafeUrlComponents() {
        assertFalse(client.isAllowedHttps(URI("https://[fe80::1%25eth0]/").toURL(), PrimarySource.XSKT_COM_VN))
        assertFalse(client.isAllowedHttps(URI("https://user:pass@xskt.com.vn/").toURL(), PrimarySource.XSKT_COM_VN))
        assertFalse(client.isAllowedHttps(URI("http://xskt.com.vn/").toURL(), PrimarySource.XSKT_COM_VN))
        assertFalse(client.isAllowedHttps(URI("https://xskt.com.vn:444/").toURL(), PrimarySource.XSKT_COM_VN))
        assertFalse(client.isAllowedHttps(URI("https://www.minhchinh.com/").toURL(), PrimarySource.XSKT_COM_VN))
    }
}
