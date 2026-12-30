package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.SourceObservation
import com.lotosi.app.domain.StoredSourceEvidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.time.Instant

class MasterRawLakeStorageTest {

    @Test
    fun migratesLegacyEvidenceAndUnparsedCapturesLosslesslyIntoTypedNamespaces() {
        val filesDirectory = Files.createTempDirectory("lotosi-master-raw-lake").toFile()
        try {
            val legacyEvidenceDirectory = File(filesDirectory, "immutable-source-evidence")
            val legacyCaptureDirectory = File(filesDirectory, "raw-website-captures")
            val legacyEvidence = FileImmutableEvidenceRepository(legacyEvidenceDirectory)
            val legacyCapture = FileRawWebsiteCaptureRepository(legacyCaptureDirectory)

            val evidenceBody = "verified-source-response".toByteArray()
            val evidenceDigest = sha256(evidenceBody)
            val drawIdentity = DrawIdentity(
                productId = "MEGA_6_45",
                drawId = "01601",
                drawAt = Instant.parse("2026-12-10T11:00:00Z"),
                drawSlot = "EVENING"
            )
            val evidence = StoredSourceEvidence(
                observation = SourceObservation(
                    source = PrimarySource.XSKT_COM_VN,
                    identity = drawIdentity,
                    normalizedResult = "01,02,03,04,05,06",
                    retrievedAt = Instant.parse("2026-12-10T11:15:00Z"),
                    parserVersion = "master-raw-lake-migration-test-v1",
                    sha256 = evidenceDigest
                ),
                sourceUrl = "https://xskt.com.vn/results/01601",
                rawEvidence = evidenceBody,
                requestedUrl = "https://xskt.com.vn/results/01601",
                httpStatusCode = 200,
                responseHeaders = mapOf("content-type" to "text/html")
            )
            val evidenceId = legacyEvidence.append(evidence)

            val unparsedBody = "<html>UNPARSED source capture</html>".toByteArray()
            val capture = RawWebsiteCapture(
                requestedUrl = "https://xskt.com.vn/xsmega645/200-ngay",
                finalUrl = "https://xskt.com.vn/xsmega645/200-ngay",
                retrievedAt = Instant.parse("2026-12-14T02:00:00Z"),
                httpStatus = 200,
                contentType = "text/html",
                responseHeaders = mapOf("content-type" to "text/html"),
                body = unparsedBody,
                sha256 = sha256(unparsedBody),
                source = PrimarySource.XSKT_COM_VN,
                productId = "MEGA_6_45",
                role = RawWebsiteCaptureRole.DISCOVERY_INDEX,
                identity = null
            )
            val captureId = legacyCapture.append(capture)

            val master = MasterRawLakeStorage(filesDirectory)

            assertEquals(
                evidenceId,
                master.immutableEvidenceRepository.listRecordIds().single()
            )
            val migratedEvidence = master.immutableEvidenceRepository.read(evidenceId)
            assertNotNull(migratedEvidence)
            assertEquals(evidence.observation, migratedEvidence!!.observation)
            assertTrue(evidence.rawEvidence.contentEquals(migratedEvidence.rawEvidence))

            assertEquals(captureId, master.rawWebsiteCaptureRepository.listCaptureIds().single())
            val migratedCapture = master.rawWebsiteCaptureRepository.read(captureId)
            assertNotNull(migratedCapture)
            assertEquals(capture.requestedUrl, migratedCapture!!.requestedUrl)
            assertTrue(capture.body.contentEquals(migratedCapture.body))

            assertTrue(master.verifiedEvidenceDirectory.isDirectory)
            assertTrue(master.unparsedCaptureDirectory.isDirectory)
            assertFalse(legacyEvidenceDirectory.exists())
            // RAW migration is copy + read-back only. Keep the legacy source
            // until a separately audited cleanup is explicitly approved.
            assertTrue(legacyCaptureDirectory.isDirectory)
            assertNotNull(legacyCapture.read(captureId))
            assertTrue(File(legacyCaptureDirectory, "$captureId.capture").isFile)
        } finally {
            filesDirectory.deleteRecursively()
        }
    }

    @Test
    fun preservesUnknownLegacyFilesInsteadOfDeletingUnverifiedBytes() {
        val filesDirectory = Files.createTempDirectory("lotosi-master-raw-lake-unknown").toFile()
        try {
            val legacy = File(filesDirectory, "raw-website-captures")
            check(legacy.mkdirs())
            val temporary = File(legacy, ".interrupted-write.tmp")
            temporary.writeText("unverified bytes")

            val master = MasterRawLakeStorage(filesDirectory)

            assertTrue(temporary.isFile)
            assertEquals(0, master.rawWebsiteCaptureRepository.listCaptureIds().size)
        } finally {
            filesDirectory.deleteRecursively()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
