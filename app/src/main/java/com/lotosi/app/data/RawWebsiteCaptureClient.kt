package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LotteryProduct
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URL
import java.net.Proxy
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.TimeUnit

enum class RawWebsiteCaptureRole {
    DISCOVERY_INDEX,
    DATED_RESULT
}

/** Provenance-complete unparsed source response; never a Canonical History source. */
data class RawWebsiteCapture(
    val requestedUrl: String,
    val finalUrl: String,
    val retrievedAt: Instant,
    val httpStatus: Int,
    val contentType: String,
    val responseHeaders: Map<String, String>,
    val body: ByteArray,
    val sha256: String,
    /** Null only for immutable v1 records created before provenance metadata existed. */
    val source: PrimarySource? = null,
    val productId: String? = null,
    val role: RawWebsiteCaptureRole? = null,
    /** Null for discovery-index captures; mandatory for dated result-page captures. */
    val identity: DrawIdentity? = null
)

sealed interface RawWebsiteFetchResult {
    data class Success(val capture: RawWebsiteCapture) : RawWebsiteFetchResult
    data class Failure(val reason: String) : RawWebsiteFetchResult
}


/** Shared RAW-capture boundary for production and JVM tests. */
interface RawWebsiteCaptureRunner {
    suspend fun fetch(
        url: String,
        source: PrimarySource,
        productId: String,
        role: RawWebsiteCaptureRole,
        identity: DrawIdentity? = null
    ): RawWebsiteFetchResult

    fun readDiscoveryCaptures(productId: String): List<RawWebsiteCapture>

    /** Replays persisted exact dated-result responses without issuing another provider request. */
    fun readDatedResultCaptures(productId: String): List<RawWebsiteCapture> = emptyList()
}

class RawWebsiteCaptureClientRunner(
    private val client: RawWebsiteCaptureClient
) : RawWebsiteCaptureRunner {
    override suspend fun fetch(
        url: String,
        source: PrimarySource,
        productId: String,
        role: RawWebsiteCaptureRole,
        identity: DrawIdentity?
    ): RawWebsiteFetchResult = client.fetch(url, source, productId, role, identity)

    override fun readDiscoveryCaptures(productId: String): List<RawWebsiteCapture> =
        client.readDiscoveryCaptures(productId)

    override fun readDatedResultCaptures(productId: String): List<RawWebsiteCapture> =
        client.readDatedResultCaptures(productId)
}

