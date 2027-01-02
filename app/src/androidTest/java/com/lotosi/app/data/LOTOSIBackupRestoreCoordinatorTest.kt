package com.lotosi.app.data

import android.content.ContentUris
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.LotteryDataPool
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.SourceObservation
import com.lotosi.app.domain.StoredSourceEvidence
import com.lotosi.app.domain.TwoOfThreeVerifier
import com.lotosi.app.domain.VerifiedPoolRecord

@RunWith(AndroidJUnit4::class)
class LOTOSIBackupRestoreCoordinatorTest {
    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private lateinit var repository: SqliteCanonicalDrawHistoryRepository
    private lateinit var preferences: android.content.SharedPreferences
    private lateinit var fixtureDirectory: File

    @Before
    fun setUp() {
        // Stop the Application.onCreate background chain before touching fixtures.
        stopAutomaticSyncForTest()
        clearFixedBackupRows()
        context.deleteDatabase(DATABASE_NAME)
        repository = SqliteCanonicalDrawHistoryRepository(context)
        preferences = context.getSharedPreferences(CHECKPOINT_PREFERENCES_NAME, android.content.Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        fixtureDirectory = File(context.filesDir, "restore-fixtures")
        fixtureDirectory.deleteRecursively()
        File(context.filesDir, MasterRawLakeStorage.ROOT_DIRECTORY_NAME).deleteRecursively()
    }

    @After
    fun tearDown() {
        // JUnit invokes @After even when @Before fails. Avoid masking the original
        // setup error with an uninitialized lateinit fixture.
        runCatching { stopAutomaticSyncForTest() }
        if (::repository.isInitialized) runCatching { repository.close() }
        context.deleteDatabase(DATABASE_NAME)
        if (::fixtureDirectory.isInitialized) fixtureDirectory.deleteRecursively()
        File(context.filesDir, MasterRawLakeStorage.ROOT_DIRECTORY_NAME).deleteRecursively()
        if (::preferences.isInitialized) preferences.edit().clear().commit()
        runCatching { clearFixedBackupRows() }
    }

    @Test
    fun restoresVerifiedArchiveIntoEmptyStoreAndRestoresPersistentFilesAndSyncCheckpoints() {
        val archive = createEmptyStoreBackup()
        repository.close()
        context.deleteDatabase(DATABASE_NAME)
        repository = SqliteCanonicalDrawHistoryRepository(context)

        val result = LOTOSIBackupRestoreCoordinator(context, repository)
            .restoreFrom(FileInputStream(archive), TEST_PASSWORD.toCharArray())

        assertEquals(0, result.recordCount)
        assertEquals(0, result.evidenceReferenceCount)
        assertEquals(0, result.auditAttemptCount)
        assertEquals(1, result.filesRestored)
        assertEquals(3, result.recoverableFileCount)
        assertEquals(1, result.applicationFileCount)
        assertEquals(0, result.filesAlreadyPresent)
        assertTrue(result.databaseRestored)
        assertTrue(result.syncCheckpointIncluded)
        assertTrue(result.archiveSha256.matches(Regex("[a-f0-9]{64}")))
        assertEquals(
            "restore-marker-v1",
            File(fixtureDirectory, "marker.txt").readText()
        )
        assertEquals(1_765_000_000_000L, preferences.getLong(ATTEMPT_KEY, Long.MIN_VALUE))
        assertTrue(preferences.getBoolean(NOT_PUBLISHED_KEY, false))
        assertEquals(0, repository.storageStats().recordCount)
    }

    @Test
    fun restoresActualCanonicalDrawAndEvidenceReferencesAfterFullBackupRoundTrip() {
        val archive = createBackupWithCanonicalDraw()
        val before = repository.storageStats()
        assertEquals(1, before.recordCount)
        assertEquals(2, before.evidenceReferenceCount)

        repository.close()
        context.deleteDatabase(DATABASE_NAME)
        repository = SqliteCanonicalDrawHistoryRepository(context)

        val result = LOTOSIBackupRestoreCoordinator(context, repository)
            .restoreFrom(FileInputStream(archive), TEST_PASSWORD.toCharArray())

        assertEquals(before.recordCount, result.recordCount)
        assertEquals(before.evidenceReferenceCount, result.evidenceReferenceCount)
        assertTrue(result.databaseRestored)
        assertEquals(1, repository.storageStats().recordCount)
        assertEquals(2, repository.storageStats().evidenceReferenceCount)
        val restored = repository.readHistory(productId = LotteryProduct.POWER_6_55.productId)
        assertEquals(1, restored.size)
        assertEquals("00018", restored.single().identity.drawId)
        assertEquals(
            listOf("5", "12", "18", "27", "41", "53"),
            (restored.single().payload as LotteryResultPayload.NumberDraw).mainNumbers
        )
        assertEquals(
            setOf(PrimarySource.XSKT_COM_VN.name, PrimarySource.MINH_CHINH.name),
            restored.single().evidenceSha256BySource.keys
        )
    }

    @Test
    fun mediaStoreBackupCanBeReadBackAndRestoredWithCanonicalHistory() = runBlocking {
        seedCanonicalDraw()
        check(fixtureDirectory.mkdirs())
        File(fixtureDirectory, "device-roundtrip-marker.txt").writeText("device-roundtrip-v1")
        check(preferences.edit()
            .putLong(ATTEMPT_KEY, 1_765_000_000_000L)
            .putBoolean(NOT_PUBLISHED_KEY, true)
            .commit())

        val before = repository.storageStats()
        val store = LOTOSIBackupDocumentStore(context)
        val backupSummary = store.writeFixedBackup { output ->
            LOTOSIBackupCoordinator(context, repository)
                .exportTo(output, TEST_PASSWORD.toCharArray())
        }

        val stored = store.inspectFixedBackup()
        assertTrue(stored.isUnique)
        assertEquals(1, stored.matchCount)
        assertEquals(backupSummary.archiveBytes, stored.byteCount)
        assertEquals(backupSummary.archiveSha256, stored.sha256)

        repository.close()
        context.deleteDatabase(DATABASE_NAME)
        repository = SqliteCanonicalDrawHistoryRepository(context)
        preferences.edit().clear().commit()
        fixtureDirectory.deleteRecursively()

        val restored = store.readFixedBackup { input ->
            LOTOSIBackupRestoreCoordinator(context, repository)
                .restoreFrom(input, TEST_PASSWORD.toCharArray())
        }

        assertTrue(restored.databaseRestored)
        assertEquals(before.recordCount, restored.recordCount)
        assertEquals(before.evidenceReferenceCount, restored.evidenceReferenceCount)
        assertEquals(before.auditAttemptCount, restored.auditAttemptCount)
        assertEquals(backupSummary.archiveSha256, restored.archiveSha256)
        assertEquals(1, repository.storageStats().recordCount)
        assertEquals(2, repository.storageStats().evidenceReferenceCount)
        assertEquals(
            "device-roundtrip-v1",
            File(fixtureDirectory, "device-roundtrip-marker.txt").readText()
        )
        assertEquals(1_765_000_000_000L, preferences.getLong(ATTEMPT_KEY, Long.MIN_VALUE))
        assertTrue(preferences.getBoolean(NOT_PUBLISHED_KEY, false))
        assertTrue(store.inspectFixedBackup().isUnique)
    }

    @Test
    fun refusesRestoreIntoNonEmptyCanonicalStoreWithoutCopyingFilesOrOverwritingRows() {
        val archive = createEmptyStoreBackup()
        repository.writableDatabase.execSQL(
            """
            INSERT INTO canonical_draws (
                product_id, draw_id, draw_at_epoch_ms, draw_slot,
                pool_id, payload_kind, payload_data, verification_status, saved_at_epoch_ms
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf(
                "POWER_6_55",
                "existing-record",
                1_796_000_000_000L,
                "EVENING",
                "POWER_POOL",
                "NUMBER_DRAW",
                "{}",
                "TRUE",
                1_796_000_000_000L
            )
        )

        val result = runCatching {
            LOTOSIBackupRestoreCoordinator(context, repository)
                .restoreFrom(FileInputStream(archive), TEST_PASSWORD.toCharArray())
        }

        assertTrue(result.isFailure)
        assertTrue(requireNotNull(result.exceptionOrNull()).message.orEmpty().contains("không trống"))
        assertEquals(1, repository.storageStats().recordCount)
        assertFalse(fixtureDirectory.exists() && File(fixtureDirectory, "marker.txt").exists())
    }

    @Test
    fun rejectsDataPoolBelowFiveProductStreamMinimumBeforeReadingArchive() {
        val result = runCatching {
            LOTOSIBackupRestoreCoordinator(context, repository)
                .restorePublicDataPoolFrom(
                    source = java.io.ByteArrayInputStream(byteArrayOf()),
                    expectedArchiveSha256 = "0".repeat(64),
                    expectedCanonicalRecordCount = 804,
                    expectedEvidenceReferenceCount = 1_608
                )
        }

        assertTrue(result.isFailure)
        assertTrue(
            result.exceptionOrNull()?.message.orEmpty()
                .contains("five-product-stream minimum")
        )
        assertEquals(0, repository.storageStats().recordCount)
        assertEquals(0, repository.storageStats().evidenceReferenceCount)
    }

    @Test
    fun accepts805CanonicalRowsAtDataPoolRestorePreflight() {
        val emptyZip = java.io.ByteArrayOutputStream().apply {
            java.util.zip.ZipOutputStream(this).use { }
        }.toByteArray()
        val emptyZipSha256 = java.security.MessageDigest.getInstance("SHA-256")
            .digest(emptyZip)
            .joinToString("") { "%02x".format(it) }

        val result = runCatching {
            LOTOSIBackupRestoreCoordinator(context, repository)
                .restorePublicDataPoolFrom(
                    source = java.io.ByteArrayInputStream(emptyZip),
                    expectedArchiveSha256 = emptyZipSha256,
                    expectedCanonicalRecordCount = 805,
                    expectedEvidenceReferenceCount = 1_610
                )
        }

        // The structurally valid empty ZIP must fail at archive-manifest validation,
        // not at the five-stream count gate. This proves 805 rows pass preflight.
        assertTrue(result.isFailure)
        assertTrue(
            result.exceptionOrNull()?.message.orEmpty()
                .contains("Bản sao lưu thiếu backup-manifest.json.")
        )
        assertEquals(0, repository.storageStats().recordCount)
        assertEquals(0, repository.storageStats().evidenceReferenceCount)
    }


    @Test
    fun appendsVerifiedFiveStreamDataPoolArchiveToDeviceAndIsIdempotent() {
        val root = File(fixtureDirectory, "append-public-data-pool")
        check(root.mkdirs())
        val databaseSnapshot = File(root, "lotosi-canonical-history.db")
        val sourceEvidence = FileImmutableEvidenceRepository(File(root, "source-evidence"))
        val products = listOf(
            LotteryProduct.POWER_6_55,
            LotteryProduct.MAX_3D_PRO,
            LotteryProduct.MEGA_6_45,
            LotteryProduct.MAX_3D,
            LotteryProduct.LOTTO_5_35
        )
        val evidenceSources = listOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH)

        SQLiteDatabase.openOrCreateDatabase(databaseSnapshot.absolutePath, null).use { database ->
            database.setForeignKeyConstraintsEnabled(true)
            createDataPoolSnapshotSchema(database)
            products.forEach { product ->
                repeat(161) { drawIndex ->
                    val drawId = (10_001 + drawIndex).toString()
                    val drawSlot = if (product == LotteryProduct.LOTTO_5_35) {
                        if (drawIndex % 2 == 0) "DAY_13" else "NIGHT_21"
                    } else {
                        "EVENING"
                    }
                    val drawAt = fixtureDrawInstant(product, drawIndex)
                    val identity = DrawIdentity(
                        productId = product.productId,
                        drawId = drawId,
                        drawAt = drawAt,
                        drawSlot = drawSlot
                    )
                    val payload = dataPoolFixturePayload(product, drawIndex)
                    database.execSQL(
                        """
                        INSERT INTO canonical_draws (
                            product_id, draw_id, draw_at_epoch_ms, draw_slot, pool_id,
                            payload_kind, payload_data, verification_status, saved_at_epoch_ms
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """.trimIndent(),
                        arrayOf(
                            product.productId,
                            drawId,
                            drawAt.toEpochMilli(),
                            drawSlot,
                            requireNotNull(LotteryDataPool.forProduct(product.productId)).poolId,
                            payload.kind,
                            payload.json,
                            "TRUE",
                            drawAt.toEpochMilli()
                        )
                    )

                    evidenceSources.forEach { source ->
                        val rawEvidence = "LOTOSI-data-pool-fixture-${source.name}".toByteArray(Charsets.UTF_8)
                        val rawSha256 = sha256Fixture(rawEvidence)
                        val sourceUrl = when (source) {
                            PrimarySource.XSKT_COM_VN -> "https://xskt.com.vn/results/${product.productId}/$drawId"
                            PrimarySource.MINH_CHINH -> "https://minhchinh.com.vn/results/${product.productId}/$drawId"
                            else -> error("Unexpected fixture provider.")
                        }
                        val storedEvidence = StoredSourceEvidence(
                            observation = SourceObservation(
                                source = source,
                                identity = identity,
                                normalizedResult = payload.normalized,
                                retrievedAt = drawAt.plusSeconds(3_600),
                                parserVersion = "data-pool-append-integration-v1",
                                sha256 = rawSha256
                            ),
                            sourceUrl = sourceUrl,
                            rawEvidence = rawEvidence,
                            requestedUrl = sourceUrl,
                            httpStatusCode = 200,
                            responseHeaders = mapOf("content-type" to "text/html")
                        )
                        val evidenceRecordId = sourceEvidence.append(storedEvidence)
                        database.execSQL(
                            """
                            INSERT INTO canonical_draw_evidence (
                                product_id, draw_id, draw_at_epoch_ms, draw_slot, source_id, evidence_sha256
                            ) VALUES (?, ?, ?, ?, ?, ?)
                            """.trimIndent(),
                            arrayOf(
                                product.productId,
                                drawId,
                                drawAt.toEpochMilli(),
                                drawSlot,
                                source.name,
                                evidenceRecordId
                            )
                        )
                    }
                }
            }
            database.execSQL("PRAGMA user_version = 5")
        }

        val exportedEvidence = File(root, "exported-evidence")
        assertEquals(1_610, sourceEvidence.exportVerifiedFilesTo(exportedEvidence))
        val sourceFiles = mutableListOf(
            LOTOSIBackupSourceFile("database/lotosi-canonical-history.db", databaseSnapshot)
        )
        exportedEvidence.listFiles().orEmpty().sortedBy { it.name }.forEach { file ->
            sourceFiles += LOTOSIBackupSourceFile(
                "app_files/master-raw-lake/verified-source-evidence/${file.name}",
                file
            )
        }
        val archive = File(root, "data-pool.zip")
        val archiveSummary = LOTOSIBackupArchiveBuilder().build(
            outputFile = archive,
            metadata = LOTOSIBackupArchiveMetadata(
                createdAtUtc = "2026-12-22T00:00:00Z",
                appVersionName = "1.0.2",
                appVersionCode = 3L
            ),
            sourceFiles = sourceFiles
        )

        val localEvidence = FileImmutableEvidenceRepository(File(root, "device-evidence"))
        val localUnparsed = FileRawWebsiteCaptureRepository(File(root, "device-unparsed"))
        val coordinator = LOTOSIBackupRestoreCoordinator(context, repository)

        // Inject a Canonical SQLite failure after the verified evidence lake has
        // accepted the archive. The transaction must leave Canonical unchanged;
        // replaying the same archive after removing the fault must recover cleanly.
        repository.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_data_pool_canonical_insert
            BEFORE INSERT ON canonical_draws
            BEGIN
                SELECT RAISE(ABORT, 'injected canonical merge failure');
            END
            """.trimIndent()
        )
        val failedMerge = runCatching {
            coordinator.appendPublicDataPoolFrom(
                source = FileInputStream(archive),
                expectedArchiveSha256 = archiveSummary.archiveSha256,
                expectedCanonicalRecordCount = 805,
                expectedEvidenceReferenceCount = 1_610,
                expectedEvidenceMetadataRecordCount = 1_610,
                expectedRawEvidenceBlobCount = 2,
                expectedUnparsedCaptureCount = 0,
                expectedUnparsedBodyCount = 0,
                evidenceRepository = localEvidence,
                rawCaptureRepository = localUnparsed
            )
        }
        assertTrue(failedMerge.isFailure)
        assertEquals(0, repository.storageStats().recordCount)
        assertEquals(0, repository.storageStats().evidenceReferenceCount)
        assertEquals(1_610, localEvidence.storageStats().recordCount)
        assertEquals(2, localEvidence.storageStats().rawBlobCount)
        repository.writableDatabase.execSQL("DROP TRIGGER fail_data_pool_canonical_insert")

        // The append-only evidence import is idempotent; retry completes Canonical.
        val first = coordinator.appendPublicDataPoolFrom(
            source = FileInputStream(archive),
            expectedArchiveSha256 = archiveSummary.archiveSha256,
            expectedCanonicalRecordCount = 805,
            expectedEvidenceReferenceCount = 1_610,
            expectedEvidenceMetadataRecordCount = 1_610,
            expectedRawEvidenceBlobCount = 2,
            expectedUnparsedCaptureCount = 0,
            expectedUnparsedBodyCount = 0,
            evidenceRepository = localEvidence,
            rawCaptureRepository = localUnparsed
        )
        assertEquals(805, first.canonicalRecordsAdded)
        assertEquals(1_610, first.evidenceReferencesAdded)
        assertEquals(0, first.auditAttemptsAdded)
        assertEquals(805, repository.storageStats().recordCount)
        assertEquals(1_610, repository.storageStats().evidenceReferenceCount)
        assertEquals(1_610, localEvidence.storageStats().recordCount)
        assertEquals(2, localEvidence.storageStats().rawBlobCount)
        assertEquals(0, localUnparsed.listCaptureIds().size)
        assertEquals(0, localUnparsed.bodyBlobCount())
        products.forEach { product ->
            assertEquals(161, repository.storageStats().recordsByProduct[product.productId])
        }
        val lottoRows = repository.readHistory(productId = LotteryProduct.LOTTO_5_35.productId)
        assertEquals(161, lottoRows.size)
        assertEquals(setOf("DAY_13", "NIGHT_21"), lottoRows.map { it.identity.drawSlot }.toSet())
        assertEquals("10001", lottoRows.first().identity.drawId)
        assertEquals("10161", lottoRows.last().identity.drawId)

        val replay = coordinator.appendPublicDataPoolFrom(
            source = FileInputStream(archive),
            expectedArchiveSha256 = archiveSummary.archiveSha256,
            expectedCanonicalRecordCount = 805,
            expectedEvidenceReferenceCount = 1_610,
            expectedEvidenceMetadataRecordCount = 1_610,
            expectedRawEvidenceBlobCount = 2,
            expectedUnparsedCaptureCount = 0,
            expectedUnparsedBodyCount = 0,
            evidenceRepository = localEvidence,
            rawCaptureRepository = localUnparsed
        )
        assertEquals(0, replay.canonicalRecordsAdded)
        assertEquals(0, replay.evidenceReferencesAdded)
        assertEquals(805, repository.storageStats().recordCount)
        assertEquals(1_610, repository.storageStats().evidenceReferenceCount)
        assertEquals(1_610, localEvidence.storageStats().recordCount)
    }

    @Test
    fun wrongPasswordIsRejectedBeforeAnyDatabaseOrPersistentFileIsRestored() {
        val archive = createEmptyStoreBackup()
        val result = runCatching {
            LOTOSIBackupRestoreCoordinator(context, repository)
                .restoreFrom(FileInputStream(archive), "87654321".toCharArray())
        }

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("Mật khẩu sai"))
        assertEquals(0, repository.storageStats().recordCount)
        assertFalse(fixtureDirectory.exists() && File(fixtureDirectory, "marker.txt").exists())
    }


    @Test
    fun tamperedBackupIsRejectedBeforeAnyDatabaseOrPersistentFileIsRestored() {
        val original = createEmptyStoreBackup()
        val tampered = File(original.parentFile, "tampered-backup.lotosi")
        val bytes = original.readBytes()
        check(bytes.size > 64)
        bytes[bytes.lastIndex - 8] = (bytes[bytes.lastIndex - 8].toInt() xor 0x01).toByte()
        tampered.writeBytes(bytes)

        val result = runCatching {
            LOTOSIBackupRestoreCoordinator(context, repository)
                .restoreFrom(FileInputStream(tampered), TEST_PASSWORD.toCharArray())
        }

        assertTrue(result.isFailure)
        assertEquals(0, repository.storageStats().recordCount)
        assertEquals(0, repository.storageStats().evidenceReferenceCount)
        assertFalse(fixtureDirectory.exists() && File(fixtureDirectory, "marker.txt").exists())
    }

    @Test
    fun truncatedBackupIsRejectedBeforeAnyDatabaseOrPersistentFileIsRestored() {
        val original = createEmptyStoreBackup()
        val truncated = File(original.parentFile, "truncated-backup.lotosi")
        val bytes = original.readBytes()
        check(bytes.size > 64)
        truncated.writeBytes(bytes.copyOf(bytes.size - 8))

        val result = runCatching {
            LOTOSIBackupRestoreCoordinator(context, repository)
                .restoreFrom(FileInputStream(truncated), TEST_PASSWORD.toCharArray())
        }

        assertTrue(result.isFailure)
        assertEquals(0, repository.storageStats().recordCount)
        assertEquals(0, repository.storageStats().evidenceReferenceCount)
        assertFalse(fixtureDirectory.exists() && File(fixtureDirectory, "marker.txt").exists())
    }

    /**
     * Application startup schedules a real periodic worker. It shares the exact
     * checkpoint preferences exercised by this restore test, so cancel and await
     * that work before resetting the fixture or asserting an exact restored map.
     */

    private data class DataPoolFixturePayload(
        val kind: String,
        val json: String,
        val normalized: String
    )

    private fun createDataPoolSnapshotSchema(database: SQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE canonical_draws (
                product_id TEXT NOT NULL,
                draw_id TEXT NOT NULL,
                draw_at_epoch_ms INTEGER NOT NULL,
                draw_slot TEXT NOT NULL,
                pool_id TEXT NOT NULL,
                payload_kind TEXT NOT NULL,
                payload_data TEXT NOT NULL,
                verification_status TEXT NOT NULL CHECK (verification_status = 'TRUE'),
                saved_at_epoch_ms INTEGER,
                PRIMARY KEY (product_id, draw_id, draw_at_epoch_ms, draw_slot)
            )
            """.trimIndent()
        )
        database.execSQL(
            """
            CREATE TABLE canonical_draw_evidence (
                product_id TEXT NOT NULL,
                draw_id TEXT NOT NULL,
                draw_at_epoch_ms INTEGER NOT NULL,
                draw_slot TEXT NOT NULL,
                source_id TEXT NOT NULL,
                evidence_sha256 TEXT NOT NULL CHECK (length(evidence_sha256) = 64),
                PRIMARY KEY (product_id, draw_id, draw_at_epoch_ms, draw_slot, source_id),
                FOREIGN KEY (product_id, draw_id, draw_at_epoch_ms, draw_slot)
                    REFERENCES canonical_draws(product_id, draw_id, draw_at_epoch_ms, draw_slot)
                    ON DELETE RESTRICT
            )
            """.trimIndent()
        )
        database.execSQL(
            """
            CREATE TABLE source_reconciliation_audits (
                attempt_id TEXT PRIMARY KEY NOT NULL,
                product_id TEXT NOT NULL,
                draw_id TEXT NOT NULL,
                draw_at_epoch_ms INTEGER NOT NULL,
                draw_slot TEXT NOT NULL,
                evaluated_at_iso TEXT NOT NULL,
                verification_status TEXT,
                training_eligible INTEGER NOT NULL CHECK (training_eligible IN (0, 1)),
                agreeing_sources TEXT NOT NULL,
                dissenting_sources TEXT NOT NULL,
                unusable_sources TEXT NOT NULL,
                verification_reason TEXT NOT NULL,
                detail TEXT NOT NULL
            )
            """.trimIndent()
        )
        database.execSQL(
            """
            CREATE TABLE source_reconciliation_source_audits (
                attempt_id TEXT NOT NULL,
                source_id TEXT NOT NULL,
                outcome TEXT NOT NULL,
                evidence_record_id TEXT,
                normalized_result TEXT,
                retrieved_at_iso TEXT,
                parser_version TEXT,
                raw_sha256 TEXT,
                PRIMARY KEY (attempt_id, source_id),
                FOREIGN KEY (attempt_id)
                    REFERENCES source_reconciliation_audits(attempt_id)
                    ON DELETE RESTRICT,
                CHECK (evidence_record_id IS NULL OR length(evidence_record_id) = 64)
            )
            """.trimIndent()
        )
    }

    private fun dataPoolFixturePayload(
        product: LotteryProduct,
        drawIndex: Int
    ): DataPoolFixturePayload = when (product) {
        LotteryProduct.MEGA_6_45,
        LotteryProduct.POWER_6_55,
        LotteryProduct.LOTTO_5_35 -> {
            val count = requireNotNull(product.mainNumberCount)
            val maximum = requireNotNull(product.mainNumberMax)
            val mainNumbers = (0 until count).map { position ->
                ((drawIndex * 11 + position * 7) % maximum + 1).toString()
            }
            val specialNumber = when (product) {
                LotteryProduct.MEGA_6_45 -> null
                LotteryProduct.POWER_6_55 -> (1..maximum)
                    .first { it.toString() !in mainNumbers }
                    .toString()
                LotteryProduct.LOTTO_5_35 -> (drawIndex % 12 + 1).toString()
                else -> error("Unexpected number-draw product.")
            }
            val json = JSONObject()
                .put("mainNumbers", JSONArray(mainNumbers))
                .put("specialNumber", specialNumber ?: JSONObject.NULL)
                .toString()
            DataPoolFixturePayload(
                kind = "NUMBER_DRAW",
                json = json,
                normalized = mainNumbers.joinToString(",") +
                    if (specialNumber == null) "" else "|S:$specialNumber"
            )
        }
        LotteryProduct.MAX_3D,
        LotteryProduct.MAX_3D_PRO -> {
            val counts = linkedMapOf("SPECIAL" to 2, "FIRST" to 4, "SECOND" to 6, "THIRD" to 8)
            val groups = counts.mapValues { (group, count) ->
                (0 until count).map { position ->
                    ((drawIndex * 23 + group.length * 31 + position) % 1_000)
                        .toString()
                        .padStart(3, '0')
                }
            }
            val json = JSONObject().apply {
                groups.toSortedMap().forEach { (group, values) ->
                    put(group, JSONArray(values))
                }
            }.toString()
            DataPoolFixturePayload(
                kind = "THREE_DIGIT_DRAW",
                json = json,
                normalized = groups.toSortedMap().entries.joinToString("|") { entry ->
                    "${entry.key}:${entry.value.joinToString(",")}"
                }
            )
        }
    }

    private fun fixtureDrawInstant(product: LotteryProduct, drawIndex: Int): Instant {
        val base = Instant.parse("2026-12-01T00:00:00Z")
        val elapsedHours = if (product == LotteryProduct.LOTTO_5_35) {
            (drawIndex / 2 * 24 + if (drawIndex % 2 == 0) 6 else 14).toLong()
        } else {
            (drawIndex * 24L) + 18L
        }
        return base.plusSeconds(elapsedHours * 3_600L)
    }

    private fun sha256Fixture(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun stopAutomaticSyncForTest() {
        val manager = WorkManager.getInstance(context)
        val deadline = SystemClock.elapsedRealtime() +
            TimeUnit.SECONDS.toMillis(WORK_MANAGER_OPERATION_TIMEOUT_SECONDS)
        var consecutiveQuietReads = 0
        var activeWork = emptyList<String>()

        // A worker can append its next run from finally while cancellation is in
        // flight. Re-cancel and re-read until the unique chain is quiescent.
        while (SystemClock.elapsedRealtime() < deadline) {
            manager.cancelUniqueWork(LOTOSIAutomaticDrawSyncScheduler.UNIQUE_WORK_NAME)
                .result.get(5, TimeUnit.SECONDS)
            manager.cancelUniqueWork(LOTOSIAutomaticDrawSyncScheduler.LEGACY_UNIQUE_WORK_NAME)
                .result.get(5, TimeUnit.SECONDS)

            val remaining = manager
                .getWorkInfosForUniqueWork(LOTOSIAutomaticDrawSyncScheduler.UNIQUE_WORK_NAME)
                .get(5, TimeUnit.SECONDS)
            activeWork = remaining.filter {
                it.state == androidx.work.WorkInfo.State.ENQUEUED ||
                    it.state == androidx.work.WorkInfo.State.BLOCKED ||
                    it.state == androidx.work.WorkInfo.State.RUNNING
            }.map { "${it.id}:${it.state}" }

            if (activeWork.isEmpty()) {
                consecutiveQuietReads++
                if (consecutiveQuietReads >= REQUIRED_QUIET_WORK_MANAGER_READS) return
            } else {
                consecutiveQuietReads = 0
            }
            SystemClock.sleep(WORK_MANAGER_QUIET_READ_INTERVAL_MS)
        }

        error(
            "Automatic draw sync did not become idle before checkpoint restore instrumentation. " +
                "Active work: " + activeWork.joinToString()
        )
    }

    private fun createBackupWithCanonicalDraw(): File {
        seedCanonicalDraw()
        return createEmptyStoreBackup()
    }

    private fun seedCanonicalDraw() {
        val identity = DrawIdentity(
            productId = LotteryProduct.POWER_6_55.productId,
            drawId = "00018",
            drawAt = Instant.parse("2026-11-28T11:00:00Z"),
            drawSlot = "EVENING"
        )
        val payload = LotteryResultPayload.NumberDraw(
            productId = LotteryProduct.POWER_6_55.productId,
            mainNumbers = listOf("5", "12", "18", "27", "41", "53"),
            specialNumber = "54"
        )
        val observations = listOf(
            SourceObservation(
                source = PrimarySource.XSKT_COM_VN,
                identity = identity,
                normalizedResult = "05 12 18 27 41 53",
                retrievedAt = Instant.parse("2026-11-28T12:00:00Z"),
                parserVersion = "backup-restore-fixture-v1",
                sha256 = "a".repeat(64)
            ),
            SourceObservation(
                source = PrimarySource.MINH_CHINH,
                identity = identity,
                normalizedResult = "05 12 18 27 41 53",
                retrievedAt = Instant.parse("2026-11-28T12:01:00Z"),
                parserVersion = "backup-restore-fixture-v1",
                sha256 = "b".repeat(64)
            )
        )
        val verification = TwoOfThreeVerifier().verify(identity, observations)
        val record = VerifiedPoolRecord.createAfterAdmission(
            identity = identity,
            payload = payload,
            verification = verification,
            evidenceRecordIds = mapOf(
                PrimarySource.XSKT_COM_VN to "a".repeat(64),
                PrimarySource.MINH_CHINH to "b".repeat(64)
            ),
            acceptedSources = verification.agreeingSources
        )
        assertEquals(CanonicalDrawWriteResult.INSERTED, repository.save(record))
    }

    private fun createEmptyStoreBackup(): File {
        val directory = File(context.cacheDir, "backup-restore-test-" + System.nanoTime())
        check(directory.mkdirs())
        val databaseSnapshot = File(directory, "history.db")
        repository.createBackupSnapshot(databaseSnapshot)

        val marker = File(directory, "marker.txt").apply { writeText("restore-marker-v1") }
        val checkpointXml = File(directory, "checkpoints.xml").apply {
            writeText(
                """<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><long name="$ATTEMPT_KEY" value="1765000000000" /><boolean name="$NOT_PUBLISHED_KEY" value="true" /></map>"""
            )
        }
        val archive = File(directory, "restore-fixture.zip")
        LOTOSIBackupArchiveBuilder().build(
            outputFile = archive,
            metadata = LOTOSIBackupArchiveMetadata(
                createdAtUtc = "2026-12-05T12:00:00Z",
                appVersionName = "1.0.1",
                appVersionCode = 2L
            ),
            sourceFiles = listOf(
                LOTOSIBackupSourceFile("database/lotosi-canonical-history.db", databaseSnapshot),
                LOTOSIBackupSourceFile("app_files/restore-fixtures/marker.txt", marker),
                LOTOSIBackupSourceFile(
                    "shared_prefs/$CHECKPOINT_PREFERENCES_NAME.xml",
                    checkpointXml
                )
            )
        )
        val encryptedArchive = File(directory, "LOTOSI_BACKUP.lotosi")
        LOTOSIBackupCipher.encryptFile(archive, encryptedArchive, TEST_PASSWORD.toCharArray())
        return encryptedArchive
    }

    private val backupCollectionUri: Uri
        get() = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    private fun clearFixedBackupRows() {
        val selection =
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
        val rows = mutableListOf<Uri>()
        context.contentResolver.query(
            backupCollectionUri,
            arrayOf(MediaStore.MediaColumns._ID),
            selection,
            arrayOf(LOTOSIBackupDocumentStore.BACKUP_FILE_NAME, LOTOSIBackupDocumentStore.RELATIVE_PATH),
            null
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            while (cursor.moveToNext()) {
                rows += ContentUris.withAppendedId(backupCollectionUri, cursor.getLong(idColumn))
            }
        }
        rows.forEach { context.contentResolver.delete(it, null, null) }
    }

    private companion object {
        const val TEST_PASSWORD = "12345678"
        const val DATABASE_NAME = "lotosi-canonical-history.db"
        const val CHECKPOINT_PREFERENCES_NAME = "lotosi-draw-sync-checkpoints-v1"
        const val ATTEMPT_KEY = "attempt:POWER_6_55:EVENING:2026-12-05"
        const val NOT_PUBLISHED_KEY = "not_published:MAX_3D:EVENING:2026-12-05"
        const val WORK_MANAGER_OPERATION_TIMEOUT_SECONDS = 30L
        const val REQUIRED_QUIET_WORK_MANAGER_READS = 3
        const val WORK_MANAGER_QUIET_READ_INTERVAL_MS = 100L
    }

    @Test
    fun encryptedBackupRoundTripsBothMasterRawLakeNamespacesWithoutCanonicalInjection() {
        val lake = MasterRawLakeStorage(context.filesDir)
        val verifiedRaw = "verified parser evidence body".toByteArray()
        val verifiedDigest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(verifiedRaw).joinToString("") { "%02x".format(it) }
        val identity = DrawIdentity(
            productId = LotteryProduct.MEGA_6_45.productId,
            drawId = "01601",
            drawAt = Instant.parse("2026-12-10T11:00:00Z"),
            drawSlot = "EVENING"
        )
        val evidence = StoredSourceEvidence(
            observation = SourceObservation(
                source = PrimarySource.XSKT_COM_VN,
                identity = identity,
                normalizedResult = "01,02,03,04,05,06",
                retrievedAt = Instant.parse("2026-12-10T11:15:00Z"),
                parserVersion = "backup-master-raw-lake-v1",
                sha256 = verifiedDigest
            ),
            sourceUrl = "https://xskt.com.vn/result/01601",
            rawEvidence = verifiedRaw,
            requestedUrl = "https://xskt.com.vn/result/01601",
            httpStatusCode = 200,
            responseHeaders = mapOf("content-type" to "text/html")
        )
        val evidenceId = lake.immutableEvidenceRepository.append(evidence)

        val unparsedBody = "<html>UNPARSED backup capture</html>".toByteArray()
        val unparsedCapture = RawWebsiteCapture(
            requestedUrl = "https://xskt.com.vn/xsmega645/200-ngay",
            finalUrl = "https://xskt.com.vn/xsmega645/200-ngay",
            retrievedAt = Instant.parse("2026-12-14T02:00:00Z"),
            httpStatus = 200,
            contentType = "text/html",
            responseHeaders = mapOf("content-type" to "text/html"),
            body = unparsedBody,
            sha256 = java.security.MessageDigest.getInstance("SHA-256")
                .digest(unparsedBody).joinToString("") { "%02x".format(it) },
            source = PrimarySource.XSKT_COM_VN,
            productId = LotteryProduct.MEGA_6_45.productId,
            role = RawWebsiteCaptureRole.DISCOVERY_INDEX,
            identity = null
        )
        val captureId = lake.rawWebsiteCaptureRepository.append(unparsedCapture)

        val before = repository.storageStats()
        assertEquals(0, before.recordCount)
        assertEquals(0, before.evidenceReferenceCount)

        val backupBytes = java.io.ByteArrayOutputStream()
        LOTOSIBackupCoordinator(context, repository)
            .exportTo(backupBytes, TEST_PASSWORD.toCharArray())

        // Simulate an empty device store before restore. The archive is the only copy.
        repository.close()
        context.deleteDatabase(DATABASE_NAME)
        check(lake.rootDirectory.deleteRecursively())
        repository = SqliteCanonicalDrawHistoryRepository(context)

        val restored = LOTOSIBackupRestoreCoordinator(context, repository)
            .restoreFrom(
                java.io.ByteArrayInputStream(backupBytes.toByteArray()),
                TEST_PASSWORD.toCharArray()
            )

        assertTrue(restored.databaseRestored)
        assertEquals(0, restored.recordCount)
        assertEquals(0, restored.evidenceReferenceCount)
        val restoredLake = MasterRawLakeStorage(context.filesDir)
        val restoredEvidence = restoredLake.immutableEvidenceRepository.read(evidenceId)
        assertNotNull(restoredEvidence)
        assertTrue(verifiedRaw.contentEquals(restoredEvidence!!.rawEvidence))
        val restoredCapture = restoredLake.rawWebsiteCaptureRepository.read(captureId)
        assertNotNull(restoredCapture)
        assertTrue(unparsedBody.contentEquals(restoredCapture!!.body))
        assertEquals(0, repository.storageStats().recordCount)
        assertEquals(0, repository.storageStats().evidenceReferenceCount)
    }


}
