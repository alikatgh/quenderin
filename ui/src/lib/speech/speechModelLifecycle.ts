/**
 * Idle unload policy for a resident speech model, shared by the native engines.
 *
 * Handy's `ModelUnloadTimeout` options: Never / Immediately / 2 / 5 / 10 / 15 min / 1 h.
 * The default is 5 minutes. The state machine is pure and takes an injected scheduler so
 * host tests can fire the timer without waiting.
 */
export type SpeechUnloadMinutes = number | null;

export const DEFAULT_UNLOAD_MINUTES: SpeechUnloadMinutes = 5;

export const SPEECH_UNLOAD_OPTIONS: ReadonlyArray<{ readonly value: SpeechUnloadMinutes; readonly label: string }> = [
    { value: null, label: 'Never' },
    { value: 0, label: 'Immediately' },
    { value: 2, label: 'After 2 minutes' },
    { value: 5, label: 'After 5 minutes' },
    { value: 10, label: 'After 10 minutes' },
    { value: 15, label: 'After 15 minutes' },
    { value: 60, label: 'After 1 hour' },
];

export function isValidUnloadMinutes(value: unknown): value is SpeechUnloadMinutes {
    return value === null || (typeof value === 'number' && [0, 2, 5, 10, 15, 60].includes(value));
}

export interface ScheduledTimer { cancel(): void }
export interface LifecycleScheduler {
    schedule(milliseconds: number, fire: () => void): ScheduledTimer;
}

export type LifecycleEvent = 'needs-load' | 'loaded' | 'scheduled' | 'unloaded' | 'deferred' | 'none';

export class SpeechModelLifecycle {
    private loaded = false;
    private inUse = 0;
    private pendingUnload = false;
    private timer: ScheduledTimer | null = null;

    constructor(
        private readonly scheduler: LifecycleScheduler,
        public unloadMinutes: SpeechUnloadMinutes = DEFAULT_UNLOAD_MINUTES,
    ) {
        if (!isValidUnloadMinutes(unloadMinutes)) throw new Error('Unsupported speech unload timeout.');
    }

    get isLoaded(): boolean { return this.loaded; }
    get activeUses(): number { return this.inUse; }
    get isDeferred(): boolean { return this.pendingUnload; }

    /** A dictation starts: keep the model, cancel any pending idle unload. */
    beginUse(): LifecycleEvent {
        this.cancelTimer();
        this.inUse += 1;
        if (!this.loaded) {
            this.loaded = true;
            return 'needs-load';
        }
        return 'loaded';
    }

    /** A dictation ends; schedule or perform the unload. */
    endUse(): LifecycleEvent {
        if (this.inUse > 0) this.inUse -= 1;
        if (this.inUse > 0) return 'none';
        if (this.pendingUnload) {
            this.pendingUnload = false;
            return this.finishUnload();
        }
        if (this.unloadMinutes === null) return 'none';
        if (this.unloadMinutes === 0) return this.finishUnload();
        this.schedule(this.unloadMinutes * 60_000);
        return 'scheduled';
    }

    /** The settings button. An in-flight transcription defers the release until it ends. */
    unloadNow(): LifecycleEvent {
        if (this.inUse > 0) {
            this.pendingUnload = true;
            return 'deferred';
        }
        return this.finishUnload();
    }

    setUnloadMinutes(minutes: SpeechUnloadMinutes): LifecycleEvent {
        if (!isValidUnloadMinutes(minutes)) throw new Error('Unsupported speech unload timeout.');
        this.unloadMinutes = minutes;
        if (!this.loaded || this.inUse > 0) return 'none';
        this.cancelTimer();
        if (minutes === null) return 'none';
        if (minutes === 0) return this.finishUnload();
        this.schedule(minutes * 60_000);
        return 'scheduled';
    }

    markUnloaded(): void {
        this.cancelTimer();
        this.loaded = false;
        this.pendingUnload = false;
    }

    private schedule(milliseconds: number): void {
        this.cancelTimer();
        this.timer = this.scheduler.schedule(milliseconds, () => {
            this.timer = null;
            if (this.inUse > 0) {
                this.pendingUnload = true;
                return;
            }
            this.finishUnload();
        });
    }

    private cancelTimer(): void {
        this.timer?.cancel();
        this.timer = null;
    }

    private finishUnload(): LifecycleEvent {
        if (this.inUse > 0) {
            this.pendingUnload = true;
            return 'deferred';
        }
        this.cancelTimer();
        this.pendingUnload = false;
        if (!this.loaded) return 'none';
        this.loaded = false;
        return 'unloaded';
    }
}
