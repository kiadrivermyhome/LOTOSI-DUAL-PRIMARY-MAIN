package com.lotosi.app.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URL
import java.util.Locale
import java.util.concurrent.TimeUnit

data class PrimarySourceHttpResponse(
    val requestedUrl: String,
    val finalUrl: String,
    val statusCode: Int,
    val contentType: String,
    val body: ByteArray,
    val responseHeaders: Map<String, String> = emptyMap()
)
sealed interface PrimarySourceHttpResult {
    data class Success(val response: PrimarySourceHttpResponse) : PrimarySourceHttpResult
    data object NotPublished : PrimarySourceHttpResult
    data class Unavailable(val reason: String) : PrimarySourceHttpResult
    data class Invalid(val reason: String) : PrimarySourceHttpResult
}

/**
 * Approved-host-only transport. DNS answers are validated and pinned by OkHttp
 * for the actual socket connection; proxy use and automatic redirects are disabled.
 */
class ApprovedPrimarySourceHttpClient(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 15_000,
    private val maxResponseBytes: Int = 2 * 1024 * 1024,
    private val maxRedirects: Int = 4,
    private val httpClient: OkHttpClient? = null
) : PrimarySourceHttpFetcher {
    private val client: OkHttpClient = httpClient ?: OkHttpClient.Builder()
        .dns(PublicOnlyDns())
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(connectTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
        .readTimeout(readTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
        .callTimeout((connectTimeoutMs.toLong() + readTimeoutMs.toLong() + 5_000L), TimeUnit.MILLISECONDS)
        .build()

    init {
        require(connectTimeoutMs > 0 && readTimeoutMs > 0 && maxResponseBytes > 0)
        require(maxRedirects in 0..8)
    }

    override suspend fun fetch(source: PrimarySource, requestedUrl: String): PrimarySourceHttpResult =
        withContext(Dispatchers.IO) { execute(source, requestedUrl) }

    private fun execute(source: PrimarySource, requestedUrl: String): PrimarySourceHttpResult {
        val allowed = ALLOWED_HOSTS[source]
            ?: return PrimarySourceHttpResult.Invalid("Source is not an active approved provider.")
        var current = runCatching { URL(requestedUrl) }.getOrElse {
            return PrimarySourceHttpResult.Invalid("Requested source URL is malformed.")
        }
        if (!isAllowed(current, allowed)) {
            return PrimarySourceHttpResult.Invalid("Requested URL is outside the approved HTTPS host.")
        }

        var redirects = 0
        while (true) {
            val request = PrimarySourceHttpRequestProfile.newGet(current.toExternalForm())
            try {
                client.newCall(request).execute().use { response ->
                    val status = response.code
                    if (status in REDIRECTS) {
                        if (redirects >= maxRedirects) {
                            return PrimarySourceHttpResult.Invalid("Redirect limit exceeded.")
                        }
                        val location = response.header("Location")
                            ?: return PrimarySourceHttpResult.Invalid("Redirect response has no Location.")
                        val destination = runCatching { URL(current, location) }.getOrElse {
                            return PrimarySourceHttpResult.Invalid("Redirect destination is malformed.")
                        }
                        if (!isAllowed(destination, allowed)) {
                            return PrimarySourceHttpResult.Invalid(
                                "Redirect destination is outside the approved HTTPS host."
                            )
                        }
                        current = destination
                        redirects++
                        return@use
                    }
                    if (status == 404 || status == 410) return PrimarySourceHttpResult.NotPublished
                    if (status != 200) {
                        return PrimarySourceHttpResult.Unavailable("Provider returned HTTP $status.")
                    }
                    val contentType = response.header("Content-Type").orEmpty()
                    val mediaType = contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
                    val contentTypeAllowed = if (source == PrimarySource.VIETVUDANH_GITHUB) {
                        mediaType in setOf("text/plain", "application/json", "application/x-ndjson", "application/octet-stream")
                    } else {
                        mediaType == "text/html" || mediaType == "application/xhtml+xml"
                    }
                    if (!contentTypeAllowed) {
                        return PrimarySourceHttpResult.Invalid("Provider response content type is not allowed for $source.")
                    }
                    val responseBody = response.body
                        ?: return PrimarySourceHttpResult.Invalid("Provider returned an empty response body.")
                    val body = responseBody.byteStream().use { readBounded(it, maxResponseBytes) }
                        ?: return PrimarySourceHttpResult.Invalid(
                            "Provider response exceeded the configured size limit."
                        )
                    if (body.isEmpty()) {
                        return PrimarySourceHttpResult.Invalid("Provider returned an empty HTML response.")
                    }
                    val responseHeaders = captureResponseHeaders(response.headers.toMultimap())
                    if (HttpAgeHeaderValidator.inspect(responseHeaders) is HttpAgeHeaderStatus.Invalid) {
                        return PrimarySourceHttpResult.Invalid(
                            "Provider returned malformed Age metadata; cache freshness is uncertain."
                        )
                    }
                    return PrimarySourceHttpResult.Success(
                        PrimarySourceHttpResponse(
                            requestedUrl = requestedUrl,
                            finalUrl = current.toExternalForm(),
                            statusCode = status,
                            contentType = contentType,
                            body = body,
                            responseHeaders = responseHeaders
                        )
                    )
                }
                // A redirect is the only path that reaches this point.
                if (redirects > maxRedirects) {
                    return PrimarySourceHttpResult.Invalid("Redirect limit exceeded.")
                }
                if (current.toExternalForm() == requestedUrl && redirects == 0) {
                    return PrimarySourceHttpResult.Unavailable("Provider redirect could not be followed.")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: SocketTimeoutException) {
                return PrimarySourceHttpResult.Unavailable("Provider connection timed out.")
            } catch (error: IOException) {
                return PrimarySourceHttpResult.Unavailable(
                    "Provider connection failed: " + (error.message ?: "I/O error")
                )
            } catch (error: Exception) {
                return PrimarySourceHttpResult.Unavailable(
                    "Provider request failed: " + (error.message ?: error.javaClass.simpleName)
                )
            }
        }
    }

    private fun captureResponseHeaders(headers: Map<String, List<String>>): Map<String, String> {
        val valuesByName = headers.entries
            .mapNotNull { (rawName, values) ->
                val name = rawName.trim().lowercase(Locale.ROOT)
                if (name !in CAPTURED_RESPONSE_HEADERS) null else name to values
            }
            .groupBy({ it.first }, { it.second })
        return valuesByName.mapNotNull { (name, valueLists) ->
            val value = valueLists.flatten().joinToString(", ").trim()
            if (value.isBlank() && name != "age") null
            else name to value.take(MAX_HEADER_VALUE_CHARS)
        }.toMap().toSortedMap()
    }

    private fun isAllowed(url: URL, hosts: Set<String>): Boolean {
        val host = url.host.lowercase(Locale.ROOT)
        return url.protocol.equals("https", true) &&
            (url.port == -1 || url.port == 443) &&
            url.userInfo == null &&
            hosts.any { host == it || host.endsWith(".$it") }
    }

    private fun readBounded(input: java.io.InputStream, limit: Int): ByteArray? {
        val output = ByteArrayOutputStream(minOf(limit, 16 * 1024))
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > limit) return null
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private companion object {
        const val MAX_HEADER_VALUE_CHARS = 4096
        val CAPTURED_RESPONSE_HEADERS = setOf(
            "content-type", "content-length", "content-encoding", "last-modified",
            "etag", "cache-control", "date", "expires", "vary", "server", "age"
        )
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
        val ALLOWED_HOSTS = mapOf(
            PrimarySource.XSKT_COM_VN to setOf("xskt.com.vn"),
            PrimarySource.MINH_CHINH to setOf("minhchinh.com"),
            PrimarySource.MINH_NGOC_NET_VN to setOf("xosominhngoc.net.vn"),
            PrimarySource.VIETVUDANH_GITHUB to setOf("raw.githubusercontent.com")
        )
    }
}
