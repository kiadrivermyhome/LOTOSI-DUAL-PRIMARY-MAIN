package com.lotosi.app.data

import com.lotosi.app.domain.CreateVerifiedPoolRecordUseCase
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.EvaluateStoredTrainingAdmissionUseCase
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.LotteryResultPayloadCanonicalizer
import com.lotosi.app.domain.SourceObservation
import com.lotosi.app.domain.SourceEvidenceStore
import com.lotosi.app.domain.StoredSourceEvidence
import com.lotosi.app.domain.VerificationStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.CancellationException

class ManualRefreshCoordinatorTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private val drawAt = Instant.parse("2026-12-02T11:00:00Z")
    private val retrievedAt = Instant.parse("2026-12-02T11:30:00Z")
    private val evaluatedAt = Instant.parse("2026-12-02T12:00:00Z")
    private val identity = DrawIdentity("MEGA_6_45", "01596", drawAt, "EVENING")
    private val matchingNumbers = listOf("1", "2", "3", "4", "5", "6")
    private val dissentingNumbers = listOf("7", "8", "9", "10", "11", "12")

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun sourceUrl(source: PrimarySource): String = when (source) {
        PrimarySource.XSKT_COM_VN -> "https://xskt.com.vn/result"
        PrimarySource.MINH_CHINH -> "https://minhchinh.com/result"
        PrimarySource.MINH_NGOC_NET_VN -> "https://xosominhngoc.net.vn/result"
        PrimarySource.VIETVUDANH_GITHUB -> VietVuDanhJsonlParser.urlFor("MEGA_6_45")
        else -> error("Inactive source is not valid for this test.")
    }

    private fun found(
        source: PrimarySource,
        numbers: List<String> = matchingNumbers,
        captureIdentity: DrawIdentity = identity,
        responseHeaders: Map<String, String> = mapOf(
            "content-type" to "text/html; charset=UTF-8",
            "etag" to "manual-${source.name}"
        ),
        specialNumber: String? = null,
        legacyBonusInResultKey: Boolean = false
    ): SourceFetchResult.Found {
        val payload = LotteryResultPayload.NumberDraw(captureIdentity.productId, numbers, specialNumber)
        val raw = "captured:${source.name}:${numbers.joinToString(",")}:bonus=${specialNumber.orEmpty()}".toByteArray()
        val normalized = LotteryResultPayloadCanonicalizer.normalizedResult(payload) +
            if (legacyBonusInResultKey && specialNumber != null) "|S:$specialNumber" else ""
        val observation = SourceObservation(
            source, captureIdentity, normalized, retrievedAt, "manual-refresh-test-v1", sha256(raw)
        )
        return SourceFetchResult.Found(
            PrimarySourceCapture(
                observation = observation,
                sourceUrl = sourceUrl(source),
                rawEvidence = raw,
                payload = payload,
                requestedUrl = sourceUrl(source).replace("/result", "/requested"),
                httpStatusCode = 200,
                responseHeaders = responseHeaders
            )
        )
    }

    private class StubAdapter(
        override val source: PrimarySource,
        private val response: SourceFetchResult,
        private val calls: MutableMap<PrimarySource, Int>,
        private val failure: Exception? = null
    ) : PrimarySourceAdapter {
        override suspend fun fetch(identity: DrawIdentity): SourceFetchResult {
            calls[source] = (calls[source] ?: 0) + 1
            failure?.let { throw it }
            return response
        }
    }

    private class RecordingAuditStore(private val failAppend: Boolean = false) : SourceReconciliationAuditStore {
        val audits = mutableListOf<SourceReconciliationAudit>()
        override fun append(audit: SourceReconciliationAudit): String {
            check(!failAppend) { "simulated reconciliation audit storage failure" }
            audits += audit
            return audit.attemptId
        }
        override fun readForIdentity(identity: com.lotosi.app.domain.DrawIdentity) =
            audits.filter { it.identity == identity }
    }

    private class RecordingHistoryWriter(
        private val nextResult: CanonicalDrawWriteResult = CanonicalDrawWriteResult.INSERTED
    ) : CanonicalDrawHistoryWriter {
        var calls = 0
        val savedRecords = mutableListOf<com.lotosi.app.domain.VerifiedPoolRecord>()
        override fun save(record: com.lotosi.app.domain.VerifiedPoolRecord): CanonicalDrawWriteResult {
            calls++
            if (nextResult == CanonicalDrawWriteResult.INSERTED) savedRecords += record
            return nextResult
        }
    }

    private data class Fixture(
        val evidenceStore: FileImmutableEvidenceRepository,
        val history: RecordingHistoryWriter,
        val auditStore: RecordingAuditStore,
        val calls: MutableMap<PrimarySource, Int>,
        val coordinator: ManualRefreshCoordinator
    )

    private fun fixture(
        responses: Map<PrimarySource, SourceFetchResult>,
        historyResult: CanonicalDrawWriteResult = CanonicalDrawWriteResult.INSERTED,
        clock: () -> Instant = { evaluatedAt },
        adapterSources: List<PrimarySource> = listOf(
            PrimarySource.XSKT_COM_VN,
            PrimarySource.MINH_CHINH,
            PrimarySource.MINH_NGOC_NET_VN
        ),
        auditWriteFailure: Boolean = false,
        evidenceAppendFailure: Boolean = false,
        adapterFailures: Map<PrimarySource, Exception> = emptyMap()
    ): Fixture {
        val evidence = FileImmutableEvidenceRepository(temporaryFolder.newFolder())
        val evidenceWriter: SourceEvidenceStore = if (evidenceAppendFailure) {
            object : SourceEvidenceStore {
                override fun append(record: StoredSourceEvidence): String =
                    error("simulated immutable evidence storage failure")
                override fun read(recordId: String) = evidence.read(recordId)
                override fun listRecordIds(): List<String> = evidence.listRecordIds()
            }
        } else evidence
        val history = RecordingHistoryWriter(historyResult)
        val calls = mutableMapOf<PrimarySource, Int>()
        val adapters = adapterSources.map { source ->
            StubAdapter(
                source,
                responses[source] ?: SourceFetchResult.NotPublished,
                calls,
                adapterFailures[source]
            )
        }
        val creator = CreateVerifiedPoolRecordUseCase(EvaluateStoredTrainingAdmissionUseCase(evidence))
        val auditStore = RecordingAuditStore(auditWriteFailure)
        return Fixture(
            evidence, history, auditStore, calls,
            ManualRefreshCoordinator(adapters, evidenceWriter, creator, history, auditStore, clock)
        )
    }

    private fun refresh(fixture: Fixture) = runBlocking {
        fixture.coordinator.refresh(identity)
    }

    @Test
    fun twoMatchingSourcesAndDissentingThirdSourceSaveOnlyTheQuorumPair() {
        val fixture = fixture(
            mapOf(
                PrimarySource.XSKT_COM_VN to found(PrimarySource.XSKT_COM_VN),
                PrimarySource.MINH_CHINH to found(PrimarySource.MINH_CHINH),
                PrimarySource.MINH_NGOC_NET_VN to found(PrimarySource.MINH_NGOC_NET_VN, dissentingNumbers)
            )
        )
        val report = refresh(fixture)

        assertEquals(ManualRefreshStatus.SAVED, report.status)
        assertEquals(VerificationStatus.TRUE, report.verification?.status)
        assertEquals(setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH), report.verification?.agreeingSources)
        assertEquals(setOf(PrimarySource.MINH_NGOC_NET_VN), report.verification?.dissentingSources)
        assertEquals(3, report.evidenceRecordIds.size)
        assertEquals(3, fixture.evidenceStore.listRecordIds().size)
        report.evidenceRecordIds.forEach { (source, recordId) ->
            val stored = requireNotNull(fixture.evidenceStore.read(recordId))
            assertEquals(sourceUrl(source).replace("/result", "/requested"), stored.requestedUrl)
            assertEquals(sourceUrl(source), stored.sourceUrl)
            assertEquals(200, stored.httpStatusCode)
            assertEquals("text/html; charset=UTF-8", stored.responseHeaders["content-type"])
            assertEquals("manual-${source.name}", stored.responseHeaders["etag"])
        }
        assertEquals(1, fixture.auditStore.audits.size)
        val audit = fixture.auditStore.audits.single()
        assertEquals(report.auditRecordId, audit.attemptId)
        assertEquals(setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH), audit.verification?.agreeingSources)
        assertEquals(setOf(PrimarySource.MINH_NGOC_NET_VN), audit.verification?.dissentingSources)
        assertEquals(3, audit.evidenceRecordIdsBySource.size)
        assertEquals(3, audit.observationsBySource.size)
        assertEquals(1, fixture.history.calls)
        assertEquals(
            setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH),
            fixture.history.savedRecords.single().evidenceRecordIds.keys
        )
        assertEquals(3, fixture.calls.values.sum())
    }

    @Test
    fun twoMatchingSourcesAreSufficientWhenThirdSourceIsUnavailable() {
        val fixture = fixture(
            mapOf(
                PrimarySource.XSKT_COM_VN to found(PrimarySource.XSKT_COM_VN),
                PrimarySource.MINH_CHINH to found(PrimarySource.MINH_CHINH),
                PrimarySource.MINH_NGOC_NET_VN to SourceFetchResult.Unavailable("provider timeout")
            )
        )
        val report = refresh(fixture)

        assertEquals(ManualRefreshStatus.SAVED, report.status)
        assertEquals(VerificationStatus.TRUE, report.verification?.status)
        assertEquals("UNAVAILABLE: provider timeout", report.sourceOutcomes[PrimarySource.MINH_NGOC_NET_VN])
        assertEquals(1, fixture.history.calls)
        assertEquals(
            setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH),
            fixture.history.savedRecords.single().evidenceRecordIds.keys
        )
    }

    @Test
    fun everyPossiblePairAmongThreeApprovedSourcesCanPassAdmissionAndPersistCanonicalHistory() {
        val pairs = listOf(
            listOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH),
            listOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_NGOC_NET_VN),
            listOf(PrimarySource.MINH_CHINH, PrimarySource.MINH_NGOC_NET_VN)
        )

        pairs.forEach { pair ->
            val fixture = fixture(
                responses = pair.associateWith { source -> found(source) },
                adapterSources = pair
            )
            val report = refresh(fixture)

            assertEquals("$pair must be accepted", ManualRefreshStatus.SAVED, report.status)
            assertEquals("$pair must verify TRUE", VerificationStatus.TRUE, report.verification?.status)
            assertEquals(pair.toSet(), report.verification?.agreeingSources)
            assertEquals(pair.toSet(), fixture.history.savedRecords.single().evidenceRecordIds.keys)
            assertEquals(1, fixture.history.calls)
            assertEquals(1, fixture.history.savedRecords.size)
        }
    }

    @Test
    fun oneMatchingSourceRemainsPendingAndNeverWritesCanonicalHistory() {
        val fixture = fixture(
            mapOf(
                PrimarySource.XSKT_COM_VN to found(PrimarySource.XSKT_COM_VN),
                PrimarySource.MINH_CHINH to SourceFetchResult.NotPublished,
                PrimarySource.MINH_NGOC_NET_VN to SourceFetchResult.Unavailable("offline")
            )
        )
        val report = refresh(fixture)

        assertEquals(ManualRefreshStatus.PENDING, report.status)
        assertEquals(VerificationStatus.PENDING, report.verification?.status)
        assertEquals(1, fixture.auditStore.audits.size)
        assertEquals("UNAVAILABLE: offline", fixture.auditStore.audits.single().sourceOutcomes[PrimarySource.MINH_NGOC_NET_VN])
        assertEquals(0, fixture.history.calls)
        assertTrue(fixture.history.savedRecords.isEmpty())
    }

    @Test
    fun threeDifferentResultsAreConflictAndNeverWriteHistory() {
        val fixture = fixture(
            mapOf(
                PrimarySource.XSKT_COM_VN to found(PrimarySource.XSKT_COM_VN, matchingNumbers),
                PrimarySource.MINH_CHINH to found(PrimarySource.MINH_CHINH, dissentingNumbers),
                PrimarySource.MINH_NGOC_NET_VN to found(
                    PrimarySource.MINH_NGOC_NET_VN, listOf("13", "14", "15", "16", "17", "18")
                )
            )
        )
        val report = refresh(fixture)

        assertEquals(ManualRefreshStatus.CONFLICT, report.status)
        assertEquals(VerificationStatus.CONFLICT, report.verification?.status)
        assertEquals(1, fixture.auditStore.audits.size)
        assertEquals(3, fixture.auditStore.audits.single().evidenceRecordIdsBySource.size)
        assertEquals(0, fixture.history.calls)
        assertTrue(fixture.history.savedRecords.isEmpty())
    }

    @Test
    fun legacyPowerJackpot2ObservationMetadataStillAdmitsSixMainNumbersOnly() = runBlocking {
        val powerIdentity = DrawIdentity(
            "POWER_6_55", "01437", Instant.parse("2026-12-02T11:00:00Z"), "EVENING"
        )
        val sixMainNumbers = listOf("4", "27", "37", "39", "42", "49")
        val fixture = fixture(
            responses = mapOf(
                PrimarySource.XSKT_COM_VN to found(
                    PrimarySource.XSKT_COM_VN,
                    sixMainNumbers,
                    powerIdentity,
                    specialNumber = "23",
                    legacyBonusInResultKey = true
                ),
                PrimarySource.MINH_CHINH to found(
                    PrimarySource.MINH_CHINH,
                    sixMainNumbers,
                    powerIdentity
                )
            ),
            adapterSources = listOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH)
        )

        val report = fixture.coordinator.refresh(powerIdentity)

        assertEquals(ManualRefreshStatus.SAVED, report.status)
        assertEquals(VerificationStatus.TRUE, report.verification?.status)
        val saved = fixture.history.savedRecords.single().payload as LotteryResultPayload.NumberDraw
        assertEquals(sixMainNumbers, saved.mainNumbers)
        assertEquals(null, saved.specialNumber)
    }

    @Test
    fun lottoSourcesWithDifferentOptionalBonusesStillReachMainNumberQuorum() = runBlocking {
        val lottoIdentity = DrawIdentity(
            "LOTTO_5_35", "01060", Instant.parse("2026-12-02T06:00:00Z"), "DAY_13"
        )
        val lottoNumbers = listOf("1", "8", "15", "22", "29")
        val fixture = fixture(
            responses = mapOf(
                PrimarySource.XSKT_COM_VN to found(
                    PrimarySource.XSKT_COM_VN, lottoNumbers, lottoIdentity, specialNumber = "4"
                ),
                PrimarySource.MINH_CHINH to found(
                    PrimarySource.MINH_CHINH, lottoNumbers, lottoIdentity, specialNumber = "5"
                )
            ),
            adapterSources = listOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH)
        )

        val report = fixture.coordinator.refresh(lottoIdentity)

        assertEquals(ManualRefreshStatus.SAVED, report.status)
        assertEquals(VerificationStatus.TRUE, report.verification?.status)
        val saved = fixture.history.savedRecords.single().payload as LotteryResultPayload.NumberDraw
        assertEquals(lottoNumbers, saved.mainNumbers)
        assertEquals(null, saved.specialNumber)
    }

    @Test
    fun lottoBonusIsPreservedWhenAtLeastTwoAgreeOnTheOptionalValue() = runBlocking {
        val lottoIdentity = DrawIdentity(
            "LOTTO_5_35", "01061", Instant.parse("2026-12-02T06:00:00Z"), "DAY_13"
        )
        val lottoNumbers = listOf("2", "9", "16", "23", "30")
        val fixture = fixture(
            responses = mapOf(
                PrimarySource.XSKT_COM_VN to found(
                    PrimarySource.XSKT_COM_VN, lottoNumbers, lottoIdentity, specialNumber = "8"
                ),
                PrimarySource.MINH_CHINH to found(
                    PrimarySource.MINH_CHINH, lottoNumbers, lottoIdentity, specialNumber = "8"
                )
            ),
            adapterSources = listOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH)
        )

        val report = fixture.coordinator.refresh(lottoIdentity)

        assertEquals(ManualRefreshStatus.SAVED, report.status)
        val saved = fixture.history.savedRecords.single().payload as LotteryResultPayload.NumberDraw
        assertEquals("8", saved.specialNumber)
    }

    @Test
    fun legacyBonusSuffixedLottoEvidenceStillPassesMainNumberQuorum() = runBlocking {
        val lottoIdentity = DrawIdentity(
            "LOTTO_5_35", "01062", Instant.parse("2026-12-02T06:00:00Z"), "DAY_13"
        )
        val lottoNumbers = listOf("3", "10", "17", "24", "31")
        val fixture = fixture(
            responses = mapOf(
                PrimarySource.XSKT_COM_VN to found(
                    PrimarySource.XSKT_COM_VN,
                    lottoNumbers,
                    lottoIdentity,
                    specialNumber = "6",
                    legacyBonusInResultKey = true
                ),
                PrimarySource.MINH_CHINH to found(
                    PrimarySource.MINH_CHINH,
                    lottoNumbers,
                    lottoIdentity,
                    specialNumber = "6",
                    legacyBonusInResultKey = true
                )
            ),
            adapterSources = listOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH)
        )

        val report = fixture.coordinator.refresh(lottoIdentity)

        assertEquals(ManualRefreshStatus.SAVED, report.status)
        assertEquals(VerificationStatus.TRUE, report.verification?.status)
        val saved = fixture.history.savedRecords.single().payload as LotteryResultPayload.NumberDraw
        assertEquals(lottoNumbers, saved.mainNumbers)
        assertEquals("6", saved.specialNumber)
    }

    @Test
    fun preFetchedDiscoveryEvidenceIsAdmittedWithoutProviderRefetch() = runBlocking {
        val fixture = fixture(
            mapOf(
                PrimarySource.XSKT_COM_VN to SourceFetchResult.NotPublished,
                PrimarySource.MINH_CHINH to SourceFetchResult.NotPublished,
                PrimarySource.MINH_NGOC_NET_VN to SourceFetchResult.NotPublished
            )
        )
        val preFetched = listOf(
            (found(PrimarySource.XSKT_COM_VN) as SourceFetchResult.Found).capture,
            (found(PrimarySource.MINH_CHINH) as SourceFetchResult.Found).capture
        )
        val report = fixture.coordinator.refresh(
            identity,
            preFetched,
            mapOf(PrimarySource.MINH_NGOC_NET_VN to "NOT_PUBLISHED")
        )

        assertEquals(ManualRefreshStatus.SAVED, report.status)
        assertEquals(VerificationStatus.TRUE, report.verification?.status)
        assertEquals(0, fixture.calls.values.sum())
        assertEquals(1, fixture.history.calls)
        assertEquals(2, report.evidenceRecordIds.size)
        assertEquals("NOT_PUBLISHED", report.sourceOutcomes[PrimarySource.MINH_NGOC_NET_VN])
    }

    @Test
    fun cancellationFromProviderFetchIsRethrownWithoutTryingMoreSourcesOrWritingHistory() {
        val cancellation = CancellationException("simulated user cancellation")
        val fixture = fixture(
            responses = mapOf(
                PrimarySource.XSKT_COM_VN to found(PrimarySource.XSKT_COM_VN),
                PrimarySource.MINH_CHINH to found(PrimarySource.MINH_CHINH),
                PrimarySource.MINH_NGOC_NET_VN to found(PrimarySource.MINH_NGOC_NET_VN)
            ),
            adapterSources = listOf(
                PrimarySource.XSKT_COM_VN,
                PrimarySource.MINH_CHINH,
                PrimarySource.MINH_NGOC_NET_VN
            ),
            adapterFailures = mapOf(PrimarySource.XSKT_COM_VN to cancellation)
        )

        val thrown = runCatching { refresh(fixture) }.exceptionOrNull()

        assertTrue(thrown is CancellationException)
        assertEquals(mapOf(PrimarySource.XSKT_COM_VN to 1), fixture.calls)
        assertEquals(0, fixture.history.calls)
        assertTrue(fixture.auditStore.audits.isEmpty())
        assertTrue(fixture.evidenceStore.listRecordIds().isEmpty())
    }

    @Test
    fun invalidAdapterSetIsRejectedBeforeAnyProviderFetch() {
        val fixture = fixture(
            emptyMap(),
            adapterSources = listOf(
                PrimarySource.XSKT_COM_VN,
                PrimarySource.XSKT_COM_VN,
                PrimarySource.MINH_CHINH
            )
        )
        val report = refresh(fixture)

        assertEquals(ManualRefreshStatus.INVALID_SOURCE_SET, report.status)
        assertTrue(fixture.calls.isEmpty())
        assertEquals(0, fixture.history.calls)
    }

    @Test
    fun malformedAgeFromSourcesIsExcludedBeforeEvidenceAndQuorumAdmission() {
        val malformedAge = mapOf(
            "content-type" to "text/html; charset=UTF-8",
            "age" to "seven-hundred"
        )
        val fixture = fixture(
            mapOf(
                PrimarySource.XSKT_COM_VN to found(
                    PrimarySource.XSKT_COM_VN,
                    responseHeaders = malformedAge
                ),
                PrimarySource.MINH_CHINH to found(
                    PrimarySource.MINH_CHINH,
                    responseHeaders = malformedAge
                ),
                PrimarySource.MINH_NGOC_NET_VN to SourceFetchResult.NotPublished
            )
        )

        val report = refresh(fixture)

        assertEquals(ManualRefreshStatus.PENDING, report.status)
        assertEquals(
            "INVALID: malformed Age response metadata; cache freshness is uncertain",
            report.sourceOutcomes[PrimarySource.XSKT_COM_VN]
        )
        assertEquals(
            "INVALID: malformed Age response metadata; cache freshness is uncertain",
            report.sourceOutcomes[PrimarySource.MINH_CHINH]
        )
        assertTrue(report.evidenceRecordIds.isEmpty())
        assertTrue(fixture.evidenceStore.listRecordIds().isEmpty())
        assertEquals(1, fixture.auditStore.audits.size)
        assertTrue(fixture.auditStore.audits.single().evidenceRecordIdsBySource.isEmpty())
        assertEquals(0, fixture.history.calls)
        assertTrue(fixture.history.savedRecords.isEmpty())
    }

    @Test
    fun failedChronologyAdmissionNeverWritesCanonicalHistory() {
        val fixture = fixture(
            mapOf(
                PrimarySource.XSKT_COM_VN to found(PrimarySource.XSKT_COM_VN),
                PrimarySource.MINH_CHINH to found(PrimarySource.MINH_CHINH)
            ),
            clock = { retrievedAt.minusSeconds(1) }
        )
        val report = refresh(fixture)

        assertEquals(ManualRefreshStatus.ADMISSION_REJECTED, report.status)
        assertTrue(report.detail.contains("chronology"))
        assertEquals(0, fixture.history.calls)
        assertTrue(fixture.history.savedRecords.isEmpty())
    }

    @Test
    fun canonicalStorageConflictIsReportedWithoutClaimingSave() {
        val fixture = fixture(
            mapOf(
                PrimarySource.XSKT_COM_VN to found(PrimarySource.XSKT_COM_VN),
                PrimarySource.MINH_CHINH to found(PrimarySource.MINH_CHINH)
            ),
            historyResult = CanonicalDrawWriteResult.CONFLICT_REJECTED
        )
        val report = refresh(fixture)

        assertEquals(ManualRefreshStatus.STORAGE_REJECTED, report.status)
        assertEquals(1, fixture.history.calls)
        assertTrue(fixture.history.savedRecords.isEmpty())
    }

    @Test
    fun refreshedEvidenceForAnAlreadyCanonicalResultReturnsAlreadyCurrent() {
        val fixture = fixture(
            mapOf(
                PrimarySource.XSKT_COM_VN to found(PrimarySource.XSKT_COM_VN),
                PrimarySource.MINH_CHINH to found(PrimarySource.MINH_CHINH)
            ),
            historyResult = CanonicalDrawWriteResult.ALREADY_CURRENT_EVIDENCE_REFRESHED
        )
        val report = refresh(fixture)

        assertEquals(ManualRefreshStatus.ALREADY_CURRENT, report.status)
        assertTrue(report.detail.contains("Original evidence links were preserved"))
        assertEquals(1, fixture.history.calls)
        assertTrue(fixture.history.savedRecords.isEmpty())
        assertEquals(2, report.evidenceRecordIds.size)
        assertEquals(1, fixture.auditStore.audits.size)
    }

    @Test
    fun evidenceStorageFailureExcludesSourceAndBlocksCanonicalHistoryAdmission() {
        val fixture = fixture(
            mapOf(
                PrimarySource.XSKT_COM_VN to found(PrimarySource.XSKT_COM_VN),
                PrimarySource.MINH_CHINH to found(PrimarySource.MINH_CHINH),
                PrimarySource.MINH_NGOC_NET_VN to SourceFetchResult.NotPublished
            ),
            evidenceAppendFailure = true
        )

        val report = refresh(fixture)

        assertEquals(ManualRefreshStatus.PENDING, report.status)
        assertEquals(VerificationStatus.PENDING, report.verification?.status)
        assertTrue(
            report.sourceOutcomes.getValue(PrimarySource.XSKT_COM_VN)
                .startsWith("EVIDENCE_REJECTED:")
        )
        assertTrue(
            report.sourceOutcomes.getValue(PrimarySource.MINH_CHINH)
                .startsWith("EVIDENCE_REJECTED:")
        )
        assertTrue(report.evidenceRecordIds.isEmpty())
        assertEquals(1, fixture.auditStore.audits.size)
        assertTrue(fixture.auditStore.audits.single().evidenceRecordIdsBySource.isEmpty())
        assertEquals(0, fixture.history.calls)
        assertTrue(fixture.history.savedRecords.isEmpty())
        assertTrue(fixture.evidenceStore.listRecordIds().isEmpty())
    }

    @Test
    fun auditPersistenceFailureBlocksCanonicalAdmissionAndWrite() {
        val fixture = fixture(
            mapOf(
                PrimarySource.XSKT_COM_VN to found(PrimarySource.XSKT_COM_VN),
                PrimarySource.MINH_CHINH to found(PrimarySource.MINH_CHINH),
                PrimarySource.MINH_NGOC_NET_VN to SourceFetchResult.Unavailable("provider timeout")
            ),
            auditWriteFailure = true
        )
        val report = refresh(fixture)

        assertEquals(ManualRefreshStatus.STORAGE_REJECTED, report.status)
        assertTrue(report.detail.contains("audit"))
        assertEquals(0, fixture.history.calls)
        assertTrue(fixture.history.savedRecords.isEmpty())
        assertTrue(fixture.auditStore.audits.isEmpty())
    }

    @Test
    fun wrongDrawIdentityCaptureIsRejectedAndCannotCompleteQuorum() {
        val otherIdentity = identity.copy(drawId = "different-draw")
        val fixture = fixture(
            mapOf(
                PrimarySource.XSKT_COM_VN to found(
                    PrimarySource.XSKT_COM_VN, captureIdentity = otherIdentity
                ),
                PrimarySource.MINH_CHINH to found(PrimarySource.MINH_CHINH)
            )
        )
        val report = refresh(fixture)

        assertEquals(ManualRefreshStatus.PENDING, report.status)
        assertEquals(
            "INVALID: source, draw identity, payload or raw digest mismatch",
            report.sourceOutcomes[PrimarySource.XSKT_COM_VN]
        )
        assertEquals(0, fixture.history.calls)
    }

    @Test
    fun twoConfiguredMatchingAdaptersAreSufficientWhenThirdAdapterIsMissing() {
        val fixture = fixture(
            mapOf(
                PrimarySource.XSKT_COM_VN to found(PrimarySource.XSKT_COM_VN),
                PrimarySource.MINH_CHINH to found(PrimarySource.MINH_CHINH)
            ),
            adapterSources = listOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH)
        )

        val report = refresh(fixture)

        assertEquals(ManualRefreshStatus.SAVED, report.status)
        assertEquals(VerificationStatus.TRUE, report.verification?.status)
        assertEquals("UNAVAILABLE: adapter not configured", report.sourceOutcomes[PrimarySource.MINH_NGOC_NET_VN])
        assertEquals(1, fixture.history.calls)
        assertEquals(
            setOf(PrimarySource.XSKT_COM_VN, PrimarySource.MINH_CHINH),
            fixture.history.savedRecords.single().evidenceRecordIds.keys
        )
    }


}
