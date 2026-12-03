package com.lotosi.app.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.lotosi.app.domain.GetProductCatalogUseCase

class DashboardViewModelFactory(
    private val getProductCatalog: GetProductCatalogUseCase
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(DashboardViewModel::class.java)) {
            "Unsupported ViewModel: " + modelClass.name
        }
        return DashboardViewModel(getProductCatalog) as T
    }
}
