package com.nazzilha.app

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nazzilha.app.core.Analyzer
import com.nazzilha.app.core.Links
import com.nazzilha.app.download.Downloads
import com.nazzilha.app.ui.AppTheme
import com.nazzilha.app.ui.BrowserScreen
import com.nazzilha.app.ui.DownloadsScreen
import com.nazzilha.app.ui.HomeScreen
import com.nazzilha.app.ui.HomeState
import com.nazzilha.app.ui.HomeViewModel
import com.nazzilha.app.ui.LoginScreen
import com.nazzilha.app.ui.SettingsSheet
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: HomeViewModel by viewModels()
    private var showDownloads by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handle(intent)
        setContent { AppTheme { Root() } }
    }

    override fun onResume() {
        super.onResume()
        App.instance.setVisible(true)
        vm.onReturn()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android reports the app as stopped only seconds later, and may then no longer let it start its service.
        App.instance.setVisible(false)
        vm.onLeave()
    }

    override fun onStop() {
        super.onStop()
        App.instance.setVisible(false)
        if (!isChangingConfigurations) vm.onLeave()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        // Reopening from "recent apps" replays the old intent; do not analyse the same link again.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (intent.action == Intent.ACTION_SEND) {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { showDownloads = false; vm.submit(it) }
        } else if (intent.getBooleanExtra(SHOW_DOWNLOADS, false)) showDownloads = true
        else if (intent.getBooleanExtra(SHOW_HOME, false)) showDownloads = false
    }

    private fun clipboardLink(): String? {
        val clip = (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).primaryClip ?: return null
        return (0 until clip.itemCount).firstNotNullOfOrNull { i -> clip.getItemAt(i).coerceToText(this)?.toString()?.let(Links::find) }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Root() {
        val tasks by Downloads.tasks.collectAsStateWithLifecycle()
        val state by vm.state.collectAsStateWithLifecycle()
        val snackbar = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        var settings by rememberSaveable { mutableStateOf(false) }
        var login by rememberSaveable { mutableStateOf<String?>(null) }
        var browse by rememberSaveable { mutableStateOf<String?>(null) }
        var pending by remember { mutableStateOf<(() -> Unit)?>(null) }

        fun begin(action: () -> Unit) {
            action()
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                // With an action the default is to stay until dismissed, so the short duration must be explicit.
                val result = snackbar.showSnackbar(getString(R.string.started), getString(R.string.view), duration = SnackbarDuration.Short)
                if (result == SnackbarResult.ActionPerformed) showDownloads = true
            }
        }

        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val action = pending
            pending = null
            // Without notifications the download still works; without storage (Android 9 and older) it cannot.
            if (granted || Build.VERSION.SDK_INT >= 29) action?.let(::begin)
            else scope.launch { snackbar.showSnackbar(getString(R.string.err_permission)) }
        }
        val start: (() -> Unit) -> Unit = { action ->
            val needed = when {
                Build.VERSION.SDK_INT >= 33 -> Manifest.permission.POST_NOTIFICATIONS
                Build.VERSION.SDK_INT <= 28 -> Manifest.permission.WRITE_EXTERNAL_STORAGE
                else -> null
            }
            val granted = needed == null || ContextCompat.checkSelfPermission(this, needed) == PackageManager.PERMISSION_GRANTED
            if (granted) begin(action) else { pending = action; permission.launch(needed!!) }
        }

        login?.let { url ->
            LoginScreen(url, onClose = { login = null }) { login = null; Analyzer.forget(); vm.submit(url) }
            return
        }
        browse?.let { url ->
            BrowserScreen(url, onClose = { browse = null }) { page -> browse = null; vm.pick(page, url) }
            return
        }

        BackHandler(showDownloads || state !is HomeState.Idle) { if (showDownloads) showDownloads = false else vm.back() }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(if (showDownloads) R.string.tab_downloads else R.string.app_name), style = MaterialTheme.typography.titleLarge) },
                    actions = { IconButton({ settings = true }) { Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings)) } },
                )
            },
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    NavigationBarItem(
                        !showDownloads, { showDownloads = false }, { Icon(painterResource(R.drawable.ic_home), null) }, label = { Text(stringResource(R.string.tab_home)) },
                    )
                    NavigationBarItem(
                        showDownloads, { showDownloads = true },
                        {
                            val active = tasks.count { it.active }
                            BadgedBox({ if (active > 0) Badge { Text("$active") } }) { Icon(painterResource(R.drawable.ic_download), null) }
                        },
                        label = { Text(stringResource(R.string.tab_downloads)) },
                    )
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            if (showDownloads) DownloadsScreen(tasks, padding)
            else HomeScreen(
                vm, padding,
                onPaste = {
                    val link = clipboardLink()
                    if (link != null) vm.submit(link) else scope.launch { snackbar.showSnackbar(getString(R.string.clipboard_empty)) }
                },
                onStart = start,
                onLogin = { login = it },
                onBrowse = { browse = it },
            )
        }
        if (settings) SettingsSheet { settings = false }
    }

    companion object {
        const val SHOW_DOWNLOADS = "show_downloads"
        const val SHOW_HOME = "show_home"
    }
}
