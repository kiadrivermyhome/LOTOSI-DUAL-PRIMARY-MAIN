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

    /**
     * Copies legacy shared-store captures into their product-specific reservoirs.
     * Source files are deliberately retained; cleanup requires a separate verified migration.
     */
    @Synchronized
    fun migrateLegacySharedDirectory(legacyDirectory: File): Int {
        if (!legacyDirectory.isDirectory) return 0
        val legacy = FileRawWebsiteCaptureRepository(legacyDirectory, Long.MAX_VALUE)
        val ids = legacy.listCaptureIds()
        var migrated = 0
        ids.forEach { id ->
            val capture = legacy.read(id)
                ?: error("Legacy RAW capture failed integrity verification: $id")
            val destination = append(capture)
            check(read(destination)?.sha256 == capture.sha256) {
                "Product RAW reservoir migration read-back failed: $id"
            }
            migrated++
        }
        return migrated
    }

    @Synchronized
    override fun bodyBlobCount(): Int = directories.values
        .flatMap { directory ->
            directory.listFiles().orEmpty()
                .filter { it.isFile && it.name.matches(Regex("[a-f0-9]{64}\\.body\\.gz")) }
                .map { it.name }
        }
        .distinct()
        .size

    @Synchronized
    override fun storageBytes(): Long = stores.values.sumOf { it.storageBytes() }

    @Synchronized
    override fun exportVerifiedFilesTo(destination: File): Int =
        stores.values.sumOf { it.exportVerifiedFilesTo(destination) }

    /**
     * Imports each verified capture through its embedded productId. No capture
     * is flattened into a shared reservoir; source files remain untouched.
     */
    @Synchronized
    override fun importVerifiedFilesFrom(sourceDirectory: File): Int {
        require(sourceDirectory.isDirectory) { "Incoming RAW capture directory is missing." }
        val incoming = FileRawWebsiteCaptureRepository(sourceDirectory, Long.MAX_VALUE)
        val ids = incoming.listCaptureIds()
        val sourceFiles = sourceDirectory.listFiles().orEmpty().filter { it.isFile }
        require(ids.isNotEmpty()) { "Incoming RAW directory has no committed captures." }
        val captures = ids.map { id ->
            incoming.read(id) ?: error("Incoming RAW capture failed integrity verification: $id")
        }
        val referencedBodies = captures.map { it.sha256 }.toSet()
        val bodyFiles = sourceFiles.filter { it.name.matches(Regex("[a-f0-9]{64}\\.body\\.gz")) }
        require(bodyFiles.all { it.name.removeSuffix(".body.gz") in referencedBodies }) {
            "Incoming RAW archive contains an unassigned orphan body; refusing lossy product routing."
        }
        captures.forEach { capture ->
            val productId = requireNotNull(capture.productId) {
                "Incoming RAW capture has no product identity."
            }
            require(productId in REQUIRED_PRODUCT_IDS) {
                "Incoming RAW capture belongs to an unsupported product: $productId"
            }
            val id = append(capture)
            check(read(id)?.sha256 == capture.sha256) {
                "Product RAW import failed read-back verification: $id"
            }
        }
        return captures.size
    }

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
