package com.lotosi.app.presentation

import com.lotosi.app.data.UpdateAllGamesCounts
import com.lotosi.app.data.UpdateAllGamesDisposition
import com.lotosi.app.data.UpdateAllGamesEvent
import com.lotosi.app.data.UpdateAllGamesRunSummary
import com.lotosi.app.data.UpdateAllGamesSessionOutcome
import com.lotosi.app.data.UpdateAllGamesTask
import com.lotosi.app.domain.DashboardArchiveOverview
import com.lotosi.app.domain.DashboardArchiveProductCount
import com.lotosi.app.domain.DashboardArchiveRecord
import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.GetProductCatalogUseCase
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.domain.LotteryResultPayload
import com.lotosi.app.domain.P9NeuralAuditEntry
import com.lotosi.app.domain.P9NeuralAuditStatus
import com.lotosi.app.domain.P9NeuralTrainingAuditReport
import com.lotosi.app.domain.FeedbackAttributionChannel
import com.lotosi.app.domain.FeedbackAttributionEntry
import com.lotosi.app.domain.FeedbackAttributionOutcome
import com.lotosi.app.domain.FeedbackReplayDatasetSample
import com.lotosi.app.domain.ForecastFeedbackAttribution
import com.lotosi.app.domain.ForecastCandidate
import com.lotosi.app.domain.ForecastEvaluationResult
import com.lotosi.app.domain.ForecastReceiptCodec
import com.lotosi.app.domain.ForecastReceiptRequest
import com.lotosi.app.domain.EvaluateForecastAgainstCanonicalDrawUseCase
import com.lotosi.app.domain.CanonicalDrawHistoryRecord
import com.lotosi.app.domain.CanonicalHistoryCoverageReport
import com.lotosi.app.domain.CanonicalHistorySlotCoverage
import com.lotosi.app.domain.LotteryDataPool
import com.lotosi.app.domain.VerificationStatus
import com.lotosi.app.domain.ThreeDigitAblationMissedActualRank
import com.lotosi.app.domain.ThreeDigitCodeExplanation
import com.lotosi.app.domain.ThreeDigitCodeOutcome
import com.lotosi.app.domain.ThreeDigitScoreComponentAttribution
import com.lotosi.app.domain.ThreeDigitTopTenAblationEvaluation
import com.lotosi.app.domain.ThreeDigitTopTenEvaluationDiagnostics
import com.lotosi.app.domain.ThreeDigitTopTenForecastScope
import com.lotosi.app.domain.ThreeDigitTopTenMethodEvaluation
import com.lotosi.app.domain.P6OosStatisticalDiagnostics
import com.lotosi.app.domain.P6PairedReportInventory
import com.lotosi.app.domain.P6PairedReportSummary
import com.lotosi.app.domain.P6PairedInvalidReportEntry
import com.lotosi.app.domain.P6PairedReportChallengerSummary
import com.lotosi.app.domain.ThreeDigitCandidateBankOosReportInventory
import com.lotosi.app.domain.ThreeDigitCandidateBankOosInvalidReportEntry
import com.lotosi.app.domain.ThreeDigitCandidateBankOosReportSummary
import com.lotosi.app.domain.ThreeDigitCandidateBankOosReportCandidateSummary
import com.lotosi.app.domain.P6OosStatisticalStatus
import com.lotosi.app.domain.ThreeDigitCandidateBankCandidateResult
import com.lotosi.app.domain.ThreeDigitCandidateBankDrawScore
import com.lotosi.app.domain.ThreeDigitCandidateBankOosReport
import com.lotosi.app.domain.ThreeDigitCandidateBankOosTargetReference
import com.lotosi.app.domain.ThreeDigitCandidateBankOosRunResult
import com.lotosi.app.domain.ThreeDigitCandidateBankOosReportWriteResult
import com.lotosi.app.domain.ThreeDigitCandidateBankOosBankInventory
import com.lotosi.app.domain.ThreeDigitCandidateBankOosEvaluationVersionCoverage
import com.lotosi.app.domain.ThreeDigitCandidateBankOosInventory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.security.MessageDigest
import java.time.ZoneOffset

class DashboardUiStateReducerTest {
    private val now = Instant.parse("2026-12-05T12:00:00Z")
    private val reducer = DashboardUiStateReducer(
        products = GetProductCatalogUseCase()(),
        clock = Clock.fixed(now, ZoneOffset.UTC)
    )

    @Test
    fun initialStateContainsExactlyFiveProductsAndSixStableSessionRows() {
        val rows = reducer.initialState().products

        assertEquals(
            listOf(
                "POWER_6_55::EVENING",
                "MAX_3D_PRO::EVENING",
                "MEGA_6_45::EVENING",
                "MAX_3D::EVENING",
                "LOTTO_5_35::DAY_13",
                "LOTTO_5_35::NIGHT_21"
            ),
            rows.map { it.rowId }
        )
    }

    @Test
    fun initialStateContainsMetadataOnlyRegistryForFiveIndependentProductStreams() {
        val streams = reducer.initialState().modelRegistryStreams

        assertEquals(5, streams.size)
        assertEquals(
            LotteryProduct.entries.map { it.productId }.toSet(),
            streams.map { it.productId }.toSet()
        )
        assertEquals(5, streams.map { it.modelId }.distinct().size)

        val lotto = streams.single { it.productId == "LOTTO_5_35" }
        assertEquals("AI_LOTTO", lotto.modelId)
        assertEquals(listOf("DAY_13", "NIGHT_21"), lotto.drawSlots)
        assertEquals("ALL_SESSIONS · DAY_13 + NIGHT_21", lotto.trainingInputScopeLabel)
        assertEquals("SHADOW FORECAST / EVALUATION · CONNECTED", lotto.statusLabel)
        assertEquals("MAIN 5/35 · BONUS 1/12 · SCORED SEPARATELY", lotto.predictionContractLabel)
        assertTrue(lotto.registrationDetail.orEmpty().contains("independent MAIN 5/35 and BONUS 1/12"))
        assertEquals(2, lotto.entries.size)
        assertEquals(
            setOf("MAIN_NUMBER_5_OF_35", "BONUS_NUMBER_1_OF_12"),
            lotto.entries.map { it.predictionScope }.toSet()
        )
        assertTrue(lotto.entries.all { it.roleLabel == "SHADOW PREDICTOR" })

        val max3d = streams.single { it.productId == "MAX_3D" }
        val pro = streams.single { it.productId == "MAX_3D_PRO" }
        assertEquals("AI_MAX3D", max3d.modelId)
        assertEquals("AI_MAX3D_PRO", pro.modelId)
        assertFalse(max3d.poolId == pro.poolId)
        assertEquals(5, max3d.entries.count { it.roleLabel == "SHADOW METHOD" })
        assertEquals(1, max3d.entries.count { it.roleLabel.contains("RANDOM CONTROL BASELINE") })

        streams.forEach { stream ->
            assertFalse(stream.candidateSelectionEnabled)
            assertFalse(stream.trainingEnabled)
            assertFalse(stream.promotionEnabled)
        }
    }

