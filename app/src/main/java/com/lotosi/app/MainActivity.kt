package com.lotosi.app

import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.lotosi.app.presentation.DashboardScreenRenderer
import com.lotosi.app.presentation.DashboardUiEvent
import com.lotosi.app.presentation.DashboardViewModel
import com.lotosi.app.presentation.DashboardViewModelFactory
import kotlinx.coroutines.launch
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
                app.container.p9NeuralTrainingAuditReport,
                app.container.backupCoordinator,
                app.container.backupRestoreCoordinator,
                app.container.readG3OosInventory,
                app.container.runStoredG3CandidateBankOos,
                app.container.readP6PairedReportInventory,
                app.container.readG3OosReportInventory,
                app.container.createG3SessionCandidateBank,
                app.container.freezeG3CandidateBankForecasts,
                app.container.runSixNumberShadowDiagnostic,
                app.container.inspectFeatureStoreInventory,
                app.container.inspectFeedbackReplayDataset,
                app.container.seedStandardFeatureCatalogs,
                app.container.freezeSixNumberShadowForecast,
                app.container.evaluateMaturedForecastReceipts,
                app.container.inspectP6PairedTrackInventory,
                app.container.runStoredP6PairedChampionChallenger,
                app.container.requestG3SessionForecast,
                app.container.auditCanonicalHistoryCoverage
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
            onAuditNeuralTraining = { viewModel.onEvent(DashboardUiEvent.AuditNeuralTraining) },
            onRunStoredG3Oos = { bankId, evaluationVersion ->
                viewModel.onEvent(DashboardUiEvent.RunStoredG3Oos(bankId, evaluationVersion))
            },
            onCreateG3CandidateBank = { productId, scope, startDate, endDate ->
                viewModel.onEvent(DashboardUiEvent.DeclareG3CandidateBank(productId, scope, startDate, endDate))
            },
            onFreezeG3Forecasts = { bankId ->
                viewModel.onEvent(DashboardUiEvent.FreezeG3Forecasts(bankId))
            },
            onRequestForecast = { productId, drawSlot ->
                viewModel.onEvent(DashboardUiEvent.RequestForecast(productId, drawSlot))
            },
            onRequestG3Forecast = { productId, scope ->
                viewModel.onEvent(DashboardUiEvent.RequestG3Forecast(productId, scope))
            },
            onAuditFeatureStore = {
                viewModel.onEvent(DashboardUiEvent.AuditFeatureStore)
            },
            onInspectFeedbackReplayDataset = {
                viewModel.onEvent(DashboardUiEvent.InspectFeedbackReplayDataset)
            },
            onAuditCanonicalHistoryCoverage = {
                viewModel.onEvent(DashboardUiEvent.AuditCanonicalHistoryCoverage)
            },
            onRunP6PairedComparison = { championId, challengerIds ->
                viewModel.onEvent(DashboardUiEvent.RunP6PairedComparison(championId, challengerIds))
            }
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

        val viewModel = requireNotNull(dashboardViewModel) {
            "LOTOSI dashboard ViewModel is not available."
        }
        lifecycleScope.launch {
            Toast.makeText(
                this@MainActivity,
                "Đang kiểm tra và khôi phục bản sao lưu LOTOSI...",
                Toast.LENGTH_SHORT
            ).show()
            val result = runCatching {
                viewModel.restoreBackup(source)
            }
            result.onSuccess { summary ->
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

        val viewModel = requireNotNull(dashboardViewModel) {
            "LOTOSI dashboard ViewModel is not available."
        }
        lifecycleScope.launch {
            Toast.makeText(
                this@MainActivity,
                "Đang tạo bản sao lưu LOTOSI...",
                Toast.LENGTH_SHORT
            ).show()
            val result = runCatching {
                viewModel.exportBackup(destination)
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
