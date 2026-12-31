package com.nazzilha.app.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object Http {
    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Mobile Safari/537.36"

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    private fun request(url: String, referer: String?, userAgent: String) = Request.Builder().url(url)
        .header("User-Agent", userAgent)
        .header("Accept", "text/html,image/avif,image/webp,image/*,*/*;q=0.8")
        .apply { referer?.let { runCatching { header("Referer", it) } } }.build()

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { c ->
        c.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (c.isActive) c.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) = c.resume(response) { _, r, _ -> r.close() }
        })
    }

    class Probe(val finalUrl: String, val mime: String, val html: String?)

    /** Asks what kind of file is behind [url], without reading it. Null when that cannot be told. */
    suspend fun mime(url: String): String? = try {
        withContext(Dispatchers.IO) {
            client.newCall(request(url, null, USER_AGENT)).await().use { r ->
                r.body?.contentType()?.takeIf { r.isSuccessful }?.let { "${it.type}/${it.subtype}" }?.lowercase()
            }
        }
    } catch (_: IOException) { null } catch (_: IllegalArgumentException) { null }

    /** [asPage] says, like a browser does, that a page is being opened; some sites send an empty shell otherwise. */
    suspend fun open(url: String, asPage: Boolean = false): Probe? = withContext(Dispatchers.IO) {
        val request = request(url, null, USER_AGENT).newBuilder().apply {
            if (asPage) {
                header("Accept", "text/html,application/xhtml+xml")
                header("Accept-Language", "en-US,en;q=0.9")
                header("Sec-Fetch-Dest", "document")
                header("Sec-Fetch-Mode", "navigate")
                header("Sec-Fetch-Site", "none")
            }
        }.build()
        client.newCall(request).await().use { r ->
            if (!r.isSuccessful) return@use null
            val body = r.body ?: return@use null
            val mime = body.contentType()?.let { "${it.type}/${it.subtype}" }?.lowercase().orEmpty()
            val html = if (mime.startsWith("text/html")) {
                val source = body.source()
                source.request(MAX_HTML)
                source.buffer.readString(minOf(source.buffer.size, MAX_HTML), body.contentType()?.charset() ?: Charsets.UTF_8)
            } else null
            Probe(r.request.url.toString(), mime, html)
        }
    }

    /** Streams [url] to [target] and returns its MIME type. */
    suspend fun download(url: String, referer: String?, target: File, onProgress: (Long, Long?) -> Unit): String =
        withContext(Dispatchers.IO) {
            val call = client.newCall(request(url, referer, USER_AGENT))
            call.await().use { r ->
                if (!r.isSuccessful) throw Errors.from("HTTP Error ${r.code}")
                val body = r.body ?: throw IOException("empty body")
                val total = body.contentLength().takeIf { it > 0 }
                val job = coroutineContext[kotlinx.coroutines.Job]
                body.byteStream().use { input ->
                    target.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            if (job?.isActive == false) throw kotlinx.coroutines.CancellationException()
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            done += n
                            onProgress(done, total)
                        }
                    }
                }
                body.contentType()?.let { "${it.type}/${it.subtype}" }?.lowercase() ?: "image/jpeg"
            }
        }

    private const val MAX_HTML = 6L * 1024 * 1024
}
