package com.lotosi.app

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.lotosi.app.data.LOTOSIBackupDocumentStore
import com.lotosi.app.presentation.DashboardScreenRenderer
import com.lotosi.app.presentation.PairwiseCsvDocumentWriter
import com.lotosi.app.presentation.PendingPairwiseCsvFileStore
import com.lotosi.app.presentation.DashboardUiEvent
import com.lotosi.app.presentation.DashboardViewModel
import com.lotosi.app.presentation.DashboardViewModelFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var dashboardViewModel: DashboardViewModel? = null
    private var pendingPairwiseCsvPath: String? = null
    private var backupRestoreBusy = false
    private var dataPoolSyncActive = false
    private var dataPoolSyncRetryable = false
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

        // API 35+ enforces edge-to-edge for targetSdk 35; handle safe areas in the root view.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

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
                app.container.freezeLottoFiveThirtyFiveShadowForecast,
                app.container.rawWebsiteCaptureInventory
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
            onInspectBackupFile = { inspectBackupFileOnDevice() },
            githubSyncConfigured = app.container.githubDeviceAuthRepository.isConfigured,
            githubSyncAuthorized = app.container.githubDeviceAuthRepository.isAuthorized(),
            onConnectGitHubSync = { connectGitHubSync() },
            onAuditRawWebsiteCaptureInventory = {
                viewModel.onEvent(DashboardUiEvent.AuditRawWebsiteCaptureInventory)
            }
        )
        setContentView(screen.root)
        ViewCompat.setOnApplyWindowInsetsListener(screen.root) { view, insets ->
            val safeInsets = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(
                safeInsets.left,
                safeInsets.top,
                safeInsets.right,
                safeInsets.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(screen.root)

        lifecycleScope.launch {
            viewModel.uiState.collect(screen::render)
        }
        WorkManager.getInstance(this)
            .getWorkInfosForUniqueWorkLiveData(
                com.lotosi.app.data.LOTOSIDataPoolBootstrapScheduler.UNIQUE_WORK_NAME
            )
            .observe(this) { workInfos ->
                val currentWork = workInfos.orEmpty()
                val hasRunningWork = currentWork.any {
                    it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.BLOCKED
                }
                val queuedWork = currentWork.firstOrNull { it.state == WorkInfo.State.ENQUEUED }
                val retryableQueue = queuedWork?.progress?.getString("data_pool_status") == "RETRY"
                val allTerminal = currentWork.isNotEmpty() && currentWork.all {
                    it.state == WorkInfo.State.SUCCEEDED ||
                        it.state == WorkInfo.State.FAILED ||
                        it.state == WorkInfo.State.CANCELLED
                }

                when {
                    hasRunningWork -> {
                        dataPoolSyncActive = true
                        dataPoolSyncRetryable = false
                    }
                    retryableQueue -> {
                        dataPoolSyncActive = false
                        dataPoolSyncRetryable = true
                    }
                    queuedWork != null -> {
                        // A queued request left by an earlier app process may be
                        // stale. Offer one explicit replacement. Once this
                        // Activity submits it, keep the button locked until the
                        // worker runs or reports a retry/final state.
                        dataPoolSyncRetryable = !dataPoolSyncActive
                    }
                    allTerminal -> {
                        dataPoolSyncActive = false
                        dataPoolSyncRetryable = currentWork.any {
                            it.state == WorkInfo.State.FAILED
                        }
                    }
                    else -> {
                        dataPoolSyncActive = false
                        dataPoolSyncRetryable = false
                    }
                }
                screen.updateGitHubDataPoolSyncStatus(formatDataPoolSyncStatus(workInfos))
            }
    }

    private fun formatDataPoolSyncStatus(workInfos: List<WorkInfo>?): String {
        val info = workInfos
            ?.firstOrNull { it.state != WorkInfo.State.SUCCEEDED &&
                it.state != WorkInfo.State.FAILED &&
                it.state != WorkInfo.State.CANCELLED
            } ?: workInfos?.firstOrNull()
            ?: return "Chưa có yêu cầu đồng bộ Data Pool."

        val progressStatus = info.progress.getString("data_pool_status")
        val progressError = info.progress.getString("data_pool_error")
        val outputStatus = info.outputData.getString("data_pool_status")
        val outputMessage = info.outputData.getString("data_pool_message")
            ?: info.outputData.getString("data_pool_error")
        val attempt = info.runAttemptCount

        return when (info.state) {
            WorkInfo.State.ENQUEUED -> {
                if (progressStatus == "RETRY") {
                    "CHỜ THỬ LẠI (lần thử $attempt): ${progressError ?: "Lỗi tạm thời chưa rõ nguyên nhân."}"
                } else if (dataPoolSyncRetryable) {
                    "YÊU CẦU CŨ ĐANG BỊ TREO Ở HÀNG ĐỢI. Nhấn nút tải một lần để thay thế và chạy lại."
                } else {
                    "ĐÃ XẾP HÀNG TẢI DATA POOL ƯU TIÊN. Worker đang được hệ thống khởi chạy."
                }
            }
            WorkInfo.State.RUNNING -> when (progressStatus) {
                "STARTING" -> "ĐANG KHỞI TẠO WORKER DATA POOL..."
                "FETCHING_RELEASE" -> "ĐANG KẾT NỐI GITHUB VÀ ĐỌC MANIFEST..."
                "VERIFYING_AND_IMPORTING" -> "ĐANG XÁC MINH SHA-256 VÀ APPEND SQLITE..."
                else -> "ĐANG TẢI, XÁC MINH SHA-256 VÀ APPEND DATA POOL..."
            }
            WorkInfo.State.SUCCEEDED -> when (outputStatus) {
                "INSTALLED" -> "ĐÃ NHẬP DATA POOL: ${info.outputData.getInt("canonical_record_count", 0)} bản ghi Canonical."
                "UPDATED" -> "ĐÃ CẬP NHẬT: +${info.outputData.getInt("canonical_records_added", 0)} Canonical, " +
                    "+${info.outputData.getInt("evidence_references_added", 0)} evidence; tổng " +
                    "${info.outputData.getInt("canonical_record_count", 0)} bản ghi."
                "ALREADY_CURRENT" -> "KHO ĐÃ Ở PHIÊN BẢN DATA POOL MỚI NHẤT."
                "NO_PUBLISHED_POOL" -> outputMessage ?: "CHƯA CÓ DATA POOL ĐƯỢC CÔNG BỐ."
                else -> "ĐÃ HOÀN TẤT TÁC VỤ DATA POOL."
            }
            WorkInfo.State.FAILED -> "THẤT BẠI: ${outputMessage ?: "Worker Data Pool kết thúc lỗi, cần xem log."}"
            WorkInfo.State.CANCELLED -> "ĐÃ HỦY YÊU CẦU ĐỒNG BỘ DATA POOL."
            WorkInfo.State.BLOCKED -> "ĐANG CHỜ TÁC VỤ PHỤ THUỘC."
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingPairwiseCsvPath?.let { outState.putString(STATE_PENDING_PAIRWISE_CSV_PATH, it) }
        super.onSaveInstanceState(outState)
    }

    private fun connectGitHubSync() {
        if (dataPoolSyncActive) {
            Toast.makeText(
                this,
                "Data Pool đang được tải hoặc nhập. Không nhấn lại để tránh hủy lượt hiện tại.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        if (dataPoolSyncRetryable) {
            dataPoolSyncRetryable = false
            dataPoolSyncActive = true
            com.lotosi.app.data.LOTOSIDataPoolBootstrapScheduler.syncNow(this)
            Toast.makeText(
                this,
                "Đã yêu cầu thử lại Data Pool ngay. Xem trạng thái và thông báo lỗi thực tế trong Cài đặt.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val application = application as LOTOSIApplication
        val auth = application.container.githubDeviceAuthRepository
        if (!auth.isConfigured) {
            // Public Release downloads do not require GitHub App Device Flow.
            // Keep the button useful before the App Client ID is configured.
            dataPoolSyncActive = true
            com.lotosi.app.data.LOTOSIDataPoolBootstrapScheduler.syncNow(this)
            Toast.makeText(
                this,
                "Đã gửi yêu cầu tải Data Pool công khai. Xem trạng thái và kết quả ngay bên dưới thẻ GitHub.",
                Toast.LENGTH_LONG
            ).show()
            val setup = AlertDialog.Builder(this)
                .setTitle("TẢI DATA POOL CÔNG KHAI")
                .setMessage(
                    "LOTOSI đã xếp hàng tải Release data-pool-current công khai. Không cần GitHub App Client ID cho chiều tải GitHub → điện thoại.\n\n" +
                        "Muốn liên kết thiết bị và đồng bộ hai chiều, cần cấu hình GitHub App Client ID công khai (không phải private key hay client secret), bật Device Flow và build lại APK.\n\n" +
                        "Hướng dẫn: docs/GITHUB_DEVICE_SYNC_SETUP.md"
                )
                .setPositiveButton("MỞ HƯỚNG DẪN") { _, _ ->
                    runCatching {
                        startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/blob/main/docs/GITHUB_DEVICE_SYNC_SETUP.md")
                            )
                        )
                    }.onFailure {
                        Toast.makeText(this, "Không mở được trình duyệt.", Toast.LENGTH_LONG).show()
                    }
                }
                .setNegativeButton("ĐÓNG", null)
                .create()
            setup.setOnShowListener { applyBackupDialogStyle(setup) }
            setup.show()
            return
        }

        if (auth.isAuthorized()) {
            dataPoolSyncActive = true
            com.lotosi.app.data.LOTOSIDataPoolBootstrapScheduler.syncNow(this)
            com.lotosi.app.data.LOTOSIDeviceSyncScheduler.ensurePeriodic(this)
            Toast.makeText(
                this,
                "Đã đưa yêu cầu tải/đồng bộ Data Pool vào hàng đợi. LOTOSI sẽ xác minh SHA-256 và append dữ liệu, không ghi đè lịch sử.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        lifecycleScope.launch {
            try {
                val authorization = auth.startDeviceAuthorization()
                val panel = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(24), dp(8), dp(24), dp(8))
                }
                panel.addView(
                    TextView(this@MainActivity).apply {
                        text = "Mở GitHub và nhập mã xác nhận sau:"
                        textSize = 14f
                    }
                )
                panel.addView(
                    TextView(this@MainActivity).apply {
                        text = authorization.userCode
                        textSize = 28f
                        typeface = android.graphics.Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                        setPadding(0, dp(14), 0, dp(14))
                    }
                )
                panel.addView(
                    TextView(this@MainActivity).apply {
                        text = authorization.verificationUri
                        textSize = 13f
                    }
                )
                val status = TextView(this@MainActivity).apply {
                    text = "Đang chờ xác nhận…"
                    textSize = 12f
                    setPadding(0, dp(12), 0, 0)
                }
                panel.addView(status)

                var pollJob: kotlinx.coroutines.Job? = null
                var authorizationFinished = false
                val dialog = AlertDialog.Builder(this@MainActivity)
                    .setTitle("Liên kết LOTOSI với GitHub")
                    .setMessage("Mã có hiệu lực khoảng ${authorization.expiresInSeconds / 60} phút.")
                    .setView(panel)
                    .setPositiveButton("MỞ GITHUB", null)
                    .setNegativeButton("HỦY", null)
                    .create()
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        runCatching {
                            startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(authorization.verificationUri))
                            )
                        }.onFailure {
                            Toast.makeText(
                                this@MainActivity,
                                "Không mở được trình duyệt. Hãy mở GitHub và nhập mã bằng tay.",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
                dialog.setOnCancelListener {
                    if (!authorizationFinished) pollJob?.cancel()
                }
                dialog.setOnDismissListener {
                    if (!authorizationFinished) pollJob?.cancel()
                }
                dialog.show()

                pollJob = lifecycleScope.launch {
                    try {
                        auth.waitForDeviceAuthorization(authorization) { message ->
                            runOnUiThread { status.text = message }
                        }
                        authorizationFinished = true
                        status.text = "GitHub đã xác nhận. Đang xác thực Data Pool và bật đồng bộ tự động…"
                        dataPoolSyncActive = true
                        com.lotosi.app.data.LOTOSIDataPoolBootstrapScheduler.retryAfterAuthorization(this@MainActivity)
                        com.lotosi.app.data.LOTOSIDeviceSyncScheduler.ensurePeriodic(this@MainActivity)
                        com.lotosi.app.data.LOTOSIDeviceSyncScheduler.syncNow(this@MainActivity)
                        Toast.makeText(
                            this@MainActivity,
                            "Liên kết GitHub thành công. LOTOSI sẽ tự đồng bộ khi có dữ liệu và mạng.",
                            Toast.LENGTH_LONG
                        ).show()
                        dialog.dismiss()
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        authorizationFinished = true
                        dialog.dismiss()
                        Toast.makeText(
                            this@MainActivity,
                            "Kết nối GitHub thất bại: ${error.message ?: "Không rõ nguyên nhân"}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } catch (error: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    "Không khởi tạo được GitHub Device Flow: ${error.message ?: "Không rõ nguyên nhân"}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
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
            applyBackupDialogStyle(dialog)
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
            applyBackupDialogStyle(dialog)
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
        if (backupRestoreBusy) {
            password.fill('\u0000')
            return
        }
        backupRestoreBusy = true
        val progress = createBackupProgressDialog(
            "ĐANG SAO LƯU LOTOSI",
            "Đang chụp dữ liệu, tạo manifest, mã hóa và xác minh tệp trong Download/LOTOSI.\nKhông đóng ứng dụng."
        )
        progress.show()
        lifecycleScope.launch {
            try {
                val viewModel = requireNotNull(dashboardViewModel) {
                    "LOTOSI dashboard ViewModel is not available."
                }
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
                    "Tệp backup chưa được đọc lại và xác minh SHA-256 từ Download/LOTOSI."
                }

                val applicationFileCount = summary.entries.count {
                    it.path.startsWith("app_files/")
                }
                val databaseIncluded = summary.entries.any {
                    it.path == "database/lotosi-canonical-history.db"
                }
                val checkpointIncluded = summary.entries.any {
                    it.path.startsWith("shared_prefs/")
                }
                progress.dismiss()
                showBackupRestoreResult(
                    title = "SAO LƯU THÀNH CÔNG",
                    message =
                        "TRẠNG THÁI: ĐÃ GHI VÀ ĐỌC LẠI TỆP TRÊN ĐIỆN THOẠI\n\n" +
                            "Tên tệp: LOTOSI_BACKUP.lotosi\n" +
                            "Vị trí: Download/LOTOSI/\n" +
                            "Số tệp dữ liệu đã sao lưu: ${summary.fileCount}\n" +
                            "Tệp đã xác minh SHA-256: ${summary.entries.size}/${summary.fileCount}\n" +
                            "Tệp ứng dụng: $applicationFileCount\n" +
                            "Cơ sở dữ liệu SQLite: ${if (databaseIncluded) "CÓ" else "KHÔNG"}\n" +
                            "Checkpoint đồng bộ: ${if (checkpointIncluded) "CÓ" else "KHÔNG"}\n" +
                            "Tổng dung lượng dữ liệu: ${formatBackupBytes(summary.contentBytes)}\n" +
                            "Dung lượng tệp đã lưu: ${storedFile.byteCount?.let(::formatBackupBytes) ?: "Không xác định"}\n\n" +
                            "SHA-256: ${storedFile.sha256}\n\n" +
                            "Chỉ xác nhận THÀNH CÔNG sau khi đọc lại tệp và SHA-256 khớp.",
                    success = true
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: OutOfMemoryError) {
                progress.dismiss()
                showBackupRestoreResult(
                    "SAO LƯU THẤT BẠI",
                    "Android vẫn thiếu bộ nhớ khi tạo bản sao lưu. Không xác nhận đã lưu thành công. " +
                        "Tệp backup cũ được giữ nguyên nếu chưa công bố bản mới.\n\nChi tiết: " +
                        (error.message ?: "OutOfMemoryError"),
                    success = false
                )
            } catch (error: Exception) {
                progress.dismiss()
                showBackupRestoreResult(
                    "SAO LƯU THẤT BẠI",
                    "Không xác nhận được bản sao lưu. Tệp backup cũ không được chủ động xóa trước khi bản mới qua xác minh.\n\nLý do: " +
                        (error.message ?: error.javaClass.simpleName),
                    success = false
                )
            } finally {
                password.fill('\u0000')
                backupRestoreBusy = false
                if (progress.isShowing) progress.dismiss()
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
                val dialog = AlertDialog.Builder(this@MainActivity)
                    .setTitle(if (status.isUnique) "KIỂM TRA BACKUP" else "BACKUP CHƯA SẴN SÀNG")
                    .setMessage(details)
                    .setPositiveButton("ĐÓNG", null)
                    .create()
                dialog.setOnShowListener { applyBackupDialogStyle(dialog) }
                dialog.show()
            } catch (error: Exception) {
                val dialog = AlertDialog.Builder(this@MainActivity)
                    .setTitle("KHÔNG KIỂM TRA ĐƯỢC BACKUP")
                    .setMessage(error.message ?: "Không đọc được kho Download/LOTOSI.")
                    .setPositiveButton("ĐÓNG", null)
                    .create()
                dialog.setOnShowListener { applyBackupDialogStyle(dialog) }
                dialog.show()
            }
        }
    }

    private fun performRestore(password: CharArray) {
        if (backupRestoreBusy) {
            password.fill('\u0000')
            return
        }
        backupRestoreBusy = true
        val progress = createBackupProgressDialog(
            "ĐANG PHỤC HỒI LOTOSI",
            "Đang xác thực tệp, kiểm tra manifest và SHA-256, kiểm tra SQLite rồi mới phục hồi.\nDữ liệu canonical hiện có không bị ghi đè."
        )
        progress.show()
        lifecycleScope.launch {
            try {
                val viewModel = requireNotNull(dashboardViewModel) {
                    "LOTOSI dashboard ViewModel is not available."
                }
                val summary = LOTOSIBackupDocumentStore(applicationContext)
                    .readFixedBackup { input ->
                        viewModel.restoreBackup(input, password)
                    }
                progress.dismiss()
                showBackupRestoreResult(
                    title = "KHÔI PHỤC THÀNH CÔNG",
                    message =
                        "TRẠNG THÁI: TỆP ĐÃ XÁC THỰC VÀ PHỤC HỒI HOÀN TẤT\n\n" +
                            "Tệp nội dung đã xác minh: ${summary.recoverableFileCount}\n" +
                            "Tệp ứng dụng có trong gói: ${summary.applicationFileCount}\n" +
                            "Tệp ứng dụng mới phục hồi: ${summary.filesRestored}\n" +
                            "Tệp đã có sẵn và trùng khớp: ${summary.filesAlreadyPresent}\n" +
                            "Cơ sở dữ liệu SQLite: ${if (summary.databaseRestored) "ĐÃ PHỤC HỒI" else "KHÔNG PHỤC HỒI"}\n" +
                            "Bản ghi kết quả: ${summary.recordCount}\n" +
                            "Evidence references: ${summary.evidenceReferenceCount}\n" +
                            "Audit records: ${summary.auditAttemptCount}\n" +
                            "Checkpoint đồng bộ: ${if (summary.syncCheckpointIncluded) "CÓ" else "KHÔNG CÓ"}\n\n" +
                            "SHA-256 gói backup: ${summary.archiveSha256}\n\n" +
                            "LOTOSI chỉ phục hồi khi kho canonical ban đầu trống. Dữ liệu đang có không bị ghi đè.",
                    success = true
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: OutOfMemoryError) {
                progress.dismiss()
                showBackupRestoreResult(
                    "KHÔI PHỤC THẤT BẠI",
                    "Android không đủ bộ nhớ để hoàn tất phục hồi. Không được xác nhận là đã phục hồi thành công.\n\nChi tiết: " +
                        (error.message ?: "OutOfMemoryError"),
                    success = false
                )
            } catch (error: Exception) {
                progress.dismiss()
                val presentation = LOTOSIBackupRestoreErrorMessage.from(error)
                showBackupRestoreResult(
                    presentation.title,
                    presentation.message + "\n\nKhông có thông báo thành công vì quá trình phục hồi chưa hoàn tất.",
                    success = false,
                    retryRestore = presentation.isWrongPassword
                )
            } finally {
                password.fill('\u0000')
                backupRestoreBusy = false
                if (progress.isShowing) progress.dismiss()
            }
        }
    }

    private fun createBackupProgressDialog(title: String, message: String): AlertDialog {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(12), dp(24), dp(18))
            addView(
                ProgressBar(this@MainActivity).apply { isIndeterminate = true },
                LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(16) }
            )
            addView(
                TextView(this@MainActivity).apply {
                    text = message
                    textSize = 14f
                    setTextColor(Color.rgb(27, 45, 66))
                    setLineSpacing(dp(3).toFloat(), 1f)
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
        }
        return AlertDialog.Builder(this)
            .setTitle(title)
            .setView(body)
            .setCancelable(false)
            .create()
            .also { dialog ->
                dialog.setOnShowListener { applyBackupDialogStyle(dialog) }
            }
    }

    private fun applyBackupDialogStyle(dialog: AlertDialog) {
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.rgb(247, 250, 255)))
        val titleId = resources.getIdentifier("alertTitle", "id", "android")
        if (titleId != 0) {
            dialog.findViewById<TextView>(titleId)?.setTextColor(Color.rgb(7, 31, 58))
        }
        dialog.findViewById<TextView>(android.R.id.message)
            ?.setTextColor(Color.rgb(28, 46, 68))
        listOf(
            AlertDialog.BUTTON_POSITIVE,
            AlertDialog.BUTTON_NEGATIVE,
            AlertDialog.BUTTON_NEUTRAL
        ).forEach { which ->
            dialog.getButton(which)?.setTextColor(Color.rgb(0, 91, 160))
        }
    }

    private fun showBackupRestoreResult(
        title: String,
        message: String,
        success: Boolean,
        retryRestore: Boolean = false
    ) {
        if (isFinishing || isDestroyed) return
        val builder = AlertDialog.Builder(this)
            .setTitle((if (success) "✓  " else "⚠  ") + title)
            .setMessage(message)
        if (retryRestore) {
            builder.setPositiveButton("NHẬP LẠI MẬT KHẨU") { _, _ -> requestBackupSource() }
                .setNegativeButton("ĐÓNG", null)
        } else {
            builder.setPositiveButton("ĐÓNG", null)
        }
        val dialog = builder.create()
        dialog.setOnShowListener { applyBackupDialogStyle(dialog) }
        dialog.show()
    }

    private fun formatBackupBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L ->
            String.format(java.util.Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L ->
            String.format(java.util.Locale.ROOT, "%.1f KB", bytes / 1024.0)
        else -> "$bytes byte"
    }

    private fun createPasswordInput(hintText: String): EditText = EditText(this).apply {
        hint = hintText
        setTextColor(Color.rgb(7, 31, 58))
        setHintTextColor(Color.rgb(92, 112, 136))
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
