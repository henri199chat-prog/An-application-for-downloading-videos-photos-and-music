package com.nazzilha.app.download

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import androidx.core.content.ContextCompat
import com.nazzilha.app.App
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job as CoroutineJob

/**
 * Keeps work going when the person leaves the app: a foreground service holds the process, and a system job
 * starts it again if the phone kills it anyway. Also draws the progress at the top of the screen.
 */
object Keeper {
    /** True while a link is being read with the app off screen. */
    val reading = MutableStateFlow(false)
    val busy: Flow<Boolean> = combine(Downloads.tasks, reading) { list, r -> r || list.any { it.active } }.distinctUntilChanged()
    val isBusy get() = reading.value || Downloads.anyActive

    private var drawing: CoroutineJob? = null

    @Synchronized
    fun wake() {
        val app = App.instance
        // If Android refuses the service (started from the background), the job below carries the work.
        runCatching { ContextCompat.startForegroundService(app, Intent(app, DownloadService::class.java)) }
        if (Downloads.anyActive) DownloadJob.schedule(app)
        if (drawing?.isActive != true) drawing = app.scope.launch {
            Notifications.createChannels(app)
            val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            while (isBusy) {
                runCatching { manager.notify(Notifications.PROGRESS_ID, Notifications.progress(app)) }
                delay(700)
            }
            manager.cancel(Notifications.PROGRESS_ID)
        }
    }

    /** Waits until the phone has a connection. Returns at once when it already has one. */
    @SuppressLint("MissingPermission")
    suspend fun awaitOnline(onWait: () -> Unit) {
        val manager = App.instance.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        if (manager.activeNetwork != null) return
        onWait()
        val online = MutableStateFlow(false)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { online.value = true }
        }
        manager.registerDefaultNetworkCallback(callback)
        try { online.first { it } } finally { manager.unregisterNetworkCallback(callback) }
    }
}

/**
 * Runs for as long as something is downloading. If the process dies, the system starts this job again, and with it
 * the app, which then picks its unfinished downloads up where they stopped.
 */
@SuppressLint("SpecifyJobSchedulerIdRange") // No other library here schedules jobs.
class DownloadJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onStartJob(params: JobParameters): Boolean {
        if (!Downloads.anyActive) return false
        if (Build.VERSION.SDK_INT >= 34 && params.isUserInitiatedJob) {
            Notifications.createChannels(this)
            setNotification(params, Notifications.PROGRESS_ID, Notifications.progress(this), JOB_END_NOTIFICATION_POLICY_DETACH)
        }
        scope.launch {
            Downloads.tasks.first { list -> list.none { it.active } }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        scope.cancel()
        return Downloads.anyActive
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ID = 7

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            // Scheduling again would stop the one that is running.
            if (scheduler.getPendingJob(ID) != null) return
            fun job() = JobInfo.Builder(ID, ComponentName(context, DownloadJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
            // Android 14 and newer let a download that the person asked for run without a time limit.
            val done = Build.VERSION.SDK_INT >= 34 &&
                runCatching { scheduler.schedule(job().setUserInitiated(true).build()) == JobScheduler.RESULT_SUCCESS }.getOrDefault(false)
            if (!done) runCatching { scheduler.schedule(job().setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_LINEAR).build()) }
        }
    }
}
