package com.lotosi.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lotosi.app.domain.CreateVerifiedPoolRecordUseCase
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.EvaluateStoredTrainingAdmissionUseCase
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.SourceObservation
import com.lotosi.app.domain.VerificationStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.time.Instant

/**
 * End-to-end ingestion boundary test using fixture adapters and real immutable
 * evidence, production Training Admission, reconciliation audit and Android SQLite.
 * No live network, canonical production database, neural trainer or model is used.
 */
@RunWith(AndroidJUnit4::class)
class ManualRefreshSqliteIntegrationTest {
    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private lateinit var repository: SqliteCanonicalDrawHistoryRepository
    private lateinit var evidenceStore: FileImmutableEvidenceRepository
    private lateinit var evidenceDirectory: File

    @Before
    fun setUp() {
        context.deleteDatabase(DATABASE_NAME)
        repository = SqliteCanonicalDrawHistoryRepository(context)
        evidenceDirectory = File(context.cacheDir, "manual-refresh-sqlite-" + System.nanoTime())
        evidenceStore = FileImmutableEvidenceRepository(evidenceDirectory)
    }

    @After
    fun tearDown() {
        repository.close()
        context.deleteDatabase(DATABASE_NAME)
        evidenceDirectory.deleteRecursively()
    }

    @Test
    fun admittedManualRefreshPersistsFiveProductsAndSixIndependentDrawSlots() {
        val scenarios = listOf(
            RefreshScenario(
                identity("MEGA_6_45", "01597", "EVENING", "2026-12-04T11:00:00Z"),
                LotteryResultPayload.NumberDraw(
                    "MEGA_6_45",
                    listOf("13", "23", "30", "32", "33", "40")
                )
            ),
            RefreshScenario(
                identity("POWER_6_55", "01430", "EVENING", "2026-12-03T11:00:00Z"),
                LotteryResultPayload.NumberDraw(
                    "POWER_6_55",
                    listOf("2", "11", "19", "27", "38", "54"),
                    "55"
                )
            ),
            RefreshScenario(
                identity("LOTTO_5_35", "01041", "DAY_13", "2026-12-04T06:00:00Z"),
                LotteryResultPayload.NumberDraw(
                    "LOTTO_5_35",
                    listOf("1", "5", "13", "19", "32"),
                    "9"
                )
            ),
            RefreshScenario(
                identity("LOTTO_5_35", "01042", "NIGHT_21", "2026-12-04T14:00:00Z"),
                LotteryResultPayload.NumberDraw(
                    "LOTTO_5_35",
                    listOf("8", "10", "15", "27", "34"),
                    "9"
                )
            ),
            RefreshScenario(
                identity("MAX_3D", "01234", "EVENING", "2026-12-04T11:00:00Z"),
                LotteryResultPayload.ThreeDigitDraw(
                    "MAX_3D",
                    mapOf(
                        "SPECIAL" to listOf("769", "865"),
                        "FIRST" to listOf("428", "557", "047", "662"),
                        "SECOND" to listOf("574", "429", "098", "854", "383", "483"),
                        "THIRD" to listOf("957", "413", "428", "055", "358", "397", "991", "782")
                    )
                )
            ),
            RefreshScenario(
                identity("MAX_3D_PRO", "00990", "EVENING", "2026-12-03T11:00:00Z"),
                LotteryResultPayload.ThreeDigitDraw(
                    "MAX_3D_PRO",
                    mapOf(
                        "SPECIAL" to listOf("001", "900"),
                        "FIRST" to listOf("007", "101", "202", "303"),
                        "SECOND" to listOf("010", "111", "212", "313", "414", "515"),
                        "THIRD" to listOf("000", "123", "234", "345", "456", "567", "678", "789")
                    )
                )
            )
        )

        scenarios.forEach { scenario ->
            val report = runBlocking {
                coordinator(
                    scenario.identity,
                    mapOf(
                        PrimarySource.XSKT_COM_VN to found(
                            PrimarySource.XSKT_COM_VN, scenario.identity, scenario.payload
                        ),
                        PrimarySource.MINH_CHINH to found(
                            PrimarySource.MINH_CHINH, scenario.identity, scenario.payload
                        ),
                        PrimarySource.MINH_NGOC_NET_VN to SourceFetchResult.Unavailable(
                            "fixture third provider unavailable"
                        )
                    )
                ).refresh(scenario.identity)
            }

            assertEquals(scenario.identity.toString(), ManualRefreshStatus.SAVED, report.status)
            assertEquals(VerificationStatus.TRUE, report.verification?.status)
            assertEquals(2, report.evidenceRecordIds.size)

            val historyRow = repository.readHistory(productId = scenario.identity.productId)
                .single { it.identity == scenario.identity }
            assertEquals("TRUE", historyRow.verificationStatus)
            assertEquals(
                setOf(PrimarySource.XSKT_COM_VN.name, PrimarySource.MINH_CHINH.name),
                historyRow.evidenceSha256BySource.keys
            )

            val audit = repository.readForIdentity(scenario.identity).single()
            assertEquals(VerificationStatus.TRUE, audit.verification?.status)
            assertEquals(2, audit.evidenceRecordIdsBySource.size)
            assertEquals(
                "UNAVAILABLE: fixture third provider unavailable",
                audit.sourceOutcomes[PrimarySource.MINH_NGOC_NET_VN]
            )
            audit.evidenceRecordIdsBySource.values.forEach { evidenceId ->
                assertTrue(evidenceStore.read(evidenceId) != null)
            }
        }

        assertEquals(6, repository.readHistory().size)
        val lottoRows = repository.readHistory(productId = "LOTTO_5_35")
        assertEquals(2, lottoRows.size)
        assertEquals(setOf("DAY_13", "NIGHT_21"), lottoRows.map { it.identity.drawSlot }.toSet())
        assertEquals(listOf("01041", "01042"), lottoRows.map { it.identity.drawId })
        assertEquals(
            mapOf("01041" to "DAY_13", "01042" to "NIGHT_21"),
            lottoRows.associate { it.identity.drawId to it.identity.drawSlot }
        )
        assertEquals(6, repository.readHistory().map { it.identity }.toSet().size)
    }

