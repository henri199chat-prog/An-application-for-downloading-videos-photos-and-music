package com.nazzilha.app

import android.app.Application
import com.nazzilha.app.core.Engine
import com.nazzilha.app.download.Downloads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    /** Lives as long as the process; downloads must outlive any screen. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        instance = this
        Downloads.load()
        scope.launch {
            // Unpack Python early so the first link feels instant, then refresh the engine.
            runCatching { Engine.ensureReady() }
            runCatching { Engine.updateIfStale() }
        }
    }

    companion object {
        lateinit var instance: App
            private set
    }
}
