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
        // Only global-unicast 2000::/3 is accepted; special-purpose exceptions
        // are evaluated using the current IANA registry's more-specific entries.
        val first = b[0].toInt() and 255
        val second = b[1].toInt() and 255
        val third = b[2].toInt() and 255
        val fourth = b[3].toInt() and 255
        if ((first and 0xE0) != 0x20) return false

        // IANA 2001::/23 is non-global unless a more-specific allocation says otherwise.
        val secondHextet = (third shl 8) or fourth
        if (first == 0x20 && second == 0x01 && secondHextet <= 0x01FF) {
            return isGloballyReachable2001Allocation(b, secondHextet)
        }

        // 2001:db8::/32 documentation.
        if (first == 0x20 && second == 0x01 && third == 0x0D && fourth == 0xB8) return false
        // 2002::/16 6to4 transition addresses.
        if (first == 0x20 && second == 0x02) return false
        // 3fff::/20 documentation: first 16 bits plus the high nibble of hextet two.
        if (first == 0x3F && second == 0xFF && (third and 0xF0) == 0x00) return false
        return true
    }

    private fun isGloballyReachable2001Allocation(b: ByteArray, secondHextet: Int): Boolean {
        return when (secondHextet) {
            // 2001:1::1/128, 2001:1::2/128 and 2001:1::3/128.
            0x0001 -> b.copyOfRange(4, 15).all { it.toInt() == 0 } &&
                (b[15].toInt() and 255) in 1..3
            // 2001:3::/32 (AMT).
            0x0003 -> true
            // 2001:4:112::/48 (AS112-v6).
            0x0004 -> ((b[4].toInt() and 255) shl 8 or (b[5].toInt() and 255)) == 0x0112
            // 2001:20::/28 (ORCHIDv2) and 2001:30::/28 (Drone Remote ID),
            // both marked globally reachable in the IANA registry.
            0x0020, 0x0030 -> b[4].toInt() == 0 && (b[5].toInt() and 0xF0) == 0
            // All other addresses in the parent 2001::/23 default to non-global.
            else -> false
        }
    }

    companion object {
        private val LEGACY_NUMERIC_IPV4_HOST = Regex(
            "(?i)^(?:0x[0-9a-f]+|[0-9]+)(?:\\.(?:0x[0-9a-f]+|[0-9]+)){0,3}$"
        )

        /**
         * Returns null for a DNS hostname, true for a permitted public IP
         * literal, and false for malformed/non-public numeric IP literals.
         * Rejecting non-canonical numeric forms prevents resolver-dependent
         * interpretations such as 127.1, octal and single-integer IPv4.
         */
        internal fun isPublicIpLiteral(host: String): Boolean? {
            val normalized = host.removeSurrounding("[", "]")
            if (normalized.contains(':')) {
                if (normalized.contains('%')) return false // scoped IPv6 is local-context dependent
                val address = try {
                    InetAddress.getByName(normalized)
                } catch (_: Exception) {
                    return false
                }
                if (address !is Inet6Address) return false
                return PublicOnlyDns().isPublicAddress(address)
            }

            if (!LEGACY_NUMERIC_IPV4_HOST.matches(normalized)) return null
            val parts = normalized.split('.')
            if (parts.size != 4 || parts.any {
                    it.isEmpty() || (it.length > 1 && it.startsWith('0')) || !it.all(Char::isDigit)
                }) return false
            val octets = parts.map { it.toIntOrNull()?.takeIf { value -> value in 0..255 } ?: return false }
            val address = InetAddress.getByAddress(octets.map(Int::toByte).toByteArray())
            return PublicOnlyDns().isPublicAddress(address)
        }
    }
}
