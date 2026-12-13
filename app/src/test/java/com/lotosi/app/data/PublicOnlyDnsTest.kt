package com.lotosi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class PublicOnlyDnsTest {
    private val dns = PublicOnlyDns { emptyArray() }

    @Test fun permitsGloballyRoutableIpv4AndIpv6() {
        assertTrue(dns.isPublicAddress(ip("8.8.8.8")))
        assertTrue(dns.isPublicAddress(ip("1.1.1.1")))
        assertTrue(dns.isPublicAddress(ip("2606:4700:4700::1111")))
    }

    @Test fun rejectsPrivateLoopbackLinkLocalAndSpecialIpv4Ranges() {
        listOf(
            "0.1.2.3", "10.0.0.1", "100.64.0.1", "127.0.0.1",
            "169.254.1.1", "172.16.0.1", "192.0.0.1", "192.0.2.1",
            "192.168.1.1", "198.18.0.1", "198.51.100.1",
            "203.0.113.1", "224.0.0.1", "240.0.0.1"
        ).forEach { assertFalse("Must reject $it", dns.isPublicAddress(ip(it))) }
    }

    @Test fun rejectsIpv6LoopbackUniqueLocalLinkLocalAndDocumentation() {
        listOf(
            "::", "::1", "fc00::1", "fd00::1", "fe80::1",
            "2001:db8::1", "2001:0:1::1", "2001:2::1", "2002::1", "3fff::1"
        ).forEach { assertFalse("Must reject $it", dns.isPublicAddress(ip(it))) }
    }

    @Test fun rejectsDnsAnswerIfAnyAddressIsNotPublic() {
        val resolver = PublicOnlyDns {
            arrayOf(ip("8.8.8.8"), ip("10.0.0.8"))
        }
        try {
            resolver.lookup("example.org")
            throw AssertionError("Mixed public/private DNS answer must fail closed.")
        } catch (_: UnknownHostException) {
            assertTrue(true)
        }
    }

    @Test fun returnsOnlyPinnedResolvedAddressesForPublicHost() {
        val publicAddress = ip("8.8.8.8")
        val resolver = PublicOnlyDns { arrayOf(publicAddress) }
        assertEquals(listOf(publicAddress), resolver.lookup("example.org"))
    }

    private fun ip(value: String): InetAddress = InetAddress.getByName(value)
}
