package com.lotosi.app.data

import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.util.Xml
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream

data class LOTOSIBackupRestoreSummary(
    val recordCount: Int,
    val evidenceReferenceCount: Int,
    val auditAttemptCount: Int,
    /** Newly copied files below filesDir; excludes the SQLite database. */
    val filesRestored: Int,
    val archiveSha256: String,
    /** Content files extracted and SHA-256 verified, including the SQLite snapshot. */
    val recoverableFileCount: Int = 0,
    /** App-private files already present with identical contents before restore. */
    val filesAlreadyPresent: Int = 0,
    val applicationFileCount: Int = 0,
    val databaseRestored: Boolean = false,
    val syncCheckpointIncluded: Boolean = false
)

/**
 * Restores a LOTOSI_BACKUP archive without overwriting an existing non-empty
 * store. Every archive member is path-checked and SHA-256 verified before any
 * destination is changed. Existing app files are accepted only when identical.
 */
class LOTOSIBackupRestoreCoordinator(
    private val context: Context,
    private val historyRepository: SqliteCanonicalDrawHistoryRepository
) {
    fun restoreFrom(source: InputStream, password: CharArray): LOTOSIBackupRestoreSummary {
        val workspace = File(context.cacheDir, "lotosi-restore-" + UUID.randomUUID())
        check(workspace.mkdirs()) { "Không tạo được vùng kiểm tra bản sao lưu." }
        try {
            val encryptedArchive = File(workspace, "selected-backup.lotosi")
            source.use { copyBounded(it, encryptedArchive, MAX_ENCRYPTED_ARCHIVE_BYTES) }
            val archive = File(workspace, "selected-backup.zip")
            LOTOSIBackupCipher.decryptFile(encryptedArchive, archive, password)
            return restoreVerifiedArchive(archive, sha256(encryptedArchive), workspace)
        } finally {
            workspace.deleteRecursively()
        }
    }

    /**
     * Imports the public GitHub bootstrap ZIP. It uses the same strict
     * LOTOSI_BACKUP manifest, SQLite, path, evidence and empty-store guards
     * as personal restore, but verifies the HTTPS-delivered bundle SHA-256
     * instead of requiring a user password.
     */
    fun restorePublicDataPoolFrom(
        source: InputStream,
        expectedArchiveSha256: String,
        expectedCanonicalRecordCount: Int,
        expectedEvidenceReferenceCount: Int
    ): LOTOSIBackupRestoreSummary {
        require(expectedArchiveSha256.matches(SHA256_PATTERN)) {
            "GitHub data-pool SHA-256 is malformed."
        }
        require(expectedCanonicalRecordCount >= 805 &&
            expectedEvidenceReferenceCount >= expectedCanonicalRecordCount * 2) {
            "GitHub data-pool manifest record/evidence counts are below the five-product-stream minimum."
        }
        val workspace = File(context.cacheDir, "lotosi-pool-restore-" + UUID.randomUUID())
        check(workspace.mkdirs()) { "Cannot create GitHub data-pool validation workspace." }
        try {
            val archive = File(workspace, "lotosi-data-pool.zip")
            source.use { copyBounded(it, archive, MAX_ARCHIVE_BYTES) }
            check(sha256(archive) == expectedArchiveSha256) {
                "GitHub data-pool archive SHA-256 does not match the manifest."
            }
            return restoreVerifiedArchive(
                archive,
                expectedArchiveSha256,
                workspace,
                expectedCanonicalRecordCount to expectedEvidenceReferenceCount
            )
        } finally {
            workspace.deleteRecursively()
        }
    }

    private fun restoreVerifiedArchive(
        archive: File,
        archiveSha256: String,
        workspace: File,
        expectedDataPoolCounts: Pair<Int, Int>? = null
    ): LOTOSIBackupRestoreSummary {
        val payloadRoot = File(workspace, "payload")
        check(payloadRoot.mkdirs()) { "Không tạo được vùng giải nén tạm." }

        val archiveFiles = extractAndVerify(archive, payloadRoot)
        val databaseSnapshot = requireNotNull(archiveFiles[DATABASE_ARCHIVE_PATH]) {
            "Bản sao lưu thiếu cơ sở dữ liệu chuẩn."
        }
        validateDatabaseSnapshot(databaseSnapshot)
        expectedDataPoolCounts?.let { (expectedRecords, expectedEvidenceReferences) ->
            validateExpectedDataPoolCounts(databaseSnapshot, expectedRecords, expectedEvidenceReferences)
        }

        val current = historyRepository.storageStats()
        check(
            current.recordCount == 0 &&
                current.evidenceReferenceCount == 0 &&
                current.auditAttemptCount == 0
        ) {
            "Kho hiện tại không trống. Khôi phục bị từ chối để bảo vệ dữ liệu đang có; không có dữ liệu nào bị ghi đè."
        }

        val appFiles = archiveFiles
            .filterKeys { it.startsWith(APP_FILES_PREFIX) }
            .map { (path, file) -> path.removePrefix(APP_FILES_PREFIX) to file }
        val fileDestinations = appFiles.map { (relative, sourceFile) ->
            val destination = resolveInside(context.filesDir, relative)
            if (destination.exists()) {
                check(destination.isFile && sha256(destination) == sha256(sourceFile)) {
                    "Tệp đích đã tồn tại nhưng khác nội dung: " + relative + ". Khôi phục bị dừng để không ghi đè."
                }
            }
            Triple(relative, sourceFile, destination)
        }

        val filesAlreadyPresentBeforeRestore = fileDestinations.count { it.third.exists() }
        val preferencesFile = archiveFiles[CHECKPOINT_PREFERENCES_ARCHIVE_PATH]
        val importedPreferences = preferencesFile?.let(::readCheckpointPreferences)
        val preferences = context.getSharedPreferences(
            CHECKPOINT_PREFERENCES_NAME,
            Context.MODE_PRIVATE
        )
        val previousPreferences = readCurrentCheckpointPreferences(preferences)
        if (importedPreferences != null && previousPreferences.isNotEmpty()) {
            check(previousPreferences == importedPreferences) {
                "Checkpoint đồng bộ hiện tại khác bản sao lưu. Khôi phục bị dừng để không ghi đè trạng thái đang có."
            }
        }

        val createdFiles = mutableListOf<File>()
        var preferencesChanged = false
        try {
            fileDestinations.forEach { (_, sourceFile, destination) ->
                if (!destination.exists() && copyFileAtomically(sourceFile, destination)) {
                    createdFiles += destination
                }
            }

            if (importedPreferences != null && previousPreferences != importedPreferences) {
                check(writeCheckpointPreferences(preferences, importedPreferences)) {
                    "Không ghi được checkpoint đồng bộ từ bản sao lưu."
                }
                preferencesChanged = true
            }

            historyRepository.restoreEmptyDatabaseFromSnapshot(databaseSnapshot)
            val restored = historyRepository.storageStats()
            return LOTOSIBackupRestoreSummary(
                recordCount = restored.recordCount,
                evidenceReferenceCount = restored.evidenceReferenceCount,
                auditAttemptCount = restored.auditAttemptCount,
                filesRestored = createdFiles.size,
                archiveSha256 = archiveSha256,
                recoverableFileCount = archiveFiles.size,
                filesAlreadyPresent = filesAlreadyPresentBeforeRestore,
                applicationFileCount = appFiles.size,
                databaseRestored = true,
                syncCheckpointIncluded = preferencesFile != null
            )
        } catch (error: Exception) {
            if (preferencesChanged) {
                writeCheckpointPreferences(preferences, previousPreferences)
            }
            createdFiles.asReversed().forEach { it.delete() }
            throw error
        }
    }

    private fun extractAndVerify(archive: File, destinationRoot: File): Map<String, File> {
        val extracted = linkedMapOf<String, File>()
        var manifestBytes: ByteArray? = null
        var totalUncompressedBytes = 0L

        ZipInputStream(BufferedInputStream(FileInputStream(archive))).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val path = entry.name
                check(!entry.isDirectory) { "Bản sao lưu chứa mục thư mục không hợp lệ." }
                validateArchivePath(path)
                check(path == MANIFEST_PATH || isSupportedContentPath(path)) {
                    "Bản sao lưu chứa đường dẫn ngoài phạm vi LOTOSI: " + path
                }

                if (path == MANIFEST_PATH) {
                    check(manifestBytes == null) { "Bản sao lưu có nhiều manifest." }
                    manifestBytes = readEntryBounded(zip, MAX_MANIFEST_BYTES)
                } else {
                    check(path !in extracted) { "Bản sao lưu có đường dẫn trùng: " + path }
                    val output = resolveInside(destinationRoot, path)
                    output.parentFile?.let { parent ->
                        check(parent.isDirectory || parent.mkdirs()) {
                            "Không tạo được thư mục giải nén tạm."
                        }
                    }
                    var entryBytes = 0L
                    FileOutputStream(output).use { stream ->
                        val buffer = ByteArray(COPY_BUFFER_BYTES)
                        while (true) {
                            val read = zip.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            entryBytes += read
                            totalUncompressedBytes += read
                            check(entryBytes <= MAX_CONTENT_FILE_BYTES) {
                                "Một tệp trong bản sao lưu vượt giới hạn an toàn."
                            }
                            check(totalUncompressedBytes <= MAX_TOTAL_CONTENT_BYTES) {
                                "Tổng dữ liệu giải nén vượt giới hạn an toàn."
                            }
                            stream.write(buffer, 0, read)
                        }
                        stream.fd.sync()
                    }
                    extracted[path] = output
                    check(extracted.size <= MAX_CONTENT_FILES) {
                        "Bản sao lưu có quá nhiều tệp."
                    }
                }
                zip.closeEntry()
            }
        }

        val manifest = JSONObject(
            requireNotNull(manifestBytes) { "Bản sao lưu thiếu backup-manifest.json." }
                .toString(Charsets.UTF_8)
        )
        check(manifest.getString("format") == BACKUP_FORMAT) {
            "Định dạng tệp không phải LOTOSI_BACKUP."
        }
        check(manifest.getInt("formatVersion") == BACKUP_FORMAT_VERSION) {
            "Phiên bản định dạng bản sao lưu chưa được hỗ trợ."
        }

        val contentFiles = manifest.getJSONArray("contentFiles")
        check(contentFiles.length() in 1..MAX_CONTENT_FILES) {
            "Danh mục tệp trong manifest không hợp lệ."
        }
        val expected = linkedMapOf<String, Pair<Long, String>>()
        for (index in 0 until contentFiles.length()) {
            val item = contentFiles.getJSONObject(index)
            val path = item.getString("path")
            validateArchivePath(path)
            check(isSupportedContentPath(path)) {
                "Manifest chứa đường dẫn ngoài phạm vi LOTOSI: " + path
            }
            val size = item.getLong("sizeBytes")
            val digest = item.getString("sha256")
            check(size >= 0L && digest.matches(SHA256_PATTERN)) {
                "Manifest chứa kích thước hoặc SHA-256 không hợp lệ."
            }
            check(expected.put(path, size to digest) == null) {
                "Manifest có đường dẫn tệp trùng: " + path
            }
        }
        check(expected.keys == extracted.keys) {
            "Danh sách nội dung ZIP không khớp manifest."
        }

        expected.forEach { (path, expectedMetadata) ->
            val file = requireNotNull(extracted[path])
            check(file.length() == expectedMetadata.first) {
                "Kích thước tệp không khớp manifest: " + path
            }
            check(sha256(file) == expectedMetadata.second) {
                "SHA-256 không khớp manifest: " + path
            }
        }
        check(DATABASE_ARCHIVE_PATH in extracted) {
            "Manifest không chứa cơ sở dữ liệu chuẩn."
        }
        return extracted
    }

    private fun validateDatabaseSnapshot(file: File) {
        SQLiteDatabase.openDatabase(
            file.absolutePath,
            null,
            SQLiteDatabase.OPEN_READONLY
        ).use { database ->
            database.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                check(cursor.moveToFirst() && cursor.getString(0) == "ok" && !cursor.moveToNext()) {
                    "SQLite trong bản sao lưu không vượt qua integrity_check."
                }
            }
            database.rawQuery("PRAGMA user_version", null).use { cursor ->
                check(cursor.moveToFirst() && cursor.getInt(0) == EXPECTED_DATABASE_VERSION) {
                    "Phiên bản SQLite trong bản sao lưu không tương thích."
                }
            }
            val tables = mutableSetOf<String>()
            database.rawQuery(
                "SELECT name FROM sqlite_master WHERE type = 'table'",
                null
            ).use { cursor ->
                while (cursor.moveToNext()) tables += cursor.getString(0)
            }
            check(REQUIRED_DATABASE_TABLES.all { it in tables }) {
                "SQLite trong bản sao lưu thiếu bảng LOTOSI bắt buộc."
            }
            database.rawQuery("PRAGMA foreign_key_check", null).use { cursor ->
                check(!cursor.moveToFirst()) {
                    "SQLite trong bản sao lưu có liên kết khóa ngoại không hợp lệ."
                }
            }
        }
    }

    private fun validateExpectedDataPoolCounts(
        file: File,
        expectedCanonicalRecords: Int,
        expectedEvidenceReferences: Int
    ) {
        SQLiteDatabase.openDatabase(
            file.absolutePath,
            null,
            SQLiteDatabase.OPEN_READONLY
        ).use { database ->
            val actualRecords = database.rawQuery("SELECT COUNT(*) FROM canonical_draws", null).use { cursor ->
                check(cursor.moveToFirst()) { "GitHub data pool has no canonical draw count." }
                cursor.getInt(0)
            }
            val actualEvidence = database.rawQuery("SELECT COUNT(*) FROM canonical_draw_evidence", null).use { cursor ->
                check(cursor.moveToFirst()) { "GitHub data pool has no canonical evidence count." }
                cursor.getInt(0)
            }
            check(actualRecords == expectedCanonicalRecords && actualEvidence == expectedEvidenceReferences) {
                "GitHub data-pool SQLite counts do not match the signed-off manifest; import was blocked before writing local files."
            }
        }
    }
    private fun readCheckpointPreferences(file: File): Map<String, Any> {
        check(file.length() in 1..MAX_PREFERENCES_BYTES.toLong()) {
            "Tệp checkpoint đồng bộ có kích thước không hợp lệ."
        }
        val values = linkedMapOf<String, Any>()
        val parser = Xml.newPullParser()
        FileInputStream(file).use { input ->
            parser.setInput(input, "UTF-8")
            var mapSeen = false
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    when (parser.name) {
                        "map" -> {
                            check(!mapSeen) { "Tệp checkpoint có nhiều phần tử map." }
                            mapSeen = true
                        }
                        "long" -> {
                            val name = requireNotNull(parser.getAttributeValue(null, "name"))
                            validateCheckpointKey(name)
                            val value = requireNotNull(parser.getAttributeValue(null, "value")).toLong()
                            check(values.put(name, value) == null) { "Checkpoint có khóa trùng." }
                        }
                        "boolean" -> {
                            val name = requireNotNull(parser.getAttributeValue(null, "name"))
                            validateCheckpointKey(name)
                            val rawValue = requireNotNull(parser.getAttributeValue(null, "value"))
                            check(rawValue == "true" || rawValue == "false") {
                                "Giá trị boolean trong checkpoint không hợp lệ."
                            }
                            check(values.put(name, rawValue.toBoolean()) == null) {
                                "Checkpoint có khóa trùng."
                            }
                        }
                        else -> error("Tệp checkpoint chứa kiểu dữ liệu không được hỗ trợ.")
                    }
                }
                event = parser.next()
            }
            check(mapSeen) { "Tệp checkpoint không có phần tử map." }
        }
        return values
    }

    private fun readCurrentCheckpointPreferences(preferences: SharedPreferences): Map<String, Any> {
        val values = linkedMapOf<String, Any>()
        preferences.all.forEach { (name, value) ->
            validateCheckpointKey(name)
            when (value) {
                is Long, is Boolean -> values[name] = value
                else -> error("Checkpoint trên thiết bị chứa kiểu dữ liệu không được hỗ trợ.")
            }
        }
        return values
    }

    private fun writeCheckpointPreferences(
        preferences: SharedPreferences,
        values: Map<String, Any>
    ): Boolean {
        val editor = preferences.edit().clear()
        values.forEach { (name, value) ->
            validateCheckpointKey(name)
            when (value) {
                is Long -> editor.putLong(name, value)
                is Boolean -> editor.putBoolean(name, value)
                else -> error("Kiểu checkpoint không được hỗ trợ.")
            }
        }
        return editor.commit()
    }

    private fun copyFileAtomically(source: File, destination: File): Boolean {
        destination.parentFile?.let { parent ->
            check(parent.isDirectory || parent.mkdirs()) {
                "Không tạo được thư mục dữ liệu khôi phục."
            }
        }
        if (destination.exists()) {
            check(destination.isFile && sha256(destination) == sha256(source)) {
                "Tệp đích đã thay đổi trong lúc khôi phục."
            }
            return false
        }

        val temporary = File(
            destination.parentFile,
            "." + destination.name + ".restore-" + UUID.randomUUID() + ".tmp"
        )
        try {
            FileInputStream(source).use { input ->
                FileOutputStream(temporary).use { output ->
                    input.copyTo(output, COPY_BUFFER_BYTES)
                    output.fd.sync()
                }
            }
            check(temporary.renameTo(destination)) {
                "Không thể hoàn tất ghi tệp khôi phục: " + destination.name
            }
            return true
        } finally {
            temporary.delete()
        }
    }

    private fun copyBounded(input: InputStream, destination: File, maximumBytes: Long) {
        var total = 0L
        FileOutputStream(destination).use { output ->
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                total += read
                check(total <= maximumBytes) { "Tệp sao lưu vượt giới hạn dung lượng." }
                output.write(buffer, 0, read)
            }
            output.fd.sync()
        }
        check(destination.isFile && destination.length() > 0L) {
            "Tệp sao lưu rỗng hoặc không đọc được."
        }
    }

    private fun readEntryBounded(input: InputStream, maximumBytes: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            check(output.size() + read <= maximumBytes) {
                "Manifest vượt giới hạn dung lượng."
            }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun resolveInside(root: File, relativePath: String): File {
        validateArchivePath(relativePath)
        val canonicalRoot = root.canonicalFile
        val target = File(canonicalRoot, relativePath).canonicalFile
        check(target.toPath().startsWith(canonicalRoot.toPath()) && target != canonicalRoot) {
            "Đường dẫn khôi phục vượt khỏi thư mục dữ liệu LOTOSI."
        }
        return target
    }

    private fun validateArchivePath(path: String) {
        require(path.isNotBlank() && path.length <= MAX_ARCHIVE_PATH_CHARS) {
            "Đường dẫn tệp trong bản sao lưu không hợp lệ."
        }
        require(!path.startsWith('/') && '\\' !in path && '\u0000' !in path) {
            "Đường dẫn tệp trong bản sao lưu không an toàn."
        }
        val segments = path.split('/')
        require(segments.none { it.isBlank() || it == "." || it == ".." }) {
            "Đường dẫn tệp trong bản sao lưu chứa thành phần không an toàn."
        }
    }

    private fun isSupportedContentPath(path: String): Boolean =
        path == DATABASE_ARCHIVE_PATH ||
            (path.startsWith(APP_FILES_PREFIX) &&
                path.removePrefix(APP_FILES_PREFIX).isNotBlank()) ||
            path == CHECKPOINT_PREFERENCES_ARCHIVE_PATH

    private fun validateCheckpointKey(name: String) {
        check(
            name.length <= 256 &&
                (name.startsWith("attempt:") || name.startsWith("not_published:")) &&
                name.none { it == '\n' || it == '\r' }
        ) { "Checkpoint chứa khóa ngoài phạm vi hỗ trợ." }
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
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val BACKUP_FORMAT = "LOTOSI_BACKUP"
        const val BACKUP_FORMAT_VERSION = 1
        const val EXPECTED_DATABASE_VERSION = 3
        const val DATABASE_ARCHIVE_PATH = "database/lotosi-canonical-history.db"
        const val APP_FILES_PREFIX = "app_files/"
        const val CHECKPOINT_PREFERENCES_NAME = "lotosi-draw-sync-checkpoints-v1"
        const val CHECKPOINT_PREFERENCES_ARCHIVE_PATH =
            "shared_prefs/$CHECKPOINT_PREFERENCES_NAME.xml"
        const val MANIFEST_PATH = "backup-manifest.json"
        const val MAX_ARCHIVE_BYTES = 256L * 1024L * 1024L
        const val MAX_ENCRYPTED_ARCHIVE_BYTES = MAX_ARCHIVE_BYTES + 64L
        const val MAX_CONTENT_FILE_BYTES = 64L * 1024L * 1024L
        const val MAX_TOTAL_CONTENT_BYTES = 512L * 1024L * 1024L
        const val MAX_CONTENT_FILES = 4_096
        const val MAX_MANIFEST_BYTES = 2 * 1024 * 1024
        const val MAX_PREFERENCES_BYTES = 1 * 1024 * 1024
        const val MAX_ARCHIVE_PATH_CHARS = 512
        const val COPY_BUFFER_BYTES = 64 * 1024
        val SHA256_PATTERN = Regex("[a-f0-9]{64}")
        val REQUIRED_DATABASE_TABLES = setOf(
            "canonical_draws",
            "canonical_draw_evidence",
            "source_reconciliation_audits",
            "source_reconciliation_source_audits"
        )
    }
}
