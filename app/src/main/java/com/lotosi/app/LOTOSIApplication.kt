package com.lotosi.app

import android.app.Application
import com.lotosi.app.data.LOTOSIAutomaticDrawSyncScheduler
import com.lotosi.app.data.LOTOSIDataPoolBootstrapScheduler

class LOTOSIApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        LOTOSIDataPoolBootstrapScheduler.ensureScheduled(this)
        LOTOSIAutomaticDrawSyncScheduler.ensureScheduled(this)
    }
}
