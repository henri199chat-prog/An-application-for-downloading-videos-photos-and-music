package com.nazzilha.app.download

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

object Notifications {
    const val PROGRESS = "progress"
    private const val FINISHED = "finished"
    const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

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

    fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).putExtra(MainActivity.SHOW_DOWNLOADS, true), FLAGS,
    )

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
