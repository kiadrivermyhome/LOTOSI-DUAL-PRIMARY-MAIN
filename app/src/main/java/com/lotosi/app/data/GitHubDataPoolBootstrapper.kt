package com.lotosi.app.data

import android.content.Context
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URI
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
    val unparsedCaptureRecordCount: Int = 0,
    val unparsedRawBodyCount: Int = 0,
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
        private val ACTIVE_SOURCES = setOf("XSKT_COM_VN", "MINH_CHINH", "MINH_NGOC_NET_VN", "VIETVUDANH_GITHUB")
        private val SHA256 = Regex("[a-f0-9]{64}")
        private val COMMIT_SHA = Regex("[a-f0-9]{40}")

        fun parse(json: JSONObject): GitHubDataPoolManifest {
            require(json.optString("format") == "LOTOSI_DATA_POOL") { "Unsupported LOTOSI data-pool format." }
            val manifestVersion = json.optInt("formatVersion", -1)
            require(manifestVersion in 1..3) { "Unsupported LOTOSI data-pool manifest version." }
            require(json.optString("status") == "READY") { "GitHub data pool is not marked READY." }
            require(json.optInt("databaseSchemaVersion", -1) == 3) { "Data-pool SQLite schema is incompatible." }
            // RAW is a rolling intake window. Canonical History is append-only
            // and may exceed 200 because it accumulates verified device/GitHub history.
            require(json.optInt("maximumRawDrawsPerStream", -1) == 200) {
                "Data pool RAW intake window must be capped at 200 draws per stream."
            }
            require(json.optInt("trainingWindowDraws", -1) == 161) {
                "Data pool Training input window must be exactly 161 draws."
            }
            if (manifestVersion >= 3) {
                require(json.optInt("minimumCanonicalDrawsPerStream", -1) == 161 &&
                    json.optString("canonicalHistoryPolicy") == "FULL_VERIFIED_APPEND_ONLY") {
                    "Data pool must declare full append-only Canonical History with a 161-draw minimum."
                }
            } else {
                // Read existing v1/v2 releases without weakening their strict legacy contract.
                require(json.optInt("maximumDrawsPerStream", -1) == 161 &&
                    json.optInt("canonicalDrawsPerStream", -1) == 161) {
                    "Legacy Data Pool must declare the exact 161-draw Canonical contract."
                }
            }
            require(json.optInt("requiredQuorum", -1) == 2) { "Data pool quorum policy must be 2-of-4." }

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
                    val countValid = if (manifestVersion >= 3) count >= 161 else count == 161
                    require(countValid) {
                        "Data pool must contain at least 161 Canonical TRUE draws in ${scope}; observed $count."
                    }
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
            val unparsedCaptures = json.optInt("unparsedCaptureRecordCount", 0)
            val unparsedBodies = json.optInt("unparsedRawBodyCount", 0)
            require(unparsedCaptures >= 0 && unparsedBodies >= 0 &&
                (unparsedCaptures == 0 || unparsedBodies > 0)) {
                "Data-pool UNPARSED Raw Lake inventory counts are invalid."
            }
            val totalCountValid = if (manifestVersion >= 3) {
                totalRecords >= REQUIRED_STREAMS.size * 161
            } else {
                totalRecords == REQUIRED_STREAMS.size * 161
            }
            require(counts.values.sum() == totalRecords && totalCountValid) {
                "Data-pool Canonical totals do not match its five per-stream counts/minimum."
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
                unparsedCaptureRecordCount = unparsedCaptures,
                unparsedRawBodyCount = unparsedBodies,
                archiveBytes = archiveBytes,
                archiveSha256 = archiveSha,
                downloadUrl = url,
                streamCounts = counts
            )
        }

        private const val RELEASE_ASSET_PATH_PREFIX =
            "/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/releases/download/data-pool-current/"
        const val MAX_ARCHIVE_BYTES = 256L * 1024L * 1024L
    }
}

sealed interface GitHubDataPoolInstallResult {
    data class Installed(val recordCount: Int, val archiveSha256: String) : GitHubDataPoolInstallResult
    data class Updated(
        val canonicalRecordsAdded: Int,
        val evidenceReferencesAdded: Int,
        val recordCount: Int,
        val archiveSha256: String
    ) : GitHubDataPoolInstallResult
    data object AlreadyCurrent : GitHubDataPoolInstallResult
    data object NoPublishedPool : GitHubDataPoolInstallResult
    data object AlreadyHasLocalData : GitHubDataPoolInstallResult
}

