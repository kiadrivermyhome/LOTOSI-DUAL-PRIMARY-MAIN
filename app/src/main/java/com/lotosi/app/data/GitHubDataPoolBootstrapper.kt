package com.lotosi.app.data

import android.content.Context
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.UUID

data class GitHubDataPoolManifest(
    val sourceCommitSha: String,
    val databaseSchemaVersion: Int,
    val minimumDrawsPerStream: Int,
    val totalCanonicalRecords: Int,
    val totalEvidenceReferences: Int,
    val evidenceMetadataRecordCount: Int,
    val rawEvidenceBlobCount: Int,
    val archiveBytes: Long,
    val archiveSha256: String,
    val downloadUrl: String,
    val streamCounts: Map<String, Int>
) {
    companion object {
        private val REQUIRED_STREAMS = setOf(
            "POWER_6_55::EVENING",
            "MAX_3D_PRO::EVENING",
            "MEGA_6_45::EVENING",
            "MAX_3D::EVENING",
            "LOTTO_5_35::ALL_SESSIONS"
        )
        private val ACTIVE_SOURCES = setOf("XSKT_COM_VN", "MINH_CHINH", "MINH_NGOC_NET_VN")
        private val SHA256 = Regex("[a-f0-9]{64}")
        private val COMMIT_SHA = Regex("[a-f0-9]{40}")

        fun parse(json: JSONObject): GitHubDataPoolManifest {
            require(json.optString("format") == "LOTOSI_DATA_POOL") { "Unsupported LOTOSI data-pool format." }
            require(json.optInt("formatVersion", -1) == 1) { "Unsupported LOTOSI data-pool manifest version." }
            require(json.optString("status") == "READY") { "GitHub data pool is not marked READY." }
            require(json.optInt("databaseSchemaVersion", -1) == 3) { "Data-pool SQLite schema is incompatible." }
            require(json.optInt("minimumDrawsPerStream", -1) == 161) { "Data pool does not declare the required 161 draws." }
            require(json.optInt("requiredQuorum", -1) == 2) { "Data pool quorum policy must remain 2-of-3." }

            val sourceArray = json.getJSONArray("activeSources")
            val sources = (0 until sourceArray.length()).map { sourceArray.getString(it) }.toSet()
            require(sources == ACTIVE_SOURCES && sourceArray.length() == ACTIVE_SOURCES.size) {
                "Data pool contains an unexpected active provider set."
            }

            val countsJson = json.getJSONObject("streamCounts")
            val keys = countsJson.keys().asSequence().toSet()
            require(keys == REQUIRED_STREAMS) { "Data-pool manifest must enumerate exactly five product streams." }
            val counts = REQUIRED_STREAMS.associateWith { scope ->
                countsJson.getInt(scope).also { count ->
                    require(count == 161) { "Data pool must contain exactly 161 consecutive draws for ${scope}: $count/161." }
                }
            }

            val sourceCommit = json.optString("sourceCommitSha")
            require(COMMIT_SHA.matches(sourceCommit)) { "Data-pool source commit is invalid." }
            val archiveSha = json.optString("archiveSha256")
            require(SHA256.matches(archiveSha)) { "Data-pool archive SHA-256 is invalid." }
            val archiveBytes = json.optLong("archiveBytes", -1L)
            require(archiveBytes in 1..MAX_ARCHIVE_BYTES) { "Data-pool archive size is outside the supported limit." }

            val url = json.optString("downloadUrl")
            val uri = URI(url)
            require(uri.scheme == "https" && uri.host == "github.com" && uri.rawUserInfo == null) {
                "Data-pool download URL must use HTTPS on github.com."
            }
            require(uri.path.startsWith(RELEASE_ASSET_PATH_PREFIX) &&
                uri.path.endsWith(".zip") && !uri.path.contains("..")) {
                "Data-pool asset URL is outside the approved LOTOSI Release path."
            }

            val totalRecords = json.optInt("totalCanonicalRecords", -1)
            val totalEvidence = json.optInt("totalEvidenceReferences", -1)
            val metadataRecords = json.optInt("evidenceMetadataRecordCount", -1)
            val rawBlobs = json.optInt("rawEvidenceBlobCount", -1)
            require(totalRecords == REQUIRED_STREAMS.size * 161 &&
                counts.values.sum() == totalRecords) {
                "Data-pool canonical record totals do not match exactly five 161-draw product streams."
            }
            require(totalEvidence >= totalRecords * 2 &&
                metadataRecords >= totalEvidence && rawBlobs > 0) {
                "Data-pool immutable evidence metadata/raw-blob inventory is incomplete."
            }

            return GitHubDataPoolManifest(
                sourceCommitSha = sourceCommit,
                databaseSchemaVersion = 3,
                minimumDrawsPerStream = 161,
                totalCanonicalRecords = totalRecords,
                totalEvidenceReferences = totalEvidence,
                evidenceMetadataRecordCount = metadataRecords,
                rawEvidenceBlobCount = rawBlobs,
                archiveBytes = archiveBytes,
                archiveSha256 = archiveSha,
                downloadUrl = url,
                streamCounts = counts
            )
        }

        private const val RELEASE_ASSET_PATH_PREFIX =
            "/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/releases/download/data-pool-current/"
        const val MANIFEST_URL =
            "https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/releases/download/data-pool-current/LOTOSI_DATA_POOL_MANIFEST.json"
        const val MAX_ARCHIVE_BYTES = 256L * 1024L * 1024L
    }
}

