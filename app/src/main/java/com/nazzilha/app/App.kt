package com.nazzilha.app

import android.app.Application
import com.nazzilha.app.core.Engine
import com.nazzilha.app.download.Downloads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class App : Application() {
    /** Lives as long as the process; downloads must outlive any screen. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        instance = this
        Downloads.load()
        scope.launch {
            // Unpack Python early so the first link feels instant, then refresh the engine once that link is out of the way.
            runCatching { Engine.ensureReady() }
            delay(20_000)
            runCatching { Engine.updateIfStale() }
        }
    }

    /** True while the app is on screen. */
    var visible = false
        private set
    private var cooling: Job? = null

    fun setVisible(now: Boolean) {
        visible = now
        cooling?.cancel()
        if (now) scope.launch { runCatching { Engine.warmUp() } }
        // People leave to copy a link and come straight back, so the engine stays warm for a little while.
        else cooling = scope.launch { delay(3 * 60_000); Engine.coolDown(stay = false) }
    }

    companion object {
        lateinit var instance: App
            private set
    }
}
