package com.nazzilha.app.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException

/** Turns a link into a list of things that can be downloaded, trying several methods in turn. */
object Analyzer {
    suspend fun analyze(url: String): Analysis {
        if (Threads.matches(url)) return threads(url)
        val probe = Http.probe(url)
        if (probe != null && probe.mime.startsWith("image/")) return directImage(url)

        return try {
            attempt(url, probe)
        } catch (e: EngineException) {
            // An outdated engine is the usual reason for odd failures: refresh it and try once more.
            val worthRetry = e.kind == ErrorKind.UNKNOWN || e.kind == ErrorKind.NOTHING_FOUND
            val updated = worthRetry && try { Engine.update() } catch (c: CancellationException) { throw c } catch (_: Exception) { false }
            if (updated) attempt(url, probe) else throw e
        }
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

    private suspend fun attempt(url: String, probe: Http.Probe?): Analysis = coroutineScope {
        val early = if (Links.isPhotoSite(url)) async { runCatching { photos(url) } } else null
        val video = runCatching { video(url) }
        video.exceptionOrNull()?.let { if (it !is EngineException) throw it }
        val found = video.getOrNull()

        val needPhotos = found == null || (found.videos.isEmpty() && found.entries.isEmpty()) || early != null
        val photos = if (needPhotos) early?.await() ?: runCatching { photos(url) } else null
        photos?.exceptionOrNull()?.let { if (it !is EngineException) throw it }
        val (photoTitle, images) = photos?.getOrNull() ?: (null to emptyList())

        if (found != null && !found.isEmpty) {
            // Real photos of the post replace the plain video cover.
            return@coroutineScope if (images.isEmpty()) found else found.copy(images = images)
        }
        if (images.isNotEmpty()) {
            return@coroutineScope Analysis(url, photoTitle ?: Links.host(url).orEmpty(), Links.host(url), images.first().url, images = images)
        }

        val errors = listOfNotNull(video.exceptionOrNull(), photos?.exceptionOrNull()).filterIsInstance<EngineException>()
        // A site asking for sign-in would only offer its own logo as a "picture".
        val firm = errors.firstOrNull {
            it.kind in setOf(ErrorKind.LOGIN, ErrorKind.DRM, ErrorKind.GEO, ErrorKind.LIVE, ErrorKind.RATE_LIMIT, ErrorKind.UNAVAILABLE)
        }
        if (firm != null) throw firm
        // The video engine knows this site but failed: say so rather than offering a logo as if it were the result.
        (video.exceptionOrNull() as? EngineException)?.let { if (it.kind != ErrorKind.NOTHING_FOUND) throw it }
        probe?.html?.let { html ->
            val (title, found2) = PageParser.parse(html, probe.finalUrl)
            if (found2.isNotEmpty()) {
                return@coroutineScope Analysis(url, title ?: Links.host(url).orEmpty(), Links.host(url), found2.first().url, images = found2)
            }
        }
        throw errors.firstOrNull { it.kind == ErrorKind.NETWORK } ?: errors.firstOrNull() ?: EngineException(ErrorKind.NOTHING_FOUND, "")
    }

    /** Sites sometimes refuse one request and accept the next, so an unexplained failure gets a second try. */
    private suspend fun video(url: String): Analysis = try {
        videoOnce(url)
    } catch (e: EngineException) {
        if (e.kind != ErrorKind.UNKNOWN) throw e
        delay(1500)
        videoOnce(url)
    }

    private suspend fun videoOnce(url: String): Analysis {
        val r = Engine.ytdlp(listOf("-J", "--flat-playlist", "--no-playlist", "-I", "1:100", "--no-warnings", "--", url))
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
