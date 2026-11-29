package ai.quenderin.app.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import ai.quenderin.core.VoiceTiming
import ai.quenderin.core.VoiceWav
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/** One capture attempt. Cancellation also invalidates a recorder still opening on an IO thread. */
internal class VoiceRecorder {
    private val lock = Any()
    private var record: AudioRecord? = null
    private var reader: Thread? = null
    private var closed = false
    private val bytes = ByteArrayOutputStream()
    @Volatile private var reading = false
    @Volatile private var failed = false

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val minimum = AudioRecord.getMinBufferSize(
            VoiceWav.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minimum > 0)
        val bufferSize = maxOf(minimum * 2, 4096)
        val recorder = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(VoiceWav.SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufferSize)
            .build()
        synchronized(lock) {
            try {
                if (closed) {
                    recorder.release()
                    return false
                }
                check(recorder.state == AudioRecord.STATE_INITIALIZED)
                recorder.startRecording()
                check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                record = recorder
                reading = true
                reader = thread(name = "quenderin-voice-reader", isDaemon = true) {
                    read(recorder, bufferSize)
                }
            } catch (error: Exception) {
                reading = false
                record = null
                recorder.release()
                throw error
            }
        }
        return true
    }

    private fun read(recorder: AudioRecord, bufferSize: Int) {
        val chunk = ByteArray(bufferSize)
        val limit = (VoiceWav.SAMPLE_RATE * 2 * VoiceTiming.MAX_RECORDING_MS / 1_000).toInt()
        try {
            while (reading && bytes.size() < limit) {
                val count = recorder.read(chunk, 0, minOf(chunk.size, limit - bytes.size()))
                if (count < 0) {
                    failed = reading
                    break
                }
                if (count > 0) bytes.write(chunk, 0, count)
            }
        } catch (_: Exception) {
            failed = reading
        } finally {
            // The sample cap and input failures can end capture before the UI observes them.
            synchronized(lock) {
                if (record === recorder) releaseRecorder()
            }
        }
    }

    fun stop(): ShortArray {
        val captureThread = close()
        captureThread?.join(750)
        check(!failed && captureThread?.isAlive != true)
        val data = bytes.toByteArray()
        val samples = ShortArray(data.size / 2)
        ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)
        return samples
    }

    fun cancel() { close() }

    private fun close(): Thread? = synchronized(lock) {
        closed = true
        releaseRecorder()
        reader.also { reader = null }
    }

    private fun releaseRecorder() {
        reading = false
        record?.let { recorder ->
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }
        record = null
    }
}
