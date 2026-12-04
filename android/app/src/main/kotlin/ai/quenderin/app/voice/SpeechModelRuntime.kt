package ai.quenderin.app.voice

import ai.quenderin.core.SpecialistInferenceLease
import ai.quenderin.core.SpeechLifecycleEvent
import ai.quenderin.core.SpeechModelLifecycleState
import ai.quenderin.core.SpeechUnloadTimeout
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The one place the composer, Settings → Voice and the chat-model lease agree on whether a
 * local speech model is loaded. The idle timer is scheduled on the main looper; unload work
 * goes through [leaseProvider] so it cannot fight a chat generation.
 */
object SpeechModelRuntime {
    private const val PREFS = "quenderin"
    private const val KEY = "voice_speech_unload_minutes"

    var state by mutableStateOf(SpeechModelLifecycleState())
        private set

    var leaseProvider: (() -> SpecialistInferenceLease)? = null

    private val handler = Handler(Looper.getMainLooper())
    private var timer: Runnable? = null

    fun configure(context: Context) {
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY, 5)
        val timeout = SpeechUnloadTimeout.fromMinutes(if (stored < 0) null else stored)
            ?: SpeechUnloadTimeout.FIVE
        state = state.copy(timeout = timeout)
    }

    fun beginUse(): Boolean {
        cancelTimer()
        val (next, event) = state.beginUse(SystemClock.elapsedRealtime())
        state = next
        return event == SpeechLifecycleEvent.NEEDS_LOAD
    }

    fun endUse() {
        val (next, event) = state.endUse(SystemClock.elapsedRealtime())
        state = next
        when (event) {
            SpeechLifecycleEvent.SCHEDULED -> schedule()
            SpeechLifecycleEvent.UNLOADED -> cancelTimer()
            else -> Unit
        }
    }

    fun unloadNow(): SpeechLifecycleEvent {
        val (next, event) = state.unloadNow()
        state = next
        if (event == SpeechLifecycleEvent.UNLOADED) cancelTimer()
        return event
    }

    fun setTimeout(context: Context, timeout: SpeechUnloadTimeout) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY, timeout.minutes ?: -1)
            .apply()
        val (next, event) = state.setTimeout(timeout, SystemClock.elapsedRealtime())
        state = next
        when (event) {
            SpeechLifecycleEvent.SCHEDULED -> schedule()
            SpeechLifecycleEvent.UNLOADED -> cancelTimer()
            else -> if (timeout == SpeechUnloadTimeout.NEVER) cancelTimer()
        }
    }

    private fun schedule() {
        cancelTimer()
        val minutes = state.timeout.minutes ?: return
        val runnable = Runnable {
            timer = null
            val (next, event) = state.timerFired(SystemClock.elapsedRealtime())
            state = next
            if (event == SpeechLifecycleEvent.UNLOADED) cancelTimer()
        }
        timer = runnable
        handler.postDelayed(runnable, minutes * 60_000L)
    }

    private fun cancelTimer() {
        timer?.let { handler.removeCallbacks(it) }
        timer = null
    }
}
