package com.lotosi.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LOTOSIBackupRestoreErrorMessageTest {

    @Test
    fun wrongPasswordIsMappedToPersistentExplicitFailureMessage() {
        val result = LOTOSIBackupRestoreErrorMessage.from(
            IllegalArgumentException("Mật khẩu sai hoặc tệp sao lưu đã bị thay đổi.")
        )

        assertTrue(result.isWrongPassword)
        assertTrue(result.title.contains("SAI MẬT KHẨU"))
        assertTrue(result.message.contains("Không có dữ liệu nào được phục hồi"))
    }

    @Test
    fun generalRestoreFailureIsNotReportedAsSuccess() {
        val result = LOTOSIBackupRestoreErrorMessage.from(
            IllegalStateException("Kho hiện tại không trống.")
        )

        assertFalse(result.isWrongPassword)
        assertTrue(result.title.contains("THẤT BẠI"))
        assertTrue(result.message.contains("Kho hiện tại không trống"))
        assertTrue(result.message.contains("chưa thành công"))
    }
}
