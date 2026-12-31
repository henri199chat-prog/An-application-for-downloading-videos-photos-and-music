package com.nazzilha.app.core

import kotlinx.serialization.Serializable

@Serializable
enum class Mode { VIDEO, VIDEO_SILENT, AUDIO, IMAGE }

/** Everything the app found behind a link. */
data class Analysis(
    val pageUrl: String,
    val title: String,
    val author: String? = null,
    val thumbnail: String? = null,
    val durationSec: Int? = null,
    val videos: List<VideoOption> = emptyList(),
    val audios: List<AudioOption> = emptyList(),
    val images: List<ImageItem> = emptyList(),
    val entries: List<Entry> = emptyList(),
    /** Saved engine result, reused by the download so the page is not analysed twice. */
    val infoFile: String? = null,
    /** 1-based position when this is one item of a multi-item post. */
    val playlistIndex: Int? = null,
    /** The page a media file was found in, when the site only hands it out to visitors of that page. */
    val referer: String? = null,
    /** Pictures taken from a page no engine knows; a video in it may have been missed. */
    val onlyPictures: Boolean = false,
) {
    val isEmpty get() = videos.isEmpty() && audios.isEmpty() && images.isEmpty() && entries.isEmpty()
}

data class VideoOption(
    /** Short side of the picture (what people call "1080p"); null when the site does not say. */
    val quality: Int?,
    val fps: Int?,
    val ext: String,
    /** Format selector for picture + sound. */
    val selector: String,
    val sizeBytes: Long?,
    /** False when sound has to be fetched separately and merged. */
    val singleFile: Boolean,
    /** Format selector for the picture alone; sound is stripped afterwards if it is still there. */
    val silentSelector: String,
    val silentSizeBytes: Long?,
    val hasSound: Boolean,
)

data class AudioOption(
    val format: String,
    /** kbit/s, or null to keep the original quality. */
    val kbps: Int?,
    val selector: String,
    val sizeBytes: Long?,
)

data class ImageItem(
    val url: String,
    val width: Int? = null,
    val height: Int? = null,
    val referer: String? = null,
    val isCover: Boolean = false,
)

data class Entry(
    val index: Int,
    val title: String,
    val thumbnail: String?,
    val durationSec: Int?,
    /** Link to analyse next, or null when [embedded] already holds the full result. */
    val url: String?,
    val embedded: String?,
)

enum class ErrorKind {
    BAD_LINK, NETWORK, LOGIN, UNAVAILABLE, GEO, DRM, RATE_LIMIT, LIVE, NOTHING_FOUND, STORAGE, INTERRUPTED, UNKNOWN,
}

class EngineException(val kind: ErrorKind, val detail: String) : Exception(detail)