    @Test
    fun lottoNaturalDrawIdCannotBeReusedForTheOtherDailySession() {
        fun agreeingSources(identity: DrawIdentity, payload: LotteryResultPayload) = mapOf(
            PrimarySource.XSKT_COM_VN to found(PrimarySource.XSKT_COM_VN, identity, payload),
            PrimarySource.MINH_CHINH to found(PrimarySource.MINH_CHINH, identity, payload),
            PrimarySource.MINH_NGOC_NET_VN to SourceFetchResult.Unavailable(
                "fixture third provider unavailable"
            )
        )

        val dayIdentity = identity(
            "LOTTO_5_35", "01041", "DAY_13", "2026-12-04T06:00:00Z"
        )
        val dayPayload = LotteryResultPayload.NumberDraw(
            "LOTTO_5_35", listOf("1", "5", "13", "19", "32"), "9"
        )
        val dayReport = runBlocking {
            coordinator(dayIdentity, agreeingSources(dayIdentity, dayPayload)).refresh(dayIdentity)
        }
        assertEquals(ManualRefreshStatus.SAVED, dayReport.status)

        val nightIdentity = identity(
            "LOTTO_5_35", "01041", "NIGHT_21", "2026-12-04T14:00:00Z"
        )
        val nightPayload = LotteryResultPayload.NumberDraw(
            "LOTTO_5_35", listOf("8", "10", "15", "27", "34"), "9"
        )
        val nightReport = runBlocking {
            coordinator(nightIdentity, agreeingSources(nightIdentity, nightPayload)).refresh(nightIdentity)
        }

        assertEquals(ManualRefreshStatus.STORAGE_REJECTED, nightReport.status)
        val stored = repository.readHistory(productId = "LOTTO_5_35")
        assertEquals(1, stored.size)
        assertEquals("01041", stored.single().identity.drawId)
        assertEquals("DAY_13", stored.single().identity.drawSlot)
    }

    @Test
    fun conflictingThreeProviderResultsPersistAuditButNeverCanonicalHistory() {
        val identity = identity(
            "MEGA_6_45",
            "01600",
            "EVENING",
            "2026-12-04T11:00:00Z"
        )
        val results = mapOf(
            PrimarySource.XSKT_COM_VN to found(
                PrimarySource.XSKT_COM_VN,
                identity,
                LotteryResultPayload.NumberDraw("MEGA_6_45", listOf("1", "2", "3", "4", "5", "6"))
            ),
            PrimarySource.MINH_CHINH to found(
                PrimarySource.MINH_CHINH,
                identity,
                LotteryResultPayload.NumberDraw("MEGA_6_45", listOf("7", "8", "9", "10", "11", "12"))
            ),
            PrimarySource.MINH_NGOC_NET_VN to found(
                PrimarySource.MINH_NGOC_NET_VN,
                identity,
                LotteryResultPayload.NumberDraw("MEGA_6_45", listOf("13", "14", "15", "16", "17", "18"))
            )
        )

        val report = runBlocking { coordinator(identity, results).refresh(identity) }

        assertEquals(ManualRefreshStatus.CONFLICT, report.status)
        assertEquals(VerificationStatus.CONFLICT, report.verification?.status)
        assertTrue(repository.readHistory(productId = identity.productId).isEmpty())
        val audit = repository.readForIdentity(identity).single()
        assertEquals(VerificationStatus.CONFLICT, audit.verification?.status)
        assertEquals(3, audit.evidenceRecordIdsBySource.size)
    }

