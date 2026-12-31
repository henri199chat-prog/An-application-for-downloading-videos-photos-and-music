package com.nazzilha.app.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import com.nazzilha.app.MainActivity
import com.nazzilha.app.R
import com.nazzilha.app.ui.factLine
import com.nazzilha.app.ui.formatSize
import com.nazzilha.app.ui.formatTime

object Notifications {
    private const val PROGRESS = "progress"
    const val PROGRESS_ID = 1
    const val CANCEL = "cancel"
    private const val FINISHED = "finished"
    private const val READY_ID = 2
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    private fun manager(context: Context) = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        manager(context).createNotificationChannel(
            NotificationChannel(PROGRESS, context.getString(R.string.channel_progress), NotificationManager.IMPORTANCE_LOW),
        )
        manager(context).createNotificationChannel(
            NotificationChannel(FINISHED, context.getString(R.string.channel_done), NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    private fun openApp(context: Context, downloads: Boolean = true): PendingIntent = PendingIntent.getActivity(
        context, if (downloads) 0 else 1,
        Intent(context, MainActivity::class.java).putExtra(MainActivity.SHOW_DOWNLOADS, downloads).putExtra(MainActivity.SHOW_HOME, !downloads), FLAGS,
    )

    /** The running notification: what is downloading, how far it is and how long it still takes. */
    fun progress(context: Context): Notification {
        val active = Downloads.tasks.value.filter { it.active }
        val current = active.lastOrNull { it.state != TaskState.QUEUED } ?: active.lastOrNull()
        val known = active.mapNotNull { it.progress }
        val percent = if (known.isEmpty()) 0 else (known.average() * 100).toInt()
        val b = NotificationCompat.Builder(context, PROGRESS)
            // The system's own moving arrow: everyone knows it as "downloading".
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentIntent(openApp(context, downloads = current != null)).setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (current == null) return b.setContentTitle(context.getString(R.string.analyzing)).setProgress(0, 0, true).build()

        val text = when {
            current.waiting -> context.getString(R.string.state_waiting)
            current.state == TaskState.PROCESSING -> context.getString(R.string.state_processing)
            else -> factLine(listOfNotNull(
                "$percent%", active.mapNotNull { it.bytesPerSecond }.takeIf { it.isNotEmpty() }?.let { "${formatSize(it.sum())}/s" },
                current.etaSec?.takeIf { active.size == 1 && it < 24 * 3600 }?.let(::formatTime),
            ))
        }
        val cancel = PendingIntent.getService(context, 1, Intent(context, DownloadService::class.java).setAction(CANCEL), FLAGS)
        return b.setContentTitle(if (active.size > 1) context.getString(R.string.downloading_count, active.size) else current.title)
            .setContentText(text)
            .setProgress(100, percent, known.isEmpty() || current.waiting || current.state == TaskState.PROCESSING)
            // Android 16 shows these next to the clock.
            .setRequestPromotedOngoing(true).setShortCriticalText("$percent%")
            .addAction(0, context.getString(R.string.cancel), cancel)
            .build()
    }

    /** The link was read while the app was off screen: say that its options are waiting. */
    fun ready(context: Context, title: String?) {
        createChannels(context)
        manager(context).notify(
            READY_ID,
            NotificationCompat.Builder(context, FINISHED).setSmallIcon(if (title != null) R.drawable.ic_download else R.drawable.ic_error)
                .setContentTitle(context.getString(if (title != null) R.string.notify_ready else R.string.notify_not_read))
                .setContentText(title).setContentIntent(openApp(context, downloads = false)).setAutoCancel(true).build(),
        )
    }

    fun clearReady(context: Context) = manager(context).cancel(READY_ID)

    /** Tells the person that [task] finished or failed; tapping a finished one opens the file. */
    fun announce(context: Context, task: Task) {
        createChannels(context)
        val done = task.state == TaskState.DONE
        val tap = if (done && task.uri != null) PendingIntent.getActivity(
            context, task.id.hashCode(),
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(task.uri), task.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), FLAGS,
        ) else openApp(context)
        manager(context).notify(
            task.id.hashCode(),
            NotificationCompat.Builder(context, FINISHED)
                .setSmallIcon(if (done) R.drawable.ic_check else R.drawable.ic_error)
                .setContentTitle(context.getString(if (done) R.string.notify_done else R.string.notify_failed))
                .setContentText(task.title).setContentIntent(tap).setAutoCancel(true).build(),
        )
    }
}
