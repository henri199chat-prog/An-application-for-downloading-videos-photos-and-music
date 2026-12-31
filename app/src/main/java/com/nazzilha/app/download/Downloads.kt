package com.nazzilha.app.download

import android.net.Uri
import com.nazzilha.app.App
import com.nazzilha.app.core.EngineException
import com.nazzilha.app.core.ErrorKind
import com.nazzilha.app.core.Errors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job as CoroutineJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** The download queue and its history: the single source of truth for screens and notifications. */
object Downloads {
    private val app get() = App.instance
    private val json = Json { ignoreUnknownKeys = true }
    private val store get() = File(app.filesDir, "tasks.json")
    // Not the cache: the system may empty that while a half-finished file is still needed.
    private val workRoot get() = File(app.noBackupFilesDir, "work")
    private val slots = Semaphore(3)
    private val running = ConcurrentHashMap<String, CoroutineJob>()

    private val state = MutableStateFlow<List<Task>>(emptyList())
    val tasks: StateFlow<List<Task>> = state

    val anyActive get() = state.value.any { it.active }

    /** Restores the list and goes on with every download that was cut off when the app was closed or killed. */
    fun load() {
        val saved = runCatching { json.decodeFromString(ListSerializer(Task.serializer()), store.readText()) }.getOrDefault(emptyList())
        state.value = saved.map {
            when {
                !it.active -> it
                it.begun >= MAX_BEGUN && (it.progress ?: 0f) <= it.begunAt -> it.copy(state = TaskState.FAILED, error = ErrorKind.INTERRUPTED)
                else -> it.copy(state = TaskState.QUEUED, bytesPerSecond = null, etaSec = null, waiting = false)
            }
        }
        val unfinished = state.value.filter { it.active }
        val keep = unfinished.map { it.id }.toSet()
        workRoot.listFiles()?.filter { it.name !in keep }?.forEach { it.deleteRecursively() }
        unfinished.reversed().forEach(::start)
    }

    fun enqueue(title: String, label: String, thumbnail: String?, job: Job) {
        val task = Task(UUID.randomUUID().toString(), title, label, thumbnail, job, System.currentTimeMillis())
        state.update { listOf(task) + it }
        start(task)
    }

    fun retry(id: String) {
        val old = state.value.find { it.id == id && it.state == TaskState.FAILED } ?: return
        val task = old.copy(state = TaskState.QUEUED, progress = 0f, error = null, errorDetail = null, bytesPerSecond = null, etaSec = null, waiting = false, begun = 0)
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
        val further = (task.progress ?: 0f) > task.begunAt
        change(task.id) { it.copy(begun = if (further) 1 else it.begun + 1, begunAt = it.progress ?: 0f) }
        persist()
        val job = app.scope.launch(Dispatchers.IO, CoroutineStart.LAZY) {
            val dir = File(workRoot, task.id)
            try {
                slots.withPermit {
                    dir.mkdirs()
                    val done = persistently(task, dir)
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
                change(task.id) { it.copy(state = TaskState.FAILED, error = known.kind, errorDetail = known.detail, waiting = false) }
            } finally {
                running.remove(task.id)
                // Cancelled downloads are already gone from the list and stay silent.
                state.value.find { it.id == task.id && !it.active }?.let { runCatching { Notifications.announce(app, it) } }
                // After a failure the part already fetched stays, so "try again" goes on from there.
                if (state.value.find { it.id == task.id }?.state != TaskState.FAILED) dir.deleteRecursively()
                persist()
            }
        }
        running[task.id] = job
        job.start()
        Keeper.wake()
    }

    /** Runs the download, and after a lost connection or a passing refusal goes on from where it stopped. */
    private suspend fun persistently(task: Task, dir: File): Downloader.Done {
        val floor = task.progress ?: 0f
        var failures = 0
        var fresh = false
        var saved = System.currentTimeMillis()
        while (true) {
            Keeper.awaitOnline { change(task.id) { it.copy(state = TaskState.RUNNING, waiting = true, bytesPerSecond = null, etaSec = null) } }
            change(task.id) { it.copy(state = TaskState.RUNNING, waiting = false) }
            val before = progressOf(task.id)
            try {
                return Downloader.run(task, dir, fresh) { patch ->
                    // After a resume the engine counts anew; the bar must not jump back.
                    change(task.id) { old -> patch(old).let { new -> new.copy(progress = new.progress?.let { maxOf(it, old.progress ?: floor) }) } }
                    val now = System.currentTimeMillis()
                    if (now - saved > 5000) { saved = now; persist() }
                }
            } catch (e: Exception) {
                val kind = when (e) {
                    is CancellationException -> throw e
                    is EngineException -> e.kind
                    is IOException -> ErrorKind.NETWORK
                    else -> throw e
                }
                if (progressOf(task.id) > before + 0.01f) failures = 0
                failures++
                val limit = when (kind) {
                    ErrorKind.NETWORK -> 8
                    ErrorKind.UNKNOWN, ErrorKind.RATE_LIMIT -> 3
                    else -> 0
                }
                if (failures > limit) throw e
                // File links expire; from the second failure on the page is read again for new ones.
                fresh = kind != ErrorKind.NETWORK || failures > 2
                delay(minOf(30_000L, 1000L shl failures))
            }
        }
    }

    private fun progressOf(id: String) = state.value.find { it.id == id }?.progress ?: 0f

    private fun change(id: String, patch: (Task) -> Task) = state.update { list -> list.map { if (it.id == id) patch(it) else it } }

    @Synchronized
    private fun persist() {
        val part = File(store.path + ".part")
        runCatching {
            part.writeText(json.encodeToString(ListSerializer(Task.serializer()), state.value.take(500)))
            part.renameTo(store)
        }
    }

    private const val MAX_BEGUN = 6
}
