package ai.quenderin.core

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Host-only tests: no microphone, no Android framework, no model weights. They pin the pieces the
 * Compose composer relies on — catalog parsing, language choice, byte-count installation checks,
 * the 16 kHz mono WAV contract, the two-minute stop, and append-to-draft.
 */
class VoiceDictationTest {
    private val catalogJson = """
        {
          "version": 1,
          "status": "test",
          "vad": {
            "id": "silero_vad_v6_2",
            "label": "Silero VAD v6.2",
            "repo": "handy-computer/silero-vad-v6.2-gguf",
            "revision": "cccccccccccccccccccccccccccccccccccccccc",
            "filename": "silero.gguf",
            "localFilename": "silero.gguf",
            "bytes": 8,
            "sha256": "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd",
            "architecture": "silero_vad",
            "variant": "v6.2",
            "license": "MIT",
            "access": "public"
          },
          "models": [
            {
              "id": "parakeet_unified_en",
              "label": "Parakeet Unified English",
              "engine": "transcribe.cpp",
              "architecture": "parakeet",
              "variant": "tdt-0.6b",
              "repo": "handy-computer/parakeet-unified-en-0.6b-gguf",
              "revision": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
              "filename": "parakeet.gguf",
              "localFilename": "parakeet.gguf",
              "bytes": 8,
              "sha256": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
              "languages": ["en"],
              "acceptsLanguageHint": true,
              "supportsLanguageDetection": false,
              "streams": true,
              "vocabularyUse": "bias",
              "license": "CC-BY-4.0",
              "access": "public"
            },
            {
              "id": "gigaam_v3",
              "label": "GigaAM v3",
              "engine": "transcribe.cpp",
              "architecture": "gigaam",
              "variant": "v3",
              "repo": "handy-computer/gigaam-v3-gguf",
              "revision": "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee",
              "filename": "gigaam.gguf",
              "localFilename": "gigaam.gguf",
              "bytes": 8,
              "sha256": "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff",
              "languages": ["ru"],
              "license": "MIT",
              "access": "public"
            },
            {
              "id": "whisper_large_v3_turbo",
              "label": "Whisper Large v3 Turbo",
              "engine": "transcribe.cpp",
              "architecture": "whisper",
              "variant": "v3",
              "repo": "handy-computer/whisper-large-v3-turbo-gguf",
              "revision": "1111111111111111111111111111111111111111",
              "filename": "whisper.gguf",
              "localFilename": "whisper.gguf",
              "bytes": 8,
              "sha256": "2222222222222222222222222222222222222222222222222222222222222222",
              "languages": ["*"],
              "license": "MIT",
              "access": "public"
            },
            {
              "id": "apple_speech",
              "label": "Apple Speech",
              "engine": "apple_speech",
              "architecture": "system",
              "variant": "system",
              "languages": ["*"],
              "license": "Apple",
              "access": "system"
            }
          ]
        }
    """.trimIndent()

    private fun catalog(): SpeechModelCatalog = SpeechCatalogJSON.decode(catalogJson.toByteArray())

    @Test
    fun catalogDecodesAndNeverMakesAppleSpeechRunnable() {
        val catalog = catalog()
        assertEquals(1, catalog.version)
        assertEquals(4, catalog.models.size)
        assertEquals("gigaam_v3", VoiceSpeechModels.recommended(catalog, "ru")?.id)
        assertEquals("parakeet_unified_en", VoiceSpeechModels.recommended(catalog, "en")?.id)
        assertEquals("whisper_large_v3_turbo", VoiceSpeechModels.recommended(catalog, "ja")?.id)
        assertFalse(VoiceSpeechModels.recommended(catalog, "en")!!.isOnDeviceFramework)
    }

