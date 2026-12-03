package com.lotosi.app

import androidx.activity.ComponentActivity
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import com.lotosi.app.presentation.DashboardViewModel
import com.lotosi.app.presentation.DashboardViewModelFactory

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val app = application as LOTOSIApplication
        val viewModel = ViewModelProvider(
            this,
            DashboardViewModelFactory(app.container.getProductCatalog)
        )[DashboardViewModel::class.java]

        setContentView(createDashboard(viewModel))
    }

    private fun createDashboard(viewModel: DashboardViewModel): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)

            addView(TextView(context).apply {
                text = viewModel.uiState.title
                textSize = 28f
            })

            addView(TextView(context).apply {
                text = "Danh mục sản phẩm"
                textSize = 18f
                setPadding(0, 24, 0, 12)
            })

            viewModel.uiState.products.forEach { product ->
                addView(TextView(context).apply {
                    text = product.name + "\n" + product.schedule
                    textSize = 16f
                    setPadding(0, 12, 0, 12)
                }, ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ))
            }
        }
    }
}
