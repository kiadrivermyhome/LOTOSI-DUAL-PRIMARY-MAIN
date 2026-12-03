package com.lotosi.app.presentation

import androidx.lifecycle.ViewModel
import com.lotosi.app.domain.GetProductCatalogUseCase
import java.time.DayOfWeek

class DashboardViewModel(
    getProductCatalog: GetProductCatalogUseCase
) : ViewModel() {
    val uiState = DashboardUiState(
        products = getProductCatalog().map { product ->
            ProductRowUiState(
                name = product.displayName,
                schedule = product.drawDays
                    .sortedBy { it.value }
                    .joinToString(", ") { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }
                    .let { days -> days + " · " + product.drawSlots.joinToString("/") { it.slotId } }
            )
        }
    )
}
