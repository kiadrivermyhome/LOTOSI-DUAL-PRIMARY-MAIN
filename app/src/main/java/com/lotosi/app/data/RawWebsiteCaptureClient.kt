package com.lotosi.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URL
import java.net.Proxy
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.TimeUnit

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
 * Captures unparsed public HTTPS responses only. PublicOnlyDns validates and
 * pins the resolved destination addresses in OkHttp; TLS verification and SNI
 * continue to use the original URL hostname. Redirects are always manual and
 * every hop receives a fresh DNS validation.
 */
class RawWebsiteCaptureClient(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
    private val maxResponseBytes: Int = 16 * 1024 * 1024,
    private val maxRedirects: Int = 8,
    private val captureStore: RawWebsiteCaptureStore? = null,
    private val dns: okhttp3.Dns = PublicOnlyDns()
) {
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(dns)
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(connectTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .callTimeout((connectTimeoutMs + readTimeoutMs + 5_000L), TimeUnit.MILLISECONDS)
            .build()
    }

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
            val request = Request.Builder()
                .url(current)
                .get()
                .header("Accept", "*/*")
                .header("Accept-Encoding", "identity")
                .header("User-Agent", "LOTOSI-Android-RawCapture/1.0")
                .build()
            try {
                httpClient.newCall(request).execute().use { response ->
                    val status = response.code
                    if (status in REDIRECTS) {
                        if (hop == maxRedirects) return RawWebsiteFetchResult.Failure("Vượt giới hạn redirect.")
                        val location = response.header("Location")
                            ?: return RawWebsiteFetchResult.Failure("Redirect thiếu Location.")
                        current = runCatching { URI(current.toExternalForm()).resolve(location).toURL() }.getOrElse {
                            return RawWebsiteFetchResult.Failure("URL redirect không hợp lệ.")
                        }
                        if (!isAllowedHttps(current)) {
                            return RawWebsiteFetchResult.Failure("Redirect tới đích không an toàn bị từ chối.")
                        }
                        return@use
                    }
                    if (status !in 200..299) return RawWebsiteFetchResult.Failure("Website trả HTTP $status.")
                    val stream = response.body?.byteStream()
                        ?: return RawWebsiteFetchResult.Failure("Website trả về body rỗng.")
                    val body = stream.use { readBounded(it) }
                        ?: return RawWebsiteFetchResult.Failure("Phản hồi vượt giới hạn ${maxResponseBytes} byte.")
                    val sha = MessageDigest.getInstance("SHA-256").digest(body)
                        .joinToString("") { "%02x".format(it) }
                    val headers = response.headers.toMultimap().entries
                        .asSequence()
                        .filter { (key, _) -> key.lowercase() !in SENSITIVE_HEADERS }
                        .take(MAX_HEADERS)
                        .associate { (key, values) -> key.lowercase() to values.joinToString(", ").take(MAX_HEADER_VALUE) }
                    val capture = RawWebsiteCapture(
                        requestedUrl, current.toExternalForm(), Instant.now(), status,
                        response.header("Content-Type").orEmpty().take(MAX_HEADER_VALUE),
                        headers, body, sha
                    )
                    captureStore?.append(capture)
                    return RawWebsiteFetchResult.Success(capture)
                }
            } catch (error: Exception) {
                return RawWebsiteFetchResult.Failure("Tải dữ liệu thô thất bại: ${error.message ?: error.javaClass.simpleName}")
            }
            // A redirect response is consumed here; next hop is independently DNS-validated.
        }
        return RawWebsiteFetchResult.Failure("Không hoàn tất redirect.")
    }

    internal fun isAllowedHttps(url: URL): Boolean {
        val host = url.host.lowercase()
        val isIpLiteralAllowed = PublicOnlyDns.isPublicIpLiteral(host) != false
        return url.protocol.equals("https", true) &&
            (url.port == -1 || url.port == 443) &&
            url.userInfo == null && host.isNotBlank() &&
            host != "localhost" && !host.endsWith(".localhost") && !host.endsWith(".local") &&
            isIpLiteralAllowed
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
        val SENSITIVE_HEADERS = setOf("set-cookie", "set-cookie2", "cookie", "authorization",
            "proxy-authorization", "www-authenticate", "proxy-authenticate")
        const val MAX_HEADERS = 32
        const val MAX_HEADER_VALUE = 4096
    }
}
