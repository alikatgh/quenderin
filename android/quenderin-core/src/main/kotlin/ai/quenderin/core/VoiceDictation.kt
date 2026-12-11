package ai.quenderin.core

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

// ── Speech catalog (bundled JSON) ─────────────

data class SpeechModelCatalog(
    val version: Int,
    val status: String,
    val vad: SpeechVadModel,
    val models: List<SpeechModel>,
)

/**
 * Decodes `shared/speech-model-catalog.json` with the in-tree JsonMini parser. The catalog is
 * bundled at `assets/speech-model-catalog.json`; parsing never touches the network.
 */
object SpeechCatalogJSON {
    const val MAX_BYTES = 1_048_576

    fun decode(bytes: ByteArray): SpeechModelCatalog {
        require(bytes.isNotEmpty() && bytes.size <= MAX_BYTES) { "Speech catalog is empty or too large" }
        val root = JsonMini.parse(bytes.toString(Charsets.UTF_8)) as? JsonValue.Obj
            ?: error("Speech catalog is not a JSON object")
        require(root.long("version") == 1L) { "Unsupported speech catalog version" }
        val vad = root.obj("vad").toVad()
        vad.validate()
        val models = root.array("models").map { (it as? JsonValue.Obj ?: error("Invalid speech model")).toModel() }
        require(models.isNotEmpty()) { "Speech catalog has no models" }
        require(models.map { it.id }.toSet().size == models.size) { "Speech catalog has duplicate model ids" }
        models.forEach { it.validate() }
        return SpeechModelCatalog(
            version = 1,
            status = root.string("status") ?: "unknown",
            vad = vad,
            models = models,
        )
    }

    private fun JsonValue.Obj.toVad(): SpeechVadModel = SpeechVadModel(
        id = string("id") ?: error("Missing VAD id"),
        label = string("label") ?: "",
        repo = string("repo") ?: "",
        revision = string("revision") ?: "",
        filename = string("filename") ?: "",
        localFilename = string("localFilename") ?: "",
        bytes = long("bytes") ?: 0,
        sha256 = string("sha256") ?: "",
        architecture = string("architecture") ?: "",
        variant = string("variant") ?: "",
        license = string("license") ?: "",
        access = string("access") ?: "",
    )

    private fun JsonValue.Obj.toModel(): SpeechModel {
        val id = string("id") ?: error("Missing speech model id")
        return SpeechModel(
            id = id,
            label = string("label") ?: id,
            engine = string("engine") ?: error("Missing engine for $id"),
            architecture = string("architecture") ?: "",
            variant = string("variant") ?: "",
            repo = string("repo"),
            revision = string("revision"),
            filename = string("filename"),
            localFilename = string("localFilename"),
            bytes = long("bytes"),
            sha256 = string("sha256"),
            languages = array("languages").mapNotNull { (it as? JsonValue.Str)?.text },
            acceptsLanguageHint = bool("acceptsLanguageHint"),
            supportsLanguageDetection = bool("supportsLanguageDetection"),
            streams = bool("streams"),
            vocabularyUse = string("vocabularyUse") ?: "none",
            realtime = string("realtime"),
            wordErrorRate = double("wordErrorRate"),
            license = string("license") ?: "",
            access = string("access") ?: "",
        )
    }

    private fun JsonValue.Obj.string(key: String): String? = (fields[key] as? JsonValue.Str)?.text
    private fun JsonValue.Obj.long(key: String): Long? = (fields[key] as? JsonValue.Num)?.text?.toLongOrNull()
    private fun JsonValue.Obj.double(key: String): Double? = (fields[key] as? JsonValue.Num)?.text?.toDoubleOrNull()
    private fun JsonValue.Obj.bool(key: String): Boolean = (fields[key] as? JsonValue.Bool)?.value ?: false
    private fun JsonValue.Obj.obj(key: String): JsonValue.Obj =
        fields[key] as? JsonValue.Obj ?: error("Missing $key object")
    private fun JsonValue.Obj.array(key: String): List<JsonValue> =
        (fields[key] as? JsonValue.Arr)?.items ?: emptyList()
}

