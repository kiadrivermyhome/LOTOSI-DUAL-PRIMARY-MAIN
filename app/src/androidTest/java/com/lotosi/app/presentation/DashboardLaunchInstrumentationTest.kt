package com.lotosi.app.presentation

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.util.TypedValue
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lotosi.app.domain.LotteryProduct
import com.lotosi.app.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * UI shell smoke test. It verifies the five-product/six-session home view,
 * the single global update action and navigation to the real archive state.
 * It never clicks update/refresh, so no network request or canonical write occurs.
 */
@RunWith(AndroidJUnit4::class)
class DashboardLaunchInstrumentationTest {

    @Test
    fun dashboardShowsFiveProductsSixSessionsAndNavigatesToArchive() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        val activity = instrumentation.startActivitySync(intent) as MainActivity

        try {
            instrumentation.waitForIdleSync()
            // Android 15 enforces edge-to-edge and reports a transparent status-bar
            // color even when the app requests its legacy navy system-bar surface.
            if (android.os.Build.VERSION.SDK_INT < 35) {
                assertEquals("Status bar must use the LOTOSI navy surface.", Color.rgb(3, 11, 29), activity.window.statusBarColor)
                assertEquals("Navigation bar must use the LOTOSI navy surface.", Color.rgb(3, 11, 29), activity.window.navigationBarColor)
            }
            val accent = TypedValue()
            assertTrue("LOTOSI dark theme must expose the cyan accent.", activity.theme.resolveAttribute(android.R.attr.colorAccent, accent, true))
            assertEquals(Color.rgb(0, 211, 255), accent.data)
            assertFalse(
                "Android OS backup must remain disabled; LOTOSI uses its explicit encrypted backup.",
                context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP != 0
            )
            var content = activity.findViewById<ViewGroup>(android.R.id.content)
            var visibleTexts = mutableListOf<String>()
            instrumentation.runOnMainSync { collectText(content, visibleTexts) }

            assertEquals("The dashboard catalog must expose exactly five products.", 5, LotteryProduct.entries.size)
            LotteryProduct.entries.forEach { product ->
                assertTrue(
                    "Dashboard is missing product ${product.productId}: ${product.displayName}",
                    product.displayName in visibleTexts
                )
            }

            assertEquals(4, visibleTexts.count { it.endsWith(" · EVENING") })
            assertEquals(1, visibleTexts.count { it.endsWith(" · DAY_13") })
            assertEquals(1, visibleTexts.count { it.endsWith(" · NIGHT_21") })
            assertEquals(
                "Exactly one all-games update button must be visible.",
                1,
                visibleTexts.count { it == "CẬP NHẬT TẤT CẢ TRÒ CHƠI" }
            )
            assertTrue(
                "Mega must expose an explicit manual forecast request.",
                "YÊU CẦU DỰ BÁO · MEGA 6/45 (SHADOW)" in visibleTexts
            )
            assertTrue(
                "Power must expose an explicit manual forecast request.",
                "YÊU CẦU DỰ BÁO · POWER 6/55 (SHADOW)" in visibleTexts
            )
            assertTrue(
                "No forecast action may be presented as an automatic scheduled forecast.",
                visibleTexts.none { it.startsWith("TỰ ĐỘNG DỰ BÁO") }
            )
            assertTrue("Home destination must be visible.", visibleTexts.any { it.contains("TRANG CHỦ") })
            assertTrue("Archive destination must be visible.", visibleTexts.any { it.contains("KHO DỮ LIỆU") })
            assertTrue(
                "Home must show the latest-result table for the configured draw slots.",
                visibleTexts.contains("KẾT QUẢ KỲ MỚI NHẤT")
            )

            instrumentation.runOnMainSync {
                val archiveTab = findTextView(content, "KHO DỮ LIỆU")
                assertNotNull("Archive navigation item is missing.", archiveTab)
                archiveTab!!.performClick()
            }
            instrumentation.waitForIdleSync()

            visibleTexts = mutableListOf()
            content = activity.findViewById<ViewGroup>(android.R.id.content)
            instrumentation.runOnMainSync { collectText(content, visibleTexts) }
            assertTrue("Archive overview must be available.", "TỔNG QUAN LƯU TRỮ" in visibleTexts)
            assertTrue("Archive refresh must remain connected.", "KIỂM TRA LẠI KHO ĐÃ LƯU" in visibleTexts)
            assertTrue("Archive history section must be visible.", "LỊCH SỬ KỲ QUAY" in visibleTexts)
            assertTrue(
                "G3 session workflow must be reachable from the archive.",
                "KIỂM KÊ G3 CANDIDATE / FORECAST / EVALUATION" in visibleTexts
            )
            assertTrue(
                "G3 Candidate Bank declaration action must be visible.",
                "KHAI BÁO CANDIDATE BANK V2" in visibleTexts
            )
            assertTrue(
                "G3 exact-target one-session manual forecast request must be visible.",
                "YÊU CẦU DỰ BÁO G3 · MỘT PHIÊN (SHADOW)" in visibleTexts
            )
            assertTrue(
                "G3 OOS report history must be visible as a separate read-only section.",
                "G3 · LỊCH SỬ OOS REPORT" in visibleTexts
            )
            assertTrue(
                "Manual G3 evaluation must remain absent; WorkManager owns post-draw evaluation.",
                "EVALUATION TỪ CANONICAL TRUE" !in visibleTexts
            )
            assertTrue(
                "P9 audit action must be exposed in the archive.",
                "KIỂM TRA RECEIPT / CHECKPOINT (P9)" in visibleTexts
            )
            assertTrue(
                "Canonical history coverage audit must be exposed as read-only.",
                "ĐỘ PHỦ LỊCH SỬ CHUẨN · READ-ONLY" in visibleTexts
            )
            assertTrue(
                "Canonical history coverage audit button must be visible.",
                "KIỂM TRA ĐỘ PHỦ LỊCH SỬ" in visibleTexts
            )

            // Exercise the real read-only D1 audit action and assert the 366-day
            // date previews are rendered separately from the descriptive 365-day panel.
            instrumentation.runOnMainSync {
                val historyAuditButton = findTextView(content, "KIỂM TRA ĐỘ PHỦ LỊCH SỬ")
                assertNotNull("D1 history coverage audit button is missing.", historyAuditButton)
                historyAuditButton!!.performClick()
            }

            val historyAuditDeadline = System.currentTimeMillis() + 10_000
            do {
                SystemClock.sleep(50)
                visibleTexts = mutableListOf()
                content = activity.findViewById<ViewGroup>(android.R.id.content)
                instrumentation.runOnMainSync { collectText(content, visibleTexts) }
            } while (
                !visibleTexts.any { it.startsWith("CỔNG LỊCH SỬ D1 / 366 NGÀY:") } &&
                System.currentTimeMillis() < historyAuditDeadline
            )
            assertTrue(
                "D1 audit must render its 366-day admission diagnostics.",
                visibleTexts.any { it.startsWith("CỔNG LỊCH SỬ D1 / 366 NGÀY:") }
            )
            assertTrue(
                "D1 audit must render the readiness reason and fingerprint.",
                visibleTexts.any {
                    it.contains("Automatic training history") && it.contains("fingerprint")
                }
            )
            assertTrue(
                "D1 audit must keep Training disabled regardless of the history gate result.",
                visibleTexts.any {
                    it.contains("không có nghĩa AI Training, Resume hoặc Promotion đã được bật")
                }
            )

            instrumentation.runOnMainSync {
                val auditButton = findTextView(content, "KIỂM TRA RECEIPT / CHECKPOINT (P9)")
                assertNotNull("P9 audit button is missing.", auditButton)
                auditButton!!.performClick()
            }

            val p9Deadline = System.currentTimeMillis() + 5_000
            do {
                SystemClock.sleep(50)
                visibleTexts = mutableListOf()
                content = activity.findViewById<ViewGroup>(android.R.id.content)
                instrumentation.runOnMainSync { collectText(content, visibleTexts) }
            } while (
                "KẾT QUẢ P9 · CHỈ ĐỌC" !in visibleTexts &&
                System.currentTimeMillis() < p9Deadline
            )
            assertTrue(
                "P9 audit button must call the registered read-only use case and render its report.",
                "KẾT QUẢ P9 · CHỈ ĐỌC" in visibleTexts
            )
            assertTrue(
                "P9 screen must explicitly state that it does not start training.",
                visibleTexts.any { it.contains("không khởi động Training") }
            )

            instrumentation.runOnMainSync {
                val homeTab = findTextView(content, "TRANG CHỦ")
                assertNotNull(homeTab)
                homeTab!!.performClick()
            }
            instrumentation.waitForIdleSync()
            visibleTexts = mutableListOf()
            content = activity.findViewById<ViewGroup>(android.R.id.content)
            instrumentation.runOnMainSync { collectText(content, visibleTexts) }
            assertEquals(
                "Returning home must preserve one global update action.",
                1,
                visibleTexts.count { it == "CẬP NHẬT TẤT CẢ TRÒ CHƠI" }
            )

            instrumentation.runOnMainSync {
                val settingsTab = findTextView(content, "CÀI ĐẶT")
                assertNotNull("Settings navigation item is missing.", settingsTab)
                settingsTab!!.performClick()
            }
            instrumentation.waitForIdleSync()
            visibleTexts = mutableListOf()
            content = activity.findViewById<ViewGroup>(android.R.id.content)
            instrumentation.runOnMainSync { collectText(content, visibleTexts) }
            assertTrue("Settings must show the platform security status card.",
                visibleTexts.contains("BẢO MẬT NỀN TẢNG"))
            assertTrue("Settings must surface HTTPS-only policy.",
                visibleTexts.any { it.contains("HTTPS-only") })
            assertTrue("Settings must explain the separate encrypted manual backup.",
                visibleTexts.any { it.contains("AES-256-GCM") })
            assertTrue("Settings must expose a device-side backup verification action.",
                "KIỂM TRA TỆP BACKUP TRÊN ĐIỆN THOẠI" in visibleTexts)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
        }
    }

    private fun findTextView(view: View, value: String): TextView? {
        if (view is TextView && view.text.toString().contains(value)) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findTextView(view.getChildAt(index), value)?.let { return it }
            }
        }
        return null
    }

    private fun collectText(view: View, output: MutableList<String>) {
        if (view is TextView) output += view.text.toString()
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) collectText(view.getChildAt(index), output)
        }
    }
}
