package com.lotosi.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.lotosi.app.BuildConfig
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

data class GitHubDeviceAuthorization(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresInSeconds: Long,
    val pollIntervalSeconds: Long
)

data class GitHubUserToken(
    val accessToken: String,
    val refreshToken: String?,
    val accessExpiresAtEpochMs: Long,
    val refreshExpiresAtEpochMs: Long?
)

class GitHubAppDeviceFlowAuthRepository(context: Context) {
    private val appContext = context.applicationContext
    private val tokenStore = GitHubDeviceTokenStore(appContext)

    val isConfigured: Boolean
        get() = BuildConfig.GITHUB_APP_CLIENT_ID.isNotBlank()

    fun isAuthorized(): Boolean = tokenStore.read()?.let {
        isGitHubTokenRecoverable(it, System.currentTimeMillis())
    } == true

    suspend fun startDeviceAuthorization(): GitHubDeviceAuthorization = withContext(Dispatchers.IO) {
        requireConfigured()
        val response = postQuery(
            DEVICE_CODE_URL,
            linkedMapOf(
                "client_id" to BuildConfig.GITHUB_APP_CLIENT_ID,
                "scope" to "offline_access"
            )
        )
        GitHubDeviceAuthorization(
            deviceCode = response.getString("device_code"),
            userCode = response.getString("user_code"),
            verificationUri = response.getString("verification_uri"),
            expiresInSeconds = response.getLong("expires_in"),
            pollIntervalSeconds = response.optLong("interval", 5L).coerceAtLeast(1L)
        )
    }

    suspend fun waitForDeviceAuthorization(
        authorization: GitHubDeviceAuthorization,
        onWaiting: (String) -> Unit = {}
    ): GitHubUserToken = withContext(Dispatchers.IO) {
        requireConfigured()
        val deadline = System.currentTimeMillis() + authorization.expiresInSeconds * 1_000L
        var intervalSeconds = authorization.pollIntervalSeconds

        while (System.currentTimeMillis() < deadline) {
            delay(intervalSeconds * 1_000L)
            val response = postQuery(
                ACCESS_TOKEN_URL,
                linkedMapOf(
                    "client_id" to BuildConfig.GITHUB_APP_CLIENT_ID,
                    "device_code" to authorization.deviceCode,
                    "grant_type" to DEVICE_GRANT_TYPE,
                    "repository_id" to REPOSITORY_ID
                )
            )
            when (response.optString("error")) {
                "authorization_pending" -> onWaiting("Đang chờ xác nhận trên GitHub…")
                "slow_down" -> {
                    intervalSeconds += 5L
                    onWaiting("GitHub yêu cầu giãn thời gian kiểm tra. Đang tiếp tục…")
                }
                "expired_token", "token_expired" -> error("Mã xác nhận GitHub đã hết hạn. Hãy bắt đầu kết nối lại.")
                "access_denied" -> error("Bạn đã từ chối cấp quyền GitHub cho LOTOSI.")
                "incorrect_client_credentials" -> error("GitHub App Client ID không hợp lệ.")
                else -> {
                    val accessToken = response.optString("access_token")
                    if (accessToken.isNotBlank()) {
                        val token = tokenFromResponse(response)
                        tokenStore.write(token)
                        return@withContext token
                    }
                    val errorCode = response.optString("error")
                    if (errorCode.isNotBlank()) {
                        error("GitHub Device Flow thất bại: $errorCode")
                    }
                }
            }
        }
        error("Mã xác nhận GitHub đã hết thời gian. Hãy bắt đầu kết nối lại.")
    }

    suspend fun getValidAccessToken(): String? = withContext(Dispatchers.IO) {
        val current = tokenStore.read() ?: return@withContext null
        if (current.accessExpiresAtEpochMs > System.currentTimeMillis() + TOKEN_REFRESH_SKEW_MS) {
            return@withContext current.accessToken
        }
        val refreshToken = current.refreshToken
        if (refreshToken.isNullOrBlank() ||
            current.refreshExpiresAtEpochMs?.let { it <= System.currentTimeMillis() } == true) {
            tokenStore.clear()
            return@withContext null
        }

        val response = runCatching {
            postQuery(
                ACCESS_TOKEN_URL,
                linkedMapOf(
                    "client_id" to BuildConfig.GITHUB_APP_CLIENT_ID,
                    "grant_type" to "refresh_token",
                    "refresh_token" to refreshToken,
                    "scope" to "offline_access"
                )
            )
        }.getOrElse {
            return@withContext if (current.accessExpiresAtEpochMs > System.currentTimeMillis()) {
                current.accessToken
            } else null
        }

        if (response.optString("error").isNotBlank() || response.optString("access_token").isBlank()) {
            tokenStore.clear()
            return@withContext null
        }
        val refreshed = tokenFromResponse(response)
        tokenStore.write(refreshed)
        refreshed.accessToken
    }

    fun clearAuthorization() = tokenStore.clear()

