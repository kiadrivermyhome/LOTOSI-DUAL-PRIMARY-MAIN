package com.lotosi.app.presentation

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lotosi.app.MainActivity
import org.junit.Assert.assertEquals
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
            var content = activity.findViewById<ViewGroup>(android.R.id.content)
            var visibleTexts = mutableListOf<String>()
            instrumentation.runOnMainSync { collectText(content, visibleTexts) }

            listOf(
                "Power 6/55",
                "Max 3D Pro",
                "Mega 6/45",
                "Max 3D",
                "Lotto 5/35"
            ).forEach { name ->
                assertTrue("Dashboard is missing product: $name", name in visibleTexts)
            }

            assertEquals(4, visibleTexts.count { it.endsWith(" · EVENING") })
            assertEquals(1, visibleTexts.count { it.endsWith(" · DAY_13") })
            assertEquals(1, visibleTexts.count { it.endsWith(" · NIGHT_21") })
            assertEquals(
                "Exactly one all-games update button must be visible.",
                1,
                visibleTexts.count { it == "CẬP NHẬT TẤT CẢ TRÒ CHƠI" }
            )
            assertTrue("Home destination must be visible.", visibleTexts.any { it.contains("TRANG CHỦ") })
            assertTrue("Archive destination must be visible.", visibleTexts.any { it.contains("KHO DỮ LIỆU") })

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