    @Test
    fun recommendedPrefersADedicatedLanguageThenTheLowestErrorRate() {
        val catalog = SpeechCatalogJSON.decode("""
            {
              "version": 1,
              "status": "test",
              "vad": {
                "id": "silero_vad_v6_2",
                "label": "Silero VAD v6.2",
                "repo": "handy-computer/silero-vad-v6.2-gguf",
                "revision": "cccccccccccccccccccccccccccccccccccccccc",
                "filename": "silero.gguf",
                "localFilename": "silero.gguf",
                "bytes": 8,
                "sha256": "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd",
                "architecture": "silero_vad",
                "variant": "v6.2",
                "license": "MIT",
                "access": "public"
              },
              "models": [
                {
                  "id": "parakeet_v3",
                  "label": "Parakeet v3",
                  "engine": "transcribe.cpp",
                  "architecture": "parakeet",
                  "variant": "v3",
                  "repo": "handy-computer/parakeet-v3-gguf",
                  "revision": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                  "filename": "wide.gguf",
                  "localFilename": "wide.gguf",
                  "bytes": 8,
                  "sha256": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                  "languages": ["en", "fr", "ru"],
                  "wordErrorRate": 1.94,
                  "license": "CC-BY-4.0",
                  "access": "public"
                },
                {
                  "id": "parakeet_unified_en",
                  "label": "Parakeet Unified English",
                  "engine": "transcribe.cpp",
                  "architecture": "parakeet",
                  "variant": "en",
                  "repo": "handy-computer/parakeet-en-gguf",
                  "revision": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                  "filename": "en.gguf",
                  "localFilename": "en.gguf",
                  "bytes": 8,
                  "sha256": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                  "languages": ["en"],
                  "wordErrorRate": 1.60,
                  "license": "CC-BY-4.0",
                  "access": "public"
                },
                {
                  "id": "granite_speech_5",
                  "label": "Granite Speech",
                  "engine": "transcribe.cpp",
                  "architecture": "granite",
                  "variant": "5",
                  "repo": "handy-computer/granite-speech-gguf",
                  "revision": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                  "filename": "granite.gguf",
                  "localFilename": "granite.gguf",
                  "bytes": 8,
                  "sha256": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                  "languages": ["en", "fr"],
                  "license": "Apache-2.0",
                  "access": "public"
                },
                {
                  "id": "cohere_transcribe",
                  "label": "Cohere Transcribe",
                  "engine": "transcribe.cpp",
                  "architecture": "cohere_asr",
                  "variant": "03",
                  "repo": "handy-computer/cohere-transcribe-gguf",
                  "revision": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                  "filename": "cohere.gguf",
                  "localFilename": "cohere.gguf",
                  "bytes": 8,
                  "sha256": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                  "languages": ["en", "fr", "de"],
                  "wordErrorRate": 1.27,
                  "license": "Apache-2.0",
                  "access": "public"
                },
                {
                  "id": "gigaam_v3",
                  "label": "GigaAM v3",
                  "engine": "transcribe.cpp",
                  "architecture": "gigaam",
                  "variant": "v3",
                  "repo": "handy-computer/gigaam-v3-gguf",
                  "revision": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                  "filename": "gigaam.gguf",
                  "localFilename": "gigaam.gguf",
                  "bytes": 8,
                  "sha256": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                  "languages": ["ru"],
                  "wordErrorRate": 5.37,
                  "license": "MIT",
                  "access": "public"
                }
              ]
            }
        """.trimIndent().toByteArray())
        assertEquals("parakeet_unified_en", VoiceSpeechModels.recommended(catalog, "en")?.id)
        assertEquals("gigaam_v3", VoiceSpeechModels.recommended(catalog, "ru")?.id)
        assertEquals("cohere_transcribe", VoiceSpeechModels.recommended(catalog, "fr")?.id)
    }

