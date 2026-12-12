package com.lotosi.app

import android.app.Application
import com.lotosi.app.data.LOTOSIDataPoolBootstrapScheduler
import com.lotosi.app.data.LOTOSIDeviceSyncScheduler

class LOTOSIApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        LOTOSIDataPoolBootstrapScheduler.ensureScheduled(this)
        if (container.githubDeviceAuthRepository.isAuthorized()) {
            LOTOSIDeviceSyncScheduler.ensurePeriodic(this)
        }
    }
}
