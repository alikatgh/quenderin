import { describe, expect, it } from 'vitest';
import { SpeechModelLifecycle, type LifecycleScheduler } from './speechModelLifecycle.js';

function fakeScheduler() {
    const timers: Array<{ milliseconds: number; fire: () => void; cancelled: boolean }> = [];
    const scheduler: LifecycleScheduler = {
        schedule(milliseconds, fire) {
            const timer = { milliseconds, fire, cancelled: false };
            timers.push(timer);
            return { cancel: () => { timer.cancelled = true; } };
        },
    };
    return { scheduler, timers, fire: () => timers.filter(timer => !timer.cancelled).at(-1)?.fire() };
}

describe('speech model idle unload', () => {
    it('schedules unload after the default five minutes and fires it', () => {
        const fake = fakeScheduler();
        const lifecycle = new SpeechModelLifecycle(fake.scheduler);
        expect(lifecycle.beginUse()).toBe('needs-load');
        expect(lifecycle.isLoaded).toBe(true);
        expect(lifecycle.endUse()).toBe('scheduled');
        expect(fake.timers[0].milliseconds).toBe(5 * 60_000);
        fake.fire();
        expect(lifecycle.isLoaded).toBe(false);
    });

    it('a new dictation resets the idle timer', () => {
        const fake = fakeScheduler();
        const lifecycle = new SpeechModelLifecycle(fake.scheduler);
        lifecycle.beginUse();
        lifecycle.endUse();
        lifecycle.beginUse();
        lifecycle.endUse();
        expect(fake.timers.filter(timer => !timer.cancelled)).toHaveLength(1);
        expect(fake.timers[0].cancelled).toBe(true);
        fake.fire();
        expect(lifecycle.isLoaded).toBe(false);
    });

    it('defers unload while a transcription is in use', () => {
        const fake = fakeScheduler();
        const lifecycle = new SpeechModelLifecycle(fake.scheduler, 2);
        lifecycle.beginUse();
        expect(lifecycle.unloadNow()).toBe('deferred');
        expect(lifecycle.isLoaded).toBe(true);
        expect(lifecycle.isDeferred).toBe(true);
        expect(lifecycle.endUse()).toBe('unloaded');
        expect(lifecycle.isLoaded).toBe(false);
    });

    it('supports Immediately', () => {
        const fake = fakeScheduler();
        const lifecycle = new SpeechModelLifecycle(fake.scheduler, 0);
        lifecycle.beginUse();
        expect(lifecycle.endUse()).toBe('unloaded');
        expect(fake.timers).toHaveLength(0);
    });

    it('supports Never', () => {
        const fake = fakeScheduler();
        const lifecycle = new SpeechModelLifecycle(fake.scheduler, null);
        lifecycle.beginUse();
        expect(lifecycle.endUse()).toBe('none');
        expect(lifecycle.isLoaded).toBe(true);
        expect(fake.timers).toHaveLength(0);
    });

    it('changing the policy reschedules a loaded idle model', () => {
        const fake = fakeScheduler();
        const lifecycle = new SpeechModelLifecycle(fake.scheduler, 15);
        lifecycle.beginUse();
        lifecycle.endUse();
        expect(fake.timers[0].milliseconds).toBe(15 * 60_000);
        expect(lifecycle.setUnloadMinutes(10)).toBe('scheduled');
        expect(fake.timers[0].cancelled).toBe(true);
        expect(fake.timers.filter(timer => !timer.cancelled)[0].milliseconds).toBe(10 * 60_000);
    });

    it('an in-use timer firing waits for the transcription to finish', () => {
        const fake = fakeScheduler();
        const lifecycle = new SpeechModelLifecycle(fake.scheduler, 2);
        lifecycle.beginUse();
        lifecycle.endUse();
        lifecycle.beginUse();
        // Fire the old (already cancelled) timer to prove a stale callback cannot unload mid-use.
        fake.timers[0].fire();
        expect(lifecycle.isLoaded).toBe(true);
        expect(lifecycle.isDeferred).toBe(true);
        expect(lifecycle.endUse()).toBe('unloaded');
    });

    it('rejects an unsupported timeout', () => {
        const fake = fakeScheduler();
        expect(() => new SpeechModelLifecycle(fake.scheduler, 3)).toThrow();
        const lifecycle = new SpeechModelLifecycle(fake.scheduler);
        expect(() => lifecycle.setUnloadMinutes(7)).toThrow();
    });

    it('does not schedule when an unloaded model is never used', () => {
        const fake = fakeScheduler();
        const lifecycle = new SpeechModelLifecycle(fake.scheduler);
        expect(lifecycle.unloadNow()).toBe('none');
        expect(fake.timers).toHaveLength(0);
    });
});
