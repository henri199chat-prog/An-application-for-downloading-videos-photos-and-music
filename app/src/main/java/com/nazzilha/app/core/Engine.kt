package com.nazzilha.app.core

import android.content.Context
import android.os.Process as OsProcess
import com.nazzilha.app.App
import com.nazzilha.app.BuildConfig
import com.nazzilha.app.R
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Runs the bundled Python tools (yt-dlp, gallery-dl) and FFmpeg as separate processes. */
object Engine {
    private val context: Context get() = App.instance
    private val prefs get() = context.getSharedPreferences("engine", Context.MODE_PRIVATE)
    private val binDir get() = File(context.applicationInfo.nativeLibraryDir)
    private val packages get() = File(context.noBackupFilesDir, "youtubedl-android/packages")
    private val toolsDir get() = File(context.noBackupFilesDir, "tools")
    val infoDir get() = File(context.filesDir, "info").apply { mkdirs() }

    private val readyLock = Mutex()
    private val updateLock = Mutex()
    private var ready = false
    private lateinit var ytdlp: File
    private lateinit var galleryDl: File
    private lateinit var openssl: File

    val version = MutableStateFlow("")

    suspend fun ensureReady() = readyLock.withLock {
        if (ready) return@withLock
        withContext(Dispatchers.IO) {
            YoutubeDL.init(context)
            FFmpeg.init(context)
            toolsDir.mkdirs()
            val build = BuildConfig.VERSION_CODE
            galleryDl = unpack("gallery-dl-$build.zip") { context.assets.open("gallery-dl.zip") }
            openssl = unpack("openssl-$build.cnf") { context.assets.open("openssl.cnf") }
            val bundled = unpack("yt-dlp-bundled-$build") { context.resources.openRawResource(R.raw.ytdlp) }
            val updated = prefs.getString("file", null)?.let { File(toolsDir, it) }
                ?.takeIf { it.exists() && prefs.getInt("build", 0) == build }
            ytdlp = updated ?: bundled
            // Old versions are removed only here, when no process can still be reading them.
            toolsDir.listFiles()?.filter { it != ytdlp && it != bundled && it != galleryDl && it != openssl }?.forEach { it.delete() }
            infoDir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > DAY }?.forEach { it.delete() }
            // Starting Python just to read a version number would slow down every launch, so it is remembered.
            version.value = prefs.getString(VERSION_OF + ytdlp.name, null)
                ?: python(ytdlp, listOf("--version")).out.trim().also(::rememberVersion)
            ready = true
        }
    }

    private fun rememberVersion(value: String) {
        if (value.isNotEmpty()) prefs.edit().putString(VERSION_OF + ytdlp.name, value).apply()
    }

    private fun unpack(name: String, open: () -> java.io.InputStream): File {
        val target = File(toolsDir, name)
        if (!target.exists()) {
            val part = File(target.path + ".part")
            open().use { i -> part.outputStream().use { i.copyTo(it) } }
            check(part.renameTo(target)) { "cannot unpack $name" }
        }
        return target
    }

    suspend fun updateIfStale() {
        if (System.currentTimeMillis() - prefs.getLong("checked", 0) > DAY) update()
    }

    /** Returns true when a newer engine was installed. Sites change often; this keeps the app working. */
    suspend fun update(): Boolean = updateLock.withLock {
        ensureReady()
        withContext(Dispatchers.IO) {
            val tag = Updater(Http.client).fetch(version.value) { File(toolsDir, "yt-dlp-$it.src") }
            prefs.edit().putLong("checked", System.currentTimeMillis()).apply()
            if (tag == null) return@withContext false
            val file = File(toolsDir, "yt-dlp-$tag")
            val source = File(toolsDir, "yt-dlp-$tag.src")
            val compiler = unpack("compile-${BuildConfig.VERSION_CODE}.py") { context.assets.open("compile_engine.py") }
            // The official release is plain source; compiled, it reads links 2-3 times faster. It also works as is.
            if (python(compiler, listOf(source.path, file.path)).code != 0 || python(file, listOf("--version")).code != 0) {
                file.delete()
                source.renameTo(file)
            }
            source.delete()
            // Only switch if the new engine really starts on this phone.
            val reported = python(file, listOf("--version"))
            if (reported.code != 0) { file.delete(); return@withContext false }
            ytdlp = file
            version.value = reported.out.trim().also(::rememberVersion)
            prefs.edit().putString("file", file.name).putInt("build", BuildConfig.VERSION_CODE).apply()
            true
        }
    }

    class Result(val code: Int, val out: String, val err: String)

    private suspend fun python(tool: File, args: List<String>, onLine: ((String) -> Unit)? = null) =
        run(listOf(File(binDir, "libpython.so").path, tool.path) + args, onLine)

    suspend fun ytdlp(args: List<String>, onLine: ((String) -> Unit)? = null): Result {
        ensureReady()
        val common = listOf(
            "--ignore-config", "--no-cache-dir", "--color", "never", "--socket-timeout", "20",
            "--js-runtimes", "quickjs:" + File(binDir, "libqjs.so").path,
            "--ffmpeg-location", File(binDir, "libffmpeg.so").path,
        )
        return withCookies { python(ytdlp, common + it + args, onLine) }
    }

    suspend fun galleryDl(args: List<String>): Result {
        ensureReady()
        return withCookies { python(galleryDl, listOf("--config-ignore", "-o", "cache.file=:memory:") + it + args) }
    }

    suspend fun ffmpeg(args: List<String>): Result {
        ensureReady()
        return run(listOf(File(binDir, "libffmpeg.so").path, "-hide_banner", "-nostdin", "-y") + args, null)
    }

    private suspend fun withCookies(block: suspend (List<String>) -> Result): Result {
        val copy = Cookies.copyFor(context.cacheDir) { it } ?: return block(emptyList())
        try {
            return block(listOf("--cookies", copy.path) + (Cookies.userAgent?.let { listOf("--user-agent", it) } ?: emptyList()))
        } finally {
            copy.delete()
        }
    }

    @OptIn(DelicateCoroutinesApi::class) // ATOMIC: the clean-up must run even if cancelled before it starts.
    private suspend fun run(command: List<String>, onLine: ((String) -> Unit)?): Result = coroutineScope {
        val python = File(packages, "python/usr").path
        val process = withContext(Dispatchers.IO) {
            ProcessBuilder(command).directory(context.cacheDir).apply {
                environment().apply {
                    put("LD_LIBRARY_PATH", "$python/lib:" + File(packages, "ffmpeg/usr/lib").path)
                    put("SSL_CERT_FILE", "$python/etc/tls/cert.pem")
                    put("OPENSSL_CONF", openssl.path)
                    put("PATH", System.getenv("PATH").orEmpty() + ":" + binDir.path)
                    put("PYTHONHOME", python)
                    put("PYTHONUTF8", "1")
                    put("PYTHONUNBUFFERED", "1")
                    put("HOME", context.cacheDir.path)
                    put("TMPDIR", context.cacheDir.path)
                    putAll(systemProxy())
                }
            }.start()
        }
        process.outputStream.close()
        // Reading below is blocking; on cancellation this kills the process, which ends the read.
        val killer = launch(Dispatchers.IO, CoroutineStart.ATOMIC) {
            try { awaitCancellation() } finally { kill(process) }
        }
        val err = async(Dispatchers.IO) { runCatching { process.errorStream.bufferedReader().readText() }.getOrDefault("") }
        val out = withContext(Dispatchers.IO) {
            runCatching {
                if (onLine == null) process.inputStream.bufferedReader().readText()
                else StringBuilder().also { sb ->
                    process.inputStream.bufferedReader().forEachLine { sb.append(it).append('\n'); onLine(it) }
                }.toString()
            }.getOrDefault("")
        }
        val errText = err.await()
        val code = withContext(Dispatchers.IO) { process.waitFor() }
        killer.cancel()
        Result(code, out, errText)
    }

    /** Follows the proxy set for the current Wi-Fi network, as every other app does. */
    private fun systemProxy(): Map<String, String> = buildMap {
        for (scheme in listOf("http", "https")) {
            val host = System.getProperty("$scheme.proxyHost")?.takeIf { it.isNotBlank() } ?: continue
            put("${scheme}_proxy", "http://$host:${System.getProperty("$scheme.proxyPort") ?: "8080"}")
        }
        System.getProperty("http.nonProxyHosts")?.let { put("no_proxy", it.replace('|', ',').replace("*.", ".")) }
    }

    private fun kill(process: Process) {
        val pid = Regex("""pid=(\d+)""").find(process.toString())?.groupValues?.get(1)
        val running = runCatching { process.exitValue() }.isFailure
        if (running && pid != null) {
            // yt-dlp may have started FFmpeg; stop it too or it would keep writing.
            File("/proc").listFiles { f -> f.name.all(Char::isDigit) }?.forEach { p ->
                val parent = runCatching { File(p, "stat").readText().substringAfterLast(')').trim().split(' ')[1] }.getOrNull()
                if (parent == pid) OsProcess.killProcess(p.name.toInt())
            }
        }
        process.destroy()
    }

    fun newInfoFile() = File(infoDir, "${UUID.randomUUID()}.json")

    private const val VERSION_OF = "version:"
    private const val DAY = 24L * 3600 * 1000
}
