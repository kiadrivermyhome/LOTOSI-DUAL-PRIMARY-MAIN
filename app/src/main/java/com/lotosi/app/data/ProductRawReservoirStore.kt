package com.lotosi.app.data

import java.io.File

/**
 * Five physically isolated product RAW reservoirs behind the existing store contract.
 * Every capture is routed by its immutable productId; no product can write into
 * another product's directory. This layer stores UNPARSED captures only.
 */
class FiveProductRawReservoirStore(
    private val directories: Map<String, File>,
    private val maxStorageBytesPerProduct: Long = 256L * 1024L * 1024L
) : RawWebsiteCaptureStore {
    private val stores: Map<String, FileRawWebsiteCaptureRepository> =
        directories.mapValues { (_, directory) ->
            FileRawWebsiteCaptureRepository(directory, maxStorageBytesPerProduct)
        }

    init {
        require(directories.keys == REQUIRED_PRODUCT_IDS) {
            "Exactly five LOTOSI product RAW reservoirs are required."
        }
        directories.values.forEach { directory ->
            require(directory.exists() || directory.mkdirs()) {
                "Cannot create product RAW reservoir: ${directory.name}"
            }
            require(directory.isDirectory)
        }
    }

    @Synchronized
    override fun append(capture: RawWebsiteCapture): String {
        val productId = requireNotNull(capture.productId) {
            "RAW capture is missing product identity."
        }
        val store = stores[productId]
            ?: error("RAW capture belongs to an unsupported LOTOSI product: $productId")
        return store.append(capture)
    }

    @Synchronized
    override fun read(captureId: String): RawWebsiteCapture? =
        stores.values.asSequence().mapNotNull { it.read(captureId) }.firstOrNull()

    @Synchronized
    override fun listCaptureIds(): List<String> =
        stores.values.flatMap { it.listCaptureIds() }.distinct().sorted()

    fun productCaptureCounts(): Map<String, Int> =
        stores.mapValues { (_, store) -> store.listCaptureIds().size }

    fun productDirectories(): Map<String, File> = directories.toMap()

    companion object {
        val REQUIRED_PRODUCT_IDS = setOf(
            "MEGA_6_45",
            "POWER_6_55",
            "LOTTO_5_35",
            "MAX_3D",
            "MAX_3D_PRO"
        )
    }
}
