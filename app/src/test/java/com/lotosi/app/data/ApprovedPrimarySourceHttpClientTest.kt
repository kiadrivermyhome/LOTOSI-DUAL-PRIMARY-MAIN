package com.lotosi.app.data
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL

class ApprovedPrimarySourceHttpClientTest {
    private class FakeConnection(
        url: URL,
        private val status: Int,
        private val headers: Map<String, String> = emptyMap(),
        private val bytes: ByteArray = ByteArray(0)
    ) : HttpURLConnection(url) {
        var disconnected = false
        val requestProperties = linkedMapOf<String, String>()
        override fun connect() = Unit
        override fun disconnect() { disconnected = true }
        override fun usingProxy(): Boolean = false
        override fun setRequestProperty(key: String, value: String) {
            requestProperties[key.lowercase()] = value
        }
        override fun getResponseCode(): Int = status
        override fun getHeaderField(name: String?): String? =
            headers.entries.firstOrNull { it.key.equals(name, true) }?.value
        override fun getHeaderFields(): Map<String, List<String>> =
            headers.mapValues { listOf(it.value) }
        override fun getInputStream() = ByteArrayInputStream(bytes)
    }

    @Test fun returnsRawBytesAndDisconnects() = runBlocking {
        val body = "<html>exact response</html>".toByteArray()
        val connections = mutableListOf<FakeConnection>()
        val client = ApprovedPrimarySourceHttpClient(connectionFactory = { url ->
            FakeConnection(url, 200, mapOf(
                "Content-Type" to "text/html; charset=UTF-8",
                "ETag" to "\"lotosi-v1\"",
                "Age" to "710",
                "Set-Cookie" to "session=secret"
            ), body).also(connections::add)
        })
        val result = client.fetch(PrimarySource.XSKT_COM_VN, "https://xskt.com.vn/draw") as PrimarySourceHttpResult.Success
        assertArrayEquals(body, result.response.body)
        assertEquals("https://xskt.com.vn/draw", result.response.finalUrl)
        assertEquals(200, result.response.statusCode)
        assertEquals("text/html; charset=UTF-8", result.response.responseHeaders["content-type"])
        assertEquals("\"lotosi-v1\"", result.response.responseHeaders["etag"])
        assertEquals("710", result.response.responseHeaders["age"])
        assertFalse(result.response.responseHeaders.containsKey("set-cookie"))
        assertEquals("no-cache", connections.single().requestProperties["cache-control"])
        assertEquals("no-cache", connections.single().requestProperties["pragma"])
        assertEquals(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            connections.single().requestProperties["user-agent"]
        )
        assertEquals("text/html,application/xhtml+xml", connections.single().requestProperties["accept"])
        assertEquals("identity", connections.single().requestProperties["accept-encoding"])
        assertFalse(connections.single().useCaches)
        assertTrue(connections.single().disconnected)
    }

    @Test fun rejectsMalformedAgeHeaderAndDisconnects() = runBlocking {
        val opened = mutableListOf<FakeConnection>()
        val client = ApprovedPrimarySourceHttpClient(connectionFactory = { url ->
            FakeConnection(
                url,
                200,
                mapOf("Content-Type" to "text/html", "Age" to "not-a-number"),
                "<html/>".toByteArray()
            ).also(opened::add)
        })

        val result = client.fetch(
            PrimarySource.XSKT_COM_VN,
            "https://xskt.com.vn/draw"
        )

        assertEquals(
            PrimarySourceHttpResult.Invalid(
                "Provider returned malformed Age metadata; cache freshness is uncertain."
            ),
            result
        )
        assertTrue(opened.single().disconnected)
    }

    @Test fun rejectsBlankAgeHeaderAndDisconnects() = runBlocking {
        listOf("", " ", "\t").forEach { ageValue ->
            val opened = mutableListOf<FakeConnection>()
            val client = ApprovedPrimarySourceHttpClient(connectionFactory = { url ->
                FakeConnection(
                    url,
                    200,
                    mapOf("Content-Type" to "text/html", "Age" to ageValue),
                    "<html/>".toByteArray()
                ).also(opened::add)
            })

            val result = client.fetch(
                PrimarySource.XSKT_COM_VN,
                "https://xskt.com.vn/draw"
            )

            assertEquals(
                PrimarySourceHttpResult.Invalid(
                    "Provider returned malformed Age metadata; cache freshness is uncertain."
                ),
                result
            )
            assertTrue(opened.single().disconnected)
        }
    }