    @Test
    fun installedModelsRequireTheExactCatalogByteCount() {
        val root = Files.createTempDirectory("quenderin-voice-kt-").toFile()
        try {
            File(root, "parakeet.gguf").writeBytes(ByteArray(8))
            val installed = VoiceSpeechModels.installed(catalog(), root, language = "en")
            assertEquals(listOf("parakeet_unified_en"), installed.map { it.model.id })
            assertTrue(VoiceSpeechModels.installed(catalog(), root, language = "ru").isEmpty())

            File(root, "parakeet.gguf").writeBytes(ByteArray(7))
            assertTrue(VoiceSpeechModels.installed(catalog(), root, language = "en").isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun installedAppleSpeechIsNeverReturned() {
        val root = Files.createTempDirectory("quenderin-voice-kt-").toFile()
        try {
            val installed = VoiceSpeechModels.installed(catalog(), root)
            assertFalse(installed.any { it.model.id == "apple_speech" })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun wavHeaderIsSixteenKilohertzMonoPcm16() {
        val header = VoiceWav.header(16_000)
        assertEquals(44, header.size)
        assertEquals("RIFF", String(header, 0, 4, Charsets.US_ASCII))
        val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(36 + 32_000, buffer.getInt(4))
        assertEquals("WAVE", String(header, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(header, 12, 4, Charsets.US_ASCII))
        assertEquals(16, buffer.getInt(16))
        assertEquals(1.toShort(), buffer.getShort(20))
        assertEquals(1.toShort(), buffer.getShort(22))
        assertEquals(16_000, buffer.getInt(24))
        assertEquals(32_000, buffer.getInt(28))
        assertEquals(2.toShort(), buffer.getShort(32))
        assertEquals(16.toShort(), buffer.getShort(34))
        assertEquals("data", String(header, 36, 4, Charsets.US_ASCII))
        assertEquals(32_000, buffer.getInt(40))
    }

    @Test
    fun wavEncodeWritesLittleEndianSamples() {
        val wav = VoiceWav.encode(shortArrayOf(0, 1, -1))
        assertEquals(44 + 6, wav.size)
        val buffer = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(6, buffer.getInt(40))
        assertEquals(0.toShort(), buffer.getShort(44))
        assertEquals(1.toShort(), buffer.getShort(46))
        assertEquals((-1).toShort(), buffer.getShort(48))
    }

    @Test
    fun draftAppendKeepsExistingTextAndJoinsWithOneSpace() {
        assertEquals("hello", VoiceDraft.append("", "  hello  "))
        assertEquals("Draft hello", VoiceDraft.append("Draft", "hello"))
        assertEquals("Draft hello", VoiceDraft.append("Draft\n", "hello"))
        assertEquals("hello", VoiceDraft.append("   ", "hello"))
        assertEquals("Draft", VoiceDraft.append("Draft", "   "))
        assertEquals("Line one\nLine two three", VoiceDraft.append("Line one\nLine two", "three"))
    }

    @Test
    fun quickTapKeepsRecordingAndTheNextPressStops() {
        val gesture = VoiceGesture()
        assertEquals(VoiceGestureAction.START, gesture.press(1_000))
        assertEquals(VoiceGestureAction.KEEP, gesture.release(1_000 + VoiceGesture.DEFAULT_HOLD_THRESHOLD_MS - 1))
        assertTrue(gesture.isRecording)
        assertTrue(gesture.isHandsFree)
        assertEquals(VoiceGestureAction.STOP, gesture.press(5_000))
        assertFalse(gesture.isRecording)
    }

    @Test
    fun heldReleaseStopsPushToTalk() {
        val gesture = VoiceGesture()
        assertEquals(VoiceGestureAction.START, gesture.press(2_000))
        assertEquals(VoiceGestureAction.STOP, gesture.release(2_000 + VoiceGesture.DEFAULT_HOLD_THRESHOLD_MS))
        assertFalse(gesture.isRecording)
    }

    @Test
    fun gestureThresholdIsConfigurable() {
        val gesture = VoiceGesture(holdThresholdMs = 80)
        assertEquals(VoiceGestureAction.START, gesture.press(0))
        assertEquals(VoiceGestureAction.KEEP, gesture.release(79))
        gesture.reset()
        assertEquals(VoiceGestureAction.START, gesture.press(0))
        assertEquals(VoiceGestureAction.STOP, gesture.release(80))
    }

    @Test
    fun assistiveActivationTogglesRegardlessOfHoldTime() {
        val gesture = VoiceGesture()
        assertEquals(VoiceGestureAction.START, gesture.toggle())
        assertTrue(gesture.isHandsFree)
        assertEquals(VoiceGestureAction.STOP, gesture.toggle())
        assertFalse(gesture.isRecording)
        assertEquals(VoiceGestureAction.CANCEL, gesture.cancel())
    }

    @Test
    fun permissionDeferralContinuesInTapToStopModeAndIgnoresTheRelease() {
        val gesture = VoiceGesture()
        gesture.press(0)
        assertEquals(VoiceGestureAction.KEEP, gesture.permissionDeferred())
        assertEquals(VoiceGestureAction.NONE, gesture.release(10))
        assertTrue(gesture.isRecording)
        assertEquals(VoiceGestureAction.STOP, gesture.toggle())
    }

    @Test
    fun quickReleaseBeforeCaptureKeepsRecordingButHeldReleaseDoesNot() {
        val quick = VoiceGesture()
        quick.press(0)
        assertEquals(VoiceGestureAction.KEEP, quick.release(40))
        assertTrue(quick.isRecording)

        val held = VoiceGesture()
        held.press(0)
        assertEquals(VoiceGestureAction.STOP, held.release(500))
        assertFalse(held.isRecording)
    }

}
