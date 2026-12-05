package com.lotosi.app.data

import com.lotosi.app.domain.ForecastReceipt
import com.lotosi.app.domain.ForecastReceiptCodec
import com.lotosi.app.domain.ForecastReceiptReadResult
import com.lotosi.app.domain.ForecastReceiptStore
import com.lotosi.app.domain.ForecastReceiptWriteResult
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Append-only forecast freeze journal. Storage keys do not expose caller IDs;
 * the receipt digest binds every candidate, rank, score, target and cutoff.
 */
class FileForecastReceiptRepository(
    private val directory: File
) : ForecastReceiptStore {

    override fun append(receipt: ForecastReceipt): ForecastReceiptWriteResult {
        val bytes = runCatching { ForecastReceiptCodec.encode(receipt) }.getOrElse {
            return ForecastReceiptWriteResult.REJECTED(
                it.message ?: "Forecast receipt encoding failed."
            )
        }
        if (bytes.size > ForecastReceiptCodec.MAX_RECEIPT_BYTES) {
            return ForecastReceiptWriteResult.REJECTED("Forecast receipt exceeds the storage limit.")
        }
        if (!directory.exists() && !directory.mkdirs()) {
            return ForecastReceiptWriteResult.REJECTED("Cannot create forecast receipt directory.")
        }

        val destination = fileFor(receipt.forecastRunId)
        if (destination.exists()) {
            val existing = read(receipt.forecastRunId)
                ?: return ForecastReceiptWriteResult.REJECTED(
                    "Existing forecast receipt is corrupt; refusing overwrite."
                )
            return if (existing.receiptSha256 == receipt.receiptSha256) {
                ForecastReceiptWriteResult.ALREADY_IDENTICAL
            } else {
                ForecastReceiptWriteResult.REJECTED(
                    "Forecast run ID already has a different immutable receipt."
                )
            }
        }

        val temporary = File(
            directory,
            "." + key(receipt.forecastRunId) + "." + System.nanoTime() + ".tmp"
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
                val existing = read(receipt.forecastRunId)
                return if (existing?.receiptSha256 == receipt.receiptSha256) {
                    ForecastReceiptWriteResult.ALREADY_IDENTICAL
                } else {
                    ForecastReceiptWriteResult.REJECTED("Concurrent forecast run-ID conflict.")
                }
            }
            val persisted = read(receipt.forecastRunId)
                ?: return ForecastReceiptWriteResult.REJECTED(
                    "Forecast receipt failed read-back verification."
                )
            return if (persisted.receiptSha256 == receipt.receiptSha256) {
                ForecastReceiptWriteResult.INSERTED
            } else {
                ForecastReceiptWriteResult.REJECTED(
                    "Persisted forecast receipt differs from the frozen request."
                )
            }
        } catch (error: Exception) {
            return ForecastReceiptWriteResult.REJECTED(
                error.message ?: "Forecast receipt persistence failed."
            )
        } finally {
            temporary.delete()
        }
    }

    override fun read(forecastRunId: String): ForecastReceipt? {
        if (forecastRunId.isBlank()) return null
        val file = fileFor(forecastRunId)
        if (!file.isFile ||
            file.length() !in 1..ForecastReceiptCodec.MAX_RECEIPT_BYTES.toLong()
        ) return null
        return runCatching {
            val bytes = file.readBytes()
            val receipt = ForecastReceiptCodec.decode(bytes)
            require(receipt.forecastRunId == forecastRunId)
            require(key(receipt.forecastRunId) == file.name.removeSuffix(SUFFIX))
            receipt
        }.getOrNull()
    }

    override fun readAll(): List<ForecastReceiptReadResult> {
        if (!directory.isDirectory) return emptyList()
        return directory.listFiles { file -> file.isFile && file.name.endsWith(SUFFIX) }
            .orEmpty()
            .sortedBy { it.name }
            .map { file ->
                val receipt = readByFile(file)
                if (receipt != null) {
                    ForecastReceiptReadResult.Valid(receipt)
                } else {
                    ForecastReceiptReadResult.Invalid(
                        file.name.removeSuffix(SUFFIX),
                        "Forecast receipt is corrupt, oversized, unsupported or failed digest verification."
                    )
                }
            }
    }

    private fun readByFile(file: File): ForecastReceipt? {
        if (!file.isFile ||
            file.length() !in 1..ForecastReceiptCodec.MAX_RECEIPT_BYTES.toLong()
        ) return null
        return runCatching {
            val receipt = ForecastReceiptCodec.decode(file.readBytes())
            require(file.name == fileFor(receipt.forecastRunId).name)
            receipt
        }.getOrNull()
    }

    private fun fileFor(runId: String) = File(directory, key(runId) + SUFFIX)

    private fun key(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val SUFFIX = ".forecast"
    }
}
