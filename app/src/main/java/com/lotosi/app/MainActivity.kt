package com.lotosi.app

import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.lotosi.app.presentation.DashboardUiState
import com.lotosi.app.presentation.DashboardViewModel
import com.lotosi.app.presentation.DashboardViewModelFactory
import com.lotosi.app.presentation.ProductRowUiState
import com.lotosi.app.domain.LatestDrawDiscoveryStatus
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
                app.container.manualRefreshCoordinator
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

        state.products.forEach { product ->
            content.addView(createProductRow(product, viewModel))
        }

        return ScrollView(this).apply {
            addView(content)
        }
    }

    private fun createProductRow(
        product: ProductRowUiState,
        viewModel: DashboardViewModel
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
            product.isDiscovering -> "ĐANG TÌM KỲ MỚI NHẤT"
            product.isRefreshing -> "ĐANG XÁC MINH LẠI TRƯỚC KHI GHI"
            product.lastRefreshStatus != null -> "CẬP NHẬT: " + product.lastRefreshStatus
            product.discoveryStatus == LatestDrawDiscoveryStatus.QUORUM_TRUE -> "QUORUM 2/3 — SẴN SÀNG XÁC MINH LẠI"
            product.discoveryStatus != null -> product.discoveryStatus.name
            else -> "CHƯA KIỂM TRA"
        }
        addView(TextView(context).apply {
            text = statusText
            textSize = 14f
            setPadding(0, 8, 0, 6)
        })

        product.inspectedDate?.let { date ->
            addView(TextView(context).apply {
                text = "Ngày đã kiểm tra: $date"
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

        addView(Button(context).apply {
            text = if (product.isDiscovering) "Đang tìm..." else "Tìm kỳ quay mới nhất"
            isEnabled = !product.isDiscovering && !product.isRefreshing
            setOnClickListener { viewModel.discover(product.productId, product.slotId) }
        }, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        if (product.refreshCandidate != null &&
            product.discoveryStatus == LatestDrawDiscoveryStatus.QUORUM_TRUE
        ) {
            addView(Button(context).apply {
                text = if (product.isRefreshing) "Đang cập nhật..." else "Xác minh lại và cập nhật lịch sử"
                isEnabled = !product.isRefreshing && !product.isDiscovering
                setOnClickListener { viewModel.refresh(product.productId, product.slotId) }
            }, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }

        addView(TextView(context).apply {
            text = "────────────────────────"
            textSize = 12f
            setPadding(0, 12, 0, 0)
        })
    }
}
