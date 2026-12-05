package com.lotosi.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.lotosi.app.presentation.DashboardScreenRenderer
import com.lotosi.app.presentation.DashboardUiEvent
import com.lotosi.app.presentation.DashboardViewModel
import com.lotosi.app.presentation.DashboardViewModelFactory
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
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
                app.container.clock
            )
        )[DashboardViewModel::class.java]

        val screen = DashboardScreenRenderer(
            context = this,
            onUpdateAll = { viewModel.onEvent(DashboardUiEvent.UpdateAllGames) },
            onRefreshArchive = { viewModel.onEvent(DashboardUiEvent.RefreshArchive) }
        )
        setContentView(screen.root)

        lifecycleScope.launch {
            viewModel.uiState.collect(screen::render)
        }
    }
}
