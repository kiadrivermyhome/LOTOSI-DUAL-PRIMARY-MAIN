package com.lotosi.app.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * Performs authenticated GitHub API GETs without forwarding credentials to
 * the release-asset CDN. Redirects are followed manually and host-allowlisted.
 */
class GitHubAuthenticatedHttpClient(
    private val connectionFactory: (URL) -> HttpURLConnection = {
        it.openConnection() as HttpURLConnection
    }
) {
    fun openGet(
        initialUrl: String,
        accessToken: String?,
        accept: String
    ): HttpURLConnection {
        var current = URI(initialUrl)
        val visited = mutableSetOf<String>()

        repeat(MAX_REDIRECTS + 1) { hop ->
            validateUri(current)
            require(visited.add(current.toString())) {
                "GitHub returned a redirect loop while downloading LOTOSI Data Pool."
            }

            val connection = connectionFactory(current.toURL()).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("Accept", accept)
                setRequestProperty("User-Agent", "LOTOSI-Android")
                setRequestProperty("X-GitHub-Api-Version", GITHUB_API_VERSION)
                // User credentials are sent only to api.github.com, never to a CDN.
                if (current.host.equals(GITHUB_API_HOST, ignoreCase = true)) {
                    if (!accessToken.isNullOrBlank()) {
                        setRequestProperty("Authorization", "Bearer $accessToken")
                    }
                }
            }

            try {
                val status = connection.responseCode
                if (status in REDIRECT_STATUS_CODES) {
                    val location = connection.getHeaderField("Location")
                        ?: throw IOException("GitHub redirect did not include a Location header.")
                    if (hop == MAX_REDIRECTS) {
                        throw IOException("GitHub Data Pool download exceeded the redirect limit.")
                    }
                    val next = current.resolve(location)
                    validateUri(next)
                    connection.disconnect()
                    current = next
                } else {
                    if (status != HttpURLConnection.HTTP_OK) {
                        throw IOException("GitHub Data Pool request failed with HTTP $status.")
                    }
                    return connection
                }
            } catch (error: Exception) {
                connection.disconnect()
                throw error
            }
        }
        throw IOException("GitHub Data Pool redirect handling did not complete.")
    }

    private fun validateUri(uri: URI) {
        require(uri.scheme.equals("https", ignoreCase = true)) {
            "GitHub Data Pool requests must use HTTPS."
        }
        require(uri.rawUserInfo == null && uri.fragment == null && uri.port in listOf(-1, 443)) {
            "GitHub Data Pool redirect contains an unsafe URI component."
        }
        val host = uri.host?.lowercase()
        require(host != null && host in ALLOWED_HOSTS) {
            "GitHub redirected the Data Pool request to an unapproved host."
        }
    }

    private companion object {
        const val GITHUB_API_HOST = "api.github.com"
        const val GITHUB_API_VERSION = "2022-11-28"
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 90_000
        const val MAX_REDIRECTS = 5
        val REDIRECT_STATUS_CODES = setOf(301, 302, 303, 307, 308)
        val ALLOWED_HOSTS = setOf(
            "api.github.com",
            "github.com",
            "release-assets.githubusercontent.com",
            "objects.githubusercontent.com"
        )
    }
}
