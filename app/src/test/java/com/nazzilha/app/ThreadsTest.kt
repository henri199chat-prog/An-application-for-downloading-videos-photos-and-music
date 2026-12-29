package com.nazzilha.app

import com.nazzilha.app.core.EngineException
import com.nazzilha.app.core.ErrorKind
import com.nazzilha.app.core.Threads
import com.nazzilha.app.core.VideoParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ThreadsTest {
    private val html = javaClass.classLoader!!.getResource("threads.html")!!.readText()
    private var saved = ""
    private fun read(code: String) = Threads.parse(html, "https://www.threads.com/@aymen/post/$code?x=1") { saved = it; "/info.json" }

    private fun failure(url: String) = try {
        Threads.parse(html, url) { "" }
        fail(); null
    } catch (e: EngineException) { e.kind }

    @Test fun `only posts and share links are taken over`() {
        assertTrue(Threads.matches("https://www.threads.com/share/JabcDEF"))
        assertTrue(Threads.matches("https://threads.net/t/VIDEO1"))
        assertTrue(Threads.matches("https://www.threads.com/@a.b/post/VIDEO1/media"))
        assertFalse(Threads.matches("https://www.threads.com/@aymen"))
        assertFalse(Threads.matches("https://www.notthreads.com/t/VIDEO1"))
    }

    @Test fun `a video offers every resolution and music`() {
        val a = read("VIDEO1")
        assertEquals("أول سطر", a.title)
        assertEquals("aymen", a.author)
        assertEquals(listOf(1080, 720, 480), a.videos.map { it.quality })
        assertTrue(a.videos.all { it.hasSound })
        assertTrue(a.videos[0].selector.startsWith("dash-1080v+dash-1a/"))
        // The ready-made H.264 file wins over VP9 at the same size: it plays everywhere.
        assertTrue(a.videos[1].selector.startsWith("web0/"))
        assertEquals(4, a.audios.size)
        assertEquals(64, a.durationSec)
        assertEquals("/info.json", a.infoFile)
        assertTrue("a=1&b=2" in saved)
        assertFalse("wrong" in saved)
    }

    @Test fun `a video without a list of resolutions still works`() {
        val a = read("PLAIN1")
        assertEquals(listOf(720), a.videos.map { it.quality })
        assertEquals("Threads aymen", a.title)
    }

    @Test fun `an album keeps its photos and its video`() {
        val a = read("MIXED1")
        assertEquals(listOf("a", "c").map { "https://cdn.example.com/$it-1440.jpg" }, a.images.map { it.url })
        assertEquals(3, a.videos.size)
    }

    @Test fun `several videos are listed one by one`() {
        val a = read("TWOVID")
        assertEquals(listOf("فيديوهان 1", "فيديوهان 2"), a.entries.map { it.title })
        val second = VideoParser.parse(a.entries[1].embedded!!, a.pageUrl, "/info.json", 2)
        assertEquals(listOf(720), second.videos.map { it.quality })
    }

    @Test fun `a quoted post supplies the media`() =
        assertEquals("https://cdn.example.com/q-1440.jpg", read("QUOTE1").images.single().url)

    @Test fun `failures say what is wrong`() {
        assertEquals(ErrorKind.NOTHING_FOUND, failure("https://www.threads.com/@aymen/post/TEXT01"))
        assertEquals(ErrorKind.UNAVAILABLE, failure("https://www.threads.com/@aymen/post/GONE01"))
        assertEquals(ErrorKind.UNAVAILABLE, failure("https://www.threads.com/share/JabcDEF"))
        assertEquals(ErrorKind.UNAVAILABLE, failure("https://www.threads.com/?error=invalid_post&rp=X"))
    }
}
