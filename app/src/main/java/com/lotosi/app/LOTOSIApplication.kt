package com.lotosi.app

import android.app.Application
import com.lotosi.app.data.LOTOSIAutomaticDrawSyncScheduler

class LOTOSIApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        LOTOSIAutomaticDrawSyncScheduler.ensureScheduled(this)
    }
}
