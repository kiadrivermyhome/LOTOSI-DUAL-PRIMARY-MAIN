package com.lotosi.app.presentation

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lotosi.app.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Emulator UI smoke test for the six scheduled LOTOSI product/session rows.
 * No discovery button is pressed, so this test performs no provider network
 * request and must not write canonical history.
 */
@RunWith(AndroidJUnit4::class)
class DashboardLaunchInstrumentationTest {

    @Test
    fun dashboardLaunchesWithFiveProductsAndSixIndependentSessions() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        val activity = instrumentation.startActivitySync(intent) as MainActivity

        try {
            instrumentation.waitForIdleSync()

            val visibleTexts = mutableListOf<String>()
            instrumentation.runOnMainSync {
                val content = activity.findViewById<ViewGroup>(android.R.id.content)
                collectText(content, visibleTexts)
            }

            listOf(
                "Power 6/55",
                "Max 3D Pro",
                "Mega 6/45",
                "Max 3D",
                "Lotto 5/35"
            ).forEach { name ->
                assertTrue("Dashboard is missing product: $name", name in visibleTexts)
            }

            // Four products have one evening row; Lotto 5/35 has two
            // independent rows and must never be collapsed into one.
            assertEquals(4, visibleTexts.count { it.endsWith(" · EVENING") })
            assertEquals(1, visibleTexts.count { it.endsWith(" · DAY_13") })
            assertEquals(1, visibleTexts.count { it.endsWith(" · NIGHT_21") })

            assertEquals(6, visibleTexts.count { it == "Tìm kỳ quay mới nhất" })
            assertEquals(6, visibleTexts.count { it == "CHƯA KIỂM TRA" })

            // History-write control is intentionally hidden until discovery
            // returns an exact 2-of-3 candidate for that row.
            assertFalse("Refresh control must not appear before quorum discovery.",
                "Xác minh lại và cập nhật lịch sử" in visibleTexts)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
        }
    }

    private fun collectText(view: View, output: MutableList<String>) {
        if (view is TextView) output += view.text.toString()
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                collectText(view.getChildAt(index), output)
            }
        }
    }
}
