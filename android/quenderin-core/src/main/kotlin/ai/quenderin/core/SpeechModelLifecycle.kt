package ai.quenderin.core

/**
 * Handy's ModelUnloadTimeout choices. The default is five minutes.
 * `minutes == null` means Never; `0` means immediately after the last transcription.
 */
enum class SpeechUnloadTimeout(val minutes: Int?) {
    NEVER(null),
    IMMEDIATELY(0),
    TWO(2),
    FIVE(5),
    TEN(10),
    FIFTEEN(15),
    HOUR(60);

    val label: String
        get() = when (this) {
            NEVER -> "Never"
            IMMEDIATELY -> "Immediately"
            TWO -> "After 2 minutes"
            FIVE -> "After 5 minutes"
            TEN -> "After 10 minutes"
            FIFTEEN -> "After 15 minutes"
            HOUR -> "After 1 hour"
        }

    companion object {
        fun fromMinutes(minutes: Int?): SpeechUnloadTimeout? =
            entries.firstOrNull { it.minutes == minutes }
    }
}

enum class SpeechLifecycleEvent { NEEDS_LOAD, LOADED, SCHEDULED, UNLOADED, DEFERRED, NONE }

/**
 * Pure idle-unload state with an injected monotonic time. The Android wrapper schedules the
 * timer; host tests advance the clock explicitly. The native library loads weights per
 * transcription today, so this is the shared gate the composer, Settings button and chat
 * model lease agree on.
 */
data class SpeechModelLifecycleState(
    val loaded: Boolean = false,
    val timeout: SpeechUnloadTimeout = SpeechUnloadTimeout.FIVE,
    val inUse: Int = 0,
    val pendingUnload: Boolean = false,
    val deadlineMillis: Long? = null,
) {
    fun beginUse(nowMillis: Long): Pair<SpeechModelLifecycleState, SpeechLifecycleEvent> {
        val next = copy(deadlineMillis = null, inUse = inUse + 1, loaded = true)
        return next to if (loaded) SpeechLifecycleEvent.LOADED else SpeechLifecycleEvent.NEEDS_LOAD
    }

    fun endUse(nowMillis: Long): Pair<SpeechModelLifecycleState, SpeechLifecycleEvent> {
        val remaining = (inUse - 1).coerceAtLeast(0)
        if (remaining > 0) return copy(inUse = remaining) to SpeechLifecycleEvent.NONE
        if (pendingUnload) return copy(inUse = 0, pendingUnload = false).unloadNow()
        return when (val minutes = timeout.minutes) {
            null -> copy(inUse = 0, deadlineMillis = null) to SpeechLifecycleEvent.NONE
            0 -> copy(inUse = 0).unloadNow()
            else -> copy(inUse = 0, deadlineMillis = nowMillis + minutes * 60_000L) to
                SpeechLifecycleEvent.SCHEDULED
        }
    }

    fun timerFired(nowMillis: Long): Pair<SpeechModelLifecycleState, SpeechLifecycleEvent> {
        val deadline = deadlineMillis ?: return this to SpeechLifecycleEvent.NONE
        if (inUse > 0) return copy(pendingUnload = true) to SpeechLifecycleEvent.NONE
        if (nowMillis < deadline) return this to SpeechLifecycleEvent.NONE
        return copy(deadlineMillis = null).unloadNow()
    }

    fun unloadNow(): Pair<SpeechModelLifecycleState, SpeechLifecycleEvent> {
        if (inUse > 0) return copy(pendingUnload = true) to SpeechLifecycleEvent.DEFERRED
        val next = copy(deadlineMillis = null, pendingUnload = false, loaded = false)
        return next to if (loaded) SpeechLifecycleEvent.UNLOADED else SpeechLifecycleEvent.NONE
    }

    fun setTimeout(timeout: SpeechUnloadTimeout, nowMillis: Long): Pair<SpeechModelLifecycleState, SpeechLifecycleEvent> {
        val next = copy(timeout = timeout, deadlineMillis = null)
        if (!next.loaded || next.inUse > 0) return next to SpeechLifecycleEvent.NONE
        return when (val minutes = timeout.minutes) {
            null -> next to SpeechLifecycleEvent.NONE
            0 -> next.unloadNow()
            else -> next.copy(deadlineMillis = nowMillis + minutes * 60_000L) to
                SpeechLifecycleEvent.SCHEDULED
        }
    }
}
