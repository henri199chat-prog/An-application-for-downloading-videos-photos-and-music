package com.nazzilha.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nazzilha.app.App
import com.nazzilha.app.core.Analysis
import com.nazzilha.app.core.Analyzer
import com.nazzilha.app.core.AudioOption
import com.nazzilha.app.core.EngineException
import com.nazzilha.app.core.Entry
import com.nazzilha.app.core.ErrorKind
import com.nazzilha.app.core.Errors
import com.nazzilha.app.core.ImageItem
import com.nazzilha.app.core.Links
import com.nazzilha.app.core.Mode
import com.nazzilha.app.core.Page
import com.nazzilha.app.core.PageWatcher
import com.nazzilha.app.core.VideoOption
import com.nazzilha.app.download.Downloads
import com.nazzilha.app.download.Job
import com.nazzilha.app.download.Keeper
import com.nazzilha.app.download.Notifications
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface HomeState {
    data object Idle : HomeState
    /** [page] is the browser view while the link's own page is being searched. */
    data class Loading(val page: PageWatcher? = null) : HomeState
    /** [searching] while more may still turn up behind the same link. */
    data class Ready(val analysis: Analysis, val parent: Analysis? = null, val searching: Boolean = false) : HomeState
    data class Failed(val kind: ErrorKind, val detail: String, val url: String) : HomeState
}

class HomeViewModel : ViewModel() {
    val text = MutableStateFlow("")
    private val _state = MutableStateFlow<HomeState>(HomeState.Idle)
    val state: StateFlow<HomeState> = _state
    private var work: kotlinx.coroutines.Job? = null
    /** The connection was lost with the app off screen; phones cut it there. Worth another try on return. */
    private var retryOnReturn = false
    /** A page was searched with the app off screen, where players often refuse to start. */
    private var searchedHidden = false

    fun reset() {
        work?.cancel()
        text.value = ""
        _state.value = HomeState.Idle
    }

    /** A whole link that lands in the box at once was pasted: start on it without waiting for the button. */
    fun edit(value: String) {
        val pasted = value.length - text.value.length > 10
        text.value = value
        if (pasted && value.contains("://") && Links.find(value) != null) submit(value)
    }

    fun submit(input: String = text.value) {
        val url = Links.find(input)
        text.value = url ?: input
        if (url == null) {
            work?.cancel()
            _state.value = HomeState.Failed(ErrorKind.BAD_LINK, "", input)
        } else analyze(url, null)
    }

    fun openEntry(parent: Analysis, entry: Entry) {
        if (entry.url != null) return analyze(entry.url, parent)
        launchWork(parent.pageUrl) { HomeState.Ready(Analyzer.openEntry(parent, entry)!!, parent) }
    }

    /** Returns true when there was a list to go back to. */
    fun back(): Boolean {
        val s = _state.value
        if (s is HomeState.Idle) return false
        val parent = (s as? HomeState.Ready)?.parent
        work?.cancel()
        if (parent != null) _state.value = HomeState.Ready(parent) else reset()
        return true
    }

    private fun analyze(url: String, parent: Analysis?) = launchWork(url) {
        val shown = { a: Analysis -> _state.value = HomeState.Ready(a, parent, searching = true) }
        HomeState.Ready(Analyzer.analyze(url, ::look, shown), parent)
    }

    /** Takes what the person found by playing a video in the in-app browser. */
    fun pick(page: Page, url: String) = launchWork(url) {
        HomeState.Ready(Analyzer.fromPage(page) ?: throw EngineException(ErrorKind.NOTHING_FOUND, page.found.joinToString("\n") { it.url }.take(300)))
    }

    private suspend fun look(url: String, limitMs: Long): Page? = withContext(Dispatchers.Main.immediate) {
        val watcher = try { PageWatcher(App.instance, guided = false) } catch (_: RuntimeException) { return@withContext null } // No WebView on this phone.
        try {
            _state.update { if (it is HomeState.Loading) HomeState.Loading(watcher) else it }
            watcher.find(url, limitMs)
        } finally {
            if (!App.instance.visible) searchedHidden = true
            _state.update { if (it is HomeState.Loading) HomeState.Loading() else it }
            // The screen lets go of the view in its next frame.
            watcher.view.postDelayed({ watcher.close() }, 500)
        }
    }

    /** The app is leaving the screen: keep reading the link, or Android would cut its connection. */
    fun onLeave() {
        if (work?.isActive == true) { Keeper.reading.value = true; Keeper.wake() }
    }

    fun onReturn() {
        Keeper.reading.value = false
        Notifications.clearReady(App.instance)
        val failed = _state.value as? HomeState.Failed
        if (retryOnReturn && failed != null) submit(failed.url)
        retryOnReturn = false
    }

    private fun launchWork(url: String, block: suspend () -> HomeState) {
        work?.cancel()
        _state.value = HomeState.Loading()
        searchedHidden = false
        work = viewModelScope.launch {
            val result = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val known = e as? EngineException ?: Errors.from(e.message ?: e.toString())
                HomeState.Failed(known.kind, known.detail, url)
            }
            _state.value = result
            if (!App.instance.visible) {
                retryOnReturn = result is HomeState.Failed && (result.kind == ErrorKind.NETWORK || searchedHidden)
                if (!retryOnReturn) runCatching { Notifications.ready(App.instance, (result as? HomeState.Ready)?.analysis?.title) }
            }
            Keeper.reading.value = false
        }
    }

    fun download(a: Analysis, v: VideoOption, silent: Boolean, label: String) = Downloads.enqueue(
        a.title, label, a.thumbnail,
        Job(
            mode = if (silent) Mode.VIDEO_SILENT else Mode.VIDEO, url = a.pageUrl,
            selector = if (silent) v.silentSelector else v.selector, infoFile = a.infoFile, playlistIndex = a.playlistIndex,
            twoStreams = !silent && !v.singleFile, referer = a.referer,
        ),
    )

    fun download(a: Analysis, o: AudioOption, label: String) = Downloads.enqueue(
        a.title, label, a.thumbnail,
        Job(Mode.AUDIO, a.pageUrl, o.selector, a.infoFile, a.playlistIndex, o.format, o.kbps, referer = a.referer),
    )

    fun download(a: Analysis, image: ImageItem, label: String, number: Int?) = Downloads.enqueue(
        if (number == null) a.title else "${a.title} $number", label, image.url, Job(Mode.IMAGE, image.url, referer = image.referer),
    )
}
