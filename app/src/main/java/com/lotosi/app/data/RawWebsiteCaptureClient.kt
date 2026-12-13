package com.lotosi.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.time.Instant

/** Raw HTTPS capture for any public website; no provider enum or host allowlist. */
data class RawWebsiteCapture(
    val requestedUrl: String,
    val finalUrl: String,
    val retrievedAt: Instant,
    val httpStatus: Int,
    val contentType: String,
    val responseHeaders: Map<String, String>,
    val body: ByteArray,
    val sha256: String
)

sealed interface RawWebsiteFetchResult {
    data class Success(val capture: RawWebsiteCapture) : RawWebsiteFetchResult
    data class Failure(val reason: String) : RawWebsiteFetchResult
}

/**
 * Downloads original response bytes from any public HTTPS URL.
 * It deliberately does not parse or verify lottery results. Only HTTPS is
 * allowed, redirects are checked hop-by-hop, and private/local destinations
 * are rejected to prevent cleartext and local-network access.
 */
class RawWebsiteCaptureClient(
    private val connectionFactory: (URL) -> HttpURLConnection = {
        it.openConnection() as HttpURLConnection
    },
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
    private val maxResponseBytes: Int = 16 * 1024 * 1024,
    private val maxRedirects: Int = 8,
    private val captureStore: RawWebsiteCaptureStore? = null
) {
    suspend fun fetch(url: String): RawWebsiteFetchResult = withContext(Dispatchers.IO) {
        capture(url)
    }

    private fun capture(requestedUrl: String): RawWebsiteFetchResult {
        var current = runCatching { URI(requestedUrl).toURL() }.getOrElse {
            return RawWebsiteFetchResult.Failure("URL không hợp lệ.")
        }
        if (!isAllowedHttps(current)) return RawWebsiteFetchResult.Failure("Chỉ chấp nhận URL HTTPS công khai.")
        val visited = mutableSetOf<String>()
        for (hop in 0..maxRedirects) {
            if (!visited.add(current.toExternalForm())) {
                return RawWebsiteFetchResult.Failure("Phát hiện vòng lặp redirect.")
            }
            val connection = runCatching { connectionFactory(current) }.getOrElse {
                return RawWebsiteFetchResult.Failure("Không mở được kết nối: ${it.message ?: "I/O error"}")
            }
            try {
                connection.instanceFollowRedirects = false
                connection.requestMethod = "GET"
                connection.connectTimeout = connectTimeoutMs
                connection.readTimeout = readTimeoutMs
                connection.useCaches = false
                connection.setRequestProperty("Accept", "*/*")
                connection.setRequestProperty("Accept-Encoding", "identity")
                connection.setRequestProperty("User-Agent", "LOTOSI-Android-RawCapture/1.0")
                val status = connection.responseCode
                if (status in REDIRECTS) {
                    if (hop == maxRedirects) return RawWebsiteFetchResult.Failure("Vượt giới hạn redirect.")
                    val location = connection.getHeaderField("Location")
                        ?: return RawWebsiteFetchResult.Failure("Redirect thiếu Location.")
                    current = runCatching { URI(current.toExternalForm()).resolve(location).toURL() }.getOrElse {
                        return RawWebsiteFetchResult.Failure("URL redirect không hợp lệ.")
                    }
                    if (!isAllowedHttps(current)) {
                        return RawWebsiteFetchResult.Failure("Redirect tới đích không an toàn bị từ chối.")
                    }
                    continue
                }
                if (status !in 200..299) return RawWebsiteFetchResult.Failure("Website trả HTTP $status.")
                val body = connection.inputStream.use { readBounded(it) }
                    ?: return RawWebsiteFetchResult.Failure("Phản hồi vượt giới hạn ${maxResponseBytes} byte.")
                val sha = MessageDigest.getInstance("SHA-256").digest(body)
                    .joinToString("") { "%02x".format(it) }
                val headers = connection.headerFields.entries.mapNotNull { (key, values) ->
                    key?.lowercase()?.let { it to values.orEmpty().joinToString(", ") }
                }.toMap()
                val capture = RawWebsiteCapture(
                    requestedUrl, current.toExternalForm(), Instant.now(), status,
                    connection.getHeaderField("Content-Type").orEmpty(), headers, body, sha
                )
                captureStore?.append(capture)
                return RawWebsiteFetchResult.Success(capture)
            } catch (error: Exception) {
                return RawWebsiteFetchResult.Failure("Tải dữ liệu thô thất bại: ${error.message ?: error.javaClass.simpleName}")
            } finally {
                connection.disconnect()
            }
        }
        return RawWebsiteFetchResult.Failure("Không hoàn tất redirect.")
    }

    private fun isAllowedHttps(url: URL): Boolean {
        val host = url.host.lowercase()
        return url.protocol.equals("https", true) &&
            (url.port == -1 || url.port == 443) &&
            url.userInfo == null && host.isNotBlank() &&
            host != "localhost" && !host.endsWith(".localhost") && !host.endsWith(".local")
    }

    private fun readBounded(input: java.io.InputStream): ByteArray? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > maxResponseBytes) return null
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private companion object {
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
    }
}
