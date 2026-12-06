package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ThreeDigitCandidateBankOosReportInventoryTest {
    private val zone = ZoneId.of(ThreeDigitTargetSessionKeyCodec.ZONE_ID)

    @Test
    fun inventoryValidatesAndSummarizesSavedSessionReportAndCorruptEntry() {
        val report = validSessionReport()
        assertEquals(null, ThreeDigitCandidateBankOosReportCodec.validate(report))
        val store = FakeStore(
            listOf(
                ThreeDigitCandidateBankOosReportReadResult.Valid(report),
                ThreeDigitCandidateBankOosReportReadResult.Invalid("broken-report", "digest mismatch")
            )
        )

        val inventory = ReadThreeDigitCandidateBankOosReportInventoryUseCase(store).execute()

        assertEquals(2, inventory.totalFileCount)
        assertEquals(1, inventory.validReportCount)
        assertEquals(1, inventory.invalidReportCount)
        val summary = inventory.reports.single()
        assertEquals(report.reportId, summary.reportId)
        assertEquals(2, summary.formatVersion)
        assertEquals("MAX_3D", summary.productId)
        assertEquals("EVENING", summary.drawSlot)
        assertEquals("SPECIAL_ONLY", summary.scope)
        assertEquals(1, summary.targetDrawCount)
        assertEquals(4, summary.candidateCount)
        assertEquals("g3-top10-special_only-inventory-v1", summary.evaluationVersion)
        assertEquals(4, summary.results.size)
        assertEquals("ALL_HISTORY", summary.results.first().methodId)
        assertEquals("INSUFFICIENT_SAMPLE", summary.results.first().statisticalStatus)
        assertEquals("broken-report", inventory.invalidEntries.single().storageKey)
    }

    @Test
    fun inventoryReturnsAnExplicitEmptyJournalWithoutInventingReports() {
        val inventory = ReadThreeDigitCandidateBankOosReportInventoryUseCase(FakeStore(emptyList()))
            .execute()

        assertEquals(0, inventory.totalFileCount)
        assertEquals(0, inventory.validReportCount)
        assertEquals(0, inventory.invalidReportCount)
        assertTrue(inventory.reports.isEmpty())
        assertTrue(inventory.invalidEntries.isEmpty())
    }

    private fun validSessionReport(): ThreeDigitCandidateBankOosReport {
        val product = LotteryProduct.MAX_3D
        val date = generateSequence(LocalDate.of(2026, 12, 7)) { it.plusDays(1) }
            .first { product.isScheduled(it.dayOfWeek, "EVENING") }
        val key = ThreeDigitTargetSessionKeyCodec.create(product.productId, date, "EVENING")
        val window = ThreeDigitTargetSessionKeyCodec.window(key)
        val actualAt = window.windowStartAt.plusSeconds(15 * 60)
        val oosStart = date.atStartOfDay(zone).toInstant()
        val oosEnd = date.plusDays(1).atStartOfDay(zone).toInstant().minusMillis(1)
        val baseline = 0.01 // Hypergeometric E[X] = 10 * 1 / 1000.
        val methodIds = listOf("ALL_HISTORY", "RECENT_100", "BLEND_60_40", "ADAPTIVE")
        val results = methodIds.mapIndexed { index, methodId ->
            val hits = if (index == 0 || index == 3) 1 else 0
            val delta = hits.toDouble() - baseline
            val diagnostic = P6OosStatisticalDiagnosticsCalculator.calculate(
                perDrawBaselineDeltas = listOf(delta),
                deterministicSeed = index.toLong() + 1L,
                bootstrapIterations = 10_000
            )
            ThreeDigitCandidateBankCandidateResult(
                candidateId = sha("candidate-$index"),
                methodId = methodId,
                targetDrawCount = 1,
                averageHitsPerTopTen = hits.toDouble(),
                averageBaselineExpectedHits = baseline,
                meanBaselineDelta = delta,
                perDrawScores = listOf(
                    ThreeDigitCandidateBankDrawScore(
                        targetDrawId = "actual-$date",
                        targetDrawAt = actualAt,
                        inputSnapshotId = sha("snapshot"),
                        historyFingerprint = sha("history"),
                        actualCodeCount = 1,
                        candidateHits = hits,
                        baselineExpectedHits = baseline,
                        candidateMinusBaselineHits = delta
                    )
                ),
                diagnostics = diagnostic,
                holmAdjustedPValue = null
            )
        }
        val draft = ThreeDigitCandidateBankOosReport(
            reportId = "",
            bankId = sha("candidate-bank"),
            productId = product.productId,
            poolId = requireNotNull(LotteryDataPool.forProduct(product.productId)).poolId,
            drawSlot = "EVENING",
            scope = ThreeDigitTopTenForecastScope.SPECIAL_ONLY,
            trainingFreezeAt = window.windowStartAt.minusSeconds(60),
            oosStartAt = oosStart,
            oosEndAt = oosEnd,
            evaluationVersion = "g3-top10-special_only-inventory-v1",
            candidateCount = 4,
            familyWiseTestCount = 0,
            targetDrawCount = 1,
            targets = listOf(
                ThreeDigitCandidateBankOosTargetReference(
                    targetDrawId = "actual-$date",
                    targetDrawAt = actualAt,
                    forecastRunId = "g3.MAX_3D.SPECIAL_ONLY.inventory",
                    forecastReceiptSha256 = sha("forecast"),
                    evaluationId = sha("evaluation"),
                    inputSnapshotId = sha("snapshot"),
                    historyFingerprint = sha("history"),
                    actualEvidenceSha256BySource = mapOf(
                        "XSKT_COM_VN" to sha("xskt"),
                        "MINH_CHINH" to sha("minh-chinh")
                    ),
                    targetSessionKey = key
                )
            ),
            results = results,
            certificationStatus = "DESCRIPTIVE_ONLY_NOT_PROMOTION_CERTIFIED",
            formatVersion = 2
        )
        return ThreeDigitCandidateBankOosReportCodec.withIdentity(draft)
    }

    private fun sha(value: String): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private class FakeStore(
        private val entries: List<ThreeDigitCandidateBankOosReportReadResult>
    ) : ThreeDigitCandidateBankOosReportStore {
        override fun append(
            report: ThreeDigitCandidateBankOosReport
        ): ThreeDigitCandidateBankOosReportWriteResult =
            ThreeDigitCandidateBankOosReportWriteResult.REJECTED("read-only fixture")
        override fun read(reportId: String): ThreeDigitCandidateBankOosReport? = null
        override fun readAll(): List<ThreeDigitCandidateBankOosReportReadResult> = entries
    }
}
