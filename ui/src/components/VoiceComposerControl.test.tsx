import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { appendTranscript, VoiceComposerControl } from './VoiceComposerControl.js';
import { MAX_RECORDING_MS, formatElapsed, remainingSeconds } from '../lib/speech/useMicrophone.js';

afterEach(cleanup);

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