// ── Installed models and language preference ────────────────────────────────────

data class InstalledSpeechModel(val model: SpeechModel, val file: File)

object VoiceSpeechModels {
    const val DIRECTORY_NAME = "speech-models"

    fun directory(filesDir: File): File = File(filesDir.canonicalFile, DIRECTORY_NAME)

    fun file(model: SpeechModel, directory: File): File? =
        model.localFilename?.let { File(directory, it) }

    /**
     * A model is installed when its file exists at the catalog's exact byte count. The native
     * engine still verifies SHA-256 immediately before transcription. `apple_speech` is never
     * returned: Android has no Apple Speech runtime and must not offer it as runnable.
     */
    fun installed(
        catalog: SpeechModelCatalog,
        directory: File,
        language: String? = null,
    ): List<InstalledSpeechModel> {
        val code = language?.substringBefore('-')?.lowercase()
        val runnable = catalog.models.filter { model ->
            !model.isOnDeviceFramework && model.localFilename != null && model.bytes != null &&
                (code == null || model.languages.contains("*") || model.languages.any { it.lowercase() == code })
        }
        val ordered = if (code == null) runnable else
            runnable.filter { model -> model.languages.any { it.lowercase() == code } } +
                runnable.filter { model -> model.languages.contains("*") }
        return ordered.mapNotNull { model ->
            val file = file(model, directory) ?: return@mapNotNull null
            if (java.nio.file.Files.isRegularFile(file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) &&
                file.length() == model.bytes) InstalledSpeechModel(model, file) else null
        }
    }

    /**
     * A model that lists only this language wins, in catalog order. Otherwise the lowest
     * published word-error rate wins, and a "*" model is the fallback. That keeps English on
     * the first English-only Parakeet, Russian on GigaAM, and French on Cohere rather than
     * the earlier multilingual Parakeet v3.
     */
    fun recommended(catalog: SpeechModelCatalog, language: String? = null): SpeechModel? {
        val code = language?.substringBefore('-')?.lowercase()
        val runnable = catalog.models.filter { !it.isOnDeviceFramework }
        if (code == null) return runnable.firstOrNull()
        val named = runnable.filter { model ->
            val languages = model.languages.map { it.lowercase() }
            code in languages && "*" !in languages
        }
        named.firstOrNull { it.languages.size == 1 }?.let { return it }
        named.withIndex().filter { it.value.wordErrorRate != null }.minWithOrNull(
            compareBy<IndexedValue<SpeechModel>> { it.value.wordErrorRate!! }.thenBy { it.index }
        )?.let { return it.value }
        return named.firstOrNull()
            ?: runnable.firstOrNull { "*" in it.languages }
            ?: runnable.firstOrNull()
    }
}

// ── Hybrid hold/tap gesture ─────────────────────────────────────────────────────

enum class VoiceGestureAction { START, STOP, KEEP, NONE, CANCEL }

/**
 * Press starts recording. A release before [holdThresholdMs] continues in tap-to-stop mode;
 * a longer hold stops on release. Assistive activation (TalkBack click) always toggles.
 * Mirrors the desktop `DictationGesture` and Apple `VoiceGestureMachine`.
 */
class VoiceGesture(val holdThresholdMs: Long = DEFAULT_HOLD_THRESHOLD_MS) {
    enum class State { IDLE, ARMED, TOGGLED }

    var state: State = State.IDLE
        private set
    private var pressedAt: Long? = null

    init { require(holdThresholdMs >= 0) { "The hold threshold must not be negative." } }

    val isRecording: Boolean get() = state != State.IDLE
    val isHandsFree: Boolean get() = state == State.TOGGLED

    fun press(nowMillis: Long): VoiceGestureAction = when (state) {
        State.TOGGLED -> { reset(); VoiceGestureAction.STOP }
        State.ARMED -> VoiceGestureAction.NONE
        State.IDLE -> { state = State.ARMED; pressedAt = nowMillis; VoiceGestureAction.START }
    }

