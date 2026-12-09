package com.lotosi.app

import android.app.AlertDialog
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.lotosi.app.data.LOTOSIBackupDocumentStore
import com.lotosi.app.presentation.DashboardScreenRenderer
import com.lotosi.app.presentation.PairwiseCsvDocumentWriter
import com.lotosi.app.presentation.PendingPairwiseCsvFileStore
import com.lotosi.app.presentation.DashboardUiEvent
import com.lotosi.app.presentation.DashboardViewModel
import com.lotosi.app.presentation.DashboardViewModelFactory
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var dashboardViewModel: DashboardViewModel? = null
    private var pendingPairwiseCsvPath: String? = null
    private val pairwiseCsvFileStore by lazy { PendingPairwiseCsvFileStore(cacheDir) }

    private val savePairwiseCsvLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
            val pendingPath = pendingPairwiseCsvPath
            pendingPairwiseCsvPath = null
            if (uri == null) {
                pairwiseCsvFileStore.delete(pendingPath)
            } else {
                try {
                    val csv = pairwiseCsvFileStore.read(pendingPath)
                        ?: throw IllegalStateException("Dữ liệu CSV tạm không còn khả dụng. Vui lòng xuất lại.")
                    contentResolver.openOutputStream(uri)?.use { output ->
                        PairwiseCsvDocumentWriter.write(output, csv)
                    } ?: throw IllegalStateException("Không mở được tệp CSV để ghi.")
                    Toast.makeText(this, "Đã xuất danh sách A/B/C dạng CSV.", Toast.LENGTH_LONG).show()
                } catch (error: Exception) {
                    Toast.makeText(
                        this,
                        "Xuất CSV thất bại: " + (error.message ?: "Không rõ nguyên nhân"),
                        Toast.LENGTH_LONG
                    ).show()
                } finally {
                    pairwiseCsvFileStore.delete(pendingPath)
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingPairwiseCsvPath = savedInstanceState?.getString(STATE_PENDING_PAIRWISE_CSV_PATH)

        window.statusBarColor = Color.rgb(3, 11, 29)
        window.navigationBarColor = Color.rgb(3, 11, 29)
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
                app.container.auditCanonicalHistoryCoverage,
                app.container.runLottoFiveThirtyFiveShadowDiagnostic,
                app.container.freezeLottoFiveThirtyFiveShadowForecast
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
            onRequestLottoForecast = { drawSlot ->
                viewModel.onEvent(DashboardUiEvent.RequestLottoForecast(drawSlot))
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
            onExportPairwiseCsv = { csv -> requestPairwiseCsvExport(csv) },
            onRunP6PairedComparison = { championId, challengerIds ->
                viewModel.onEvent(DashboardUiEvent.RunP6PairedComparison(championId, challengerIds))
            },
            onInspectBackupFile = { inspectBackupFileOnDevice() }
        )
        setContentView(screen.root)

        lifecycleScope.launch {
            viewModel.uiState.collect(screen::render)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingPairwiseCsvPath?.let { outState.putString(STATE_PENDING_PAIRWISE_CSV_PATH, it) }
        super.onSaveInstanceState(outState)
    }

    private fun requestPairwiseCsvExport(csv: String) {
        val previousPath = pendingPairwiseCsvPath
        pendingPairwiseCsvPath = null
        pairwiseCsvFileStore.delete(previousPath)

        var newPath: String? = null
        try {
            newPath = pairwiseCsvFileStore.save(csv)
            pendingPairwiseCsvPath = newPath
            savePairwiseCsvLauncher.launch("LOTOSI_ABC_results.csv")
        } catch (error: Exception) {
            pendingPairwiseCsvPath = null
            pairwiseCsvFileStore.delete(newPath)
            Toast.makeText(
                this,
                "Không thể chuẩn bị tệp CSV: " + (error.message ?: "Không rõ nguyên nhân"),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun requestBackupDestination() {
        val passwordInput = createPasswordInput("Mật khẩu tối thiểu 8 chữ số (0–9)")
        val confirmationInput = createPasswordInput("Nhập lại mật khẩu")
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(4))
            addView(passwordInput)
            addView(confirmationInput, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) })
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Mã hóa bản sao lưu LOTOSI")
            .setMessage("Tệp luôn được lưu tại Download/LOTOSI/LOTOSI_BACKUP.lotosi. Hãy giữ mật khẩu để phục hồi.")
            .setView(fields)
            .setNegativeButton("Hủy", null)
            .setPositiveButton("Sao lưu", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val password = passwordInput.copyPassword()
                val confirmation = confirmationInput.copyPassword()
                when {
                    password.size < 8 || password.size > 128 || !password.all { it in '0'..'9' } -> {
                        password.fill('\u0000')
                        confirmation.fill('\u0000')
                        passwordInput.error = "Mật khẩu phải có ít nhất 8 chữ số (chỉ dùng 0–9)."
                    }
                    !password.contentEquals(confirmation) -> {
                        password.fill('\u0000')
                        confirmation.fill('\u0000')
                        confirmationInput.error = "Mật khẩu xác nhận không khớp."
                    }
                    else -> {
                        confirmation.fill('\u0000')
                        dialog.dismiss()
                        performBackup(password)
                    }
                }
            }
        }
        dialog.setOnDismissListener {
            passwordInput.text?.clear()
            confirmationInput.text?.clear()
        }
        dialog.show()
    }

    private fun requestBackupSource() {
        val passwordInput = createPasswordInput("Nhập ít nhất 8 chữ số mật khẩu")
        val dialog = AlertDialog.Builder(this)
            .setTitle("Khôi phục LOTOSI")
            .setMessage("Chỉ đọc tệp cố định Download/LOTOSI/LOTOSI_BACKUP.lotosi. Nhập đúng mật khẩu để giải mã.")
            .setView(passwordInput)
            .setNegativeButton("Hủy", null)
            .setPositiveButton("Khôi phục", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val password = passwordInput.copyPassword()
                if (password.size < 8 || password.size > 128 || !password.all { it in '0'..'9' }) {
                    password.fill('\u0000')
                    passwordInput.error = "Mật khẩu phải có ít nhất 8 chữ số (chỉ dùng 0–9)."
                } else {
                    dialog.dismiss()
                    performRestore(password)
                }
            }
        }
        dialog.setOnDismissListener { passwordInput.text?.clear() }
        dialog.show()
    }

    private fun performBackup(password: CharArray) {
        val viewModel = requireNotNull(dashboardViewModel) {
            "LOTOSI dashboard ViewModel is not available."
        }
        lifecycleScope.launch {
            try {
                val backupStore = LOTOSIBackupDocumentStore(applicationContext)
                val summary = backupStore.writeFixedBackup { output ->
                    viewModel.exportBackup(output, password)
                }
                val storedFile = backupStore.inspectFixedBackup()
                check(
                    storedFile.isUnique &&
                        storedFile.byteCount == summary.archiveBytes &&
                        storedFile.sha256 == summary.archiveSha256
                ) {
                    "Tệp backup chưa được xác minh khi đọc lại từ Download/LOTOSI trên điện thoại."
                }
                val applicationFileCount = summary.entries.count { it.path.startsWith("app_files/") }
                val databaseIncluded = summary.entries.any {
                    it.path == "database/lotosi-canonical-history.db"
                }
                val checkpointIncluded = summary.entries.any {
                    it.path.startsWith("shared_prefs/")
                }
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("SAO LƯU LOTOSI HOÀN TẤT")
                    .setMessage(
                        "Tệp trên điện thoại: ĐÃ ĐỌC LẠI VÀ XÁC MINH SHA-256\n" +
                            "Vị trí: Download/LOTOSI/LOTOSI_BACKUP.lotosi\n" +
                            "Dung lượng trên điện thoại: ${storedFile.byteCount} byte\n" +
                            "Tệp dữ liệu bên trong gói: ${summary.fileCount}\n" +
                            "Tệp có SHA-256 trong manifest: ${summary.entries.size}/${summary.fileCount}\n" +
                            "Tệp ứng dụng: $applicationFileCount\n" +
                            "Cơ sở dữ liệu SQLite: ${if (databaseIncluded) "Có" else "Không"}\n" +
                            "Checkpoint đồng bộ: ${if (checkpointIncluded) "Có" else "Không"}\n" +
                            "Dung lượng gói mã hóa: ${summary.archiveBytes / 1024} KB\n" +
                            "SHA-256: ${summary.archiveSha256}\n\n" +
                            "Download/LOTOSI/LOTOSI_BACKUP.lotosi"
                    )
                    .setPositiveButton("ĐÓNG", null)
                    .show()
            } catch (error: Exception) {
                val detail = error.message?.take(160) ?: "Không rõ nguyên nhân"
                Toast.makeText(this@MainActivity, "Sao lưu thất bại: $detail", Toast.LENGTH_LONG).show()
            } finally {
                password.fill('\u0000')
            }
        }
    }

    private fun inspectBackupFileOnDevice() {
        lifecycleScope.launch {
            try {
                val status = LOTOSIBackupDocumentStore(applicationContext).inspectFixedBackup()
                val details = when {
                    status.matchCount == 0 ->
                        "KHÔNG TÌM THẤY TỆP BACKUP\n\nKhông có ${LOTOSIBackupDocumentStore.BACKUP_FILE_NAME} trong Download/LOTOSI."
                    status.matchCount > 1 ->
                        "PHÁT HIỆN TỆP TRÙNG\n\nTìm thấy ${status.matchCount} tệp cùng tên. LOTOSI không tự chọn tệp để tránh khôi phục nhầm."
                    !status.isUnique ->
                        "KHÔNG XÁC MINH ĐƯỢC\n\nKhông thể đọc lại đầy đủ tệp backup từ điện thoại."
                    else ->
                        "TỆP BACKUP ĐANG CÓ TRÊN ĐIỆN THOẠI\n\n" +
                            "Đường dẫn: Download/LOTOSI/${LOTOSIBackupDocumentStore.BACKUP_FILE_NAME}\n" +
                            "Dung lượng đọc lại: ${status.byteCount} byte\n" +
                            "SHA-256: ${status.sha256}\n" +
                            "Thời điểm sửa: ${status.modifiedAtEpochSeconds?.let { java.time.Instant.ofEpochSecond(it).toString() } ?: "Không có metadata"}"
                }
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(if (status.isUnique) "KIỂM TRA BACKUP" else "BACKUP CHƯA SẴN SÀNG")
                    .setMessage(details)
                    .setPositiveButton("ĐÓNG", null)
                    .show()
            } catch (error: Exception) {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("KHÔNG KIỂM TRA ĐƯỢC BACKUP")
                    .setMessage(error.message ?: "Không đọc được kho Download/LOTOSI.")
                    .setPositiveButton("ĐÓNG", null)
                    .show()
            }
        }
    }

    private fun performRestore(password: CharArray) {
        val viewModel = requireNotNull(dashboardViewModel) {
            "LOTOSI dashboard ViewModel is not available."
        }
        lifecycleScope.launch {
            try {
                val summary = LOTOSIBackupDocumentStore(applicationContext)
                    .readFixedBackup { input ->
                        viewModel.restoreBackup(input, password)
                    }
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("KHÔI PHỤC LOTOSI HOÀN TẤT")
                    .setMessage(
                        "Tệp nội dung đã kiểm tra SHA-256: ${summary.recoverableFileCount}\n" +
                            "Tệp ứng dụng trong gói: ${summary.applicationFileCount}\n" +
                            "Tệp ứng dụng mới phục hồi: ${summary.filesRestored}\n" +
                            "Tệp ứng dụng đã có sẵn, nội dung trùng khớp: ${summary.filesAlreadyPresent}\n" +
                            "Cơ sở dữ liệu SQLite: ${if (summary.databaseRestored) "Đã phục hồi" else "Chưa phục hồi"}\n" +
                            "Bản ghi kết quả: ${summary.recordCount}\n" +
                            "Liên kết Evidence: ${summary.evidenceReferenceCount}\n" +
                            "Nhật ký đối chiếu: ${summary.auditAttemptCount}\n" +
                            "Checkpoint đồng bộ: ${if (summary.syncCheckpointIncluded) "Có trong gói" else "Không có trong gói"}\n" +
                            "SHA-256 gói: ${summary.archiveSha256}"
                    )
                    .setPositiveButton("ĐÓNG", null)
                    .show()
            } catch (error: Exception) {
                val presentation = LOTOSIBackupRestoreErrorMessage.from(error)
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(presentation.title)
                    .setMessage(presentation.message)
                    .setPositiveButton(
                        if (presentation.isWrongPassword) "NHẬP LẠI MẬT KHẨU" else "THỬ LẠI"
                    ) { _, _ -> requestBackupSource() }
                    .setNegativeButton("ĐÓNG", null)
                    .show()
            } finally {
                password.fill('\u0000')
            }
        }
    }

    private fun createPasswordInput(hintText: String): EditText = EditText(this).apply {
        hint = hintText
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        setSingleLine(true)
        importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
    }

    private fun EditText.copyPassword(): CharArray {
        val editable = text ?: return CharArray(0)
        return CharArray(editable.length).also { result ->
            editable.getChars(0, editable.length, result, 0)
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val STATE_PENDING_PAIRWISE_CSV_PATH = "state_pending_pairwise_csv_path"
    }
}
