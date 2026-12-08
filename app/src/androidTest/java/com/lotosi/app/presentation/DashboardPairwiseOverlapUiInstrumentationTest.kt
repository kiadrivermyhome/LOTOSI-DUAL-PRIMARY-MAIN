package com.lotosi.app.presentation

import android.app.Instrumentation
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.result.contract.ActivityResultContracts
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lotosi.app.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the real Archive -> button -> ViewModel -> read-only pairwise
 * history query -> rendered-state path. The test uses the isolated CI app
 * database and does not write canonical history or trigger provider requests.
 */
@RunWith(AndroidJUnit4::class)
class DashboardPairwiseOverlapUiInstrumentationTest {

    @Test
    fun archiveActionRunsPairwiseAnalysisAndRendersAllApplicableGroups() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        val activity = instrumentation.startActivitySync(intent) as MainActivity

        try {
            instrumentation.waitForIdleSync()
            val content = activity.findViewById<ViewGroup>(android.R.id.content)

            instrumentation.runOnMainSync {
                val archiveTab = findNavigationItem(content, "KHO DỮ LIỆU")
                assertNotNull("Archive navigation item is missing.", archiveTab)
                archiveTab!!.performClick()
            }

            awaitUi(instrumentation, 10_000) {
                collectText(content).contains("THỐNG KÊ CẶP KẾT QUẢ A/B/C")
            }

            var visibleTexts = collectText(content)
            assertTrue("Analysis must be user-triggered, not automatic.",
                visibleTexts.any { it.contains("Chưa chạy phân tích.") })
            assertFalse("A/B/C results must not be fabricated before the user taps.",
                visibleTexts.any { it.startsWith("A · đúng 3 số:") })

            instrumentation.runOnMainSync {
                val analyzeButton = findButton(content, "PHÂN TÍCH LỊCH SỬ A/B/C")
                assertNotNull("Pairwise analysis button is missing.", analyzeButton)
                analyzeButton!!.performClick()
            }

            awaitUi(instrumentation, 20_000) {
                val texts = collectText(content)
                texts.any { it.startsWith("Tổng cặp thuộc các nhóm:") } &&
                    texts.any { it == "Power 6/55" } &&
                    texts.any { it == "Mega 6/45" } &&
                    texts.any { it == "Lotto 5/35" } &&
                    texts.any { it == "PHÂN TÍCH LỊCH SỬ A/B/C" }
            }

            visibleTexts = collectText(content)
            assertTrue("Archive must show the aggregate analysis.",
                visibleTexts.any { it.startsWith("A · đúng 3 số:") })
            assertTrue("A exact-match group must render.",
                visibleTexts.any { it.startsWith("A · đúng 3 số:") })
            assertTrue("B exact-match group must render.",
                visibleTexts.any { it.contains("B · đúng 4 số:") })
            assertTrue("C exact-match group must render.",
                visibleTexts.any { it == "C · đúng 5 số: 0 cặp" } ||
                    visibleTexts.any { it.startsWith("C · đúng 5 số:") })
            assertEquals(
                "SPECIAL 6/6 is displayed for Mega and Power only.",
                2,
                visibleTexts.count { it.startsWith("SPECIAL · đúng 6/6 số:") }
            )
            assertTrue(
                "The two Lotto sessions must be described as one comparison pool while retaining identities.",
                visibleTexts.any {
                    it.contains("LOTTO 5/35 dùng chung bể cho hai phiên 13h và 21h")
                }
            )
            assertFalse(
                "Analysis must finish and re-enable the action.",
                visibleTexts.contains("ĐANG PHÂN TÍCH...")
            )

            instrumentation.runOnMainSync {
                val statisticsTab = findNavigationItem(content, "THỐNG KÊ")
                assertNotNull("Statistics navigation item is missing.", statisticsTab)
                statisticsTab!!.performClick()
            }
            awaitUi(instrumentation, 10_000) {
                collectText(content).contains("CHI TIẾT KẾT QUẢ A – B – C")
            }
            visibleTexts = collectText(content)
            assertTrue("Date filters must be visible.",
                visibleTexts.any { it.startsWith("TỪ NGÀY") } &&
                    visibleTexts.any { it.startsWith("ĐẾN NGÀY") })
            assertTrue("CSV export action must be visible.",
                visibleTexts.contains("XUẤT DANH SÁCH CSV"))

            val contract = ActivityResultContracts.CreateDocument("text/csv")
            val expectedCreateIntent = contract.createIntent(context, "LOTOSI_ABC_results.csv")
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, expectedCreateIntent.action)
            assertEquals("text/csv", expectedCreateIntent.type)
            assertEquals(
                "LOTOSI_ABC_results.csv",
                expectedCreateIntent.getStringExtra(Intent.EXTRA_TITLE)
            )

