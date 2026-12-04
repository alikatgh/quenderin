package ai.quenderin.app.ui

import ai.quenderin.app.R
import ai.quenderin.app.voice.SpeechModelDownloads
import ai.quenderin.app.voice.speechCatalog
import ai.quenderin.core.InstalledSpeechModel
import ai.quenderin.core.NativeSpeechBridge
import ai.quenderin.core.SpeechModel
import ai.quenderin.core.VoiceSpeechModels
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
    val model = setup.recommended
    val hasRecommended = setup.installed.any { it.model.id == model?.id }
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
                Text(stringResource(R.string.voice_stays_local), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = !setup.busy, onClick = onDismiss) { Text(stringResource(R.string.voice_done)) } },
    )
}
