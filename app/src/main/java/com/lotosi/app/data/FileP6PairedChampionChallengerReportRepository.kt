package com.lotosi.app.data

import com.lotosi.app.domain.P6PairedChampionChallengerReport
import com.lotosi.app.domain.P6PairedChampionChallengerReportCodec
import com.lotosi.app.domain.P6PairedChampionChallengerReportStore
import com.lotosi.app.domain.P6PairedReportReadResult
import com.lotosi.app.domain.P6PairedReportWriteResult
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Append-only P6 aggregate report journal keyed by the canonical report SHA-256. */
class FileP6PairedChampionChallengerReportRepository(
    private val directory: File
) : P6PairedChampionChallengerReportStore {

    override fun append(report: P6PairedChampionChallengerReport): P6PairedReportWriteResult =
        synchronized(WRITE_LOCK) {
            appendLocked(report)
        }

    private fun appendLocked(report: P6PairedChampionChallengerReport): P6PairedReportWriteResult {
        val bytes = runCatching { P6PairedChampionChallengerReportCodec.encode(report) }.getOrElse {
            return P6PairedReportWriteResult.REJECTED(it.message ?: "P6 paired report encoding failed.")
        }
        if (!directory.exists() && !directory.mkdirs()) {
            return P6PairedReportWriteResult.REJECTED("Cannot create P6 paired report directory.")
        }
        val existingEntries = readAll()
        if (existingEntries.any { it is P6PairedReportReadResult.Invalid }) {
            return P6PairedReportWriteResult.REJECTED(
                "P6 paired report journal contains corrupt entries; refusing append."
            )
        }

        val semanticDuplicate = existingEntries
            .filterIsInstance<P6PairedReportReadResult.Valid>()
            .map { it.report }
            .firstOrNull { existing -> sameComparisonIdentity(existing, report) }
        if (semanticDuplicate != null) {
            return if (semanticDuplicate.reportId == report.reportId &&
                P6PairedChampionChallengerReportCodec.encode(semanticDuplicate).contentEquals(bytes)
            ) {
                P6PairedReportWriteResult.ALREADY_IDENTICAL
            } else {
                P6PairedReportWriteResult.REJECTED(
                    "This Champion/Challenger family, policy and OOS target set already has a different immutable report."
                )
            }
        }

        val destination = fileFor(report.reportId)
        if (destination.exists()) {
            val existing = read(report.reportId)
                ?: return P6PairedReportWriteResult.REJECTED("Existing P6 paired report is corrupt; refusing overwrite.")
            return if (P6PairedChampionChallengerReportCodec.encode(existing).contentEquals(bytes)) {
                P6PairedReportWriteResult.ALREADY_IDENTICAL
            } else {
                P6PairedReportWriteResult.REJECTED("P6 paired report content-address collision.")
            }
        }

        val temporary = File(directory, "." + report.reportId + "." + System.nanoTime() + ".tmp")
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.flush()
                output.fd.sync()
            }
            try {
                Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: java.nio.file.FileAlreadyExistsException) {
                val existing = read(report.reportId)
                return if (existing != null &&
                    P6PairedChampionChallengerReportCodec.encode(existing).contentEquals(bytes)
                ) P6PairedReportWriteResult.ALREADY_IDENTICAL
                else P6PairedReportWriteResult.REJECTED("Concurrent P6 paired report write conflict.")
            }
        } catch (error: Exception) {
            return P6PairedReportWriteResult.REJECTED(
                error.message ?: "P6 paired report persistence failed."
            )
        } finally {
            if (temporary.exists()) temporary.delete()
        }

        val persisted = read(report.reportId)
            ?: return P6PairedReportWriteResult.REJECTED("P6 paired report failed immutable read-back.")
        return if (P6PairedChampionChallengerReportCodec.encode(persisted).contentEquals(bytes)) {
            P6PairedReportWriteResult.INSERTED
        } else {
            P6PairedReportWriteResult.REJECTED("P6 paired report read-back differs from requested bytes.")
        }
    }

    override fun read(reportId: String): P6PairedChampionChallengerReport? {
        if (!reportId.matches(SHA256)) return null
        val file = fileFor(reportId)
        if (!file.isFile ||
            file.length() !in 1..P6PairedChampionChallengerReportCodec.MAX_REPORT_BYTES.toLong()
        ) return null
        return runCatching {
            P6PairedChampionChallengerReportCodec.decode(file.readBytes())
                .takeIf { it.reportId == reportId }
        }.getOrNull()
    }

    override fun readAll(): List<P6PairedReportReadResult> {
        if (!directory.isDirectory) return emptyList()
        return directory.listFiles { file -> file.isFile && file.name.endsWith(SUFFIX) }
            .orEmpty()
            .sortedBy { it.name }
            .map { file ->
                val id = file.name.removeSuffix(SUFFIX)
                val report = read(id)
                if (report != null) P6PairedReportReadResult.Valid(report)
                else P6PairedReportReadResult.Invalid(
                    id,
                    "P6 paired report is corrupt, oversized or failed content-address validation."
                )
            }
    }

    private fun sameComparisonIdentity(
        left: P6PairedChampionChallengerReport,
        right: P6PairedChampionChallengerReport
    ): Boolean =
        left.productId == right.productId &&
            left.drawSlot == right.drawSlot &&
            left.championTrackId == right.championTrackId &&
            left.scorePolicyVersion == right.scorePolicyVersion &&
            left.evaluationVersion == right.evaluationVersion &&
            left.trainingFreezeAt == right.trainingFreezeAt &&
            left.oosStartAt == right.oosStartAt &&
            left.oosEndAt == right.oosEndAt &&
            left.results.map { it.challengerTrackId }.sorted() ==
                right.results.map { it.challengerTrackId }.sorted() &&
            left.results.firstOrNull()?.perDrawScores?.map { it.targetDrawId to it.targetDrawAt } ==
                right.results.firstOrNull()?.perDrawScores?.map { it.targetDrawId to it.targetDrawAt }

    private fun fileFor(reportId: String) = File(directory, reportId + SUFFIX)

    private companion object {
        val SHA256 = Regex("[a-f0-9]{64}")
        const val SUFFIX = ".p6-paired-report"
        val WRITE_LOCK = Any()
    }
}
