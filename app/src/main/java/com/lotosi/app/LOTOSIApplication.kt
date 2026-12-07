package com.lotosi.app

import android.app.Application

class LOTOSIApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        LOTOSIAutomaticDrawSyncScheduler.ensureScheduled(this)
    }
}
