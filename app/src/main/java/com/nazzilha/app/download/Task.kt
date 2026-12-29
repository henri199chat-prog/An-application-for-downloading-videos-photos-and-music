package com.nazzilha.app.download

import com.nazzilha.app.core.ErrorKind
import com.nazzilha.app.core.Mode
import kotlinx.serialization.Serializable

@Serializable
enum class TaskState { QUEUED, RUNNING, PROCESSING, DONE, FAILED }

/** What to fetch; kept with the task so a failed download can be retried later. */
@Serializable
data class Job(
    val mode: Mode,
    val url: String,
    val selector: String = "",
    val infoFile: String? = null,
    val playlistIndex: Int? = null,
    val audioFormat: String? = null,
    val audioKbps: Int? = null,
    val twoStreams: Boolean = false,
    val referer: String? = null,
)

@Serializable
data class Task(
    val id: String,
    val title: String,
    val label: String,
    val thumbnail: String? = null,
    val job: Job,
    val createdAt: Long,
    val state: TaskState = TaskState.QUEUED,
    /** 0..1, or null when the size is unknown. */
    val progress: Float? = 0f,
    val bytesPerSecond: Long? = null,
    val etaSec: Int? = null,
    val uri: String? = null,
    val mime: String? = null,
    val sizeBytes: Long? = null,
    val error: ErrorKind? = null,
    val errorDetail: String? = null,
) {
    val active get() = state == TaskState.QUEUED || state == TaskState.RUNNING || state == TaskState.PROCESSING
}
