package com.lotosi.app.domain

import com.lotosi.app.data.FileForecastEvaluationRepository
import com.lotosi.app.data.FileForecastReceiptRepository
import com.lotosi.app.data.PrimarySource
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class P6PairedTrackInventoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val targetDate = LocalDate.of(2026, 12, 6)
    private val evaluationVersion = "p6-inventory-v1"

    private fun sha(value: String) = java.security.MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private data class PairFixture(
        val forecast: ForecastReceipt,
        val evaluations: List<ForecastEvaluationReceipt>
    )

    private fun fixture(
        runId: String,
        modelVersion: String = "model-v1",
        versions: List<String> = listOf(evaluationVersion)
    ): PairFixture {
        val drawAt = targetDate.atTime(18, 0).atZone(zone).toInstant()
        val actual = CanonicalDrawHistoryRecord(
            identity = DrawIdentity(
                productId = "MEGA_6_45",
                drawId = "mega-" + targetDate,
                drawAt = drawAt,
                drawSlot = "EVENING"
            ),
            poolId = LotteryDataPool.MEGA_POOL.poolId,
            payload = LotteryResultPayload.NumberDraw(
                "MEGA_6_45",
                listOf("1", "2", "3", "4", "5", "6")
            ),
            verificationStatus = VerificationStatus.TRUE.name,
            evidenceSha256BySource = mapOf(
                PrimarySource.XSKT_COM_VN.name to sha("xskt-" + targetDate),
                PrimarySource.MINH_CHINH.name to sha("minhchinh-" + targetDate)
            )
        )
        val forecast = ForecastReceiptCodec.create(
            ForecastReceiptRequest(
                forecastRunId = runId,
                forecastCreatedAt = drawAt.minusSeconds(3_600),
                productId = "MEGA_6_45",
                drawSlot = "EVENING",
                targetDrawDate = targetDate,
                targetDrawId = actual.identity.drawId,
                targetDrawAt = drawAt,
                inputCutoffAt = drawAt.minusSeconds(7_200),
                inputSnapshotId = sha(runId + "-snapshot"),
                historyFingerprint = sha(runId + "-history"),
                featureArtifactId = null,
                featureSchemaId = null,
                predictorId = "logistic-shadow",
                predictorVersion = "1.0.0",
                modelVersion = modelVersion,
                scorePolicyVersion = "score-v1",
                ticketBudget = 1,
                candidates = listOf(
                    ForecastCandidate(
                        rank = 1,
                        score = 0.75,
                        payload = LotteryResultPayload.NumberDraw(
                            "MEGA_6_45",
                            listOf("1", "2", "3", "4", "5", "7")
                        )
                    )
                )
            )
        )
        val evaluator = EvaluateForecastAgainstCanonicalDrawUseCase()
        val evaluations = versions.map { version ->
            (evaluator.execute(
                forecast,
                actual,
                version,
                drawAt.plusSeconds(3_600)
            ) as ForecastEvaluationResult.SCORED).receipt
        }
        return PairFixture(forecast, evaluations)
    }

    private fun repositories(name: String): Pair<FileForecastReceiptRepository, FileForecastEvaluationRepository> {
        val root = temporaryFolder.newFolder(name)
        return FileForecastReceiptRepository(File(root, "forecasts")) to
            FileForecastEvaluationRepository(File(root, "evaluations"))
    }

    @Test
    fun emptyJournalsReturnAnExplicitEmptyReadOnlyInventory() {
        val (forecasts, evaluations) = repositories("empty")
        val inventory = InspectP6PairedTrackInventoryUseCase(forecasts, evaluations).execute()

        assertEquals(0, inventory.forecastFileCount)
        assertEquals(0, inventory.validNumericForecastCount)
        assertEquals(0, inventory.evaluationJournalEntryCount)
        assertTrue(inventory.tracks.isEmpty())
    }

    @Test
    fun exactForecastEvaluationParentProducesCompleteDeterministicTrack() {
        val (forecasts, evaluations) = repositories("complete")
        val prepared = fixture("run-complete")
        assertEquals(ForecastReceiptWriteResult.INSERTED, forecasts.append(prepared.forecast))
        assertEquals(
            ForecastEvaluationWriteResult.INSERTED,
            evaluations.append(prepared.evaluations.single())
        )

        val inventory = InspectP6PairedTrackInventoryUseCase(forecasts, evaluations).execute()
        val track = inventory.tracks.single()

        assertEquals(1, inventory.validNumericForecastCount)
        assertEquals(1, inventory.validEvaluationReceiptCount)
        assertEquals(1, track.forecastCount)
        assertEquals(1, track.matchedEvaluationCount)
        assertEquals(0, track.missingEvaluationCount)
        assertEquals(0, track.invalidEvaluationCount)
        assertTrue(track.hasCompleteEvaluationCoverage)
        assertTrue(track.modelTrackId.startsWith("p6-"))
        assertEquals(27, track.modelTrackId.length)
    }

    @Test
    fun evaluationVersionsAreInventoriedSeparatelyForTheSameFrozenTrack() {
        val (forecasts, evaluations) = repositories("versions")
        val prepared = fixture("run-two-versions", versions = listOf("eval-v1", "eval-v2"))
        assertEquals(ForecastReceiptWriteResult.INSERTED, forecasts.append(prepared.forecast))
        prepared.evaluations.forEach {
            assertEquals(ForecastEvaluationWriteResult.INSERTED, evaluations.append(it))
        }

        val tracks = InspectP6PairedTrackInventoryUseCase(forecasts, evaluations)
            .execute().tracks

        assertEquals(2, tracks.size)
        assertEquals(setOf("eval-v1", "eval-v2"), tracks.mapNotNull { it.evaluationVersion }.toSet())
        assertEquals(1, tracks.map { it.modelTrackId }.distinct().size)
        assertTrue(tracks.all { it.hasCompleteEvaluationCoverage })
    }

    @Test
    fun missingEvaluationRemainsVisibleAndCannotBeMarkedComplete() {
        val (forecasts, evaluations) = repositories("missing")
        assertEquals(ForecastReceiptWriteResult.INSERTED, forecasts.append(fixture("run-pending").forecast))

        val track = InspectP6PairedTrackInventoryUseCase(forecasts, evaluations)
            .execute().tracks.single()

        assertEquals(null, track.evaluationVersion)
        assertEquals(1, track.forecastCount)
        assertEquals(0, track.matchedEvaluationCount)
        assertEquals(1, track.missingEvaluationCount)
        assertFalse(track.hasCompleteEvaluationCoverage)
    }

    @Test
    fun duplicateExactTargetsRemainVisibleAndBlockCompleteTrackStatus() {
        val (forecasts, evaluations) = repositories("duplicate-target")
        val first = fixture("run-duplicate-a")
        val second = fixture("run-duplicate-b")
        assertEquals(ForecastReceiptWriteResult.INSERTED, forecasts.append(first.forecast))
        assertEquals(ForecastReceiptWriteResult.INSERTED, forecasts.append(second.forecast))
        assertEquals(ForecastEvaluationWriteResult.INSERTED, evaluations.append(first.evaluations.single()))
        assertEquals(ForecastEvaluationWriteResult.INSERTED, evaluations.append(second.evaluations.single()))

        val track = InspectP6PairedTrackInventoryUseCase(forecasts, evaluations)
            .execute().tracks.single()

        assertEquals(2, track.forecastCount)
        assertEquals(2, track.matchedEvaluationCount)
        assertEquals(1, track.duplicateTargetCount)
        assertFalse(track.hasCompleteEvaluationCoverage)
    }

    @Test
    fun corruptJournalEntriesAreReportedInsteadOfCountedAsValidTracks() {
        val root = temporaryFolder.newFolder("corrupt")
        val forecastDir = File(root, "forecasts")
        val evaluationDir = File(root, "evaluations")
        forecastDir.mkdirs()
        evaluationDir.mkdirs()
        File(forecastDir, "broken.forecast").writeText("not-a-forecast")
        File(evaluationDir, "broken.evaluation").writeText("not-an-evaluation")
        val forecasts = FileForecastReceiptRepository(forecastDir)
        val evaluations = FileForecastEvaluationRepository(evaluationDir)

        val inventory = InspectP6PairedTrackInventoryUseCase(forecasts, evaluations).execute()
        assertEquals(1, inventory.forecastFileCount)
        assertEquals(1, inventory.invalidForecastEntries.size)
        assertEquals(1, inventory.evaluationJournalEntryCount)
        assertEquals(1, inventory.invalidEvaluationEntries.size)
        assertTrue(inventory.tracks.isEmpty())
    }
}