            val pendingDirectory = java.io.File(context.cacheDir, "pending_pairwise_csv")
            pendingDirectory.listFiles()?.forEach { it.delete() }
            instrumentation.runOnMainSync {
                val exportButton = findButton(content, "XUẤT DANH SÁCH CSV")
                assertNotNull("CSV export button must exist even when no A/B/C rows are available.", exportButton)
                assertTrue("CSV export must remain actionable for an empty result set.", exportButton!!.isEnabled)
                exportButton.performClick()
            }

            awaitUi(instrumentation, 5_000) {
                pendingDirectory.listFiles()?.any { it.isFile && it.extension == "csv" } == true
            }
            val pendingCsv = pendingDirectory.listFiles()
                ?.singleOrNull { it.isFile && it.extension == "csv" }
            assertNotNull("Tapping CSV must create one private pending document before opening the system picker.", pendingCsv)
            val csvText = pendingCsv!!.readText(Charsets.UTF_8)
            assertTrue("An empty result set must export the static CSV header.", csvText.startsWith("product,category,matching_count,matching_numbers"))
            assertEquals(
                "No fabricated data rows may be written when no A/B/C pairs are present.",
                1,
                csvText.split("\r\n").size
            )
            assertTrue("The pending CSV must be non-empty.", pendingCsv.length() > 0)

            // Cancel the open system picker. MainActivity must clean up its pending
            // private file after receiving the null ActivityResult.
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            awaitUi(instrumentation, 5_000) {
                !pendingCsv.exists() && activity.hasWindowFocus()
            }
            assertTrue("Period statistics table must be visible.",
                visibleTexts.contains("THỐNG KÊ THEO GIAI ĐOẠN"))
            assertTrue("Recent A/B/C trend panel must be visible, including its empty state.",
                visibleTexts.any { it.startsWith("XU HƯỚNG TỶ LỆ · 10 KỲ ĐÍCH") })
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
        }
    }

    private fun awaitUi(
        instrumentation: Instrumentation,
        timeoutMs: Long,
        condition: () -> Boolean
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            if (condition()) return
            SystemClock.sleep(75)
        }
        throw AssertionError("Timed out waiting for the expected LOTOSI UI state.")
    }

    private fun collectText(view: View, output: MutableList<String> = mutableListOf()): List<String> {
        if (view is TextView) output += view.text.toString()
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                collectText(view.getChildAt(index), output)
            }
        }
        return output
    }

    private fun findNavigationItem(content: ViewGroup, value: String): TextView? {
        val dashboardRoot = content.getChildAt(0) as? ViewGroup ?: return null
        val navigationBar = dashboardRoot.getChildAt(dashboardRoot.childCount - 1) as? ViewGroup
            ?: return null
        return findTextView(navigationBar, value)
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

    private fun findButton(view: View, value: String): Button? {
        if (view is Button && view.text.toString() == value) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findButton(view.getChildAt(index), value)?.let { return it }
            }
        }
        return null
    }
}