/**
 * Captures unparsed HTTPS responses only from the three active approved providers.
 * DNS answers are pinned by PublicOnlyDns; redirects remain within the originating
 * provider host family. Provenance is mandatory before any network request.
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

    suspend fun fetch(
        url: String,
        source: PrimarySource,
        productId: String,
        role: RawWebsiteCaptureRole,
        identity: DrawIdentity? = null
    ): RawWebsiteFetchResult = withContext(Dispatchers.IO) {
        if (!isValidRawCaptureProvenance(source, productId, role, identity)) {
            return@withContext RawWebsiteFetchResult.Failure("Raw capture provenance is incomplete or inconsistent.")
        }
        if (captureStore == null) {
            return@withContext RawWebsiteFetchResult.Failure(
                "RAW persistence is required; refusing an unpersisted provider response."
            )
        }
        capture(url, source, productId, role, identity)
    }

    private fun capture(
        requestedUrl: String,
        source: PrimarySource,
        productId: String,
        role: RawWebsiteCaptureRole,
        identity: DrawIdentity?
    ): RawWebsiteFetchResult {
        var current = runCatching { URI(requestedUrl).toURL() }.getOrElse {
            return RawWebsiteFetchResult.Failure("URL không hợp lệ.")
        }
        if (!isAllowedHttps(current, source)) {
            return RawWebsiteFetchResult.Failure("URL không thuộc domain HTTPS của nguồn đã khai báo.")
        }
        val visited = mutableSetOf<String>()
        for (hop in 0..maxRedirects) {
            if (!visited.add(current.toExternalForm())) {
                return RawWebsiteFetchResult.Failure("Phát hiện vòng lặp redirect.")
            }
            val request = PrimarySourceHttpRequestProfile.newGet(current.toExternalForm())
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
                        if (!isAllowedHttps(current, source)) {
                            return RawWebsiteFetchResult.Failure("Redirect ra ngoài domain nguồn đã khai báo bị từ chối.")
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
                        requestedUrl = requestedUrl,
                        finalUrl = current.toExternalForm(),
                        retrievedAt = Instant.now(),
                        httpStatus = status,
                        contentType = response.header("Content-Type").orEmpty().take(MAX_HEADER_VALUE),
                        responseHeaders = headers,
                        body = body,
                        sha256 = sha,
                        source = source,
                        productId = productId,
                        role = role,
                        identity = identity
                    )
                    val store = captureStore
                        ?: return RawWebsiteFetchResult.Failure("RAW persistence is required.")
                    val captureId = store.append(capture)
                    val persisted = store.read(captureId)
                        ?: return RawWebsiteFetchResult.Failure("RAW read-back verification failed.")
                    if (persisted.sha256 != capture.sha256 ||
                        !persisted.body.contentEquals(capture.body) ||
                        persisted.productId != productId ||
                        persisted.source != source ||
                        persisted.role != role ||
                        persisted.identity != identity
                    ) {
                        return RawWebsiteFetchResult.Failure("RAW read-back provenance or content mismatch.")
                    }
                    return RawWebsiteFetchResult.Success(persisted)
                }
            } catch (error: Exception) {
                return RawWebsiteFetchResult.Failure("Tải dữ liệu thô thất bại: ${error.message ?: error.javaClass.simpleName}")
            }
        }
        return RawWebsiteFetchResult.Failure("Không hoàn tất redirect.")
    }

    /**
     * Returns the newest integrity-verified UNPARSED discovery capture for a
     * source/product pair. Reusing this body avoids another provider request
     * when bootstrap is resumed after process death or another source's outage.
     */
    /**
     * Replays every integrity-verified UNPARSED discovery capture for a
     * source/product pair. The caller re-parses immutable bodies offline.
     */
    /** Reads a product's discovery history once; callers can group it by source. */
    fun readDiscoveryCaptures(productId: String): List<RawWebsiteCapture> {
        val store = captureStore ?: return emptyList()
        return store.listCaptureIds().asSequence()
            .mapNotNull(store::read)
            .filter {
                it.productId == productId &&
                    it.role == RawWebsiteCaptureRole.DISCOVERY_INDEX &&
                    it.identity == null
            }
            .sortedBy { it.retrievedAt }
            .toList()
    }

    fun readDiscoveryCaptures(source: PrimarySource, productId: String): List<RawWebsiteCapture> =
        readDiscoveryCaptures(productId).filter { it.source == source }

    /** Reads integrity-verified exact dated-result captures for offline replay. */
    fun readDatedResultCaptures(productId: String): List<RawWebsiteCapture> {
        val store = captureStore ?: return emptyList()
        return store.listCaptureIds().asSequence()
            .mapNotNull(store::read)
            .filter {
                it.productId == productId &&
                    it.role == RawWebsiteCaptureRole.DATED_RESULT &&
                    it.identity != null
            }
            .sortedBy { it.retrievedAt }
            .toList()
    }

    /** Backward-compatible latest-capture accessor. */
    fun readLatestDiscoveryCapture(source: PrimarySource, productId: String): RawWebsiteCapture? =
        readDiscoveryCaptures(source, productId).lastOrNull()

    internal fun isAllowedHttps(url: URL, source: PrimarySource): Boolean {
        val host = url.host.lowercase()
        val approvedHost = approvedHost(source) ?: return false
        return url.protocol.equals("https", true) &&
            (url.port == -1 || url.port == 443) &&
            url.userInfo == null &&
            (host == approvedHost || host.endsWith(".$approvedHost"))
    }

    private fun approvedHost(source: PrimarySource): String? = when (source) {
        PrimarySource.XSKT_COM_VN -> "xskt.com.vn"
        PrimarySource.MINH_CHINH -> "minhchinh.com"
        PrimarySource.MINH_NGOC_NET_VN -> "xosominhngoc.net.vn"
        PrimarySource.VIETVUDANH_GITHUB -> "raw.githubusercontent.com"
        PrimarySource.XOSO_XYZ,
        PrimarySource.XOSO_XYZ_ARCHIVED -> null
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

internal fun isValidRawCaptureProvenance(
    source: PrimarySource?,
    productId: String?,
    role: RawWebsiteCaptureRole?,
    identity: DrawIdentity?
): Boolean {
    val approvedSource = source ?: return false
    if (approvedSource !in PrimarySource.ACTIVE_PRIMARY_SOURCES) return false
    val product = LotteryProduct.entries.singleOrNull { it.productId == productId } ?: return false
    return when (role) {
        RawWebsiteCaptureRole.DISCOVERY_INDEX -> identity == null
        RawWebsiteCaptureRole.DATED_RESULT -> {
            val draw = identity ?: return false
            val naturalId = draw.drawId.toBigIntegerOrNull()?.let { it.signum() > 0 } == true
            draw.productId == product.productId &&
                product.drawSlots.any { it.slotId == draw.drawSlot } &&
                draw.drawId.matches(Regex("[0-9]{1,12}")) &&
                naturalId
        }
        null -> false
    }
}

internal fun isApprovedRawCaptureUrl(value: String, source: PrimarySource): Boolean = runCatching {
    val uri = URI(value)
    val host = uri.host?.lowercase() ?: return@runCatching false
    val approvedHost = when (source) {
        PrimarySource.XSKT_COM_VN -> "xskt.com.vn"
        PrimarySource.MINH_CHINH -> "minhchinh.com"
        PrimarySource.MINH_NGOC_NET_VN -> "xosominhngoc.net.vn"
        PrimarySource.VIETVUDANH_GITHUB -> "raw.githubusercontent.com"
        PrimarySource.XOSO_XYZ,
        PrimarySource.XOSO_XYZ_ARCHIVED -> return@runCatching false
    }
    uri.scheme.equals("https", true) &&
        uri.rawUserInfo == null &&
        (uri.port == -1 || uri.port == 443) &&
        (host == approvedHost || host.endsWith(".$approvedHost"))
}.getOrDefault(false)
