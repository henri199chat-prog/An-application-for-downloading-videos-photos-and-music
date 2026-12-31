package com.nazzilha.app

import com.nazzilha.app.core.Found
import com.nazzilha.app.core.Found.Kind
import com.nazzilha.app.core.Links
import com.nazzilha.app.core.MediaLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaLinksTest {
    @Test fun recognisesMediaAddresses() {
        assertEquals(Kind.HLS, MediaLinks.kindOf("https://cdn.site.com/v/master.m3u8?token=1"))
        assertEquals(Kind.HLS, MediaLinks.kindOf("https://site.com/play?src=/v/a.m3u8"))
        assertEquals(Kind.DASH, MediaLinks.kindOf("https://cdn.site.com/v/manifest.mpd"))
        assertEquals(Kind.VIDEO, MediaLinks.kindOf("https://cdn.site.com/a/clip.MP4#t=1"))
        assertEquals(Kind.VIDEO, MediaLinks.kindOf("https://v16.site.com/video/tos/abc/?a=1&mime_type=video_mp4&x=2"))
        assertEquals(Kind.AUDIO, MediaLinks.kindOf("https://cdn.site.com/song.mp3"))
    }

    @Test fun namesFilesByTheirContent() {
        assertEquals("mp4", MediaLinks.containerOf(byteArrayOf(0, 0, 0, 0x20) + "ftypisom".toByteArray()))
        assertEquals("webm", MediaLinks.containerOf(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 1, 0, 0, 0)))
        assertEquals("ts", MediaLinks.containerOf(byteArrayOf(0x47, 0x40, 0, 0x10, 0, 0, 0, 0)))
        assertEquals("mp4", MediaLinks.containerOf(ByteArray(0)))
    }

    @Test fun ignoresPiecesAdsAndPages() {
        for (u in listOf(
            "https://cdn.site.com/v/seg-12.ts", "https://cdn.site.com/v/chunk_3.m4s", "https://cdn.site.com/v/init.mp4",
            "https://cdn.site.com/v/seg-4.mp4", "https://scontent.cdninstagram.com/v.mp4?bytestart=0&byteend=900",
            "https://imasdk.googleapis.com/x/ad.mp4", "https://site.com/watch/12", "https://site.com/a.jpg", "blob:https://site.com/1.mp4",
        )) assertNull(u, MediaLinks.kindOf(u))
    }

    @Test fun prefersWhatThePlayerShowsThenFullStreams() {
        val list = listOf(
            Found("https://a.com/preview.mp4", Kind.VIDEO), Found("https://a.com/song.mp3", Kind.AUDIO),
            Found("https://a.com/720/index.m3u8", Kind.HLS), Found("https://a.com/master.m3u8", Kind.HLS),
        )
        assertEquals("https://a.com/master.m3u8", MediaLinks.best(list).first().url)
        assertEquals("https://a.com/preview.mp4", MediaLinks.best(list).last().url)
        val shown = Found("https://b.com/main.mp4", Kind.VIDEO, area = 640 * 360)
        assertEquals(shown, MediaLinks.best(list + shown).first())
    }

    @Test fun findsMediaNamedInAPage() {
        val html = """<meta property="og:video" content="https://cdn.a.com/og.mp4?x=1&amp;y=2"><video><source src="/files/two.webm"></video>
            <script>var c={"file":"https:\/\/cdn.a.com\/hls\/master.m3u8?t=\u0026k=1","img":"https://cdn.a.com/p.jpg"}</script>"""
        assertEquals(
            listOf("https://cdn.a.com/og.mp4?x=1&y=2", "https://a.com/files/two.webm", "https://cdn.a.com/hls/master.m3u8?t=&k=1"),
            MediaLinks.fromHtml(html, "https://a.com/watch/1").map { it.url },
        )
        assertTrue(MediaLinks.fromHtml("<p>nothing here</p>", "https://a.com/").isEmpty())
    }

    @Test fun knowsWhichSitesToAskForPictures() {
        assertTrue(Links.isPhotoSite("https://www.pinterest.co.uk/pin/1/"))
        assertTrue(Links.isVideoSite("https://youtu.be/abc"))
        assertFalse(Links.isVideoSite("https://notyoutube.com/abc"))
        assertFalse(Links.isPhotoSite("https://example.com/x.com"))
    }
}
