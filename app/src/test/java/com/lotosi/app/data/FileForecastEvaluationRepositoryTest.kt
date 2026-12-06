package com.lotosi.app.data

import com.lotosi.app.domain.DrawIdentity
import com.lotosi.app.domain.ForecastEvaluationCodec
import com.lotosi.app.domain.ForecastEvaluationReceipt
import com.lotosi.app.domain.ForecastEvaluationWriteResult
import com.lotosi.app.domain.ForecastTicketEvaluation
import com.lotosi.app.domain.LotteryResultPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant

class FileForecastEvaluationRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun sha(value: String) = java.security.MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private val target = DrawIdentity(
        productId = "MEGA_6_45",
        drawId = "mega-target-20261206-001",
        drawAt = Instant.parse("2026-12-06T11:00:00Z"),
        drawSlot = "EVENING"
    )

    private fun evaluation(
        evaluationVersion: String = "evaluation-v1",
        evaluatedAt: Instant = Instant.parse("2026-12-06T13:00:00Z"),
        actualIdentity: DrawIdentity = target
    ): ForecastEvaluationReceipt = ForecastEvaluationCodec.withIdentity(
        ForecastEvaluationReceipt(
            evaluationId = "",
            forecastRunId = "forecast-run-20261205-001",
            forecastReceiptSha256 = sha("frozen-forecast-receipt"),
            actualIdentity = actualIdentity,
            actualPayload = LotteryResultPayload.NumberDraw(
                productId = "MEGA_6_45",
                mainNumbers = listOf("1", "7", "13", "19", "25", "31")
            ),
            actualEvidenceSha256BySource = mapOf(
                "XSKT_COM_VN" to sha("xskt-evidence"),
                "MINH_CHINH" to sha("minh-chinh-evidence")
            ),
            evaluationVersion = evaluationVersion,
            evaluatedAt = evaluatedAt,
            tickets = listOf(
                ForecastTicketEvaluation(
                    rank = 1,
                    mainHitCount = 2,
                    mainHitRate = 2.0 / 6.0,
                    exactMainMatch = false,
                    matchedMainNumbers = listOf("1", "7"),
                    falsePositiveMainNumbers = listOf("2", "8", "14", "20"),
                    missedMainNumbers = listOf("13", "19", "25", "31"),
                    specialMatched = null,
                    matchedThreeDigitByPrizeGroup = emptyMap(),
                    falsePositiveThreeDigitByPrizeGroup = emptyMap(),
                    missedThreeDigitByPrizeGroup = emptyMap()
                )
            ),
            baseline = null
        )
    )

    @Test
    fun oneForecastTargetAndEvaluationVersionCanHaveOnlyOneOutcome() {
        val repository = FileForecastEvaluationRepository(
            temporaryFolder.newFolder("single-semantic-outcome")
        )
        val original = evaluation()

        assertEquals(ForecastEvaluationWriteResult.INSERTED, repository.append(original))
        assertEquals(
            ForecastEvaluationWriteResult.ALREADY_IDENTICAL,
            repository.append(original)
        )

        // evaluatedAt is part of the content hash, but not a new semantic outcome.
        val replayedAtDifferentTime = evaluation(
            evaluatedAt = Instant.parse("2026-12-06T14:00:00Z")
        )
        assertTrue(repository.append(replayedAtDifferentTime) is ForecastEvaluationWriteResult.REJECTED)
        assertEquals(1, repository.readAll().size)
        assertEquals(original.evaluationId, repository.read(original.evaluationId)?.evaluationId)
    }

    @Test
    fun evaluationVersionAndExactTargetIdentityDefineSeparateOutcomes() {
        val repository = FileForecastEvaluationRepository(
            temporaryFolder.newFolder("separate-evaluation-scopes")
        )

        assertEquals(
            ForecastEvaluationWriteResult.INSERTED,
            repository.append(evaluation(evaluationVersion = "evaluation-v1"))
        )
        assertEquals(
            ForecastEvaluationWriteResult.INSERTED,
            repository.append(evaluation(evaluationVersion = "evaluation-v2"))
        )
        assertEquals(
            ForecastEvaluationWriteResult.INSERTED,
            repository.append(
                evaluation(
                    actualIdentity = target.copy(
                        drawId = "mega-target-20261209-001",
                        drawAt = Instant.parse("2026-12-09T11:00:00Z")
                    )
                )
            )
        )
        assertEquals(3, repository.readAll().size)
    }

    @Test
    fun corruptExistingJournalBlocksAppendUntilIntegrityIsRestored() {
        val directory = temporaryFolder.newFolder("corrupt-evaluation-journal")
        val repository = FileForecastEvaluationRepository(directory)
        val first = evaluation()
        assertEquals(ForecastEvaluationWriteResult.INSERTED, repository.append(first))

        directory.listFiles()!!.single().writeBytes(byteArrayOf(0, 1, 2, 3))
        val differentTarget = evaluation(
            actualIdentity = target.copy(
                drawId = "mega-target-20261209-001",
                drawAt = Instant.parse("2026-12-09T11:00:00Z")
            )
        )

        assertTrue(repository.append(differentTarget) is ForecastEvaluationWriteResult.REJECTED)
        assertTrue(repository.readAll().single() is com.lotosi.app.domain.ForecastEvaluationReadResult.Invalid)
    }
}
