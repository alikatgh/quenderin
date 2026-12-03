/**
 * Pure hybrid hold/tap gesture for the composer microphone.
 *
 * One rule on every Quenderin client: a press starts recording. If the press is
 * released before the hold threshold, recording continues in tap-to-stop mode;
 * otherwise the release stops it (push-to-talk). Assistive-technology activation
 * always toggles. Keeping the decision here, free of timers and DOM state, lets
 * the React, Swift and Kotlin clients share the same tests.
 *
 * Handy's default `hold_threshold_ms` is 300 ms; we use the same default.
 */
export const HOLD_THRESHOLD_MS = 300;

export type DictationGestureState = 'idle' | 'armed' | 'toggled';

/** What the caller should do with the recorder after a gesture event. */
export type DictationGestureAction = 'start' | 'stop' | 'keep' | 'none' | 'cancel';

export class DictationGesture {
    private stateValue: DictationGestureState = 'idle';
    private pressedAt: number | null = null;

    constructor(readonly holdThresholdMs: number = HOLD_THRESHOLD_MS) {
        if (!Number.isFinite(holdThresholdMs) || holdThresholdMs < 0) {
            throw new Error('The hold threshold must be a non-negative number of milliseconds.');
        }
    }

    get state(): DictationGestureState { return this.stateValue; }

    /** True while the camera/recorder should be running. */
    get recording(): boolean { return this.stateValue !== 'idle'; }

    /** True after a quick tap: the next activation stops instead of starting. */
    get handsFree(): boolean { return this.stateValue === 'toggled'; }

    /** Pointer/shortcut down. */
    press(now: number): DictationGestureAction {
        if (this.stateValue === 'toggled') {
            this.reset();
            return 'stop';
        }
        if (this.stateValue === 'armed') return 'none';
        this.stateValue = 'armed';
        this.pressedAt = now;
        return 'start';
    }

    /** Pointer/shortcut up. Decides push-to-talk versus tap-to-stop from elapsed time. */
    release(now: number): DictationGestureAction {
        if (this.stateValue !== 'armed' || this.pressedAt === null) return 'none';
        const held = now - this.pressedAt >= this.holdThresholdMs;
        this.pressedAt = null;
        if (held) {
            this.stateValue = 'idle';
            return 'stop';
        }
        this.stateValue = 'toggled';
        return 'keep';
    }

    /** VoiceOver/TalkBack activation, or Enter/Space on the focused control. Always a toggle. */
    toggle(): DictationGestureAction {
        if (this.stateValue === 'idle') {
            this.stateValue = 'toggled';
            return 'start';
        }
        this.reset();
        return 'stop';
    }

    /**
     * Android asks for microphone permission on the first press. After the grant the
     * existing behaviour continues in tap-to-stop mode, so the release that happened
     * while the system prompt was visible must not end the new recording.
     */
    permissionDeferred(): DictationGestureAction {
        if (this.stateValue !== 'armed') return 'none';
        this.pressedAt = null;
        this.stateValue = 'toggled';
        return 'keep';
    }

    cancel(): DictationGestureAction {
        this.reset();
        return 'cancel';
    }

    reset(): void {
        this.stateValue = 'idle';
        this.pressedAt = null;
    }
}
