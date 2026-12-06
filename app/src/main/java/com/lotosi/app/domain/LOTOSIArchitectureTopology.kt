package com.lotosi.app.domain

/**
 * Explicit architecture contract for the LOTOSI data/AI boundary.
 *
 * The supervisor is the single control-plane owner. The four functional layers
 * are peer roles; this registry is descriptive and does not start data capture,
 * prediction, training, or model promotion.
 */
enum class LOTOSIArchitectureImplementationStatus {
    IMPLEMENTED,
    PARTIAL,
    NOT_IMPLEMENTED
}

enum class LOTOSIArchitectureFunction(
    val functionId: String,
    val responsibility: String,
    val implementationStatus: LOTOSIArchitectureImplementationStatus
) {
    DATA_FOUNDATION(
        "DATA_FOUNDATION",
        "Capture source evidence, verify provenance, and maintain canonical history.",
        LOTOSIArchitectureImplementationStatus.PARTIAL
    ),
    FEATURE_ANALYSIS(
        "FEATURE_ANALYSIS",
        "Build product-specific, versioned features from verified history.",
        LOTOSIArchitectureImplementationStatus.PARTIAL
    ),
    AI_TRAINING(
        "AI_TRAINING",
        "Admit immutable datasets, execute the product model, and persist model state.",
        LOTOSIArchitectureImplementationStatus.PARTIAL
    ),
    VALIDATION(
        "VALIDATION",
        "Run temporal Backtest/OOS, audit lineage, and gate model promotion.",
        LOTOSIArchitectureImplementationStatus.PARTIAL
    )
}

enum class LOTOSIStorageDomain {
    DATA_MANAGEMENT,
    AI_MODEL
}

enum class LOTOSIStoragePersistence {
    DURABLE,
    LOGICAL_VIEW,
    PLANNED
}

data class LOTOSIStorageDescriptor(
    val storageId: String,
    val domain: LOTOSIStorageDomain,
    val persistence: LOTOSIStoragePersistence,
    val implementationStatus: LOTOSIArchitectureImplementationStatus
) {
    init {
        require(storageId.isNotBlank())
    }
}

