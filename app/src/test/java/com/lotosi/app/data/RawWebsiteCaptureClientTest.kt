package com.lotosi.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest
import java.time.Instant
import java.net.URI

class RawWebsiteCaptureClientTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private val client = RawWebsiteCaptureClient()

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    @Test
    fun persistedCaptureReplayReturnsEveryVerifiedRoleForOnlyTheRequestedSourceAndProduct() {
        val directory = temporaryFolder.newFolder()
        val store = FileRawWebsiteCaptureRepository(directory)
        val clientWithStore = RawWebsiteCaptureClient(captureStore = store)
        val identity = com.lotosi.app.domain.DrawIdentity(
            "POWER_6_55",
            "01437",
            Instant.parse("2026-12-25T11:00:00Z"),
            "EVENING"
        )

        fun append(
            productId: String,
            role: RawWebsiteCaptureRole,
            drawIdentity: com.lotosi.app.domain.DrawIdentity?,
            at: Instant,
            path: String
        ) {
            val url = "https://xskt.com.vn" + path
            val body = ("<html>$productId:$role:$path</html>").toByteArray(Charsets.UTF_8)
            store.append(
                RawWebsiteCapture(
                    requestedUrl = url,
                    finalUrl = url,
                    retrievedAt = at,
                    httpStatus = 200,
                    contentType = "text/html; charset=UTF-8",
                    responseHeaders = emptyMap(),
                    body = body,
                    sha256 = digest(body),
                    source = PrimarySource.XSKT_COM_VN,
                    productId = productId,
                    role = role,
                    identity = drawIdentity
                )
            )
        }

        append(
            "POWER_6_55",
            RawWebsiteCaptureRole.DISCOVERY_INDEX,
            null,
            Instant.parse("2026-12-25T10:00:00Z"),
            "/xspower/200-ngay"
        )
        append(
            "POWER_6_55",
            RawWebsiteCaptureRole.DATED_RESULT,
            identity,
            Instant.parse("2026-12-25T11:20:00Z"),
            "/ngay/25-12-2026"
        )
        // Simulate the same immutable dated payload being persisted twice
        // after a repeated capture/retry. Replay must expose only one candidate.
        append(
            "POWER_6_55",
            RawWebsiteCaptureRole.DATED_RESULT,
            identity,
            Instant.parse("2026-12-25T11:25:00Z"),
            "/ngay/25-12-2026"
        )
        append(
            "MEGA_6_45",
            RawWebsiteCaptureRole.DISCOVERY_INDEX,
            null,
            Instant.parse("2026-12-25T10:30:00Z"),
            "/xsmega645/200-ngay"
        )

        val replayed = clientWithStore.readPersistedCaptures(
            PrimarySource.XSKT_COM_VN,
            "POWER_6_55"
        )

        assertEquals(2, replayed.size)
        assertEquals(
            listOf(RawWebsiteCaptureRole.DISCOVERY_INDEX, RawWebsiteCaptureRole.DATED_RESULT),
            replayed.map { it.role }
        )
        assertTrue(replayed.all { it.productId == "POWER_6_55" })
        assertEquals(
            RawWebsiteCaptureRole.DISCOVERY_INDEX,
            clientWithStore.readLatestDiscoveryCapture(
                PrimarySource.XSKT_COM_VN,
                "POWER_6_55"
            )?.role
        )
    }

    @Test
    fun persistsAndReplaysVietVuDanhJsonlAsAnApprovedRawDiscoveryCapture() {
        val directory = temporaryFolder.newFolder()
        val store = FileRawWebsiteCaptureRepository(directory)
        val clientWithStore = RawWebsiteCaptureClient(captureStore = store)
        val url = VietVuDanhJsonlParser.urlFor("POWER_6_55")
        val body = """{"id":"1437","date":"2026-12-25","result":[4,27,37,39,42,49]}"""
            .toByteArray(Charsets.UTF_8)
        val capture = RawWebsiteCapture(
            requestedUrl = url,
            finalUrl = url,
            retrievedAt = Instant.parse("2026-12-25T12:00:00Z"),
            httpStatus = 200,
            contentType = "application/x-ndjson",
            responseHeaders = emptyMap(),
            body = body,
            sha256 = digest(body),
            source = PrimarySource.VIETVUDANH_GITHUB,
            productId = "POWER_6_55",
            role = RawWebsiteCaptureRole.DISCOVERY_INDEX,
            identity = null
        )

        store.append(capture)
        val replay = clientWithStore.readPersistedCaptures(
            PrimarySource.VIETVUDANH_GITHUB,
            "POWER_6_55"
        )

        assertEquals(1, replay.size)
        assertEquals(capture.sha256, replay.single().sha256)
        assertTrue(replay.single().body.contentEquals(body))
        assertEquals(RawWebsiteCaptureRole.DISCOVERY_INDEX, replay.single().role)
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
