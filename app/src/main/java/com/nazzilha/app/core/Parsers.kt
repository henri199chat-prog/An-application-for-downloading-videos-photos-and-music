package com.nazzilha.app.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.net.URI
import kotlin.math.min
import kotlin.math.roundToInt

private val json = Json { ignoreUnknownKeys = true; isLenient = true }

private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
private fun JsonObject.int(k: String) = num(k)?.roundToInt()
private fun JsonObject.arr(k: String) = this[k] as? JsonArray ?: JsonArray(emptyList())

val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "heic", "heif", "bmp")
private val AUDIO_EXTS = setOf("mp3", "m4a", "aac", "ogg", "opus", "oga", "flac", "wav", "wma", "weba", "aiff")

object Links {
    private val withScheme = Regex("""https?://[^\s<>"'،]+""", RegexOption.IGNORE_CASE)
    private val bare = Regex("""(?<![\w@.])(?:[a-z0-9-]+\.)+[a-z]{2,}(?:/[^\s<>"'،]*)?""", RegexOption.IGNORE_CASE)

    /** Finds the link inside whatever was pasted or shared ("Watch this! https://…"). */
    fun find(text: String): String? {
        val raw = withScheme.find(text)?.value ?: bare.find(text)?.value?.let { "https://$it" } ?: return null
        val url = raw.trimEnd('.', ',', ';', '!', '…', '؛', '*', '»')
            .let { if (it.endsWith(')') && '(' !in it) it.dropLast(1) else it }
        return url.takeIf { host(it) != null }
    }

    fun host(url: String): String? =
        url.substringAfter("://", "").takeWhile { it !in "/?#" }.substringAfterLast('@').substringBefore(':')
            .lowercase().removePrefix("www.").takeIf { it.isNotEmpty() }

    fun extension(url: String): String =
        url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "").lowercase()

    private fun isOn(url: String, vararg sites: String): Boolean {
        val h = host(url) ?: return false
        return sites.any { if (it.endsWith(".")) h.startsWith(it) || ".$it" in h else h == it || h.endsWith(".$it") }
    }

    /** Sites that only ever link to videos: no need to ask whether the link is a picture. */
    fun isVideoSite(url: String) = isOn(
        url, "youtube.com", "youtu.be", "dailymotion.com", "dai.ly", "vimeo.com", "twitch.tv", "kick.com", "soundcloud.com", "rumble.com", "bilibili.com",
    )

    /** Sites whose posts are often photos, so the photo engine starts right away. */
    fun isPhotoSite(url: String) = isOn(
        url, "instagram.com", "twitter.com", "x.com", "pinterest.", "pin.it", "reddit.com", "redd.it", "imgur.com",
        "flickr.com", "tumblr.com", "bsky.app", "threads.net", "threads.com", "deviantart.com", "artstation.com",
        "pixiv.net", "unsplash.com", "500px.com", "tiktok.com", "facebook.com", "vk.com", "weibo.com",
        "snapchat.com", "behance.net", "vsco.co", "giphy.com", "tenor.com", "xiaohongshu.com", "xhslink.com",
    )
}

object VideoParser {
    /** Parses `yt-dlp -J`. [infoFile] is where that same JSON was stored. */
    fun parse(text: String, pageUrl: String, infoFile: String?, playlistIndex: Int? = null): Analysis {
        val root = json.parseToJsonElement(text) as? JsonObject
            ?: throw EngineException(ErrorKind.NOTHING_FOUND, "empty result")
        val entries = root.arr("entries").filterIsInstance<JsonObject>()
        if (root.str("_type") in setOf("playlist", "multi_video") || entries.isNotEmpty()) {
            return Analysis(
                pageUrl = pageUrl,
                title = root.str("title") ?: Links.host(pageUrl).orEmpty(),
                author = root.str("uploader") ?: root.str("channel"),
                thumbnail = thumbnail(root) ?: entries.firstNotNullOfOrNull(::thumbnail),
                entries = entries.mapIndexedNotNull { i, e -> entry(i + 1, e) },
            )
        }
        return single(root, pageUrl, infoFile, playlistIndex)
    }

