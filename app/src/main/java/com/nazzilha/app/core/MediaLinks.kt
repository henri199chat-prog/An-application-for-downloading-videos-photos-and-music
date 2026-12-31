package com.nazzilha.app.core

import java.net.URI

/** A video or sound file that a page refers to or was seen loading. */
data class Found(
    val url: String,
    val kind: Kind,
    /** Size on the page in square pixels when a visible player shows it, else 0. */
    val area: Int = 0,
) {
    enum class Kind(val weight: Int) { HLS(300), DASH(250), VIDEO(200), AUDIO(50) }
}

/** What a page in the in-app browser turned out to hold. */
class Page(val url: String, val title: String?, val image: String?, val userAgent: String, val found: List<Found>)

/** Recognises media files among the links of a page, for sites that neither engine knows. */
object MediaLinks {
    /** The file type by its first bytes, for sites whose video addresses do not name one. */
    fun containerOf(head: ByteArray): String {
        fun at(offset: Int, text: String) = head.size >= offset + text.length && text.indices.all { head[offset + it] == text[it].code.toByte() }
        return when {
            at(0, "\u001a\u0045\u00df\u00a3") -> "webm"
            at(0, "FLV") -> "flv"
            at(0, "G") && !at(4, "ftyp") -> "ts"
            else -> "mp4"
        }
    }

    private val video = setOf("mp4", "m4v", "webm", "mov", "mkv", "3gp", "flv")
    private val audio = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac")
    private val ads = listOf(
        "doubleclick.net", "googlesyndication.com", "google-analytics.com", "2mdn.net", "imasdk.googleapis.com", "adnxs.com",
        "taboola.com", "outbrain.com", "criteo.", "teads.tv", "spotxchange", "exoclick", "trafficjunky", "adsafeprotected",
    )
    private val mime = Regex("""(?:mime|mime_type|type|format)=(video|audio)(?:%2f|/|_)""", RegexOption.IGNORE_CASE)
    // Pieces of a stream: useless alone, and the stream's own list is seen as well.
    private val piece = Regex("""(?:[?&](?:bytestart|byteend|byterange|range)=)|(?:/|_|-)(?:init|seg|segment|chunk|frag)[-_]?\d*\.(?:mp4|m4a|m4v|webm)|\.m4s\b|\.ts\b""", RegexOption.IGNORE_CASE)
    private val inPage = Regex("""(?:https?:)?//[^\s"'<>\\^`{|}]+?\.(?:m3u8|mpd|mp4|webm|m4v|mp3|m4a)(?:\?[^\s"'<>\\^`{|}]*)?(?=["'\s<>\\&]|$)""", RegexOption.IGNORE_CASE)
    private val tag = Regex("""<(?:video|audio|source)\b[^>]*?\ssrc\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val meta = Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE)

    fun kindOf(url: String): Found.Kind? {
        if (!url.startsWith("http", ignoreCase = true)) return null
        val host = Links.host(url) ?: return null
        if (ads.any { it in host } || piece.containsMatchIn(url)) return null
        val ext = Links.extension(url)
        val low = url.lowercase()
        return when {
            ext == "m3u8" || ".m3u8" in low -> Found.Kind.HLS
            ext == "mpd" -> Found.Kind.DASH
            ext in video -> Found.Kind.VIDEO
            ext in audio -> Found.Kind.AUDIO
            else -> mime.find(url)?.groupValues?.get(1)?.let { if (it.equals("video", true)) Found.Kind.VIDEO else Found.Kind.AUDIO }
        }
    }

    /** Most likely "the" video first: what a visible player shows, then full streams, then plain files. */
    fun best(found: List<Found>): List<Found> = found.withIndex().sortedByDescending { (i, f) ->
        val name = f.url.substringBefore('?').lowercase()
        f.kind.weight - i.coerceAtMost(40) +
            (if (f.area > 0) 1000 else 0) +
            (if (listOf("master", "playlist", "manifest").any { it in name }) 45 else 0) -
            (if (listOf("preview", "thumb", "sprite", "teaser", "/ads/", "advert").any { it in name }) 400 else 0)
    }.map { it.value }

    /** Media named in the page's own source, in the order of how sure we can be. */
    fun fromHtml(html: String, base: String): List<Found> {
        val text = html.replace("\\u002F", "/").replace("\\u002f", "/").replace("\\/", "/").replace("\\u0026", "&").replace("&amp;", "&")
        val urls = LinkedHashSet<String>()
        meta.findAll(text).map { it.value }.filter { Regex("""og:video|og:audio|twitter:player:stream""").containsMatchIn(it) }
            .mapNotNullTo(urls) { Regex("""content\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }
        tag.findAll(text).mapTo(urls) { it.groupValues[1] }
        inPage.findAll(text).mapTo(urls) { it.value }
        return urls.mapNotNull { raw ->
            val full = absolute(raw.trim(), base) ?: return@mapNotNull null
            kindOf(full)?.let { Found(full, it) }
        }.distinctBy { it.url }.take(40)
    }

    private fun absolute(raw: String, base: String): String? = when {
        raw.startsWith("//") -> "https:$raw"
        raw.startsWith("http", ignoreCase = true) -> raw
        raw.startsWith("data:") || raw.startsWith("blob:") -> null
        else -> runCatching { URI(base).resolve(raw).toString() }.getOrNull()
    }
}
