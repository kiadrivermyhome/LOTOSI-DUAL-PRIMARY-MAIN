package com.lotosi.app.domain

import com.lotosi.app.data.FileForecastEvaluationRepository
import com.lotosi.app.data.FileForecastReceiptRepository
import com.lotosi.app.data.FileP6PairedChampionChallengerReportRepository
import com.lotosi.app.data.PrimarySource
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RunStoredP6PairedOosComparisonUseCaseTest {
    @get:Rule val temporaryFolder = TemporaryFolder()
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val date = LocalDate.of(2026, 12, 6)
    private val evaluationVersion = "p6-stored-paired-v1"

    private fun sha(value: String) = java.security.MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    private data class Fixture(val forecast: ForecastReceipt, val evaluation: ForecastEvaluationReceipt)

    private fun fixture(runId: String, modelVersion: String, snapshotNamespace: String): Fixture {
        val targetAt = date.atTime(18, 0).atZone(zone).toInstant()
        val actual = CanonicalDrawHistoryRecord(
            identity = DrawIdentity("MEGA_6_45", "mega-1047", targetAt, "EVENING"),
            poolId = LotteryDataPool.MEGA_POOL.poolId,
            payload = LotteryResultPayload.NumberDraw("MEGA_6_45", listOf("1", "2", "3", "4", "5", "6")),
            verificationStatus = VerificationStatus.TRUE.name,
            evidenceSha256BySource = mapOf(
                PrimarySource.XSKT_COM_VN.name to sha("xskt-$date"),
                PrimarySource.MINH_CHINH.name to sha("minhchinh-$date")
            )
        )
        val forecast = ForecastReceiptCodec.create(
            ForecastReceiptRequest(
                forecastRunId = runId,
                forecastCreatedAt = targetAt.minusSeconds(3_600),
                productId = "MEGA_6_45",
                drawSlot = "EVENING",
                targetDrawDate = date,
                targetDrawId = actual.identity.drawId,
                targetDrawAt = targetAt,
                inputCutoffAt = targetAt.minusSeconds(7_200),
                inputSnapshotId = sha("$snapshotNamespace-snapshot"),
                historyFingerprint = sha("$snapshotNamespace-history"),
                featureArtifactId = null,
                featureSchemaId = null,
                predictorId = "g2-shadow",
                predictorVersion = "1.0.0",
                modelVersion = modelVersion,
                scorePolicyVersion = "score-v1",
                ticketBudget = 1,
                candidates = listOf(ForecastCandidate(
                    1, 0.75, LotteryResultPayload.NumberDraw("MEGA_6_45", listOf("1", "2", "3", "4", "5", "7"))
                ))
            )
        )
        val evaluation = (EvaluateForecastAgainstCanonicalDrawUseCase().execute(
            forecast, actual, evaluationVersion, targetAt.plusSeconds(3_600)
        ) as ForecastEvaluationResult.SCORED).receipt
        return Fixture(forecast, evaluation)
    }

    private data class Setup(
        val execute: RunStoredP6PairedOosComparisonUseCase,
        val reports: FileP6PairedChampionChallengerReportRepository,
        val championId: String,
        val challengerId: String,
        val evaluatedAt: Instant
    )

    private fun setup(sameSnapshot: Boolean = true): Setup {
        val root = temporaryFolder.newFolder("stored-paired-$sameSnapshot")
        val forecastStore = FileForecastReceiptRepository(File(root, "forecasts"))
        val evaluationStore = FileForecastEvaluationRepository(File(root, "evaluations"))
        val champion = fixture("stored-champion", "model-champion", "shared-input")
        val challenger = fixture("stored-challenger", "model-challenger", if (sameSnapshot) "shared-input" else "different-input")
        listOf(champion, challenger).forEach {
            assertEquals(ForecastReceiptWriteResult.INSERTED, forecastStore.append(it.forecast))
            assertEquals(ForecastEvaluationWriteResult.INSERTED, evaluationStore.append(it.evaluation))
        }
        val reportStore = FileP6PairedChampionChallengerReportRepository(File(root, "reports"))
        val inspect = InspectP6PairedTrackInventoryUseCase(forecastStore, evaluationStore)
        val compare = CompareAndPersistP6PairedChampionChallengerUseCase(P6PairedChampionChallengerComparisonUseCase(), reportStore)
        val useCase = RunStoredP6PairedOosComparisonUseCase(inspect, compare)
        val inventory = inspect.execute()
        val championId = inventory.tracks.single { it.modelVersion == "model-champion" }.selectionId
        val challengerId = inventory.tracks.single { it.modelVersion == "model-challenger" }.selectionId
        return Setup(useCase, reportStore, championId, challengerId, Instant.parse("2026-12-06T13:00:00Z"))
    }

    @Test fun explicitChampionAndChallengerSelectionPersistsOneDescriptiveReport() {
        val setup = setup()
        val result = setup.execute.execute(RunStoredP6PairedComparisonRequest(
            setup.championId, listOf(setup.challengerId), setup.evaluatedAt
        )) as P6PairedChampionChallengerPersistenceResult.COMPLETED
        assertEquals(P6PairedReportWriteResult.INSERTED, result.persistence)
        assertEquals(1, setup.reports.readAll().size)
        assertEquals(1, result.report.results.single().drawCount)
        assertEquals(P6OosStatisticalStatus.INSUFFICIENT_SAMPLE, result.report.results.single().diagnostics.status)
        assertEquals("DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED", result.report.certificationStatus)
    }

    @Test fun replayOfSameExplicitSelectionIsIdempotent() {
        val setup = setup()
        val request = RunStoredP6PairedComparisonRequest(setup.championId, listOf(setup.challengerId), setup.evaluatedAt)
        val first = setup.execute.execute(request) as P6PairedChampionChallengerPersistenceResult.COMPLETED
        val second = setup.execute.execute(request) as P6PairedChampionChallengerPersistenceResult.COMPLETED
        assertEquals(first.report.reportId, second.report.reportId)
        assertEquals(P6PairedReportWriteResult.ALREADY_IDENTICAL, second.persistence)
        assertEquals(1, setup.reports.readAll().size)
    }

    @Test fun mismatchedPreDrawSnapshotLineageRejectsWithoutWritingReport() {
        val setup = setup(sameSnapshot = false)
        val result = setup.execute.execute(RunStoredP6PairedComparisonRequest(
            setup.championId, listOf(setup.challengerId), setup.evaluatedAt
        ))
        assertTrue(result is P6PairedChampionChallengerPersistenceResult.REJECTED)
        assertTrue((result as P6PairedChampionChallengerPersistenceResult.REJECTED).reason.contains("snapshot"))
        assertTrue(setup.reports.readAll().isEmpty())
    }

    @Test fun emptyOrDuplicateChallengerFamilyIsRejected() {
        val setup = setup()
        val empty = setup.execute.execute(RunStoredP6PairedComparisonRequest(setup.championId, emptyList(), setup.evaluatedAt))
        val duplicate = setup.execute.execute(RunStoredP6PairedComparisonRequest(
            setup.championId, listOf(setup.challengerId, setup.challengerId), setup.evaluatedAt
        ))
        assertTrue(empty is P6PairedChampionChallengerPersistenceResult.REJECTED)
        assertTrue(duplicate is P6PairedChampionChallengerPersistenceResult.REJECTED)
        assertTrue(setup.reports.readAll().isEmpty())
    }
}
