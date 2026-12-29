package com.lotosi.app.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.util.zip.GZIPInputStream

/**
 * One physical Raw Lake root with two deliberately separate typed namespaces:
 * verified parser/source evidence and UNPARSED HTTP captures.
 *
 * Legacy directories are migrated by byte-preserving copy + repository read-back.
 * Only source files proven present in the new namespace are removed from legacy
 * directories; unknown or temporary files remain untouched for manual recovery.
 */
class MasterRawLakeStorage(
    private val filesDirectory: File
) {
    val rootDirectory = File(filesDirectory, ROOT_DIRECTORY_NAME)
    val verifiedEvidenceDirectory = File(rootDirectory, VERIFIED_EVIDENCE_DIRECTORY_NAME)
    val unparsedCaptureDirectory = File(rootDirectory, UNPARSED_CAPTURE_DIRECTORY_NAME)
    val productRawReservoirDirectories = mapOf(
        "MEGA_6_45" to File(unparsedCaptureDirectory, "MEGA_6_45"),
        "POWER_6_55" to File(unparsedCaptureDirectory, "POWER_6_55"),
        "LOTTO_5_35" to File(unparsedCaptureDirectory, "LOTTO_5_35"),
        "MAX_3D" to File(unparsedCaptureDirectory, "MAX_3D"),
        "MAX_3D_PRO" to File(unparsedCaptureDirectory, "MAX_3D_PRO")
    )

    val immutableEvidenceRepository = FileImmutableEvidenceRepository(verifiedEvidenceDirectory)
    val rawWebsiteCaptureRepository = FiveProductRawReservoirStore(productRawReservoirDirectories)

    init {
        check(filesDirectory.isDirectory || filesDirectory.mkdirs()) {
            "Cannot create LOTOSI private files directory."
        }
        check(rootDirectory.isDirectory || rootDirectory.mkdirs()) {
            "Cannot create Master Raw Lake directory."
        }
        rawWebsiteCaptureRepository.migrateLegacySharedDirectory(unparsedCaptureDirectory)
        migrateLegacyEvidenceDirectory(File(filesDirectory, LEGACY_EVIDENCE_DIRECTORY_NAME))
        migrateLegacyCaptureDirectory(File(filesDirectory, LEGACY_CAPTURE_DIRECTORY_NAME))
    }

    private fun migrateLegacyEvidenceDirectory(legacy: File) {
        if (!legacy.isDirectory) return
        val candidates = legacy.listFiles().orEmpty().filter { file ->
            file.isFile && (
                file.name.matches(Regex("[a-f0-9]{64}\\.evidence")) ||
                    file.name.matches(Regex("[a-f0-9]{64}\\.evidence\\.gz")) ||
                    file.name.matches(Regex("[a-f0-9]{64}\\.raw\\.gz"))
                )
        }
        if (candidates.isEmpty()) return

        immutableEvidenceRepository.importVerifiedFilesFrom(legacy)
        candidates.forEach { source ->
            val target = File(verifiedEvidenceDirectory, source.name)
            check(target.isFile && equivalentEvidenceFile(source, target)) {
                "Legacy source evidence failed Master Raw Lake migration read-back: ${source.name}"
            }
        }
        // Delete only individually verified files. Unknown/temp files remain for recovery.
        candidates.forEach { source ->
            check(source.delete()) { "Cannot remove migrated legacy source evidence: ${source.name}" }
        }
        legacy.delete()
    }

    private fun migrateLegacyCaptureDirectory(legacy: File) {
        if (!legacy.isDirectory) return
        val captureFiles = legacy.listFiles().orEmpty().filter { file ->
            file.isFile && file.name.matches(Regex("[a-f0-9]{64}\\.capture"))
        }
        if (captureFiles.isEmpty()) return

        // Route each verified legacy capture by its embedded productId into the
        // isolated product reservoir. Keep the legacy source untouched so a
        // failed/partial migration can be retried without data loss.
        rawWebsiteCaptureRepository.migrateLegacySharedDirectory(legacy)
        captureFiles.forEach { source ->
            val captureId = source.name.removeSuffix(".capture")
            check(rawWebsiteCaptureRepository.read(captureId) != null) {
                "Legacy UNPARSED capture failed product-reservoir read-back: ${source.name}"
            }
        }
    }

    private fun equivalentEvidenceFile(left: File, right: File): Boolean = when {
        left.name.endsWith(".raw.gz") ->
            decompress(left).contentEquals(decompress(right))
        left.name.endsWith(".evidence.gz") ->
            decompress(left).contentEquals(decompress(right))
        else -> left.readBytes().contentEquals(right.readBytes())
    }

    private fun equivalentCaptureFile(left: File, right: File): Boolean =
        if (left.name.endsWith(".body.gz")) {
            decompress(left).contentEquals(decompress(right))
        } else {
            left.readBytes().contentEquals(right.readBytes())
        }

    private fun decompress(file: File): ByteArray {
        val output = ByteArrayOutputStream()
        GZIPInputStream(FileInputStream(file)).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count > 0) output.write(buffer, 0, count)
            }
        }
        return output.toByteArray()
    }

    companion object {
        const val ROOT_DIRECTORY_NAME = "master-raw-lake"
        const val VERIFIED_EVIDENCE_DIRECTORY_NAME = "verified-source-evidence"
        const val UNPARSED_CAPTURE_DIRECTORY_NAME = "unparsed-captures"
        const val LEGACY_EVIDENCE_DIRECTORY_NAME = "immutable-source-evidence"
        const val LEGACY_CAPTURE_DIRECTORY_NAME = "raw-website-captures"
    }
}
