package com.lotosi.app

import javax.crypto.AEADBadTagException

internal data class LOTOSIBackupRestoreErrorPresentation(
    val title: String,
    val message: String,
    val isWrongPassword: Boolean
)

internal object LOTOSIBackupRestoreErrorMessage {
    fun from(error: Throwable): LOTOSIBackupRestoreErrorPresentation {
        val causes = generateSequence(error) { it.cause }.take(12).toList()
        val messages = causes.mapNotNull { it.message }
        val wrongPassword = causes.any { it is AEADBadTagException } ||
            messages.any { it.contains("Mật khẩu sai", ignoreCase = true) }

        if (wrongPassword) {
            return LOTOSIBackupRestoreErrorPresentation(
                title = "SAI MẬT KHẨU HOẶC TỆP SAO LƯU BỊ THAY ĐỔI",
                message = "LOTOSI không giải mã được bản sao lưu. Mật khẩu không đúng hoặc tệp đã bị thay đổi.\n\nKhông có dữ liệu nào được phục hồi. Hãy kiểm tra mật khẩu và thử lại.",
                isWrongPassword = true
            )
        }

        val detail = messages.firstOrNull { it.isNotBlank() }
            ?.take(240)
            ?: error.javaClass.simpleName
        return LOTOSIBackupRestoreErrorPresentation(
            title = "KHÔI PHỤC LOTOSI THẤT BẠI",
            message = "Không thể phục hồi bản sao lưu: $detail\n\nLOTOSI không báo hoàn tất khi khôi phục chưa thành công.",
            isWrongPassword = false
        )
    }
}
