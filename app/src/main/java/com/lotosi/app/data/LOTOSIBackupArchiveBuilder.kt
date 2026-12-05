package com.lotosi.app.data

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class LOTOSIBackupSourceFile(
    val archivePath: String,
    val sourceFile: File
)

data class LOTOSIBackupArchiveMetadata(
    val createdAtUtc: String,
    val appVersionName: String,
    val appVersionCode: Long
)

data class LOTOSIBackupFileEntry(
    val path: String,
    val sizeBytes: Long,
    val sha256: String
)

data class LOTOSIBackupArchiveSummary(
    val fileCount: Int,
    val contentBytes: Long,
    val archiveBytes: Long,
    val archiveSha256: String,
    val entries: List<LOTOSIBackupFileEntry>
)

/**
 * Creates a deterministic-layout ZIP with a final manifest whose hashes describe
 * the exact bytes written into the archive. The source data itself is never changed.
 */
class LOTOSIBackupArchiveBuilder {
    fun build(
        outputFile: File,
        metadata: LOTOSIBackupArchiveMetadata,
        sourceFiles: List<LOTOSIBackupSourceFile>
    ): LOTOSIBackupArchiveSummary {
        require(!outputFile.exists()) { "Backup output already exists." }
        require(sourceFiles.isNotEmpty()) { "No LOTOSI data was available to back up." }
        require(metadata.createdAtUtc.isNotBlank())
        require(metadata.appVersionName.isNotBlank())
        require(metadata.appVersionCode >= 0L)

        val ordered = sourceFiles.sortedBy { it.archivePath }
        val paths = mutableSetOf<String>()
        ordered.forEach { source ->
            validateArchivePath(source.archivePath)
            require(paths.add(source.archivePath)) { "Duplicate backup path: ${source.archivePath}" }
            require(source.sourceFile.isFile && source.sourceFile.canRead()) {
                "Backup source is missing or unreadable: ${source.archivePath}"
            }
        }
        require("backup-manifest.json" !in paths) {
            "Source data cannot replace the backup manifest."
        }

        outputFile.parentFile?.let { parent ->
            require(parent.isDirectory || parent.mkdirs()) { "Cannot create backup output directory." }
        }

        val entries = mutableListOf<LOTOSIBackupFileEntry>()
        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(outputFile))).use { zip ->
                ordered.forEach { source ->
                    val digest = MessageDigest.getInstance("SHA-256")
                    var copiedBytes = 0L
                    zip.putNextEntry(ZipEntry(source.archivePath))
                    BufferedInputStream(FileInputStream(source.sourceFile)).use { input ->
                        val buffer = ByteArray(COPY_BUFFER_BYTES)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            zip.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            copiedBytes += read
                        }
                    }
                    zip.closeEntry()
                    entries += LOTOSIBackupFileEntry(
                        path = source.archivePath,
                        sizeBytes = copiedBytes,
                        sha256 = digest.digest().toHex()
                    )
                }
                val manifest = createManifest(metadata, entries).toByteArray(Charsets.UTF_8)
                zip.putNextEntry(ZipEntry("backup-manifest.json"))
                zip.write(manifest)
                zip.closeEntry()
            }
        } catch (error: Exception) {
            outputFile.delete()
            throw error
        }

        require(outputFile.isFile && outputFile.length() > 0L) {
            "Backup archive was not written."
        }
        return LOTOSIBackupArchiveSummary(
            fileCount = entries.size,
            contentBytes = entries.sumOf { it.sizeBytes },
            archiveBytes = outputFile.length(),
            archiveSha256 = sha256(outputFile),
            entries = entries
        )
    }

    private fun createManifest(
        metadata: LOTOSIBackupArchiveMetadata,
        entries: List<LOTOSIBackupFileEntry>
    ): String = buildString {
        append("{\n")
        append("  \"format\": \"LOTOSI_BACKUP\",\n")
        append("  \"formatVersion\": 1,\n")
        append("  \"createdAtUtc\": \"${jsonEscape(metadata.createdAtUtc)}\",\n")
        append("  \"appVersionName\": \"${jsonEscape(metadata.appVersionName)}\",\n")
        append("  \"appVersionCode\": ${metadata.appVersionCode},\n")
        append("  \"contentFiles\": [\n")
        entries.forEachIndexed { index, entry ->
            append("    {\"path\": \"${jsonEscape(entry.path)}\", ")
            append("\"sizeBytes\": ${entry.sizeBytes}, ")
            append("\"sha256\": \"${entry.sha256}\"}")
            if (index != entries.lastIndex) append(',')
            append('\n')
        }
        append("  ],\n")
        append("  \"integrity\": \"SHA-256 per content file; verify before restore\"\n")
        append("}\n")
    }

    private fun validateArchivePath(path: String) {
        require(path.isNotBlank() && !path.startsWith('/') && '\\' !in path) {
            "Invalid backup archive path."
        }
        val segments = path.split('/')
        require(segments.none { it.isBlank() || it == "." || it == ".." }) {
            "Unsafe backup archive path: $path"
        }
    }

    private fun jsonEscape(value: String): String = buildString {
        value.forEach { character ->
            when (character) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (character.code < 0x20) {
                    append("\\u%04x".format(character.code))
                } else {
                    append(character)
                }
            }
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        BufferedInputStream(FileInputStream(file)).use { input ->
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private companion object {
        const val COPY_BUFFER_BYTES = 64 * 1024
    }
}
