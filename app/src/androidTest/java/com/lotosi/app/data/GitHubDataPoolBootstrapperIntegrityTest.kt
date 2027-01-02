package com.lotosi.app.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

@RunWith(AndroidJUnit4::class)
class GitHubDataPoolBootstrapperIntegrityTest {
    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun setUp() {
        context.deleteDatabase(DATABASE_NAME)
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        context.deleteDatabase(DATABASE_NAME)
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun rejectsArchiveWithWrongSha256WithoutRestoringOrPersistingCheckpoint() {
        val archiveBytes = "tampered-data-pool-archive".toByteArray()
        val manifestBytes = manifestJson(archiveBytes.size.toLong()).toByteArray()
        val releaseBytes = releaseJson(manifestBytes.size.toLong(), archiveBytes.size.toLong()).toByteArray()
        val client = GitHubAuthenticatedHttpClient { url ->
            when (url.path) {
                RELEASE_PATH -> FakeConnection(url, releaseBytes)
                "/repos/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/releases/assets/1001" ->
                    FakeConnection(url, manifestBytes)
                "/repos/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/releases/assets/1002" ->
                    FakeConnection(url, archiveBytes)
                else -> error("Unexpected GitHub request: $url")
            }
        }

        val history = SqliteCanonicalDrawHistoryRepository(context)
        try {
            val evidence = FileImmutableEvidenceRepository(
                java.io.File(context.filesDir, "bootstrap-integrity-test-evidence")
            )
            val raw = FileRawWebsiteCaptureRepository(
                java.io.File(context.filesDir, "bootstrap-integrity-test-raw")
            )
            val bootstrapper = GitHubDataPoolBootstrapper(
                context = context,
                historyRepository = history,
                evidenceRepository = evidence,
                rawCaptureRepository = raw,
                restoreCoordinator = LOTOSIBackupRestoreCoordinator(context, history),
                httpClient = client
            )

            val result = runCatching { bootstrapper.synchronizeLatestFromGitHub() }

            assertFalse("Tampered archive must be rejected", result.isSuccess)
            assertEquals(0, history.storageStats().recordCount)
            assertEquals(0, history.storageStats().evidenceReferenceCount)
            assertFalse(
                context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                    .contains("last_applied_archive_sha256")
            )
        } finally {
            history.close()
            java.io.File(context.filesDir, "bootstrap-integrity-test-evidence").deleteRecursively()
            java.io.File(context.filesDir, "bootstrap-integrity-test-raw").deleteRecursively()
        }
    }


    @Test
    fun rejectsReleaseAssetSizeMismatchBeforeDownloadingOrRestoring() {
        val archiveBytes = "valid-looking-data-pool".toByteArray()
        val manifestBytes = manifestJson(archiveBytes.size.toLong()).toByteArray()
        val releaseBytes = releaseJson(manifestBytes.size.toLong(), archiveBytes.size.toLong() + 1L).toByteArray()
        var archiveRequested = false
        val client = GitHubAuthenticatedHttpClient { url ->
            when (url.path) {
                RELEASE_PATH -> FakeConnection(url, releaseBytes)
                "/repos/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/releases/assets/1001" ->
                    FakeConnection(url, manifestBytes)
                "/repos/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/releases/assets/1002" -> {
                    archiveRequested = true
                    FakeConnection(url, archiveBytes)
                }
                else -> error("Unexpected GitHub request: $url")
            }
        }

        val history = SqliteCanonicalDrawHistoryRepository(context)
        try {
            val evidence = FileImmutableEvidenceRepository(
                java.io.File(context.filesDir, "bootstrap-size-test-evidence")
            )
            val raw = FileRawWebsiteCaptureRepository(
                java.io.File(context.filesDir, "bootstrap-size-test-raw")
            )
            val bootstrapper = GitHubDataPoolBootstrapper(
                context = context,
                historyRepository = history,
                evidenceRepository = evidence,
                rawCaptureRepository = raw,
                restoreCoordinator = LOTOSIBackupRestoreCoordinator(context, history),
                httpClient = client
            )

            val result = runCatching { bootstrapper.synchronizeLatestFromGitHub() }

            assertFalse("Asset size mismatch must be rejected", result.isSuccess)
            assertFalse("Archive bytes must not be requested after size mismatch", archiveRequested)
            assertEquals(0, history.storageStats().recordCount)
            assertEquals(0, history.storageStats().evidenceReferenceCount)
            assertFalse(
                context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                    .contains("last_applied_archive_sha256")
            )
        } finally {
            history.close()
            java.io.File(context.filesDir, "bootstrap-size-test-evidence").deleteRecursively()
            java.io.File(context.filesDir, "bootstrap-size-test-raw").deleteRecursively()
        }
    }

    @Test
    fun offlineGitHubFailurePropagatesWithoutMutatingCanonicalOrAdvancingCheckpoint() {
        val client = GitHubAuthenticatedHttpClient { url ->
            throw java.io.IOException("offline: unable to reach ${url.host}")
        }
        val history = SqliteCanonicalDrawHistoryRepository(context)
        val evidenceDirectory = java.io.File(context.filesDir, "bootstrap-offline-test-evidence")
        val rawDirectory = java.io.File(context.filesDir, "bootstrap-offline-test-raw")
        try {
            val evidence = FileImmutableEvidenceRepository(evidenceDirectory)
            val raw = FileRawWebsiteCaptureRepository(rawDirectory)
            val bootstrapper = GitHubDataPoolBootstrapper(
                context = context,
                historyRepository = history,
                evidenceRepository = evidence,
                rawCaptureRepository = raw,
                restoreCoordinator = LOTOSIBackupRestoreCoordinator(context, history),
                httpClient = client
            )

            val result = runCatching { bootstrapper.synchronizeLatestFromGitHub() }

            assertFalse("Offline GitHub request must fail and remain retryable", result.isSuccess)
            assertTrue(
                "Network exception must remain identifiable to WorkManager retry handling",
                result.exceptionOrNull() is java.io.IOException
            )
            assertEquals(0, history.storageStats().recordCount)
            assertEquals(0, history.storageStats().evidenceReferenceCount)
            assertEquals(0, evidence.storageStats().recordCount)
            assertEquals(0, raw.listCaptureIds().size)
            assertFalse(
                context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                    .contains("last_applied_archive_sha256")
            )
        } finally {
            history.close()
            evidenceDirectory.deleteRecursively()
            rawDirectory.deleteRecursively()
        }
    }

    private fun manifestJson(archiveBytes: Long): String = """
        {
          "format":"LOTOSI_DATA_POOL",
          "formatVersion":3,
          "status":"READY",
          "databaseSchemaVersion":5,
          "maximumRawDrawsPerStream":200,
          "minimumCanonicalDrawsPerStream":161,
          "canonicalHistoryPolicy":"FULL_VERIFIED_APPEND_ONLY",
          "trainingWindowDraws":161,
          "requiredQuorum":2,
          "activeSources":["XSKT_COM_VN","MINH_CHINH","MINH_NGOC_NET_VN","VIETVUDANH_GITHUB"],
          "sourceCommitSha":"0123456789abcdef0123456789abcdef01234567",
          "totalCanonicalRecords":805,
          "totalEvidenceReferences":1610,
          "evidenceMetadataRecordCount":1610,
          "rawEvidenceBlobCount":2,
          "archiveBytes":$archiveBytes,
          "archiveSha256":"0000000000000000000000000000000000000000000000000000000000000000",
          "downloadUrl":"https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/releases/download/data-pool-current/LOTOSI_DATA_POOL_integrity-test.zip",
          "streamCounts":{
            "POWER_6_55":161,
            "MAX_3D_PRO":161,
            "MEGA_6_45":161,
            "MAX_3D":161,
            "LOTTO_5_35":161
          }
        }
    """.trimIndent()

    private fun releaseJson(manifestBytes: Long, archiveBytes: Long): String = """
        {
          "tag_name":"data-pool-current",
          "draft":false,
          "prerelease":false,
          "assets":[
            {"id":1001,"name":"LOTOSI_DATA_POOL_MANIFEST.json","size":$manifestBytes,"state":"uploaded"},
            {"id":1002,"name":"LOTOSI_DATA_POOL_integrity-test.zip","size":$archiveBytes,"state":"uploaded"}
          ]
        }
    """.trimIndent()

    private class FakeConnection(
        url: URL,
        private val body: ByteArray
    ) : HttpURLConnection(url) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int = HTTP_OK
        override fun getContentLengthLong(): Long = body.size.toLong()
        override fun getInputStream(): InputStream = ByteArrayInputStream(body)
    }

    private companion object {
        const val DATABASE_NAME = "lotosi-canonical-history.db"
        const val PREFERENCES = "lotosi-github-data-pool-sync-v1"
        const val RELEASE_PATH =
            "/repos/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/releases/tags/data-pool-current"
    }
}
