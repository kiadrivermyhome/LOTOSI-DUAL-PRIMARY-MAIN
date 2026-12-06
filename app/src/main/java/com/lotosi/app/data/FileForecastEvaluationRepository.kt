package com.lotosi.app.data

import com.lotosi.app.domain.ForecastEvaluationCodec
import com.lotosi.app.domain.ForecastEvaluationReadResult
import com.lotosi.app.domain.ForecastEvaluationReceipt
import com.lotosi.app.domain.ForecastEvaluationStore
import com.lotosi.app.domain.ForecastEvaluationWriteResult
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Append-only, content-addressed evaluation journal.
 *
 * In addition to content identity, this repository enforces one semantic outcome
 * for each forecast run + exact actual draw identity + evaluation version.
 * Corrupt existing records fail the write closed because their target keys cannot
 * be trusted for duplicate detection.
 */
class FileForecastEvaluationRepository(
    private val directory: File
) : ForecastEvaluationStore {

    override fun append(receipt: ForecastEvaluationReceipt): ForecastEvaluationWriteResult =
        synchronized(JOURNAL_WRITE_LOCK) {
            appendLocked(receipt)
        }

    private fun appendLocked(receipt: ForecastEvaluationReceipt): ForecastEvaluationWriteResult {
        val bytes = runCatching { ForecastEvaluationCodec.encode(receipt) }.getOrElse {
            return ForecastEvaluationWriteResult.REJECTED(
                it.message ?: "Forecast evaluation encoding failed."
            )
        }
        if (!directory.exists() && !directory.mkdirs()) {
            return ForecastEvaluationWriteResult.REJECTED(
                "Cannot create forecast evaluation directory."
            )
        }

        val existingEntries = readAll()
        if (existingEntries.any { it is ForecastEvaluationReadResult.Invalid }) {
            return ForecastEvaluationWriteResult.REJECTED(
                "Evaluation journal contains corrupt records; refusing append because target uniqueness cannot be verified."
            )
        }

        val sameSemanticTarget = existingEntries
            .filterIsInstance<ForecastEvaluationReadResult.Valid>()
            .asSequence()
            .map { it.receipt }
            .firstOrNull {
                it.forecastRunId == receipt.forecastRunId &&
                    it.actualIdentity == receipt.actualIdentity &&
                    it.evaluationVersion == receipt.evaluationVersion
            }
        if (sameSemanticTarget != null) {
            return if (sameSemanticTarget.evaluationId == receipt.evaluationId) {
                ForecastEvaluationWriteResult.ALREADY_IDENTICAL
            } else {
                ForecastEvaluationWriteResult.REJECTED(
                    "This forecast run and exact target already have an evaluation for the same version; refusing a duplicate outcome."
                )
            }
        }

        val destination = fileFor(receipt.evaluationId)
        if (destination.exists()) {
            val existing = read(receipt.evaluationId)
                ?: return ForecastEvaluationWriteResult.REJECTED(
                    "Existing forecast evaluation is corrupt; refusing overwrite."
                )
            return if (existing.evaluationId == receipt.evaluationId) {
                ForecastEvaluationWriteResult.ALREADY_IDENTICAL
            } else {
                ForecastEvaluationWriteResult.REJECTED(
                    "Forecast evaluation identity collision."
                )
            }
        }

        val temporary = File(
            directory,
            "." + receipt.evaluationId + "." + System.nanoTime() + ".tmp"
        )
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.flush()
                output.fd.sync()
            }
            try {
                Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: java.nio.file.FileAlreadyExistsException) {
                val existing = read(receipt.evaluationId)
                return if (existing?.evaluationId == receipt.evaluationId) {
                    ForecastEvaluationWriteResult.ALREADY_IDENTICAL
                } else {
                    ForecastEvaluationWriteResult.REJECTED(
                        "Concurrent forecast evaluation identity conflict."
                    )
                }
            }
            val persisted = read(receipt.evaluationId)
                ?: return ForecastEvaluationWriteResult.REJECTED(
                    "Forecast evaluation failed read-back verification."
                )
            return if (persisted.evaluationId == receipt.evaluationId) {
                ForecastEvaluationWriteResult.INSERTED
            } else {
                ForecastEvaluationWriteResult.REJECTED(
                    "Persisted forecast evaluation differs from the requested receipt."
                )
            }
        } catch (error: Exception) {
            return ForecastEvaluationWriteResult.REJECTED(
                error.message ?: "Forecast evaluation persistence failed."
            )
        } finally {
            temporary.delete()
        }
    }

    override fun read(evaluationId: String): ForecastEvaluationReceipt? {
        if (!evaluationId.matches(SHA256_PATTERN)) return null
        val file = fileFor(evaluationId)
        if (!file.isFile ||
            file.length() !in 1..ForecastEvaluationCodec.MAX_EVALUATION_BYTES.toLong()
        ) return null
        return runCatching {
            val receipt = ForecastEvaluationCodec.decode(file.readBytes())
            require(receipt.evaluationId == evaluationId)
            receipt
        }.getOrNull()
    }

    override fun readAll(): List<ForecastEvaluationReadResult> {
        if (!directory.isDirectory) return emptyList()
        return directory.listFiles { file -> file.isFile && file.name.endsWith(SUFFIX) }
            .orEmpty()
            .sortedBy { it.name }
            .map { file ->
                val id = file.name.removeSuffix(SUFFIX)
                val receipt = read(id)
                if (receipt != null) ForecastEvaluationReadResult.Valid(receipt)
                else ForecastEvaluationReadResult.Invalid(
                    id,
                    "Forecast evaluation is corrupt, oversized or failed content-address verification."
                )
            }
    }

    private fun fileFor(id: String) = File(directory, id + SUFFIX)

    private companion object {
        val SHA256_PATTERN = Regex("[a-f0-9]{64}")
        const val SUFFIX = ".evaluation"

        // AppContainer owns one process-wide evaluation journal; serialize writes
        // even when tests or callers construct more than one repository instance.
        val JOURNAL_WRITE_LOCK = Any()
    }
}