    private fun entry(index: Int, e: JsonObject): Entry? {
        val embedded = e.arr("formats").isNotEmpty()
        val url = e.str("webpage_url") ?: e.str("url")
        if (!embedded && url == null) return null
        return Entry(
            index = index,
            title = e.str("title") ?: "$index",
            thumbnail = thumbnail(e),
            durationSec = e.int("duration"),
            url = if (embedded) null else e.str("url") ?: url,
            embedded = if (embedded) e.toString() else null,
        )
    }

    private fun thumbnail(o: JsonObject): String? =
        o.str("thumbnail") ?: o.arr("thumbnails").filterIsInstance<JsonObject>().lastOrNull()?.str("url")

    private class Format(o: JsonObject, duration: Double?) {
        val id = o.str("format_id").orEmpty()
        /** An address without a file type is nearly always MP4; the finished file is named by what is in it. */
        val ext = o.str("ext").orEmpty().lowercase().let { if (it == "unknown_video") "mp4" else it }
        val width = o.int("width")
        val height = o.int("height")
        private val vcodec = o.str("vcodec")
        private val acodec = o.str("acodec")
        val fps = o.int("fps")
        val hdr = (o.str("dynamic_range") ?: "SDR") != "SDR"
        val drm = (o["has_drm"] as? JsonPrimitive)?.contentOrNull == "true"
        val tbr = o.num("tbr") ?: 0.0
        val abr = o.num("abr") ?: tbr
        val language = o.num("language_preference") ?: -1.0
        val isStoryboard = ext == "mhtml"
        val hasVideo = !isStoryboard && vcodec != "none" && !(vcodec == null && ext in AUDIO_EXTS) && ext !in IMAGE_EXTS
        val hasAudio = !isStoryboard && acodec != "none" && ext !in IMAGE_EXTS && (acodec != null || vcodec == null || hasVideo)
        val size = (o.num("filesize") ?: o.num("filesize_approx")
            ?: if (tbr > 0 && duration != null) tbr * 125 * duration else null)?.toLong()
        val quality = when {
            width != null && height != null -> min(width, height)
            else -> height
        }

        /** Phones play H.264 everywhere; newer codecs only win when H.264 is not offered. */
        val codecRank = when {
            vcodec == null -> 2
            vcodec.startsWith("avc") || vcodec.startsWith("h264") -> 4
            vcodec.startsWith("hev") || vcodec.startsWith("hvc") || vcodec.startsWith("h265") -> 3
            vcodec.startsWith("vp") -> 2
            else -> 1
        }
        val mp4Audio = ext == "m4a" || ext == "mp4" || acodec?.startsWith("mp4a") == true
    }

