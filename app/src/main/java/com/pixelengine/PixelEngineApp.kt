package com.pixelengine

import android.app.Application
import com.pixelengine.repository.EngineRepository
import com.pixelengine.repository.SettingsRepository
import com.pixelengine.storage.HistoryStore

/** Manual dependency container: no DI framework, no network, no background services. */
class AppContainer(application: Application) {
    val settingsRepository = SettingsRepository(application)
    val historyStore = HistoryStore(application)
    val engineRepository = EngineRepository(application)
}

class PixelEngineApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