sealed interface GitHubDataPoolInstallResult {
    data class Installed(val recordCount: Int, val archiveSha256: String) : GitHubDataPoolInstallResult
    data object AlreadyHasLocalData : GitHubDataPoolInstallResult
}

class GitHubDataPoolBootstrapper(
    private val context: Context,
    private val historyRepository: SqliteCanonicalDrawHistoryRepository,
    private val evidenceRepository: FileImmutableEvidenceRepository,
    private val restoreCoordinator: LOTOSIBackupRestoreCoordinator
) {
    fun installIfLocalStoreIsEmpty(): GitHubDataPoolInstallResult {
        val currentHistory = historyRepository.storageStats()
        val currentEvidence = evidenceRepository.storageStats()
        if (currentHistory.recordCount > 0 ||
            currentHistory.evidenceReferenceCount > 0 ||
            currentHistory.auditAttemptCount > 0 ||
            currentEvidence.recordCount > 0 ||
            currentEvidence.rawBlobCount > 0
        ) {
            return GitHubDataPoolInstallResult.AlreadyHasLocalData
        }

        val workspace = File(context.cacheDir, "lotosi-data-pool-" + UUID.randomUUID())
        check(workspace.mkdirs()) { "Cannot create data-pool staging directory." }
        val archive = File(workspace, "data-pool.zip")
        try {
            val manifestBytes = fetchBytes(GitHubDataPoolManifest.MANIFEST_URL, MAX_MANIFEST_BYTES)
            val manifest = GitHubDataPoolManifest.parse(JSONObject(manifestBytes.toString(Charsets.UTF_8)))
            downloadToFile(manifest.downloadUrl, archive, manifest.archiveBytes)
            require(sha256(archive) == manifest.archiveSha256) {
                "Downloaded GitHub data pool failed SHA-256 verification."
            }
            FileInputStream(archive).use {
                restoreCoordinator.restorePublicDataPoolFrom(
                    it,
                    manifest.archiveSha256,
                    manifest.totalCanonicalRecords,
                    manifest.totalEvidenceReferences
                )
            }

            val restored = historyRepository.storageStats()
            require(restored.recordCount == manifest.totalCanonicalRecords) {
                "Imported canonical record count differs from the verified GitHub manifest."
            }
            require(restored.evidenceReferenceCount == manifest.totalEvidenceReferences) {
                "Imported evidence reference count differs from the verified GitHub manifest."
            }
            return GitHubDataPoolInstallResult.Installed(
                recordCount = restored.recordCount,
                archiveSha256 = manifest.archiveSha256
            )
        } finally {
            archive.delete()
            workspace.deleteRecursively()
        }
    }

    private fun fetchBytes(url: String, maximumBytes: Int): ByteArray {
        val uri = URI(url)
        require(uri.scheme == "https" && uri.host == "github.com") {
            "Only the approved GitHub data-pool endpoint is allowed."
        }
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            require(connection.responseCode == HttpURLConnection.HTTP_OK) {
                "GitHub data-pool manifest request returned HTTP ${connection.responseCode}."
            }
            validateFinalHost(connection.url.host)
            val length = connection.contentLengthLong
            require(length < 0 || length in 1..maximumBytes.toLong()) {
                "GitHub data-pool manifest exceeds its size limit."
            }
            return connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    total += read
                    require(total <= maximumBytes) { "GitHub data-pool manifest exceeds its size limit." }
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadToFile(url: String, destination: File, expectedBytes: Long) {
        val uri = URI(url)
        require(uri.scheme == "https" && uri.host == "github.com" &&
            uri.path.startsWith("/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/releases/download/data-pool-current/") &&
            uri.path.endsWith(".zip")) {
            "GitHub data-pool bundle URL is not allowlisted."
        }
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("Accept", "application/octet-stream")
        }
        try {
            require(connection.responseCode == HttpURLConnection.HTTP_OK) {
                "GitHub data-pool bundle request returned HTTP ${connection.responseCode}."
            }
            validateFinalHost(connection.url.host)
            val contentLength = connection.contentLengthLong
            require(contentLength < 0 || contentLength == expectedBytes) {
                "GitHub data-pool Content-Length differs from the manifest."
            }
            var total = 0L
            FileOutputStream(destination).use { output ->
                BufferedInputStream(connection.inputStream).use { input ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        total += read
                        require(total <= expectedBytes && total <= GitHubDataPoolManifest.MAX_ARCHIVE_BYTES) {
                            "Downloaded data pool exceeds its declared size."
                        }
                        output.write(buffer, 0, read)
                    }
                }
                output.fd.sync()
            }
            require(total == expectedBytes && destination.isFile) {
                "Downloaded data-pool byte count differs from the manifest."
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun validateFinalHost(host: String) {
        val allowed = setOf(
            "github.com",
            "release-assets.githubusercontent.com",
            "objects.githubusercontent.com"
        )
        require(host.lowercase() in allowed) { "GitHub redirected the data-pool request to an unapproved host." }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        BufferedInputStream(FileInputStream(file)).use { input ->
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val MAX_MANIFEST_BYTES = 128 * 1024
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 90_000
        const val COPY_BUFFER_BYTES = 64 * 1024
    }
}
