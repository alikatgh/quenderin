import { describe, expect, it } from 'vitest';
import { TranscriptHistoryStore, TRANSCRIPT_HISTORY_LIMIT, type TranscriptHistoryStorage } from './transcriptHistory.js';

function memoryStorage(initial: string | null = null) {
    let value = initial;
    const storage: TranscriptHistoryStorage & { value: () => string | null } = {
        read: () => value,
        write: next => { value = next; },
        value: () => value,
    };
    return storage;
}

describe('transcript history store', () => {
    it('keeps the newest transcript first', () => {
        let now = 1_000;
        const store = new TranscriptHistoryStore(memoryStorage(), TRANSCRIPT_HISTORY_LIMIT, () => now++);
        store.record('first');
        store.record('second');
        store.record('third');
        expect(store.getSnapshot().entries.map(entry => entry.text)).toEqual(['third', 'second', 'first']);
        expect(store.lastText).toBe('third');
    });

    it('caps the retained list at twenty and lets older entries fall away', () => {
        const store = new TranscriptHistoryStore(memoryStorage());
        for (let index = 0; index < TRANSCRIPT_HISTORY_LIMIT + 5; index += 1) store.record(`entry ${index}`);
        const entries = store.getSnapshot().entries;
        expect(entries).toHaveLength(TRANSCRIPT_HISTORY_LIMIT);
        expect(entries[0].text).toBe(`entry ${TRANSCRIPT_HISTORY_LIMIT + 4}`);
        expect(entries[entries.length - 1].text).toBe('entry 5');
    });

    it('moves a repeated transcript to the top instead of duplicating it', () => {
        const store = new TranscriptHistoryStore(memoryStorage());
        store.record('same words');
        store.record('other');
        store.record('same words');
        expect(store.getSnapshot().entries.map(entry => entry.text)).toEqual(['same words', 'other']);
    });

    it('clear empties the history but leaves the setting on', () => {
        const store = new TranscriptHistoryStore(memoryStorage());
        store.record('hello');
        expect(store.clear().entries).toEqual([]);
        expect(store.getSnapshot().enabled).toBe(true);
        expect(store.lastText).toBeNull();
    });

    it('does not record while history is turned off', () => {
        const store = new TranscriptHistoryStore(memoryStorage());
        store.record('kept');
        store.setEnabled(false);
        store.record('ignored');
        expect(store.getSnapshot().entries.map(entry => entry.text)).toEqual(['kept']);
        store.setEnabled(true);
        store.record('new');
        expect(store.getSnapshot().entries.map(entry => entry.text)).toEqual(['new', 'kept']);
    });

    it('trims empty transcripts and persists the snapshot', () => {
        const storage = memoryStorage();
        const store = new TranscriptHistoryStore(storage, TRANSCRIPT_HISTORY_LIMIT, () => 42);
        store.record('   ');
        store.record('  spoken  ');
        expect(store.getSnapshot().entries).toEqual([{ text: 'spoken', createdAt: 42 }]);
        expect(JSON.parse(storage.value()!)).toMatchObject({
            enabled: true,
            entries: [{ text: 'spoken', createdAt: 42 }],
        });
    });

    it('reloads persisted entries and tolerates a corrupt file', () => {
        const storage = memoryStorage(JSON.stringify({
            enabled: false,
            entries: [
                { text: 'older', createdAt: 2 },
                { text: 'newer', createdAt: 3 },
                { text: '', createdAt: 4 },
            ],
        }));
        const store = new TranscriptHistoryStore(storage);
        expect(store.getSnapshot().enabled).toBe(false);
        expect(store.getSnapshot().entries.map(entry => entry.text)).toEqual(['older', 'newer']);

        const corrupt = new TranscriptHistoryStore(memoryStorage('{not json'));
        expect(corrupt.getSnapshot()).toEqual({ enabled: true, entries: [] });
    });

    it('notifies subscribers and stops after unsubscribe', () => {
        const store = new TranscriptHistoryStore(memoryStorage());
        let calls = 0;
        const unsubscribe = store.subscribe(() => { calls += 1; });
        store.record('one');
        expect(calls).toBe(1);
        unsubscribe();
        store.record('two');
        expect(calls).toBe(1);
    });
});
