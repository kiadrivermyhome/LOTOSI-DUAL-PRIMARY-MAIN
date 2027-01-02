package com.lotosi.app.data

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubAuthenticatedHttpClientTest {

    @Test
    fun sendsBearerTokenToGitHubApiOnlyAndDropsItOnReleaseCdnRedirect() {
        val api = FakeConnection(
            URL("https://api.github.com/repos/owner/repo/releases/assets/11"),
            status = 302,
            headers = mapOf(
                "Location" to "https://release-assets.githubusercontent.com/pool.zip?signature=temporary"
            )
        )
        val cdn = FakeConnection(
            URL("https://release-assets.githubusercontent.com/pool.zip?signature=temporary"),
            status = 200,
            body = "pool".toByteArray()
        )
        val client = GitHubAuthenticatedHttpClient { url ->
            when (url.host) {
                "api.github.com" -> api
                "release-assets.githubusercontent.com" -> cdn
                else -> error("Unexpected host: ${url.host}")
            }
        }

        val result = client.openGet(
            "https://api.github.com/repos/owner/repo/releases/assets/11",
            "ghu_test_token",
            "application/octet-stream"
        )
        result.useConnection { assertEquals("pool", it.inputStream.readBytes().decodeToString()) }

        assertEquals("Bearer ghu_test_token", api.getRequestProperty("Authorization"))
        assertNull(cdn.getRequestProperty("Authorization"))
        assertEquals("application/octet-stream", cdn.getRequestProperty("Accept"))
        assertTrue(api.disconnected)
    }

    @Test
    fun removesBearerHeaderAcrossMultipleOfficialGitHubRedirects() {
        val api = FakeConnection(
            URL("https://api.github.com/repos/owner/repo/releases/assets/11"),
            status = 302,
            headers = mapOf("Location" to "https://github.com/owner/repo/releases/download/tag/pool.zip")
        )
        val github = FakeConnection(
            URL("https://github.com/owner/repo/releases/download/tag/pool.zip"),
            status = 302,
            headers = mapOf("Location" to "https://objects.githubusercontent.com/pool.zip?signature=temporary")
        )
        val cdn = FakeConnection(
            URL("https://objects.githubusercontent.com/pool.zip?signature=temporary"),
            status = 200,
            body = "pool".toByteArray()
        )
        val client = GitHubAuthenticatedHttpClient { url ->
            when (url.host) {
                "api.github.com" -> api
                "github.com" -> github
                "objects.githubusercontent.com" -> cdn
                else -> error("Unexpected host: ${url.host}")
            }
        }

        val result = client.openGet(
            "https://api.github.com/repos/owner/repo/releases/assets/11",
            "ghu_test_token",
            "application/octet-stream"
        )
        result.useConnection { assertEquals("pool", it.inputStream.readBytes().decodeToString()) }

        assertEquals("Bearer ghu_test_token", api.getRequestProperty("Authorization"))
        assertNull(github.getRequestProperty("Authorization"))
        assertNull(cdn.getRequestProperty("Authorization"))
        assertTrue(api.disconnected)
        assertTrue(github.disconnected)
    }

    @Test
    fun publicDownloadCanProceedWithoutAuthorizationHeader() {
        val api = FakeConnection(
            URL("https://api.github.com/repos/owner/repo/releases/tags/data-pool-current"),
            status = 200,
            body = "{}".toByteArray()
        )
        val client = GitHubAuthenticatedHttpClient { api }

        val result = client.openGet(
            "https://api.github.com/repos/owner/repo/releases/tags/data-pool-current",
            accessToken = null,
            accept = "application/vnd.github+json"
        )
        result.useConnection { assertEquals("{}", it.inputStream.readBytes().decodeToString()) }

        assertNull(api.getRequestProperty("Authorization"))
    }

    @Test
    fun rejectsRedirectToUnapprovedHostBeforeOpeningIt() {
        val api = FakeConnection(
            URL("https://api.github.com/repos/owner/repo/releases/assets/11"),
            status = 302,
            headers = mapOf("Location" to "https://evil.example/pool.zip")
        )
        var opened = 0
        val client = GitHubAuthenticatedHttpClient {
            opened++
            api
        }

        val rejected = runCatching {
            client.openGet(
                "https://api.github.com/repos/owner/repo/releases/assets/11",
                "ghu_test_token",
                "application/octet-stream"
            )
        }.isFailure

        assertTrue(rejected)
        assertEquals(1, opened)
        assertTrue(api.disconnected)
    }

    @Test
    fun rejectsNonHttpsInitialUrl() {
        var opened = false
        val client = GitHubAuthenticatedHttpClient {
            opened = true
            error("Connection must not be opened")
        }

        val rejected = runCatching {
            client.openGet(
                "http://api.github.com/repos/owner/repo/releases/assets/11",
                "ghu_test_token",
                "application/octet-stream"
            )
        }.isFailure

        assertTrue(rejected)
        assertFalse(opened)
    }


    @Test
    fun rejectsRedirectLoopWithoutOpeningRepeatedUrl() {
        val first = FakeConnection(
            URL("https://api.github.com/repos/owner/repo/releases/assets/11"),
            status = 302,
            headers = mapOf("Location" to "https://github.com/owner/repo/releases/download/tag/pool.zip")
        )
        val second = FakeConnection(
            URL("https://github.com/owner/repo/releases/download/tag/pool.zip"),
            status = 302,
            headers = mapOf("Location" to "https://api.github.com/repos/owner/repo/releases/assets/11")
        )
        var opened = 0
        val client = GitHubAuthenticatedHttpClient {
            opened++
            if (it.host == "api.github.com") first else second
        }

        assertTrue(runCatching {
            client.openGet(
                "https://api.github.com/repos/owner/repo/releases/assets/11",
                "ghu_test_token",
                "application/octet-stream"
            )
        }.isFailure)
        assertEquals(2, opened)
        assertTrue(first.disconnected)
        assertTrue(second.disconnected)
    }

    @Test
    fun rejectsRedirectContainingUserInfoFragmentOrNonstandardPort() {
        val unsafeLocations = listOf(
            "https://user@github.com/owner/repo/releases/download/tag/pool.zip",
            "https://github.com/owner/repo/releases/download/tag/pool.zip#fragment",
            "https://github.com:444/owner/repo/releases/download/tag/pool.zip"
        )
        unsafeLocations.forEach { location ->
            val api = FakeConnection(
                URL("https://api.github.com/repos/owner/repo/releases/assets/11"),
                status = 302,
                headers = mapOf("Location" to location)
            )
            var opened = 0
            val client = GitHubAuthenticatedHttpClient {
                opened++
                api
            }

            assertTrue("Expected rejection for $location", runCatching {
                client.openGet(
                    "https://api.github.com/repos/owner/repo/releases/assets/11",
                    "ghu_test_token",
                    "application/octet-stream"
                )
            }.isFailure)
            assertEquals("Unsafe redirect must not be opened: $location", 1, opened)
            assertTrue(api.disconnected)
        }
    }

    @Test
    fun rejectsRedirectChainBeyondConfiguredMaximum() {
        var opened = 0
        val client = GitHubAuthenticatedHttpClient { url ->
            opened++
            FakeConnection(
                url,
                status = 302,
                headers = mapOf(
                    "Location" to "https://github.com/owner/repo/releases/download/tag/step-$opened.zip"
                )
            )
        }

        assertTrue(runCatching {
            client.openGet(
                "https://api.github.com/repos/owner/repo/releases/assets/11",
                "ghu_test_token",
                "application/octet-stream"
            )
        }.isFailure)
        assertEquals(6, opened)
    }

    private inline fun <T> HttpURLConnection.useConnection(block: (HttpURLConnection) -> T): T =
        try {
            block(this)
        } finally {
            disconnect()
        }

    private class FakeConnection(
        url: URL,
        private val status: Int,
        private val headers: Map<String, String> = emptyMap(),
        private val body: ByteArray = byteArrayOf()
    ) : HttpURLConnection(url) {
        private val properties = linkedMapOf<String, String>()
        var disconnected = false
            private set

        override fun connect() = Unit
        override fun disconnect() {
            disconnected = true
        }
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int = status
        override fun getHeaderField(name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
        override fun getInputStream(): InputStream = ByteArrayInputStream(body)
        override fun setRequestProperty(key: String, value: String) {
            properties[key] = value
        }
        override fun getRequestProperty(key: String): String? = properties[key]
    }
}
