package com.lotosi.app.presentation

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DashboardSyncStatusRendererInstrumentationTest {

    @Test
    fun workerStatusDoesNotRebuildArchiveAndLatestStatusAppearsInSettings() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        instrumentation.runOnMainSync {
            val renderer = DashboardScreenRenderer(
                context = context,
                onUpdateAll = {},
                onRefreshArchive = {},
                onCreateBackup = {},
                onRestoreBackup = {},
                onAnalyzePairwiseOverlap = {},
                onAuditNeuralTraining = {},
                onRunStoredG3Oos = { _, _ -> }
            )

            val navigation = renderer.root.getChildAt(2) as LinearLayout
            val archiveTab = navigation.getChildAt(1)
            archiveTab.performClick()

            val scrollView = renderer.root.getChildAt(1) as ScrollView
            val pageContent = scrollView.getChildAt(0) as LinearLayout
            val archiveHeading = pageContent.getChildAt(0)

            renderer.updateGitHubDataPoolSyncStatus(
                "ĐÃ CẬP NHẬT: +200 Canonical, +400 evidence; tổng 1.000 bản ghi."
            )

            // Status events while Archive is visible must not rebuild its view tree.
            assertSame(archiveHeading, pageContent.getChildAt(0))

            val settingsTab = navigation.getChildAt(4)
            settingsTab.performClick()
            renderer.updateGitHubDataPoolSyncStatus(
                "ĐÃ CẬP NHẬT: +200 Canonical, +400 evidence; tổng 1.000 bản ghi."
            )

            assertTrue(
                "Settings must show the latest Data Pool worker result.",
                containsText(renderer.root, "ĐÃ CẬP NHẬT: +200 Canonical, +400 evidence; tổng 1.000 bản ghi.")
            )
        }
    }

    @Test
    fun archiveDoesNotRebuildForUnrelatedStateButRefreshesForArchiveProjectionChanges() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        instrumentation.runOnMainSync {
            val renderer = DashboardScreenRenderer(
                context = context,
                onUpdateAll = {},
                onRefreshArchive = {},
                onCreateBackup = {},
                onRestoreBackup = {},
                onAnalyzePairwiseOverlap = {},
                onAuditNeuralTraining = {},
                onRunStoredG3Oos = { _, _ -> }
            )
            val navigation = renderer.root.getChildAt(2) as LinearLayout
            navigation.getChildAt(1).performClick()
            val scrollView = renderer.root.getChildAt(1) as ScrollView
            val pageContent = scrollView.getChildAt(0) as LinearLayout
            val originalHeading = pageContent.getChildAt(0)

            renderer.render(
                DashboardUiState(
                    updateAll = UpdateAllGamesUiState(isRunning = true, completedSlots = 1)
                )
            )
            assertSame(
                "An Update All progress event is unrelated to the Archive projection.",
                originalHeading,
                pageContent.getChildAt(0)
            )

            renderer.render(
                DashboardUiState(
                    rawWebsiteCaptureInventory = RawWebsiteCaptureInventoryUiState(isLoading = true)
                )
            )
            assertNotSame(
                "A RAW inventory update must refresh the visible Archive projection.",
                originalHeading,
                pageContent.getChildAt(0)
            )
        }
    }

    private fun containsText(view: View, expected: String): Boolean {
        if (view is TextView && view.text.toString() == expected) return true
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                if (containsText(view.getChildAt(index), expected)) return true
            }
        }
        return false
    }
}
