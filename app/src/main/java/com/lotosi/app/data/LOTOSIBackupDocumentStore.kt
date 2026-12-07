package com.lotosi.app.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * Maintains exactly one visible encrypted backup in Download/LOTOSI.
 * The completed encrypted stage is prepared first. An existing fixed row is
 * temporarily moved aside to avoid MediaStore auto-renaming a duplicate;
 * the new row is inserted with the exact permanent name and verified before
 * the previous row is deleted. On failure, the previous row is restored.
 */
class LOTOSIBackupDocumentStore(context: Context) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val collectionUri =
        MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    suspend fun <T> writeFixedBackup(writer: suspend (OutputStream) -> T): T {
        operationMutex.lock()
        try {
            return withContext(Dispatchers.IO) {
                val staging = File(appContext.cacheDir, ".lotosi-backup-" + UUID.randomUUID() + ".stage")
                var previousUri: Uri? = null
                var previousMoved = false
                var finalUri: Uri? = null
                var published = false

                try {
                    val result = FileOutputStream(staging).use { output ->
                        writer(output)
                    }
                    check(staging.isFile && staging.length() > 0L) {
                        "Tệp sao lưu mã hóa tạm bị rỗng."
                    }

                    // Refuse ambiguity rather than silently selecting an old duplicate.
                    val existingRows = queryRows(BACKUP_FILE_NAME)
                    check(existingRows.size <= 1) {
                        "Đã có nhiều tệp $BACKUP_FILE_NAME. Khôi phục/sao lưu bị dừng để tránh chọn nhầm."
                    }
                    previousUri = existingRows.singleOrNull()

                    // Move the previous row to a hidden pending name so MediaStore
                    // cannot auto-append a suffix to the new permanent filename.
                    previousUri?.let { oldUri ->
                        check(resolver.update(
                            oldUri,
                            ContentValues().apply {
                                put(MediaStore.MediaColumns.DISPLAY_NAME, PENDING_FILE_NAME)
                                put(MediaStore.MediaColumns.IS_PENDING, 1)
                            },
                            null,
                            null
                        ) == 1) { "Không thể chuẩn bị thay thế bản sao lưu cũ." }
                        previousMoved = true
                    }

                    finalUri = requireNotNull(
                        resolver.insert(collectionUri, ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, BACKUP_FILE_NAME)
                            put(MediaStore.MediaColumns.MIME_TYPE, MIME_TYPE)
                            put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_PATH)
                            put(MediaStore.MediaColumns.IS_PENDING, 1)
                        })
                    ) { "Android không tạo được tệp sao lưu cố định." }

                    requireNotNull(resolver.openOutputStream(finalUri!!, "w")) {
                        "Android không mở được tệp sao lưu cố định."
                    }.use { output ->
                        FileInputStream(staging).use { input ->
                            input.copyTo(output, COPY_BUFFER_BYTES)
                        }
                        output.flush()
                    }

                    check(resolver.update(
                        finalUri!!,
                        ContentValues().apply {
                            put(MediaStore.MediaColumns.IS_PENDING, 0)
                        },
                        null,
                        null
                    ) == 1) { "Không thể công bố tệp sao lưu cố định." }

                    check(queryRows(BACKUP_FILE_NAME) == listOf(finalUri)) {
                        "Không xác nhận được duy nhất một tệp $BACKUP_FILE_NAME."
                    }
                    published = true

                    previousUri?.let { oldUri ->
                        check(resolver.delete(oldUri, null, null) == 1) {
                            "Bản sao lưu mới đã được ghi nhưng chưa dọn được bản cũ đang ẩn."
                        }
                    }
                    deleteRows(PENDING_FILE_NAME)
                    check(queryRows(BACKUP_FILE_NAME).size == 1 &&
                        queryRows(PENDING_FILE_NAME).isEmpty()) {
                        "Không xác nhận được kho sao lưu chỉ có một tệp cố định."
                    }
                    result
                } catch (error: Throwable) {
                    if (!published) {
                        finalUri?.let { resolver.delete(it, null, null) }
                        if (previousMoved) {
                            previousUri?.let { oldUri ->
                                resolver.update(
                                    oldUri,
                                    ContentValues().apply {
                                        put(MediaStore.MediaColumns.DISPLAY_NAME, BACKUP_FILE_NAME)
                                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                                    },
                                    null,
                                    null
                                )
                            }
                        }
                    }
                    throw error
                } finally {
                    staging.delete()
                }
            }
        } finally {
            operationMutex.unlock()
        }
    }

    suspend fun <T> readFixedBackup(reader: suspend (InputStream) -> T): T {
        operationMutex.lock()
        try {
            return withContext(Dispatchers.IO) {
                val matches = queryRows(BACKUP_FILE_NAME)
                check(matches.size == 1) {
                    when (matches.size) {
                        0 -> "Không tìm thấy $BACKUP_FILE_NAME trong Download/LOTOSI."
                        else -> "Có nhiều tệp trùng tên $BACKUP_FILE_NAME. Khôi phục bị dừng để tránh chọn nhầm."
                    }
                }
                val input = requireNotNull(resolver.openInputStream(matches.single())) {
                    "Không mở được tệp sao lưu cố định."
                }
                input.use { reader(it) }
            }
        } finally {
            operationMutex.unlock()
        }
    }

    private fun queryRows(displayName: String): List<Uri> {
        val result = mutableListOf<Uri>()
        val selection =
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
        resolver.query(
            collectionUri,
            arrayOf(MediaStore.MediaColumns._ID),
            selection,
            arrayOf(displayName, RELATIVE_PATH),
            null
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            while (cursor.moveToNext()) {
                result += ContentUris.withAppendedId(collectionUri, cursor.getLong(idColumn))
            }
        }
        return result
    }

    private fun deleteRows(displayName: String) {
        queryRows(displayName).forEach { uri ->
            resolver.delete(uri, null, null)
        }
    }

    companion object {
        const val BACKUP_FILE_NAME = "LOTOSI_BACKUP.lotosi"
        const val RELATIVE_PATH = "Download/LOTOSI/"
        const val MIME_TYPE = "application/octet-stream"
        private const val PENDING_FILE_NAME = ".LOTOSI_BACKUP.lotosi.pending"
        private const val COPY_BUFFER_BYTES = 64 * 1024
        private val operationMutex = Mutex()
    }
}
