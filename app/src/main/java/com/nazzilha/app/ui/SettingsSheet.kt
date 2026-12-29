package com.nazzilha.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nazzilha.app.R
import com.nazzilha.app.core.Cookies
import com.nazzilha.app.core.Engine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val version by Engine.version.collectAsStateWithLifecycle()
    var updating by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }
    var signedIn by remember { mutableStateOf(Cookies.exists) }

    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).navigationBarsPadding().padding(bottom = 24.dp)) {
            Text(stringResource(R.string.settings), style = MaterialTheme.typography.headlineSmall)

            Section(R.string.engine, stringResource(R.string.engine_text, version.ifEmpty { "…" }))
            OutlinedButton(
                {
                    updating = true; message = null
                    scope.launch {
                        message = try {
                            if (Engine.update()) R.string.update_done else R.string.update_latest
                        } catch (e: CancellationException) { throw e } catch (_: Exception) { R.string.update_failed }
                        updating = false
                    }
                },
                Modifier.padding(top = 10.dp), enabled = !updating,
            ) { Text(stringResource(if (updating) R.string.updating else R.string.update_now)) }
            message?.let { Text(stringResource(it), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium) }

            Section(R.string.where_files, stringResource(R.string.where_files_text))
            if (signedIn) {
                Section(R.string.accounts, stringResource(R.string.accounts_text))
                OutlinedButton({ Cookies.clear(); signedIn = false }, Modifier.padding(top = 10.dp)) { Text(stringResource(R.string.sign_out)) }
            }
            Text(
                stringResource(R.string.rights), Modifier.fillMaxWidth().padding(top = 28.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Section(title: Int, text: String) {
    Text(stringResource(title), Modifier.padding(top = 24.dp), style = MaterialTheme.typography.titleMedium)
    Text(text, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
