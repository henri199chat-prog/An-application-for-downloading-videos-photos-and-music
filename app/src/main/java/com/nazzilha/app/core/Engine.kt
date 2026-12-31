package com.nazzilha.app.core

import android.app.ActivityManager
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.util.EnumMap
import java.util.UUID

/** Runs the bundled Python tools (yt-dlp, gallery-dl) and FFmpeg as separate processes. */
object Engine {
    private val context: Context get() = App.instance
    private val prefs get() = context.getSharedPreferences("engine", Context.MODE_PRIVATE)
    private val binDir get() = File(context.applicationInfo.nativeLibraryDir)
    private val packages get() = File(context.noBackupFilesDir, "youtubedl-android/packages")
    private val toolsDir get() = File(context.noBackupFilesDir, "tools")
    /** What the engine learned about a site's player; reading the next link of that site is then faster. */
    private val cacheDir get() = File(context.cacheDir, "engine")
    val infoDir get() = File(context.filesDir, "info").apply { mkdirs() }

    private val readyLock = Mutex()
    private val updateLock = Mutex()
    private var ready = false
    private lateinit var ytdlp: File
    private lateinit var galleryDl: File
    private lateinit var openssl: File
    private lateinit var launcher: File

    val version = MutableStateFlow("")
    val prepared = MutableStateFlow(false)

