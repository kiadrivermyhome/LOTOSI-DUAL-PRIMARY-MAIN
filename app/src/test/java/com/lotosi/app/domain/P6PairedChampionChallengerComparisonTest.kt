package com.lotosi.app.domain

import com.lotosi.app.data.PrimarySource
import com.lotosi.app.data.FileP6PairedChampionChallengerReportRepository
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class P6PairedChampionChallengerComparisonTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val trainingFreeze = Instant.parse("2026-12-05T07:00:00Z")
    private val evaluationVersion = "paired-oos-v1"
    private val scheduledDates = listOf(
        LocalDate.of(2026, 12, 6),
        LocalDate.of(2026, 12, 9),
        LocalDate.of(2026, 12, 11),
        LocalDate.of(2026, 12, 13),
        LocalDate.of(2026, 12, 16),
        LocalDate.of(2026, 12, 18),
        LocalDate.of(2026, 12, 20),
        LocalDate.of(2026, 12, 23),
        LocalDate.of(2026, 12, 25),
        LocalDate.of(2026, 12, 27),
        LocalDate.of(2026, 12, 30),
        LocalDate.of(2027, 1, 1)
    )

    private fun sha(value: String) = java.security.MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private val actualNumbers = listOf("10", "11", "12", "13", "14", "15")

    private fun candidateNumbers(hits: Int, fillerSeed: Int): List<String> {
        require(hits in 0..6)
        val selected = actualNumbers.take(hits).toMutableList()
        val available = (1..45).map(Int::toString).filter { it !in actualNumbers }
        val offset = fillerSeed % available.size
        val rotated = available.drop(offset) + available.take(offset)
        selected += rotated.take(6 - selected.size)
        return selected.sortedBy { it.toInt() }
    }

    private fun actual(index: Int, numbers: List<String> = actualNumbers) =
        CanonicalDrawHistoryRecord(
            identity = DrawIdentity(
                productId = "MEGA_6_45",
                drawId = (15_000 + index + 1).toString().padStart(5, '0'),
                drawAt = scheduledDates[index].atTime(18, 0).atZone(zone).toInstant(),
                drawSlot = "EVENING"
            ),
            poolId = LotteryDataPool.MEGA_POOL.poolId,
            payload = LotteryResultPayload.NumberDraw("MEGA_6_45", numbers),
            verificationStatus = VerificationStatus.TRUE.name,
            evidenceSha256BySource = mapOf(
                PrimarySource.XSKT_COM_VN.name to sha("xskt-" + index + "-" + numbers.joinToString()),
                PrimarySource.MINH_CHINH.name to sha("minhchinh-" + index + "-" + numbers.joinToString())
            )
        )

    private fun track(
        trackId: String,
        modelVersion: String,
        targetCount: Int = scheduledDates.size,
        snapshotNamespace: String = "shared",
        actualNumbersOverride: List<String> = actualNumbers,
        ticketBudget: Int = 2,
        hitsForIndex: (Int) -> Pair<Int, Int>
    ): P6OosModelTrack {
        val forecasts = mutableListOf<ForecastReceipt>()
        val evaluations = mutableListOf<ForecastEvaluationReceipt>()
        val evaluator = EvaluateForecastAgainstCanonicalDrawUseCase()

        repeat(targetCount) { index ->
            val date = scheduledDates[index]
            val targetAt = date.atTime(18, 0).atZone(zone).toInstant()
            val draw = actual(index, actualNumbersOverride)
            val (firstHits, secondHits) = hitsForIndex(index)
            val requestedHits = listOf(firstHits, secondHits) +
                if (ticketBudget > 2) List(ticketBudget - 2) { 1 } else emptyList()
            val candidates = requestedHits.mapIndexed { candidateIndex, hits ->
                ForecastCandidate(
                    rank = candidateIndex + 1,
                    score = 1.0 - candidateIndex * 0.1,
                    payload = LotteryResultPayload.NumberDraw(
                        "MEGA_6_45",
                        candidateNumbers(hits, candidateIndex + index * 3)
                    )
                )
            }
            val snapshotId = sha(snapshotNamespace + "-snapshot-" + index)
            val fingerprint = sha(snapshotNamespace + "-history-" + index)
            val forecast = ForecastReceiptCodec.create(
                ForecastReceiptRequest(
                    forecastRunId = trackId + "-forecast-" + (index + 1),
                    forecastCreatedAt = targetAt.minusSeconds(3_600),
                    productId = "MEGA_6_45",
                    drawSlot = "EVENING",
                    targetDrawDate = date,
                    targetDrawId = draw.identity.drawId,
                    targetDrawAt = targetAt,
                    inputCutoffAt = trainingFreeze.minusSeconds(60),
                    inputSnapshotId = snapshotId,
                    historyFingerprint = fingerprint,
                    featureArtifactId = null,
                    featureSchemaId = null,
                    predictorId = "audited-predictor",
                    predictorVersion = "1.0.0",
                    modelVersion = modelVersion,
                    scorePolicyVersion = "score-v1",
                    ticketBudget = ticketBudget,
                    candidates = candidates
                )
            )
            val scored = evaluator.execute(
                forecast,
                draw,
                evaluationVersion,
                Instant.parse("2027-02-01T12:00:00Z")
            ) as ForecastEvaluationResult.SCORED
            forecasts += forecast
            evaluations += scored.receipt
        }
        return P6OosModelTrack(trackId, forecasts, evaluations)
    }

    private fun request(
        champion: P6OosModelTrack = track("champion", "champion-v1") { 1 to 1 },
        challengers: List<P6OosModelTrack> = listOf(
            track("challenger-a", "challenger-a-v1") { index ->
                if (index % 2 == 0) 2 to 3 else 3 to 4
            }
        )
    ) = P6PairedOosComparisonRequest(
        champion = champion,
        challengers = challengers,
        trainingFreezeAt = trainingFreeze,
        oosStartAt = scheduledDates.first().atTime(18, 0).atZone(zone).toInstant(),
        oosEndAt = scheduledDates.last().atTime(18, 0).atZone(zone).toInstant(),
        evaluatedAt = Instant.parse("2027-02-01T12:00:00Z"),
        evaluationVersion = evaluationVersion,
        bootstrapIterations = 10_000,
        deterministicSeed = 20261205L
    )

    @Test
    fun pairedComparisonIncludesIndependentStudentTIntervalForDrawDeltas() {
        val outcome = P6PairedChampionChallengerComparisonUseCase().execute(request())
            as P6PairedChampionChallengerResult.COMPLETED
        val result = outcome.report.results.single()
        val studentT = requireNotNull(result.studentTAudit)

        assertEquals(result.drawCount, studentT.sampleCount)
        assertEquals(result.drawCount - 1, studentT.degreesOfFreedom)
        assertEquals(result.meanHitsDeltaPerTicket, studentT.mean, 1e-12)
        assertTrue(studentT.lowerBound <= studentT.mean)
        assertTrue(studentT.upperBound >= studentT.mean)
        assertEquals(0.95, studentT.confidenceLevel, 1e-12)
    }

    @Test
    fun compareAndPersistWritesImmutableAggregateReportAndReplayIsIdempotent() {
        val request = request()
        val repository = FileP6PairedChampionChallengerReportRepository(
            temporaryFolder.newFolder("p6-paired-report-store")
        )
        val useCase = CompareAndPersistP6PairedChampionChallengerUseCase(
            P6PairedChampionChallengerComparisonUseCase(),
            repository
        )

        val first = useCase.execute(request) as P6PairedChampionChallengerPersistenceResult.COMPLETED
        assertEquals(P6PairedReportWriteResult.INSERTED, first.persistence)
        assertEquals(null, P6PairedChampionChallengerReportCodec.validate(first.report))
        assertEquals(first.report, repository.read(first.report.reportId))
        assertEquals(1, repository.readAll().size)

        val replay = useCase.execute(request) as P6PairedChampionChallengerPersistenceResult.COMPLETED
        assertEquals(P6PairedReportWriteResult.ALREADY_IDENTICAL, replay.persistence)
        assertEquals(first.report.reportId, replay.report.reportId)
        assertEquals(1, repository.readAll().size)
    }

    @Test
    fun pairedReportCodecRoundTripsStudentTAndDetectsTampering() {
        val outcome = P6PairedChampionChallengerComparisonUseCase().execute(request())
            as P6PairedChampionChallengerResult.COMPLETED
        val report = P6PairedChampionChallengerReportCodec.withIdentity(outcome.report)
        val encoded = P6PairedChampionChallengerReportCodec.encode(report)
        val decoded = P6PairedChampionChallengerReportCodec.decode(encoded)

        assertEquals(report, decoded)
        assertEquals(report.reportId, decoded.reportId)
        assertTrue(decoded.results.single().studentTAudit != null)
        val score = decoded.results.single().perDrawScores.first()
        assertTrue(score.championForecastRunId!!.isNotBlank())
        assertTrue(score.challengerForecastRunId!!.isNotBlank())
        assertEquals(2, score.actualEvidenceSha256BySource.size)
        assertEquals("2027-02-01T12:00:00Z", decoded.evaluatedAt.toString())
        assertEquals(20261205L, decoded.deterministicSeed)
        val tampered = encoded.copyOf().also { it[it.lastIndex - 1] = (it[it.lastIndex - 1].toInt() xor 0x01).toByte() }
        assertTrue(runCatching { P6PairedChampionChallengerReportCodec.decode(tampered) }.isFailure)
    }

    @Test
    fun pairedReportStoreRejectsDifferentImmutableResultForSameComparisonIdentity() {
        val request = request()
        val outcome = P6PairedChampionChallengerComparisonUseCase().execute(request)
            as P6PairedChampionChallengerResult.COMPLETED
        val repository = FileP6PairedChampionChallengerReportRepository(
            temporaryFolder.newFolder("p6-paired-report-semantic-conflict")
        )
        val first = P6PairedChampionChallengerReportCodec.withIdentity(outcome.report)
        assertEquals(P6PairedReportWriteResult.INSERTED, repository.append(first))

        // A model version mutation under the same track/comparison identity must not
        // create a second aggregate report for the same immutable OOS target family.
        val alteredResult = first.results.single().copy(
            challengerPredictorVersion = "challenger-a-v2"
        )
        val conflictingDraft = first.copy(reportId = "", results = listOf(alteredResult))
        val conflict = P6PairedChampionChallengerReportCodec.withIdentity(conflictingDraft)
        assertTrue(repository.append(conflict) is P6PairedReportWriteResult.REJECTED)
        assertEquals(1, repository.readAll().size)
    }

    @Test
    fun pairedReportV1LegacyFormatRemainsReadableAndByteStable() {
        val outcome = P6PairedChampionChallengerComparisonUseCase().execute(request())
            as P6PairedChampionChallengerResult.COMPLETED
        val legacyDraft = outcome.report.copy(
            reportId = "",
            evaluatedAt = null,
            deterministicSeed = null,
            formatVersion = 1,
            results = outcome.report.results.map { result ->
                result.copy(perDrawScores = result.perDrawScores.map { draw ->
                    draw.copy(
                        championForecastRunId = null,
                        championForecastReceiptSha256 = null,
                        championEvaluationId = null,
                        challengerForecastRunId = null,
                        challengerForecastReceiptSha256 = null,
                        challengerEvaluationId = null,
                        actualEvidenceSha256BySource = emptyMap()
                    )
                })
            }
        )
        val legacy = P6PairedChampionChallengerReportCodec.withIdentity(legacyDraft)
        val bytes = P6PairedChampionChallengerReportCodec.encode(legacy)
        val decoded = P6PairedChampionChallengerReportCodec.decode(bytes)

        assertEquals(1, decoded.formatVersion)
        assertEquals(legacy, decoded)
        assertTrue(P6PairedChampionChallengerReportCodec.encode(decoded).contentEquals(bytes))
    }

    @Test
    fun readOnlyPairedReportInventorySeparatesValidAndCorruptJournalEntries() {
        val directory = temporaryFolder.newFolder("p6-read-only-inventory")
        val store = FileP6PairedChampionChallengerReportRepository(directory)
        val comparison = P6PairedChampionChallengerComparisonUseCase().execute(request())
            as P6PairedChampionChallengerResult.COMPLETED
        val report = P6PairedChampionChallengerReportCodec.withIdentity(comparison.report)
        assertEquals(P6PairedReportWriteResult.INSERTED, store.append(report))
        File(directory, "broken.p6-paired-report").writeText("not-a-report")

        val inventory = ReadP6PairedReportInventoryUseCase(store).execute()
        assertEquals(2, inventory.totalFileCount)
        assertEquals(1, inventory.validReportCount)
        assertEquals(1, inventory.invalidReportCount)
        assertEquals(report.reportId, inventory.reports.single().reportId)
        assertEquals(1, inventory.reports.single().results.size)
        assertEquals("DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED", inventory.reports.single().certificationStatus)
        assertTrue(inventory.invalidEntries.single().reason.isNotBlank())
    }

    @Test
    fun pairsSameTargetsAndAppliesHolmAcrossPredeclaredChallengerFamily() {
        val champion = track("champion", "champion-v1") { 1 to 1 }
        val stronger = track("challenger-a", "challenger-a-v1") { index ->
            if (index % 2 == 0) 2 to 3 else 3 to 4
        }
        val weaker = track("challenger-b", "challenger-b-v1") { index ->
            if (index % 2 == 0) 0 to 1 else 0 to 0
        }

        val result = P6PairedChampionChallengerComparisonUseCase().execute(
            request(champion, listOf(stronger, weaker))
        )
        assertTrue(result is P6PairedChampionChallengerResult.COMPLETED)
        val report = (result as P6PairedChampionChallengerResult.COMPLETED).report

        assertEquals("MEGA_6_45", report.productId)
        assertEquals("EVENING", report.drawSlot)
        assertEquals("audited-predictor", report.championPredictorId)
        assertEquals("1.0.0", report.championPredictorVersion)
        assertEquals("score-v1", report.scorePolicyVersion)
        assertEquals(2, report.challengerCount)
        assertEquals(2, report.familyWiseTestCount)
        assertEquals("DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED", report.certificationStatus)

        val strongResult = report.results.single { it.challengerTrackId == "challenger-a" }
        val weakResult = report.results.single { it.challengerTrackId == "challenger-b" }
        assertEquals(12, strongResult.drawCount)
        assertEquals("audited-predictor", strongResult.challengerPredictorId)
        assertEquals("1.0.0", strongResult.challengerPredictorVersion)
        assertEquals(2, strongResult.ticketBudgetPerDraw)
        assertTrue(strongResult.meanHitsDeltaPerTicket > 0.0)
        assertTrue(weakResult.meanHitsDeltaPerTicket < 0.0)
        assertEquals(12, strongResult.perDrawScores.size)
        assertTrue(strongResult.diagnostics.dieboldMarianoTwoSidedPValue!! in 0.0..1.0)
        assertTrue(strongResult.holmAdjustedPValue!! >= strongResult.diagnostics.dieboldMarianoTwoSidedPValue!!)
        assertTrue(weakResult.holmAdjustedPValue!! >= weakResult.diagnostics.dieboldMarianoTwoSidedPValue!!)
    }

    @Test
    fun pairedReportCodecRejectsCrossChallengerSnapshotAndEvidenceLineageMismatch() {
        val champion = track("champion", "champion-v1") { 1 to 1 }
        val challengerA = track("challenger-a", "challenger-a-v1") { 2 to 3 }
        val challengerB = track("challenger-b", "challenger-b-v1") { 3 to 4 }
        val outcome = P6PairedChampionChallengerComparisonUseCase().execute(
            request(champion, listOf(challengerA, challengerB))
        ) as P6PairedChampionChallengerResult.COMPLETED

        val original = outcome.report.results[1]
        val first = original.perDrawScores.first()
        val tampered = first.copy(
            historyFingerprint = sha("another-history-fingerprint"),
            actualEvidenceSha256BySource = mapOf(
                PrimarySource.XSKT_COM_VN.name to sha("other-xskt"),
                PrimarySource.MINH_CHINH.name to sha("other-minhchinh")
            )
        )
        val conflicting = outcome.report.copy(
            reportId = "",
            results = outcome.report.results.toMutableList().also { results ->
                results[1] = original.copy(
                    perDrawScores = listOf(tampered) + original.perDrawScores.drop(1)
                )
            }
        )
        val identified = P6PairedChampionChallengerReportCodec.withIdentity(conflicting)
        assertTrue(P6PairedChampionChallengerReportCodec.validate(identified) != null)
    }

    @Test
    fun pairedReportCodecRejectsForecastOrEvaluationReferenceReusedAcrossTargets() {
        val outcome = P6PairedChampionChallengerComparisonUseCase().execute(request())
            as P6PairedChampionChallengerResult.COMPLETED
        val original = outcome.report.results.single()
        val scores = original.perDrawScores.toMutableList()
        scores[1] = scores[1].copy(
            challengerForecastRunId = scores[0].challengerForecastRunId,
            challengerForecastReceiptSha256 = scores[0].challengerForecastReceiptSha256,
            challengerEvaluationId = scores[0].challengerEvaluationId
        )
        val conflicting = outcome.report.copy(
            reportId = "",
            results = listOf(original.copy(perDrawScores = scores))
        )
        val identified = P6PairedChampionChallengerReportCodec.withIdentity(conflicting)
        assertTrue(P6PairedChampionChallengerReportCodec.validate(identified) != null)
    }

    @Test
    fun pairedOosRejectsBootstrapIterationsBelowTenThousand() {
        val result = P6PairedChampionChallengerComparisonUseCase().execute(
            request().copy(bootstrapIterations = 9_999)
        )
        assertTrue(result is P6PairedChampionChallengerResult.REJECTED)
    }

    @Test
    fun missingTargetInEitherTrackRejectsWholeComparison() {
        val champion = track("champion", "champion-v1") { 1 to 1 }
        val incomplete = track(
            "challenger-a",
            "challenger-a-v1",
            hitsForIndex = { 2 to 3 },
            targetCount = scheduledDates.size - 1
        )
        val result = P6PairedChampionChallengerComparisonUseCase().execute(
            request(champion, listOf(incomplete))
        )
        assertTrue(result is P6PairedChampionChallengerResult.REJECTED)
    }

    @Test
    fun differentInputSnapshotForSameTargetRejectsComparison() {
        val champion = track("champion", "champion-v1") { 1 to 1 }
        val challenger = track(
            "challenger-a",
            "challenger-a-v1",
            hitsForIndex = { 2 to 3 },
            snapshotNamespace = "different"
        )
        val result = P6PairedChampionChallengerComparisonUseCase().execute(
            request(champion, listOf(challenger))
        )
        assertTrue(result is P6PairedChampionChallengerResult.REJECTED)
    }

    @Test
    fun differingVerifiedActualPayloadOrEvidenceRejectsComparison() {
        val champion = track("champion", "champion-v1") { 1 to 1 }
        val challenger = track(
            "challenger-a",
            "challenger-a-v1",
            hitsForIndex = { 2 to 3 },
            actualNumbersOverride = listOf("20", "21", "22", "23", "24", "25")
        )
        val result = P6PairedChampionChallengerComparisonUseCase().execute(
            request(champion, listOf(challenger))
        )
        assertTrue(result is P6PairedChampionChallengerResult.REJECTED)
    }

    @Test
    fun unequalTicketBudgetsRejectComparison() {
        val champion = track("champion", "champion-v1") { 1 to 1 }
        val challenger = track(
            "challenger-a",
            "challenger-a-v1",
            hitsForIndex = { 2 to 3 },
            ticketBudget = 3
        )
        val result = P6PairedChampionChallengerComparisonUseCase().execute(
            request(champion, listOf(challenger))
        )
        assertTrue(result is P6PairedChampionChallengerResult.REJECTED)
    }

    @Test
    fun repeatedTrackIdsAndChampionDuplicatedAsChallengerAreRejected() {
        val champion = track("champion", "champion-v1") { 1 to 1 }
        val challengerA = track("challenger-a", "challenger-a-v1") { 2 to 3 }
        val duplicate = challengerA.copy(modelTrackId = "challenger-a")
        val useCase = P6PairedChampionChallengerComparisonUseCase()

        assertTrue(
            useCase.execute(request(champion, listOf(challengerA, duplicate))) is
                P6PairedChampionChallengerResult.REJECTED
        )
        assertTrue(
            useCase.execute(request(champion, listOf(champion))) is
                P6PairedChampionChallengerResult.REJECTED
        )
    }
}
