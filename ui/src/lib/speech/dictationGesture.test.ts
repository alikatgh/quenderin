import { describe, expect, it } from 'vitest';
import { DictationGesture, HOLD_THRESHOLD_MS } from './dictationGesture.js';

describe('hybrid dictation gesture', () => {
    it('keeps recording after a quick tap and stops on the next press', () => {
        const gesture = new DictationGesture();
        expect(gesture.press(1_000)).toBe('start');
        expect(gesture.state).toBe('armed');
        expect(gesture.release(1_000 + HOLD_THRESHOLD_MS - 1)).toBe('keep');
        expect(gesture.state).toBe('toggled');
        expect(gesture.recording).toBe(true);
        expect(gesture.handsFree).toBe(true);

        expect(gesture.press(5_000)).toBe('stop');
        expect(gesture.state).toBe('idle');
        expect(gesture.recording).toBe(false);
    });

    it('stops on release once the hold threshold is reached (push-to-talk)', () => {
        const gesture = new DictationGesture();
        expect(gesture.press(2_000)).toBe('start');
        expect(gesture.release(2_000 + HOLD_THRESHOLD_MS)).toBe('stop');
        expect(gesture.state).toBe('idle');
    });

    it('uses a configurable threshold', () => {
        const gesture = new DictationGesture(80);
        gesture.press(0);
        expect(gesture.release(79)).toBe('keep');
        gesture.reset();
        gesture.press(0);
        expect(gesture.release(80)).toBe('stop');
    });

    it('keeps a recording that started after the quick release', () => {
        // getUserMedia can resolve after the pointer is already up.
        const gesture = new DictationGesture();
        gesture.press(0);
        expect(gesture.release(40)).toBe('keep');
        expect(gesture.recording).toBe(true);
    });

    it('cancels a recording that was released past the threshold before capture started', () => {
        const gesture = new DictationGesture();
        gesture.press(0);
        expect(gesture.release(500)).toBe('stop');
        expect(gesture.recording).toBe(false);
    });

    it('treats assistive activation as a toggle regardless of hold time', () => {
        const gesture = new DictationGesture();
        expect(gesture.toggle()).toBe('start');
        expect(gesture.state).toBe('toggled');
        expect(gesture.toggle()).toBe('stop');
        expect(gesture.state).toBe('idle');
    });

    it('continues in tap-to-stop mode after a deferred permission prompt', () => {
        const gesture = new DictationGesture();
        gesture.press(0);
        expect(gesture.permissionDeferred()).toBe('keep');
        expect(gesture.state).toBe('toggled');
        expect(gesture.release(10)).toBe('none');
        expect(gesture.recording).toBe(true);
        expect(gesture.toggle()).toBe('stop');
    });

    it('cancel resets an armed or toggled gesture and is idempotent', () => {
        const gesture = new DictationGesture();
        gesture.press(0);
        expect(gesture.cancel()).toBe('cancel');
        expect(gesture.state).toBe('idle');
        expect(gesture.cancel()).toBe('cancel');
        gesture.toggle();
        expect(gesture.cancel()).toBe('cancel');
        expect(gesture.recording).toBe(false);
    });

    it('ignores a release without a press and repeated presses while armed', () => {
        const gesture = new DictationGesture();
        expect(gesture.release(10)).toBe('none');
        expect(gesture.press(0)).toBe('start');
        expect(gesture.press(20)).toBe('none');
        expect(gesture.state).toBe('armed');
    });

    it('rejects an invalid threshold', () => {
        expect(() => new DictationGesture(Number.NaN)).toThrow();
        expect(() => new DictationGesture(-1)).toThrow();
    });
});
