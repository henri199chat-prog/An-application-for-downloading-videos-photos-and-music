package com.nazzilha.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nazzilha.app.R
import com.nazzilha.app.core.Page
import com.nazzilha.app.core.PageWatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** For sites that only load a video once someone presses play: the person does so here and the app picks it up. */
@Composable
fun BrowserScreen(url: String, onClose: () -> Unit, onPick: (Page) -> Unit) {
    val context = LocalContext.current
    val watcher = remember { PageWatcher(context, guided = true).also { it.open(url) } }
    val found by watcher.found.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { while (true) { delay(1000); watcher.snapshot() } }
    BackHandler { if (watcher.view.canGoBack()) watcher.view.goBack() else onClose() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.systemBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.cancel)) }
                Text(stringResource(R.string.browser_help), Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyMedium)
            }
            AndroidView({ watcher.view }, Modifier.weight(1f).fillMaxWidth(), onRelease = { watcher.close() })
            Button(
                { scope.launch { onPick(watcher.snapshot()) } }, Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 56.dp),
                enabled = found.isNotEmpty(), shape = RoundedCornerShape(16.dp),
            ) { Text(stringResource(if (found.isEmpty()) R.string.browser_waiting else R.string.browser_take), style = MaterialTheme.typography.titleMedium) }
        }
    }
}
