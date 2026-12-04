package com.lotosi.app

import android.content.Context
import com.lotosi.app.data.FileImmutableEvidenceRepository
import com.lotosi.app.domain.GetProductCatalogUseCase

class AppContainer(context: Context) {
    val getProductCatalog = GetProductCatalogUseCase()
    val immutableEvidenceRepository = FileImmutableEvidenceRepository(
        java.io.File(context.filesDir, "immutable-source-evidence")
    )
}
