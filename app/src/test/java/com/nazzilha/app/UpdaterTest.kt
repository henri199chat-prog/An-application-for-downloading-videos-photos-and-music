package com.nazzilha.app

import com.nazzilha.app.core.Updater
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.Proxy
import java.nio.file.Files
import java.security.MessageDigest

class UpdaterTest {
    private val engine = "new engine".toByteArray()
    private var sums = MessageDigest.getInstance("SHA-256").digest(engine).joinToString("") { "%02x".format(it) } + "  yt-dlp\n"
    private val server = MockWebServer()
    private lateinit var updater: Updater
    private val dir: File = Files.createTempDirectory("engine").toFile()

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/releases/latest" -> MockResponse().setResponseCode(302).setHeader("Location", "/releases/tag/2026.12.12")
                request.path!!.endsWith("SHA2-256SUMS") -> MockResponse().setBody("0000  other\n$sums")
                request.path!!.endsWith("/yt-dlp") -> MockResponse().setBody(Buffer().write(engine))
                else -> MockResponse().setBody("page")
            }
        }
        server.start()
        updater = Updater(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(), "http://127.0.0.1:${server.port}/releases")
    }

    @After fun stop() { server.shutdown(); dir.deleteRecursively() }

    @Test fun `newer release is installed`() {
        assertEquals("2026.12.12", updater.fetch("2025.11.12") { File(dir, it) })
        assertEquals("new engine", File(dir, "2026.12.12").readText())
    }

    @Test fun `current release is left alone`() = assertNull(updater.fetch("2026.12.12") { File(dir, it) })

    @Test fun `tampered file is rejected`() {
        sums = "f".repeat(64) + "  yt-dlp\n"
        try { updater.fetch("2025.11.12") { File(dir, it) }; fail() } catch (_: IOException) {}
        assertTrue(dir.listFiles()!!.isEmpty())
    }
}
