package com.nazzilha.app.download

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.nazzilha.app.core.Mode
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume

/** Moves a finished file into the phone's gallery or music library. */
object MediaSaver {
    private const val FOLDER = "Nazzilha"

    fun mimeOf(file: File, mode: Mode): String = when (val ext = file.extension.lowercase()) {
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "3gp" -> "video/3gpp"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: when (mode) { Mode.AUDIO -> "audio/*"; Mode.IMAGE -> "image/jpeg"; else -> "video/*" }
    }

    fun safeName(title: String): String =
        title.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), " ").replace(Regex("""\s+"""), " ").trim().trim('.')
            .let { s ->
                // File systems limit names by bytes, and Arabic letters take two each.
                var end = s.length
                while (s.substring(0, end).toByteArray().size > 150) end--
                if (end > 0 && Character.isHighSurrogate(s[end - 1])) end--
                s.substring(0, end).trim()
            }.ifEmpty { "Nazzilha" }

    suspend fun save(context: Context, file: File, title: String, mime: String): Uri {
        val directory = when {
            mime.startsWith("video/") -> Environment.DIRECTORY_MOVIES
            mime.startsWith("audio/") -> Environment.DIRECTORY_MUSIC
            else -> Environment.DIRECTORY_PICTURES
        }
        val name = "${safeName(title)}.${file.extension}"
        return if (Build.VERSION.SDK_INT >= 29) insert(context, file, directory, name, mime) else copy(context, file, directory, name, mime)
    }

    @androidx.annotation.RequiresApi(29)
    private fun insert(context: Context, file: File, directory: String, name: String, mime: String): Uri {
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val collection = when (directory) {
            Environment.DIRECTORY_MOVIES -> MediaStore.Video.Media.getContentUri(volume)
            Environment.DIRECTORY_MUSIC -> MediaStore.Audio.Media.getContentUri(volume)
            else -> MediaStore.Images.Media.getContentUri(volume)
        }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$directory/$FOLDER")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("cannot create file")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("cannot open file")).use { out -> file.inputStream().use { it.copyTo(out, 256 * 1024) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun copy(context: Context, file: File, directory: String, name: String, mime: String): Uri {
        val dir = File(Environment.getExternalStoragePublicDirectory(directory), FOLDER).apply { mkdirs() }
        val base = name.substringBeforeLast('.')
        val target = generateSequence(0) { it + 1 }
            .map { File(dir, if (it == 0) name else "$base ($it).${file.extension}") }.first { !it.exists() }
        try { file.copyTo(target) } catch (e: Exception) { target.delete(); throw e }
        return suspendCancellableCoroutine { c ->
            MediaScannerConnection.scanFile(context, arrayOf(target.path), arrayOf(mime)) { _, uri ->
                if (c.isActive) c.resume(uri ?: Uri.fromFile(target))
            }
        }
    }
}