    private fun single(o: JsonObject, pageUrl: String, infoFile: String?, playlistIndex: Int?): Analysis {
        if (o.str("live_status") == "is_live" || o.str("is_live") == "true") {
            throw EngineException(ErrorKind.LIVE, "live stream")
        }
        val duration = o.num("duration")
        val raw = o.arr("formats").filterIsInstance<JsonObject>().ifEmpty { listOf(o) }
        val all = raw.map { Format(it, duration) }.filter { it.id.isNotEmpty() }
        val formats = all.filter { !it.drm }
        if (formats.none { it.hasVideo || it.hasAudio } && all.any { it.drm }) {
            throw EngineException(ErrorKind.DRM, "DRM protected")
        }

        val audio = formats.filter { it.hasAudio && !it.hasVideo }
            .maxWithOrNull(compareBy<Format>({ it.language }, { it.mp4Audio }, { it.abr }))
        val withPicture = formats.filter { it.hasVideo }
        // Formats without a stated resolution are only useful when there is nothing better.
        val sized = withPicture.filter { it.quality != null }.ifEmpty { withPicture }

        val videos = sized.groupBy { it.quality }.map { (quality, group) ->
            // Prefer a real sound track over a muted stream when nothing separate exists.
            val pool = if (audio == null && group.any { it.hasAudio }) group.filter { it.hasAudio } else group
            val best = pool.maxWith(
                compareBy({ !it.hdr }, { it.codecRank }, { it.ext == "mp4" }, { it.fps ?: 0 }, { it.language }, { it.tbr }),
            )
            val limit = best.height?.let { "[height<=$it]" }.orEmpty()
            val fallback = "bv*$limit+ba/b$limit/bv*+ba/b"
            val merge = !best.hasAudio && audio != null
            VideoOption(
                quality = quality,
                fps = best.fps,
                ext = if (best.ext == "webm" && merge && audio!!.mp4Audio) "mp4" else best.ext,
                selector = (if (merge) "${best.id}+${audio!!.id}" else best.id) + "/" + fallback,
                sizeBytes = best.size?.let { it + (if (merge) audio?.size ?: 0 else 0) },
                singleFile = !merge,
                silentSelector = "${best.id}/bv$limit/b$limit/b",
                silentSizeBytes = best.size,
                hasSound = best.hasAudio || merge,
            )
        }.sortedByDescending { it.quality ?: 0 }

        // With no separate sound track, take a small video that still carries good sound instead of the largest one.
        val withSound = withPicture.filter { it.hasAudio }
        val audioSource = audio?.id
            ?: (withSound.filter { (it.quality ?: 0) >= 360 }.minByOrNull { it.size ?: Long.MAX_VALUE } ?: withSound.maxByOrNull { it.tbr })?.id
        val audios = if (audioSource == null) emptyList() else {
            val selector = "$audioSource/ba/b"
            fun size(kbps: Int) = duration?.let { (it * kbps * 125).toLong() }
            listOf(320, 192, 128).map { AudioOption("mp3", it, selector, size(it)) } +
                AudioOption("m4a", null, if (audio != null) "ba[ext=m4a]/$selector" else selector, audio?.size)
        }

        val cover = thumbnail(o)
        return Analysis(
            pageUrl = o.str("webpage_url") ?: pageUrl,
            title = o.str("title") ?: o.str("id") ?: Links.host(pageUrl).orEmpty(),
            author = o.str("uploader") ?: o.str("channel") ?: o.str("artist"),
            thumbnail = cover,
            durationSec = duration?.roundToInt(),
            videos = videos,
            audios = audios,
            images = listOfNotNull(cover?.let { ImageItem(it, referer = pageUrl, isCover = true) }),
            infoFile = infoFile,
            playlistIndex = playlistIndex,
        )
    }
}

