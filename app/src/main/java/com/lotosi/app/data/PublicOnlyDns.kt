package com.lotosi.app.data

import okhttp3.Dns
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * Resolves a hostname once per OkHttp connection and returns only globally
 * routable addresses. OkHttp connects to these pinned addresses while keeping
 * the original hostname for SNI, certificate validation and Host.
 */
internal class PublicOnlyDns(
    private val resolver: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        if (hostname.isBlank()) throw UnknownHostException("Empty hostname")
        val resolved = try {
            resolver(hostname)
        } catch (error: Exception) {
            throw UnknownHostException("DNS lookup failed").also { it.initCause(error) }
        }
        if (resolved.isEmpty() || resolved.any { !isPublicAddress(it) }) {
            throw UnknownHostException("Non-public destination address rejected")
        }
        return resolved.toList()
    }

    internal fun isPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress ||
            address.isLinkLocalAddress || address.isSiteLocalAddress ||
            address.isMulticastAddress) return false
        val bytes = address.address
        return when (address) {
            is Inet4Address -> isPublicIpv4(bytes)
            is Inet6Address -> isPublicIpv6(bytes)
            else -> false
        }
    }

    private fun isPublicIpv4(b: ByteArray): Boolean {
        val a = b[0].toInt() and 255
        val c = b[1].toInt() and 255
        val d = b[2].toInt() and 255
        return when {
            a == 0 || a == 10 || a == 127 || a >= 224 -> false
            a == 100 && c in 64..127 -> false
            a == 169 && c == 254 -> false
            a == 172 && c in 16..31 -> false
            a == 192 && (c == 0 || c == 168) -> false
            a == 192 && c == 88 && d == 99 -> false
            a == 198 && (c == 18 || c == 19 || c == 51 && d == 100) -> false
            a == 203 && c == 0 && d == 113 -> false
            else -> true
        }
    }

    private fun isPublicIpv6(b: ByteArray): Boolean {
        // Permit global-unicast 2000::/3 only; deny transition and documentation blocks.
        val first = b[0].toInt() and 255
        val second = b[1].toInt() and 255
        val third = b[2].toInt() and 255
        val fourth = b[3].toInt() and 255
        if ((first and 0xE0) != 0x20) return false
        if (first == 0x20 && second == 0x01 && third == 0x0D && fourth == 0xB8) return false // 2001:db8::/32
        if (first == 0x20 && second == 0x01 && third <= 0x01) return false // IETF special-purpose 2001:0000::/23
        if (first == 0x20 && second == 0x01 && third == 0x00 && fourth == 0x02) return false // Benchmarking 2001:2::/48
        if (first == 0x20 && second == 0x02) return false // 6to4
        if (first == 0x3F && second == 0xFF) return false // documentation
        return true
    }
}
