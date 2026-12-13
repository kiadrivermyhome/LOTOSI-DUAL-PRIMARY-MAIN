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
        ).forEach { assertFalse("Must reject $it", client.isAllowedHttps(URI(it).toURL())) }
    }

    @Test fun rejectsNonCanonicalNumericIpv4LiteralForms() {
        listOf(
            "https://127.1/",
            "https://2130706433/",
            "https://0177.0.0.1/",
            "https://0x7f.0.0.1/"
        ).forEach { assertFalse("Must reject $it", client.isAllowedHttps(URI(it).toURL())) }
    }

    @Test fun permitsPublicIpLiteralsAndDnsHostnames() {
        listOf(
            "https://8.8.8.8/",
            "https://[2606:4700:4700::1111]/",
            "https://example.org/"
        ).forEach { assertTrue("Must permit $it", client.isAllowedHttps(URI(it).toURL())) }
    }

    @Test fun rejectsScopedIpv6LiteralAndUnsafeUrlComponents() {
        assertFalse(client.isAllowedHttps(URI("https://[fe80::1%25eth0]/").toURL()))
        assertFalse(client.isAllowedHttps(URI("https://user:pass@example.org/").toURL()))
        assertFalse(client.isAllowedHttps(URI("http://example.org/").toURL()))
        assertFalse(client.isAllowedHttps(URI("https://example.org:444/").toURL()))
    }
}
