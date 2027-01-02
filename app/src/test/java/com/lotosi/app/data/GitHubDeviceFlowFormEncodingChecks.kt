package com.lotosi.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class GitHubDeviceFlowFormEncodingTest {

    @Test
    fun encodesDeviceFlowParametersAsFormBodyWithoutPuttingSecretsInUrl() {
        val body = encodeGitHubFormBody(
            linkedMapOf(
                "client_id" to "abc123",
                "device_code" to "device code+with&symbols",
                "grant_type" to "urn:ietf:params:oauth:grant-type:device_code"
            )
        )

        assertEquals(
            "client_id=abc123&device_code=device+code%2Bwith%26symbols&" +
                "grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Adevice_code",
            body
        )
        // Callers submit this value as an application/x-www-form-urlencoded POST body.
        // Device codes and refresh tokens therefore do not become URL query parameters.
    }

    @Test
    fun encodesRefreshTokenCharactersWithoutChangingTheirValue() {
        assertEquals(
            "refresh_token=ghr_test%2Ftoken%2Bvalue%3D%3D&scope=offline_access",
            encodeGitHubFormBody(
                linkedMapOf(
                    "refresh_token" to "ghr_test/token+value==",
                    "scope" to "offline_access"
                )
            )
        )
    }
}


    @Test
    fun expiredAccessTokenWithValidRefreshTokenRemainsRecoverable() {
        val token = GitHubUserToken(
            accessToken = "expired-access",
            refreshToken = "valid-refresh",
            accessExpiresAtEpochMs = 900L,
            refreshExpiresAtEpochMs = 2_000L
        )

        org.junit.Assert.assertTrue(isGitHubTokenRecoverable(token, 1_000L))
    }

    @Test
    fun expiredAccessTokenWithoutRefreshTokenIsNotAuthorized() {
        val token = GitHubUserToken(
            accessToken = "expired-access",
            refreshToken = null,
            accessExpiresAtEpochMs = 900L,
            refreshExpiresAtEpochMs = null
        )

        org.junit.Assert.assertFalse(isGitHubTokenRecoverable(token, 1_000L))
    }

    @Test
    fun expiredAccessAndRefreshTokensAreNotAuthorized() {
        val token = GitHubUserToken(
            accessToken = "expired-access",
            refreshToken = "expired-refresh",
            accessExpiresAtEpochMs = 900L,
            refreshExpiresAtEpochMs = 999L
        )

        org.junit.Assert.assertFalse(isGitHubTokenRecoverable(token, 1_000L))
    }
