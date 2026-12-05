package com.lotosi.app.data

import android.content.Context
import android.net.Uri
import android.os.Build
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * Exports a point-in-time SQLite snapshot plus all persistent LOTOSI app files.
 * Android's Storage Access Framework chooses the destination; no broad storage
 * permission or cloud upload is required.
 */
class LOTOSIBackupCoordinator(
    private val context: Context,
    private val historyRepository: SqliteCanonicalDrawHistoryRepository
) {
    fun exportTo(destination: Uri): LOTOSIBackupArchiveSummary {
        val token = UUID.randomUUID().toString()
        val databaseSnapshot = File(context.cacheDir, "lotosi-history-$token.db")
        val archive = File(context.cacheDir, "lotosi-backup-$token.zip")

        try {
            historyRepository.createBackupSnapshot(databaseSnapshot)
            val sources = mutableListOf(
                LOTOSIBackupSourceFile(
                    archivePath = "database/lotosi-canonical-history.db",
                    sourceFile = databaseSnapshot
                )
            )
            sources += collectPersistentFiles()
            collectSyncCheckpointPreferences()?.let(sources::add)

            val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            val versionCode = if (Build.VERSION.SDK_INT >= 28) {
                packageInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                packageInfo.versionCode.toLong()
            }
            val metadata = LOTOSIBackupArchiveMetadata(
                createdAtUtc = DateTimeFormatter.ISO_INSTANT.format(Instant.now()),
                appVersionName = packageInfo.versionName ?: "unknown",
                appVersionCode = versionCode
            )
            val summary = LOTOSIBackupArchiveBuilder().build(
                outputFile = archive,
                metadata = metadata,
                sourceFiles = sources
            )

            val output = context.contentResolver.openOutputStream(destination, "w")
                ?: error("Android could not open the selected backup destination.")
            output.use { target ->
                BufferedInputStream(FileInputStream(archive)).use { input ->
                    BufferedOutputStream(target).use { bufferedOutput ->
                        input.copyTo(bufferedOutput, DEFAULT_BUFFER_SIZE)
                        bufferedOutput.flush()
                    }
                }
            }
            return summary
        } finally {
            databaseSnapshot.delete()
            archive.delete()
        }
    }

    private fun collectPersistentFiles(): List<LOTOSIBackupSourceFile> {
        val root = context.filesDir
        if (!root.exists()) return emptyList()
        val canonicalRoot = root.canonicalFile
        return root.walkTopDown()
            .filter { it.isFile && !it.name.endsWith(".tmp", ignoreCase = true) }
            .map { file ->
                val canonicalFile = file.canonicalFile
                require(canonicalFile.toPath().startsWith(canonicalRoot.toPath())) {
                    "Persistent file escaped the LOTOSI data directory."
                }
                val relative = canonicalRoot.toPath().relativize(canonicalFile.toPath())
                    .joinToString("/") { it.toString() }
                LOTOSIBackupSourceFile("app_files/$relative", canonicalFile)
            }
            .toList()
    }

    private fun collectSyncCheckpointPreferences(): LOTOSIBackupSourceFile? {
        val preferencesName = "lotosi-draw-sync-checkpoints-v1"
        val preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
        check(preferences.edit().commit()) {
            "Could not flush LOTOSI sync checkpoints before backup."
        }
        val preferenceFile = File(
            context.applicationInfo.dataDir,
            "shared_prefs/$preferencesName.xml"
        )
        if (!preferenceFile.isFile) return null
        return LOTOSIBackupSourceFile(
            archivePath = "shared_prefs/$preferencesName.xml",
            sourceFile = preferenceFile
        )
    }
}