    @Test
    fun archiveMappingPreservesLegacyUnknownTimestampAndStoredPayload() {
        val identity = DrawIdentity(
            productId = "POWER_6_55",
            drawId = "archive-fixture-1",
            drawAt = Instant.parse("2026-12-04T12:00:00Z"),
            drawSlot = "EVENING"
        )
        val overview = DashboardArchiveOverview(
            totalRecords = 1,
            productCounts = listOf(DashboardArchiveProductCount("POWER_6_55", "Power 6/55", 1)),
            oldestDrawAtEpochMs = identity.drawAt.toEpochMilli(),
            newestDrawAtEpochMs = identity.drawAt.toEpochMilli(),
            latestSavedAtEpochMs = null,
            evidenceRecordCount = 2,
            canonicalEvidenceReferenceCount = 2,
            evidenceStorageBytes = 2048,
            databaseBytes = 1024,
            totalStorageBytes = 3072,
            auditAttemptCount = 1,
            latestAuditAtIso = now.toString(),
            recentRecords = listOf(
                DashboardArchiveRecord(
                    identity = identity,
                    payload = LotteryResultPayload.NumberDraw(
                        productId = "POWER_6_55",
                        mainNumbers = listOf("2", "11", "19", "27", "38", "54"),
                        specialNumber = "55"
                    ),
                    savedAtEpochMs = null,
                    evidenceCount = 2
                )
            )
        )

        val archive = reducer.archiveLoaded(reducer.initialState(), overview).archive

        assertEquals(1, archive.totalRecords)
        assertEquals("Power 6/55: 1", archive.productCounts.single())
        assertEquals("Chưa ghi nhận — dữ liệu cũ không có thời điểm lưu", archive.latestSavedAt)
        assertEquals("Không rõ — bản ghi cũ chưa có dấu thời gian lưu", archive.recentRecords.single().savedAt)
        assertEquals("2 - 11 - 19 - 27 - 38 - 54 | Bonus: 55", archive.recentRecords.single().result)
        assertEquals(2, archive.recentRecords.single().evidenceCount)
        assertEquals("2.0 KB", archive.evidenceStorageSize)
    }

    @Test
    fun updateEventsMapProgressOnlyToTheMatchingSessionAndCompleteRun() {
        val tasks = reducer.initialState().products.map {
            UpdateAllGamesTask(it.productId, it.name, it.slotId)
        }
        val task = tasks.first()
        var state = reducer.initialState()

        state = reducer.reduceUpdateEvent(
            state,
            UpdateAllGamesEvent.RunStarted(tasks, now)
        )
        assertTrue(state.updateAll.isRunning)
        assertEquals(6, state.updateAll.totalSlots)

        state = reducer.reduceUpdateEvent(
            state,
            UpdateAllGamesEvent.SessionStarted(task, index = 1, total = 6)
        )
        assertTrue(state.products.first().isDiscovering)
        assertEquals("PLANNING", state.products.first().lastRefreshStatus)
        assertEquals("ĐANG XỬ LÝ 1/6: Power 6/55 · EVENING", state.updateAll.summary)

        state = reducer.reduceUpdateEvent(
            state,
            UpdateAllGamesEvent.SessionCompleted(
                task = task,
                outcome = UpdateAllGamesSessionOutcome(
                    disposition = UpdateAllGamesDisposition.FAILED,
                    errorMessage = "fixture failure"
                ),
                completedTasks = 1,
                totalTasks = 6,
                counts = UpdateAllGamesCounts(failed = 1)
            )
        )
        assertEquals(1, state.updateAll.completedSlots)
        assertEquals("FAILED_RETRY_COOLDOWN", state.products.first().lastRefreshStatus)

        state = reducer.reduceUpdateEvent(
            state,
            UpdateAllGamesEvent.RunCompleted(
                UpdateAllGamesRunSummary(
                    tasks = tasks,
                    completedTasks = 6,
                    counts = UpdateAllGamesCounts(
                        saved = 2,
                        alreadyCurrent = 4,
                        pending = 1,
                        noData = 3,
                        conflicts = 2,
                        failed = 1
                    ),
                    startedAt = now,
                    finishedAt = now.plusSeconds(90)
                )
            )
        )
        assertFalse(state.updateAll.isRunning)
        assertEquals(6, state.updateAll.completedSlots)
        assertTrue(state.updateAll.summary.startsWith("HOÀN TẤT 6/6 PHIÊN"))
        assertTrue(state.updateAll.summary.contains("LƯU MỚI 2"))
        assertTrue(state.updateAll.summary.contains("ĐÃ CÓ SẴN 4"))
        assertTrue(state.updateAll.summary.contains("CHỜ 1"))
        assertTrue(state.updateAll.summary.contains("CHƯA CÔNG BỐ 3"))
        assertTrue(state.updateAll.summary.contains("MÂU THUẪN 2"))
        assertTrue(state.updateAll.summary.contains("LỖI 1"))
        assertTrue(state.updateAll.completedAt != null)
    }

    @Test
    fun rejectedAndAlreadyRunningEventsStopTheUiWithoutChangingSessionOrder() {
        val initial = reducer.updateAllStarted(reducer.initialState())
        val busy = reducer.reduceUpdateEvent(initial, UpdateAllGamesEvent.AlreadyRunning)

        assertFalse(busy.updateAll.isRunning)
        assertTrue(busy.updateAll.summary.contains("TỪ CHỐI CHẠY TRÙNG"))

        val rejected = reducer.reduceUpdateEvent(
            initial,
            UpdateAllGamesEvent.Rejected("fixture rejected")
        )
        assertFalse(rejected.updateAll.isRunning)
        assertEquals("fixture rejected", rejected.updateAll.summary)
        assertEquals(initial.products.map { it.rowId }, rejected.products.map { it.rowId })
    }

    @Test
    fun pairwiseAnalysisStateTransitionsPreserveExactPoolCounts() {
        val initial = reducer.initialState()
        val loading = reducer.pairwiseLoading(initial)
        assertTrue(loading.pairwiseOverlap.isLoading)
        assertFalse(loading.pairwiseOverlap.hasRun)

        val loaded = reducer.pairwiseLoaded(
            loading,
            listOf(
                PairwiseOverlapProductUiState(
                    productId = "LOTTO_5_35",
                    displayName = "Lotto 5/35",
                    aCount = 12,
                    bCount = 4,
                    cCount = 1,
                    specialSixCount = null,
                    classifiedPairCount = 17
                )
            ),
            mapOf(
                "LOTTO_5_35" to listOf(
                    PairwiseOverlapPairUiState(
                        firstDrawId = "lotto-day-001",
                        firstDrawSlot = "DAY_13",
                        firstDrawAtEpochMs = 1_798_000_000_000L,
                        secondDrawId = "lotto-night-001",
                        secondDrawSlot = "NIGHT_21",
                        secondDrawAtEpochMs = 1_798_030_000_000L,
                        matchingNumbers = listOf("01", "12", "23"),
                        matchingNumberCount = 3,
                        category = "A"
                    )
                )
            )
        )
        assertFalse(loaded.pairwiseOverlap.isLoading)
        assertTrue(loaded.pairwiseOverlap.hasRun)
        assertEquals(1, loaded.pairwiseOverlap.pairsByProduct["LOTTO_5_35"]?.size)
        assertEquals("DAY_13", loaded.pairwiseOverlap.pairsByProduct["LOTTO_5_35"]?.single()?.firstDrawSlot)
        assertEquals(12, loaded.pairwiseOverlap.products.single().aCount)
        assertEquals(4, loaded.pairwiseOverlap.products.single().bCount)
        assertEquals(1, loaded.pairwiseOverlap.products.single().cCount)
        assertEquals(null, loaded.pairwiseOverlap.products.single().specialSixCount)

        val failed = reducer.pairwiseFailed(loading, IllegalStateException("fixture failure"))
        assertFalse(failed.pairwiseOverlap.isLoading)
        assertEquals("Không phân tích được lịch sử: fixture failure", failed.pairwiseOverlap.error)
    }

