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

    /** Cookies the in-app browser holds for [url], as cookie file lines; some sites hand out files only with them. */
    fun linesFor(url: String): List<String> {
        val host = Links.host(url) ?: return emptyList()
        val raw = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull() ?: return emptyList()
        val expiry = System.currentTimeMillis() / 1000 + 24L * 3600
        return raw.split("; ").filter { '=' in it }.map {
            listOf(host, "FALSE", "/", "FALSE", "$expiry", it.substringBefore('='), it.substringAfter('=')).joinToString("\t")
        }
    }

    /** The engines rewrite the cookie file they are given, so each run gets its own copy. Null when there are no cookies. */
    fun copyFor(dir: File, extra: List<String> = emptyList()): File? {
        if (!exists && extra.isEmpty()) return null
        val own = if (exists) file.readText() else "# Netscape HTTP Cookie File\n"
        return File.createTempFile("cookies", ".txt", dir).apply { writeText(own + extra.joinToString("") { it + "\n" }) }
    }

    fun clear() {
        file.delete(); agentFile.delete()
        CookieManager.getInstance().apply { removeAllCookies(null); flush() }
    }
}
