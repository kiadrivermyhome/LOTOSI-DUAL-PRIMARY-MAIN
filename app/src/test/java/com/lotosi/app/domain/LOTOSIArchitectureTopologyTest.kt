package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LOTOSIArchitectureTopologyTest {
    private val topology = LOTOSIArchitectureTopology()

    @Test
    fun oneGlobalSupervisorOwnsExactlyFourPeerFunctionalLayers() {
        assertEquals(LOTOSIGlobalSupervisor.SUPERVISOR_ID, topology.supervisorId)
        assertEquals(4, topology.peerFunctions.size)
        assertEquals(
            setOf(
                LOTOSIArchitectureFunction.DATA_FOUNDATION,
                LOTOSIArchitectureFunction.FEATURE_ANALYSIS,
                LOTOSIArchitectureFunction.AI_TRAINING,
                LOTOSIArchitectureFunction.VALIDATION
            ),
            topology.peerFunctions.toSet()
        )
    }

    @Test
    fun dataAndAiPersistenceRemainSeparate() {
        assertTrue(topology.dataManagementStores.isNotEmpty())
        assertTrue(topology.aiModelStores.isNotEmpty())
        assertTrue(
            topology.dataManagementStores.none { dataStore ->
                topology.aiModelStores.any { aiStore -> aiStore.storageId == dataStore.storageId }
            }
        )
        assertEquals(
            LOTOSIStorageDomain.DATA_MANAGEMENT,
            topology.storage("TRAINING_DATASET_SNAPSHOTS")?.domain
        )
        assertEquals(
            LOTOSIStorageDomain.AI_MODEL,
            topology.storage("NEURAL_CHECKPOINTS")?.domain
        )
    }

    @Test
    fun featureStoreIsDurableButFeatureEngineeringRemainsPartial() {
        val store = topology.storage("FEATURE_STORE")
        assertNotNull(store)
        assertEquals(LOTOSIStorageDomain.DATA_MANAGEMENT, store?.domain)
        assertEquals(LOTOSIStoragePersistence.DURABLE, store?.persistence)
        assertEquals(LOTOSIArchitectureImplementationStatus.PARTIAL, store?.implementationStatus)
        assertEquals(LOTOSIArchitectureImplementationStatus.NOT_IMPLEMENTED,
            topology.storage("MODEL_REGISTRY")?.implementationStatus)
        assertEquals(LOTOSIArchitectureImplementationStatus.NOT_IMPLEMENTED,
            topology.storage("MODEL_REGISTRY")?.implementationStatus)
        assertEquals(LOTOSIArchitectureImplementationStatus.IMPLEMENTED,
            topology.storage("FORECAST_EVALUATIONS")?.implementationStatus)
        assertEquals(LOTOSIArchitectureImplementationStatus.IMPLEMENTED,
            topology.storage("G3_OOS_REPORTS")?.implementationStatus)
        assertEquals(LOTOSIArchitectureImplementationStatus.IMPLEMENTED,
            topology.storage("P6_PAIRED_REPORTS")?.implementationStatus)
    }

    @Test
    fun canonicalEvidenceAndModelStateHaveIndependentDurableStores() {
        val raw = topology.storage("RAW_EVIDENCE")
        val history = topology.storage("CANONICAL_HISTORY")
        val checkpoints = topology.storage("NEURAL_CHECKPOINTS")
        val receipts = topology.storage("TRAINING_RECEIPTS")

        assertEquals(LOTOSIStoragePersistence.DURABLE, raw?.persistence)
        assertEquals(LOTOSIStoragePersistence.DURABLE, history?.persistence)
        assertEquals(LOTOSIStoragePersistence.DURABLE, checkpoints?.persistence)
        assertEquals(LOTOSIStoragePersistence.DURABLE, receipts?.persistence)
        assertEquals(LOTOSIStorageDomain.DATA_MANAGEMENT, raw?.domain)
        assertEquals(LOTOSIStorageDomain.DATA_MANAGEMENT, history?.domain)
        assertEquals(LOTOSIStorageDomain.AI_MODEL, checkpoints?.domain)
        assertEquals(LOTOSIStorageDomain.AI_MODEL, receipts?.domain)
    }

    @Test
    fun productPoolsRemainLogicalViewsRatherThanDuplicatedDurableHistory() {
        val pools = topology.storage("LOGICAL_PRODUCT_POOLS")
        assertEquals(LOTOSIStoragePersistence.LOGICAL_VIEW, pools?.persistence)
        assertEquals(LOTOSIStorageDomain.DATA_MANAGEMENT, pools?.domain)
        assertFalse(pools?.persistence == LOTOSIStoragePersistence.DURABLE)
    }

    @Test
    fun unknownStorageIsNotResolved() {
        assertNull(topology.storage("UNKNOWN_STORE"))
    }
}
