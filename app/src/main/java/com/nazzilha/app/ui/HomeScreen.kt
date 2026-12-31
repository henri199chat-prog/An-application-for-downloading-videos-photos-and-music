package com.nazzilha.app.ui

import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.nazzilha.app.R
import com.nazzilha.app.core.Analysis
import com.nazzilha.app.core.Engine
import com.nazzilha.app.core.Entry
import com.nazzilha.app.core.ErrorKind
import com.nazzilha.app.core.Http
import com.nazzilha.app.core.Mode
import com.nazzilha.app.core.PageWatcher

/** Runs an action that starts a download, after any permission it needs. */
typealias Starter = (() -> Unit) -> Unit

@Composable
fun HomeScreen(vm: HomeViewModel, padding: PaddingValues, onPaste: () -> Unit, onStart: Starter, onLogin: (String) -> Unit, onBrowse: (String) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val analysis = (state as? HomeState.Ready)?.analysis
    var mode by rememberSaveable(analysis?.pageUrl, analysis?.playlistIndex) { mutableStateOf(analysis?.let(::firstMode) ?: Mode.VIDEO) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp, padding.calculateTopPadding() + 8.dp, 20.dp, padding.calculateBottomPadding() + 24.dp),
    ) {
        if (state is HomeState.Idle) item(key = "hero") {
            Column(Modifier.padding(top = 28.dp, bottom = 24.dp)) {
                Text(stringResource(R.string.headline), style = MaterialTheme.typography.headlineMedium)
                Text(
                    stringResource(R.string.subhead), Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item(key = "link") { LinkBox(vm, state is HomeState.Loading, onPaste) }
        when (val s = state) {
            HomeState.Idle -> item(key = "tip") { ShareTip() }
            is HomeState.Loading -> item(key = "loading") { Loading(s.page) }
            is HomeState.Failed -> item(key = "error") { Failure(s, onRetry = { vm.submit(s.url) }, onLogin = { onLogin(s.url) }, onBrowse = { onBrowse(s.url) }) }
            is HomeState.Ready -> result(s, mode, { mode = it }, vm, onStart, onBrowse)
        }
    }
}

private fun firstMode(a: Analysis) = when {
    a.videos.isNotEmpty() -> Mode.VIDEO
    // A photo post with background music opens on its photos.
    a.images.any { !it.isCover } -> Mode.IMAGE
    a.audios.isNotEmpty() -> Mode.AUDIO
    else -> Mode.IMAGE
}

@Composable
private fun LinkBox(vm: HomeViewModel, loading: Boolean, onPaste: () -> Unit) {
    val text by vm.text.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val submit = { focus.clearFocus(); vm.submit() }
    Column {
        OutlinedTextField(
            value = text, onValueChange = vm::edit,
            modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(16.dp),
            placeholder = { Text(stringResource(R.string.link_hint)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_link), null) },
            trailingIcon = {
                if (text.isNotEmpty()) IconButton(onClick = { vm.reset() }) {
                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.clear))
                }
            },
            textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onGo = { submit() }),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            ),
        )
        val empty = text.isBlank()
        AnimatedVisibility(!loading) {
            Button(
                onClick = { if (empty) onPaste() else submit() },
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 56.dp), shape = RoundedCornerShape(16.dp),
            ) {
                Icon(painterResource(if (empty) R.drawable.ic_paste else R.drawable.ic_download), null, Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(if (empty) R.string.paste_go else R.string.go), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun ShareTip() {
    Row(Modifier.padding(top = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_share), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.secondary)
        Text(
            stringResource(R.string.tip_share), Modifier.padding(start = 12.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Loading(page: PageWatcher?) {
    val prepared by Engine.prepared.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth().padding(top = if (page == null) 56.dp else 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.secondary)
        Text(stringResource(if (page == null) R.string.analyzing else R.string.analyzing_page), Modifier.padding(top = 20.dp), style = MaterialTheme.typography.titleMedium)
        // On screen and in full view, as many players load nothing while they are hidden.
        if (page != null) AndroidView(
            { page.view.apply { (parent as? ViewGroup)?.removeView(this) } },
            Modifier.fillMaxWidth().padding(top = 20.dp).height(320.dp).clip(RoundedCornerShape(20.dp)),
        )
        if (!prepared) Text(
            stringResource(R.string.analyzing_first), Modifier.padding(top = 4.dp), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Failure(s: HomeState.Failed, onRetry: () -> Unit, onLogin: () -> Unit, onBrowse: () -> Unit) {
    var details by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth().padding(top = 20.dp), RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.errorContainer) {
        Column(Modifier.padding(20.dp)) {
            Text(stringResource(errorText(s.kind)), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onErrorContainer)
            if (s.kind != ErrorKind.BAD_LINK) Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (s.kind == ErrorKind.LOGIN) Button(onLogin) { Text(stringResource(R.string.login)) }
                OutlinedButton(onRetry) { Text(stringResource(R.string.retry)) }
            }
            if (s.kind in setOf(ErrorKind.NOTHING_FOUND, ErrorKind.UNKNOWN, ErrorKind.LOGIN, ErrorKind.RATE_LIMIT)) {
                Text(
                    stringResource(R.string.browser_offer), Modifier.padding(top = 16.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Button(onBrowse, Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.browser_open)) }
            }
            if (s.detail.isNotBlank()) {
                TextButton({ details = !details }, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.details)) }
                if (details) Text(
                    s.detail, style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}

private fun LazyListScope.result(s: HomeState.Ready, mode: Mode, setMode: (Mode) -> Unit, vm: HomeViewModel, onStart: Starter, onBrowse: (String) -> Unit) {
    val a = s.analysis
    item(key = "header") { Header(a, s.parent != null) { vm.back() } }
    if (s.searching) item(key = "searching") {
        Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), color = MaterialTheme.colorScheme.secondary, strokeWidth = 2.dp)
            Text(stringResource(R.string.searching_more), Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (a.entries.isNotEmpty()) {
        item(key = "count") {
            Text(stringResource(R.string.items_found, a.entries.size), Modifier.padding(top = 20.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall)
        }
        itemsIndexed(a.entries, key = { _, e -> "e${e.index}" }) { _, e -> EntryRow(e) { vm.openEntry(a, e) } }
    }

    // The page may hold a video that would not start by itself.
    if (a.onlyPictures && !s.searching) item(key = "browse") {
        Column(Modifier.padding(top = 14.dp)) {
            Text(stringResource(R.string.browser_offer), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton({ onBrowse(a.pageUrl) }, Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.browser_open)) }
        }
    }

    val modes = buildList {
        if (a.videos.isNotEmpty()) { add(Mode.VIDEO); add(Mode.VIDEO_SILENT) }
        if (a.audios.isNotEmpty()) add(Mode.AUDIO)
        if (a.images.isNotEmpty()) add(Mode.IMAGE)
    }
    if (modes.size > 1) item(key = "modes") { ModePicker(modes, mode, setMode) }

    when (mode) {
        Mode.VIDEO, Mode.VIDEO_SILENT -> itemsIndexed(a.videos, key = { _, v -> "$mode${v.quality}" }) { i, v ->
            val silent = mode == Mode.VIDEO_SILENT
            val name = v.quality?.let { "${it}p" } ?: stringResource(R.string.original_quality)
            val label = "$name  ${v.ext.uppercase()}"
            OptionRow(
                title = name,
                tag = v.quality?.let(::qualityName).orEmpty().ifEmpty { null },
                highlight = i == 0 && a.videos.size > 1,
                detail = factLine(listOfNotNull(
                    v.ext.uppercase(), v.fps?.takeIf { it > 30 }?.let { "$it fps" },
                    (if (silent) v.silentSizeBytes else v.sizeBytes)?.let(::formatSize),
                )),
                note = if (!v.hasSound && !silent) stringResource(R.string.has_no_sound) else null,
            ) { onStart { vm.download(a, v, silent, label) } }
        }
        Mode.AUDIO -> itemsIndexed(a.audios, key = { _, o -> "a${o.format}${o.kbps}" }) { i, o ->
            val name = o.kbps?.let { "MP3  $it kbps" } ?: stringResource(R.string.audio_original)
            OptionRow(name, null, i == 0, o.sizeBytes?.let(::formatSize).orEmpty(), null) { onStart { vm.download(a, o, name) } }
        }
        Mode.IMAGE -> photos(a, vm, onStart)
    }
}

private fun LazyListScope.photos(a: Analysis, vm: HomeViewModel, onStart: Starter) {
    val many = a.images.size > 1
    if (many) item(key = "all") {
        val label = stringResource(R.string.mode_images)
        Button(
            { onStart { a.images.forEachIndexed { i, img -> vm.download(a, img, label, i + 1) } } },
            Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 52.dp), shape = RoundedCornerShape(16.dp),
        ) { Text(stringResource(R.string.download_all, a.images.size), style = MaterialTheme.typography.titleSmall) }
    }
    itemsIndexed(a.images.chunked(2), key = { i, _ -> "p$i" }) { row, pair ->
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            pair.forEachIndexed { col, img ->
                val number = row * 2 + col + 1
                val label = stringResource(if (img.isCover) R.string.cover else R.string.mode_images)
                val save = { onStart { vm.download(a, img, label, number.takeIf { many }) } }
                Box(Modifier.weight(1f).aspectRatio(if (many) 1f else 4f / 3f).clip(RoundedCornerShape(16.dp)).clickable(onClick = save)) {
                    Picture(img.url, img.referer, stringResource(R.string.image_n, number), Modifier.fillMaxSize())
                    if (img.width != null && img.height != null) Badge("${img.width}×${img.height}", Modifier.align(Alignment.TopStart))
                    Box(
                        Modifier.align(Alignment.BottomEnd).padding(10.dp).size(44.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
                        Alignment.Center,
                    ) { Icon(painterResource(R.drawable.ic_download), stringResource(R.string.download), tint = MaterialTheme.colorScheme.onPrimary) }
                }
            }
            if (many && pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun Header(a: Analysis, canGoBack: Boolean, onBack: () -> Unit) {
    Column(Modifier.padding(top = 20.dp)) {
        if (canGoBack) TextButton(onBack, contentPadding = PaddingValues(horizontal = 4.dp)) {
            Icon(painterResource(R.drawable.ic_back), null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.back))
        }
        if (a.thumbnail != null && (a.videos.isNotEmpty() || a.audios.isNotEmpty())) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(20.dp))) {
                Picture(a.thumbnail, a.pageUrl, null, Modifier.fillMaxSize())
                a.durationSec?.let { Badge(formatTime(it), Modifier.align(Alignment.BottomEnd)) }
            }
            Spacer(Modifier.height(14.dp))
        }
        Text(
            a.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleLarge.copy(textDirection = TextDirection.Content),
        )
        a.author?.let { Text(it, Modifier.padding(top = 2.dp), maxLines = 1, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun Badge(text: String, modifier: Modifier) = Text(
    text, modifier.padding(10.dp).background(Color(0xCC101A2B), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
    color = Color.White, style = MaterialTheme.typography.labelMedium,
)

@Composable
private fun ModePicker(modes: List<Mode>, selected: Mode, onSelect: (Mode) -> Unit) {
    // Equal tiles, so every choice is visible without scrolling.
    Row(Modifier.fillMaxWidth().padding(top = 16.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        modes.forEach { m ->
            val (icon, label) = when (m) {
                Mode.VIDEO -> R.drawable.ic_video to R.string.mode_video
                Mode.VIDEO_SILENT -> R.drawable.ic_mute to R.string.mode_silent
                Mode.AUDIO -> R.drawable.ic_music to R.string.mode_audio
                Mode.IMAGE -> R.drawable.ic_image to R.string.mode_images
            }
            val on = m == selected
            Surface(
                selected = on, onClick = { onSelect(m) }, modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 72.dp),
                shape = RoundedCornerShape(16.dp),
                color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                contentColor = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            ) {
                Column(Modifier.padding(horizontal = 4.dp, vertical = 10.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                    Icon(painterResource(icon), null, Modifier.size(22.dp))
                    Text(stringResource(label), Modifier.padding(top = 4.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun OptionRow(title: String, tag: String?, highlight: Boolean, detail: String, note: String?, onClick: () -> Unit) {
    Surface(onClick, Modifier.fillMaxWidth().padding(top = 10.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(start = 18.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    tag?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (highlight) Text(
                        stringResource(R.string.best_quality),
                        Modifier.background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 1.dp),
                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary) }
            }
            Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape), Alignment.Center) {
                Icon(painterResource(R.drawable.ic_download), stringResource(R.string.download), Modifier.size(22.dp))
            }
        }
    }
}

@Composable
private fun EntryRow(e: Entry, onClick: () -> Unit) {
    Surface(onClick, Modifier.fillMaxWidth().padding(top = 10.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Picture(e.thumbnail, null, null, Modifier.width(96.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)))
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text(e.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall.copy(textDirection = TextDirection.Content))
                e.durationSec?.let { Text(formatTime(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable
fun Picture(url: String?, referer: String?, description: String?, modifier: Modifier) {
    val context = LocalContext.current
    val request = remember(url) {
        ImageRequest.Builder(context).data(url).crossfade(true)
            .httpHeaders(NetworkHeaders.Builder().set("User-Agent", Http.USER_AGENT).apply { referer?.let { set("Referer", it) } }.build()).build()
    }
    AsyncImage(request, description, modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentScale = ContentScale.Crop)
}
