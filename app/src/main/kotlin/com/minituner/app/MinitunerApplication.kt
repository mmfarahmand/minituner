package com.minituner.app

import android.app.Application

class MinitunerApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    override fun onTerminate() {
        container.audioSessionController.release()
        super.onTerminate()
    }
}
