package com.nazzilha.app.download

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Keeps the process alive, also with the app closed, while anything is being downloaded or read. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var lastStart = 0
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nazzilha:download").apply { acquire(6 * 3600 * 1000L) }
        goForeground()
        scope.launch { Keeper.busy.collect { if (!it) stop() } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        // Every startForegroundService() call must be answered, also when the service already runs.
        goForeground()
        if (intent?.action == Notifications.CANCEL) Downloads.cancelAll()
        if (!Keeper.isBusy) stop()
        // Should the phone kill the app, it is started again and resumes what was unfinished.
        return START_STICKY
    }

    /** Android 15+ limits this kind of service to six hours a day; the system job goes on without it. */
    override fun onTimeout(startId: Int, fgsType: Int) = stop()

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private fun stop() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        // Ignored when a newer download has just asked for the service.
        stopSelfResult(lastStart)
    }

    private fun goForeground() = runCatching {
        ServiceCompat.startForeground(
            this, Notifications.PROGRESS_ID, Notifications.progress(this),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
    }
}
