package com.lotosi.app.data

import com.lotosi.app.domain.ForecastCandidate
import com.lotosi.app.domain.ForecastReceiptCodec
import com.lotosi.app.domain.ForecastReceiptRequest
import com.lotosi.app.domain.ForecastReceiptWriteResult
import com.lotosi.app.domain.LotteryResultPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.time.LocalDate

class ForecastReceiptRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun sha(value: String) = java.security.MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun request() = ForecastReceiptRequest(
        forecastRunId = "mega-run-20261205-001",
        forecastCreatedAt = Instant.parse("2026-12-05T12:00:00Z"),
        productId = "MEGA_6_45",
        drawSlot = "EVENING",
        targetDrawDate = LocalDate.of(2026, 12, 6),
        targetDrawId = null,
        targetDrawAt = Instant.parse("2026-12-06T11:00:00Z"),
        inputCutoffAt = Instant.parse("2026-12-05T11:30:00Z"),
        inputSnapshotId = sha("snapshot"),
        historyFingerprint = sha("history"),
        featureArtifactId = null,
        featureSchemaId = null,
        predictorId = "external-predictor",
        predictorVersion = "v1",
        modelVersion = "m1",
        scorePolicyVersion = "frozen-score-v1",
        ticketBudget = 2,
        candidates = listOf(
            ForecastCandidate(
                1,
                0.73,
                LotteryResultPayload.NumberDraw(
                    "MEGA_6_45",
                    listOf("1", "7", "13", "19", "25", "31")
                )
            ),
            ForecastCandidate(
                2,
                0.61,
                LotteryResultPayload.NumberDraw(
                    "MEGA_6_45",
                    listOf("2", "8", "14", "20", "26", "32")
                )
            )
        )
    )

    @Test
    fun receiptFreezesPreDrawCandidatesAndPersistsIdempotently() {
        val receipt = ForecastReceiptCodec.create(request())
        val directory = temporaryFolder.newFolder("forecast-receipts")
        val repository = FileForecastReceiptRepository(directory)

        assertEquals(ForecastReceiptWriteResult.INSERTED, repository.append(receipt))
        val readBack = repository.read(receipt.forecastRunId)
        assertEquals(receipt.receiptSha256, readBack?.receiptSha256)
        assertEquals(receipt.candidates, readBack?.candidates)
        assertEquals(
            ForecastReceiptWriteResult.ALREADY_IDENTICAL,
            repository.append(receipt)
        )
        assertEquals(1, repository.readAll().size)
    }

    @Test
    fun forecastReceiptRoundTripPreservesCandidatePayloadAndDigest() {
        val receipt = ForecastReceiptCodec.create(request())
        val decoded = ForecastReceiptCodec.decode(ForecastReceiptCodec.encode(receipt))
        assertEquals(receipt.receiptSha256, decoded.receiptSha256)
        assertEquals(receipt.candidates, decoded.candidates)
        assertEquals(null, ForecastReceiptCodec.validate(decoded))
    }

    @Test
    fun newForecastReceiptNormalizesDisplayedOfficialMãKỳToCanonicalDigits() {
        val receipt = ForecastReceiptCodec.create(
            request().copy(targetDrawId = "#01437")
        )

        assertEquals("01437", receipt.targetDrawId)
        assertEquals(
            "01437",
            ForecastReceiptCodec.decode(ForecastReceiptCodec.encode(receipt)).targetDrawId
        )
    }

    @Test
    fun receiptRejectsFutureLeakageAfterDrawAndTicketBudgetOverflow() {
        val futureInput = request().copy(
            inputCutoffAt = Instant.parse("2026-12-06T11:01:00Z")
        )
        assertTrue(runCatching { ForecastReceiptCodec.create(futureInput) }.isFailure)

        val overBudget = request().copy(ticketBudget = 1)
        assertTrue(runCatching { ForecastReceiptCodec.create(overBudget) }.isFailure)
    }

    @Test
    fun powerSixMainNumberForecastMayOmitJackpotTwoWithoutWeakeningActualValidation() {
        val power = request().copy(
            forecastRunId = "power-main-only-20261208-001",
            forecastCreatedAt = Instant.parse("2026-12-07T10:00:00Z"),
            productId = "POWER_6_55",
            drawSlot = "EVENING",
            targetDrawDate = LocalDate.of(2026, 12, 8),
            targetDrawAt = Instant.parse("2026-12-08T11:00:00Z"),
            inputCutoffAt = Instant.parse("2026-12-07T10:00:00Z"),
            predictorId = "six.shadow.online_logistic",
            predictorVersion = "online-logistic-v1",
            modelVersion = "g2-online-logistic-v1",
            scorePolicyVersion = "hot-cold-weighted-no-replacement-v1",
            ticketBudget = 1,
            candidates = listOf(
                ForecastCandidate(
                    1,
                    4.2,
                    LotteryResultPayload.NumberDraw(
                        "POWER_6_55",
                        listOf("2", "8", "14", "20", "26", "32"),
                        specialNumber = null
                    )
                )
            )
        )

        val receipt = ForecastReceiptCodec.create(power)
        val decoded = ForecastReceiptCodec.decode(ForecastReceiptCodec.encode(receipt))
        val candidate = decoded.candidates.single().payload as LotteryResultPayload.NumberDraw

        assertEquals(null, candidate.specialNumber)
        assertEquals(
            com.lotosi.app.domain.PayloadValidation.Valid,
            com.lotosi.app.domain.ForecastCandidatePayloadValidator.validate(candidate)
        )
        assertTrue(
            com.lotosi.app.domain.LotteryResultPayloadValidator.validate(candidate) is
                com.lotosi.app.domain.PayloadValidation.Invalid
        )
        assertEquals(
            ForecastReceiptWriteResult.INSERTED,
            FileForecastReceiptRepository(temporaryFolder.newFolder("power-main-only")).append(decoded)
        )
    }

    @Test
    fun lottoForecastReceiptRequiresExactlyOneBonusInRangeOneToTwelve() {
        val lottoBase = request().copy(
            forecastRunId = "lotto-five-main-bonus-20261208-001",
            forecastCreatedAt = Instant.parse("2026-12-08T05:00:00Z"),
            productId = "LOTTO_5_35",
            drawSlot = "DAY_13",
            targetDrawDate = LocalDate.of(2026, 12, 8),
            targetDrawId = "01055",
            targetDrawAt = Instant.parse("2026-12-08T06:00:00Z"),
            inputCutoffAt = Instant.parse("2026-12-08T04:55:00Z"),
            predictorId = "lotto-five-main-shadow",
            predictorVersion = "contract-v1",
            modelVersion = "ai-lotto-shadow-v1",
            scorePolicyVersion = "lotto-main-bonus-v1",
            ticketBudget = 1,
            candidates = listOf(
                ForecastCandidate(
                    1,
                    0.75,
                    LotteryResultPayload.NumberDraw(
                        "LOTTO_5_35",
                        listOf("1", "2", "3", "4", "5"),
                        specialNumber = null
                    )
                )
            )
        )

        assertTrue("A Lotto forecast must not omit Bonus.", runCatching {
            ForecastReceiptCodec.create(lottoBase)
        }.isFailure)

        val outOfRangeBonus = lottoBase.copy(
            forecastRunId = "lotto-five-main-bonus-out-of-range",
            candidates = listOf(
                lottoBase.candidates.single().copy(
                    payload = LotteryResultPayload.NumberDraw(
                        "LOTTO_5_35",
                        listOf("1", "2", "3", "4", "5"),
                        specialNumber = "13"
                    )
                )
            )
        )
        assertTrue("Lotto Bonus must be in 1..12.", runCatching {
            ForecastReceiptCodec.create(outOfRangeBonus)
        }.isFailure)

        val validBonus = lottoBase.copy(
            forecastRunId = "lotto-five-main-bonus-valid",
            candidates = listOf(
                lottoBase.candidates.single().copy(
                    payload = LotteryResultPayload.NumberDraw(
                        "LOTTO_5_35",
                        listOf("1", "2", "3", "4", "5"),
                        specialNumber = "12"
                    )
                )
            )
        )
        val receipt = ForecastReceiptCodec.create(validBonus)
        assertEquals(
            ForecastReceiptWriteResult.INSERTED,
            FileForecastReceiptRepository(temporaryFolder.newFolder("lotto-bonus-required"))
                .append(receipt)
        )
    }

    @Test
    fun receiptPreservesLeadingZeroThreeDigitTokens() {
        val threeD = request().copy(
            forecastRunId = "max3d-run-20261207-001",
            productId = "MAX_3D",
            drawSlot = "EVENING",
            targetDrawDate = LocalDate.of(2026, 12, 7),
            targetDrawAt = Instant.parse("2026-12-07T11:00:00Z"),
            candidates = listOf(
                ForecastCandidate(
                    1,
                    1.0,
                    LotteryResultPayload.ThreeDigitDraw(
                        "MAX_3D",
                        mapOf(
                            "SPECIAL" to listOf("007", "104"),
                            "FIRST" to listOf("011", "123", "234", "345"),
                            "SECOND" to listOf("001", "112", "223", "334", "445", "556"),
                            "THIRD" to listOf("000", "010", "101", "202", "303", "404", "505", "606")
                        )
                    )
                )
            ),
            ticketBudget = 1
        )
        val decoded = ForecastReceiptCodec.decode(
            ForecastReceiptCodec.encode(ForecastReceiptCodec.create(threeD))
        )
        val payload = decoded.candidates.single().payload as LotteryResultPayload.ThreeDigitDraw
        assertEquals("007", payload.prizeGroups.getValue("SPECIAL").first())
        assertEquals("000", payload.prizeGroups.getValue("THIRD").first())
    }

    @Test
    fun corruptForecastReceiptIsNotReadOrSilentlyOverwritten() {
        val receipt = ForecastReceiptCodec.create(request())
        val directory = temporaryFolder.newFolder("corrupt-forecast-receipts")
        val repository = FileForecastReceiptRepository(directory)
        assertEquals(ForecastReceiptWriteResult.INSERTED, repository.append(receipt))
        val file = directory.listFiles()!!.single()
        file.writeBytes(byteArrayOf(0, 1, 2, 3))
        assertNull(repository.read(receipt.forecastRunId))
        assertTrue(repository.append(receipt) is ForecastReceiptWriteResult.REJECTED)
    }
}