object PhotoParser {
    /** Parses `gallery-dl -j`: a list of `[3, url, metadata]` messages, or `[-1, error]`. */
    fun parse(text: String, pageUrl: String): Pair<String?, List<ImageItem>> {
        val root = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonArray ?: return null to emptyList()
        var title: String? = null
        val images = root.filterIsInstance<JsonArray>().mapNotNull { m ->
            when ((m.getOrNull(0) as? JsonPrimitive)?.contentOrNull) {
                "-1" -> {
                    val e = m.getOrNull(1) as? JsonObject
                    throw Errors.from("${e?.str("error")}: ${e?.str("message")}")
                }
                "3" -> {
                    val url = (m.getOrNull(1) as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                    val meta = m.getOrNull(2) as? JsonObject ?: JsonObject(emptyMap())
                    if (title == null) title = listOf("title", "content", "description", "caption").firstNotNullOfOrNull(meta::str)
                    val ext = (meta.str("extension") ?: Links.extension(url)).lowercase()
                    if (!url.startsWith("http") || ext !in IMAGE_EXTS) null
                    else ImageItem(url, meta.int("width")?.takeIf { it > 0 }, meta.int("height")?.takeIf { it > 0 }, pageUrl)
                }
                else -> null
            }
        }
        return title?.lineSequence()?.firstOrNull { it.isNotBlank() }?.take(120) to images.distinctBy { it.url }
    }
}

/** Last resort for ordinary web pages: the pictures the page itself declares or shows. */
object PageParser {
    private val meta = Regex("""<meta\s[^>]*>""", RegexOption.IGNORE_CASE)
    private val img = Regex("""<img\s[^>]*>""", RegexOption.IGNORE_CASE)
    private val titleTag = Regex("""<title[^>]*>([^<]*)""", RegexOption.IGNORE_CASE)
    private fun attr(tag: String, name: String) =
        Regex("""\s$name\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE).find(tag)
            ?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }?.let(::unescape)?.takeIf { it.isNotBlank() }

    private fun unescape(s: String) = s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
        .replace("&#x27;", "'").replace("&lt;", "<").replace("&gt;", ">")

    fun parse(html: String, pageUrl: String): Pair<String?, List<ImageItem>> {
        val metas = meta.findAll(html).map { it.value }.toList()
        fun metaValues(vararg names: String) = metas
            .filter { (attr(it, "property") ?: attr(it, "name"))?.lowercase() in names }.mapNotNull { attr(it, "content") }

        val declared = metaValues("og:image", "og:image:url", "og:image:secure_url", "twitter:image", "twitter:image:src")
        val shown = img.findAll(html).map { it.value }.mapNotNull { tag ->
            val small = (attr(tag, "width")?.toIntOrNull() ?: 999) < 120 || (attr(tag, "height")?.toIntOrNull() ?: 999) < 120
            if (small) null else largest(attr(tag, "srcset") ?: attr(tag, "data-srcset"))
                ?: attr(tag, "data-src") ?: attr(tag, "data-original") ?: attr(tag, "src")
        }
        val images = (declared.asSequence() + shown).mapNotNull { resolve(pageUrl, it) }
            .filter { Links.extension(it) !in setOf("svg", "ico") }.distinct().take(40)
            .map { ImageItem(it, referer = pageUrl) }.toList()
        val title = metaValues("og:title").firstOrNull() ?: titleTag.find(html)?.groupValues?.get(1)?.let(::unescape)?.trim()
        return title?.ifBlank { null } to images
    }

    private fun largest(srcset: String?): String? = srcset?.split(Regex(""",\s+"""))
        ?.map { it.trim().split(Regex("""\s+""")) }
        ?.maxByOrNull { it.getOrNull(1)?.dropLast(1)?.toDoubleOrNull() ?: 0.0 }?.firstOrNull()?.ifBlank { null }

    private fun resolve(base: String, ref: String): String? = runCatching {
        if (ref.startsWith("http")) ref else URI(base).resolve(ref.replace(" ", "%20")).toString()
    }.getOrNull()?.takeIf { it.startsWith("http") }
}

object Errors {
    private fun has(text: String, vararg needles: String) = needles.any { it in text }

    fun from(raw: String): EngineException {
        val t = raw.lowercase()
        val kind = when {
            has(t, "drm") -> ErrorKind.DRM
            has(t, "no space left", "enospc") -> ErrorKind.STORAGE
            has(
                t, "failed to resolve", "name resolution", "no address associated", "network is unreachable", "timed out",
                "connection refused", "connection reset", "unable to connect", "unable to resolve host", "errno 7]", "connectionerror",
            ) -> ErrorKind.NETWORK
            has(t, "http error 429", "too many requests", "rate-limit", "rate limit") && !has(t, "login") -> ErrorKind.RATE_LIMIT
            has(
                t, "log in", "login", "logged-in", "logged in", "sign in", "cookies", "authrequired", "authentication",
                "authorizationerror", "age-restricted", "private",
            ) -> ErrorKind.LOGIN
            has(t, "your country", "geo restrict", "geo-restrict", "your location", "region") -> ErrorKind.GEO
            has(
                t, "video unavailable", "has been removed", "not available", "no longer available", "http error 404", "404 not found",
                "does not exist", "notfounderror", "been deleted",
            ) -> ErrorKind.UNAVAILABLE
            // The page has a video but its formats could not be read; unlike "no video in this post", that is a failure.
            has(t, "no video formats found") -> ErrorKind.UNKNOWN
            has(t, "live event will begin", "premieres in") -> ErrorKind.LIVE
            has(t, "unsupported url", "no video", "no media", "nosuchextractor", "unsupported", "not a valid url") -> ErrorKind.NOTHING_FOUND
            else -> ErrorKind.UNKNOWN
        }
        val line = raw.lineSequence().lastOrNull { it.startsWith("ERROR") } ?: raw.trim().lines().last()
        return EngineException(kind, line.removePrefix("ERROR:").substringBefore("; please report").trim().take(300))
    }
}
