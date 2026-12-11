package com.lotosi.app.domain

import com.lotosi.app.data.FileForecastEvaluationRepository
import com.lotosi.app.data.FileThreeDigitCandidateBankRepository
import com.lotosi.app.data.FileThreeDigitCandidateBankOosReportRepository
import com.lotosi.app.data.FileThreeDigitTopTenForecastRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ThreeDigitCandidateBankOosComparisonTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private data class Target(
        val date: LocalDate,
        val drawAt: Instant,
        val product: LotteryProduct
    )

    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val methods = listOf("ALL_HISTORY", "RECENT_100", "BLEND_60_40", "ADAPTIVE")

    private fun target(
        product: LotteryProduct = LotteryProduct.MAX_3D,
        from: LocalDate = LocalDate.of(2026, 12, 6)
    ): Target {
        val slot = product.drawSlots.single { it.slotId == "EVENING" }
        val date = generateSequence(from) { it.plusDays(1) }
            .first { product.isScheduled(it.dayOfWeek, slot.slotId) }
        return Target(
            date,
            date.atTime(slot.windowStart).atZone(zone).toInstant(),
            product
        )
    }

    private fun naturalTargetDrawId(target: Target): String =
        (50_000L + target.date.toEpochDay()).toString()

    private fun naturalSourceLatestDrawId(target: Target): String =
        (naturalTargetDrawId(target).toLong() - 1L).toString()

    private fun sha(value: String) =
        java.security.MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun specialRanking(): List<ThreeDigitProspectiveShadowCandidate> =
        (0 until 1000).map { index ->
            ThreeDigitProspectiveShadowCandidate(
                code = index.toString().padStart(3, '0'),
                score = 0.0,
                totalOccurrenceCount = if (index < 240) 1 else 0,
                recent100OccurrenceCount = if (index < 200) 1 else 0
            )
        }

    private fun specialOutput(target: Target): ThreeDigitProspectiveShadowOutput {
        val ranking = specialRanking()
        val methodsOut = methods.map { id ->
            val full = ranking.map { candidate ->
                val overallRate = candidate.totalOccurrenceCount / 120.0
                val recentRate = candidate.recent100OccurrenceCount / 100.0
                val score = when (id) {
                    "ALL_HISTORY" -> overallRate
                    "RECENT_100" -> recentRate
                    "BLEND_60_40" -> 0.60 * overallRate + 0.40 * recentRate
                    else -> 0.30 * overallRate + 0.30 * recentRate +
                        0.40 * (0.60 * overallRate + 0.40 * recentRate)
                }
                candidate.copy(score = score)
            }.sortedWith(
                compareByDescending<ThreeDigitProspectiveShadowCandidate> { it.score }
                    .thenByDescending { it.totalOccurrenceCount }
                    .thenBy { it.code }
            )
            ThreeDigitProspectiveShadowMethod(id, id, full.take(10), full)
        }
        return ThreeDigitProspectiveShadowOutput(
            mode = "SHADOW",
            predictorId = ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_ID,
            predictorVersion = ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_VERSION,
            productId = target.product.productId,
            poolId = requireNotNull(LotteryDataPool.forProduct(target.product.productId)).poolId,
            drawSlot = "EVENING",
            inputSnapshotId = sha("snapshot-" + target.product.productId + "-" + target.date),
            historyFingerprint = sha("history-" + target.product.productId + "-" + target.date),
            inputCutoffAt = target.drawAt.minusSeconds(120),
            sourceLatestDrawId = naturalSourceLatestDrawId(target),
            sourceLatestDrawAt = target.drawAt.minusSeconds(86_400),
            trainingDrawCount = 120,
            developmentTargetCount = 12,
            developmentMethodHits = listOf(5, 6, 7),
            adaptiveMethodWeights = listOf(0.3, 0.3, 0.4),
            methods = methodsOut
        )
    }

    private fun context(target: Target, token: String) = ThreeDigitTopTenForecastContext(
        runToken = token,
        forecastCreatedAt = target.drawAt.minusSeconds(60),
        targetDrawDate = target.date,
        targetDrawId = naturalTargetDrawId(target),
        targetDrawAt = target.drawAt
    )

    private fun actual(target: Target): CanonicalDrawHistoryRecord {
        val productId = target.product.productId
        return CanonicalDrawHistoryRecord(
            identity = DrawIdentity(
                productId,
                naturalTargetDrawId(target),
                target.drawAt,
                "EVENING"
            ),
            poolId = requireNotNull(LotteryDataPool.forProduct(productId)).poolId,
            payload = LotteryResultPayload.ThreeDigitDraw(
                productId,
                mapOf(
                    "SPECIAL" to listOf("998", "999"),
                    "FIRST" to listOf("001", "012", "013", "014"),
                    "SECOND" to listOf("020", "021", "022", "023", "024", "025"),
                    "THIRD" to listOf("030", "031", "032", "033", "034", "035", "036", "037")
                )
            ),
            verificationStatus = VerificationStatus.TRUE.name,
            evidenceSha256BySource = mapOf(
                "XSKT_COM_VN" to sha("xskt-" + target.date),
                "MINH_CHINH" to sha("minh-chinh-" + target.date)
            )
        )
    }

    private fun canonicalReader(expected: CanonicalDrawHistoryRecord) =
        object : CanonicalDrawHistoryReader {
            override fun readPoolHistory(
                poolId: String,
                fromEpochMs: Long?,
                toEpochMs: Long?,
                drawSlot: String?
            ): List<CanonicalDrawHistoryRecord> = listOf(expected).filter { row ->
                row.poolId == poolId &&
                    (fromEpochMs == null || row.identity.drawAt.toEpochMilli() >= fromEpochMs) &&
                    (toEpochMs == null || row.identity.drawAt.toEpochMilli() <= toEpochMs) &&
                    (drawSlot == null || row.identity.drawSlot == drawSlot)
            }
        }

    private fun bankRequest(target: Target) = ThreeDigitCandidateBankRequest(
        bankVersion = "bank-v1",
        productId = target.product.productId,
        poolId = requireNotNull(LotteryDataPool.forProduct(target.product.productId)).poolId,
        drawSlot = "EVENING",
        scope = ThreeDigitTopTenForecastScope.SPECIAL_ONLY,
        predictorId = ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_ID,
        predictorVersion = ThreeDigitProspectiveSpecialShadowEngine.PREDICTOR_VERSION,
        modelVersion = "g3-shadow-model-v1",
        scorePolicyVersion = "g3-top10-score-v1",
        sourceCommitSha = "a".repeat(40),
        declaredAt = target.drawAt.minusSeconds(7_200),
        trainingFreezeAt = target.drawAt.minusSeconds(30),
        oosStartAt = target.drawAt,
        oosEndAt = target.drawAt,
        expectedTargetDrawAts = listOf(target.drawAt),
        methodIds = methods
    )

    private data class Prepared(
        val target: Target,
        val forecast: ThreeDigitTopTenForecastReceipt,
        val evaluation: ForecastEvaluationReceipt
    )

    private fun prepare(target: Target, token: String): Prepared {
        val forecast = ThreeDigitTopTenForecastFactory.fromSpecial(
            specialOutput(target), context(target, token)
        )
        val forecastStore = FileThreeDigitTopTenForecastRepository(
            temporaryFolder.newFolder("forecast-" + token)
        )
        val evaluationStore = FileForecastEvaluationRepository(
            temporaryFolder.newFolder("evaluation-" + token)
        )
        assertEquals(ThreeDigitTopTenForecastWriteResult.INSERTED, forecastStore.append(forecast))
        val canonical = actual(target)
        val evaluationResult = EvaluateThreeDigitTopTenForecastUseCase(
            forecastStore, evaluationStore, canonicalReader(canonical)
        ).execute(
            forecast.forecastRunId,
            canonical,
            "candidate-oos-v1",
            target.drawAt.plusSeconds(3_600)
        )
        val scored = evaluationResult as? ThreeDigitTopTenEvaluationResult.SCORED
            ?: error(
                "G3 evaluation fixture rejected: " +
                    (evaluationResult as? ThreeDigitTopTenEvaluationResult.REJECTED)?.reason.orEmpty()
            )
        return Prepared(target, forecast, scored.receipt)
    }

    @Test
    fun createsImmutablePredeclaredSpecialCandidateFamilyAndRoundTrips() {
        val target = target()
        val request = bankRequest(target)
        val bank = ThreeDigitCandidateBankCodec.create(request)

        assertEquals(methods, bank.candidates.map { it.methodId })
        assertEquals(4, bank.candidates.map { it.candidateId }.distinct().size)
        assertEquals(null, ThreeDigitCandidateBankCodec.validate(bank))
        val decoded = ThreeDigitCandidateBankCodec.decode(ThreeDigitCandidateBankCodec.encode(bank))
        assertEquals(bank.bankId, decoded.bankId)
        assertEquals(bank.candidates, decoded.candidates)
        assertEquals(
            ThreeDigitCandidateBankCodec.encode(bank).toList(),
            ThreeDigitCandidateBankCodec.encode(decoded).toList()
        )
    }

    @Test
    fun legacyCandidateBankV1RetainsGoldenBytesAndExactRoundTrip() {
        val target = target()
        val bank = ThreeDigitCandidateBankCodec.create(bankRequest(target))
        val encoded = ThreeDigitCandidateBankCodec.encode(bank)

        assertEquals(1, java.nio.ByteBuffer.wrap(encoded, 4, 4).int)
        assertEquals("0775b243d8dfd3dbd539e5de59b85e716b933b163224a0e0e24384fbfe657a56", bank.bankId)
        assertEquals("2e460260146a0f14933118b11ad2c2d61da6ef00a335fe3b8626d5dff52f6de0",
            sha256Hex(encoded))
        val decoded = ThreeDigitCandidateBankCodec.decode(encoded)
        assertEquals(1, decoded.formatVersion)
        assertTrue(decoded.expectedTargetSessions.isEmpty())
        assertEquals(encoded.toList(), ThreeDigitCandidateBankCodec.encode(decoded).toList())
    }

    @Test
    fun sessionCandidateBankV2RoundTripsWithoutEncodingActualDrawInstants() {
        val first = target(from = LocalDate.of(2026, 12, 7))
        val second = target(from = LocalDate.of(2026, 12, 8))
        val sessions = listOf(first, second).map {
            ThreeDigitTargetSessionKeyCodec.create(it.product.productId, it.date, "EVENING")
        }
        val firstWindow = ThreeDigitTargetSessionKeyCodec.window(sessions.first())
        val request = bankRequest(first).copy(
            bankVersion = "bank-session-v2",
            declaredAt = firstWindow.windowStartAt.minusSeconds(7_200),
            trainingFreezeAt = firstWindow.windowStartAt.minusSeconds(30),
            oosStartAt = first.date.atStartOfDay(zone).toInstant(),
            oosEndAt = second.date.plusDays(1).atStartOfDay(zone).toInstant().minusMillis(1),
            expectedTargetDrawAts = emptyList(),
            expectedTargetSessions = sessions
        )

        val bank = ThreeDigitCandidateBankCodec.create(request)
        val encoded = ThreeDigitCandidateBankCodec.encode(bank)
        val decoded = ThreeDigitCandidateBankCodec.decode(encoded)

        assertEquals(2, bank.formatVersion)
        assertTrue(bank.expectedTargetDrawAts.isEmpty())
        assertEquals(sessions, bank.expectedTargetSessions)
        assertEquals(2, java.nio.ByteBuffer.wrap(encoded, 4, 4).int)
        assertNull(ThreeDigitCandidateBankCodec.validate(decoded))
        assertEquals(bank.bankId, decoded.bankId)
        assertEquals(encoded.toList(), ThreeDigitCandidateBankCodec.encode(decoded).toList())
    }

    @Test
    fun sessionCandidateBankV2IsVisibleButInventoryAndStoredRunnerFailClosed() {
        val first = target(from = LocalDate.of(2026, 12, 7))
        val second = target(from = LocalDate.of(2026, 12, 8))
        val sessions = listOf(first, second).map {
            ThreeDigitTargetSessionKeyCodec.create(it.product.productId, it.date, "EVENING")
        }
        val window = ThreeDigitTargetSessionKeyCodec.window(sessions.first())
        val request = bankRequest(first).copy(
            bankVersion = "bank-session-v2",
            declaredAt = window.windowStartAt.minusSeconds(7_200),
            trainingFreezeAt = window.windowStartAt.minusSeconds(30),
            oosStartAt = first.date.atStartOfDay(zone).toInstant(),
            oosEndAt = second.date.plusDays(1).atStartOfDay(zone).toInstant().minusMillis(1),
            expectedTargetDrawAts = emptyList(),
            expectedTargetSessions = sessions
        )
        val bank = ThreeDigitCandidateBankCodec.create(request)
        val bankStore = FileThreeDigitCandidateBankRepository(
            temporaryFolder.newFolder("session-v2-bank-store")
        )
        assertEquals(ThreeDigitCandidateBankWriteResult.INSERTED, bankStore.append(bank))

        val forecastStore = FileThreeDigitTopTenForecastRepository(
            temporaryFolder.newFolder("session-v2-forecast-store")
        )
        val evaluationStore = FileForecastEvaluationRepository(
            temporaryFolder.newFolder("session-v2-evaluation-store")
        )
        val reportStore = FileThreeDigitCandidateBankOosReportRepository(
            temporaryFolder.newFolder("session-v2-report-store")
        )
        val runner = RunStoredThreeDigitCandidateBankOosUseCase(
            bankStore,
            forecastStore,
            evaluationStore,
            CompareAndPersistThreeDigitCandidateBankOosUseCase(reportStore)
        )
        val run = runner.execute(
            ThreeDigitCandidateBankOosRunRequest(
                bankId = bank.bankId,
                evaluatedAt = bank.oosEndAt.plusSeconds(600),
                evaluationVersion = "session-oos-v1",
                deterministicSeed = 42L,
                bootstrapIterations = 10_000
            )
        )
        assertTrue(run is ThreeDigitCandidateBankOosRunResult.REJECTED)
        assertTrue(
            (run as ThreeDigitCandidateBankOosRunResult.REJECTED)
                .reason.contains("Forecast v3")
        )

        val inventory = ReadThreeDigitCandidateBankOosInventoryUseCase(
            bankStore, forecastStore, evaluationStore
        ).execute()
        val stored = inventory.banks.single()
        assertTrue(stored.isValid)
        assertEquals(sessions.size, stored.expectedTargetCount)
        assertEquals(sessions, stored.expectedTargetSessions)
        assertEquals(sessions, stored.missingForecastSessions)
        assertFalse(stored.isReadyForOos)
        assertTrue(requireNotNull(stored.validationError).contains("Forecast v3"))
        assertTrue(reportStore.readAll().isEmpty())
    }

    @Test
    fun sessionCandidateBankV2RejectsMixedLegacyTimesAndFreezeAtWindowOpen() {
        val first = target(from = LocalDate.of(2026, 12, 7))
        val second = target(from = LocalDate.of(2026, 12, 8))
        val sessions = listOf(first, second).map {
            ThreeDigitTargetSessionKeyCodec.create(it.product.productId, it.date, "EVENING")
        }
        val window = ThreeDigitTargetSessionKeyCodec.window(sessions.first())
        val base = bankRequest(first).copy(
            bankVersion = "bank-session-v2",
            declaredAt = window.windowStartAt.minusSeconds(7_200),
            trainingFreezeAt = window.windowStartAt.minusSeconds(30),
            oosStartAt = first.date.atStartOfDay(zone).toInstant(),
            oosEndAt = second.date.plusDays(1).atStartOfDay(zone).toInstant().minusMillis(1),
            expectedTargetDrawAts = emptyList(),
            expectedTargetSessions = sessions
        )
        assertTrue(runCatching {
            ThreeDigitCandidateBankCodec.create(
                base.copy(expectedTargetDrawAts = listOf(first.drawAt))
            )
        }.isFailure)
        assertTrue(runCatching {
            ThreeDigitCandidateBankCodec.create(
                base.copy(trainingFreezeAt = window.windowStartAt)
            )
        }.isFailure)
        assertTrue(runCatching {
            ThreeDigitCandidateBankCodec.create(
                base.copy(oosStartAt = first.drawAt)
            )
        }.isFailure)
    }

    private fun sha256Hex(bytes: ByteArray) =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    @Test
    fun persistsCandidateBankAppendOnlyAndRejectsTamperedContent() {
        val target = target()
        val directory = temporaryFolder.newFolder("candidate-banks")
        val repository = FileThreeDigitCandidateBankRepository(directory)
        val useCase = CreateThreeDigitCandidateBankUseCase(
            repository,
            Clock.fixed(target.drawAt.plusSeconds(3_600), java.time.ZoneOffset.UTC)
        )
        val request = bankRequest(target)
        val first = useCase.execute(request) as ThreeDigitCandidateBankCreateResult.CREATED
        val replay = useCase.execute(request) as ThreeDigitCandidateBankCreateResult.CREATED

        assertEquals(ThreeDigitCandidateBankWriteResult.INSERTED, first.persistence)
        assertEquals(ThreeDigitCandidateBankWriteResult.ALREADY_IDENTICAL, replay.persistence)
        assertEquals(listOf(first.bank.bankId), repository.listBankIds())
        assertEquals(
            ThreeDigitCandidateBankCodec.encode(first.bank).toList(),
            ThreeDigitCandidateBankCodec.encode(requireNotNull(repository.read(first.bank.bankId))).toList()
        )
        val tampered = ThreeDigitCandidateBankCodec.create(
            request.copy(modelVersion = "g3-shadow-model-v2")
        )
        assertFalse(tampered.bankId == first.bank.bankId)

        val storedFile = File(directory, first.bank.bankId + ".bank")
        val damagedBytes = storedFile.readBytes()
        damagedBytes[damagedBytes.lastIndex] =
            (damagedBytes.last().toInt() xor 0x01).toByte()
        storedFile.writeBytes(damagedBytes)
        assertNull(repository.read(first.bank.bankId))
        assertTrue(repository.append(first.bank) is ThreeDigitCandidateBankWriteResult.REJECTED)
    }

    @Test
    fun rejectsLateDeclarationAndIncompleteOrInventedMethodFamily() {
        val target = target()
        val base = bankRequest(target)
        assertTrue(runCatching {
            ThreeDigitCandidateBankCodec.create(
                base.copy(declaredAt = target.drawAt.plusSeconds(1))
            )
        }.isFailure)
        assertTrue(runCatching {
            ThreeDigitCandidateBankCodec.create(base.copy(methodIds = listOf("ADAPTIVE")))
        }.isFailure)
        assertTrue(runCatching {
            ThreeDigitCandidateBankCodec.create(
                base.copy(methodIds = methods + "LEGACY_POSITION_FEEDBACK")
            )
        }.isFailure)
    }

    @Test
    fun comparesAllSpecialMethodsAgainstSpecialOnlyHypergeometricBaseline() {
        val target = target()
        val prepared = prepare(target, "bank-oos-001")
        val repository = FileThreeDigitCandidateBankRepository(
            temporaryFolder.newFolder("oos-bank")
        )
        val bank = CreateThreeDigitCandidateBankUseCase(
            repository,
            Clock.fixed(target.drawAt.plusSeconds(7_200), java.time.ZoneOffset.UTC)
        ).execute(bankRequest(target)) as ThreeDigitCandidateBankCreateResult.CREATED

        val reportDirectory = temporaryFolder.newFolder("oos-reports")
        val reportRepository = FileThreeDigitCandidateBankOosReportRepository(reportDirectory)
        val request = ThreeDigitCandidateBankOosRequest(
            bank = bank.bank,
            forecasts = listOf(prepared.forecast),
            evaluations = listOf(prepared.evaluation),
            evaluatedAt = target.drawAt.plusSeconds(7_200),
            evaluationVersion = "g3-top10-special_only-candidate-oos-v1",
            deterministicSeed = 1234L
        )
        val lowBootstrap = ThreeDigitCandidateBankOosComparisonUseCase().execute(
            request.copy(bootstrapIterations = 9_999)
        )
        assertTrue(lowBootstrap is ThreeDigitCandidateBankOosResult.REJECTED)
        assertTrue(
            (lowBootstrap as ThreeDigitCandidateBankOosResult.REJECTED)
                .reason.contains("10000")
        )
        val useCase = CompareAndPersistThreeDigitCandidateBankOosUseCase(reportRepository)
        val result = useCase.execute(request) as ThreeDigitCandidateBankOosPersistResult.COMPLETED
        val replay = useCase.execute(request) as ThreeDigitCandidateBankOosPersistResult.COMPLETED
        assertEquals(ThreeDigitCandidateBankOosReportWriteResult.INSERTED, result.persistence)
        assertEquals(ThreeDigitCandidateBankOosReportWriteResult.ALREADY_IDENTICAL, replay.persistence)
        assertEquals(listOf(result.report.reportId), reportRepository.readAll()
            .filterIsInstance<ThreeDigitCandidateBankOosReportReadResult.Valid>()
            .map { it.report.reportId })
        val encoded = ThreeDigitCandidateBankOosReportCodec.encode(result.report)
        val decoded = ThreeDigitCandidateBankOosReportCodec.decode(encoded)
        assertEquals(result.report.reportId, decoded.reportId)
        assertEquals(encoded.toList(), ThreeDigitCandidateBankOosReportCodec.encode(decoded).toList())
        assertEquals(1, result.report.targets.size)
        assertEquals(prepared.evaluation.evaluationId, result.report.targets.single().evaluationId)
        assertEquals(prepared.forecast.receiptSha256, result.report.targets.single().forecastReceiptSha256)

        val belowMinimumBootstrapReport = ThreeDigitCandidateBankOosReportCodec.withIdentity(
            result.report.copy(
                reportId = "",
                results = result.report.results.map { candidate ->
                    candidate.copy(diagnostics = candidate.diagnostics.copy(bootstrapIterations = 9_999))
                }
            )
        )
        assertTrue(ThreeDigitCandidateBankOosReportCodec.validate(belowMinimumBootstrapReport) != null)

        val changedStats = result.report.results.map { candidate ->
            candidate.copy(diagnostics = candidate.diagnostics.copy(
                bootstrapIterations = candidate.diagnostics.bootstrapIterations + 1
            ))
        }
        val conflicting = ThreeDigitCandidateBankOosReportCodec.withIdentity(
            result.report.copy(reportId = "", results = changedStats)
        )
        assertTrue(reportRepository.append(conflicting) is ThreeDigitCandidateBankOosReportWriteResult.REJECTED)

        val reportFile = java.io.File(reportDirectory, result.report.reportId + ".oos-report")
        val tamperedBytes = reportFile.readBytes()
        tamperedBytes[tamperedBytes.lastIndex] =
            (tamperedBytes.last().toInt() xor 0x01).toByte()
        reportFile.writeBytes(tamperedBytes)
        assertNull(reportRepository.read(result.report.reportId))
        assertTrue(
            reportRepository.append(result.report) is ThreeDigitCandidateBankOosReportWriteResult.REJECTED
        )

        assertEquals(4, result.report.candidateCount)
        assertEquals(1, result.report.targetDrawCount)
        assertEquals("DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED", result.report.certificationStatus)
        result.report.results.forEach { candidate ->
            assertEquals(1, candidate.targetDrawCount)
            assertEquals(2, candidate.perDrawScores.single().actualCodeCount)
            assertEquals(0.02, candidate.averageBaselineExpectedHits, 1e-12)
            assertEquals(0.0, candidate.averageHitsPerTopTen, 1e-12)
            assertEquals(P6OosStatisticalStatus.INSUFFICIENT_SAMPLE, candidate.diagnostics.status)
            assertEquals(null, candidate.holmAdjustedPValue)
        }
    }

    @Test
    fun acceptsRollingOosSnapshotsThatAdvanceButRemainStrictlyBeforeEachTarget() {
        val firstTarget = target()
        val secondTarget = target(from = firstTarget.date.plusDays(1))
        val first = prepare(firstTarget, "bank-oos-rolling-001")
        val second = prepare(secondTarget, "bank-oos-rolling-002")
        assertTrue(second.forecast.inputCutoffAt.isAfter(firstTarget.drawAt))

        val request = bankRequest(firstTarget).copy(
            oosEndAt = secondTarget.drawAt,
            expectedTargetDrawAts = listOf(firstTarget.drawAt, secondTarget.drawAt)
        )
        val bank = ThreeDigitCandidateBankCodec.create(request)
        val result = ThreeDigitCandidateBankOosComparisonUseCase().execute(
            ThreeDigitCandidateBankOosRequest(
                bank = bank,
                forecasts = listOf(first.forecast, second.forecast),
                evaluations = listOf(first.evaluation, second.evaluation),
                evaluatedAt = secondTarget.drawAt.plusSeconds(7_200),
                evaluationVersion = "g3-top10-special_only-candidate-oos-v1",
                deterministicSeed = 20261206L
            )
        ) as ThreeDigitCandidateBankOosResult.COMPLETED
        assertEquals(2, result.report.targets.size)
        assertEquals(
            listOf(first.evaluation.evaluationId, second.evaluation.evaluationId),
            result.report.targets.map { it.evaluationId }
        )

        assertEquals(2, result.report.targetDrawCount)
        result.report.results.forEach { candidate ->
            assertEquals(2, candidate.targetDrawCount)
            assertEquals(
                listOf(firstTarget.drawAt, secondTarget.drawAt),
                candidate.perDrawScores.map { it.targetDrawAt }
            )
        }
    }

    @Test
    fun rejectsOosBatchThatOmitsAPredeclaredTargetDraw() {
        val firstTarget = target()
        val secondTarget = target(from = firstTarget.date.plusDays(1))
        val prepared = prepare(firstTarget, "bank-oos-missing")
        val declaredRequest = bankRequest(firstTarget).copy(
            oosEndAt = secondTarget.drawAt,
            expectedTargetDrawAts = listOf(firstTarget.drawAt, secondTarget.drawAt)
        )
        val bank = ThreeDigitCandidateBankCodec.create(declaredRequest)
        val result = ThreeDigitCandidateBankOosComparisonUseCase().execute(
            ThreeDigitCandidateBankOosRequest(
                bank = bank,
                forecasts = listOf(prepared.forecast),
                evaluations = listOf(prepared.evaluation),
                evaluatedAt = secondTarget.drawAt.plusSeconds(7_200),
                evaluationVersion = "g3-top10-special_only-candidate-oos-v1",
                deterministicSeed = 99L
            )
        )
        assertTrue(result is ThreeDigitCandidateBankOosResult.REJECTED)
        assertTrue(
            (result as ThreeDigitCandidateBankOosResult.REJECTED).reason.contains(
                "predeclared product/scope/method family or OOS window"
            )
        )
    }

    @Test
    fun blocksV32SingleCandidateBankFromPretendingToBeAComparativeFamily() {
        val target = target()
        val request = bankRequest(target).copy(
            scope = ThreeDigitTopTenForecastScope.V32_ALL_PRIZES,
            predictorId = ThreeDigitV32ShadowEngine.PREDICTOR_ID,
            predictorVersion = ThreeDigitV32ShadowEngine.PREDICTOR_VERSION,
            methodIds = listOf("ADAPTIVE_FINAL")
        )
        val bank = ThreeDigitCandidateBankCodec.create(request)
        assertEquals(1, bank.candidates.size)
        val result = ThreeDigitCandidateBankOosComparisonUseCase().execute(
            ThreeDigitCandidateBankOosRequest(
                bank = bank,
                forecasts = emptyList(),
                evaluations = emptyList(),
                evaluatedAt = target.drawAt.plusSeconds(7_200),
                evaluationVersion = "g3-top10-special_only-candidate-oos-v1",
                deterministicSeed = 42L
            )
        )
        assertTrue(result is ThreeDigitCandidateBankOosResult.REJECTED)
        assertTrue(
            (result as ThreeDigitCandidateBankOosResult.REJECTED).reason.contains(
                "at least two source-backed alternatives"
            )
        )
    }

    private data class StoredRunnerFixture(
        val target: Target,
        val bank: ThreeDigitCandidateBank,
        val prepared: Prepared,
        val forecastDirectory: File,
        val bankStore: FileThreeDigitCandidateBankRepository,
        val forecastStore: FileThreeDigitTopTenForecastRepository,
        val evaluationStore: FileForecastEvaluationRepository,
        val runner: RunStoredThreeDigitCandidateBankOosUseCase,
        val request: ThreeDigitCandidateBankOosRunRequest
    )

    private fun storedRunnerFixture(
        token: String,
        persistForecast: Boolean = true,
        persistEvaluation: Boolean = true
    ): StoredRunnerFixture {
        val target = target()
        val prepared = prepare(target, token)
        val forecastDirectory = temporaryFolder.newFolder("stored-runner-forecast-" + token)
        val evaluationDirectory = temporaryFolder.newFolder("stored-runner-evaluation-" + token)
        val reportDirectory = temporaryFolder.newFolder("stored-runner-report-" + token)
        val bankDirectory = temporaryFolder.newFolder("stored-runner-bank-" + token)
        val forecastStore = FileThreeDigitTopTenForecastRepository(forecastDirectory)
        val evaluationStore = FileForecastEvaluationRepository(evaluationDirectory)
        val bankStore = FileThreeDigitCandidateBankRepository(bankDirectory)
        if (persistForecast) {
            assertEquals(
                ThreeDigitTopTenForecastWriteResult.INSERTED,
                forecastStore.append(prepared.forecast)
            )
        }
        if (persistEvaluation) {
            assertEquals(
                ForecastEvaluationWriteResult.INSERTED,
                evaluationStore.append(prepared.evaluation)
            )
        }
        val created = CreateThreeDigitCandidateBankUseCase(
            bankStore,
            Clock.fixed(target.drawAt.plusSeconds(7_200), java.time.ZoneOffset.UTC)
        ).execute(bankRequest(target)) as ThreeDigitCandidateBankCreateResult.CREATED
        val reportStore = FileThreeDigitCandidateBankOosReportRepository(reportDirectory)
        val runner = RunStoredThreeDigitCandidateBankOosUseCase(
            bankStore,
            forecastStore,
            evaluationStore,
            CompareAndPersistThreeDigitCandidateBankOosUseCase(reportStore)
        )
        return StoredRunnerFixture(
            target = target,
            bank = created.bank,
            prepared = prepared,
            forecastDirectory = forecastDirectory,
            bankStore = bankStore,
            forecastStore = forecastStore,
            evaluationStore = evaluationStore,
            runner = runner,
            request = ThreeDigitCandidateBankOosRunRequest(
                bankId = created.bank.bankId,
                evaluatedAt = target.drawAt.plusSeconds(7_200),
                evaluationVersion = "g3-top10-special_only-candidate-oos-v1",
                deterministicSeed = 20261206L
            )
        )
    }

    @Test
    fun runsAndPersistsOosOnlyFromExactStoredForecastAndEvaluationReceipts() {
        val fixture = storedRunnerFixture("stored-runner-success")
        val first = fixture.runner.execute(fixture.request) as? ThreeDigitCandidateBankOosRunResult.COMPLETED
            ?: error("Stored Candidate OOS runner rejected a complete receipt set.")
        assertEquals(ThreeDigitCandidateBankOosReportWriteResult.INSERTED, first.persistence)
        assertEquals(fixture.bank.bankId, first.report.bankId)
        assertEquals(1, first.report.targetDrawCount)
        assertEquals(fixture.prepared.forecast.forecastRunId, first.report.targets.single().forecastRunId)
        assertEquals(fixture.prepared.evaluation.evaluationId, first.report.targets.single().evaluationId)
        assertEquals("DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED", first.report.certificationStatus)

        val replay = fixture.runner.execute(fixture.request) as? ThreeDigitCandidateBankOosRunResult.COMPLETED
            ?: error("Stored Candidate OOS runner rejected an identical report replay.")
        assertEquals(ThreeDigitCandidateBankOosReportWriteResult.ALREADY_IDENTICAL, replay.persistence)
        assertEquals(first.report.reportId, replay.report.reportId)
    }

    @Test
    fun storedOosRunnerRejectsMissingForecastOrEvaluationReceipts() {
        val missingForecast = storedRunnerFixture(
            "stored-runner-no-forecast",
            persistForecast = false
        )
        val noForecastResult = missingForecast.runner.execute(missingForecast.request)
        assertTrue(noForecastResult is ThreeDigitCandidateBankOosRunResult.REJECTED)
        assertTrue(
            (noForecastResult as ThreeDigitCandidateBankOosRunResult.REJECTED)
                .reason.contains("missing frozen forecasts")
        )

        val missingEvaluation = storedRunnerFixture(
            "stored-runner-no-evaluation",
            persistEvaluation = false
        )
        val noEvaluationResult = missingEvaluation.runner.execute(missingEvaluation.request)
        assertTrue(noEvaluationResult is ThreeDigitCandidateBankOosRunResult.REJECTED)
        assertTrue(
            (noEvaluationResult as ThreeDigitCandidateBankOosRunResult.REJECTED)
                .reason.contains("no Evaluation receipt")
        )
    }

    @Test
    fun storedOosRunnerRejectsAmbiguousForecastsOrOrphanEvaluations() {
        val ambiguous = storedRunnerFixture("stored-runner-ambiguous")
        val duplicateForecast = prepare(ambiguous.target, "stored-runner-ambiguous-duplicate")
        assertEquals(
            ThreeDigitTopTenForecastWriteResult.INSERTED,
            ambiguous.forecastStore.append(duplicateForecast.forecast)
        )
        val ambiguousResult = ambiguous.runner.execute(ambiguous.request)
        assertTrue(ambiguousResult is ThreeDigitCandidateBankOosRunResult.REJECTED)
        assertTrue(
            (ambiguousResult as ThreeDigitCandidateBankOosRunResult.REJECTED)
                .reason.contains("multiple frozen forecasts")
        )

        val orphan = storedRunnerFixture("stored-runner-orphan")
        val orphanPrepared = prepare(orphan.target, "stored-runner-orphan-extra")
        assertEquals(
            ForecastEvaluationWriteResult.INSERTED,
            orphan.evaluationStore.append(orphanPrepared.evaluation)
        )
        val orphanResult = orphan.runner.execute(orphan.request)
        assertTrue(orphanResult is ThreeDigitCandidateBankOosRunResult.REJECTED)
        assertTrue(
            (orphanResult as ThreeDigitCandidateBankOosRunResult.REJECTED)
                .reason.contains("orphan G3 outcome")
        )
    }

    @Test
    fun storedOosRunnerRejectsCorruptReceiptJournalsAndLowBootstrapCount() {
        val fixture = storedRunnerFixture("stored-runner-corrupt")
        File(fixture.forecastDirectory, "corrupt.g3forecast").writeBytes(byteArrayOf(1, 2, 3))
        val corruptResult = fixture.runner.execute(fixture.request)
        assertTrue(corruptResult is ThreeDigitCandidateBankOosRunResult.REJECTED)
        assertTrue(
            (corruptResult as ThreeDigitCandidateBankOosRunResult.REJECTED)
                .reason.contains("corrupt entry")
        )

        val lowBootstrapFixture = storedRunnerFixture("stored-runner-low-bootstrap")
        val lowBootstrapResult = lowBootstrapFixture.runner.execute(
            lowBootstrapFixture.request.copy(bootstrapIterations = 9_999)
        )
        assertTrue(lowBootstrapResult is ThreeDigitCandidateBankOosRunResult.REJECTED)
        assertTrue(
            (lowBootstrapResult as ThreeDigitCandidateBankOosRunResult.REJECTED)
                .reason.contains("at least 10000")
        )
    }

    @Test
    fun readOnlyOosInventoryRecognizesExactCompleteStoredReceiptCoverage() {
        val fixture = storedRunnerFixture("inventory-complete")
        val inventory = ReadThreeDigitCandidateBankOosInventoryUseCase(
            fixture.bankStore,
            fixture.forecastStore,
            fixture.evaluationStore
        ).execute()

        assertEquals(1, inventory.candidateBankFileCount)
        assertEquals(1, inventory.validCandidateBankCount)
        assertEquals(0, inventory.invalidCandidateBankCount)
        assertEquals(1, inventory.validForecastReceiptCount)
        assertEquals(1, inventory.validEvaluationReceiptCount)
        val bank = inventory.banks.single()
        assertEquals(fixture.bank.bankId, bank.bankId)
        assertEquals(1, bank.expectedTargetDrawAts.size)
        assertEquals(1, bank.uniqueForecastTargetCount)
        assertTrue(bank.isReadyForOos)
        assertEquals(
            "g3-top10-special_only-candidate-oos-v1",
            bank.evaluationVersionCoverage.single().evaluationVersion
        )
        assertTrue(bank.evaluationVersionCoverage.single().isComplete)
    }

    @Test
    fun readOnlyOosInventorySeparatesMissingAndAmbiguousForecastsAndCorruptJournals() {
        val missing = storedRunnerFixture("inventory-missing", persistForecast = false)
        val missingInventory = ReadThreeDigitCandidateBankOosInventoryUseCase(
            missing.bankStore,
            missing.forecastStore,
            missing.evaluationStore
        ).execute()
        val missingBank = missingInventory.banks.single()
        assertFalse(missingBank.isReadyForOos)
        assertEquals(1, missingBank.missingForecastTargetAts.size)
        assertEquals(1, missingBank.orphanG3EvaluationCount)

        val ambiguous = storedRunnerFixture("inventory-ambiguous")
        val duplicate = prepare(ambiguous.target, "inventory-ambiguous-duplicate")
        assertEquals(
            ThreeDigitTopTenForecastWriteResult.INSERTED,
            ambiguous.forecastStore.append(duplicate.forecast)
        )
        val ambiguousInventory = ReadThreeDigitCandidateBankOosInventoryUseCase(
            ambiguous.bankStore,
            ambiguous.forecastStore,
            ambiguous.evaluationStore
        ).execute()
        val ambiguousBank = ambiguousInventory.banks.single()
        assertFalse(ambiguousBank.isReadyForOos)
        assertEquals(1, ambiguousBank.ambiguousForecastTargetAts.size)

        val corrupt = storedRunnerFixture("inventory-corrupt-journal")
        File(corrupt.forecastDirectory, "corrupt.g3forecast").writeBytes(byteArrayOf(1, 2, 3))
        val corruptInventory = ReadThreeDigitCandidateBankOosInventoryUseCase(
            corrupt.bankStore,
            corrupt.forecastStore,
            corrupt.evaluationStore
        ).execute()
        assertEquals(1, corruptInventory.invalidForecastReceiptCount)
        assertFalse(corruptInventory.banks.single().isReadyForOos)
        assertEquals(1, corruptInventory.banks.single().invalidJournalEntryCount)
    }

    @Test
    fun readOnlyOosInventoryReportsNoBanksWithoutCreatingAny() {
        val inventory = ReadThreeDigitCandidateBankOosInventoryUseCase(
            FileThreeDigitCandidateBankRepository(temporaryFolder.newFolder("inventory-empty-banks")),
            FileThreeDigitTopTenForecastRepository(temporaryFolder.newFolder("inventory-empty-forecasts")),
            FileForecastEvaluationRepository(temporaryFolder.newFolder("inventory-empty-evaluations"))
        ).execute()
        assertEquals(0, inventory.candidateBankFileCount)
        assertEquals(0, inventory.validCandidateBankCount)
        assertTrue(inventory.banks.isEmpty())
    }



    @Test
    fun sessionBankV2RunsForecastV3OosAndWritesReportV2WithExactActualIdentity() {
        val first = target(from = LocalDate.of(2026, 12, 7))
        val second = target(from = first.date.plusDays(1))
        val sessions = listOf(first, second).map {
            ThreeDigitTargetSessionKeyCodec.create(it.product.productId, it.date, "EVENING")
        }
        val firstWindow = ThreeDigitTargetSessionKeyCodec.window(sessions.first())
        val oosStart = first.date.atStartOfDay(zone).toInstant()
        val oosEnd = second.date.plusDays(1).atStartOfDay(zone).toInstant().minusMillis(1)
        val bank = ThreeDigitCandidateBankCodec.create(
            bankRequest(first).copy(
                bankVersion = "bank-session-v2-oos",
                declaredAt = firstWindow.windowStartAt.minusSeconds(7_200),
                trainingFreezeAt = firstWindow.windowStartAt.minusSeconds(30),
                oosStartAt = oosStart,
                oosEndAt = oosEnd,
                expectedTargetDrawAts = emptyList(),
                expectedTargetSessions = sessions
            )
        )
        val bankStore = FileThreeDigitCandidateBankRepository(
            temporaryFolder.newFolder("session-oos-bank-store")
        )
        assertEquals(ThreeDigitCandidateBankWriteResult.INSERTED, bankStore.append(bank))

        val forecastStore = FileThreeDigitTopTenForecastRepository(
            temporaryFolder.newFolder("session-oos-forecast-store")
        )
        val evaluationStore = FileForecastEvaluationRepository(
            temporaryFolder.newFolder("session-oos-evaluation-store")
        )
        val evaluationVersionToken = "candidate-session-oos-v2"
        val evaluationVersion = "g3-top10-special_only-" + evaluationVersionToken
        val prepared = sessions.mapIndexed { index, key ->
            val target = if (index == 0) first else second
            val context = ThreeDigitTopTenSessionForecastContext(
                runToken = "session-oos-${index + 1}",
                forecastCreatedAt = ThreeDigitTargetSessionKeyCodec.window(key).windowStartAt
                    .minusSeconds(60),
                targetSessionKey = key
            )
            val forecast = ThreeDigitTopTenForecastFactory.fromSpecialSession(
                specialOutput(target), context
            )
            assertEquals(3, forecast.formatVersion)
            assertEquals(null, forecast.targetDrawId)
            assertEquals(null, forecast.targetDrawAt)
            assertEquals(
                ThreeDigitTopTenForecastWriteResult.INSERTED,
                forecastStore.append(forecast)
            )

            val actualAt = ThreeDigitTargetSessionKeyCodec.window(key).windowStartAt
                .plusSeconds(15 * 60)
            val baseActual = actual(target)
            val canonicalActual = baseActual.copy(
                identity = baseActual.identity.copy(
                    drawId = (70_001 + index).toString(),
                    drawAt = actualAt
                )
            )
            val evaluated = EvaluateThreeDigitTopTenForecastUseCase(
                forecastStore, evaluationStore, canonicalReader(canonicalActual)
            ).execute(
                forecast.forecastRunId,
                canonicalActual,
                evaluationVersionToken,
                actualAt.plusSeconds(60)
            ) as? ThreeDigitTopTenEvaluationResult.SCORED
                ?: error("Session Forecast v3 did not produce a verified Evaluation receipt.")
            Triple(forecast, evaluated.receipt, canonicalActual)
        }

        val reportStore = FileThreeDigitCandidateBankOosReportRepository(
            temporaryFolder.newFolder("session-oos-report-store")
        )
        val runner = RunStoredThreeDigitCandidateBankOosUseCase(
            bankStore,
            forecastStore,
            evaluationStore,
            CompareAndPersistThreeDigitCandidateBankOosUseCase(reportStore)
        )
        val runResult = runner.execute(
            ThreeDigitCandidateBankOosRunRequest(
                bankId = bank.bankId,
                evaluatedAt = oosEnd.plusSeconds(600),
                evaluationVersion = evaluationVersion,
                deterministicSeed = 9876L,
                bootstrapIterations = 10_000
            )
        )
        val completed = runResult as? ThreeDigitCandidateBankOosRunResult.COMPLETED
            ?: error("Session Candidate Bank OOS rejected: " +
                (runResult as? ThreeDigitCandidateBankOosRunResult.REJECTED)?.reason.orEmpty())

        assertEquals(2, completed.report.formatVersion)
        assertEquals(sessions, completed.report.targets.map { requireNotNull(it.targetSessionKey) })
        assertEquals(prepared.map { it.third.identity.drawId },
            completed.report.targets.map { it.targetDrawId })
        assertEquals(prepared.map { it.third.identity.drawAt },
            completed.report.targets.map { it.targetDrawAt })
        assertEquals(prepared.map { it.second.evaluationId },
            completed.report.targets.map { it.evaluationId })
        val encoded = ThreeDigitCandidateBankOosReportCodec.encode(completed.report)
        val decoded = ThreeDigitCandidateBankOosReportCodec.decode(encoded)
        assertEquals(2, decoded.formatVersion)
        assertEquals(sessions, decoded.targets.map { requireNotNull(it.targetSessionKey) })
        assertTrue(encoded.contentEquals(ThreeDigitCandidateBankOosReportCodec.encode(decoded)))

        val inventory = ReadThreeDigitCandidateBankOosInventoryUseCase(
            bankStore, forecastStore, evaluationStore
        ).execute()
        val bankInventory = inventory.banks.single()
        assertEquals(sessions.size, bankInventory.expectedTargetCount)
        assertEquals(sessions.size, bankInventory.uniqueForecastTargetCount)
        assertTrue(bankInventory.missingForecastSessions.isEmpty())
        assertTrue(bankInventory.isReadyForOos)
    }


    @Test
    fun sessionEvaluationIsIdempotentAndPersistsTheVersionIndexedByOosInventory() {
        val target = target()
        val session = ThreeDigitTargetSessionKeyCodec.create(
            target.product.productId, target.date, "EVENING"
        )
        val window = ThreeDigitTargetSessionKeyCodec.window(session)
        val bank = ThreeDigitCandidateBankCodec.create(
            bankRequest(target).copy(
                bankVersion = "bank-session-v2-evaluation-idempotency",
                declaredAt = window.windowStartAt.minusSeconds(7_200),
                trainingFreezeAt = window.windowStartAt.minusSeconds(120),
                oosStartAt = target.date.atStartOfDay(zone).toInstant(),
                oosEndAt = target.date.plusDays(1).atStartOfDay(zone).toInstant().minusMillis(1),
                expectedTargetDrawAts = emptyList(),
                expectedTargetSessions = listOf(session)
            )
        )
        val bankStore = FileThreeDigitCandidateBankRepository(
            temporaryFolder.newFolder("session-eval-bank")
        )
        val forecastStore = FileThreeDigitTopTenForecastRepository(
            temporaryFolder.newFolder("session-eval-forecast")
        )
        val evaluationStore = FileForecastEvaluationRepository(
            temporaryFolder.newFolder("session-eval-journal")
        )
        assertEquals(ThreeDigitCandidateBankWriteResult.INSERTED, bankStore.append(bank))

        val runId = G3SessionForecastIdentity.forecastRunId(bank, session)
        val forecast = ThreeDigitTopTenForecastFactory.fromSpecialSession(
            specialOutput(target),
            ThreeDigitTopTenSessionForecastContext(
                runToken = G3SessionForecastIdentity.runToken(bank, session),
                forecastCreatedAt = window.windowStartAt.minusSeconds(60),
                targetSessionKey = session
            )
        )
        assertEquals(runId, forecast.forecastRunId)
        assertEquals(3, forecast.formatVersion)
        assertEquals(ThreeDigitTopTenForecastWriteResult.INSERTED, forecastStore.append(forecast))

        val actual = actual(target)
        val firstEvaluator = EvaluateG3CandidateBankSessionForecastsUseCase(
            bankStore,
            forecastStore,
            evaluationStore,
            canonicalReader(actual),
            EvaluateThreeDigitTopTenForecastUseCase(
                forecastStore, evaluationStore, canonicalReader(actual)
            ),
            Clock.fixed(actual.identity.drawAt.plusSeconds(60), ZoneId.of("UTC"))
        )
        val first = firstEvaluator.execute(bank.bankId) as G3SessionWorkflowResult.COMPLETED
        assertEquals(1, first.summary.completedCount)
        assertEquals(0, first.summary.alreadyCompletedCount)
        assertEquals(
            G3SessionWorkflowContract.persistedEvaluationVersion(bank.scope),
            evaluationStore.readAll()
                .filterIsInstance<ForecastEvaluationReadResult.Valid>()
                .single().receipt.evaluationVersion
        )

        val secondEvaluator = EvaluateG3CandidateBankSessionForecastsUseCase(
            bankStore,
            forecastStore,
            evaluationStore,
            canonicalReader(actual),
            EvaluateThreeDigitTopTenForecastUseCase(
                forecastStore, evaluationStore, canonicalReader(actual)
            ),
            Clock.fixed(actual.identity.drawAt.plusSeconds(120), ZoneId.of("UTC"))
        )
        val second = secondEvaluator.execute(bank.bankId) as G3SessionWorkflowResult.COMPLETED
        assertEquals(1, second.summary.completedCount)
        assertEquals(1, second.summary.alreadyCompletedCount)
        assertEquals(
            1,
            evaluationStore.readAll().filterIsInstance<ForecastEvaluationReadResult.Valid>().size
        )

        val inventory = ReadThreeDigitCandidateBankOosInventoryUseCase(
            bankStore, forecastStore, evaluationStore
        ).execute()
        assertEquals(
            G3SessionWorkflowContract.persistedEvaluationVersion(bank.scope),
            inventory.banks.single().evaluationVersionCoverage.single().evaluationVersion
        )
        assertTrue(inventory.banks.single().evaluationVersionCoverage.single().isComplete)
    }

}