    @Test
    fun featureStoreInventoryMapsApprovalAndBuildReadinessWithoutMutatingStores() {
        val loading = reducer.featureStoreInventoryLoading(reducer.initialState())
        assertTrue(loading.featureStoreInventory.isLoading)

        val report = com.lotosi.app.domain.FeatureStoreInventoryReport(
            catalogFileCount = 2,
            readableCatalogCount = 1,
            unresolvedCatalogCount = 1,
            fullyApprovedCatalogCount = 1,
            buildReadyCatalogCount = 0,
            artifactFileCount = 3,
            validArtifactCount = 2,
            invalidArtifactCount = 1,
            registeredCalculatorCount = 0,
            duplicateCalculatorIdentityCount = 0,
            catalogs = listOf(
                com.lotosi.app.domain.FeatureCatalogInventoryEntry(
                    catalogId = "a".repeat(64),
                    productId = "MEGA_6_45",
                    drawSlot = "EVENING",
                    catalogVersion = "catalog-v1",
                    definitionCount = 2,
                    approvedDefinitionCount = 2,
                    missingCalculatorFormulaCount = 2,
                    isFullyApproved = true,
                    isBuildReady = false
                )
            ),
            artifacts = listOf(
                com.lotosi.app.domain.FeatureArtifactInventoryEntry(
                    artifactId = "b".repeat(64),
                    productId = "MEGA_6_45",
                    drawSlot = "EVENING",
                    schemaVersion = "feature-v1",
                    isValid = true,
                    detail = null
                ),
                com.lotosi.app.domain.FeatureArtifactInventoryEntry(
                    artifactId = "c".repeat(64),
                    productId = null,
                    drawSlot = null,
                    schemaVersion = null,
                    isValid = false,
                    detail = "fixture corrupt"
                )
            )
        )

        val loaded = reducer.featureStoreInventoryLoaded(loading, report)
        assertFalse(loaded.featureStoreInventory.isLoading)
        assertTrue(loaded.featureStoreInventory.hasRun)
        assertEquals(2, loaded.featureStoreInventory.catalogFileCount)
        assertEquals(1, loaded.featureStoreInventory.readableCatalogCount)
        assertEquals(1, loaded.featureStoreInventory.unresolvedCatalogCount)
        assertEquals(1, loaded.featureStoreInventory.fullyApprovedCatalogCount)
        assertEquals(0, loaded.featureStoreInventory.buildReadyCatalogCount)
        assertEquals(3, loaded.featureStoreInventory.artifactFileCount)
        assertEquals(2, loaded.featureStoreInventory.validArtifactCount)
        assertEquals(1, loaded.featureStoreInventory.invalidArtifactCount)
        assertEquals(2, loaded.featureStoreInventory.catalogs.single().missingCalculatorFormulaCount)

        val failed = reducer.featureStoreInventoryFailed(loading, IllegalStateException("fixture error"))
        assertFalse(failed.featureStoreInventory.isLoading)
        assertEquals(
            "Không kiểm toán được P3 Feature Store: fixture error",
            failed.featureStoreInventory.error
        )
    }

    private fun attributionSample(targetDate: LocalDate, runToken: String): FeedbackReplayDatasetSample {
        val product = LotteryProduct.MEGA_6_45
        val slot = product.drawSlots.single { it.slotId == "EVENING" }
        require(product.isScheduled(targetDate.dayOfWeek, slot.slotId))
        val targetAt = targetDate.atTime(slot.windowStart).atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant()
        val createdAt = targetAt.minusSeconds(60)
        val cutoffAt = targetAt.minusSeconds(120)
        fun sha(value: String) = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

        val forecast = ForecastReceiptCodec.create(
            ForecastReceiptRequest(
                forecastRunId = runToken,
                forecastCreatedAt = createdAt,
                productId = product.productId,
                drawSlot = slot.slotId,
                targetDrawDate = targetDate,
                targetDrawId = null,
                targetDrawAt = targetAt,
                inputCutoffAt = cutoffAt,
                inputSnapshotId = sha("snapshot-$runToken"),
                historyFingerprint = sha("history-$runToken"),
                featureArtifactId = null,
                featureSchemaId = null,
                predictorId = "six.shadow.online_logistic",
                predictorVersion = "online-logistic-v1",
                modelVersion = "g2-online-logistic-v1",
                scorePolicyVersion = "hot-cold-weighted-no-replacement-v1",
                ticketBudget = 1,
                candidates = listOf(
                    ForecastCandidate(
                        rank = 1,
                        score = 0.9,
                        payload = LotteryResultPayload.NumberDraw(
                            product.productId,
                            listOf("1", "7", "13", "19", "25", "31")
                        )
                    )
                )
            )
        )
        val actual = CanonicalDrawHistoryRecord(
            identity = DrawIdentity(product.productId, "$runToken-actual", targetAt, slot.slotId),
            poolId = LotteryDataPool.MEGA_POOL.poolId,
            payload = LotteryResultPayload.NumberDraw(
                product.productId,
                listOf("1", "2", "3", "4", "5", "6")
            ),
            verificationStatus = VerificationStatus.TRUE.name,
            evidenceSha256BySource = mapOf(
                "XSKT_COM_VN" to sha("xskt-$runToken"),
                "MINH_CHINH" to sha("minh-chinh-$runToken")
            )
        )
        val evaluationResult = EvaluateForecastAgainstCanonicalDrawUseCase().execute(
            forecast = forecast,
            actual = actual,
            evaluationVersion = "dashboard-feedback-test-v1",
            evaluatedAt = targetAt.plusSeconds(60)
        )
        check(evaluationResult is ForecastEvaluationResult.SCORED)
        val channel = FeedbackAttributionChannel(
            channelId = "MAIN",
            hitCount = 1,
            falsePositiveCount = 1,
            missedActualCount = 1,
            entries = listOf(
                FeedbackAttributionEntry(
                    number = "1",
                    outcome = FeedbackAttributionOutcome.HIT,
                    predictedTicketCount = 1,
                    modelRank = 1,
                    modelScore = 0.9,
                    heatScore = 0.8,
                    heatBand = "HOT",
                    historicalFrequency = 0.2,
                    recent20Frequency = 0.4,
                    gapDraws = 1
                ),
                FeedbackAttributionEntry(
                    number = "7",
                    outcome = FeedbackAttributionOutcome.FALSE_POSITIVE,
                    predictedTicketCount = 1,
                    modelRank = 2,
                    modelScore = 0.8,
                    heatScore = 0.6,
                    heatBand = "NEUTRAL",
                    historicalFrequency = 0.1,
                    recent20Frequency = 0.2,
                    gapDraws = 4
                ),
                FeedbackAttributionEntry(
                    number = "2",
                    outcome = FeedbackAttributionOutcome.MISSED_ACTUAL,
                    predictedTicketCount = 0,
                    modelRank = 3,
                    modelScore = 0.7,
                    heatScore = 0.3,
                    heatBand = "COLD",
                    historicalFrequency = 0.3,
                    recent20Frequency = 0.1,
                    gapDraws = 8
                )
            )
        )
        return FeedbackReplayDatasetSample(
            forecast = forecast,
            evaluation = evaluationResult.receipt,
            canonicalActual = actual,
            attribution = ForecastFeedbackAttribution(
                predictorId = forecast.predictorId,
                predictorVersion = forecast.predictorVersion,
                inputSnapshotId = forecast.inputSnapshotId,
                historyFingerprint = forecast.historyFingerprint,
                channels = listOf(channel)
            ),
            attributionStatus = "READY"
        )
    }

