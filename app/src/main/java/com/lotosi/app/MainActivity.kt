package com.lotosi.app

import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import android.app.AlertDialog
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.lotosi.app.presentation.ArchiveOverviewUiState
import com.lotosi.app.presentation.DashboardUiState
import com.lotosi.app.presentation.DashboardViewModel
import com.lotosi.app.presentation.DashboardViewModelFactory
import com.lotosi.app.presentation.ProductRowUiState
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val app = application as LOTOSIApplication
        val viewModel = ViewModelProvider(
            this,
            DashboardViewModelFactory(
                app.container.getProductCatalog,
                app.container.latestDrawDiscoveryCoordinator,
                app.container.manualRefreshCoordinator,
                app.container.canonicalDrawHistoryRepository,
                app.container.immutableEvidenceRepository,
                app.container.drawSyncCheckpointStore,
                app.container.getDashboardArchiveOverview,
                app.container.clock
            )
        )[DashboardViewModel::class.java]

        setContentView(createDashboard(viewModel.uiState.value, viewModel))
        lifecycleScope.launch {
            viewModel.uiState.collect { state ->
                setContentView(createDashboard(state, viewModel))
            }
        }
    }

    private fun createDashboard(
        state: DashboardUiState,
        viewModel: DashboardViewModel
    ): ScrollView {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
        }

        content.addView(TextView(this).apply {
            text = state.title
            textSize = 28f
        })

        content.addView(TextView(this).apply {
            text = "XỔ SỐ KIỂU MỸ · Quản lý sản phẩm và phát hiện kỳ quay"
            textSize = 16f
            setPadding(0, 12, 0, 20)
        })

        content.addView(createUpdateAllSection(state.updateAll, viewModel))
        content.addView(createArchiveSection(state.archive, viewModel))

        state.products.forEach { product ->
            content.addView(createProductRow(product))
        }

        return ScrollView(this).apply {
            addView(content)
        }
    }

    private fun createUpdateAllSection(
        update: com.lotosi.app.presentation.UpdateAllGamesUiState,
        viewModel: DashboardViewModel
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 8, 0, 20)
        addView(Button(context).apply {
            text = if (update.isRunning) {
                "ĐANG CẬP NHẬT ${update.completedSlots}/${update.totalSlots} PHIÊN..."
            } else {
                "CẬP NHẬT TẤT CẢ TRÒ CHƠI"
            }
            isEnabled = !update.isRunning
            textSize = 17f
            setOnClickListener { viewModel.updateAllGames() }
        }, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        addView(TextView(context).apply {
            text = buildString {
                append(update.summary)
                update.currentSlotLabel?.let { append("\nĐANG XỬ LÝ: $it") }
                update.startedAt?.let { append("\nBẮT ĐẦU: $it") }
                update.completedAt?.let { append("\nKẾT THÚC: $it") }
            }
            textSize = 13f
            setPadding(0, 8, 0, 8)
        })
        addView(TextView(context).apply {
            text = "Một lần nhấn xử lý 5 trò chơi và 6 phiên. Mỗi kỳ được tự lưu sau khi xác minh đúng mã kỳ, ngày quay và đủ quorum 2/3. Kỳ chưa công bố, thiếu nguồn hoặc mâu thuẫn sẽ không bị ghi vào lịch sử."
            textSize = 12f
            setPadding(0, 0, 0, 8)
        })
        addView(TextView(context).apply {
            text = "────────────────────────"
            textSize = 12f
        })
    }

    private fun createArchiveSection(
        archive: ArchiveOverviewUiState,
        viewModel: DashboardViewModel
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 12, 0, 20)

        addView(TextView(context).apply {
            text = "KHO LỊCH SỬ VÀ BẰNG CHỨNG"
            textSize = 19f
        })
        val summary = if (archive.isLoading) {
            "ĐANG ĐỌC DỮ LIỆU ĐÃ LƯU..."
        } else if (archive.error != null) {
            archive.error
        } else {
            buildString {
                append("BẢN GHI ĐÃ LƯU: ${archive.totalRecords}\n")
                append("KHOẢNG NGÀY KỲ QUAY: ${archive.drawDateRange}\n")
                append("LẦN LƯU MỚI NHẤT: ${archive.latestSavedAt}\n")
                append("RAW EVIDENCE: ${archive.evidenceRecordCount} tệp · ${archive.evidenceStorageSize}\n")
                append("ĐỐI CHIẾU/AUDIT: ${archive.auditAttemptCount} lần · ${archive.latestAuditAt}\n")
                append("SQLITE: ${archive.databaseSize} · TỔNG KHO: ${archive.totalStorageSize}\n")
                append("TỰ ĐỘNG XÓA: KHÔNG")
                if (archive.productCounts.isNotEmpty()) {
                    append("\n\nSỐ BẢN GHI THEO SẢN PHẨM")
                    archive.productCounts.forEach { append("\n• $it") }
                }
            }
        }
        addView(TextView(context).apply {
            text = summary
            textSize = 13f
            setPadding(0, 8, 0, 10)
        })
        addView(TextView(context).apply {
            text = "Thời hạn: ứng dụng không tự đặt ngày hết hạn hoặc tự xóa lịch sử. Dữ liệu nằm trên thiết bị; xóa dữ liệu ứng dụng hoặc gỡ cài đặt có thể làm mất dữ liệu. Hãy sao lưu trước các thao tác đó."
            textSize = 12f
            setPadding(0, 0, 0, 10)
        })
        addView(Button(context).apply {
            text = "MỞ KHO LỊCH SỬ · XEM 50 BẢN GHI GẦN NHẤT"
            setOnClickListener { showArchiveDetails(archive) }
        }, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        addView(Button(context).apply {
            text = "KIỂM TRA LẠI KHO ĐÃ LƯU"
            isEnabled = !archive.isLoading
            setOnClickListener { viewModel.refreshArchive() }
        }, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        addView(TextView(context).apply {
            text = "────────────────────────"
            textSize = 12f
            setPadding(0, 12, 0, 0)
        })
    }

    private fun showArchiveDetails(archive: ArchiveOverviewUiState) {
        val report = buildString {
            append("TỔNG BẢN GHI: ${archive.totalRecords}\n")
            append("THỜI ĐIỂM LƯU MỚI NHẤT: ${archive.latestSavedAt}\n")
            append("KHOẢNG NGÀY KỲ QUAY: ${archive.drawDateRange}\n")
            append("EVIDENCE: ${archive.evidenceRecordCount} tệp · ${archive.evidenceStorageSize}\n")
            append("AUDIT: ${archive.auditAttemptCount} lần\n\n")
            if (archive.recentRecords.isEmpty()) {
                append("CHƯA CÓ BẢN GHI ĐÃ LƯU.")
            } else {
                append("50 BẢN GHI GẦN NHẤT (hoặc ít hơn):\n")
                archive.recentRecords.forEachIndexed { index, record ->
                    append("\n${index + 1}. ${record.productId} · ${record.drawSlot}\n")
                    append("Kỳ: ${record.drawId}\n")
                    append("Ngày kỳ quay: ${record.drawAt}\n")
                    append("Ngày giờ lưu: ${record.savedAt}\n")
                    append("Kết quả: ${record.result}\n")
                    append("Bằng chứng nguồn: ${record.evidenceCount}/3 · TRUE\n")
                    append("────────────────────\n")
                }
            }
            append("\nLƯU Ý: “Không rõ” là bản ghi cũ được tạo trước khi hệ thống lưu dấu thời gian ghi; ứng dụng không tự suy đoán thời điểm.")
        }
        val text = TextView(this).apply {
            this.text = report
            textSize = 13f
            setPadding(28, 12, 28, 12)
        }
        AlertDialog.Builder(this)
            .setTitle("KHO LỊCH SỬ · ${archive.totalRecords} BẢN GHI")
            .setView(ScrollView(this).apply { addView(text) })
            .setPositiveButton("ĐÓNG", null)
            .show()
    }

    private fun refreshStatusLabel(status: String): String = when (status) {
        "SAVED" -> "ĐÃ LƯU MỚI VÀO KHO (SAVED)"
        "ALREADY_CURRENT" -> "ĐÃ CÓ TRONG KHO · KHÔNG TẠO BẢN TRÙNG"
        "PENDING" -> "CHƯA LƯU · CHƯA ĐỦ 2/3"
        "CONFLICT" -> "KHÔNG LƯU · NGUỒN MÂU THUẪN"
        "STORAGE_REJECTED" -> "KHÔNG LƯU · KHO TỪ CHỐI"
        "ADMISSION_REJECTED" -> "KHÔNG LƯU · KIỂM ĐỊNH TỪ CHỐI"
        "INVALID_CAPTURE", "INVALID_SOURCE_SET" -> "KHÔNG LƯU · DỮ LIỆU/NGUỒN KHÔNG HỢP LỆ"
        "REFRESHING" -> "ĐANG XÁC MINH VÀ GHI LỊCH SỬ"
        "DISCOVERING" -> "ĐANG TÌM KỲ QUAY"
        "NO_DATA" -> "CHƯA CÓ KỲ ĐỦ ĐIỀU KIỆN"
        "AMBIGUOUS" -> "MÃ KỲ CHƯA RÕ · KHÔNG LƯU"
        "INVALID_QUERY" -> "YÊU CẦU KHÔNG HỢP LỆ · KHÔNG LƯU"
        "FAILED" -> "LỖI · KHÔNG XÁC NHẬN ĐƯỢC"
        else -> "CẬP NHẬT: $status"
    }

    private fun createProductRow(
        product: ProductRowUiState
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 16, 0, 20)

        addView(TextView(context).apply {
            text = product.name
            textSize = 19f
        })
        addView(TextView(context).apply {
            text = product.schedule
            textSize = 13f
        })

        val statusText = when {
            product.isDiscovering -> "ĐANG TÌM MÃ KỲ QUAY"
            product.isRefreshing -> "ĐANG XÁC MINH VÀ TỰ LƯU"
            product.lastRefreshStatus != null -> refreshStatusLabel(product.lastRefreshStatus)
            else -> "CHƯA CẬP NHẬT"
        }
        addView(TextView(context).apply {
            text = statusText
            textSize = 14f
            setPadding(0, 8, 0, 6)
        })

        product.inspectedDate?.let { date ->
            addView(TextView(context).apply {
                text = "NGÀY KỲ QUAY: $date"
                textSize = 12f
            })
        }
        product.inspectedDrawId?.let { drawId ->
            addView(TextView(context).apply {
                text = "MÃ KỲ: $drawId"
                textSize = 12f
            })
        }

        product.reason?.let { reason ->
            addView(TextView(context).apply {
                text = reason
                textSize = 13f
                setPadding(0, 4, 0, 4)
            })
        }

        if (product.sourceOutcomes.isNotEmpty()) {
            addView(TextView(context).apply {
                text = product.sourceOutcomes.entries.joinToString("\n") { (source, outcome) ->
                    "$source: $outcome"
                }
                textSize = 12f
                setPadding(0, 4, 0, 8)
            })
        }

        product.verificationSummary?.let { summary ->
            addView(TextView(context).apply {
                text = summary.toDisplayText()
                textSize = 12f
                setPadding(0, 4, 0, 8)
            })
        }

        addView(TextView(context).apply {
            text = "────────────────────────"
            textSize = 12f
            setPadding(0, 12, 0, 0)
        })
    }
}
