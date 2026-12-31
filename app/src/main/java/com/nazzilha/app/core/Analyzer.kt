package com.nazzilha.app.core

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Turns a link into a list of things that can be downloaded, trying several methods in turn. */
object Analyzer {
    /** Failures that a closer look at the page cannot change. */
    private val firm = setOf(ErrorKind.DRM, ErrorKind.GEO, ErrorKind.LIVE, ErrorKind.NETWORK, ErrorKind.STORAGE, ErrorKind.UNAVAILABLE)

    private class Recent(val at: Long, val analysis: Analysis)
    private val recent = LinkedHashMap<String, Recent>()

    /**
     * [look] opens the page in the in-app browser and reports the media it loads.
     * [show] receives a usable first result while the rest is still being looked up.
     */
    suspend fun analyze(url: String, look: suspend (String, Long) -> Page?, show: (Analysis) -> Unit): Analysis {
        synchronized(recent) { recent[url] }?.let { r ->
            // Sites sign their file links for a limited time, so an old result is not reused.
            val fresh = System.currentTimeMillis() - r.at < 15 * 60_000 && r.analysis.infoFile?.let { File(it).exists() } != false
            if (fresh) return r.analysis
        }
        val result = find(url, look, show)
        synchronized(recent) {
            recent[url] = Recent(System.currentTimeMillis(), result)
            if (recent.size > 20) recent.remove(recent.keys.first())
        }
        return result
    }

    fun forget() = synchronized(recent) { recent.clear() }

    private suspend fun find(url: String, look: suspend (String, Long) -> Page?, show: (Analysis) -> Unit): Analysis {
        if (Threads.matches(url)) return threads(url)
        val error = try {
            return attempt(url, show)
        } catch (e: EngineException) { e }
        if (error.kind in firm) throw error

        // Neither engine knows how to read this page: look for media in it, first in its source, then while it plays.
        val page = try { Http.open(url, asPage = true) } catch (_: IOException) { null } catch (_: IllegalArgumentException) { null }
        val html = page?.html
        val (title, images) = html?.let { withContext(Dispatchers.Default) { PageParser.parse(it, page.finalUrl) } } ?: (null to emptyList())
        if (html != null) {
            val named = withContext(Dispatchers.Default) { MediaLinks.fromHtml(html, page.finalUrl) }
            fromPage(Page(page.finalUrl, title, images.firstOrNull()?.url, Http.USER_AGENT, named))?.let { return it }
        }
        // A site asking for sign-in would only offer its own logo as a "picture".
        val pictures = if (error.kind == ErrorKind.NOTHING_FOUND && images.isNotEmpty()) {
            Analysis(url, title ?: Links.host(url).orEmpty(), Links.host(url), images.first().url, images = images, onlyPictures = true)
        } else null
        pictures?.let(show)

        look(url, if (error.kind == ErrorKind.LOGIN) 9_000 else 16_000)?.let { seen -> fromPage(seen)?.let { return it } }
        if (pictures != null) return pictures

        // An outdated engine is the usual reason for odd failures: refresh it and try once more.
        val worthRetry = error.kind == ErrorKind.UNKNOWN || error.kind == ErrorKind.NOTHING_FOUND
        val updated = worthRetry && try { Engine.updateIfStale(6 * 3600_000L) } catch (_: IOException) { false } catch (_: IllegalStateException) { false }
        if (updated) return attempt(url, show)
        throw error
    }

    /** Reads the media that was seen in a page, best candidate first. Null when none of it can be used. */
    suspend fun fromPage(page: Page): Analysis? {
        for (f in MediaLinks.best(page.found).take(3)) {
            val options = listOf("--referer", page.url, "--user-agent", page.userAgent)
            val a = try {
                videoOnce(f.url, options, Cookies.linesFor(f.url))
            } catch (e: EngineException) {
                if (e.kind == ErrorKind.DRM || e.kind == ErrorKind.NETWORK) throw e
                continue
            }
            if (a.videos.isEmpty() && a.audios.isEmpty()) continue
            return a.copy(
                pageUrl = f.url, title = page.title?.takeIf { it.isNotBlank() } ?: a.title, author = Links.host(page.url),
                thumbnail = page.image ?: a.thumbnail, referer = page.url,
                images = listOfNotNull(page.image?.let { ImageItem(it, referer = page.url, isCover = true) }),
            )
        }
        return null
    }

    private suspend fun threads(url: String): Analysis {
        val page = try { Http.open(url, asPage = true) } catch (e: IOException) { throw EngineException(ErrorKind.NETWORK, e.toString()) }
        val html = page?.html ?: throw EngineException(ErrorKind.UNAVAILABLE, "Threads: the page could not be opened")
        return withContext(Dispatchers.Default) { Threads.parse(html, page.finalUrl, ::saveInfo) }
    }

