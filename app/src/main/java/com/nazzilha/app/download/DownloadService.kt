package com.nazzilha.app.download

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.nazzilha.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Shows progress and keeps the process alive while anything is downloading. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val manager by lazy { getSystemService(NOTIFICATION_SERVICE) as NotificationManager }
    private var lastStart = 0
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nazzilha:download").apply { acquire(6 * 3600 * 1000L) }
        goForeground(progress(Downloads.tasks.value))
        scope.launch {
            Downloads.tasks.collect { list ->
                if (list.none { it.active }) stop() else manager.notify(ID, progress(list))
                delay(500)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        // Every startForegroundService() call must be answered, also when the service already runs.
        goForeground(progress(Downloads.tasks.value))
        if (intent?.action == CANCEL) Downloads.cancelAll()
        if (Downloads.tasks.value.none { it.active }) stop()
        return START_NOT_STICKY
    }

    /** Android 15+ limits this kind of service to six hours a day. */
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

    private fun goForeground(n: Notification) = runCatching {
        ServiceCompat.startForeground(this, ID, n, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
    }

    private fun progress(list: List<Task>): Notification {
        val active = list.filter { it.active }
        val current = active.lastOrNull { it.state != TaskState.QUEUED } ?: active.lastOrNull()
        val known = active.mapNotNull { it.progress }
        val percent = if (known.isEmpty()) 0 else (known.average() * 100).toInt()
        val cancel = PendingIntent.getService(this, 1, Intent(this, DownloadService::class.java).setAction(CANCEL), Notifications.FLAGS)
        return NotificationCompat.Builder(this, Notifications.PROGRESS)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(if (active.size > 1) getString(R.string.downloading_count, active.size) else current?.title ?: getString(R.string.app_name))
            .setContentText(if (current?.state == TaskState.PROCESSING) getString(R.string.state_processing) else "$percent%")
            .setProgress(100, percent, known.isEmpty() || current?.state == TaskState.PROCESSING)
            .setContentIntent(Notifications.openApp(this)).setOngoing(true).setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.cancel), cancel)
            .build()
    }

    private companion object {
        const val ID = 1
        const val CANCEL = "cancel"
    }
}
