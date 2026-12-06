package com.lotosi.app.domain

import java.time.Instant

data class ThreeDigitCandidateBankOosReportCandidateSummary(
    val methodId: String,
    val sampleCount: Int,
    val averageHitsPerTopTen: Double,
    val averageBaselineExpectedHits: Double,
    val meanBaselineDelta: Double,
    val statisticalStatus: String,
    val holmAdjustedPValue: Double?
)

data class ThreeDigitCandidateBankOosReportSummary(
    val reportId: String,
    val formatVersion: Int,
    val bankId: String,
    val productId: String,
    val drawSlot: String,
    val scope: String,
    val oosStartAt: Instant,
    val oosEndAt: Instant,
    val evaluationVersion: String,
    val targetDrawCount: Int,
    val candidateCount: Int,
    val familyWiseTestCount: Int,
    val certificationStatus: String,
    val results: List<ThreeDigitCandidateBankOosReportCandidateSummary>
)

data class ThreeDigitCandidateBankOosInvalidReportEntry(
    val storageKey: String,
    val reason: String
)

data class ThreeDigitCandidateBankOosReportInventory(
    val totalFileCount: Int,
    val validReportCount: Int,
    val invalidEntries: List<ThreeDigitCandidateBankOosInvalidReportEntry>,
    val reports: List<ThreeDigitCandidateBankOosReportSummary>
) {
    val invalidReportCount: Int get() = invalidEntries.size
}

/** Read-only inventory: no OOS rerun, report mutation or promotion. */
class ReadThreeDigitCandidateBankOosReportInventoryUseCase(
    private val reportStore: ThreeDigitCandidateBankOosReportStore
) {
    fun execute(): ThreeDigitCandidateBankOosReportInventory {
        val entries = reportStore.readAll()
        val invalid = mutableListOf<ThreeDigitCandidateBankOosInvalidReportEntry>()
        val reports = mutableListOf<ThreeDigitCandidateBankOosReportSummary>()
        entries.forEach { entry ->
            when (entry) {
                is ThreeDigitCandidateBankOosReportReadResult.Invalid ->
                    invalid += ThreeDigitCandidateBankOosInvalidReportEntry(entry.storageKey, entry.reason)
                is ThreeDigitCandidateBankOosReportReadResult.Valid -> {
                    val report = entry.report
                    val error = ThreeDigitCandidateBankOosReportCodec.validate(report)
                    if (error != null) {
                        invalid += ThreeDigitCandidateBankOosInvalidReportEntry(report.reportId, error)
                    } else {
                        reports += ThreeDigitCandidateBankOosReportSummary(
                            reportId = report.reportId,
                            formatVersion = report.formatVersion,
                            bankId = report.bankId,
                            productId = report.productId,
                            drawSlot = report.drawSlot,
                            scope = report.scope.name,
                            oosStartAt = report.oosStartAt,
                            oosEndAt = report.oosEndAt,
                            evaluationVersion = report.evaluationVersion,
                            targetDrawCount = report.targetDrawCount,
                            candidateCount = report.candidateCount,
                            familyWiseTestCount = report.familyWiseTestCount,
                            certificationStatus = report.certificationStatus,
                            results = report.results.map { result ->
                                ThreeDigitCandidateBankOosReportCandidateSummary(
                                    methodId = result.methodId,
                                    sampleCount = result.diagnostics.sampleCount,
                                    averageHitsPerTopTen = result.averageHitsPerTopTen,
                                    averageBaselineExpectedHits = result.averageBaselineExpectedHits,
                                    meanBaselineDelta = result.meanBaselineDelta,
                                    statisticalStatus = result.diagnostics.status.name,
                                    holmAdjustedPValue = result.holmAdjustedPValue
                                )
                            }
                        )
                    }
                }
            }
        }
        return ThreeDigitCandidateBankOosReportInventory(
            totalFileCount = entries.size,
            validReportCount = reports.size,
            invalidEntries = invalid.sortedBy { it.storageKey },
            reports = reports.sortedWith(
                compareByDescending<ThreeDigitCandidateBankOosReportSummary> { it.oosEndAt }
                    .thenBy { it.reportId }
            )
        )
    }
}
