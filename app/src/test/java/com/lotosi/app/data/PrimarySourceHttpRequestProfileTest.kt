package com.lotosi.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PrimarySourceHttpRequestProfileTest {
    @Test
    fun productionRawCaptureUsesTheSameValidatedProviderRequestProfile() {
        val request = PrimarySourceHttpRequestProfile.newGet(
            "https://xskt.com.vn/xsmega645/200-ngay"
        )
        assertEquals("GET", request.method)
        assertEquals(PrimarySourceHttpRequestProfile.USER_AGENT, request.header("User-Agent"))
        assertEquals("text/html,application/xhtml+xml", request.header("Accept"))
        assertEquals("identity", request.header("Accept-Encoding"))
        assertEquals("no-cache", request.header("Cache-Control"))
        assertEquals("no-cache", request.header("Pragma"))
    }
}
