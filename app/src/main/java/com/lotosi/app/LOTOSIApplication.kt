package com.lotosi.app

import android.app.Application
import com.lotosi.app.data.LOTOSIAutomaticDrawSyncScheduler
import com.lotosi.app.data.LOTOSIDeviceSyncScheduler
import com.lotosi.app.data.LOTOSIDataPoolBootstrapScheduler

class LOTOSIApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)

        // Cancel WorkManager requests created by older APK versions.
        LOTOSIDataPoolBootstrapScheduler.cancel(this)
        LOTOSIDeviceSyncScheduler.cancel(this)

        // Keep provider-source ingestion local to the device.
        val initialWebsiteBootstrapRequired =
            container.canonicalDrawHistoryRepository.storageStats().recordCount == 0
        LOTOSIAutomaticDrawSyncScheduler.ensureScheduled(
            this,
            initialBootstrapRequired = initialWebsiteBootstrapRequired
        )
    }
}