    suspend fun ensureReady() = readyLock.withLock {
        if (ready) return@withLock
        withContext(Dispatchers.IO) {
            YoutubeDL.init(context)
            FFmpeg.init(context)
            toolsDir.mkdirs()
            val build = BuildConfig.VERSION_CODE
            galleryDl = unpack("gallery-dl-$build.zip") { context.assets.open("gallery-dl.zip") }
            openssl = unpack("openssl-$build.cnf") { context.assets.open("openssl.cnf") }
            launcher = unpack("engine-$build.py") { context.assets.open("engine.py") }
            val bundled = unpack("yt-dlp-bundled-$build") { context.resources.openRawResource(R.raw.ytdlp) }
            val updated = prefs.getString("file", null)?.let { File(toolsDir, it) }
                ?.takeIf { it.exists() && prefs.getInt("build", 0) == build }
            ytdlp = updated ?: bundled
            // Old versions are removed only here, when no process can still be reading them.
            toolsDir.listFiles()?.filter { it != ytdlp && it != bundled && it != galleryDl && it != openssl && it != launcher }?.forEach { it.delete() }
            infoDir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > DAY }?.forEach { it.delete() }
            if (cacheDir.walk().sumOf { it.length() } > MAX_CACHE) cacheDir.deleteRecursively()
            ready = true
            prepared.value = true
        }
    }

    /** Starting Python just to read a version number would slow down every launch, so it is remembered. */
    private suspend fun knowVersion() = withContext(Dispatchers.IO) {
        if (version.value.isEmpty()) {
            version.value = prefs.getString(VERSION_OF + ytdlp.name, null) ?: python(ytdlp, listOf("--version")).out.trim().also(::rememberVersion)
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

    /** Returns true when a newer engine was installed. */
    suspend fun updateIfStale(age: Long = DAY): Boolean {
        ensureReady()
        knowVersion()
        return System.currentTimeMillis() - prefs.getLong("checked", 0) > age && update()
    }

    /** Returns true when a newer engine was installed. Sites change often; this keeps the app working. */
    suspend fun update(): Boolean = updateLock.withLock {
        ensureReady()
        knowVersion()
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
            coolDown()
            version.value = reported.out.trim().also(::rememberVersion)
            prefs.edit().putString("file", file.name).putInt("build", BuildConfig.VERSION_CODE).apply()
            true
        }
    }

    class Result(val code: Int, val out: String, val err: String)

    private suspend fun python(tool: File, args: List<String>, onLine: ((String) -> Unit)? = null) =
        run(listOf(File(binDir, "libpython.so").path, tool.path) + args, onLine)

    private enum class Kind(val label: String) { VIDEO("video"), PHOTO("photo") }

    private fun toolOf(kind: Kind) = if (kind == Kind.VIDEO) ytdlp else galleryDl

    private class Spare(val process: Process, val tool: File)

    /** Engines that have already loaded everything and wait for a link; each serves one command. */
    private val spares = EnumMap<Kind, Spare>(Kind::class.java)
    private var keepWarm = false

    /** Keeps engines waiting while the app is on screen, so a pasted link is read without start-up time. */
    suspend fun warmUp() {
        synchronized(spares) { keepWarm = true }
        ensureReady()
        refill()
    }

    fun coolDown(stay: Boolean = true) = synchronized(spares) {
        if (!stay) keepWarm = false
        spares.values.forEach { it.process.destroy() }
        spares.clear()
    }

    private suspend fun refill() = withContext(Dispatchers.IO) {
        if (context.getSystemService(ActivityManager::class.java).isLowRamDevice) return@withContext
        synchronized(spares) {
            if (!keepWarm) return@synchronized
            for (kind in Kind.entries) if (spares[kind]?.process?.let(::alive) != true) {
                runCatching { spares[kind] = Spare(start(launch(kind)), toolOf(kind)) }
            }
        }
    }

    private fun alive(p: Process) = runCatching { p.exitValue() }.isFailure

    private fun launch(kind: Kind) = listOf(File(binDir, "libpython.so").path, launcher.path, kind.label, toolOf(kind).path) + common(kind)

    private fun common(kind: Kind) = if (kind == Kind.PHOTO) listOf("--config-ignore", "-o", "cache.file=:memory:") else listOf(
        "--ignore-config", "--cache-dir", cacheDir.path, "--color", "never", "--socket-timeout", "20",
        "--js-runtimes", "quickjs:" + File(binDir, "libqjs.so").path,
        "--ffmpeg-location", File(binDir, "libffmpeg.so").path,
    )

    private suspend fun engine(kind: Kind, args: List<String>, onLine: ((String) -> Unit)? = null): Result {
        val spare = synchronized(spares) { spares.remove(kind) }?.takeIf { it.tool == toolOf(kind) && alive(it.process) }
        val line = JsonArray(args.map(::JsonPrimitive)).toString()
        val result = run(launch(kind), onLine, line, spare?.process)
        // Refilled only now: starting a new one earlier would compete with the link being read.
        App.instance.scope.launch { refill() }
        return result
    }

    suspend fun ytdlp(args: List<String>, extraCookies: List<String> = emptyList(), onLine: ((String) -> Unit)? = null): Result {
        ensureReady()
        return withCookies(extraCookies) { engine(Kind.VIDEO, it + args, onLine) }
    }

    suspend fun galleryDl(args: List<String>): Result {
        ensureReady()
        return withCookies { engine(Kind.PHOTO, it + args) }
    }

    suspend fun ffmpeg(args: List<String>): Result {
        ensureReady()
        return run(listOf(File(binDir, "libffmpeg.so").path, "-hide_banner", "-nostdin", "-y") + args, null)
    }

    private suspend fun withCookies(extra: List<String> = emptyList(), block: suspend (List<String>) -> Result): Result {
        val copy = Cookies.copyFor(context.cacheDir, extra) ?: return block(emptyList())
        try {
            return block(listOf("--cookies", copy.path) + (Cookies.userAgent?.let { listOf("--user-agent", it) } ?: emptyList()))
        } finally {
            copy.delete()
        }
    }

    private fun start(command: List<String>): Process {
        val python = File(packages, "python/usr").path
        return ProcessBuilder(command).directory(context.cacheDir).apply {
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

    /** Runs [command], or hands [input] to a [waiting] process that was started with it earlier. */
    @OptIn(DelicateCoroutinesApi::class) // ATOMIC: the clean-up must run even if cancelled before it starts.
    private suspend fun run(
        command: List<String>, onLine: ((String) -> Unit)?, input: String? = null, waiting: Process? = null,
    ): Result = coroutineScope {
        val process = waiting ?: withContext(Dispatchers.IO + NonCancellable) { start(command) }
        // Reading below is blocking; on cancellation this kills the process, which ends the read.
        val killer = launch(Dispatchers.IO, CoroutineStart.ATOMIC) {
            try { awaitCancellation() } finally { kill(process) }
        }
        withContext(Dispatchers.IO) {
            runCatching { process.outputStream.use { if (input != null) it.write((input + "\n").toByteArray()) } }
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
    private const val MAX_CACHE = 30L * 1024 * 1024
}
