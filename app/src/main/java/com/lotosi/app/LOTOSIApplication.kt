package com.lotosi.app

import android.app.Application
import com.lotosi.app.data.LOTOSIDataPoolBootstrapScheduler
import com.lotosi.app.data.LOTOSIDeviceSyncScheduler
import com.lotosi.app.data.LOTOSIAutomaticDrawSyncScheduler

class LOTOSIApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        LOTOSIDataPoolBootstrapScheduler.ensureScheduled(this)
        // If the phone has no Canonical history, run the one-time 200-draw bootstrap
        // immediately. The worker checks GitHub Data Pool first and uses websites only
        // when no verified pool is available.
        val initialWebsiteBootstrapRequired =
            container.canonicalDrawHistoryRepository.storageStats().recordCount == 0
        LOTOSIAutomaticDrawSyncScheduler.ensureScheduled(
            this,
            initialBootstrapRequired = initialWebsiteBootstrapRequired
        )
        if (container.githubDeviceAuthRepository.isAuthorized()) {
            LOTOSIDeviceSyncScheduler.ensurePeriodic(this)
        }
    }
}
