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
        // Website bootstrap/daily refresh is available even when no GitHub Data Pool
        // has been published or GitHub authorization has not yet been completed.
        LOTOSIAutomaticDrawSyncScheduler.ensureScheduled(this)
        if (container.githubDeviceAuthRepository.isAuthorized()) {
            LOTOSIDeviceSyncScheduler.ensurePeriodic(this)
        }
    }
}
