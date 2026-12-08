package com.lotosi.app.presentation

import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets

/**
 * Keeps an in-flight CSV outside Activity memory so Android can recreate the
 * Activity while the system document picker is open. Only a path is saved in
 * instance state; the CSV payload remains in the app's private cache directory.
 */
internal class PendingPairwiseCsvFileStore(cacheDir: File) {
    private val directory = File(cacheDir, DIRECTORY_NAME)

    fun save(csv: String): String {
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Không tạo được thư mục CSV tạm.")
        }
        val file = File.createTempFile(FILE_PREFIX, FILE_SUFFIX, directory)
        try {
            file.writeText(csv, StandardCharsets.UTF_8)
            return file.absolutePath
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    fun read(path: String?): String? {
        val file = resolve(path) ?: return null
        return file.readText(StandardCharsets.UTF_8)
    }

    fun delete(path: String?): Boolean {
        val file = resolve(path) ?: return false
        return file.delete()
    }

    private fun resolve(path: String?): File? {
        if (path.isNullOrBlank()) return null
        val file = runCatching { File(path).canonicalFile }.getOrNull() ?: return null
        val expectedParent = runCatching { directory.canonicalFile }.getOrNull() ?: return null
        return file.takeIf { it.parentFile == expectedParent && it.isFile }
    }

    private companion object {
        const val DIRECTORY_NAME = "pending_pairwise_csv"
        const val FILE_PREFIX = "lotosi_abc_"
        const val FILE_SUFFIX = ".csv"
    }
}