    @Test
    fun feedbackReplayReducerMapsStrictCutoffAndIntegrityCountsWithoutMutation() {
        val loading = reducer.feedbackReplayLoading(reducer.initialState())
        assertTrue(loading.feedbackReplayDataset.isLoading)

        val report = com.lotosi.app.domain.FeedbackReplayDatasetReport(
            strictPriorCutoffAt = now,
            forecastReceiptFileCount = 4,
            validForecastReceiptCount = 3,
            invalidForecastReceiptCount = 1,
            evaluationReceiptFileCount = 5,
            validEvaluationReceiptCount = 4,
            invalidEvaluationReceiptCount = 1,
            eligibleSampleCount = 4,
            forecastWithoutValidEvaluationCount = 1,
            orphanEvaluationCount = 1,
            typedG3EvaluationCount = 1,
            afterCutoffCount = 1,
            missingCanonicalActualCount = 1,
            lineageMismatchCount = 1,
            duplicateForecastRunIdCount = 1,
            duplicateEvaluationConflictCount = 2,
            samples = listOf(
                attributionSample(LocalDate.of(2026, 11, 22), "feedback-run-1"),
                attributionSample(LocalDate.of(2026, 11, 25), "feedback-run-2"),
                attributionSample(LocalDate.of(2026, 11, 27), "feedback-run-3"),
                attributionSample(LocalDate.of(2026, 11, 29), "feedback-run-4")
            ),
            attributedNumericSampleCount = 4,
            unsupportedNumericAttributionCount = 1,
            rejectedNumericAttributionCount = 2,
            g3ForecastReceiptFileCount = 3,
            validG3ForecastReceiptCount = 2,
            invalidG3ForecastReceiptCount = 1,
            eligibleG3SampleCount = 4,
            g3ForecastWithoutValidEvaluationCount = 1,
            orphanG3EvaluationCount = 2,
            afterCutoffG3Count = 3,
            missingG3CanonicalActualCount = 1,
            unverifiedG3ActualCount = 1,
            g3LineageMismatchCount = 2,
            duplicateG3ForecastRunIdCount = 1,
            duplicateG3EvaluationConflictCount = 2
        )
        val loaded = reducer.feedbackReplayLoaded(loading, report)
        assertTrue(loaded.feedbackReplayDataset.hasRun)
        assertEquals(4, loaded.feedbackReplayDataset.eligibleSampleCount)
        assertEquals(4, loaded.feedbackReplayDataset.attributedNumericSampleCount)
        assertEquals(1, loaded.feedbackReplayDataset.unsupportedNumericAttributionCount)
        assertEquals(2, loaded.feedbackReplayDataset.rejectedNumericAttributionCount)
        assertEquals(
            listOf("2026-11-29", "2026-11-27", "2026-11-25"),
            loaded.feedbackReplayDataset.recentAttributionSamples.map { it.targetDrawDate }
        )
        val latestChannel = loaded.feedbackReplayDataset.recentAttributionSamples.first().channels.single()
        assertEquals("MAIN", latestChannel.channelId)
        assertEquals(1, latestChannel.hitCount)
        assertEquals("HIT", latestChannel.entries.first().outcome)
        assertEquals(1, latestChannel.entries.first().modelRank)
        assertEquals(0.9, latestChannel.entries.first().modelScore, 0.0)
        assertEquals("HOT", latestChannel.entries.first().heatBand)
        assertEquals(1, loaded.feedbackReplayDataset.afterCutoffCount)
        assertEquals(1, loaded.feedbackReplayDataset.lineageMismatchCount)
        assertEquals(2, loaded.feedbackReplayDataset.duplicateEvaluationConflictCount)
        assertEquals(4, loaded.feedbackReplayDataset.eligibleG3SampleCount)
        assertEquals(2, loaded.feedbackReplayDataset.validG3ForecastReceiptCount)
        assertEquals(1, loaded.feedbackReplayDataset.missingG3CanonicalActualCount)
        assertEquals(1, loaded.feedbackReplayDataset.duplicateG3ForecastRunIdCount)

        val failed = reducer.feedbackReplayFailed(loading, IllegalStateException("fixture"))
        assertEquals(
            "Không kiểm tra được Feedback Replay Dataset: fixture",
            failed.feedbackReplayDataset.error
        )
    }

