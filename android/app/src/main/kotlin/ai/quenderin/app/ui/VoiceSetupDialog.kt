package ai.quenderin.app.ui

import ai.quenderin.app.R
import ai.quenderin.app.voice.SpeechModelDownloads
import ai.quenderin.app.voice.SpeechModelRuntime
import ai.quenderin.app.voice.TranscriptHistoryStore
import ai.quenderin.app.voice.speechCatalog
import ai.quenderin.core.InstalledSpeechModel
import ai.quenderin.core.NativeSpeechBridge
import ai.quenderin.core.SpecialistInferenceLease
import ai.quenderin.core.SpeechModel
import ai.quenderin.core.SpeechUnloadTimeout
import ai.quenderin.core.VoiceSpeechModels
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import ai.quenderin.app.ModelDownloadWorker
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class VoiceModelSetup(
    val directory: File,
    val recommended: SpeechModel?,
    val installed: List<InstalledSpeechModel>,
    val activeStatus: String?,
    val fraction: Float?,
    val error: String?,
    val active: Boolean,
    val engineAvailable: Boolean,
    val busy: Boolean,
    val paused: Boolean,
    val failed: Boolean,
    val start: () -> Unit,
    val pause: () -> Unit,
    val cancel: () -> Unit,
    val remove: (SpeechModel) -> Unit,
)

@Composable
internal fun rememberVoiceModelSetup(): VoiceModelSetup {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val downloads = remember(context) { SpeechModelDownloads(context) }
    val work by downloads.work.collectAsStateWithLifecycle(initialValue = null)
    val active = work?.state?.isFinished == false
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var installed by remember { mutableStateOf(emptyList<InstalledSpeechModel>()) }
    var retained by remember { mutableStateOf(false) }
    val catalog = remember(context) { runCatching { speechCatalog(context) }.getOrNull() }
    val model = remember(catalog) { catalog?.let { VoiceSpeechModels.recommended(it, "en") } }
    val engineAvailable = remember { NativeSpeechBridge.available }
    val failure = stringResource(R.string.voice_download_failed)
    val catalogError = stringResource(R.string.voice_catalog_error)

    LaunchedEffect(work?.state, busy, catalog) {
        if (catalog != null && model != null && !busy) {
            val result = withContext(Dispatchers.IO) {
                VoiceSpeechModels.installed(catalog, downloads.directory) to (!active && downloads.retainedBytes(model) > 0)
            }
            installed = result.first
            retained = result.second
        }
    }

    fun command(operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                operation()
            } catch (error: CancellationException) {
                throw error
            } catch (cause: Exception) {
                error = cause.localizedMessage ?: failure
            } finally {
                busy = false
            }
        }
    }

    val data = work?.progress
    val fraction = data?.getDouble(ModelDownloadWorker.KEY_PROGRESS, 0.0)?.toFloat()?.coerceIn(0f, 1f)
    val activeStatus = when {
        !active -> null
        work?.state == WorkInfo.State.ENQUEUED || work?.state == WorkInfo.State.BLOCKED ->
            stringResource(R.string.voice_queued)
        data?.getString(ModelDownloadWorker.KEY_STAGE) == "verifying" -> stringResource(R.string.voice_verifying)
        fraction != null && fraction > 0 -> stringResource(R.string.voice_download_percent, (fraction * 100).toInt())
        else -> stringResource(R.string.voice_download_starting)
    }
    val failed = work?.state == WorkInfo.State.FAILED
    val visibleError = error ?: when {
        model == null -> catalogError
        failed -> work?.outputData?.getString(ModelDownloadWorker.KEY_ERROR) ?: failure
        else -> null
    }

    return VoiceModelSetup(
        directory = downloads.directory,
        recommended = model,
        installed = installed,
        activeStatus = activeStatus,
        fraction = fraction?.takeIf { work?.state == WorkInfo.State.RUNNING &&
            data.getString(ModelDownloadWorker.KEY_STAGE) == "downloading" },
        error = visibleError,
        active = active,
        engineAvailable = engineAvailable,
        busy = busy,
        paused = !active && retained,
        failed = failed || error != null,
        start = { if (model != null && !active) command { downloads.start(model) } },
        pause = { if (active) command { downloads.pause() } },
        cancel = { if (model != null) command { downloads.cancel(model) } },
        remove = { item -> if (!active) command { downloads.remove(item) } },
    )
}