    @Test
    fun staleAgreeingEvidenceFailsAdmissionAndNeverWritesCanonicalHistory() {
        val identity = identity(
            "MEGA_6_45",
            "01601",
            "EVENING",
            "2026-12-04T11:00:00Z"
        )
        val payload = LotteryResultPayload.NumberDraw(
            "MEGA_6_45",
            listOf("13", "23", "30", "32", "33", "40")
        )
        val results = mapOf(
            PrimarySource.XSKT_COM_VN to found(
                PrimarySource.XSKT_COM_VN, identity, payload, retrievedOffsetSeconds = -60
            ),
            PrimarySource.MINH_CHINH to found(
                PrimarySource.MINH_CHINH, identity, payload, retrievedOffsetSeconds = -60
            ),
            PrimarySource.MINH_NGOC_NET_VN to SourceFetchResult.Unavailable(
                "fixture third provider unavailable"
            )
        )

        val report = runBlocking { coordinator(identity, results).refresh(identity) }

        assertEquals(ManualRefreshStatus.ADMISSION_REJECTED, report.status)
        assertEquals(VerificationStatus.TRUE, report.verification?.status)
        assertTrue(report.detail.contains("chronology"))
        assertTrue(repository.readHistory(productId = identity.productId).isEmpty())
        val audit = repository.readForIdentity(identity).single()
        assertEquals(VerificationStatus.TRUE, audit.verification?.status)
        assertEquals(2, audit.evidenceRecordIdsBySource.size)
    }

    private fun coordinator(
        identity: DrawIdentity,
        results: Map<PrimarySource, SourceFetchResult>
    ): ManualRefreshCoordinator {
        val adapters = listOf(
            PrimarySource.XSKT_COM_VN,
            PrimarySource.MINH_CHINH,
            PrimarySource.MINH_NGOC_NET_VN
        ).map { source -> FixedAdapter(source, results.getValue(source)) }
        return ManualRefreshCoordinator(
            adapters = adapters,
            evidenceStore = evidenceStore,
            createVerifiedPoolRecord = CreateVerifiedPoolRecordUseCase(
                EvaluateStoredTrainingAdmissionUseCase(evidenceStore)
            ),
            historyRepository = repository,
            reconciliationAuditStore = repository,
            clock = { identity.drawAt.plusSeconds(600) }
        )
    }

    private fun found(
        source: PrimarySource,
        identity: DrawIdentity,
        payload: LotteryResultPayload,
        retrievedOffsetSeconds: Long = 60
    ): SourceFetchResult.Found {
        val normalized = canonicalResult(payload)
        val raw = (
            "fixture|" + source.name + "|" + identity.drawId + "|" + normalized +
                "|" + retrievedOffsetSeconds
            ).toByteArray(Charsets.UTF_8)
        val observation = SourceObservation(
            source = source,
            identity = identity,
            normalizedResult = normalized,
            retrievedAt = identity.drawAt.plusSeconds(retrievedOffsetSeconds),
            parserVersion = "manual-refresh-sqlite-integration-v1",
            sha256 = sha256(raw)
        )
        val url = sourceUrl(source) + "/fixture/" + identity.drawId
        return SourceFetchResult.Found(
            PrimarySourceCapture(
                observation = observation,
                sourceUrl = url,
                rawEvidence = raw,
                payload = payload,
                requestedUrl = url,
                httpStatusCode = 200,
                responseHeaders = emptyMap()
            )
        )
    }

    private fun sourceUrl(source: PrimarySource): String = when (source) {
        PrimarySource.XSKT_COM_VN -> "https://xskt.com.vn"
        PrimarySource.MINH_CHINH -> "https://minhchinh.com"
        PrimarySource.MINH_NGOC_NET_VN -> "https://xosominhngoc.net.vn"
        else -> error("Inactive sources cannot be used in the integration fixture.")
    }

    private fun canonicalResult(payload: LotteryResultPayload): String = when (payload) {
        is LotteryResultPayload.NumberDraw -> payload.mainNumbers.joinToString(",") +
            (payload.specialNumber?.let { "|S:" + it } ?: "")
        is LotteryResultPayload.ThreeDigitDraw -> payload.prizeGroups.toSortedMap()
            .entries.joinToString("|") { entry ->
                entry.key + ":" + entry.value.joinToString(",")
            }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun identity(
        productId: String,
        drawId: String,
        slot: String,
        drawAt: String
    ) = DrawIdentity(productId, drawId, Instant.parse(drawAt), slot)

    private data class RefreshScenario(
        val identity: DrawIdentity,
        val payload: LotteryResultPayload
    )

    private class FixedAdapter(
        override val source: PrimarySource,
        private val result: SourceFetchResult
    ) : PrimarySourceAdapter {
        override suspend fun fetch(identity: DrawIdentity): SourceFetchResult = result
    }

    private companion object {
        const val DATABASE_NAME = "lotosi-canonical-history.db"
    }
}
