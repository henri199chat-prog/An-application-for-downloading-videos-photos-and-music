package com.nazzilha.app.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.nazzilha.app.R
import com.nazzilha.app.core.Cookies

/** The site's own page, so the person signs in there and the app only keeps the resulting cookies. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginScreen(url: String, onClose: () -> Unit, onDone: () -> Unit) {
    var web by remember { mutableStateOf<WebView?>(null) }
    var missing by remember { mutableStateOf(false) }
    BackHandler { if (web?.canGoBack() == true) web?.goBack() else onClose() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.systemBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.cancel)) }
                Text(
                    stringResource(if (missing) R.string.login_none else R.string.login_help), Modifier.weight(1f).padding(horizontal = 8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button({
                    CookieManager.getInstance().flush()
                    if (Cookies.capture(url, web!!.settings.userAgentString)) onDone() else missing = true
                }) { Text(stringResource(R.string.login_done)) }
            }
            AndroidView(
                factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        // Some sites refuse to show a sign-in form to embedded browsers.
                        settings.userAgentString = settings.userAgentString.replace("; wv)", ")")
                        webViewClient = object : WebViewClient() {
                            // Stay on the web page instead of jumping to the site's own app.
                            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest) =
                                request.url.scheme != "http" && request.url.scheme != "https"
                        }
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        loadUrl(url)
                        web = this
                    }
                },
                onRelease = { it.destroy() },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