    @Test fun rejectsDuplicateAgeHeadersWithDifferentCasingAndDisconnects() = runBlocking {
        val opened = mutableListOf<FakeConnection>()
        val client = ApprovedPrimarySourceHttpClient(connectionFactory = { url ->
            FakeConnection(
                url,
                200,
                mapOf(
                    "Content-Type" to "text/html",
                    "Age" to "7",
                    "age" to "10"
                ),
                "<html/>".toByteArray()
            ).also(opened::add)
        })

        val result = client.fetch(
            PrimarySource.XSKT_COM_VN,
            "https://xskt.com.vn/draw"
        )

        assertEquals(
            PrimarySourceHttpResult.Invalid(
                "Provider returned malformed Age metadata; cache freshness is uncertain."
            ),
            result
        )
        assertTrue(opened.single().disconnected)
    }

    @Test fun blocksUnapprovedRedirect() = runBlocking {
        var opened = 0
        val client = ApprovedPrimarySourceHttpClient(connectionFactory = { url ->
            opened++
            FakeConnection(url, 302, mapOf("Location" to "https://example.org/"))
        })
        assertTrue(client.fetch(PrimarySource.XSKT_COM_VN, "https://xskt.com.vn/draw") is PrimarySourceHttpResult.Invalid)
        assertEquals(1, opened)
    }

    @Test fun allowsSameProviderHttpsRedirect() = runBlocking {
        val opened = mutableListOf<FakeConnection>()
        val client = ApprovedPrimarySourceHttpClient(connectionFactory = { url ->
            val response = if (opened.isEmpty())
                FakeConnection(url, 302, mapOf("Location" to "https://www.xskt.com.vn/final"))
            else FakeConnection(url, 200, mapOf("Content-Type" to "text/html"), "<html/>".toByteArray())
            opened += response
            response
        })
        val result = client.fetch(PrimarySource.XSKT_COM_VN, "https://xskt.com.vn/start") as PrimarySourceHttpResult.Success
        assertEquals("https://www.xskt.com.vn/final", result.response.finalUrl)
        assertTrue(opened.all { it.disconnected })
    }

    @Test fun classifies404AsNotPublished() = runBlocking {
        val client = ApprovedPrimarySourceHttpClient(connectionFactory = { url -> FakeConnection(url, 404) })
        assertEquals(PrimarySourceHttpResult.NotPublished,
            client.fetch(PrimarySource.MINH_CHINH, "https://www.minhchinh.com/missing"))
    }

    @Test fun rejectsNonHtmlAndOversizedResponses() = runBlocking {
        val nonHtml = ApprovedPrimarySourceHttpClient(connectionFactory = { url ->
            FakeConnection(url, 200, mapOf("Content-Type" to "application/json"), "{}".toByteArray())
        })
        assertTrue(nonHtml.fetch(PrimarySource.MINH_NGOC_NET_VN, "https://xosominhngoc.net.vn/data") is PrimarySourceHttpResult.Invalid)
        val oversized = ApprovedPrimarySourceHttpClient(connectionFactory = { url ->
            FakeConnection(url, 200, mapOf("Content-Type" to "text/html"), ByteArray(65))
        }, maxResponseBytes = 64)
        assertTrue(oversized.fetch(PrimarySource.XSKT_COM_VN, "https://xskt.com.vn/large") is PrimarySourceHttpResult.Invalid)
    }

    @Test fun rejectsHttpAndLookalikeHostsBeforeNetworkAccess() = runBlocking {
        var opened = 0
        val client = ApprovedPrimarySourceHttpClient(connectionFactory = { url ->
            opened++
            FakeConnection(url, 200, mapOf("Content-Type" to "text/html"), "<html/>".toByteArray())
        })
        assertTrue(client.fetch(PrimarySource.XSKT_COM_VN, "http://xskt.com.vn/") is PrimarySourceHttpResult.Invalid)
        assertTrue(client.fetch(PrimarySource.XSKT_COM_VN, "https://xskt.com.vn.example.org/") is PrimarySourceHttpResult.Invalid)
        assertEquals(0, opened)
    }
}
