package com.nazzilha.app.download

import android.net.Uri
import com.nazzilha.app.App
import com.nazzilha.app.core.Cookies
import com.nazzilha.app.core.Engine
import com.nazzilha.app.core.Errors
import com.nazzilha.app.core.Http
import com.nazzilha.app.core.IMAGE_EXTS
import com.nazzilha.app.core.Links
import com.nazzilha.app.core.MediaLinks
import com.nazzilha.app.core.Mode
import com.nazzilha.app.core.Threads
import java.io.File

/** Carries out one download from start to a saved file. */
object Downloader {
    class Done(val uri: Uri, val mime: String, val size: Long)

    /** [fresh] reads the page again instead of using the file links found earlier. */
    suspend fun run(task: Task, dir: File, fresh: Boolean, update: ((Task) -> Task) -> Unit): Done {
        val file = if (task.job.mode == Mode.IMAGE) image(task, dir, update) else media(task, dir, fresh, update)
        update { it.copy(state = TaskState.PROCESSING, bytesPerSecond = null, etaSec = null) }
        val mime = MediaSaver.mimeOf(file, task.job.mode)
        val uri = MediaSaver.save(App.instance, file, task.title, mime)
        return Done(uri, mime, file.length())
    }

    private suspend fun image(task: Task, dir: File, update: ((Task) -> Task) -> Unit): File {
        val raw = File(dir, "image")
        var last = 0L
        val mime = Http.download(task.job.url, task.job.referer, raw) { done, total ->
            val now = System.currentTimeMillis()
            if (now - last > 200) { last = now; update { it.copy(progress = total?.let { t -> done.toFloat() / t }) } }
        }
        if (mime.startsWith("text/")) throw Errors.from("no media: server returned a page instead of a picture")
        val fromMime = when (mime) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/svg+xml" -> "svg"
            else -> mime.substringAfter("image/", "").takeIf { it in IMAGE_EXTS }
        }
        val ext = fromMime ?: Links.extension(task.job.url).takeIf { it in IMAGE_EXTS } ?: "jpg"
        return File(dir, "image.$ext").also { raw.renameTo(it) }
    }

    private suspend fun media(task: Task, dir: File, fresh: Boolean, update: ((Task) -> Task) -> Unit): File {
        val job = task.job
        val args = buildList {
            addAll(listOf("-f", job.selector, "-o", "${dir.path}/media.%(ext)s", "--newline", "--no-mtime", "--no-playlist"))
            addAll(listOf("--retries", "10", "--fragment-retries", "10", "--concurrent-fragments", "8", "--continue"))
            // Left to itself the engine shrinks its reads on a slow phone until the download all but stops.
            addAll(listOf("--no-resize-buffer", "--buffer-size", "64K", "--progress-delta", "0.3"))
            addAll(listOf("--progress-template", "download:$MARK%(progress.downloaded_bytes)s|%(progress.total_bytes)s|%(progress.total_bytes_estimate)s|%(progress.speed)s|%(progress.eta)s|%(progress.fragment_index)s|%(progress.fragment_count)s"))
            addAll(listOf("-I", "${job.playlistIndex ?: 1}"))
            if (job.mode == Mode.AUDIO) {
                addAll(listOf("-x", "--audio-format", job.audioFormat ?: "mp3", "--embed-metadata"))
                job.audioKbps?.let { addAll(listOf("--audio-quality", "${it}K")) }
            } else {
                // Threads pairs VP9 with AAC. Phones play that as MP4, but the engine would choose MKV by itself.
                addAll(listOf("--merge-output-format", if (Threads.matches(job.url)) "mp4" else "mp4/mkv"))
            }
            job.referer?.let { addAll(listOf("--referer", it)) }
            // Threads links can only be read by the app itself, so there the earlier result is all there is.
            val info = job.infoFile?.let(::File)?.takeIf { it.exists() && (!fresh || Threads.matches(job.url)) }
            if (info != null) addAll(listOf("--load-info-json", info.path)) else addAll(listOf("--", job.url))
        }

        val meter = ProgressMeter(job.twoStreams)
        var last = 0L
        val result = Engine.ytdlp(args, job.referer?.let { Cookies.linesFor(job.url) }.orEmpty()) { line ->
            if (line.startsWith(MARK)) {
                val p = meter.read(line.removePrefix(MARK))
                val now = System.currentTimeMillis()
                if (now - last > 250) {
                    last = now
                    update { it.copy(state = TaskState.RUNNING, progress = p.fraction, bytesPerSecond = p.speed, etaSec = p.eta) }
                }
            } else if (PROCESSING.any { line.startsWith(it) }) {
                update { it.copy(state = TaskState.PROCESSING, bytesPerSecond = null, etaSec = null) }
            }
        }
        val file = dir.listFiles()?.filter { it.name.startsWith("media.") && it.extension !in setOf("part", "ytdl", "temp") }?.maxByOrNull { it.length() }
        if (result.code != 0 || file == null || file.length() == 0L) throw Errors.from(result.err.ifBlank { "download failed (${result.code})" })
        val named = if (file.extension == "unknown_video") {
            val head = file.inputStream().use { s -> ByteArray(12).let { it.copyOf(s.read(it).coerceAtLeast(0)) } }
            File(dir, "media.${MediaLinks.containerOf(head)}").also { file.renameTo(it) }
        } else file
        return if (job.mode == Mode.VIDEO_SILENT) stripSound(named, update) else named
    }

    private suspend fun stripSound(file: File, update: ((Task) -> Task) -> Unit): File {
        update { it.copy(state = TaskState.PROCESSING, bytesPerSecond = null, etaSec = null) }
        val target = File(file.parentFile, "silent.${file.extension}")
        val r = Engine.ffmpeg(listOf("-i", file.path, "-map", "0:v:0", "-c", "copy", "-an", target.path))
        if (r.code != 0 || target.length() == 0L) throw Errors.from(r.err.ifBlank { "ffmpeg failed" })
        file.delete()
        return target
    }

    private const val MARK = "NZ|"
    private val PROCESSING = listOf("[Merger]", "[ExtractAudio]", "[VideoRemuxer]", "[Fixup", "[Metadata]")
}

/** Turns per-stream progress into one steadily rising number (picture first, then sound). */
class ProgressMeter(private val twoStreams: Boolean) {
    class Progress(val fraction: Float?, val speed: Long?, val eta: Int?)

    private var stream = 0
    private var previous = 0.0
    private var highest = 0f

    fun read(line: String): Progress {
        val v = line.split('|').map { it.toDoubleOrNull() }
        val done = v.getOrNull(0) ?: 0.0
        if (done < previous * 0.5 && previous > 0) stream++
        previous = done
        val total = v.getOrNull(1) ?: v.getOrNull(2)
        val fragments = v.getOrNull(6)
        val part = when {
            fragments != null && fragments > 0 && v.getOrNull(5) != null -> v[5]!! / fragments
            total != null && total > 0 -> done / total
            else -> null
        }?.coerceIn(0.0, 1.0)
        val fraction = part?.let {
            val whole = if (!twoStreams) it else if (stream == 0) it * 0.9 else 0.9 + it * 0.1
            highest = maxOf(highest, whole.toFloat())
            highest
        }
        return Progress(fraction, v.getOrNull(3)?.toLong(), v.getOrNull(4)?.toInt())
    }
}
