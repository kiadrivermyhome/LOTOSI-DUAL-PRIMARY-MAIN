package com.lotosi.app.data

import okhttp3.Request

/**
 * Shared request headers for the verified provider-capture and RAW-first paths.
 * The live-index fixture workflow uses this same request profile.
 */
internal object PrimarySourceHttpRequestProfile {
    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    fun newGet(url: String): Request =
        Request.Builder()
            .url(url)
            .get()
            .header("Cache-Control", "no-cache")
            .header("Pragma", "no-cache")
            .header("Accept", "text/html,application/xhtml+xml")
            .header("Accept-Encoding", "identity")
            .header("User-Agent", USER_AGENT)
            .build()
}
