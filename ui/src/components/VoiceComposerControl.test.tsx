import { act, cleanup, fireEvent, render, renderHook, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { appendTranscript, VoiceComposerControl } from './VoiceComposerControl.js';
import { MAX_RECORDING_MS, formatElapsed, remainingSeconds, usePushToTalk } from '../lib/speech/useMicrophone.js';

vi.mock('../lib/speech/wav.js', () => ({
    blobToWav16k: async (blob: Blob) => blob,
}));

afterEach(() => {
    cleanup();
    vi.unstubAllGlobals();
    vi.useRealTimers();
});

describe('voice composer control', () => {
    it('appends a transcript without clobbering the draft', () => {
        expect(appendTranscript('', 'hello')).toBe('hello');
        expect(appendTranscript('  ', ' hello ')).toBe('hello');
        expect(appendTranscript('Draft', 'hello')).toBe('Draft hello');
        expect(appendTranscript('Draft\n', 'hello')).toBe('Draft hello');
        expect(appendTranscript('Draft', '   ')).toBe('Draft');
        expect(appendTranscript('Line one\nLine two', 'three')).toBe('Line one\nLine two three');
    });

    it('shows a labeled setup control instead of a bare mic when no model is ready', () => {
        const onSettings = vi.fn();
        render(<VoiceComposerControl voice={{ onSettings }} onTranscript={vi.fn()} />);
        const button = screen.getByRole('button', { name: 'Set up voice dictation in Settings' });
        expect(screen.getByText('Set up voice')).toBeTruthy();
        fireEvent.click(button);
        expect(onSettings).toHaveBeenCalledTimes(1);
    });

    it('renders nothing when voice is not configured for this surface', () => {
        const { container } = render(<VoiceComposerControl onTranscript={vi.fn()} />);
        expect(container.firstChild).toBeNull();
    });
});

function recordingFixture() {
    let endRecording: () => void = () => { throw new Error('Recorder did not start'); };
    class FixtureRecorder extends EventTarget {
        state = 'inactive';
        mimeType = 'audio/webm';

        start() {
            this.state = 'recording';
            endRecording = () => this.stop();
        }

        stop() {
            this.state = 'inactive';
            void Promise.resolve().then(() => {
                this.dispatchEvent(Object.assign(new Event('dataavailable'), { data: new Blob(['fixture']) }));
                this.dispatchEvent(new Event('stop'));
            });
        }
    }
    const stopTrack = vi.fn();
    vi.stubGlobal('navigator', { mediaDevices: { getUserMedia: async () => ({
        getTracks: () => [{ stop: stopTrack }],
    }) } });
    vi.stubGlobal('AudioContext', class {});
    vi.stubGlobal('MediaRecorder', FixtureRecorder);
    vi.useFakeTimers();
    const onTranscript = vi.fn();
    const transcribe = vi.fn(async () => ({ text: 'dictated words', autoSend: false }));
    const { result } = renderHook(() => usePushToTalk({ onTranscript, transcribe }));
    return { result, endRecording: () => endRecording(), onTranscript, transcribe, stopTrack };
}

describe('recording completion', () => {
    it('stops the mic and delivers one transcript at the two-minute cap', async () => {
        const { result, onTranscript, transcribe, stopTrack } = recordingFixture();
        await act(async () => { await result.current.start(); });
        expect(result.current.state.recording).toBe(true);
        await act(async () => { await vi.advanceTimersByTimeAsync(MAX_RECORDING_MS - 1); });
        expect(transcribe).not.toHaveBeenCalled();
        await act(async () => {
            vi.advanceTimersByTime(1);
            // Losing pointer capture after the auto-stop must not abort the pending result.
            result.current.cancelGesture();
        });
        expect(stopTrack).toHaveBeenCalledTimes(1);
        expect(transcribe).toHaveBeenCalledTimes(1);
        expect(onTranscript).toHaveBeenCalledWith({ text: 'dictated words', autoSend: false });
    });

    it('keeps the pending transcript when the recorder stops just before the gesture is released', async () => {
        const { result, endRecording, onTranscript, transcribe, stopTrack } = recordingFixture();
        await act(async () => { await result.current.start(); });
        await act(async () => {
            endRecording();
            result.current.stop();
        });
        expect(stopTrack).toHaveBeenCalledTimes(1);
        expect(transcribe).toHaveBeenCalledTimes(1);
        expect(onTranscript).toHaveBeenCalledTimes(1);
        expect(result.current.state.recording).toBe(false);
    });
});

describe('recording clock', () => {
    it('formats elapsed seconds as m:ss', () => {
        expect(formatElapsed(0)).toBe('0:00');
        expect(formatElapsed(7)).toBe('0:07');
        expect(formatElapsed(65)).toBe('1:05');
        expect(formatElapsed(-3)).toBe('0:00');
    });

    it('counts down the last ten seconds of the two-minute cap', () => {
        expect(MAX_RECORDING_MS).toBe(120_000);
        expect(remainingSeconds(0)).toBe(120);
        expect(remainingSeconds(110)).toBe(10);
        expect(remainingSeconds(119)).toBe(1);
        expect(remainingSeconds(120)).toBe(0);
        expect(remainingSeconds(125)).toBe(0);
    });
});
