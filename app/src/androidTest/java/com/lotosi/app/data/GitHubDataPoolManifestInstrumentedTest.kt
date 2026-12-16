package com.lotosi.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GitHubDataPoolManifestInstrumentedTest {

    private fun manifest(): JSONObject = JSONObject(
        """
        {
          "format":"LOTOSI_DATA_POOL",
          "formatVersion":1,
          "status":"READY",
          "databaseSchemaVersion":3,
          "maximumDrawsPerStream":200,
          "requiredQuorum":2,
          "activeSources":["XSKT_COM_VN","MINH_CHINH","MINH_NGOC_NET_VN","VIETVUDANH_GITHUB"],
          "sourceCommitSha":"0123456789abcdef0123456789abcdef01234567",
          "totalCanonicalRecords":805,
          "totalEvidenceReferences":1610,
          "evidenceMetadataRecordCount":1610,
          "rawEvidenceBlobCount":1932,
          "archiveBytes":1024,
          "archiveSha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
          "downloadUrl":"https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/releases/download/data-pool-current/LOTOSI_DATA_POOL_test.zip",
          "streamCounts":{
            "POWER_6_55::EVENING":161,
            "MAX_3D_PRO::EVENING":161,
            "MEGA_6_45::EVENING":161,
            "MAX_3D::EVENING":161,
            "LOTTO_5_35::ALL_SESSIONS":161
          }
        }
        """.trimIndent()
    )

    @Test
    fun acceptsFiveStreamsWithoutAnyMinimumDepthGate() {
        val parsed = GitHubDataPoolManifest.parse(manifest())
        assertEquals(805, parsed.totalCanonicalRecords)
        assertEquals(5, parsed.streamCounts.size)
        assertTrue(parsed.streamCounts.values.all { it in 0..200 })
        assertEquals(0, parsed.minimumDrawsPerStream)
    }

    @Test
    fun acceptsRetainedHistoryUpToThe200DrawLimit() {
        val json = manifest()
        json.getJSONObject("streamCounts").put("LOTTO_5_35::ALL_SESSIONS", 162)
        json.put("totalCanonicalRecords", 806)
        json.put("totalEvidenceReferences", 1612)
        json.put("evidenceMetadataRecordCount", 1612)
        val parsed = GitHubDataPoolManifest.parse(json)
        assertEquals(806, parsed.totalCanonicalRecords)
        assertEquals(162, parsed.streamCounts["LOTTO_5_35::ALL_SESSIONS"])
    }

    @Test
    fun acceptsPoolWhenCombinedLottoStreamHasOnly160Draws() {
        val json = manifest()
        json.getJSONObject("streamCounts").put("LOTTO_5_35::ALL_SESSIONS", 160)
        json.put("totalCanonicalRecords", 804)
        val parsed = GitHubDataPoolManifest.parse(json)
        assertEquals(160, parsed.streamCounts["LOTTO_5_35::ALL_SESSIONS"])
    }

    @Test
    fun rejectsUnapprovedProviderSet() {
        val json = manifest()
        json.getJSONArray("activeSources").put("UNAPPROVED_PROVIDER")
        val rejected = runCatching { GitHubDataPoolManifest.parse(json) }.isFailure
        assertTrue(rejected)
    }

    @Test
    fun rejectsExternalDownloadUrl() {
        val json = manifest()
        json.put("downloadUrl", "https://example.com/LOTOSI_DATA_POOL.zip")
        val rejected = runCatching { GitHubDataPoolManifest.parse(json) }.isFailure
        assertTrue(rejected)
    }

    @Test
    fun acceptsVersionTwoManifestWithSeparateUnparsedRawLakeInventory() {
        val json = manifest()
            .put("formatVersion", 2)
            .put("unparsedCaptureRecordCount", 321)
            .put("unparsedRawBodyCount", 288)

        val parsed = GitHubDataPoolManifest.parse(json)

        assertEquals(321, parsed.unparsedCaptureRecordCount)
        assertEquals(288, parsed.unparsedRawBodyCount)
        assertEquals(805, parsed.totalCanonicalRecords)
        assertEquals(1_610, parsed.totalEvidenceReferences)
    }

    @Test
    fun rejectsUnparsedCaptureManifestWithNoBodyBlobs() {
        val json = manifest()
            .put("formatVersion", 2)
            .put("unparsedCaptureRecordCount", 1)
            .put("unparsedRawBodyCount", 0)

        assertTrue(runCatching { GitHubDataPoolManifest.parse(json) }.isFailure)
    }

    @Test
    fun rejectsNegativeUnparsedRawLakeCounts() {
        val json = manifest()
            .put("formatVersion", 2)
            .put("unparsedCaptureRecordCount", -1)
            .put("unparsedRawBodyCount", 1)

        assertTrue(runCatching { GitHubDataPoolManifest.parse(json) }.isFailure)
    }


}