    @Test
    fun g3FeedbackAttributionUiMapperPreservesTopTenOutcomesAndAblation() {
        val diagnostics = ThreeDigitTopTenEvaluationDiagnostics(
            analysisVersion = "g3-component-ablation-v1",
            scoreRemovalPolicy = "ZERO_COMPONENT_NO_RENORMALIZATION",
            scope = ThreeDigitTopTenForecastScope.SPECIAL_ONLY,
            methodDetails = listOf(
                ThreeDigitTopTenMethodEvaluation(
                    methodId = "ADAPTIVE",
                    topTen = (1..10).map { "%03d".format(it) },
                    matchedCodes = listOf("001", "004"),
                    falsePositiveCodes = listOf("002", "003", "005"),
                    missedActuals = listOf(
                        com.lotosi.app.domain.ThreeDigitMissedActualAttribution(
                            code = "011",
                            preDrawRank = 11,
                            preDrawScore = 0.55,
                            totalOccurrenceCount = 4,
                            recent100OccurrenceCount = 2,
                            recent30OccurrenceCount = null,
                            recent300OccurrenceCount = null,
                            decayedWeight = 1.5
                        )
                    ),
                    codeExplanations = listOf(
                        ThreeDigitCodeExplanation(
                            code = "001",
                            outcome = ThreeDigitCodeOutcome.TRUE_POSITIVE,
                            preDrawRank = 1,
                            preDrawScore = 0.9,
                            totalOccurrenceCount = 10,
                            recent30OccurrenceCount = 3,
                            recent100OccurrenceCount = 6,
                            recent300OccurrenceCount = 15,
                            decayedWeight = 2.5,
                            overallRate = 0.1,
                            recent30Rate = 0.3,
                            recent100Rate = 0.6,
                            recent300Rate = 0.5,
                            decayedRate = 0.25,
                            components = ThreeDigitScoreComponentAttribution(
                                overall = 0.2,
                                recent30 = 0.1,
                                recent100 = 0.3,
                                recent300 = 0.2,
                                decayed = 0.1,
                                reconstructedScore = 0.9
                            )
                        )
                    ),
                    matchedDigitsByPosition = emptyList()
                )
            ),
            ablations = listOf(
                ThreeDigitTopTenAblationEvaluation(
                    variantId = "ADAPTIVE.OVERALL_FREQUENCY",
                    methodId = "ADAPTIVE",
                    componentId = "OVERALL_FREQUENCY",
                    baselineHitCount = 2,
                    ablatedHitCount = 1,
                    hitDelta = -1,
                    ablatedTopTen = (11..20).map { "%03d".format(it) },
                    matchedCodes = listOf("011"),
                    falsePositiveCodes = listOf("012"),
                    missedActualRanks = listOf(
                        ThreeDigitAblationMissedActualRank("004", 18)
                    )
                )
            ),
            certificationStatus = "DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED"
        )
        val mapped = G3FeedbackAttributionUiMapper.map(diagnostics)
        assertEquals("READY", mapped.first)
        val method = mapped.second.first.single()
        assertEquals("ADAPTIVE", method.methodId)
        assertEquals(10, method.topTen.size)
        assertEquals(listOf("001", "004"), method.matchedCodes)
        assertEquals("011", method.missedActuals.single().code)
        val explanation = method.codeExplanations.single()
        assertEquals("TRUE_POSITIVE", explanation.outcome)
        assertEquals(0.9, explanation.preDrawScore, 0.0)
        assertEquals(0.3, requireNotNull(explanation.recent100Contribution), 0.0)
        val ablation = mapped.second.second.single()
        assertEquals("ADAPTIVE.OVERALL_FREQUENCY", ablation.variantId)
        assertEquals(-1, ablation.hitDelta)
    }

    @Test
    fun neuralAuditMapsReadOnlyReceiptAndCheckpointIntegritySummary() {
        val loading = reducer.neuralAuditLoading(reducer.initialState())
        assertTrue(loading.neuralAudit.isLoading)
        assertFalse(loading.neuralAudit.hasRun)

        val report = P9NeuralTrainingAuditReport(
            generatedAt = now,
            receiptRecordsRead = 2,
            checkpointRecordsRead = 1,
            entries = listOf(
                P9NeuralAuditEntry(
                    runId = "run-p9-fixture",
                    receiptStorageKey = null,
                    checkpointId = "a".repeat(64),
                    status = P9NeuralAuditStatus.VERIFIED_SUCCESS,
                    detail = "Receipt and checkpoint lineage verified."
                )
            )
        )
        val loaded = reducer.neuralAuditLoaded(loading, report)
        assertFalse(loaded.neuralAudit.isLoading)
        assertTrue(loaded.neuralAudit.hasRun)
        assertEquals(2, loaded.neuralAudit.receiptRecordsRead)
        assertEquals(1, loaded.neuralAudit.checkpointRecordsRead)
        assertEquals(1, loaded.neuralAudit.verifiedCheckpointCount)
        assertEquals(0, loaded.neuralAudit.problemCount)
        assertEquals("run-p9-fixture", loaded.neuralAudit.entries.single().runId)
        assertEquals("VERIFIED_SUCCESS", loaded.neuralAudit.entries.single().status)

        val failed = reducer.neuralAuditFailed(loading, IllegalStateException("fixture read error"))
        assertFalse(failed.neuralAudit.isLoading)
        assertEquals("Không kiểm toán được P9: fixture read error", failed.neuralAudit.error)
    }

    @Test
    fun g3OosInventoryMapsReceiptCountsAndReadinessWithoutPromotionClaims() {
        val loading = reducer.g3OosInventoryLoading(reducer.initialState())
        assertTrue(loading.g3OosInventory.isLoading)
        assertFalse(loading.g3OosInventory.hasRun)

        val inventory = ThreeDigitCandidateBankOosInventory(
            candidateBankFileCount = 1,
            validCandidateBankCount = 1,
            invalidCandidateBankCount = 0,
            validForecastReceiptCount = 1,
            invalidForecastReceiptCount = 0,
            validEvaluationReceiptCount = 1,
            invalidEvaluationReceiptCount = 0,
            banks = listOf(
                ThreeDigitCandidateBankOosBankInventory(
                    bankId = "a".repeat(64),
                    isValid = true,
                    validationError = null,
                    productId = "MAX_3D",
                    drawSlot = "EVENING",
                    scope = ThreeDigitTopTenForecastScope.SPECIAL_ONLY,
                    expectedTargetDrawAts = listOf(now),
                    uniqueForecastTargetCount = 1,
                    missingForecastTargetAts = emptyList(),
                    ambiguousForecastTargetAts = emptyList(),
                    orphanG3EvaluationCount = 0,
                    invalidJournalEntryCount = 0,
                    evaluationVersionCoverage = listOf(
                        ThreeDigitCandidateBankOosEvaluationVersionCoverage(
                            "g3-oos-v1", 1, 0, 0, 0
                        )
                    )
                )
            )
        )
        val loaded = reducer.g3OosInventoryLoaded(loading, inventory)
        assertFalse(loaded.g3OosInventory.isLoading)
        assertTrue(loaded.g3OosInventory.hasRun)
        assertEquals(1, loaded.g3OosInventory.validCandidateBankCount)
        assertEquals(1, loaded.g3OosInventory.validForecastReceiptCount)
        assertEquals(1, loaded.g3OosInventory.validEvaluationReceiptCount)
        assertTrue(loaded.g3OosInventory.banks.single().isReadyForOos)
        assertEquals("g3-oos-v1", loaded.g3OosInventory.banks.single().evaluationVersions.single().evaluationVersion)
    }


