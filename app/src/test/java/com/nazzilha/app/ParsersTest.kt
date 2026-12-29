package com.nazzilha.app

import com.nazzilha.app.core.EngineException
import com.nazzilha.app.core.ErrorKind
import com.nazzilha.app.core.Errors
import com.nazzilha.app.core.Links
import com.nazzilha.app.core.PageParser
import com.nazzilha.app.core.PhotoParser
import com.nazzilha.app.core.VideoParser
import com.nazzilha.app.download.MediaSaver
import com.nazzilha.app.download.ProgressMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ParsersTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()
    private fun parse(name: String) = VideoParser.parse(res("$name.json"), "https://example.com/v", "/info.json")

    @Test fun `link is found inside shared text`() {
        assertEquals("https://youtu.be/abc?si=1", Links.find("شاهد هذا الفيديو https://youtu.be/abc?si=1 رائع"))
        assertEquals("https://youtu.be/abc", Links.find("(https://youtu.be/abc)."))
        assertEquals("https://vm.tiktok.com/ZM/", Links.find("vm.tiktok.com/ZM/"))
        assertEquals("https://en.wikipedia.org/wiki/A_(b)", Links.find("https://en.wikipedia.org/wiki/A_(b)"))
        assertNull(Links.find("مرحبا كيف حالك"))
        assertNull(Links.find("me@example.com"))
    }

    @Test fun `every resolution is listed once, best first`() {
        val a = parse("dm")
        assertEquals(listOf(1080, 720, 480, 288), a.videos.map { it.quality })
        assertTrue(a.videos.all { it.singleFile && it.hasSound })
        assertTrue(a.videos.first().selector.startsWith("hls-1080/"))
        assertEquals(listOf(320, 192, 128, null), a.audios.map { it.kbps })
        // Music from a combined stream must not pull the whole 1080p file.
        assertTrue(a.audios.all { it.selector.startsWith("hls-480/") })
    }

    @Test fun `portrait video is named by its short side`() {
        val a = parse("tiktok")
        assertTrue(a.videos.isNotEmpty())
        assertTrue(a.videos.all { it.quality!! <= 1080 })
        assertEquals(a.videos.size, a.videos.map { it.quality }.distinct().size)
    }

    @Test fun `audio only site offers music and no video`() {
        val a = parse("sc")
        assertTrue(a.videos.isEmpty())
        assertEquals(4, a.audios.size)
    }

    @Test fun `direct file without details still offers one quality`() {
        val a = parse("direct")
        assertEquals(listOf(null), a.videos.map { it.quality })
        assertTrue(a.videos.single().selector.startsWith("mp4/"))
    }

    @Test fun `separate streams are merged with the original language and mp4 sound`() {
        val a = VideoParser.parse(
            """{"title":"t","duration":100,"formats":[
              {"format_id":"sb0","ext":"mhtml","vcodec":"none","acodec":"none","height":90,"width":160},
              {"format_id":"140","ext":"m4a","vcodec":"none","acodec":"mp4a.40.2","abr":129,"filesize":1000,"language_preference":10},
              {"format_id":"140-fr","ext":"m4a","vcodec":"none","acodec":"mp4a.40.2","abr":130,"filesize":1000,"language_preference":-1},
              {"format_id":"251","ext":"webm","vcodec":"none","acodec":"opus","abr":160,"filesize":2000,"language_preference":10},
              {"format_id":"137","ext":"mp4","vcodec":"avc1.6","acodec":"none","width":1920,"height":1080,"fps":30,"filesize":5000},
              {"format_id":"248","ext":"webm","vcodec":"vp9","acodec":"none","width":1920,"height":1080,"fps":30,"filesize":4000},
              {"format_id":"313","ext":"webm","vcodec":"vp9","acodec":"none","width":3840,"height":2160,"fps":30,"filesize":9000}]}""",
            "https://example.com", null,
        )
        assertEquals(listOf(2160, 1080), a.videos.map { it.quality })
        assertTrue(a.videos[1].selector.startsWith("137+140/"))
        assertEquals(6000L, a.videos[1].sizeBytes)
        assertEquals("mp4", a.videos[0].ext)
        assertTrue(a.videos[1].silentSelector.startsWith("137/"))
        assertFalse(a.videos[1].singleFile)
    }

    @Test fun `multi item posts keep embedded items and links apart`() {
        val a = VideoParser.parse(
            """{"_type":"playlist","title":"p","entries":[{"_type":"url","url":"https://e.com/1","title":"one"},
               {"title":"two","formats":[{"format_id":"0","ext":"mp4","height":720}]}]}""", "https://e.com/p", null,
        )
        assertEquals("https://e.com/1", a.entries[0].url)
        assertNull(a.entries[1].url)
        assertEquals(1, VideoParser.parse(a.entries[1].embedded!!, "https://e.com/p", null, 2).videos.size)
    }

    @Test fun `protected and live videos are explained`() {
        fun kind(json: String) = try { VideoParser.parse(json, "https://e.com", null); null } catch (e: EngineException) { e.kind }
        assertEquals(ErrorKind.DRM, kind("""{"title":"x","formats":[{"format_id":"1","ext":"mp4","height":720,"has_drm":true}]}"""))
        assertEquals(ErrorKind.LIVE, kind("""{"title":"x","live_status":"is_live","formats":[]}"""))
    }

    @Test fun `photo post is parsed`() {
        val (_, images) = PhotoParser.parse(res("pinterest.json"), "https://pinterest.com/pin/1")
        assertEquals(1, images.size)
        assertTrue(images[0].width!! > 0)
        try { PhotoParser.parse("""[[-1,{"error":"AuthRequired","message":"needs cookies"}]]""", "x"); fail() } catch (e: EngineException) { assertEquals(ErrorKind.LOGIN, e.kind) }
    }

    @Test fun `ordinary page yields its pictures at full size`() {
        val (title, images) = PageParser.parse(
            """<title>T</title><meta property="og:image" content="/a.jpg?x=1&amp;y=2"><img src="icon.png" width="16">
               <img srcset="/s.jpg 320w, /l.jpg 1280w" src="/s.jpg"><img src="/logo.svg">""", "https://e.com/p/q",
        )
        assertEquals("T", title)
        assertEquals(listOf("https://e.com/a.jpg?x=1&y=2", "https://e.com/l.jpg"), images.map { it.url })
    }

    @Test fun `engine errors map to clear causes`() {
        fun k(s: String) = Errors.from(s).kind
        assertEquals(ErrorKind.LOGIN, k("ERROR: [vimeo] 1: The web client only works when logged-in. Use --cookies"))
        assertEquals(ErrorKind.RATE_LIMIT, k("ERROR: HTTP Error 429: Too many requests"))
        assertEquals(ErrorKind.NETWORK, k("ERROR: <urlopen error [Errno 7] No address associated with hostname>"))
        assertEquals(ErrorKind.NOTHING_FOUND, k("ERROR: Unsupported URL: https://e.com"))
        assertEquals(ErrorKind.UNKNOWN, k("ERROR: [youtube] x: No video formats found!; please report this issue"))
        assertEquals(ErrorKind.NOTHING_FOUND, k("ERROR: [twitter] 1: No video could be found in this tweet"))
        assertEquals(ErrorKind.UNKNOWN, k("ERROR: [dailymotion] x: Unable to download m3u8 information: HTTP Error 403: Forbidden"))
        assertEquals(ErrorKind.STORAGE, k("OSError: [Errno 28] No space left on device"))
        assertEquals(ErrorKind.UNAVAILABLE, k("ERROR: [youtube] x: Video unavailable"))
    }

    @Test fun `progress never goes backwards across two streams`() {
        val m = ProgressMeter(true)
        val seen = listOf("50|100|NA|10|5|NA|NA", "100|100|NA|10|0|NA|NA", "5|50|NA|10|1|NA|NA", "50|50|NA|10|0|NA|NA").map { m.read(it).fraction!! }
        assertEquals(listOf(0.45f, 0.9f, 0.91f, 1f), seen)
        assertNull(ProgressMeter(false).read("50|NA|NA|NA|NA|NA|NA").fraction)
    }

    @Test fun `file names are safe and fit the file system`() {
        assertEquals("a b c", MediaSaver.safeName("a/b:c?"))
        assertTrue(MediaSaver.safeName("نص طويل ".repeat(60)).toByteArray().size <= 150)
        assertEquals("Nazzilha", MediaSaver.safeName("///"))
    }
}