    fun release(nowMillis: Long): VoiceGestureAction {
        val pressed = pressedAt ?: return VoiceGestureAction.NONE
        if (state != State.ARMED) return VoiceGestureAction.NONE
        val held = nowMillis - pressed >= holdThresholdMs
        pressedAt = null
        return if (held) { state = State.IDLE; VoiceGestureAction.STOP }
        else { state = State.TOGGLED; VoiceGestureAction.KEEP }
    }

    fun toggle(): VoiceGestureAction {
        if (state == State.IDLE) { state = State.TOGGLED; return VoiceGestureAction.START }
        reset()
        return VoiceGestureAction.STOP
    }

    /** A permission prompt opened before capture began: continue in tap-to-stop mode. */
    fun permissionDeferred(): VoiceGestureAction {
        if (state != State.ARMED) return VoiceGestureAction.NONE
        pressedAt = null
        state = State.TOGGLED
        return VoiceGestureAction.KEEP
    }

    fun cancel(): VoiceGestureAction { reset(); return VoiceGestureAction.CANCEL }

    fun reset() { state = State.IDLE; pressedAt = null }

    companion object { const val DEFAULT_HOLD_THRESHOLD_MS = 300L }
}

// ── Timing, copy, draft, WAV ────────────────────────────────────────────────────

object VoiceTiming {
    const val MAX_RECORDING_MS = 120_000L
    const val WARN_AT_MS = 110_000L

    fun elapsedSeconds(startedAtMillis: Long, nowMillis: Long = System.currentTimeMillis()): Int =
        ((nowMillis - startedAtMillis).coerceAtLeast(0L) / 1_000L).toInt()

    fun shouldAutoStop(startedAtMillis: Long, nowMillis: Long = System.currentTimeMillis()): Boolean =
        nowMillis - startedAtMillis >= MAX_RECORDING_MS

    fun nearLimitWarning(elapsedSeconds: Int): String? {
        if (elapsedSeconds < 110 || elapsedSeconds >= 120) return null
        val remaining = 120 - elapsedSeconds
        return if (remaining == 1) "1 second left before the recording stops."
        else "$remaining seconds left before the recording stops."
    }

    fun formatElapsed(seconds: Int): String {
        val safe = seconds.coerceAtLeast(0)
        return "%d:%02d".format(safe / 60, safe % 60)
    }
}

object VoiceDraft {
    /** Same rule as the desktop and Apple clients: trim the end, join with one space. */
    fun append(draft: String, transcript: String): String {
        val spoken = transcript.trim()
        if (spoken.isEmpty()) return draft
        if (draft.isBlank()) return spoken
        return draft.trimEnd() + " " + spoken
    }
}

object VoiceWav {
    const val SAMPLE_RATE = 16_000
    const val CHANNELS = 1
    const val BITS_PER_SAMPLE = 16

    fun header(
        sampleCount: Int,
        sampleRate: Int = SAMPLE_RATE,
        channels: Int = CHANNELS,
        bitsPerSample: Int = BITS_PER_SAMPLE,
    ): ByteArray {
        val samples = sampleCount.coerceAtLeast(0)
        val bytesPerFrame = (channels * bitsPerSample / 8).coerceAtLeast(1)
        val dataBytes = samples * bytesPerFrame
        return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataBytes)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1.toShort())
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(sampleRate * bytesPerFrame)
            putShort(bytesPerFrame.toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataBytes)
        }.array()
    }

    fun encode(
        pcm16: ShortArray,
        sampleRate: Int = SAMPLE_RATE,
        channels: Int = CHANNELS,
    ): ByteArray {
        val out = ByteBuffer.allocate(44 + pcm16.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        out.put(header(pcm16.size, sampleRate, channels))
        pcm16.forEach { out.putShort(it) }
        return out.array()
    }
}