    private fun saveInfo(text: String): String = Engine.newInfoFile().apply { writeText(text) }.path

    fun openEntry(parent: Analysis, entry: Entry): Analysis? = entry.embedded?.let { text ->
        VideoParser.parse(text, parent.pageUrl, saveInfo(text), entry.index)
    }

    private fun directImage(url: String): Analysis {
        val name = url.substringBefore('?').substringAfterLast('/').substringBeforeLast('.').ifBlank { Links.host(url).orEmpty() }
        return Analysis(
            pageUrl = url, title = runCatching { java.net.URLDecoder.decode(name, "UTF-8") }.getOrDefault(name),
            author = Links.host(url), thumbnail = url, images = listOf(ImageItem(url)),
        )
    }

    /** Keeps an engine's refusal as a value; anything else, such as cancellation, goes on up. */
    private suspend fun <T> outcome(block: suspend () -> T): Result<T> =
        try { Result.success(block()) } catch (e: EngineException) { Result.failure(e) }

    private suspend fun attempt(url: String, show: (Analysis) -> Unit): Analysis = coroutineScope {
        val early = if (Links.isPhotoSite(url)) async { outcome { photos(url) } } else null
        val video = async { outcome { video(url) } }
        if (early == null && !Links.isVideoSite(url)) {
            // Asked alongside the engine, so a slow answer costs a video link no time.
            val picture: Deferred<Boolean> = async { Http.mime(url)?.startsWith("image/") == true }
            val settled = select { picture.onAwait { it }; video.onAwait { r -> if (r.isSuccess) false else null } }
            if (settled ?: picture.await()) {
                video.cancel()
                return@coroutineScope directImage(url)
            }
            picture.cancel()
        }
        val answer = video.await()
        val found = answer.getOrNull()
        if (early?.isActive == true && found != null && !found.isEmpty) show(found)

        val needPhotos = found == null || (found.videos.isEmpty() && found.entries.isEmpty()) || early != null
        val photos = if (needPhotos) early?.await() ?: outcome { photos(url) } else null
        val (photoTitle, images) = photos?.getOrNull() ?: (null to emptyList())

        if (found != null && !found.isEmpty) {
            // Real photos of the post replace the plain video cover.
            return@coroutineScope if (images.isEmpty()) found else found.copy(images = images)
        }
        if (images.isNotEmpty()) {
            return@coroutineScope Analysis(url, photoTitle ?: Links.host(url).orEmpty(), Links.host(url), images.first().url, images = images)
        }
        val errors = listOfNotNull(answer.exceptionOrNull(), photos?.exceptionOrNull()).filterIsInstance<EngineException>()
        throw errors.firstOrNull { it.kind in firm && it.kind != ErrorKind.NETWORK }
            ?: errors.firstOrNull { it.kind == ErrorKind.LOGIN || it.kind == ErrorKind.RATE_LIMIT }
            // The video engine knows this site but failed: that says more than the photo engine not knowing it.
            ?: (answer.exceptionOrNull() as? EngineException)?.takeIf { it.kind != ErrorKind.NOTHING_FOUND }
            ?: errors.firstOrNull { it.kind == ErrorKind.NETWORK } ?: errors.firstOrNull() ?: EngineException(ErrorKind.NOTHING_FOUND, "")
    }

    /** Sites sometimes refuse one request and accept the next, so an unexplained failure gets a second try. */
    private suspend fun video(url: String): Analysis = try {
        videoOnce(url)
    } catch (e: EngineException) {
        if (e.kind != ErrorKind.UNKNOWN) throw e
        delay(700)
        videoOnce(url)
    }

    private suspend fun videoOnce(url: String, options: List<String> = emptyList(), cookies: List<String> = emptyList()): Analysis {
        val r = Engine.ytdlp(listOf("-J", "--flat-playlist", "--no-playlist", "-I", "1:100", "--no-warnings") + options + listOf("--", url), cookies)
        val text = r.out.trim()
        if (r.code != 0 || !text.startsWith("{")) throw Errors.from(r.err.ifBlank { "no result (${r.code})" })
        return VideoParser.parse(text, url, saveInfo(text))
    }

    private suspend fun photos(url: String): Pair<String?, List<ImageItem>> {
        val r = Engine.galleryDl(listOf("-j", "--range", "1-60", "-R", "1", "--http-timeout", "20", "-o", "sleep-429=0", "--", url))
        val parsed = PhotoParser.parse(r.out, url)
        if (parsed.second.isEmpty() && r.code != 0) throw Errors.from(r.err.ifBlank { "unsupported" })
        return parsed
    }
}
