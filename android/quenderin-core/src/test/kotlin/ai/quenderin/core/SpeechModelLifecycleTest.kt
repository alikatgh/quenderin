package ai.quenderin.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpeechModelLifecycleTest {
    @Test
    fun idleTimerUnloadsAfterTheSelectedTimeout() {
        var state = SpeechModelLifecycleState(timeout = SpeechUnloadTimeout.TWO)
        var result = state.beginUse(0)
        state = result.first
        assertEquals(SpeechLifecycleEvent.NEEDS_LOAD, result.second)

        result = state.endUse(0)
        state = result.first
        assertEquals(SpeechLifecycleEvent.SCHEDULED, result.second)
        assertEquals(2 * 60_000L, state.deadlineMillis)

        result = state.timerFired(119_999)
        state = result.first
        assertEquals(SpeechLifecycleEvent.NONE, result.second)
        assertTrue(state.loaded)

        result = state.timerFired(120_000)
        assertEquals(SpeechLifecycleEvent.UNLOADED, result.second)
        assertFalse(result.first.loaded)
    }

    @Test
    fun newDictationResetsTheIdleTimer() {
        var state = SpeechModelLifecycleState(timeout = SpeechUnloadTimeout.FIVE)
        state = state.beginUse(0).first
        state = state.endUse(1).first
        state = state.beginUse(100_000).first
        val scheduled = state.endUse(100_001)
        assertEquals(SpeechLifecycleEvent.SCHEDULED, scheduled.second)
        assertEquals(100_001 + 5 * 60_000L, scheduled.first.deadlineMillis)
        assertEquals(SpeechLifecycleEvent.NONE, scheduled.first.timerFired(400_000).second)
        assertEquals(SpeechLifecycleEvent.UNLOADED, scheduled.first.timerFired(400_001).second)
    }

    @Test
    fun unloadIsDeferredWhileATranscriptionIsInUse() {
        var state = SpeechModelLifecycleState(timeout = SpeechUnloadTimeout.FIVE)
        state = state.beginUse(0).first
        val deferred = state.unloadNow()
        assertEquals(SpeechLifecycleEvent.DEFERRED, deferred.second)
        assertTrue(deferred.first.loaded)
        assertTrue(deferred.first.pendingUnload)
        val ended = deferred.first.endUse(1)
        assertEquals(SpeechLifecycleEvent.UNLOADED, ended.second)
        assertFalse(ended.first.loaded)
    }

    @Test
    fun immediatelyUnloadsAtTheEndOfUse() {
        var state = SpeechModelLifecycleState(timeout = SpeechUnloadTimeout.IMMEDIATELY)
        state = state.beginUse(0).first
        val ended = state.endUse(1)
        assertEquals(SpeechLifecycleEvent.UNLOADED, ended.second)
        assertFalse(ended.first.loaded)
    }

    @Test
    fun neverKeepsTheModelLoaded() {
        var state = SpeechModelLifecycleState(timeout = SpeechUnloadTimeout.NEVER)
        state = state.beginUse(0).first
        val ended = state.endUse(1)
        assertEquals(SpeechLifecycleEvent.NONE, ended.second)
        assertTrue(ended.first.loaded)
        assertEquals(SpeechLifecycleEvent.NONE, ended.first.timerFired(10_000_000).second)
    }

    @Test
    fun aTimerThatFiresDuringUseDefersUntilTheTranscriptionEnds() {
        val state = SpeechModelLifecycleState(
            loaded = true,
            timeout = SpeechUnloadTimeout.TWO,
            inUse = 1,
            deadlineMillis = 120_000,
        )
        val fired = state.timerFired(200_000)
        assertEquals(SpeechLifecycleEvent.NONE, fired.second)
        assertTrue(fired.first.pendingUnload)
        assertEquals(SpeechLifecycleEvent.UNLOADED, fired.first.endUse(201_000).second)
    }

    @Test
    fun changingThePolicyReschedulesALoadedModel() {
        var state = SpeechModelLifecycleState(timeout = SpeechUnloadTimeout.FIFTEEN)
        state = state.beginUse(0).first
        state = state.endUse(1).first
        val changed = state.setTimeout(SpeechUnloadTimeout.TEN, 100)
        assertEquals(SpeechLifecycleEvent.SCHEDULED, changed.second)
        assertEquals(100 + 10 * 60_000L, changed.first.deadlineMillis)

        val never = changed.first.setTimeout(SpeechUnloadTimeout.NEVER, 200)
        assertEquals(SpeechLifecycleEvent.NONE, never.second)
        assertEquals(null, never.first.deadlineMillis)
    }

    @Test
    fun timeoutFromMinutesRejectsUnknownValues() {
        assertEquals(SpeechUnloadTimeout.FIVE, SpeechUnloadTimeout.fromMinutes(5))
        assertEquals(SpeechUnloadTimeout.NEVER, SpeechUnloadTimeout.fromMinutes(null))
        assertEquals(null, SpeechUnloadTimeout.fromMinutes(3))
    }
}
