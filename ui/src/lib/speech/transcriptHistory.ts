/**
 * Small, local transcript history shared by the composer and Settings → Voice.
 *
 * Newest first, capped at 20 entries (Handy's default history limit). Persistence is
 * injected so the store can be tested without a browser and so the Electron main
 * process can receive the newest transcript for its tray menu.
 */
export const TRANSCRIPT_HISTORY_LIMIT = 20;
export const TRANSCRIPT_HISTORY_KEY = 'quenderin.voice.history.v1';

export interface TranscriptEntry {
    readonly text: string;
    readonly createdAt: number;
}

export interface TranscriptHistorySnapshot {
    readonly enabled: boolean;
    readonly entries: readonly TranscriptEntry[];
}

export interface TranscriptHistoryStorage {
    read(): string | null;
    write(value: string): void;
}

type Listener = () => void;

const empty = (): TranscriptHistorySnapshot => ({ enabled: true, entries: [] });

function decode(raw: string | null, limit: number): TranscriptHistorySnapshot {
    if (!raw) return empty();
    try {
        const value = JSON.parse(raw) as { enabled?: unknown; entries?: unknown };
        const enabled = typeof value.enabled === 'boolean' ? value.enabled : true;
        const entries = Array.isArray(value.entries)
            ? value.entries.flatMap(entry => {
                if (!entry || typeof entry !== 'object') return [];
                const item = entry as { text?: unknown; createdAt?: unknown };
                if (typeof item.text !== 'string') return [];
                const text = item.text.trim();
                if (!text) return [];
                return [{ text, createdAt: typeof item.createdAt === 'number' && Number.isFinite(item.createdAt) ? item.createdAt : 0 }];
            }).slice(0, Math.max(0, limit))
            : [];
        return { enabled, entries };
    } catch {
        return empty();
    }
}

export class TranscriptHistoryStore {
    private snapshot: TranscriptHistorySnapshot;
    private readonly listeners = new Set<Listener>();

    constructor(
        private readonly storage: TranscriptHistoryStorage,
        private readonly limit: number = TRANSCRIPT_HISTORY_LIMIT,
        private readonly now: () => number = () => Date.now(),
    ) {
        this.snapshot = decode(storage.read(), limit);
    }

    getSnapshot = (): TranscriptHistorySnapshot => this.snapshot;

    subscribe = (listener: Listener): (() => void) => {
        this.listeners.add(listener);
        return () => { this.listeners.delete(listener); };
    };

    get last(): TranscriptEntry | null {
        return this.snapshot.entries[0] ?? null;
    }

    get lastText(): string | null {
        return this.snapshot.entries[0]?.text ?? null;
    }

    /** Records a non-empty transcript. History turned off keeps the existing list untouched. */
    record(transcript: string): TranscriptHistorySnapshot {
        const text = transcript.trim();
        if (!text || !this.snapshot.enabled || this.limit < 1) return this.snapshot;
        const createdAt = this.now();
        // Repeating a phrase moves it to the top instead of filling the cap with duplicates.
        const entries = [
            { text, createdAt },
            ...this.snapshot.entries.filter(entry => entry.text !== text),
        ].slice(0, this.limit);
        return this.publish({ enabled: true, entries });
    }

    setEnabled(enabled: boolean): TranscriptHistorySnapshot {
        if (enabled === this.snapshot.enabled) return this.snapshot;
        return this.publish({ ...this.snapshot, enabled });
    }

    clear(): TranscriptHistorySnapshot {
        return this.publish({ ...this.snapshot, entries: [] });
    }

    private publish(next: TranscriptHistorySnapshot): TranscriptHistorySnapshot {
        this.snapshot = next;
        try { this.storage.write(JSON.stringify(next)); } catch { /* private mode / quota */ }
        for (const listener of this.listeners) {
            try { listener(); } catch { /* one bad subscriber cannot break the others */ }
        }
        return next;
    }
}

export function browserTranscriptStorage(): TranscriptHistoryStorage {
    if (typeof window === 'undefined') return { read: () => null, write: () => {} };
    try {
        const probe = window.localStorage;
        return {
            read: () => probe.getItem(TRANSCRIPT_HISTORY_KEY),
            write: value => probe.setItem(TRANSCRIPT_HISTORY_KEY, value),
        };
    } catch {
        return { read: () => null, write: () => {} };
    }
}

export const transcriptHistory = new TranscriptHistoryStore(browserTranscriptStorage());

type VoiceHistoryBridge = {
    setLastTranscript?(text: string): void;
    setHistoryEnabled?(enabled: boolean): void;
};

function bridge(): VoiceHistoryBridge | undefined {
    return typeof window === 'undefined'
        ? undefined
        : (window as Window & { quenderinVoice?: VoiceHistoryBridge }).quenderinVoice;
}

/** The newest transcript also drives the Electron tray item; browsers ignore this. */
export function syncTranscriptTray(snapshot: TranscriptHistorySnapshot = transcriptHistory.getSnapshot()): void {
    try {
        bridge()?.setHistoryEnabled?.(snapshot.enabled);
        bridge()?.setLastTranscript?.(snapshot.enabled ? (snapshot.entries[0]?.text ?? '') : '');
    } catch { /* the tray is optional outside Electron */ }
}
