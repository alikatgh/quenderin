import { useEffect, useId, useRef } from 'react';
import { Loader2, Mic } from 'lucide-react';
import {
    PUSH_TO_TALK_SHORTCUT_LABEL,
    WARN_RECORDING_MS,
    formatElapsed,
    remainingSeconds,
    usePushToTalk,
} from '../lib/speech/useMicrophone.js';

type Props = Parameters<typeof usePushToTalk>[0];

export function VoiceInputButton(props: Props) {
    const { state, busy, requesting, press, release, toggle, cancel, cancelGesture, handsFree } = usePushToTalk(props);
    const keyHeld = useRef(false);
    const keyboardToggle = useRef(false);
    const pointer = useRef<number | null>(null);
    const statusId = useId();

    useEffect(() => {
        if (props.disabled) return;
        const keydown = (event: KeyboardEvent) => {
            if (event.key === 'Escape') {
                keyHeld.current = false;
                cancel();
            }
            if (event.code !== 'KeyM' || !event.shiftKey || !(event.ctrlKey || event.metaKey)
                || event.altKey || event.isComposing || event.defaultPrevented) return;
            event.preventDefault();
            if (!event.repeat && !keyHeld.current) {
                keyHeld.current = true;
                press();
            }
        };
        const keyup = (event: KeyboardEvent) => {
            if (!keyHeld.current || (event.code !== 'KeyM' && !['Shift', 'Control', 'Meta'].includes(event.key))) return;
            keyHeld.current = false;
            release();
        };
        const interrupt = () => { keyHeld.current = false; pointer.current = null; cancel(); };
        const visibility = () => { if (document.hidden) interrupt(); };
        window.addEventListener('keydown', keydown);
        window.addEventListener('keyup', keyup);
        window.addEventListener('blur', interrupt);
        document.addEventListener('visibilitychange', visibility);
        return () => {
            window.removeEventListener('keydown', keydown);
            window.removeEventListener('keyup', keyup);
            window.removeEventListener('blur', interrupt);
            document.removeEventListener('visibilitychange', visibility);
            keyHeld.current = false;
        };
    }, [props.disabled, press, release, cancel]);

    const label = `Hold to talk, or tap to keep recording (${PUSH_TO_TALK_SHORTCUT_LABEL})`;
    const elapsed = formatElapsed(state.elapsedSeconds);
    const nearLimit = state.recording && state.elapsedSeconds * 1000 >= WARN_RECORDING_MS;
    const hint = state.error ?? (busy ? 'Transcribing on this computer…'
        : state.recording ? (nearLimit
            ? 'Almost at the 2-minute limit — stop to transcribe.'
            : handsFree ? 'Recording… tap the mic to stop.'
            : 'Recording… release to transcribe.')
        : requesting ? 'Allow microphone access, then hold to talk.'
        : state.permission === 'unsupported' ? 'Microphone recording is unavailable in this browser.'
        : state.permission === 'prompt' ? 'Hold to talk, or tap to keep recording. Quenderin will ask for microphone access.'
        : 'Hold to talk, or tap once to record hands-free.');
    const showStatus = state.error || busy || state.recording || requesting || state.permission === 'unsupported';
    const abandonPointer = (event: React.PointerEvent<HTMLButtonElement>) => {
        if (pointer.current !== event.pointerId) return;
        pointer.current = null;
        cancelGesture();
    };

    return (
        <>
            <button type="button" aria-label={label} title={label}
                aria-keyshortcuts="Control+Shift+M Meta+Shift+M" aria-describedby={statusId}
                aria-pressed={state.recording} aria-busy={busy} disabled={props.disabled || busy || state.permission === 'unsupported'}
                onPointerDown={event => {
                    if (event.button !== 0 || pointer.current !== null) return;
                    pointer.current = event.pointerId;
                    event.currentTarget.setPointerCapture?.(event.pointerId);
                    press();
                }}
                onPointerUp={event => {
                    if (pointer.current !== event.pointerId) return;
                    pointer.current = null;
                    release();
                }}
                onPointerCancel={abandonPointer}
                onLostPointerCapture={abandonPointer}
                onKeyDown={event => {
                    if (event.key !== ' ' && event.key !== 'Enter') return;
                    event.preventDefault();
                    if (event.repeat) return;
                    // Native activation also fires a detail-0 click; keep this from toggling twice.
                    keyboardToggle.current = true;
                    toggle();
                }}
                onKeyUp={event => {
                    if (event.key !== ' ' && event.key !== 'Enter') return;
                    // The browser's synthesized click (if any) runs before this timer.
                    window.setTimeout(() => { keyboardToggle.current = false; }, 0);
                }}
                onBlur={() => { if (pointer.current === null && !keyHeld.current && !handsFree && !requesting) cancelGesture(); }}
                onClick={event => {
                    // Native Enter/Space activate the button with detail 0, as does VoiceOver or a
                    // screen reader. Those are toggles; pointer clicks (detail 1) are handled by the
                    // press/release pair above so a held click stays push-to-talk.
                    if (event.detail !== 0) return;
                    if (keyboardToggle.current) {
                        keyboardToggle.current = false;
                        return;
                    }
                    toggle();
                }}
                className={`touch-none rounded-lg p-2 focus-visible:outline focus-visible:outline-2 focus-visible:outline-qteal-500 disabled:opacity-50 ${state.recording ? 'bg-red-600 text-white' : 'text-zinc-600 hover:bg-zinc-100 dark:text-zinc-300 dark:hover:bg-zinc-800'}`}>
                {busy ? <Loader2 aria-hidden="true" className="size-[18px] motion-safe:animate-spin" />
                    : <Mic aria-hidden="true" className="size-[18px]" />}
            </button>
            <span id={statusId} role={state.error ? 'alert' : 'status'}
                className={showStatus
                    ? 'pointer-events-none absolute bottom-full end-0 z-10 mb-3 w-max max-w-[min(22rem,75vw)] rounded-lg border border-zinc-200 bg-white px-3 py-2 text-xs text-zinc-800 shadow-sm dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-100'
                    : 'sr-only'}>
                {state.recording && <span aria-hidden="true"
                    className="me-1.5 inline-block font-mono font-semibold tabular-nums text-red-600 dark:text-red-400">
                    {elapsed}{nearLimit ? ` · ${remainingSeconds(state.elapsedSeconds)}s left` : ''}
                </span>}
                {hint}
            </span>
        </>
    );
}