@Composable
internal fun VoiceSetupDialog(setup: VoiceModelSetup, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { SpeechModelRuntime.configure(context) }
    val model = setup.recommended
    val hasRecommended = setup.installed.any { it.model.id == model?.id }
    var showUnloadTimeout by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(TranscriptHistoryStore.load(context)) }
    var historyNotice by remember { mutableStateOf<String?>(null) }
    val copied = stringResource(R.string.voice_history_copied)
    val cleared = stringResource(R.string.voice_history_cleared)
    AlertDialog(
        onDismissRequest = { if (!setup.busy) onDismiss() },
        title = { Text(stringResource(R.string.settings_voice)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.voice_setup_detail))
                for (item in setup.installed) {
                    Text(item.model.label, style = MaterialTheme.typography.titleSmall)
                    TextButton(
                        enabled = !setup.active && !setup.busy,
                        onClick = { setup.remove(item.model) },
                    ) { Text(stringResource(R.string.voice_remove_model)) }
                }
                if (model != null && (!hasRecommended || setup.active)) {
                    Text(model.label, style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.voice_model_size, Formatter.formatFileSize(context, model.bytes ?: 0), model.license))
                    if (setup.active) {
                        val fraction = setup.fraction
                        if (fraction != null) {
                            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        setup.activeStatus?.let { Text(it) }
                        TextButton(enabled = !setup.busy, onClick = setup.pause) { Text(stringResource(R.string.voice_pause)) }
                    } else {
                        val action = when {
                            setup.failed -> R.string.voice_retry
                            setup.paused -> R.string.voice_resume
                            else -> R.string.voice_get_model
                        }
                        TextButton(enabled = setup.engineAvailable && !setup.busy, onClick = setup.start) { Text(stringResource(action)) }
                    }
                    if (setup.active || setup.paused) {
                        TextButton(enabled = !setup.busy, onClick = setup.cancel) { Text(stringResource(R.string.voice_cancel_download)) }
                    }
                }
                if (!setup.engineAvailable) Text(stringResource(R.string.voice_engine_missing))
                setup.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                HorizontalDivider()
                Text(stringResource(R.string.voice_memory_title), style = MaterialTheme.typography.titleSmall)
                Text(
                    if (SpeechModelRuntime.state.loaded) stringResource(R.string.voice_memory_loaded)
                    else stringResource(R.string.voice_memory_not_loaded),
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(stringResource(R.string.voice_memory_timeout), style = MaterialTheme.typography.bodyMedium)
                    Box {
                        TextButton(onClick = { showUnloadTimeout = true }) {
                            Text(SpeechModelRuntime.state.timeout.label)
                        }
                        DropdownMenu(expanded = showUnloadTimeout, onDismissRequest = { showUnloadTimeout = false }) {
                            SpeechUnloadTimeout.entries.forEach { timeout ->
                                DropdownMenuItem(
                                    text = { Text(timeout.label) },
                                    onClick = {
                                        showUnloadTimeout = false
                                        SpeechModelRuntime.setTimeout(context, timeout)
                                    },
                                )
                            }
                        }
                    }
                }
                TextButton(
                    enabled = SpeechModelRuntime.state.loaded,
                    onClick = {
                        scope.launch {
                            var lease: SpecialistInferenceLease? = null
                            try {
                                if (SpeechModelRuntime.state.inUse == 0) {
                                    withContext(Dispatchers.IO) {
                                        lease = runCatching { SpeechModelRuntime.leaseProvider?.invoke() }.getOrNull()
                                    }
                                }
                                SpeechModelRuntime.unloadNow()
                            } finally {
                                val acquired = lease
                                if (acquired != null) {
                                    withContext(NonCancellable + Dispatchers.IO) { runCatching { acquired.resume() } }
                                }
                            }
                        }
                    },
                ) { Text(stringResource(R.string.voice_memory_unload)) }
                HorizontalDivider()
                Text(stringResource(R.string.voice_history_title), style = MaterialTheme.typography.titleSmall)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(
                        checked = history.enabled,
                        onCheckedChange = { enabled ->
                            history = TranscriptHistoryStore.setEnabled(context, enabled)
                            historyNotice = null
                        },
                    )
                    Text(stringResource(R.string.voice_history_keep))
                }
                Text(
                    if (history.enabled) stringResource(R.string.voice_history_count, history.entries.size)
                    else stringResource(R.string.voice_history_off),
                    style = MaterialTheme.typography.bodySmall,
                )
                Row {
                    TextButton(
                        enabled = history.lastText != null,
                        onClick = {
                            val text = history.lastText ?: return@TextButton
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("Quenderin transcript", text))
                            historyNotice = copied
                        },
                    ) { Text(stringResource(R.string.voice_history_copy)) }
                    TextButton(
                        enabled = history.entries.isNotEmpty(),
                        onClick = {
                            history = TranscriptHistoryStore.clear(context)
                            historyNotice = cleared
                        },
                    ) { Text(stringResource(R.string.voice_history_clear)) }
                }
                historyNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text(stringResource(R.string.voice_stays_local), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = !setup.busy, onClick = onDismiss) { Text(stringResource(R.string.voice_done)) } },
    )
}
