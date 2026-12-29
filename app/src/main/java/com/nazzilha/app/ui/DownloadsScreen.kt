package com.nazzilha.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nazzilha.app.R
import com.nazzilha.app.core.ErrorKind
import com.nazzilha.app.download.Downloads
import com.nazzilha.app.download.Task
import com.nazzilha.app.download.TaskState

private const val CREDIT = "Instagram: aymen.1303"
private const val CREDIT_URL = "https://www.instagram.com/aymen.1303"

@Composable
fun DownloadsScreen(tasks: List<Task>, padding: PaddingValues) = Box(Modifier.fillMaxSize()) {
    DownloadList(tasks, padding)
    val context = LocalContext.current
    Surface(
        onClick = { launch(context, Intent(Intent.ACTION_VIEW, Uri.parse(CREDIT_URL))) },
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = padding.calculateBottomPadding() + 12.dp),
        shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 2.dp,
    ) {
        Text(
            CREDIT, Modifier.padding(horizontal = 20.dp, vertical = 14.dp), color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.titleSmall.copy(textDirection = TextDirection.Ltr),
        )
    }
}

@Composable
private fun DownloadList(tasks: List<Task>, padding: PaddingValues) {
    var deleting by remember { mutableStateOf<Task?>(null) }
    var clearing by remember { mutableStateOf(false) }

    if (tasks.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(padding).padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Icon(painterResource(R.drawable.ic_download), null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.outline)
            Text(stringResource(R.string.empty_downloads), Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.empty_downloads_hint), Modifier.padding(top = 6.dp), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp, padding.calculateTopPadding() + 4.dp, 20.dp, padding.calculateBottomPadding() + 84.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(tasks, key = { it.id }) { TaskRow(it) { deleting = it } }
        if (tasks.any { !it.active }) item { TextButton({ clearing = true }) { Text(stringResource(R.string.clear_history)) } }
    }

    deleting?.let { task ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.delete_title)) },
            text = { Text(stringResource(R.string.delete_text, task.title)) },
            confirmButton = { TextButton({ Downloads.remove(task.id, deleteFile = true); deleting = null }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (clearing) AlertDialog(
        onDismissRequest = { clearing = false },
        title = { Text(stringResource(R.string.clear_history)) },
        text = { Text(stringResource(R.string.clear_history_text)) },
        confirmButton = { TextButton({ Downloads.clearFinished(); clearing = false }) { Text(stringResource(R.string.clear_history)) } },
        dismissButton = { TextButton({ clearing = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun TaskRow(task: Task, onDelete: () -> Unit) {
    val context = LocalContext.current
    Surface(
        onClick = { if (task.state == TaskState.DONE) open(context, task) }, enabled = task.state == TaskState.DONE,
        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                Picture(task.thumbnail, task.job.referer, null, Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)))
                if (task.state == TaskState.DONE && task.mime?.startsWith("image/") != true) Surface(
                    Modifier.align(Alignment.Center).size(28.dp), RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer,
                ) { Icon(painterResource(R.drawable.ic_play), null, Modifier.padding(3.dp)) }
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(task.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall.copy(textDirection = TextDirection.Content))
                val failed = task.state == TaskState.FAILED
                Text(
                    status(task), maxLines = if (failed) 4 else 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                    color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (task.active) {
                    val bar = Modifier.fillMaxWidth().padding(top = 8.dp)
                    val color = MaterialTheme.colorScheme.secondary
                    val progress = task.progress
                    if (task.state == TaskState.RUNNING && progress != null && progress > 0f) LinearProgressIndicator({ progress }, bar, color = color)
                    else if (task.state != TaskState.QUEUED) LinearProgressIndicator(bar, color = color)
                }
            }
            when {
                task.active -> Action(R.drawable.ic_close, R.string.cancel) { Downloads.cancel(task.id) }
                task.state == TaskState.FAILED -> {
                    Action(R.drawable.ic_retry, R.string.retry) { Downloads.retry(task.id) }
                    Action(R.drawable.ic_close, R.string.delete) { Downloads.remove(task.id, deleteFile = false) }
                }
                else -> {
                    Action(R.drawable.ic_share, R.string.share) { share(context, task) }
                    Action(R.drawable.ic_delete, R.string.delete, onDelete)
                }
            }
        }
    }
}

@Composable
private fun Action(icon: Int, label: Int, onClick: () -> Unit) = IconButton(onClick, Modifier.size(44.dp)) {
    Icon(painterResource(icon), stringResource(label), Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun status(task: Task): String = when (task.state) {
    TaskState.QUEUED -> stringResource(R.string.state_queued)
    TaskState.PROCESSING -> stringResource(R.string.state_processing)
    TaskState.RUNNING -> factLine(listOfNotNull(
        task.progress?.let { "${(it * 100).toInt()}%" }, task.bytesPerSecond?.let { "${formatSize(it)}/s" }, task.etaSec?.takeIf { it < 24 * 3600 }?.let(::formatTime),
    ))
    TaskState.DONE -> factLine(listOfNotNull(task.label, task.sizeBytes?.let(::formatSize)))
    TaskState.FAILED -> stringResource(errorText(task.error ?: ErrorKind.UNKNOWN))
}

private fun open(context: Context, task: Task) = launch(
    context, Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(task.uri), task.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
)

private fun share(context: Context, task: Task) {
    val send = Intent(Intent.ACTION_SEND).setType(task.mime).putExtra(Intent.EXTRA_STREAM, Uri.parse(task.uri))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = android.content.ClipData.newRawUri(null, Uri.parse(task.uri))
    launch(context, Intent.createChooser(send, null))
}

private fun launch(context: Context, intent: Intent) {
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.cannot_open, Toast.LENGTH_LONG).show()
    } catch (_: SecurityException) {
        Toast.makeText(context, R.string.cannot_open, Toast.LENGTH_LONG).show()
    }
}
