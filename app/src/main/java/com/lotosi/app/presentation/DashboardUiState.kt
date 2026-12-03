package com.lotosi.app.presentation

data class DashboardUiState(
    val title: String = "LOTOSI",
    val products: List<ProductRowUiState> = emptyList()
)

data class ProductRowUiState(
    val name: String,
    val schedule: String
)