    @Test
    fun g3OosInventoryCountsSessionTargetsAndMapsTheirLabels() {
        val firstDate = generateSequence(java.time.LocalDate.of(2026, 12, 7)) { it.plusDays(1) }
            .first { com.lotosi.app.domain.LotteryProduct.MAX_3D.isScheduled(it.dayOfWeek, "EVENING") }
        val secondDate = generateSequence(firstDate.plusDays(1)) { it.plusDays(1) }
            .first { com.lotosi.app.domain.LotteryProduct.MAX_3D.isScheduled(it.dayOfWeek, "EVENING") }
        val sessions = listOf(firstDate, secondDate).map {
            com.lotosi.app.domain.ThreeDigitTargetSessionKeyCodec.create(
                "MAX_3D", it, "EVENING"
            )
        }
        val bank = ThreeDigitCandidateBankOosBankInventory(
            bankId = "b".repeat(64),
            isValid = true,
            validationError = "OOS bị khóa: thiếu Forecast v3 cho một hoặc nhiều session.",
            productId = "MAX_3D",
            drawSlot = "EVENING",
            scope = ThreeDigitTopTenForecastScope.SPECIAL_ONLY,
            expectedTargetDrawAts = emptyList(),
            uniqueForecastTargetCount = 0,
            missingForecastTargetAts = emptyList(),
            ambiguousForecastTargetAts = emptyList(),
            orphanG3EvaluationCount = 0,
            invalidJournalEntryCount = 0,
            evaluationVersionCoverage = emptyList(),
            expectedTargetSessions = sessions,
            missingForecastSessions = sessions
        )
        val inventory = ThreeDigitCandidateBankOosInventory(
            candidateBankFileCount = 1,
            validCandidateBankCount = 1,
            invalidCandidateBankCount = 0,
            validForecastReceiptCount = 0,
            invalidForecastReceiptCount = 0,
            validEvaluationReceiptCount = 0,
            invalidEvaluationReceiptCount = 0,
            banks = listOf(bank)
        )

        val mapped = reducer.g3OosInventoryLoaded(reducer.initialState(), inventory)
            .g3OosInventory.banks.single()

        assertEquals(2, mapped.expectedTargetCount)
        assertEquals(2, mapped.missingForecastTargets.size)
        assertEquals(
            sessions.map { it.targetLocalDate.toString() + " · " + it.drawSlot },
            mapped.targetSessionLabels
        )
        assertFalse(mapped.isReadyForOos)
    }

    @Test
    fun g3OosInventoryFailureIsVisibleAndDoesNotPretendThereAreZeroReceipts() {
        val loading = reducer.g3OosInventoryLoading(reducer.initialState())
        val failed = reducer.g3OosInventoryFailed(
            loading,
            IllegalStateException("fixture inventory read failure")
        )
        assertFalse(failed.g3OosInventory.isLoading)
        assertTrue(failed.g3OosInventory.hasRun)
        assertEquals(
            "Không kiểm kê được G3 OOS receipts: fixture inventory read failure",
            failed.g3OosInventory.error
        )
    }

    @Test
    fun g3OosRunStateShowsRunningAndPersistsDescriptiveReportSummary() {
        val bankId = "a".repeat(64)
        val targetAt = Instant.parse("2026-12-01T11:00:00Z")
        val started = reducer.g3OosRunStarted(reducer.initialState(), bankId, "g3-oos-v1")
        assertTrue(started.g3OosRun.isRunning)
        assertEquals(bankId, started.g3OosRun.bankId)
        assertEquals("g3-oos-v1", started.g3OosRun.evaluationVersion)

        val diagnostics = P6OosStatisticalDiagnostics(
            sampleCount = 1,
            meanBaselineDelta = 1.9,
            movingBlockBootstrapLower95 = null,
            movingBlockBootstrapUpper95 = null,
            bootstrapIterations = 10_000,
            bootstrapBlockLength = null,
            neweyWestLag = null,
            dieboldMarianoHacStatistic = null,
            dieboldMarianoTwoSidedPValue = null,
            ljungBoxLagCount = null,
            ljungBoxQ = null,
            ljungBoxPValue = null,
            runsCount = null,
            runsZStatistic = null,
            runsTwoSidedPValue = null,
            status = P6OosStatisticalStatus.INSUFFICIENT_SAMPLE
        )
        fun candidate(id: String, method: String) = ThreeDigitCandidateBankCandidateResult(
            candidateId = id.repeat(64),
            methodId = method,
            targetDrawCount = 1,
            averageHitsPerTopTen = 2.0,
            averageBaselineExpectedHits = 0.1,
            meanBaselineDelta = 1.9,
            perDrawScores = listOf(
                ThreeDigitCandidateBankDrawScore(
                    targetDrawId = "target-1",
                    targetDrawAt = targetAt,
                    inputSnapshotId = "b".repeat(64),
                    historyFingerprint = "c".repeat(64),
                    actualCodeCount = 10,
                    candidateHits = 2,
                    baselineExpectedHits = 0.1,
                    candidateMinusBaselineHits = 1.9
                )
            ),
            diagnostics = diagnostics,
            holmAdjustedPValue = null
        )
        val report = ThreeDigitCandidateBankOosReport(
            reportId = "d".repeat(64),
            bankId = bankId,
            productId = "MAX_3D",
            poolId = "MAX_3D_POOL",
            drawSlot = "EVENING",
            scope = ThreeDigitTopTenForecastScope.SPECIAL_ONLY,
            trainingFreezeAt = targetAt.minusSeconds(3_600),
            oosStartAt = targetAt,
            oosEndAt = targetAt,
            evaluationVersion = "g3-oos-v1",
            candidateCount = 2,
            familyWiseTestCount = 0,
            targetDrawCount = 1,
            targets = listOf(
                ThreeDigitCandidateBankOosTargetReference(
                    targetDrawId = "target-1",
                    targetDrawAt = targetAt,
                    forecastRunId = "forecast-run-1",
                    forecastReceiptSha256 = "e".repeat(64),
                    evaluationId = "f".repeat(64),
                    inputSnapshotId = "b".repeat(64),
                    historyFingerprint = "c".repeat(64),
                    actualEvidenceSha256BySource = mapOf(
                        "XSKT_COM_VN" to "1".repeat(64),
                        "MINH_CHINH" to "2".repeat(64)
                    )
                )
            ),
            results = listOf(
                candidate("1", "SPECIAL_ALL_HISTORY"),
                candidate("2", "SPECIAL_RECENT_100")
            ),
            certificationStatus = "DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED"
        )
        val completed = reducer.g3OosRunCompleted(
            started,
            ThreeDigitCandidateBankOosRunResult.COMPLETED(
                report,
                ThreeDigitCandidateBankOosReportWriteResult.INSERTED
            )
        )
        assertFalse(completed.g3OosRun.isRunning)
        assertEquals(report.reportId, completed.g3OosRun.reportId)
        assertEquals("INSERTED", completed.g3OosRun.persistenceStatus)
        assertEquals(1, completed.g3OosRun.targetDrawCount)
        assertEquals(2, completed.g3OosRun.candidateResults.size)
        assertEquals(1.9, completed.g3OosRun.candidateResults.first().meanBaselineDelta, 1e-12)
        assertEquals("INSUFFICIENT_SAMPLE", completed.g3OosRun.candidateResults.first().statisticalStatus)
        assertEquals("DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED", completed.g3OosRun.certificationStatus)
    }

    @Test
    fun g3OosRunRejectedStateDoesNotClaimReportWasWritten() {
        val rejected = reducer.g3OosRunRejected(
            reducer.initialState(),
            "a".repeat(64),
            "g3-oos-v1",
            "fixture receipt mismatch"
        )
        assertFalse(rejected.g3OosRun.isRunning)
        assertEquals(null, rejected.g3OosRun.reportId)
        assertTrue(requireNotNull(rejected.g3OosRun.error).contains("fixture receipt mismatch"))
    }

