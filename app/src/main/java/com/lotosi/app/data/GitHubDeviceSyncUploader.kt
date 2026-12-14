package com.lotosi.app.data

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.UUID

data class LOTOSIDeviceSyncSnapshot(
    val archiveFile: File,
    val archiveSha256: String,
    val dataFingerprint: String,
    val canonicalRecordCount: Int,
    val evidenceReferenceCount: Int,
    val unparsedCaptureCount: Int = 0
)

class LOTOSIDeviceSyncSnapshotExporter(
    private val context: Context,
    private val historyRepository: SqliteCanonicalDrawHistoryRepository,
    private val evidenceRepository: FileImmutableEvidenceRepository,
    private val rawCaptureRepository: FileRawWebsiteCaptureRepository
) {
    fun createSnapshot(): LOTOSIDeviceSyncSnapshot {
        val stats = historyRepository.storageStats()
        require(stats.recordCount > 0 && stats.evidenceReferenceCount > 0) {
            "Chưa có lịch sử canonical và evidence để đồng bộ."
        }

        val token = UUID.randomUUID().toString()
        val database = File(context.cacheDir, "lotosi-device-sync-$token.db")
        val evidenceDirectory = File(context.cacheDir, "lotosi-device-sync-evidence-$token")
        val rawCaptureDirectory = File(context.cacheDir, "lotosi-device-sync-unparsed-$token")
        val archive = File(context.cacheDir, "lotosi-device-sync-$token.zip")

        try {
            historyRepository.createBackupSnapshot(database)
            check(evidenceDirectory.mkdirs()) { "Không tạo được vùng export evidence." }
            val exportedEvidenceCount = evidenceRepository.exportVerifiedFilesTo(evidenceDirectory)
            require(exportedEvidenceCount >= stats.evidenceReferenceCount) {
                "Không export đủ immutable evidence records cho đồng bộ."
            }
            check(rawCaptureDirectory.mkdirs()) { "Cannot create UNPARSED Raw Lake export directory." }
            val exportedUnparsedCaptureCount =
                rawCaptureRepository.exportVerifiedFilesTo(rawCaptureDirectory)
            require(exportedUnparsedCaptureCount == rawCaptureRepository.listCaptureIds().size) {
                "UNPARSED Raw Lake export inventory changed during snapshot creation."
            }

            val rawCaptureFiles = rawCaptureDirectory.listFiles().orEmpty()
                .filter { it.isFile }
                .sortedBy { it.name }
            sourceFiles += rawCaptureFiles.map { file ->
                LOTOSIBackupSourceFile(
                    archivePath = "app_files/master-raw-lake/unparsed-captures/${file.name}",
                    sourceFile = file
                )
            }

            val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            val versionCode = if (Build.VERSION.SDK_INT >= 28) {
                packageInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                packageInfo.versionCode.toLong()
            }
            val evidenceFiles = evidenceDirectory.listFiles().orEmpty()
                .filter { it.isFile }
                .sortedBy { it.name }
            val sourceFiles = mutableListOf(
                LOTOSIBackupSourceFile(
                    archivePath = "database/lotosi-canonical-history.db",
                    sourceFile = database
                )
            )
            sourceFiles += evidenceFiles.map { file ->
                LOTOSIBackupSourceFile(
                    archivePath = "app_files/master-raw-lake/verified-source-evidence/${file.name}",
                    sourceFile = file
                )
            }

            val summary = LOTOSIBackupArchiveBuilder().build(
                outputFile = archive,
                metadata = LOTOSIBackupArchiveMetadata(
                    createdAtUtc = DateTimeFormatter.ISO_INSTANT.format(Instant.now()),
                    appVersionName = packageInfo.versionName ?: "unknown",
                    appVersionCode = versionCode
                ),
                sourceFiles = sourceFiles
            )
            require(summary.archiveBytes > 0L && summary.archiveSha256.matches(SHA256_PATTERN))
            val fingerprint = buildDataFingerprint(database, evidenceFiles, rawCaptureFiles)
            return LOTOSIDeviceSyncSnapshot(
                archiveFile = archive,
                archiveSha256 = summary.archiveSha256,
                dataFingerprint = fingerprint,
                canonicalRecordCount = stats.recordCount,
                evidenceReferenceCount = stats.evidenceReferenceCount,
                unparsedCaptureCount = exportedUnparsedCaptureCount
            )
        } catch (error: Throwable) {
            archive.delete()
            throw error
        } finally {
            database.delete()
            evidenceDirectory.deleteRecursively()
            rawCaptureDirectory.deleteRecursively()
        }
    }

    private fun buildDataFingerprint(
        database: File,
        evidenceFiles: List<File>,
        rawCaptureFiles: List<File>
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(("database:" + sha256(database) + "\\n").toByteArray(Charsets.UTF_8))
        evidenceFiles.sortedBy { it.name }.forEach { file ->
            digest.update(("verified:" + file.name + ":" + sha256(file) + "\\n").toByteArray(Charsets.UTF_8))
        }
        rawCaptureFiles.sortedBy { it.name }.forEach { file ->
            digest.update(("unparsed:" + file.name + ":" + sha256(file) + "\\n").toByteArray(Charsets.UTF_8))
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        val SHA256_PATTERN = Regex("[a-f0-9]{64}")
    }
}

data class GitHubDeviceSyncUploadResult(
    val assetName: String,
    val assetId: Long,
    val archiveSha256: String,
    val alreadyUploaded: Boolean
)

class GitHubDeviceSyncUploader(
    private val context: Context,
    private val authRepository: GitHubAppDeviceFlowAuthRepository
) {
    suspend fun upload(snapshot: LOTOSIDeviceSyncSnapshot): GitHubDeviceSyncUploadResult {
        val token = requireNotNull(authRepository.getValidAccessToken()) {
            "Chưa kết nối GitHub hoặc phiên xác thực đã hết hạn."
        }
        val deviceId = getOrCreateDeviceId()
        val assetName = "LOTOSI_DEVICE_${deviceId}_${snapshot.dataFingerprint.take(20)}.zip"
        val release = getOrCreateInboxRelease(token)
        val assets = release.optJSONArray("assets") ?: JSONArray()
        val devicePrefix = "LOTOSI_DEVICE_${deviceId}_"
        val previousDeviceAssets = mutableListOf<JSONObject>()
        for (index in 0 until assets.length()) {
            val asset = assets.getJSONObject(index)
            val existingName = asset.optString("name")
            if (existingName == assetName) {
                dispatchIfNeeded(token, deviceId, assetName, snapshot.archiveSha256, snapshot.dataFingerprint)
                return GitHubDeviceSyncUploadResult(
                    assetName = assetName,
                    assetId = asset.getLong("id"),
                    archiveSha256 = snapshot.archiveSha256,
                    alreadyUploaded = true
                )
            }
            if (existingName.startsWith(devicePrefix)) previousDeviceAssets += asset
        }

        val uploaded = uploadReleaseAsset(
            token = token,
            uploadUrlTemplate = release.getString("upload_url"),
            assetName = assetName,
            file = snapshot.archiveFile
        )
        // The new full snapshot is durably uploaded before old snapshots from
        // this device are removed. If cleanup fails, server merge remains
        // idempotent because snapshots are monotonic full-history copies.
        previousDeviceAssets.forEach { oldAsset ->
            runCatching { deleteReleaseAsset(token, oldAsset.getLong("id")) }
        }
        dispatchIfNeeded(token, deviceId, assetName, snapshot.archiveSha256, snapshot.dataFingerprint)
        return GitHubDeviceSyncUploadResult(
            assetName = assetName,
            assetId = uploaded.getLong("id"),
            archiveSha256 = snapshot.archiveSha256,
            alreadyUploaded = false
        )
    }

    private fun getOrCreateInboxRelease(token: String): JSONObject {
        val url = "$API_BASE/repos/$REPOSITORY/releases/tags/$INBOX_TAG"
        val existing = apiJson("GET", url, token, null, allowNotFound = true)
        if (existing != null) return existing

        val body = JSONObject()
            .put("tag_name", INBOX_TAG)
            .put("name", "LOTOSI Device Sync Inbox")
            .put(
                "body",
                "Latest full-history snapshot per user-authorized LOTOSI Android device. " +
                    "GitHub Actions validates and append-merges snapshots before publishing the canonical data pool."
            )
            .put("draft", false)
            .put("prerelease", true)
            .put("make_latest", "false")
        return requireNotNull(
            apiJson("POST", "$API_BASE/repos/$REPOSITORY/releases", token, body)
        ) { "Không tạo được GitHub Device Sync Inbox Release." }
    }

    private fun uploadReleaseAsset(
        token: String,
        uploadUrlTemplate: String,
        assetName: String,
        file: File
    ): JSONObject {
        val base = uploadUrlTemplate.substringBefore("{")
        val uri = URI(base)
        require(uri.scheme == "https" && uri.host == "uploads.github.com" &&
            uri.path.startsWith("/repos/$REPOSITORY/releases/")) {
            "GitHub Release asset upload URL is not allowlisted."
        }
        val uploadUrl = base + "?name=" + encode(assetName)
        val connection = (URL(uploadUrl).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = UPLOAD_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("Content-Type", "application/zip")
            setRequestProperty("User-Agent", "LOTOSI-Android")
            setFixedLengthStreamingMode(file.length())
        }
        try {
            FileInputStream(file).use { input ->
                connection.outputStream.use { output ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read > 0) output.write(buffer, 0, read)
                    }
                }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            check(status == HttpURLConnection.HTTP_CREATED) {
                "GitHub nhận gói đồng bộ thất bại: HTTP $status $body"
            }
            return JSONObject(body)
        } finally {
            connection.disconnect()
        }
    }

    private fun deleteReleaseAsset(token: String, assetId: Long) {
        require(assetId > 0L) { "Invalid GitHub inbox asset ID." }
        apiJson(
            "DELETE",
            "$API_BASE/repos/$REPOSITORY/releases/assets/$assetId",
            token,
            null
        )
    }
    private fun dispatchIfNeeded(
        token: String,
        deviceId: String,
        assetName: String,
        archiveSha256: String,
        dataFingerprint: String
    ) {
        val preferences = context.getSharedPreferences(DEVICE_PREFS, Context.MODE_PRIVATE)
        val dispatchKey = "last_dispatched_fingerprint_$deviceId"
        if (preferences.getString(dispatchKey, null) == dataFingerprint) return
        dispatchSyncEvent(token, deviceId, assetName, archiveSha256)
        check(preferences.edit().putString(dispatchKey, dataFingerprint).commit()) {
            "Không lưu được dấu xác nhận đồng bộ GitHub."
        }
    }
    private fun dispatchSyncEvent(
        token: String,
        deviceId: String,
        assetName: String,
        archiveSha256: String
    ) {
        val payload = JSONObject()
            .put("event_type", "lotosi-device-sync-uploaded")
            .put(
                "client_payload",
                JSONObject()
                    .put("device_id", deviceId)
                    .put("asset_name", assetName)
                    .put("archive_sha256", archiveSha256)
            )
        apiJson("POST", "$API_BASE/repos/$REPOSITORY/dispatches", token, payload)
    }

    private fun apiJson(
        method: String,
        url: String,
        token: String,
        body: JSONObject?,
        allowNotFound: Boolean = false
    ): JSONObject? {
        val uri = URI(url)
        require(uri.scheme == "https" && uri.host == "api.github.com" &&
            uri.path.startsWith("/repos/$REPOSITORY/")) {
            "GitHub API endpoint is outside the LOTOSI repository allowlist."
        }
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = body != null
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "LOTOSI-Android")
            if (body != null) setRequestProperty("Content-Type", "application/json")
        }
        try {
            if (body != null) {
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            if (allowNotFound && status == HttpURLConnection.HTTP_NOT_FOUND) return null
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            check(status in 200..299) { "GitHub API request failed: HTTP $status $response" }
            return if (response.isBlank()) JSONObject() else JSONObject(response)
        } finally {
            connection.disconnect()
        }
    }

    private fun getOrCreateDeviceId(): String {
        val prefs = context.getSharedPreferences(DEVICE_PREFS, Context.MODE_PRIVATE)
        prefs.getString(DEVICE_ID_KEY, null)?.let { return it }
        val created = UUID.randomUUID().toString().replace("-", "")
        check(prefs.edit().putString(DEVICE_ID_KEY, created).commit()) {
            "Không lưu được định danh thiết bị."
        }
        return created
    }

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    private companion object {
        const val REPOSITORY = "kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN"
        const val INBOX_TAG = "phone-sync-inbox"
        const val API_BASE = "https://api.github.com"
        const val DEVICE_PREFS = "lotosi-github-device-sync-v1"
        const val DEVICE_ID_KEY = "device_id"
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val UPLOAD_TIMEOUT_MS = 180_000
        const val COPY_BUFFER_BYTES = 64 * 1024
    }
}
