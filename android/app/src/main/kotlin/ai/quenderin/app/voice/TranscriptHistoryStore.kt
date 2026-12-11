package ai.quenderin.app.voice

import ai.quenderin.core.TranscriptHistory
import ai.quenderin.core.TranscriptHistoryCodec
import android.content.Context

/**
 * Persists the small dictation history in the app's existing `quenderin` preferences as
 * JSON. Only finished transcripts are kept; audio never leaves the recorder.
 */
object TranscriptHistoryStore {
    private const val PREFS = "quenderin"
    private const val KEY = "voice_transcript_history_v1"

    fun load(context: Context): TranscriptHistory {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return TranscriptHistoryCodec.decode(prefs.getString(KEY, null))
    }

    fun record(context: Context, transcript: String): TranscriptHistory {
        val next = load(context).record(transcript)
        save(context, next)
        return next
    }

    fun setEnabled(context: Context, enabled: Boolean): TranscriptHistory {
        val next = load(context).setEnabled(enabled)
        save(context, next)
        return next
    }

    fun clear(context: Context): TranscriptHistory {
        val next = load(context).clear()
        save(context, next)
        return next
    }

    private fun save(context: Context, history: TranscriptHistory) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, TranscriptHistoryCodec.encode(history))
            .apply()
    }
}
