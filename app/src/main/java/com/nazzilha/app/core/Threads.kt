package com.nazzilha.app.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToInt

/** Threads is supported by neither engine, but its post pages carry the full post as JSON. */
object Threads {
    private val postPath = Regex("""/(?:post|t)/([A-Za-z0-9_-]+)""")
    private val script = Regex("""<script type="application/json"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

    fun matches(url: String): Boolean =
        Links.host(url).let { it == "threads.com" || it == "threads.net" } &&
            (postPath.containsMatchIn(url) || "/share/" in url)

    /**
     * Reads the post that [finalUrl] (the address after redirects) points to. [saveInfo] stores the description of a
     * video, in the video engine's own format, and returns the file's path.
     */
    fun parse(html: String, finalUrl: String, saveInfo: (String) -> String): Analysis {
        val code = postPath.find(finalUrl)?.groupValues?.get(1)
            ?: throw EngineException(ErrorKind.UNAVAILABLE, "Threads: the link did not lead to a post ($finalUrl)")
        // The page also lists similar posts by other people, so only an exact match counts.
        val post = script.findAll(html).map { it.groupValues[1] }
            .filter { "\"$code\"" in it && "image_versions2" in it }
            .mapNotNull { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
            .firstNotNullOfOrNull { find(it, code) }
            ?: throw EngineException(ErrorKind.UNAVAILABLE, "Threads: post $code is not visible without signing in")

        val items = media(post).ifEmpty {
            // "Look at this" posts carry their media in the post they quote.
            val shared = post.obj("text_post_app_info")?.obj("share_info")
            listOf("quoted_post", "reposted_post").firstNotNullOfOrNull { k -> shared?.obj(k)?.let(::media)?.ifEmpty { null } }.orEmpty()
        }
        val author = post.obj("user")?.text("username")
        val title = post.obj("caption")?.text("text")?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()?.take(120)
            ?: "Threads ${author ?: code}"
        val images = items.filter { !it.isVideo }.mapNotNull { it.picture }
        val videos = items.filter { it.isVideo }
        fun info(index: Int, video: Item) = video.info(if (index == 0) code else "$code-${index + 1}", title, author, finalUrl)

        val result = when (videos.size) {
            0 -> Analysis(finalUrl, title, author, images.firstOrNull()?.url)
            1 -> info(0, videos[0]).let { VideoParser.parse(it, finalUrl, saveInfo(it)) }
            else -> Analysis(
                finalUrl, title, author, videos[0].picture?.url,
                entries = videos.mapIndexed { i, v ->
                    Entry(i + 1, "$title ${i + 1}", v.picture?.url, v.manifest.duration?.roundToInt(), null, info(i, v))
                },
            )
        }
        return (if (images.isEmpty()) result else result.copy(images = images))
            .also { if (it.isEmpty) throw EngineException(ErrorKind.NOTHING_FOUND, "Threads: post $code has only text") }
    }

    private fun find(e: JsonElement, code: String): JsonObject? = when (e) {
        is JsonObject ->
            if (e.text("code") == code && "image_versions2" in e) e else e.values.firstNotNullOfOrNull { find(it, code) }
        is JsonArray -> e.firstNotNullOfOrNull { find(it, code) }
        else -> null
    }

    private fun media(post: JsonObject): List<Item> =
        post.list("carousel_media").ifEmpty { listOf(post) }.map(::Item).filter { it.isVideo || it.picture != null }

    private class Item(private val o: JsonObject) {
        private val files = o.list("video_versions").filter { it.text("url") != null }.distinctBy { it.text("url") }
        private val hasSound = o.text("has_audio") != "false"
        val manifest = Manifest(o.text("video_dash_manifest"))
        val isVideo = files.isNotEmpty() || manifest.formats.isNotEmpty()
        val picture = o.obj("image_versions2")?.list("candidates")?.filter { it.text("url") != null }?.maxByOrNull { it.number("width") ?: 0 }
            ?.let { ImageItem(it.text("url")!!, it.number("width"), it.number("height")) }

        fun info(id: String, title: String, author: String?, page: String): String = buildJsonObject {
            put("id", id)
            put("title", title)
            put("uploader", author)
            put("webpage_url", page)
            put("extractor", "generic")
            put("extractor_key", "Generic")
            put("thumbnail", picture?.url)
            put("duration", manifest.duration)
            put("formats", buildJsonArray {
                manifest.formats.forEach(::add)
                files.forEachIndexed { i, f ->
                    add(buildJsonObject {
                        put("format_id", "web$i")
                        put("url", f.text("url"))
                        put("ext", "mp4")
                        put("protocol", "https")
                        put("width", f.number("width"))
                        put("height", f.number("height"))
                        put("vcodec", "h264")
                        put("acodec", if (hasSound) "aac" else "none")
                    })
                }
            })
        }.let { o -> JsonObject(o.filterValues { it != JsonNull }) }.toString()
    }

    /** The list of resolutions, each one a plain file with either picture or sound. */
    private class Manifest(xml: String?) {
        private val root: Element? = xml?.let {
            runCatching { DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(InputSource(StringReader(it))).documentElement }.getOrNull()
        }
        val duration: Double? = root?.getAttribute("mediaPresentationDuration")?.let { iso ->
            Regex("""PT(?:(\d+)H)?(?:(\d+)M)?(?:([\d.]+)S)?""").matchEntire(iso)?.groupValues?.drop(1)
                ?.map { it.toDoubleOrNull() ?: 0.0 }?.let { (h, m, s) -> h * 3600 + m * 60 + s }?.takeIf { it > 0 }
        }
        val formats: List<JsonObject> = root?.getElementsByTagName("Representation")?.let { nodes ->
            (0 until nodes.length).map { nodes.item(it) as Element }.mapNotNull(::format)
        }.orEmpty()

        private fun format(r: Element): JsonObject? {
            val url = r.getElementsByTagName("BaseURL").item(0)?.textContent?.trim()?.takeIf { it.startsWith("http") } ?: return null
            val type = r.getAttribute("mimeType").ifEmpty { (r.parentNode as? Element)?.getAttribute("mimeType").orEmpty() }
            val sound = type.startsWith("audio")
            if (!sound && !type.startsWith("video")) return null
            return buildJsonObject {
                put("format_id", "dash-" + r.getAttribute("id"))
                put("url", url)
                put("ext", if (sound) "m4a" else "mp4")
                put("container", if (sound) "m4a_dash" else "mp4_dash")
                put("protocol", "https")
                put("vcodec", if (sound) "none" else r.getAttribute("codecs"))
                put("acodec", if (sound) r.getAttribute("codecs") else "none")
                r.getAttribute("bandwidth").toDoubleOrNull()?.let { put("tbr", it / 1000) }
                r.getAttribute("FBContentLength").toLongOrNull()?.let { put("filesize", it) }
                r.getAttribute("width").toIntOrNull()?.let { put("width", it) }
                r.getAttribute("height").toIntOrNull()?.let { put("height", it) }
            }
        }
    }

    private fun JsonObject.obj(k: String) = this[k] as? JsonObject
    private fun JsonObject.list(k: String) = (this[k] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
    private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.number(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
}