    private fun tokenFromResponse(response: JSONObject): GitHubUserToken {
        val access = response.getString("access_token")
        val refresh = response.optString("refresh_token").takeIf { it.isNotBlank() }
        val now = System.currentTimeMillis()
        val accessExpires = now + response.optLong("expires_in", 28_800L) * 1_000L
        val refreshExpires = if (refresh == null) null else {
            now + response.optLong("refresh_token_expires_in", 15_897_600L) * 1_000L
        }
        return GitHubUserToken(access, refresh, accessExpires, refreshExpires)
    }

    private fun requireConfigured() {
        check(isConfigured) {
            "Chưa cấu hình GitHub App Client ID. Cần đăng ký GitHub App và bật Device Flow trước khi ghép điện thoại."
        }
    }

    private fun postQuery(url: String, values: Map<String, String>): JSONObject {
        val requestUri = java.net.URI(url)
        require(requestUri.scheme == "https" && requestUri.host == "github.com" &&
            requestUri.rawUserInfo == null && requestUri.rawQuery == null && requestUri.rawFragment == null) {
            "GitHub authorization requests must use an approved HTTPS endpoint."
        }
        val requestBody = encodeGitHubFormBody(values).toByteArray(Charsets.UTF_8)
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
            setRequestProperty("User-Agent", "LOTOSI-Android")
            setFixedLengthStreamingMode(requestBody.size)
        }
        try {
            connection.outputStream.use { it.write(requestBody) }
            val status = connection.responseCode
            val stream = if (status in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream ?: error("GitHub authorization request failed: HTTP $status.")
            }
            val body = stream.use { it.readBytes().toString(Charsets.UTF_8) }
            return JSONObject(body)
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val DEVICE_CODE_URL = "https://github.com/login/device/code"
        const val ACCESS_TOKEN_URL = "https://github.com/login/oauth/access_token"
        const val DEVICE_GRANT_TYPE = "urn:ietf:params:oauth:grant-type:device_code"
        const val REPOSITORY_ID = "1482182295"
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val TOKEN_REFRESH_SKEW_MS = 60_000L
    }
}

internal fun encodeGitHubFormBody(values: Map<String, String>): String =
    values.entries.joinToString("&") { (key, value) ->
        URLEncoder.encode(key, Charsets.UTF_8.name()) + "=" +
            URLEncoder.encode(value, Charsets.UTF_8.name())
    }

private class GitHubDeviceTokenStore(context: Context) {
    private val preferences = context.getSharedPreferences(
        "lotosi-github-device-auth-v1",
        Context.MODE_PRIVATE
    )

    fun read(): GitHubUserToken? = runCatching {
        val encoded = preferences.getString(ENCRYPTED_TOKEN_KEY, null) ?: return null
        val encrypted = Base64.decode(encoded, Base64.NO_WRAP)
        require(encrypted.size > GCM_IV_BYTES)
        val iv = encrypted.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = encrypted.copyOfRange(GCM_IV_BYTES, encrypted.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        val json = JSONObject(cipher.doFinal(ciphertext).toString(Charsets.UTF_8))
        GitHubUserToken(
            accessToken = json.getString("accessToken"),
            refreshToken = json.optString("refreshToken").takeIf { it.isNotBlank() },
            accessExpiresAtEpochMs = json.getLong("accessExpiresAtEpochMs"),
            refreshExpiresAtEpochMs = if (json.isNull("refreshExpiresAtEpochMs")) null
                else json.getLong("refreshExpiresAtEpochMs")
        )
    }.getOrNull()

    fun write(token: GitHubUserToken) {
        val json = JSONObject()
            .put("accessToken", token.accessToken)
            .put("refreshToken", token.refreshToken ?: JSONObject.NULL)
            .put("accessExpiresAtEpochMs", token.accessExpiresAtEpochMs)
            .put("refreshExpiresAtEpochMs", token.refreshExpiresAtEpochMs ?: JSONObject.NULL)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val ciphertext = cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8))
        val combined = cipher.iv + ciphertext
        val stored = Base64.encodeToString(combined, Base64.NO_WRAP)
        check(preferences.edit().putString(ENCRYPTED_TOKEN_KEY, stored).commit()) {
            "Không lưu được thông tin xác thực GitHub đã mã hóa."
        }
    }

    fun clear() {
        preferences.edit().remove(ENCRYPTED_TOKEN_KEY).commit()
    }

    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE)
        store.load(null)
        val existing = store.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "LOTOSI_GITHUB_DEVICE_TOKEN_AES_GCM_V1"
        const val ENCRYPTED_TOKEN_KEY = "encrypted_user_token"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
    }
}


internal fun isGitHubTokenRecoverable(token: GitHubUserToken, nowEpochMs: Long): Boolean {
    if (token.accessExpiresAtEpochMs > nowEpochMs) return true
    if (token.refreshToken.isNullOrBlank()) return false
    return token.refreshExpiresAtEpochMs?.let { it > nowEpochMs } ?: true
}
