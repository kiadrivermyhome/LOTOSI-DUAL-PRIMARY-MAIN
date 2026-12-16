package com.lotosi.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class RawWebsiteCaptureClientTest {
    private val client = RawWebsiteCaptureClient()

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
