package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.SourceObservation
import org.junit.Assert.*
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.Rule
import java.security.MessageDigest
import java.time.Instant

class FileImmutableEvidenceRepositoryTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private fun record(raw: ByteArray = "source bytes".toByteArray()): ImmutableSourceEvidenceRecord {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw)
            .joinToString("") { "%02x".format(it) }
        val identity = DrawIdentity(
            "MEGA_6_45", "mega-2026-12-02",
            Instant.parse("2026-12-02T11:00:00Z"), "EVENING"
        )
        return ImmutableSourceEvidenceRecord(
            SourceObservation(
                PrimarySource.XSKT_COM_VN, identity, "1,2,3,4,5,6",
                Instant.parse("2026-12-02T11:30:00Z"), "fixture-v1", digest
            ),
            "https://xskt.com.vn/result",
            raw
        )
    }

    @Test fun appendAndReadPreservesRawEvidenceAndIdentity() {
        val repository = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val original = record()
        val id = repository.append(original)
        val restored = repository.read(id)!!
        assertArrayEquals(original.rawEvidence, restored.rawEvidence)
        assertEquals(original.observation.identity, restored.observation.identity)
        assertEquals(original.observation.sha256, restored.observation.sha256)
    }

    @Test fun identicalAppendIsIdempotent() {
        val repository = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val first = repository.append(record())
        val second = repository.append(record())
        assertEquals(first, second)
        assertEquals(1, repository.listRecordIds().size)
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
}
