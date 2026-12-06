package com.lotosi.app.data

import com.lotosi.app.domain.ThreeDigitCandidateBankOosReport
import com.lotosi.app.domain.ThreeDigitCandidateBankOosReportCodec
import com.lotosi.app.domain.ThreeDigitCandidateBankOosReportReadResult
import com.lotosi.app.domain.ThreeDigitCandidateBankOosReportStore
import com.lotosi.app.domain.ThreeDigitCandidateBankOosReportWriteResult
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Append-only report journal keyed by immutable report content SHA-256. */
class FileThreeDigitCandidateBankOosReportRepository(
    private val directory: File
) : ThreeDigitCandidateBankOosReportStore {

    override fun append(
        report: ThreeDigitCandidateBankOosReport
    ): ThreeDigitCandidateBankOosReportWriteResult = synchronized(REPORT_WRITE_LOCK) {
        appendLocked(report)
    }

    private fun appendLocked(
        report: ThreeDigitCandidateBankOosReport
    ): ThreeDigitCandidateBankOosReportWriteResult {
        val bytes = runCatching { ThreeDigitCandidateBankOosReportCodec.encode(report) }.getOrElse {
            return ThreeDigitCandidateBankOosReportWriteResult.REJECTED(
                it.message ?: "Candidate OOS report encoding failed."
            )
        }
        if (!directory.exists() && !directory.mkdirs()) {
            return ThreeDigitCandidateBankOosReportWriteResult.REJECTED(
                "Cannot create Candidate OOS report directory."
            )
        }
        val existingEntries = readAll()
        if (existingEntries.any { it is ThreeDigitCandidateBankOosReportReadResult.Invalid }) {
            return ThreeDigitCandidateBankOosReportWriteResult.REJECTED(
                "Candidate OOS report journal contains corrupt records; refusing append."
            )
        }

        val sameSemanticReport = existingEntries
            .filterIsInstance<ThreeDigitCandidateBankOosReportReadResult.Valid>()
            .map { it.report }
            .firstOrNull { existing ->
                existing.bankId == report.bankId &&
                    existing.scope == report.scope &&
                    existing.evaluationVersion == report.evaluationVersion &&
                    existing.targets.map { it.evaluationId } == report.targets.map { it.evaluationId }
            }
        if (sameSemanticReport != null) {
            return if (sameSemanticReport.reportId == report.reportId &&
                ThreeDigitCandidateBankOosReportCodec.encode(sameSemanticReport).contentEquals(bytes)
            ) {
                ThreeDigitCandidateBankOosReportWriteResult.ALREADY_IDENTICAL
            } else {
                ThreeDigitCandidateBankOosReportWriteResult.REJECTED(
                    "This Candidate Bank/scope/evaluation version/target family already has a different immutable OOS report."
                )
            }
        }

        val destination = fileFor(report.reportId)
        if (destination.exists()) {
            val existing = read(report.reportId)
                ?: return ThreeDigitCandidateBankOosReportWriteResult.REJECTED(
                    "Existing Candidate OOS report is corrupt; refusing overwrite."
                )
            return if (ThreeDigitCandidateBankOosReportCodec.encode(existing).contentEquals(bytes)) {
                ThreeDigitCandidateBankOosReportWriteResult.ALREADY_IDENTICAL
            } else {
                ThreeDigitCandidateBankOosReportWriteResult.REJECTED(
                    "Candidate OOS report content-address collision."
                )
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
                Files.move(
                    temporary.toPath(),
                    destination.toPath(),
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: java.nio.file.FileAlreadyExistsException) {
                val existing = read(report.reportId)
                return if (existing != null &&
                    ThreeDigitCandidateBankOosReportCodec.encode(existing).contentEquals(bytes)
                ) {
                    ThreeDigitCandidateBankOosReportWriteResult.ALREADY_IDENTICAL
                } else {
                    ThreeDigitCandidateBankOosReportWriteResult.REJECTED(
                        "Concurrent Candidate OOS report write conflict."
                    )
                }
            }
        } catch (error: Exception) {
            return ThreeDigitCandidateBankOosReportWriteResult.REJECTED(
                error.message ?: "Candidate OOS report persistence failed."
            )
        } finally {
            if (temporary.exists()) temporary.delete()
        }

        val persisted = read(report.reportId)
            ?: return ThreeDigitCandidateBankOosReportWriteResult.REJECTED(
                "Committed Candidate OOS report failed immutable read-back."
            )
        return if (ThreeDigitCandidateBankOosReportCodec.encode(persisted).contentEquals(bytes)) {
            ThreeDigitCandidateBankOosReportWriteResult.INSERTED
        } else {
            ThreeDigitCandidateBankOosReportWriteResult.REJECTED(
                "Committed Candidate OOS report differs from requested content."
            )
        }
    }

    override fun read(reportId: String): ThreeDigitCandidateBankOosReport? {
        if (!reportId.matches(SHA256)) return null
        val file = fileFor(reportId)
        if (!file.isFile || file.length() !in 1..ThreeDigitCandidateBankOosReportCodec.MAX_REPORT_BYTES.toLong()) {
            return null
        }
        return runCatching {
            ThreeDigitCandidateBankOosReportCodec.decode(file.readBytes())
                .takeIf { it.reportId == reportId }
        }.getOrNull()
    }

    override fun readAll(): List<ThreeDigitCandidateBankOosReportReadResult> {
        if (!directory.isDirectory) return emptyList()
        return directory.listFiles { file -> file.isFile && file.name.endsWith(SUFFIX) }
            .orEmpty()
            .sortedBy { it.name }
            .map { file ->
                val id = file.name.removeSuffix(SUFFIX)
                val report = read(id)
                if (report != null) ThreeDigitCandidateBankOosReportReadResult.Valid(report)
                else ThreeDigitCandidateBankOosReportReadResult.Invalid(
                    id,
                    "Candidate OOS report is corrupt, oversized or failed content-address verification."
                )
            }
    }

    private fun fileFor(reportId: String) = File(directory, reportId + SUFFIX)

    private companion object {
        val SHA256 = Regex("[a-f0-9]{64}")
        const val SUFFIX = ".oos-report"
        val REPORT_WRITE_LOCK = Any()
    }
}
