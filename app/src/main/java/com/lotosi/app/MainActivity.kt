package com.lotosi.app

import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.lotosi.app.data.LOTOSIBackupCoordinator
import com.lotosi.app.data.LOTOSIBackupRestoreCoordinator
import com.lotosi.app.presentation.DashboardScreenRenderer
import com.lotosi.app.presentation.DashboardUiEvent
import com.lotosi.app.presentation.DashboardViewModel
import com.lotosi.app.presentation.DashboardViewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val createBackupDocument = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        handleBackupDestination(uri)
    }

    private val openBackupDocument = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        handleRestoreSource(uri)
    }

    private var dashboardViewModel: DashboardViewModel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.rgb(7, 18, 42)
        window.navigationBarColor = Color.rgb(7, 18, 42)
        window.decorView.systemUiVisibility = 0

        val app = application as LOTOSIApplication
        val viewModel = ViewModelProvider(
            this,
            DashboardViewModelFactory(
                app.container.getProductCatalog,
                app.container.updateAllGamesCoordinator,
                app.container.getDashboardArchiveOverview,
                app.container.clock,
                app.container.readCanonicalPairwiseOverlapHistory,
                app.container.p9NeuralTrainingAuditReport
            )
        )[DashboardViewModel::class.java]

        dashboardViewModel = viewModel
        val screen = DashboardScreenRenderer(
            context = this,
            onUpdateAll = { viewModel.onEvent(DashboardUiEvent.UpdateAllGames) },
            onRefreshArchive = { viewModel.onEvent(DashboardUiEvent.RefreshArchive) },
            onCreateBackup = { requestBackupDestination() },
            onRestoreBackup = { requestBackupSource() },
            onAnalyzePairwiseOverlap = { viewModel.onEvent(DashboardUiEvent.AnalyzePairwiseOverlap) },
            onAuditNeuralTraining = { viewModel.onEvent(DashboardUiEvent.AuditNeuralTraining) }
        )
        setContentView(screen.root)

        lifecycleScope.launch {
            viewModel.uiState.collect(screen::render)
        }
    }

    private fun requestBackupDestination() {
        val timestamp = LocalDateTime.now().format(
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT)
        )
        createBackupDocument.launch("LOTOSI_BACKUP_$timestamp.zip")
    }

    private fun requestBackupSource() {
        openBackupDocument.launch(arrayOf("application/zip", "application/octet-stream"))
    }

    private fun handleRestoreSource(source: Uri?) {
        if (source == null) {
            Toast.makeText(this, "Đã hủy khôi phục bản sao lưu.", Toast.LENGTH_SHORT).show()
            return
        }

        val historyRepository = (application as LOTOSIApplication)
            .container.canonicalDrawHistoryRepository
        lifecycleScope.launch {
            Toast.makeText(
                this@MainActivity,
                "Đang kiểm tra và khôi phục bản sao lưu LOTOSI...",
                Toast.LENGTH_SHORT
            ).show()
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    LOTOSIBackupRestoreCoordinator(this@MainActivity, historyRepository)
                        .restoreFrom(source)
                }
            }
            result.onSuccess { summary ->
                dashboardViewModel?.onEvent(DashboardUiEvent.RefreshArchive)
                val message = "Khôi phục thành công · " + summary.recordCount +
                    " bản ghi · " + summary.evidenceReferenceCount + " liên kết Evidence"
                Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
            }.onFailure { error ->
                val detail = error.message?.take(160) ?: "Không rõ nguyên nhân"
                Toast.makeText(
                    this@MainActivity,
                    "Không khôi phục: $detail",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun handleBackupDestination(destination: Uri?) {
        if (destination == null) {
            Toast.makeText(this, "Đã hủy tạo bản sao lưu.", Toast.LENGTH_SHORT).show()
            return
        }

        val historyRepository = (application as LOTOSIApplication)
            .container.canonicalDrawHistoryRepository
        lifecycleScope.launch {
            Toast.makeText(
                this@MainActivity,
                "Đang tạo bản sao lưu LOTOSI...",
                Toast.LENGTH_SHORT
            ).show()
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    LOTOSIBackupCoordinator(this@MainActivity, historyRepository)
                        .exportTo(destination)
                }
            }
            result.onSuccess { summary ->
                Toast.makeText(
                    this@MainActivity,
                    "Đã sao lưu ${summary.fileCount} tệp · ${summary.archiveBytes / 1024} KB",
                    Toast.LENGTH_LONG
                ).show()
            }.onFailure { error ->
                val detail = error.message?.take(120) ?: "Không rõ nguyên nhân"
                Toast.makeText(
                    this@MainActivity,
                    "Sao lưu thất bại: $detail",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
}