    @Test
    fun g3OosReportInventoryMapsSessionReportAndCorruptJournalEntry() {
        val inventory = ThreeDigitCandidateBankOosReportInventory(
            totalFileCount = 2,
            validReportCount = 1,
            invalidEntries = listOf(
                ThreeDigitCandidateBankOosInvalidReportEntry("broken", "digest mismatch")
            ),
            reports = listOf(
                ThreeDigitCandidateBankOosReportSummary(
                    reportId = "a".repeat(64),
                    formatVersion = 2,
                    bankId = "b".repeat(64),
                    productId = "MAX_3D",
                    drawSlot = "EVENING",
                    scope = "SPECIAL_ONLY",
                    oosStartAt = Instant.parse("2026-12-07T17:00:00Z"),
                    oosEndAt = Instant.parse("2026-12-08T16:59:59.999Z"),
                    evaluationVersion = "g3-top10-special_only-v1",
                    targetDrawCount = 3,
                    candidateCount = 4,
                    familyWiseTestCount = 0,
                    certificationStatus = "DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED",
                    results = listOf(
                        ThreeDigitCandidateBankOosReportCandidateSummary(
                            methodId = "ALL_HISTORY",
                            sampleCount = 3,
                            averageHitsPerTopTen = 0.7,
                            averageBaselineExpectedHits = 0.5,
                            meanBaselineDelta = 0.2,
                            statisticalStatus = "INSUFFICIENT_SAMPLE",
                            holmAdjustedPValue = null
                        )
                    )
                )
            )
        )

        val loaded = reducer.g3OosReportInventoryLoaded(reducer.initialState(), inventory)

        assertFalse(loaded.g3OosReports.isLoading)
        assertTrue(loaded.g3OosReports.hasRun)
        assertEquals(2, loaded.g3OosReports.totalFileCount)
        assertEquals(1, loaded.g3OosReports.validReportCount)
        assertEquals(1, loaded.g3OosReports.invalidReportCount)
        assertEquals("a".repeat(64), loaded.g3OosReports.reports.single().reportId)
        assertEquals("MAX_3D", loaded.g3OosReports.reports.single().productId)
        assertEquals(3, loaded.g3OosReports.reports.single().targetDrawCount)
        assertEquals(0.2, loaded.g3OosReports.reports.single().results.single().meanBaselineDelta, 1e-12)
        assertEquals(null, loaded.g3OosReports.reports.single().results.single().holmAdjustedPValue)
        assertEquals("DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED",
            loaded.g3OosReports.reports.single().certificationStatus)
    }

    @Test
    fun g3OosReportInventoryFailureDoesNotClaimAnEmptyJournal() {
        val failed = reducer.g3OosReportInventoryFailed(
            reducer.initialState(),
            IllegalStateException("journal unavailable")
        )
        assertFalse(failed.g3OosReports.isLoading)
        assertTrue(failed.g3OosReports.hasRun)
        assertTrue(requireNotNull(failed.g3OosReports.error).contains("journal unavailable"))
    }

    @Test
    fun p6PairedReportInventoryMapsValidSummaryAndInvalidJournalCount() {
        val inventory = P6PairedReportInventory(
            totalFileCount = 2,
            validReportCount = 1,
            invalidEntries = listOf(P6PairedInvalidReportEntry("broken", "digest mismatch")),
            reports = listOf(
                P6PairedReportSummary(
                    reportId = "a".repeat(64),
                    formatVersion = 2,
                    productId = "MEGA_6_45",
                    drawSlot = "EVENING",
                    championTrackId = "champion",
                    championPredictorVersion = "v1",
                    championModelVersion = "m1",
                    scorePolicyVersion = "score-v1",
                    oosStartAt = Instant.parse("2026-12-06T11:00:00Z"),
                    oosEndAt = Instant.parse("2026-12-27T11:00:00Z"),
                    evaluatedAt = Instant.parse("2026-12-28T12:00:00Z"),
                    evaluationVersion = "paired-oos-v1",
                    challengerCount = 1,
                    familyWiseTestCount = 1,
                    targetDrawCount = 4,
                    certificationStatus = "DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED",
                    results = listOf(
                        P6PairedReportChallengerSummary(
                            challengerTrackId = "challenger-a",
                            challengerPredictorId = "predictor-a",
                            challengerPredictorVersion = "v2",
                            challengerModelVersion = "model-a",
                            drawCount = 4,
                            ticketBudgetPerDraw = 2,
                            championAverageHitsPerTicket = 1.2,
                            challengerAverageHitsPerTicket = 1.5,
                            meanHitsDeltaPerTicket = 0.3,
                            statisticalStatus = "INSUFFICIENT_SAMPLE",
                            studentTLower95 = -0.4,
                            studentTUpper95 = 1.0,
                            holmAdjustedPValue = 0.75
                        )
                    )
                )
            )
        )
        val loaded = reducer.p6PairedReportInventoryLoaded(reducer.initialState(), inventory)
        assertFalse(loaded.p6PairedReports.isLoading)
        assertTrue(loaded.p6PairedReports.hasRun)
        assertEquals(2, loaded.p6PairedReports.totalFileCount)
        assertEquals(1, loaded.p6PairedReports.validReportCount)
        assertEquals(1, loaded.p6PairedReports.invalidReportCount)
        assertEquals("a".repeat(64), loaded.p6PairedReports.reports.single().reportId)
        assertEquals("champion", loaded.p6PairedReports.reports.single().championTrackId)
        assertEquals(0.3, loaded.p6PairedReports.reports.single().results.single().meanHitsDeltaPerTicket, 1e-12)
        assertEquals(-0.4, loaded.p6PairedReports.reports.single().results.single().studentTLower95!!, 1e-12)
        assertEquals(0.75, loaded.p6PairedReports.reports.single().results.single().holmAdjustedPValue!!, 1e-12)
        assertEquals("DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED", loaded.p6PairedReports.reports.single().certificationStatus)
    }

    @Test
    fun p6PairedReportInventoryFailureDoesNotClaimAnEmptyValidJournal() {
        val failed = reducer.p6PairedReportInventoryFailed(
            reducer.initialState(),
            IllegalStateException("journal unavailable")
        )
        assertFalse(failed.p6PairedReports.isLoading)
        assertTrue(failed.p6PairedReports.hasRun)
        assertTrue(requireNotNull(failed.p6PairedReports.error).contains("journal unavailable"))
    }

    @Test
    fun pairwiseCsvCellsNeutralizeSpreadsheetFormulaPrefixes() {
        assertEquals("\"'=1+1\"", encodePairwiseCsvCell("=1+1"))
        assertEquals("\"'+1\"", encodePairwiseCsvCell("+1"))
        assertEquals("\"'-1\"", encodePairwiseCsvCell("-1"))
        assertEquals("\"'  @SUM(A1:A2)\"", encodePairwiseCsvCell("  @SUM(A1:A2)"))
        assertEquals("\"'\u00A0=1+1\"", encodePairwiseCsvCell("\u00A0=1+1"))
        assertEquals("\"'" + '\t' + "=cmd\"", encodePairwiseCsvCell("\t=cmd"))
        assertEquals("\"'" + '\r' + "=cmd\"", encodePairwiseCsvCell("\r=cmd"))
    }