class GitHubDataPoolBootstrapper(
    private val context: Context,
    private val historyRepository: SqliteCanonicalDrawHistoryRepository,
    private val evidenceRepository: FileImmutableEvidenceRepository,
    private val rawCaptureRepository: FileRawWebsiteCaptureRepository,
    private val restoreCoordinator: LOTOSIBackupRestoreCoordinator,
    private val httpClient: GitHubAuthenticatedHttpClient = GitHubAuthenticatedHttpClient()
) {
    /**
     * Public repositories can still be bootstrapped anonymously. When a user
     * has paired the app, the same GitHub App token is used for private Release
     * API requests. The token is never sent to redirected asset hosts.
     */

    /**
     * Always checks the current GitHub manifest. The ZIP is downloaded only when
     * its immutable SHA-256 revision differs from the last successfully applied
     * revision. All imports are append-only, including first installation.
     */
    fun synchronizeLatestFromGitHub(
        accessToken: String? = null
    ): GitHubDataPoolInstallResult {
        val currentHistory = historyRepository.storageStats()
        val currentEvidence = evidenceRepository.storageStats()
        val currentUnparsedCaptureCount = rawCaptureRepository.listCaptureIds().size
        val currentUnparsedBodyCount = rawCaptureRepository.bodyBlobCount()
        val localRecordCount = currentHistory.recordCount
        val firstInstall = localRecordCount == 0 &&
            currentHistory.evidenceReferenceCount == 0 &&
            currentHistory.auditAttemptCount == 0

        val release = try {
            fetchCurrentRelease(accessToken)
        } catch (error: java.io.IOException) {
            if (error.message.orEmpty().contains("HTTP 404")) {
                return GitHubDataPoolInstallResult.NoPublishedPool
            }
            throw explainGitHubAccessFailure(error, accessToken)
        }

        val manifestAsset = findUploadedAsset(release, MANIFEST_ASSET_NAME)
        require(manifestAsset.size in 1..MAX_MANIFEST_BYTES.toLong()) {
            "GitHub data-pool manifest asset has an invalid size."
        }
        val manifestBytes = fetchReleaseAssetBytes(manifestAsset.id, accessToken, MAX_MANIFEST_BYTES)
        val manifest = GitHubDataPoolManifest.parse(
            JSONObject(manifestBytes.toString(Charsets.UTF_8))
        )

        val preferences = context.getSharedPreferences(DATA_POOL_SYNC_PREFERENCES, Context.MODE_PRIVATE)
        val appliedSha = preferences.getString(LAST_APPLIED_ARCHIVE_SHA256, null)
        if (
            appliedSha == manifest.archiveSha256 &&
            localRecordCount >= manifest.totalCanonicalRecords &&
            currentHistory.evidenceReferenceCount >= manifest.totalEvidenceReferences &&
            currentEvidence.recordCount >= manifest.evidenceMetadataRecordCount &&
            currentEvidence.rawBlobCount >= manifest.rawEvidenceBlobCount &&
            currentUnparsedCaptureCount >= manifest.unparsedCaptureRecordCount &&
            currentUnparsedBodyCount >= manifest.unparsedRawBodyCount &&
            hasCompleteCanonicalStreamCoverage(manifest)
        ) {
            return GitHubDataPoolInstallResult.AlreadyCurrent
        }

        val workspace = File(context.cacheDir, "lotosi-data-pool-sync-" + UUID.randomUUID())
        check(workspace.mkdirs()) { "Cannot create data-pool staging directory." }
        val archive = File(workspace, "data-pool.zip")
        try {
            val archiveName = URI(manifest.downloadUrl).path.substringAfterLast('/')
            require(archiveName.isNotBlank() && archiveName.endsWith(".zip")) {
                "GitHub data-pool manifest contains an invalid archive asset name."
            }
            val archiveAsset = findUploadedAsset(release, archiveName)
            require(archiveAsset.size == manifest.archiveBytes) {
                "GitHub Release asset size differs from the Data Pool manifest."
            }
            downloadReleaseAssetToFile(archiveAsset.id, archive, manifest.archiveBytes, accessToken)
            require(sha256(archive) == manifest.archiveSha256) {
                "Downloaded GitHub Data Pool failed SHA-256 verification."
            }

            val merge = FileInputStream(archive).use { input ->
                restoreCoordinator.appendPublicDataPoolFrom(
                    source = input,
                    expectedArchiveSha256 = manifest.archiveSha256,
                    expectedCanonicalRecordCount = manifest.totalCanonicalRecords,
                    expectedEvidenceReferenceCount = manifest.totalEvidenceReferences,
                    expectedEvidenceMetadataRecordCount = manifest.evidenceMetadataRecordCount,
                    expectedRawEvidenceBlobCount = manifest.rawEvidenceBlobCount,
                    expectedUnparsedCaptureCount = manifest.unparsedCaptureRecordCount,
                    expectedUnparsedBodyCount = manifest.unparsedRawBodyCount,
                    evidenceRepository = evidenceRepository,
                    rawCaptureRepository = rawCaptureRepository
                )
            }

            val mergedHistory = historyRepository.storageStats()
            val mergedEvidence = evidenceRepository.storageStats()
            val mergedUnparsedCaptureCount = rawCaptureRepository.listCaptureIds().size
            val mergedUnparsedBodyCount = rawCaptureRepository.bodyBlobCount()
            require(mergedHistory.recordCount >= manifest.totalCanonicalRecords) {
                "Local Canonical History does not contain the complete published GitHub Data Pool."
            }
            require(hasCompleteCanonicalStreamCoverage(manifest)) {
                "Local Canonical History is missing one or more published product/slot streams; the Data Pool import is incomplete."
            }
            require(mergedHistory.evidenceReferenceCount >= manifest.totalEvidenceReferences) {
                "Local evidence references do not contain the complete published GitHub Data Pool."
            }
            require(
                mergedEvidence.recordCount >= manifest.evidenceMetadataRecordCount &&
                    mergedEvidence.rawBlobCount >= manifest.rawEvidenceBlobCount
            ) {
                "Local immutable evidence inventory does not contain the complete published GitHub Data Pool."
            }
            require(
                mergedUnparsedCaptureCount >= manifest.unparsedCaptureRecordCount &&
                    mergedUnparsedBodyCount >= manifest.unparsedRawBodyCount
            ) {
                "Local UNPARSED Raw Lake inventory does not contain the complete published GitHub Data Pool."
            }

            check(
                preferences.edit()
                    .putString(LAST_APPLIED_ARCHIVE_SHA256, manifest.archiveSha256)
                    .putString(LAST_APPLIED_SOURCE_COMMIT_SHA, manifest.sourceCommitSha)
                    .putLong(LAST_APPLIED_AT_EPOCH_MS, System.currentTimeMillis())
                    .commit()
            ) { "Could not persist the GitHub Data Pool sync checkpoint." }

            return if (firstInstall) {
                GitHubDataPoolInstallResult.Installed(
                    recordCount = mergedHistory.recordCount,
                    archiveSha256 = manifest.archiveSha256
                )
            } else {
                GitHubDataPoolInstallResult.Updated(
                    canonicalRecordsAdded = merge.canonicalRecordsAdded,
                    evidenceReferencesAdded = merge.evidenceReferencesAdded,
                    recordCount = mergedHistory.recordCount,
                    archiveSha256 = manifest.archiveSha256
                )
            }
        } catch (error: java.io.IOException) {
            throw explainGitHubAccessFailure(error, accessToken)
        } finally {
            archive.delete()
            workspace.deleteRecursively()
        }
    }

    /**
     * Aggregate record totals can hide a partial import when one product/slot is
     * short and another has extra rows. Validate each manifest stream separately.
     * LOTTO_5_35::ALL_SESSIONS intentionally includes both daily draw slots.
     * readHistory validates each returned TRUE row and its immutable evidence links.
     */
    private fun hasCompleteCanonicalStreamCoverage(
        manifest: GitHubDataPoolManifest
    ): Boolean {
        val actualCounts = manifest.streamCounts.keys.associateWith { streamKey ->
            val separator = streamKey.indexOf("::")
            if (separator <= 0 || separator == streamKey.lastIndex - 1) {
                0
            } else {
                val productId = streamKey.substring(0, separator)
                val streamSlot = streamKey.substring(separator + 2)
                val requestedSlot = streamSlot.takeUnless { it == "ALL_SESSIONS" }
                historyRepository.readHistory(
                    productId = productId,
                    drawSlot = requestedSlot
                ).size
            }
        }
        return CanonicalDataPoolStreamCoverage.isComplete(
            expectedCounts = manifest.streamCounts,
            actualCounts = actualCounts
        )
    }

    /** Kept as a compatibility entry point; it now refreshes an existing store too. */
    fun installIfLocalStoreIsEmpty(
        accessToken: String? = null
    ): GitHubDataPoolInstallResult = synchronizeLatestFromGitHub(accessToken)

    private fun fetchCurrentRelease(accessToken: String?): JSONObject {
        val connection = httpClient.openGet(
            RELEASE_API_URL,
            accessToken,
            "application/vnd.github+json"
        )
        val bytes = try {
            readBounded(connection.inputStream, MAX_RELEASE_RESPONSE_BYTES)
        } finally {
            connection.disconnect()
        }
        val release = JSONObject(bytes.toString(Charsets.UTF_8))
        require(release.optString("tag_name") == DATA_POOL_RELEASE_TAG) {
            "GitHub returned a different Release tag instead of the current LOTOSI Data Pool."
        }
        require(!release.optBoolean("draft", true) && !release.optBoolean("prerelease", true)) {
            "The LOTOSI Data Pool Release is not published."
        }
        return release
    }

    private fun findUploadedAsset(release: JSONObject, expectedName: String): ReleaseAsset {
        val assets = release.optJSONArray("assets")
            ?: error("GitHub Data Pool Release has no asset list.")
        val matches = (0 until assets.length()).mapNotNull { index ->
            val item = assets.optJSONObject(index) ?: return@mapNotNull null
            if (item.optString("name") != expectedName) return@mapNotNull null
            ReleaseAsset(
                id = item.optLong("id", -1L),
                name = item.optString("name"),
                size = item.optLong("size", -1L),
                state = item.optString("state")
            )
        }
        require(matches.size == 1) {
            "GitHub Data Pool Release must contain exactly one '$expectedName' asset."
        }
        return matches.single().also { asset ->
            require(asset.id > 0L && asset.size > 0L && asset.state == "uploaded") {
                "GitHub Data Pool Release asset is not fully uploaded."
            }
        }
    }

    private fun fetchReleaseAssetBytes(
        assetId: Long,
        accessToken: String?,
        maximumBytes: Int
    ): ByteArray {
        val connection = httpClient.openGet(
            releaseAssetApiUrl(assetId),
            accessToken,
            "application/octet-stream"
        )
        return try {
            val length = connection.contentLengthLong
            require(length < 0 || length in 1..maximumBytes.toLong()) {
                "GitHub data-pool manifest exceeds its size limit."
            }
            readBounded(connection.inputStream, maximumBytes)
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadReleaseAssetToFile(
        assetId: Long,
        destination: File,
        expectedBytes: Long,
        accessToken: String?
    ) {
        val connection = httpClient.openGet(
            releaseAssetApiUrl(assetId),
            accessToken,
            "application/octet-stream"
        )
        try {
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
                        require(total <= expectedBytes &&
                            total <= GitHubDataPoolManifest.MAX_ARCHIVE_BYTES) {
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

    private fun readBounded(input: java.io.InputStream, maximumBytes: Int): ByteArray {
        input.use { stream ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            var total = 0
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                total += read
                require(total <= maximumBytes) {
                    "GitHub Data Pool API response exceeds its configured size limit."
                }
                output.write(buffer, 0, read)
            }
            return output.toByteArray()
        }
    }

    private fun releaseAssetApiUrl(assetId: Long): String {
        require(assetId > 0L) { "GitHub Release asset ID is invalid." }
        return "$RELEASE_ASSETS_API_URL/$assetId"
    }

    private fun explainGitHubAccessFailure(
        error: java.io.IOException,
        accessToken: String?
    ): java.io.IOException {
        val message = error.message.orEmpty()
        return when {
            message.contains("HTTP 401") ->
                java.io.IOException(
                    "GitHub rejected the saved authorization. Reconnect LOTOSI to GitHub and retry.",
                    error
                )
            message.contains("HTTP 403") ->
                java.io.IOException(
                    "GitHub denied access to the LOTOSI Release. Check that the GitHub App is installed on this repository and has Contents: read permission.",
                    error
                )
            message.contains("HTTP 404") && accessToken.isNullOrBlank() ->
                java.io.IOException(
                    "LOTOSI Data Pool was not found or is private. For a Private repository, link LOTOSI to GitHub first and retry.",
                    error
                )
            message.contains("HTTP 404") ->
                java.io.IOException(
                    "LOTOSI Data Pool Release or asset was not found. Confirm that data-pool-current is published and the linked GitHub account can access this repository.",
                    error
                )
            else -> error
        }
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

    private data class ReleaseAsset(
        val id: Long,
        val name: String,
        val size: Long,
        val state: String
    )

    private companion object {
        const val DATA_POOL_RELEASE_TAG = "data-pool-current"
        const val MANIFEST_ASSET_NAME = "LOTOSI_DATA_POOL_MANIFEST.json"
        const val DATA_POOL_SYNC_PREFERENCES = "lotosi-github-data-pool-sync-v1"
        const val LAST_APPLIED_ARCHIVE_SHA256 = "last_applied_archive_sha256"
        const val LAST_APPLIED_SOURCE_COMMIT_SHA = "last_applied_source_commit_sha"
        const val LAST_APPLIED_AT_EPOCH_MS = "last_applied_at_epoch_ms"
        const val RELEASE_API_URL =
            "https://api.github.com/repos/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/releases/tags/data-pool-current"
        const val RELEASE_ASSETS_API_URL =
            "https://api.github.com/repos/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/releases/assets"
        const val MAX_MANIFEST_BYTES = 128 * 1024
        const val MAX_RELEASE_RESPONSE_BYTES = 512 * 1024
        const val COPY_BUFFER_BYTES = 64 * 1024
    }
}
