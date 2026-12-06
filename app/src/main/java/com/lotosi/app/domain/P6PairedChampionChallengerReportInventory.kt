package com.lotosi.app.domain

import java.time.Instant

data class P6PairedReportChallengerSummary(
    val challengerTrackId: String,
    val challengerPredictorId: String,
    val challengerPredictorVersion: String,
    val challengerModelVersion: String,
    val drawCount: Int,
    val ticketBudgetPerDraw: Int,
    val championAverageHitsPerTicket: Double,
    val challengerAverageHitsPerTicket: Double,
    val meanHitsDeltaPerTicket: Double,
    val statisticalStatus: String,
    val studentTLower95: Double?,
    val studentTUpper95: Double?,
    val holmAdjustedPValue: Double?
)

data class P6PairedReportSummary(
    val reportId: String,
    val formatVersion: Int,
    val productId: String,
    val drawSlot: String,
    val championTrackId: String,
    val championPredictorVersion: String,
    val championModelVersion: String,
    val scorePolicyVersion: String,
    val oosStartAt: Instant,
    val oosEndAt: Instant,
    val evaluatedAt: Instant?,
    val evaluationVersion: String,
    val challengerCount: Int,
    val familyWiseTestCount: Int,
    val targetDrawCount: Int,
    val certificationStatus: String,
    val results: List<P6PairedReportChallengerSummary>
)

data class P6PairedInvalidReportEntry(
    val storageKey: String,
    val reason: String
)

data class P6PairedReportInventory(
    val totalFileCount: Int,
    val validReportCount: Int,
    val invalidEntries: List<P6PairedInvalidReportEntry>,
    val reports: List<P6PairedReportSummary>
) {
    val invalidReportCount: Int get() = invalidEntries.size
}

/** Read-only inventory: no comparison, Champion selection or journal mutation. */
class ReadP6PairedReportInventoryUseCase(
    private val reportStore: P6PairedChampionChallengerReportStore
) {
    fun execute(): P6PairedReportInventory {
        val entries = reportStore.readAll()
        val invalid = mutableListOf<P6PairedInvalidReportEntry>()
        val reports = mutableListOf<P6PairedReportSummary>()

        entries.forEach { entry ->
            when (entry) {
                is P6PairedReportReadResult.Invalid ->
                    invalid += P6PairedInvalidReportEntry(entry.storageKey, entry.reason)
                is P6PairedReportReadResult.Valid -> {
                    val report = entry.report
                    val error = P6PairedChampionChallengerReportCodec.validate(report)
                    if (error != null) {
                        invalid += P6PairedInvalidReportEntry(report.reportId, error)
                    } else {
                        reports += P6PairedReportSummary(
                            reportId = report.reportId,
                            formatVersion = report.formatVersion,
                            productId = report.productId,
                            drawSlot = report.drawSlot,
                            championTrackId = report.championTrackId,
                            championPredictorVersion = report.championPredictorVersion,
                            championModelVersion = report.championModelVersion,
                            scorePolicyVersion = report.scorePolicyVersion,
                            oosStartAt = report.oosStartAt,
                            oosEndAt = report.oosEndAt,
                            evaluatedAt = report.evaluatedAt,
                            evaluationVersion = report.evaluationVersion,
                            challengerCount = report.challengerCount,
                            familyWiseTestCount = report.familyWiseTestCount,
                            targetDrawCount = report.results.firstOrNull()?.drawCount ?: 0,
                            certificationStatus = report.certificationStatus,
                            results = report.results.map { result ->
                                P6PairedReportChallengerSummary(
                                    challengerTrackId = result.challengerTrackId,
                                    challengerPredictorId = result.challengerPredictorId,
                                    challengerPredictorVersion = result.challengerPredictorVersion,
                                    challengerModelVersion = result.challengerModelVersion,
                                    drawCount = result.drawCount,
                                    ticketBudgetPerDraw = result.ticketBudgetPerDraw,
                                    championAverageHitsPerTicket = result.championAverageHitsPerTicket,
                                    challengerAverageHitsPerTicket = result.challengerAverageHitsPerTicket,
                                    meanHitsDeltaPerTicket = result.meanHitsDeltaPerTicket,
                                    statisticalStatus = result.diagnostics.status.name,
                                    studentTLower95 = result.studentTAudit?.lowerBound,
                                    studentTUpper95 = result.studentTAudit?.upperBound,
                                    holmAdjustedPValue = result.holmAdjustedPValue
                                )
                            }
                        )
                    }
                }
            }
        }

        return P6PairedReportInventory(
            totalFileCount = entries.size,
            validReportCount = reports.size,
            invalidEntries = invalid.sortedBy { it.storageKey },
            reports = reports.sortedWith(
                compareByDescending<P6PairedReportSummary> { it.evaluatedAt ?: it.oosEndAt }
                    .thenBy { it.reportId }
            )
        )
    }
}
