package com.lotosi.app.data

import com.lotosi.app.domain.ThreeDigitTopTenForecastReadResult
import com.lotosi.app.domain.ThreeDigitTopTenForecastReceipt
import com.lotosi.app.domain.ThreeDigitTopTenForecastReceiptCodec
import com.lotosi.app.domain.ThreeDigitTopTenForecastStore
import com.lotosi.app.domain.ThreeDigitTopTenForecastWriteResult
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Append-only G3 pre-draw receipt storage. One immutable file per namespaced
 * forecastRunId; Evaluation outcomes remain in FileForecastEvaluationRepository.
 */
class FileThreeDigitTopTenForecastRepository(
    private val directory: File
) : ThreeDigitTopTenForecastStore {

    override fun append(
        receipt: ThreeDigitTopTenForecastReceipt
    ): ThreeDigitTopTenForecastWriteResult = synchronized(WRITE_LOCK) {
        val bytes = runCatching { ThreeDigitTopTenForecastReceiptCodec.encode(receipt) }
            .getOrElse {
                return@synchronized ThreeDigitTopTenForecastWriteResult.REJECTED(
                    it.message ?: "G3 forecast receipt encoding failed."
                )
            }
        if (bytes.size > ThreeDigitTopTenForecastReceiptCodec.MAX_RECEIPT_BYTES) {
            return@synchronized ThreeDigitTopTenForecastWriteResult.REJECTED(
                "G3 forecast receipt exceeds the storage limit."
            )
        }
        if (!directory.exists() && !directory.mkdirs()) {
            return@synchronized ThreeDigitTopTenForecastWriteResult.REJECTED(
                "Cannot create G3 forecast receipt directory."
            )
        }

        val destination = fileFor(receipt.forecastRunId)
        if (destination.exists()) {
            val existing = read(receipt.forecastRunId)
                ?: return@synchronized ThreeDigitTopTenForecastWriteResult.REJECTED(
                    "Existing G3 forecast receipt is corrupt; refusing overwrite."
                )
            return@synchronized if (existing.receiptSha256 == receipt.receiptSha256) {
                ThreeDigitTopTenForecastWriteResult.ALREADY_IDENTICAL
            } else {
                ThreeDigitTopTenForecastWriteResult.REJECTED(
                    "G3 forecast run ID already has a different immutable receipt."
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
                return@synchronized if (existing?.receiptSha256 == receipt.receiptSha256) {
                    ThreeDigitTopTenForecastWriteResult.ALREADY_IDENTICAL
                } else {
                    ThreeDigitTopTenForecastWriteResult.REJECTED(
                        "Concurrent G3 forecast run-ID conflict."
                    )
                }
            }

            val persisted = read(receipt.forecastRunId)
                ?: return@synchronized ThreeDigitTopTenForecastWriteResult.REJECTED(
                    "G3 forecast receipt failed read-back verification."
                )
            if (persisted.receiptSha256 == receipt.receiptSha256) {
                ThreeDigitTopTenForecastWriteResult.INSERTED
            } else {
                ThreeDigitTopTenForecastWriteResult.REJECTED(
                    "Persisted G3 forecast receipt differs from the frozen receipt."
                )
            }
        } catch (error: Exception) {
            ThreeDigitTopTenForecastWriteResult.REJECTED(
                error.message ?: "G3 forecast receipt persistence failed."
            )
        } finally {
            temporary.delete()
        }
    }

    override fun read(forecastRunId: String): ThreeDigitTopTenForecastReceipt? {
        if (forecastRunId.isBlank()) return null
        val file = fileFor(forecastRunId)
        if (!file.isFile ||
            file.length() !in 1..ThreeDigitTopTenForecastReceiptCodec.MAX_RECEIPT_BYTES.toLong()
        ) return null
        return runCatching {
            val receipt = ThreeDigitTopTenForecastReceiptCodec.decode(file.readBytes())
            require(receipt.forecastRunId == forecastRunId)
            require(file.name == fileFor(receipt.forecastRunId).name)
            receipt
        }.getOrNull()
    }

    override fun readAll(): List<ThreeDigitTopTenForecastReadResult> {
        if (!directory.isDirectory) return emptyList()
        return directory.listFiles { file -> file.isFile && file.name.endsWith(SUFFIX) }
            .orEmpty()
            .sortedBy { it.name }
            .map { file ->
                val receipt = readByFile(file)
                if (receipt != null) {
                    ThreeDigitTopTenForecastReadResult.Valid(receipt)
                } else {
                    ThreeDigitTopTenForecastReadResult.Invalid(
                        file.name.removeSuffix(SUFFIX),
                        "G3 forecast receipt is corrupt, oversized or failed digest verification."
                    )
                }
            }
    }

    private fun readByFile(file: File): ThreeDigitTopTenForecastReceipt? {
        if (!file.isFile ||
            file.length() !in 1..ThreeDigitTopTenForecastReceiptCodec.MAX_RECEIPT_BYTES.toLong()
        ) return null
        return runCatching {
            val receipt = ThreeDigitTopTenForecastReceiptCodec.decode(file.readBytes())
            require(file.name == fileFor(receipt.forecastRunId).name)
            receipt
        }.getOrNull()
    }

    private fun fileFor(forecastRunId: String) = File(directory, key(forecastRunId) + SUFFIX)

    private fun key(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val SUFFIX = ".g3forecast"
        val WRITE_LOCK = Any()
    }
}
