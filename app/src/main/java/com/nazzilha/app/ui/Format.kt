package com.nazzilha.app.ui

import androidx.annotation.StringRes
import com.nazzilha.app.R
import com.nazzilha.app.core.ErrorKind
import java.util.Locale

/** Units stay in Latin digits so "1080p" and "45 MB" read the same in both languages. */
fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(Locale.US, "%.2f GB", bytes / 1073741824.0)
    bytes >= 1L shl 20 -> String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
    else -> "${(bytes / 1024).coerceAtLeast(1)} KB"
}

/** Joins facts on one line. Each is isolated, or Arabic text around "576 KB" would turn it into "KB 576". */
fun factLine(facts: List<String>): String = facts.joinToString("  ·  ") { "\u2068$it\u2069" }

fun formatTime(sec: Int): String =
    if (sec >= 3600) String.format(Locale.US, "%d:%02d:%02d", sec / 3600, sec / 60 % 60, sec % 60)
    else String.format(Locale.US, "%d:%02d", sec / 60, sec % 60)

fun qualityName(q: Int): String = when {
    q >= 4320 -> "8K"
    q >= 2160 -> "4K"
    q >= 1440 -> "2K"
    q >= 1080 -> "Full HD"
    q >= 720 -> "HD"
    else -> ""
}

@StringRes
fun errorText(kind: ErrorKind): Int = when (kind) {
    ErrorKind.BAD_LINK -> R.string.err_bad_link
    ErrorKind.NETWORK -> R.string.err_network
    ErrorKind.LOGIN -> R.string.err_login
    ErrorKind.UNAVAILABLE -> R.string.err_unavailable
    ErrorKind.GEO -> R.string.err_geo
    ErrorKind.DRM -> R.string.err_drm
    ErrorKind.RATE_LIMIT -> R.string.err_rate
    ErrorKind.LIVE -> R.string.err_live
    ErrorKind.NOTHING_FOUND -> R.string.err_nothing
    ErrorKind.STORAGE -> R.string.err_storage
    ErrorKind.INTERRUPTED -> R.string.err_interrupted
    ErrorKind.UNKNOWN -> R.string.err_unknown
}
