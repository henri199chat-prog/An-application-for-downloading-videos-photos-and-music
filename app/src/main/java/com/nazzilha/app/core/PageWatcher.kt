package com.nazzilha.app.core

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.coroutines.resume

/**
 * Opens a page in a browser view and notes every video or sound file it loads. This finds the video on sites that
 * no engine knows, because the page itself does the work. Main thread only.
 *
 * With [guided] a person is using the page; otherwise it is only watched, and may not wander off to other sites.
 */
@SuppressLint("SetJavaScriptEnabled")
class PageWatcher(context: Context, private val guided: Boolean) {
    private val seen = MutableStateFlow<List<Found>>(emptyList())
    val found: StateFlow<List<Found>> = seen
    private var host: String? = null
    @Volatile private var started = false
    private var loaded = false
    private var gone = false
    private var title: String? = null
    private var image: String? = null

    val view = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = guided
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        // Players on some sites refuse embedded browsers.
        settings.userAgentString = settings.userAgentString.replace("; wv)", ")")
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        setDownloadListener { url, _, _, mime, _ -> note(url, if (mime?.startsWith("audio/") == true) Found.Kind.AUDIO else if (mime?.startsWith("video/") == true) Found.Kind.VIDEO else null) }
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = null.also {
                started = true
                val url = request.url.toString()
                // Only players ask for a file "from byte 0 on"; that reveals videos whose address does not say what they are.
                val player = request.requestHeaders.entries.any { it.key.equals("Range", true) && it.value == "bytes=0-" }
                note(url, if (player) Found.Kind.VIDEO else null)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (request.url.scheme != "http" && request.url.scheme != "https") return true
                return !guided && loaded && request.isForMainFrame && Links.host(url) != host
            }

            override fun onPageFinished(view: WebView, url: String) {
                loaded = true
                host = Links.host(url)
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                gone = true
                return true
            }
        }
    }

    private fun note(url: String, fallback: Found.Kind?) {
        val kind = MediaLinks.kindOf(url) ?: fallback?.takeIf { url.startsWith("http") } ?: return
        seen.update { list -> if (list.any { it.url == url } || list.size >= 60) list else list + Found(url, kind) }
    }

    fun open(url: String) = view.loadUrl(url)

    /** Watches the page until its video shows up, or for at most [limitMs]. */
    suspend fun find(url: String, limitMs: Long): Page? {
        if (view.width == 0) {
            // Not on screen: still give the page a size, or players will not load.
            view.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, 1080, 1920)
        }
        open(url)
        // The very first browser view of a run takes a while to start; that is not held against the page.
        val opened = SystemClock.elapsedRealtime()
        while (!started && !gone && SystemClock.elapsedRealtime() - opened < 15_000) delay(100)
        val start = SystemClock.elapsedRealtime()
        var first = 0L
        var ready = 0L
        var taps = 0
        var now = start
        // A page that opened late, on a slow phone or connection, still gets its player touched.
        while (!gone && (now - start < limitMs || (ready != 0L && now - start < limitMs + 12_000))) {
            delay(400)
            inspect(play = true)
            now = SystemClock.elapsedRealtime()
            // A moment more, so the full list of qualities and the player's size are known too.
            if (first == 0L && seen.value.isNotEmpty()) first = now
            if (first != 0L && now - first > 1200) break
            if (ready == 0L && loaded) ready = now
            if (ready != 0L) {
                if (taps == 0 && now - ready > 1200) { taps++; tap() }
                if (taps == 1 && now - ready > 4000) { taps++; tap() }
                if (now - ready > 7000) break
            }
        }
        return if (seen.value.isEmpty()) null else page(url)
    }

    /** What the page holds right now. */
    suspend fun snapshot(): Page {
        inspect(play = false)
        return page(view.url.orEmpty())
    }

    private fun page(fallback: String) = Page(view.url ?: fallback, title, image, view.settings.userAgentString, seen.value)

    private suspend fun ask(script: String): JsonObject? {
        if (gone) return null
        val raw = kotlinx.coroutines.withTimeoutOrNull(3000) {
            suspendCancellableCoroutine<String?> { c -> view.evaluateJavascript(script) { if (c.isActive) c.resume(it) } }
        } ?: return null
        val text = runCatching { (Json.parseToJsonElement(raw) as? JsonPrimitive)?.contentOrNull }.getOrNull() ?: return null
        return runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
    }

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.number(key: String) = (this[key] as? JsonPrimitive)?.intOrNull ?: 0

    private suspend fun inspect(play: Boolean) {
        val o = ask(INSPECT.replace("PLAY", "$play")) ?: return
        title = o.text("title") ?: title
        image = o.text("image") ?: image
        (o["media"] as? JsonArray)?.filterIsInstance<JsonObject>()?.forEach { m ->
            val url = m.text("src") ?: return@forEach
            val kind = MediaLinks.kindOf(url) ?: if (m.text("tag") == "AUDIO") Found.Kind.AUDIO else Found.Kind.VIDEO
            val area = m.number("w") * m.number("h")
            seen.update { list -> list.filterNot { it.url == url } + Found(url, kind, area) }
        }
    }

    /** Touches the player as a finger would: many load nothing until then. */
    private suspend fun tap() {
        val o = ask(TARGET) ?: return
        val scale = view.width.toFloat() / o.number("page").coerceAtLeast(1)
        val x = o.number("x") * scale
        val y = o.number("y") * scale
        if (x <= 0 || y <= 0) return
        val now = SystemClock.uptimeMillis()
        for ((action, at) in listOf(MotionEvent.ACTION_DOWN to now, MotionEvent.ACTION_UP to now + 60)) {
            val e = MotionEvent.obtain(now, at, action, x, y, 0)
            view.dispatchTouchEvent(e)
            e.recycle()
        }
    }

    fun close() {
        view.stopLoading()
        view.destroy()
    }

    private companion object {
        const val INSPECT = """(function(){try{
            var media=[];
            document.querySelectorAll('video,audio').forEach(function(m){
              var r=m.getBoundingClientRect(), s=m.currentSrc||m.src||((m.querySelector('source')||{}).src)||'';
              if(PLAY&&m.paused&&m.tagName==='VIDEO'){m.muted=true;var p=m.play();if(p&&p.catch)p.catch(function(){});}
              if(/^https?:/.test(s))media.push({src:s,tag:m.tagName,w:Math.round(r.width),h:Math.round(r.height)});
            });
            var g=function(n){var e=document.querySelector('meta[property="'+n+'"],meta[name="'+n+'"]');return e?e.content:''};
            return JSON.stringify({title:g('og:title')||document.title,image:g('og:image'),media:media});
          }catch(e){return '{}'}})()"""

        const val TARGET = """(function(){try{
            var best=null,size=0;
            var see=function(e,bonus){var r=e.getBoundingClientRect(),a=r.width*r.height*bonus;
              if(r.width>20&&r.height>20&&r.top>=0&&r.top<innerHeight&&a>size){size=a;best=r;}};
            document.querySelectorAll('.vjs-big-play-button,.jw-icon-display,.plyr__control--overlaid,[class*="play-button"],[class*="playButton"],[class*="play_button"],button[aria-label*="lay"]').forEach(function(e){see(e,1000)});
            document.querySelectorAll('video,iframe').forEach(function(e){see(e,1)});
            if(!best)return '{}';
            return JSON.stringify({x:Math.round(best.left+best.width/2),y:Math.round(best.top+best.height/2),page:innerWidth});
          }catch(e){return '{}'}})()"""
    }
}
