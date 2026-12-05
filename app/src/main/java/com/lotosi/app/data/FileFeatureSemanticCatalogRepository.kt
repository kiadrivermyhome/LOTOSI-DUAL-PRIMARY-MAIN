package com.lotosi.app.data

import com.lotosi.app.domain.FeatureSchemaDefinition
import com.lotosi.app.domain.FeatureSemanticCatalog
import com.lotosi.app.domain.FeatureSemanticCatalogCodec
import com.lotosi.app.domain.FeatureSemanticCatalogStore
import com.lotosi.app.domain.FeatureSemanticCatalogWriteResult
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Append-only, content-addressed persistence for semantic catalogs.
 * Draft catalogs may be retained for review; the builder still blocks them.
 */
class FileFeatureSemanticCatalogRepository(
    private val directory: File
) : FeatureSemanticCatalogStore {

    override fun append(
        schema: FeatureSchemaDefinition,
        catalog: FeatureSemanticCatalog
    ): FeatureSemanticCatalogWriteResult {
        val bytes = runCatching {
            FeatureSemanticCatalogCodec.encode(schema, catalog)
        }.getOrElse { error ->
            return FeatureSemanticCatalogWriteResult.REJECTED(
                error.message ?: "Feature semantic catalog encoding failed."
            )
        }
        if (bytes.size > FeatureSemanticCatalogCodec.MAX_CATALOG_BYTES) {
            return FeatureSemanticCatalogWriteResult.REJECTED(
                "Feature semantic catalog exceeds the storage limit."
            )
        }

        val destination = fileFor(catalog.catalogId)
        if (destination.exists()) {
            val existing = read(schema, catalog.catalogId)
                ?: return FeatureSemanticCatalogWriteResult.REJECTED(
                    "Existing semantic catalog is corrupt; refusing to overwrite it."
                )
            return if (existing.catalogId == catalog.catalogId) {
                FeatureSemanticCatalogWriteResult.ALREADY_IDENTICAL
            } else {
                FeatureSemanticCatalogWriteResult.REJECTED(
                    "Semantic catalog identity already contains different immutable content."
                )
            }
        }

        if (!directory.exists() && !directory.mkdirs()) {
            return FeatureSemanticCatalogWriteResult.REJECTED(
                "Cannot create semantic catalog directory."
            )
        }

        val temporary = File(
            directory,
            "." + catalog.catalogId + "." + System.nanoTime() + ".tmp"
        )
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.flush()
                output.fd.sync()
            }
            try {
                Files.move(
                    temporary.toPath(),
                    destination.toPath(),
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: java.nio.file.FileAlreadyExistsException) {
                val existing = read(schema, catalog.catalogId)
                return if (existing?.catalogId == catalog.catalogId) {
                    FeatureSemanticCatalogWriteResult.ALREADY_IDENTICAL
                } else {
                    FeatureSemanticCatalogWriteResult.REJECTED(
                        "Concurrent semantic catalog identity conflict."
                    )
                }
            }
        } catch (error: Exception) {
            return FeatureSemanticCatalogWriteResult.REJECTED(
                error.message ?: "Semantic catalog could not be committed."
            )
        } finally {
            temporary.delete()
        }

        val persisted = read(schema, catalog.catalogId)
            ?: return FeatureSemanticCatalogWriteResult.REJECTED(
                "Committed semantic catalog failed read-back integrity verification."
            )
        return if (persisted.catalogId == catalog.catalogId) {
            FeatureSemanticCatalogWriteResult.INSERTED
        } else {
            FeatureSemanticCatalogWriteResult.REJECTED(
                "Committed semantic catalog differs from requested metadata."
            )
        }
    }

    override fun read(
        schema: FeatureSchemaDefinition,
        catalogId: String
    ): FeatureSemanticCatalog? {
        if (!catalogId.matches(SHA256_PATTERN)) return null
        val file = fileFor(catalogId)
        if (!file.isFile ||
            file.length() !in 1..FeatureSemanticCatalogCodec.MAX_CATALOG_BYTES.toLong()
        ) return null
        return runCatching {
            val catalog = FeatureSemanticCatalogCodec.decode(schema, file.readBytes())
            catalog.takeIf { it.catalogId == catalogId }
        }.getOrNull()
    }

    override fun listCatalogIds(): List<String> =
        if (!directory.isDirectory) emptyList()
        else directory.listFiles { file ->
            file.isFile && file.name.endsWith(SUFFIX) &&
                file.name.removeSuffix(SUFFIX).matches(SHA256_PATTERN)
        }.orEmpty().map { it.name.removeSuffix(SUFFIX) }.sorted()

    private fun fileFor(id: String): File = File(directory, id + SUFFIX)

    private companion object {
        val SHA256_PATTERN = Regex("[a-f0-9]{64}")
        const val SUFFIX = ".catalog"
    }
}