/** Registry of storage boundaries and their actual implementation state. */
class LOTOSIArchitectureTopology(
    val supervisorId: String = LOTOSIGlobalSupervisor.SUPERVISOR_ID
) {
    val peerFunctions: List<LOTOSIArchitectureFunction> =
        LOTOSIArchitectureFunction.entries.toList()

    /**
     * Fourteen durable persistence components are wired by AppContainer.
     * LOGICAL_PRODUCT_POOLS is a read view over CANONICAL_HISTORY, not a copy.
     * MODEL_REGISTRY remains planned and must not be counted as implemented.
     */
    val storageComponents: List<LOTOSIStorageDescriptor> = listOf(
        LOTOSIStorageDescriptor(
            "RAW_EVIDENCE",
            LOTOSIStorageDomain.DATA_MANAGEMENT,
            LOTOSIStoragePersistence.DURABLE,
            LOTOSIArchitectureImplementationStatus.IMPLEMENTED
        ),
        LOTOSIStorageDescriptor(
            "CANONICAL_HISTORY",
            LOTOSIStorageDomain.DATA_MANAGEMENT,
            LOTOSIStoragePersistence.DURABLE,
            LOTOSIArchitectureImplementationStatus.IMPLEMENTED
        ),
        LOTOSIStorageDescriptor(
            "LOGICAL_PRODUCT_POOLS",
            LOTOSIStorageDomain.DATA_MANAGEMENT,
            LOTOSIStoragePersistence.LOGICAL_VIEW,
            LOTOSIArchitectureImplementationStatus.IMPLEMENTED
        ),
        LOTOSIStorageDescriptor(
            "DRAW_SYNC_CHECKPOINTS",
            LOTOSIStorageDomain.DATA_MANAGEMENT,
            LOTOSIStoragePersistence.DURABLE,
            LOTOSIArchitectureImplementationStatus.IMPLEMENTED
        ),
        LOTOSIStorageDescriptor(
            "TRAINING_DATASET_SNAPSHOTS",
            LOTOSIStorageDomain.DATA_MANAGEMENT,
            LOTOSIStoragePersistence.DURABLE,
            LOTOSIArchitectureImplementationStatus.IMPLEMENTED
        ),
        LOTOSIStorageDescriptor(
            "FEATURE_SEMANTIC_CATALOG",
            LOTOSIStorageDomain.DATA_MANAGEMENT,
            LOTOSIStoragePersistence.DURABLE,
            LOTOSIArchitectureImplementationStatus.IMPLEMENTED
        ),
        LOTOSIStorageDescriptor(
            "FEATURE_STORE",
            LOTOSIStorageDomain.DATA_MANAGEMENT,
            LOTOSIStoragePersistence.DURABLE,
            LOTOSIArchitectureImplementationStatus.PARTIAL
        ),
        LOTOSIStorageDescriptor(
            "FORECAST_RECEIPTS",
            LOTOSIStorageDomain.DATA_MANAGEMENT,
            LOTOSIStoragePersistence.DURABLE,
            LOTOSIArchitectureImplementationStatus.IMPLEMENTED
        ),
        LOTOSIStorageDescriptor(
            "FORECAST_EVALUATIONS",
            LOTOSIStorageDomain.DATA_MANAGEMENT,
            LOTOSIStoragePersistence.DURABLE,
            LOTOSIArchitectureImplementationStatus.IMPLEMENTED
        ),
        LOTOSIStorageDescriptor(
            "G3_CANDIDATE_BANKS",
            LOTOSIStorageDomain.DATA_MANAGEMENT,
            LOTOSIStoragePersistence.DURABLE,
            LOTOSIArchitectureImplementationStatus.IMPLEMENTED
        ),
        LOTOSIStorageDescriptor(
            "G3_TOP10_FORECAST_RECEIPTS",
            LOTOSIStorageDomain.DATA_MANAGEMENT,
            LOTOSIStoragePersistence.DURABLE,
            LOTOSIArchitectureImplementationStatus.IMPLEMENTED
        ),
        LOTOSIStorageDescriptor(
            "G3_OOS_REPORTS",
            LOTOSIStorageDomain.AI_MODEL,
            LOTOSIStoragePersistence.DURABLE,
            LOTOSIArchitectureImplementationStatus.IMPLEMENTED
        ),
        LOTOSIStorageDescriptor(
            "P6_PAIRED_REPORTS",
            LOTOSIStorageDomain.AI_MODEL,
            LOTOSIStoragePersistence.DURABLE,
            LOTOSIArchitectureImplementationStatus.IMPLEMENTED
        ),
        LOTOSIStorageDescriptor(
            "NEURAL_CHECKPOINTS",
            LOTOSIStorageDomain.AI_MODEL,
            LOTOSIStoragePersistence.DURABLE,
            LOTOSIArchitectureImplementationStatus.IMPLEMENTED
        ),
        LOTOSIStorageDescriptor(
            "TRAINING_RECEIPTS",
            LOTOSIStorageDomain.AI_MODEL,
            LOTOSIStoragePersistence.DURABLE,
            LOTOSIArchitectureImplementationStatus.IMPLEMENTED
        ),
        LOTOSIStorageDescriptor(
            "MODEL_REGISTRY",
            LOTOSIStorageDomain.AI_MODEL,
            LOTOSIStoragePersistence.PLANNED,
            LOTOSIArchitectureImplementationStatus.NOT_IMPLEMENTED
        )
    )

    val dataManagementStores: List<LOTOSIStorageDescriptor>
        get() = storageComponents.filter { it.domain == LOTOSIStorageDomain.DATA_MANAGEMENT }

    val aiModelStores: List<LOTOSIStorageDescriptor>
        get() = storageComponents.filter { it.domain == LOTOSIStorageDomain.AI_MODEL }

    init {
        require(supervisorId == LOTOSIGlobalSupervisor.SUPERVISOR_ID) {
            "LOTOSI architecture must use the single canonical global supervisor."
        }
        require(peerFunctions.size == 4 && peerFunctions.distinct().size == 4) {
            "LOTOSI must expose exactly four peer functional layers."
        }
        require(storageComponents.map { it.storageId }.distinct().size == storageComponents.size) {
            "Each storage boundary must be registered exactly once."
        }
        require(dataManagementStores.isNotEmpty() && aiModelStores.isNotEmpty()) {
            "Data-management and AI-model storage domains must remain separate."
        }
        require(dataManagementStores.none { it.storageId in aiModelStores.map(LOTOSIStorageDescriptor::storageId) }) {
            "A storage component cannot belong to both storage domains."
        }
    }

    fun storage(storageId: String): LOTOSIStorageDescriptor? =
        storageComponents.singleOrNull { it.storageId == storageId }
}
