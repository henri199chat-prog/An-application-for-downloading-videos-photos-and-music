package com.nazzilha.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
import com.nazzilha.app.core.VideoOption
import com.nazzilha.app.download.Downloads
import com.nazzilha.app.download.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface HomeState {
    data object Idle : HomeState
    data object Loading : HomeState
    data class Ready(val analysis: Analysis, val parent: Analysis? = null) : HomeState
    data class Failed(val kind: ErrorKind, val detail: String, val url: String) : HomeState
}

class HomeViewModel : ViewModel() {
    val text = MutableStateFlow("")
    private val _state = MutableStateFlow<HomeState>(HomeState.Idle)
    val state: StateFlow<HomeState> = _state
    private var work: kotlinx.coroutines.Job? = null

    fun reset() {
        work?.cancel()
        text.value = ""
        _state.value = HomeState.Idle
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

    private fun analyze(url: String, parent: Analysis?) = launchWork(url) { HomeState.Ready(Analyzer.analyze(url), parent) }

    private fun launchWork(url: String, block: suspend () -> HomeState) {
        work?.cancel()
        _state.value = HomeState.Loading
        work = viewModelScope.launch {
            _state.value = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val known = e as? EngineException ?: Errors.from(e.message ?: e.toString())
                HomeState.Failed(known.kind, known.detail, url)
            }
        }
    }

    fun download(a: Analysis, v: VideoOption, silent: Boolean, label: String) = Downloads.enqueue(
        a.title, label, a.thumbnail,
        Job(
            mode = if (silent) Mode.VIDEO_SILENT else Mode.VIDEO, url = a.pageUrl,
            selector = if (silent) v.silentSelector else v.selector, infoFile = a.infoFile, playlistIndex = a.playlistIndex,
            twoStreams = !silent && !v.singleFile,
        ),
    )

    fun download(a: Analysis, o: AudioOption, label: String) = Downloads.enqueue(
        a.title, label, a.thumbnail,
        Job(Mode.AUDIO, a.pageUrl, o.selector, a.infoFile, a.playlistIndex, o.format, o.kbps),
    )

    fun download(a: Analysis, image: ImageItem, label: String, number: Int?) = Downloads.enqueue(
        if (number == null) a.title else "${a.title} $number", label, image.url, Job(Mode.IMAGE, image.url, referer = image.referer),
    )
}
