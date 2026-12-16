package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.SourceObservation
import com.lotosi.app.domain.StoredSourceEvidence
import org.junit.Assert.*
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.Rule
import java.security.MessageDigest
import java.time.Instant

class FileImmutableEvidenceRepositoryTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private fun record(raw: ByteArray = "source bytes".toByteArray()): StoredSourceEvidence {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw)
            .joinToString("") { "%02x".format(it) }
        val identity = DrawIdentity(
            "MEGA_6_45", "mega-2026-12-02",
            Instant.parse("2026-12-02T11:00:00.987654321Z"), "EVENING"
        )
        return StoredSourceEvidence(
            SourceObservation(
                PrimarySource.XSKT_COM_VN, identity, "1,2,3,4,5,6",
                Instant.parse("2026-12-02T11:30:00.123456789Z"), "fixture-v1", digest
            ),
            "https://xskt.com.vn/result",
            raw,
            requestedUrl = "https://xskt.com.vn/start",
            httpStatusCode = 200,
            responseHeaders = mapOf(
                "content-type" to "text/html; charset=UTF-8",
                "etag" to "\"fixture-v1\"",
                "age" to "710"
            )
        )
    }

    @Test fun appendAndReadPreservesRawEvidenceAndIdentity() {
        val repository = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val original = record()
        val id = repository.append(original)
        val restored = repository.read(id)!!
        assertArrayEquals(original.rawEvidence, restored.rawEvidence)
        assertEquals(original.observation, restored.observation)
        assertEquals(987_654_321, restored.observation.identity.drawAt.nano)
        assertEquals(123_456_789, restored.observation.retrievedAt.nano)
        assertEquals(original.observation.sha256, restored.observation.sha256)
        assertEquals(original.requestedUrl, restored.requestedUrl)
        assertEquals(original.sourceUrl, restored.sourceUrl)
        assertEquals(original.httpStatusCode, restored.httpStatusCode)
        assertEquals(original.responseHeaders, restored.responseHeaders)
    }

    @Test
    fun metadataLookupFindsExactDrawAfterRepositoryReopen() {
        val directory = temporaryFolder.newFolder()
        val firstRepository = FileImmutableEvidenceRepository(directory)
        val template = record()
        val targetIdentity = template.observation.identity.copy(drawId = "01596")
        val unrelatedIdentity = template.observation.identity.copy(drawId = "01595")
        firstRepository.append(
            template.copy(
                observation = template.observation.copy(identity = targetIdentity)
            )
        )
        firstRepository.append(
            template.copy(
                observation = template.observation.copy(identity = unrelatedIdentity)
            )
        )

        val reopened = FileImmutableEvidenceRepository(directory)
        val matches = reopened.findRecords { observation ->
            observation.source == PrimarySource.XSKT_COM_VN &&
                observation.identity.productId == "MEGA_6_45" &&
                observation.identity.drawId == "01596"
        }

        assertEquals(1, matches.size)
        assertEquals(targetIdentity, matches.single().observation.identity)
        assertArrayEquals(template.rawEvidence, matches.single().rawEvidence)
    }

    @Test fun identicalAppendIsIdempotent() {
        val repository = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val first = repository.append(record())
        val second = repository.append(record())
        assertEquals(first, second)
        assertEquals(1, repository.listRecordIds().size)
    }

    @Test
    fun identicalRawBodiesShareOneCompressedBlobAcrossDistinctCaptureMetadata() {
        val directory = temporaryFolder.newFolder()
        val repository = FileImmutableEvidenceRepository(directory)
        val raw = ("<html><body>Repeated provider markup and result payload</body></html>".repeat(8_000))
            .toByteArray()
        val firstRecord = record(raw)
        val secondRecord = firstRecord.copy(
            observation = firstRecord.observation.copy(
                retrievedAt = firstRecord.observation.retrievedAt.plusSeconds(60)
            )
        )

        val firstId = repository.append(firstRecord)
        val secondId = repository.append(secondRecord)

        assertNotEquals(firstId, secondId)
        assertEquals(2, repository.listRecordIds().size)
        assertEquals(1, directory.listFiles()!!.count { it.name.endsWith(".raw.gz") })
        assertArrayEquals(raw, repository.read(firstId)!!.rawEvidence)
        assertArrayEquals(raw, repository.read(secondId)!!.rawEvidence)
        assertTrue(repository.storageStats().totalBytes < raw.size.toLong())
    }

    @Test fun changedEvidenceCreatesNewImmutableRecord() {
        val repository = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val first = repository.append(record("first".toByteArray()))
        val second = repository.append(record("second".toByteArray()))
        assertNotEquals(first, second)
        assertEquals(2, repository.listRecordIds().size)
        assertArrayEquals("first".toByteArray(), repository.read(first)!!.rawEvidence)
    }

    @Test fun invalidRecordIdCannotEscapeStorageDirectory() {
        val repository = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        assertNull(repository.read("../outside"))
    }

    @Test fun versionTwoEvidenceRemainsReadableAfterNanosecondFormatUpgrade() {
        val directory = temporaryFolder.newFolder()
        val repository = FileImmutableEvidenceRepository(directory)
        val raw = "legacy v2 evidence".toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(raw)
            .joinToString("") { "%02x".format(it) }
        val identity = DrawIdentity(
            "MEGA_6_45", "legacy-v2-draw",
            Instant.parse("2026-12-02T11:00:00.987654321Z"), "EVENING"
        )
        val retrievedAt = Instant.parse("2026-12-02T11:30:00.123456789Z")
        val encoded = java.io.ByteArrayOutputStream().also { bytes ->
            java.io.DataOutputStream(bytes).use { output ->
                output.writeInt(0x4C4F5445)
                output.writeInt(2)
                output.writeUTF(PrimarySource.XSKT_COM_VN.name)
                output.writeUTF(identity.productId)
                output.writeUTF(identity.drawId)
                output.writeLong(identity.drawAt.toEpochMilli())
                output.writeUTF(identity.drawSlot)
                output.writeUTF("1,2,3,4,5,6")
                output.writeLong(retrievedAt.toEpochMilli())
                output.writeUTF("legacy-v2-parser")
                output.writeUTF(digest)
                output.writeUTF("https://xskt.com.vn/requested")
                output.writeUTF("https://xskt.com.vn/final")
                output.writeInt(200)
                output.writeInt(0)
                output.writeInt(raw.size)
                output.write(raw)
            }
        }.toByteArray()
        val recordId = MessageDigest.getInstance("SHA-256").digest(encoded)
            .joinToString("") { "%02x".format(it) }
        java.io.File(directory, "$recordId.evidence").writeBytes(encoded)

        val restored = repository.read(recordId)
        assertNotNull(restored)
        assertEquals(identity.drawAt.toEpochMilli(), restored!!.observation.identity.drawAt.toEpochMilli())
        assertEquals(retrievedAt.toEpochMilli(), restored.observation.retrievedAt.toEpochMilli())
        assertEquals("https://xskt.com.vn/requested", restored.requestedUrl)
        assertTrue(restored.responseHeaders.isEmpty())

        repository.readEvidenceInventoryStats()
        assertFalse(java.io.File(directory, "$recordId.evidence").exists())
        assertTrue(java.io.File(directory, "$recordId.evidence.gz").isFile)
        assertArrayEquals(raw, repository.read(recordId)!!.rawEvidence)
    }

    @Test fun malformedAgeCannotBePersistedAsImmutableEvidence() {
        val repository = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val invalid = record().copy(
            responseHeaders = mapOf(
                "content-type" to "text/html; charset=UTF-8",
                "age" to "not-a-number"
            )
        )
        try {
            repository.append(invalid)
            fail("Expected malformed Age metadata to be rejected at storage boundary.")
        } catch (_: IllegalArgumentException) {
            assertTrue(repository.listRecordIds().isEmpty())
        }
    }

    @Test fun mismatchedRawEvidenceDigestIsRejected() {
        val repository = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val invalid = record().copy(
            observation = record().observation.copy(sha256 = "0".repeat(64))
        )
        try {
            repository.append(invalid)
            fail("Expected mismatched evidence digest to be rejected.")
        } catch (_: IllegalArgumentException) {
            // Expected fail-closed behavior.
        }
    }

    @Test fun tamperedStoredBytesFailContentAddressVerification() {
        val directory = temporaryFolder.newFolder()
        val repository = FileImmutableEvidenceRepository(directory)
        val id = repository.append(record())
        val stored = java.io.File(directory, "$id.evidence")
        stored.appendBytes(byteArrayOf(0x01))
        assertNull(repository.read(id))
    }

    @Test fun emptyRawEvidenceIsRejected() {
        val repository = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        try {
            repository.append(record(ByteArray(0)))
            fail("Expected empty evidence to be rejected.")
        } catch (_: IllegalArgumentException) {
            // Expected fail-closed behavior.
        }
    }

    @Test fun legacyPersistedXosoEnumLiteralsRemainDecodable() {
        val directory = temporaryFolder.newFolder()
        val repository = FileImmutableEvidenceRepository(directory)
        val raw = "legacy immutable evidence".toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(raw)
            .joinToString("") { "%02x".format(it) }
        val identity = DrawIdentity(
            "MEGA_6_45", "legacy-draw-2026-01-01",
            Instant.parse("2026-01-01T11:00:00Z"), "EVENING"
        )

        listOf("XOSO_XYZ", "XOSO_XYZ_ARCHIVED").forEach { legacySourceName ->
            val encoded = java.io.ByteArrayOutputStream().also { bytes ->
                java.io.DataOutputStream(bytes).use { output ->
                    output.writeInt(0x4C4F5445)
                    output.writeInt(1)
                    output.writeUTF(legacySourceName)
                    output.writeUTF(identity.productId)
                    output.writeUTF(identity.drawId)
                    output.writeLong(identity.drawAt.toEpochMilli())
                    output.writeUTF(identity.drawSlot)
                    output.writeUTF("01,02,03,04,05,06")
                    output.writeLong(Instant.parse("2026-01-01T11:30:00Z").toEpochMilli())
                    output.writeUTF("legacy-fixture-v1")
                    output.writeUTF(digest)
                    output.writeUTF("https://historical.invalid/evidence")
                    output.writeInt(raw.size)
                    output.write(raw)
                }
            }.toByteArray()
            val recordId = MessageDigest.getInstance("SHA-256").digest(encoded)
                .joinToString("") { "%02x".format(it) }
            java.io.File(directory, "$recordId.evidence").writeBytes(encoded)

            val restored = repository.read(recordId)
            assertNotNull("Could not decode persisted source $legacySourceName", restored)
            assertEquals(legacySourceName, restored!!.observation.source.name)
            assertArrayEquals(raw, restored.rawEvidence)
            assertEquals("https://historical.invalid/evidence", restored.requestedUrl)
            assertEquals(200, restored.httpStatusCode)
            assertTrue(restored.responseHeaders.isEmpty())
        }
    }

    @Test
    fun importsVerifiedEvidenceFilesIdempotentlyWithoutChangingRecordIds() {
        val sourceRepository = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val destination = temporaryFolder.newFolder()
        val first = record("source-one".toByteArray())
        val secondBase = record("source-two".toByteArray())
        val second = secondBase.copy(
            observation = secondBase.observation.copy(
                identity = secondBase.observation.identity.copy(drawId = "01597")
            )
        )
        val sourceIds = setOf(sourceRepository.append(first), sourceRepository.append(second))
        val export = temporaryFolder.newFolder()
        assertEquals(2, sourceRepository.exportVerifiedFilesTo(export))

        val target = FileImmutableEvidenceRepository(destination)
        assertTrue(target.importVerifiedFilesFrom(export) > 0)
        assertEquals(sourceIds, target.listRecordIds().toSet())
        sourceIds.forEach { id ->
            val expected = sourceRepository.read(id)!!
            val actual = target.read(id)!!
            assertEquals(expected.observation, actual.observation)
            assertArrayEquals(expected.rawEvidence, actual.rawEvidence)
            assertEquals(expected.requestedUrl, actual.requestedUrl)
            assertEquals(expected.sourceUrl, actual.sourceUrl)
        }
        assertEquals(0, target.importVerifiedFilesFrom(export))
    }

    @Test
    fun rejectsTamperedIncomingEvidenceBeforeCopyingAnyFiles() {
        val sourceRepository = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        sourceRepository.append(record())
        val export = temporaryFolder.newFolder()
        sourceRepository.exportVerifiedFilesTo(export)
        val rawBlob = export.listFiles()!!.single { it.name.endsWith(".raw.gz") }
        rawBlob.writeBytes(byteArrayOf(0x01, 0x02, 0x03))

        val destination = temporaryFolder.newFolder()
        val target = FileImmutableEvidenceRepository(destination)
        try {
            target.importVerifiedFilesFrom(export)
            fail("Expected tampered raw evidence to be rejected.")
        } catch (_: Exception) {
            assertTrue(target.listRecordIds().isEmpty())
            assertTrue(destination.listFiles().orEmpty().isEmpty())
        }
    }


    @Test
    fun importsAndExportsOrphanRawEvidenceBlobWithoutInventingMetadata() {
        val sourceDirectory = temporaryFolder.newFolder()
        val destinationDirectory = temporaryFolder.newFolder()
        val exportDirectory = temporaryFolder.newFolder()
        val raw = "orphaned source body from interrupted metadata commit".toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(raw)
            .joinToString("") { "%02x".format(it) }
        val sourceBlob = java.io.File(sourceDirectory, "$digest.raw.gz")
        java.util.zip.GZIPOutputStream(java.io.FileOutputStream(sourceBlob)).use { it.write(raw) }

        val destination = FileImmutableEvidenceRepository(destinationDirectory)
        assertEquals(1, destination.importVerifiedFilesFrom(sourceDirectory))
        assertTrue(destination.listRecordIds().isEmpty())
        assertEquals(0, destination.storageStats().recordCount)
        assertEquals(1, destination.storageStats().rawBlobCount)

        assertEquals(0, destination.exportVerifiedFilesTo(exportDirectory))
        val exported = java.io.File(exportDirectory, sourceBlob.name)
        assertTrue(exported.isFile)
        val restored = java.util.zip.GZIPInputStream(java.io.FileInputStream(exported)).use { it.readBytes() }
        assertArrayEquals(raw, restored)
        assertEquals(0, FileImmutableEvidenceRepository(exportDirectory).listRecordIds().size)
    }


}
