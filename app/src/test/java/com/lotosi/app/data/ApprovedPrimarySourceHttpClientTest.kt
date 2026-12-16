package com.lotosi.app.data

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException

class ApprovedPrimarySourceHttpClientTest {
    private fun fakeClient(handler: (okhttp3.Request) -> Response): OkHttpClient =
        OkHttpClient.Builder().addInterceptor(Interceptor { chain -> handler(chain.request()) }).build()

    private fun response(
        request: okhttp3.Request,
        code: Int,
        headers: Map<String, String> = emptyMap(),
        body: String = ""
    ): Response {
        val builder = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(code).message("test")
        headers.forEach { (name, value) -> builder.header(name, value) }
        // OkHttp responses must carry a body for deterministic close/use behavior,
        // including redirects and not-published statuses in these transport tests.
        builder.body(body.toResponseBody("text/html; charset=UTF-8".toMediaType()))
        return builder.build()
    }

    @Test fun returnsRawBytesAndCapturesOnlySafeHeaders() = runBlocking {
        val body = "<html>exact response</html>"
        val client = ApprovedPrimarySourceHttpClient(httpClient = fakeClient { request ->
            response(request, 200, mapOf(
                "Content-Type" to "text/html; charset=UTF-8",
                "ETag" to "\"lotosi-v1\"",
                "Age" to "710",
                "Set-Cookie" to "session=secret"
            ), body)
        })
        val result = client.fetch(PrimarySource.XSKT_COM_VN, "https://xskt.com.vn/draw")
            as PrimarySourceHttpResult.Success
        assertArrayEquals(body.toByteArray(), result.response.body)
        assertEquals("https://xskt.com.vn/draw", result.response.finalUrl)
        assertEquals("\"lotosi-v1\"", result.response.responseHeaders["etag"])
        assertEquals("710", result.response.responseHeaders["age"])
        assertFalse(result.response.responseHeaders.containsKey("set-cookie"))
    }

    @Test fun rejectsMalformedAgeHeader() = runBlocking {
        val client = ApprovedPrimarySourceHttpClient(httpClient = fakeClient { request ->
            response(request, 200, mapOf("Content-Type" to "text/html", "Age" to "not-a-number"), "<html/>")
        })
        assertTrue(client.fetch(PrimarySource.XSKT_COM_VN, "https://xskt.com.vn/draw")
            is PrimarySourceHttpResult.Invalid)
    }

    @Test fun blocksUnapprovedRedirectWithoutFollowingIt() = runBlocking {
        var calls = 0
        val client = ApprovedPrimarySourceHttpClient(httpClient = fakeClient { request ->
            calls++
            response(request, 302, mapOf("Location" to "https://example.org/"))
        })
        assertTrue(client.fetch(PrimarySource.XSKT_COM_VN, "https://xskt.com.vn/draw")
            is PrimarySourceHttpResult.Invalid)
        assertEquals(1, calls)
    }

    @Test fun followsOnlySameProviderHttpsRedirect() = runBlocking {
        val seen = mutableListOf<String>()
        val client = ApprovedPrimarySourceHttpClient(httpClient = fakeClient { request ->
            seen += request.url.toString()
            if (seen.size == 1) response(request, 302, mapOf("Location" to "https://www.xskt.com.vn/final"))
            else response(request, 200, mapOf("Content-Type" to "text/html"), "<html/>")
        })
        val result = client.fetch(PrimarySource.XSKT_COM_VN, "https://xskt.com.vn/start")
            as PrimarySourceHttpResult.Success
        assertEquals("https://www.xskt.com.vn/final", result.response.finalUrl)
        assertEquals(2, seen.size)
    }

    @Test fun rejectsHttpAndLookalikeHostsBeforeNetworkAccess() = runBlocking {
        var calls = 0
        val client = ApprovedPrimarySourceHttpClient(httpClient = fakeClient { request ->
            calls++
            response(request, 200, mapOf("Content-Type" to "text/html"), "<html/>")
        })
        assertTrue(client.fetch(PrimarySource.XSKT_COM_VN, "http://xskt.com.vn/")
            is PrimarySourceHttpResult.Invalid)
        assertTrue(client.fetch(PrimarySource.XSKT_COM_VN, "https://xskt.com.vn.example.org/")
            is PrimarySourceHttpResult.Invalid)
        assertEquals(0, calls)
    }

    @Test fun publicOnlyDnsRejectsMixedPublicAndPrivateAnswers() {
        val dns = PublicOnlyDns {
            arrayOf(InetAddress.getByName("8.8.8.8"), InetAddress.getByName("10.0.0.8"))
        }
        try {
            dns.lookup("xskt.com.vn")
            throw AssertionError("Mixed public/private DNS answer must fail closed.")
        } catch (_: UnknownHostException) {
            assertTrue(true)
        }
    }

    @Test fun rejectsNotPublishedStatus() = runBlocking {
        val client = ApprovedPrimarySourceHttpClient(httpClient = fakeClient { request ->
            response(request, 404)
        })
        assertEquals(PrimarySourceHttpResult.NotPublished,
            client.fetch(PrimarySource.XSKT_COM_VN, "https://xskt.com.vn/missing"))
    }
}
