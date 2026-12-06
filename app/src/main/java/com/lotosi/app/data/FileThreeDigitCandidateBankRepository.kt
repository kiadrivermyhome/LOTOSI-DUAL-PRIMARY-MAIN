package com.lotosi.app.data

import com.lotosi.app.domain.ThreeDigitCandidateBank
import com.lotosi.app.domain.ThreeDigitCandidateBankCodec
import com.lotosi.app.domain.ThreeDigitCandidateBankStore
import com.lotosi.app.domain.ThreeDigitCandidateBankWriteResult
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Append-only, content-addressed storage for predeclared G3 candidate manifests. */
class FileThreeDigitCandidateBankRepository(
    private val directory: File
) : ThreeDigitCandidateBankStore {

    override fun append(bank: ThreeDigitCandidateBank): ThreeDigitCandidateBankWriteResult {
        val bytes = runCatching { ThreeDigitCandidateBankCodec.encode(bank) }.getOrElse {
            return ThreeDigitCandidateBankWriteResult.REJECTED(
                it.message ?: "Candidate bank encoding failed."
            )
        }
        if (bytes.size > ThreeDigitCandidateBankCodec.MAX_BANK_BYTES) {
            return ThreeDigitCandidateBankWriteResult.REJECTED("Candidate bank exceeds the storage limit.")
        }

        val destination = fileFor(bank.bankId)
        if (destination.exists()) {
            val existing = read(bank.bankId)
                ?: return ThreeDigitCandidateBankWriteResult.REJECTED(
                    "Existing candidate bank is corrupt; refusing to overwrite it."
                )
            return if (ThreeDigitCandidateBankCodec.encode(existing).contentEquals(bytes)) {
                ThreeDigitCandidateBankWriteResult.ALREADY_IDENTICAL
            } else {
                ThreeDigitCandidateBankWriteResult.REJECTED(
                    "Candidate bank identity already contains different immutable content."
                )
            }
        }

        if (!directory.exists() && !directory.mkdirs()) {
            return ThreeDigitCandidateBankWriteResult.REJECTED(
                "Cannot create candidate bank directory."
            )
        }

        val temporary = File(directory, "." + bank.bankId + "." + System.nanoTime() + ".tmp")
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
                val existing = read(bank.bankId)
                return if (existing != null &&
                    ThreeDigitCandidateBankCodec.encode(existing).contentEquals(bytes)
                ) {
                    ThreeDigitCandidateBankWriteResult.ALREADY_IDENTICAL
                } else {
                    ThreeDigitCandidateBankWriteResult.REJECTED(
                        "Concurrent candidate bank write produced a conflicting destination."
                    )
                }
            }
        } catch (error: Exception) {
            return ThreeDigitCandidateBankWriteResult.REJECTED(
                error.message ?: "Candidate bank could not be committed."
            )
        } finally {
            if (temporary.exists()) temporary.delete()
        }

        val persisted = read(bank.bankId)
            ?: return ThreeDigitCandidateBankWriteResult.REJECTED(
                "Committed candidate bank failed immutable read-back verification."
            )
        return if (ThreeDigitCandidateBankCodec.encode(persisted).contentEquals(bytes)) {
            ThreeDigitCandidateBankWriteResult.INSERTED
        } else {
            ThreeDigitCandidateBankWriteResult.REJECTED(
                "Committed candidate bank differs from the predeclared manifest."
            )
        }
    }

    override fun read(bankId: String): ThreeDigitCandidateBank? {
        if (!bankId.matches(SHA256)) return null
        val file = fileFor(bankId)
        if (!file.isFile || file.length() !in 1..ThreeDigitCandidateBankCodec.MAX_BANK_BYTES.toLong()) {
            return null
        }
        return runCatching {
            val bank = ThreeDigitCandidateBankCodec.decode(file.readBytes())
            bank.takeIf { it.bankId == bankId }
        }.getOrNull()
    }

    override fun listBankIds(): List<String> =
        if (!directory.isDirectory) emptyList()
        else directory.listFiles { file ->
            file.isFile && file.name.endsWith(SUFFIX) &&
                file.name.removeSuffix(SUFFIX).matches(SHA256)
        }.orEmpty().map { it.name.removeSuffix(SUFFIX) }.sorted()

    private fun fileFor(bankId: String) = File(directory, bankId + SUFFIX)

    private companion object {
        val SHA256 = Regex("[a-f0-9]{64}")
        const val SUFFIX = ".bank"
    }
}
