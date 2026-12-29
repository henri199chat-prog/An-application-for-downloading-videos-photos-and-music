package com.nazzilha.app.core

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Fetches the newest official yt-dlp release and verifies its published SHA-256 checksum. */
class Updater(
    private val client: OkHttpClient,
    private val releases: String = "https://github.com/yt-dlp/yt-dlp/releases",
) {
    /** Returns the new version, or null when [current] is already the latest. */
    fun fetch(current: String, targetFor: (String) -> File): String? {
        val tag = get("$releases/latest") { it.request.url.pathSegments.last() }
        if (!tag.matches(Regex("""\d{4}\.\d{2}\.\d{2}[\d.]*"""))) throw IOException("unexpected version $tag")
        if (tag == current) return null

        val expected = get("$releases/download/$tag/SHA2-256SUMS") { it.body!!.string() }.lineSequence()
            .map { it.trim().split(Regex("""\s+""")) }.firstOrNull { it.size == 2 && it[1] == "yt-dlp" }?.get(0)
            ?: throw IOException("checksum missing")
        val target = targetFor(tag)
        val part = File(target.path + ".part")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            get("$releases/download/$tag/yt-dlp") { r ->
                part.outputStream().use { out ->
                    r.body!!.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            digest.update(buffer, 0, n)
                            out.write(buffer, 0, n)
                        }
                    }
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actual.equals(expected, ignoreCase = true)) throw IOException("checksum mismatch")
            if (!part.renameTo(target)) throw IOException("cannot store update")
        } finally {
            part.delete()
        }
        return tag
    }

    private fun <T> get(url: String, read: (okhttp3.Response) -> T): T =
        client.newCall(Request.Builder().url(url).build()).execute().use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            read(it)
        }
}
