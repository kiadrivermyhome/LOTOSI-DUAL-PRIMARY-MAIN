package com.lotosi.app.domain

class GetProductCatalogUseCase {
    operator fun invoke(): List<LotteryProduct> = LotteryProduct.entries.toList()
}
