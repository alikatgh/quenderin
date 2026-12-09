package ai.quenderin.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import ai.quenderin.app.R
import ai.quenderin.app.voice.SpeechModelRuntime
import ai.quenderin.app.voice.TranscriptHistoryStore
import ai.quenderin.app.voice.speechCatalog
import androidx.compose.ui.unit.dp
import ai.quenderin.app.voice.VoiceRecorder
import ai.quenderin.core.InstalledSpeechModel
import ai.quenderin.core.NativeSpeechBridge
import ai.quenderin.core.NativeSpeechEngine
import ai.quenderin.core.SpecialistInferenceLease
import ai.quenderin.core.SpeechTranscriptionRequest
import ai.quenderin.core.VoiceGesture
import ai.quenderin.core.VoiceGestureAction
import ai.quenderin.core.VoiceSpeechModels
import ai.quenderin.core.VoiceTiming
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class VoicePhase { IDLE, PERMISSION, STARTING, RECORDING, TRANSCRIBING, FAILED }

/** Hold to record and release into the current draft. Permission and accessibility use tap-to-stop. */
@Composable
fun VoiceComposerButton(
    enabled: Boolean,
    onTranscript: (String) -> Unit,
    onStatus: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) { SpeechModelRuntime.configure(context) }
    val scope = rememberCoroutineScope()
    val setup = rememberVoiceModelSetup()
    var phase by remember { mutableStateOf(VoicePhase.IDLE) }
    var startedAt by remember { mutableLongStateOf(0L) }
    var elapsed by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var capture by remember { mutableStateOf<VoiceRecorder?>(null) }
    var pendingModel by remember { mutableStateOf<InstalledSpeechModel?>(null) }
    var task by remember { mutableStateOf<Job?>(null) }
    var speechEngine by remember { mutableStateOf<NativeSpeechEngine?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val gesture = remember { VoiceGesture() }
    var handsFree by remember { mutableStateOf(false) }
    var permissionGranted by remember { mutableStateOf(false) }
    var showSetup by remember { mutableStateOf(false) }
    var needsModel by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    val currentEnabled by rememberUpdatedState(enabled)
    val currentOnTranscript by rememberUpdatedState(onTranscript)
    val currentOnStatus by rememberUpdatedState(onStatus)

    fun cancel(message: String? = null) {
        attempt++
        gesture.reset()
        handsFree = false
        capture?.cancel()
        capture = null
        task?.cancel()
        task = null
        speechEngine?.cancel()
        speechEngine = null
        pendingModel = null
        permissionGranted = false
        needsModel = false
        phase = VoicePhase.IDLE
        elapsed = 0
        error = message
    }

    fun finishAndTranscribe() {
        if (phase != VoicePhase.RECORDING) return
        gesture.reset()
        handsFree = false
        val model = pendingModel ?: return cancel()
        val recording = capture ?: return cancel()
        val engine = NativeSpeechEngine()
        speechEngine = engine
        phase = VoicePhase.TRANSCRIBING
        task = scope.launch {
            // Loading the local speech model goes through the chat model's exclusive lease so
            // the two never fight for memory. The lease is restored when this dictation ends.
            var lease: SpecialistInferenceLease? = null
            var usedRuntime = false
            try {
                withContext(Dispatchers.IO) {
                    lease = runCatching { SpeechModelRuntime.leaseProvider?.invoke() }.getOrNull()
                }
                SpeechModelRuntime.beginUse()
                usedRuntime = true
                val pcm = try {
                    withContext(Dispatchers.IO) { recording.stop() }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: IllegalStateException) {
                    throw IllegalStateException(context.getString(R.string.voice_no_microphone), error)
                }
                val text = if (pcm.isEmpty()) "" else withContext(Dispatchers.IO) {
                    val transcriptionJob = coroutineContext.job
                    engine.transcribe(SpeechTranscriptionRequest(
                        model = model.model,
                        directory = setup.directory,
                        pcm16 = pcm,
                        language = model.model.languages.singleOrNull()?.takeUnless { it == "*" },
                        isCancelled = { !transcriptionJob.isActive },
                    )).text.trim()
                }
                if (!currentEnabled || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    phase = VoicePhase.IDLE
                } else if (text.isEmpty()) {
                    phase = VoicePhase.FAILED
                    error = context.getString(R.string.voice_no_speech)
                } else {
                    phase = VoicePhase.IDLE
                    TranscriptHistoryStore.record(context, text)
                    currentOnTranscript(text)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (cause: Exception) {
                phase = VoicePhase.FAILED
                error = cause.localizedMessage ?: context.getString(R.string.voice_transcription_failed)
            } finally {
                if (usedRuntime) SpeechModelRuntime.endUse()
                val acquired = lease
                if (acquired != null) {
                    withContext(NonCancellable + Dispatchers.IO) { runCatching { acquired.resume() } }
                }
                if (capture === recording) capture = null
                if (speechEngine === engine) speechEngine = null
            }
        }
    }

    fun beginRecording() {
        if (pendingModel == null || !currentEnabled || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val token = attempt
        phase = VoicePhase.STARTING
        task = scope.launch {
            val recording = VoiceRecorder()
            capture = recording
            try {
                val started = withContext(Dispatchers.IO) { recording.start() }
                if (token != attempt) {
                    recording.cancel()
                    return@launch
                }
                if (!started || !gesture.isRecording || !currentEnabled ||
                    !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    recording.cancel()
                    capture = null
                    phase = VoicePhase.IDLE
                    return@launch
                }
                startedAt = SystemClock.elapsedRealtime()
                elapsed = 0
                phase = VoicePhase.RECORDING
            } catch (error: CancellationException) {
                recording.cancel()
                throw error
            } catch (_: Exception) {
                recording.cancel()
                if (token == attempt) {
                    capture = null
                    phase = VoicePhase.FAILED
                    error = context.getString(R.string.voice_no_microphone)
                }
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (phase == VoicePhase.PERMISSION && currentEnabled) {
            if (granted) {
                permissionGranted = true
                gesture.permissionDeferred()
                handsFree = gesture.isHandsFree
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    permissionGranted = false
                    beginRecording()
                }
            } else {
                gesture.reset()
                handsFree = false
                phase = VoicePhase.FAILED
                error = context.getString(R.string.voice_permission_denied)
                showSettings = true
            }
        }
    }

    fun startIntent(): Boolean {
        if (!currentEnabled || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            gesture.reset()
            handsFree = false
            return false
        }
        if (phase != VoicePhase.IDLE && phase != VoicePhase.FAILED) {
            gesture.reset()
            handsFree = false
            return false
        }
        val token = ++attempt
        phase = VoicePhase.STARTING
        error = null
        needsModel = false
        task = scope.launch {
            val model = withContext(Dispatchers.IO) { installedVoiceModel(context) }
            if (token != attempt) return@launch
            if (!currentEnabled) {
                cancel()
            } else if (model == null) {
                needsModel = true
                phase = VoicePhase.IDLE
                gesture.reset()
                handsFree = false
                showSetup = true
            } else if (!NativeSpeechBridge.available) {
                phase = VoicePhase.FAILED
                gesture.reset()
                handsFree = false
                error = context.getString(R.string.voice_engine_missing)
            } else {
                pendingModel = model
                if (!hasRecordPermission(context)) {
                    // Existing behaviour: after the system prompt the recording continues in
                    // tap-to-stop mode, so the release that dismissed the prompt is ignored.
                    gesture.permissionDeferred()
                    handsFree = gesture.isHandsFree
                    phase = VoicePhase.PERMISSION
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                } else if (!gesture.isRecording) {
                    phase = VoicePhase.IDLE
                } else {
                    beginRecording()
                }
            }
        }
        return true
    }

    fun stopRecording() {
        when (phase) {
            VoicePhase.RECORDING -> finishAndTranscribe()
            VoicePhase.STARTING, VoicePhase.PERMISSION -> cancel()
            else -> Unit
        }
    }

    fun toggleRecording() {
        when (gesture.toggle()) {
            VoiceGestureAction.START -> {
                handsFree = true
                startIntent()
            }
            VoiceGestureAction.STOP -> {
                handsFree = false
                stopRecording()
            }
            else -> Unit
        }
    }

    LaunchedEffect(phase, startedAt) {
        if (phase != VoicePhase.RECORDING) return@LaunchedEffect
        while (phase == VoicePhase.RECORDING) {
            delay(250)
            val now = SystemClock.elapsedRealtime()
            elapsed = VoiceTiming.elapsedSeconds(startedAt, now)
            if (VoiceTiming.shouldAutoStop(startedAt, now)) finishAndTranscribe()
        }
    }

    LaunchedEffect(enabled) {
        if (!enabled) {
            cancel()
            showSetup = false
            showSettings = false
        }
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> if (phase == VoicePhase.PERMISSION && permissionGranted) {
                    permissionGranted = false
                    beginRecording()
                }
                Lifecycle.Event.ON_PAUSE -> if (phase in setOf(VoicePhase.STARTING, VoicePhase.RECORDING, VoicePhase.TRANSCRIBING)) {
                    cancel(context.getString(R.string.voice_recording_cancelled))
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            cancel()
        }
    }

    val status = when (phase) {
        VoicePhase.RECORDING -> {
            val key = if (elapsed >= VoiceTiming.WARN_AT_MS / 1_000) R.string.voice_recording_near_limit else R.string.voice_recording
            stringResource(key, VoiceTiming.formatElapsed(elapsed))
        }
        VoicePhase.TRANSCRIBING -> stringResource(R.string.voice_transcribing)
        VoicePhase.PERMISSION -> stringResource(R.string.voice_requesting)
        VoicePhase.STARTING -> stringResource(R.string.voice_starting)
        VoicePhase.FAILED, VoicePhase.IDLE -> error ?: setup.activeStatus ?: if (needsModel && setup.installed.isEmpty()) {
            stringResource(if (setup.engineAvailable) R.string.voice_no_model else R.string.voice_engine_missing)
        } else null
    }
    LaunchedEffect(status) { currentOnStatus(status) }

    val recording = phase == VoicePhase.RECORDING
    val label = stringResource(when (phase) {
        VoicePhase.RECORDING -> R.string.voice_stop
        VoicePhase.STARTING -> if (handsFree) R.string.voice_stop else R.string.voice_starting
        VoicePhase.TRANSCRIBING -> R.string.voice_transcribing
        else -> R.string.voice_hold
    })

    Box(
        modifier = modifier
            .size(34.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(CircleShape)
            .background(if (recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.surfaceVariant)
            .then(if (enabled) Modifier.focusable().onKeyEvent { event ->
                if ((event.key == Key.Enter || event.key == Key.Spacebar) && event.type == KeyEventType.KeyUp) {
                    toggleRecording()
                    true
                } else false
            } else Modifier)
            .then(if (enabled) Modifier.pointerInput(Unit) {
                detectTapGestures(onPress = {
                    when (gesture.press(SystemClock.elapsedRealtime())) {
                        VoiceGestureAction.START -> startIntent()
                        VoiceGestureAction.STOP -> stopRecording()
                        else -> Unit
                    }
                    handsFree = gesture.isHandsFree
                    val released = tryAwaitRelease()
                    if (released) {
                        if (gesture.release(SystemClock.elapsedRealtime()) == VoiceGestureAction.STOP) {
                            stopRecording()
                        }
                        handsFree = gesture.isHandsFree
                    } else if (gesture.isRecording && phase != VoicePhase.PERMISSION) {
                        // Dragged away or interrupted: abandon the attempt, never the transcript.
                        gesture.cancel()
                        handsFree = false
                        cancel()
                    }
                })
            } else Modifier)
            .semantics {
                role = Role.Button
                contentDescription = label
                if (enabled) onClick(label = label) {
                    toggleRecording()
                    true
                } else disabled()
            }
            .testTag("chat.voice"),
        contentAlignment = Alignment.Center,
    ) {
        when (phase) {
            VoicePhase.TRANSCRIBING -> CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary,
            )
            VoicePhase.RECORDING -> Box(
                Modifier.size(12.dp).background(MaterialTheme.colorScheme.onError, RoundedCornerShape(2.dp))
            )
            else -> MicGlyph(MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (showSetup) VoiceSetupDialog(setup, onDismiss = { showSetup = false })

    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text(stringResource(R.string.voice_microphone_access)) },
            text = { Text(stringResource(R.string.voice_permission_denied)) },
            confirmButton = {
                TextButton(onClick = {
                    showSettings = false
                    val intent = Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(intent) }
                }) { Text(stringResource(R.string.voice_open_settings)) }
            },
            dismissButton = {
                TextButton(onClick = { showSettings = false }) { Text(stringResource(R.string.voice_not_now)) }
            },
        )
    }
}

/** A small status line above the composer; never a silent freeze. */
@Composable
fun VoiceStatusLine(status: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            status,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MicGlyph(color: Color) {
    Canvas(Modifier.size(18.dp)) {
        val w = size.width
        val h = size.height
        val stroke = 1.6.dp.toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.36f, h * 0.14f),
            size = Size(w * 0.28f, h * 0.42f),
            cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
        )
        drawArc(
            color = color,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.22f, h * 0.30f),
            size = Size(w * 0.56f, h * 0.36f),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = color,
            start = Offset(w * 0.5f, h * 0.66f),
            end = Offset(w * 0.5f, h * 0.84f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = color,
            start = Offset(w * 0.36f, h * 0.84f),
            end = Offset(w * 0.64f, h * 0.84f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

private fun hasRecordPermission(context: Context): Boolean =
    context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

/**
 * Finds an already-installed speech model. Returns null (and therefore the setup dialog) when the
 * catalog or file is missing; it never downloads.
 */
private fun installedVoiceModel(context: Context): InstalledSpeechModel? = runCatching {
    val catalog = speechCatalog(context)
    val directory = VoiceSpeechModels.directory(context.filesDir)
    val language = java.util.Locale.getDefault().language
    VoiceSpeechModels.installed(catalog, directory, language).firstOrNull()
        ?: VoiceSpeechModels.installed(catalog, directory, null).firstOrNull()
}.getOrNull()