    @Test
    fun pairwiseCsvCellsPreserveSafeValuesAndEscapeQuotes() {
        assertEquals("\"LOTTO_5_35\"", encodePairwiseCsvCell("LOTTO_5_35"))
        assertEquals("\"draw \"\"one\"\"\"", encodePairwiseCsvCell("draw \"one\""))
    }

    @Test
    fun pairwiseTrendKeepsLottoDayAndNightSessionsDistinctWhenDrawIdsRepeat() {
        fun pair(
            firstId: String,
            slot: String,
            targetAt: Long,
            category: String
        ) = PairwiseOverlapPairUiState(
            firstDrawId = firstId,
            firstDrawSlot = "DAY_13",
            firstDrawAtEpochMs = targetAt - 100,
            secondDrawId = "lotto-2026-12-01",
            secondDrawSlot = slot,
            secondDrawAtEpochMs = targetAt,
            matchingNumbers = when (category) {
                "A" -> listOf("01", "02", "03")
                "B" -> listOf("01", "02", "03", "04")
                else -> listOf("01", "02", "03", "04", "05")
            },
            matchingNumberCount = when (category) {
                "A" -> 3
                "B" -> 4
                else -> 5
            },
            category = category
        )

        val points = buildPairwiseTrendPoints(
            listOf(
                pair("source-a", "DAY_13", 1_000L, "A"),
                pair("source-b", "DAY_13", 1_000L, "B"),
                pair("source-c", "NIGHT_21", 2_000L, "C")
            )
        )

        assertEquals(2, points.size)
        val day = points.single { it.drawSlot == "DAY_13" }
        val night = points.single { it.drawSlot == "NIGHT_21" }

        assertEquals("lotto-2026-12-01", day.drawId)
        assertEquals(day.drawId, night.drawId)
        assertEquals(50f, day.a, 0.001f)
        assertEquals(50f, day.b, 0.001f)
        assertEquals(0f, day.c, 0.001f)
        assertEquals(0f, night.a, 0.001f)
        assertEquals(0f, night.b, 0.001f)
        assertEquals(100f, night.c, 0.001f)
    }

    @Test
    fun archiveErrorClearsLoadingAndReportsTheReadFailure() {
        val loading = reducer.archiveLoading(reducer.initialState())
        val failed = reducer.archiveFailed(loading, IllegalStateException("fixture read failure"))

        assertFalse(failed.archive.isLoading)
        assertEquals(
            "Không đọc được kho lưu trữ: fixture read failure",
            failed.archive.error
        )
    }

    @Test
    fun canonicalHistoryCoverageMapsTheExact366DayAdmissionGateWithoutEnablingTraining() {
        val slot = CanonicalHistorySlotCoverage(
            productId = LotteryProduct.MEGA_6_45.productId,
            displayName = LotteryProduct.MEGA_6_45.displayName,
            drawSlot = "EVENING",
            firstDrawDate = LocalDate.of(2025, 1, 1),
            cutoffDate = LocalDate.of(2026, 12, 11),
            canonicalRecordCount = 157,
            oldestCanonicalDrawDate = LocalDate.of(2025, 12, 11),
            newestCanonicalDrawDate = LocalDate.of(2026, 12, 9),
            historySpanDays = 366L,
            meetsMinimumTrainingHistorySpan = true,
            rollingWindowStartDate = LocalDate.of(2025, 12, 12),
            rollingScheduledDateCandidateCount = 157,
            rollingCoveredDateCount = 157,
            rollingGapCandidateCount = 0,
            rollingAmbiguousDateCount = 0,
            rollingUnscheduledDateCount = 0,
            meetsRollingScheduleCoverage = true,
            rollingGapDatePreview = emptyList(),
            rollingAmbiguousDatePreview = emptyList(),
            scheduledDateCandidateCount = 157,
            coveredDateCount = 157,
            gapCandidateCount = 0,
            ambiguousDateCount = 0,
            recordsOutsideCurrentScheduleCount = 0,
            todaySessionNotYetDue = false,
            gapDatePreview = emptyList(),
            ambiguousDatePreview = emptyList(),
            minimumHistoryDays = 365L,
            automaticTrainingEligible = true,
            automaticTrainingHistoryFingerprint = "a".repeat(64),
            automaticTrainingReadinessReason = "Automatic training history gate passed.",
            automaticTrainingObservedHistoryDays = 366L,
            automaticTrainingExpectedScheduledDrawCount = 157,
            automaticTrainingCoveredScheduledDrawCount = 157,
            automaticTrainingMissingScheduledDrawCount = 0,
            automaticTrainingDuplicateScheduledDrawCount = 0,
            automaticTrainingMissingDatePreview = listOf(LocalDate.of(2026, 12, 4)),
            automaticTrainingDuplicateDatePreview = listOf(LocalDate.of(2026, 12, 6)),
            automaticTrainingUnscheduledDatePreview = listOf(LocalDate.of(2026, 12, 5))
        )
        val report = CanonicalHistoryCoverageReport(
            auditedAt = Instant.parse("2026-12-11T12:00:00Z"),
            cutoffDate = LocalDate.of(2026, 12, 11),
            totalCanonicalRecordCount = 157,
            totalScheduledDateCandidateCount = 157,
            totalCoveredDateCount = 157,
            totalGapCandidateCount = 0,
            totalAmbiguousDateCount = 0,
            totalRecordsOutsideCurrentScheduleCount = 0,
            slots = listOf(slot)
        )

        val mapped = reducer.canonicalHistoryCoverageLoaded(reducer.initialState(), report)
            .canonicalHistoryCoverage
        assertTrue(mapped.hasRun)
        val mappedSlot = mapped.slots.single()
        assertTrue(mappedSlot.automaticTrainingEligible)
        assertEquals("a".repeat(64), mappedSlot.automaticTrainingHistoryFingerprint)
        assertEquals("Automatic training history gate passed.", mappedSlot.automaticTrainingReadinessReason)
        assertEquals(366L, mappedSlot.automaticTrainingObservedHistoryDays)
        assertEquals(157, mappedSlot.automaticTrainingExpectedScheduledDrawCount)
        assertEquals(157, mappedSlot.automaticTrainingCoveredScheduledDrawCount)
        assertEquals(0, mappedSlot.automaticTrainingMissingScheduledDrawCount)
        assertEquals(0, mappedSlot.automaticTrainingDuplicateScheduledDrawCount)
        assertEquals(listOf("2026-12-04"), mappedSlot.automaticTrainingMissingDatePreview)
        assertEquals(listOf("2026-12-06"), mappedSlot.automaticTrainingDuplicateDatePreview)
        assertEquals(listOf("2026-12-05"), mappedSlot.automaticTrainingUnscheduledDatePreview)
        // These are D1 readiness diagnostics only; no production Training flag is changed here.
    }

}
