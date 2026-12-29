package com.nazzilha.app.download

import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import com.nazzilha.app.App
import com.nazzilha.app.core.EngineException
import com.nazzilha.app.core.ErrorKind
import com.nazzilha.app.core.Errors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job as CoroutineJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** The download queue and its history: the single source of truth for screens and notifications. */
object Downloads {
    private val app get() = App.instance
    private val json = Json { ignoreUnknownKeys = true }
    private val store get() = File(app.filesDir, "tasks.json")
    private val workRoot get() = File(app.cacheDir, "work")
    private val slots = Semaphore(2)
    private val running = ConcurrentHashMap<String, CoroutineJob>()

    private val state = MutableStateFlow<List<Task>>(emptyList())
    val tasks: StateFlow<List<Task>> = state

    fun load() {
        workRoot.deleteRecursively()
        val saved = runCatching { json.decodeFromString(ListSerializer(Task.serializer()), store.readText()) }.getOrDefault(emptyList())
        state.value = saved.map { if (it.active) it.copy(state = TaskState.FAILED, error = ErrorKind.INTERRUPTED) else it }
    }

    fun enqueue(title: String, label: String, thumbnail: String?, job: Job) {
        val task = Task(UUID.randomUUID().toString(), title, label, thumbnail, job, System.currentTimeMillis())
        state.update { listOf(task) + it }
        start(task)
    }

    fun retry(id: String) {
        val old = state.value.find { it.id == id && it.state == TaskState.FAILED } ?: return
        val task = old.copy(state = TaskState.QUEUED, progress = 0f, error = null, errorDetail = null, bytesPerSecond = null, etaSec = null)
        change(id) { task }
        start(task)
    }

    /** Stops the download and drops it from the list. */
    fun cancel(id: String) {
        running.remove(id)?.cancel()
        state.update { list -> list.filterNot { it.id == id } }
        persist()
    }

    fun cancelAll() = state.value.filter { it.active }.forEach { cancel(it.id) }

    fun remove(id: String, deleteFile: Boolean) {
        val task = state.value.find { it.id == id } ?: return
        if (deleteFile) task.uri?.let { runCatching { app.contentResolver.delete(Uri.parse(it), null, null) } }
        state.update { list -> list.filterNot { it.id == id } }
        persist()
    }

    fun clearFinished() {
        state.update { list -> list.filter { it.active } }
        persist()
    }

    private fun start(task: Task) {
        persist()
        val job = app.scope.launch(Dispatchers.IO, CoroutineStart.LAZY) {
            val dir = File(workRoot, task.id)
            try {
                slots.withPermit {
                    change(task.id) { it.copy(state = TaskState.RUNNING) }
                    dir.mkdirs()
                    val done = Downloader.run(task, dir) { patch -> change(task.id, patch) }
                    change(task.id) {
                        it.copy(
                            state = TaskState.DONE, progress = 1f, uri = done.uri.toString(), mime = done.mime, sizeBytes = done.size,
                            bytesPerSecond = null, etaSec = null,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val known = e as? EngineException ?: Errors.from(e.message ?: e.toString())
                change(task.id) { it.copy(state = TaskState.FAILED, error = known.kind, errorDetail = known.detail) }
            } finally {
                running.remove(task.id)
                // Cancelled downloads are already gone from the list and stay silent.
                state.value.find { it.id == task.id && !it.active }?.let { runCatching { Notifications.announce(app, it) } }
                dir.deleteRecursively()
                persist()
            }
        }
        running[task.id] = job
        job.start()
        // Keeps the download alive when the app leaves the screen. If refused, it still runs while the app is open.
        runCatching { ContextCompat.startForegroundService(app, Intent(app, DownloadService::class.java)) }
    }

    private fun change(id: String, patch: (Task) -> Task) = state.update { list -> list.map { if (it.id == id) patch(it) else it } }

    @Synchronized
    private fun persist() {
        val part = File(store.path + ".part")
        runCatching {
            part.writeText(json.encodeToString(ListSerializer(Task.serializer()), state.value.take(500)))
            part.renameTo(store)
        }
    }
}
