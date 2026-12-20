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
          "formatVersion":3,
          "status":"READY",
          "databaseSchemaVersion":3,
          "maximumRawDrawsPerStream":200,
          "minimumCanonicalDrawsPerStream":161,
          "canonicalHistoryPolicy":"FULL_VERIFIED_APPEND_ONLY",
          "trainingWindowDraws":161,
          "requiredQuorum":2,
          "activeSources":["XSKT_COM_VN","MINH_CHINH","MINH_NGOC_NET_VN","VIETVUDANH_GITHUB"],
          "sourceCommitSha":"0123456789abcdef0123456789abcdef01234567",
          "totalCanonicalRecords":931,
          "totalEvidenceReferences":1862,
          "evidenceMetadataRecordCount":1862,
          "rawEvidenceBlobCount":2200,
          "archiveBytes":1024,
          "archiveSha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
          "downloadUrl":"https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/releases/download/data-pool-current/LOTOSI_DATA_POOL_test.zip",
          "streamCounts":{
            "POWER_6_55::EVENING":180,
            "MAX_3D_PRO::EVENING":161,
            "MEGA_6_45::EVENING":200,
            "MAX_3D::EVENING":190,
            "LOTTO_5_35::ALL_SESSIONS":200
          }
        }
        """.trimIndent()
    )

    private fun legacyManifest(): JSONObject {
        val json = manifest()
        val counts = json.getJSONObject("streamCounts")
        for (scope in listOf(
            "POWER_6_55::EVENING",
            "MAX_3D_PRO::EVENING",
            "MEGA_6_45::EVENING",
            "MAX_3D::EVENING",
            "LOTTO_5_35::ALL_SESSIONS"
        )) counts.put(scope, 161)
        return json
            .put("formatVersion", 2)
            .put("maximumDrawsPerStream", 161)
            .put("canonicalDrawsPerStream", 161)
            .put("totalCanonicalRecords", 805)
            .put("totalEvidenceReferences", 1610)
            .put("evidenceMetadataRecordCount", 1610)
            .also {
                it.remove("minimumCanonicalDrawsPerStream")
                it.remove("canonicalHistoryPolicy")
            }
    }

    @Test
    fun acceptsFullCanonicalHistoryAbove161WhileTrainingWindowRemains161() {
        val parsed = GitHubDataPoolManifest.parse(manifest())
        assertEquals(931, parsed.totalCanonicalRecords)
        assertEquals(5, parsed.streamCounts.size)
        assertTrue(parsed.streamCounts.values.all { it >= 161 })
        assertEquals(161, parsed.minimumDrawsPerStream)
    }

    @Test
    fun acceptsCanonicalHistoryAboveThePerRunRawIntakeLimit() {
        val json = manifest()
            .put("totalCanonicalRecords", 1_131)
            .put("totalEvidenceReferences", 2_262)
            .put("evidenceMetadataRecordCount", 2_262)
        json.getJSONObject("streamCounts").put("MEGA_6_45::EVENING", 400)
        assertEquals(1_131, GitHubDataPoolManifest.parse(json).totalCanonicalRecords)
    }

    @Test
    fun rejectsCanonicalStreamBelow161() {
        val json = manifest()
        json.getJSONObject("streamCounts").put("LOTTO_5_35::ALL_SESSIONS", 160)
        json.put("totalCanonicalRecords", 804)
        assertTrue(runCatching { GitHubDataPoolManifest.parse(json) }.isFailure)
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
        val json = legacyManifest()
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
        val json = legacyManifest()
            .put("unparsedCaptureRecordCount", 1)
            .put("unparsedRawBodyCount", 0)

        assertTrue(runCatching { GitHubDataPoolManifest.parse(json) }.isFailure)
    }

    @Test
    fun rejectsNegativeUnparsedRawLakeCounts() {
        val json = legacyManifest()
            .put("unparsedCaptureRecordCount", -1)
            .put("unparsedRawBodyCount", 1)

        assertTrue(runCatching { GitHubDataPoolManifest.parse(json) }.isFailure)
    }


}
