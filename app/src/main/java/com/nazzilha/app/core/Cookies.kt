package com.nazzilha.app.core

import android.webkit.CookieManager
import com.nazzilha.app.App
import java.io.File

/** Site sign-ins made in the in-app browser. They stay on the phone and are only sent to their own site. */
object Cookies {
    private val file get() = File(App.instance.filesDir, "cookies.txt")
    private val agentFile get() = File(App.instance.filesDir, "cookies.agent")

    val exists get() = file.exists()
    val userAgent get() = agentFile.takeIf { it.exists() }?.readText()

    /** Saves the browser's cookies for the site of [url] in Netscape format. Returns false if there are none. */
    fun capture(url: String, userAgent: String): Boolean {
        val host = Links.host(url) ?: return false
        val raw = CookieManager.getInstance().getCookie(url) ?: return false
        val domain = "." + host.split('.').takeLast(if (host.count { it == '.' } > 1 && host.substringAfterLast('.').length == 2) 3 else 2).joinToString(".")
        val expiry = System.currentTimeMillis() / 1000 + 180L * 24 * 3600
        val lines = raw.split("; ").filter { '=' in it }.map {
            listOf(domain, "TRUE", "/", "TRUE", "$expiry", it.substringBefore('='), it.substringAfter('=')).joinToString("\t")
        }
        if (lines.isEmpty()) return false
        val others = if (exists) file.readLines().filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("$domain\t") } else emptyList()
        file.writeText("# Netscape HTTP Cookie File\n" + (others + lines).joinToString("\n") + "\n")
        agentFile.writeText(userAgent)
        return true
    }

    /** The engines rewrite the cookie file they are given, so each run gets its own copy. */
    fun <T> copyFor(dir: File, block: (File) -> T): T? =
        if (!exists) null else block(File.createTempFile("cookies", ".txt", dir).also { file.copyTo(it, overwrite = true) })

    fun clear() {
        file.delete(); agentFile.delete()
        CookieManager.getInstance().apply { removeAllCookies(null); flush() }
    }
}
