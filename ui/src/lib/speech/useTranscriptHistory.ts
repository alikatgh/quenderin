import { useSyncExternalStore } from 'react';
import {
  syncTranscriptTray,
  transcriptHistory,
  type TranscriptHistorySnapshot,
} from './transcriptHistory.js';

/** Record a finished dictation and mirror the newest text to the Electron tray. */
export function recordTranscript(text: string): TranscriptHistorySnapshot {
  const snapshot = transcriptHistory.record(text);
  syncTranscriptTray(snapshot);
  return snapshot;
}

export function setTranscriptHistoryEnabled(enabled: boolean): TranscriptHistorySnapshot {
  const snapshot = transcriptHistory.setEnabled(enabled);
  syncTranscriptTray(snapshot);
  return snapshot;
}

export function clearTranscriptHistory(): TranscriptHistorySnapshot {
  const snapshot = transcriptHistory.clear();
  syncTranscriptTray(snapshot);
  return snapshot;
}

export function useTranscriptHistory(): TranscriptHistorySnapshot {
  return useSyncExternalStore(
    transcriptHistory.subscribe,
    transcriptHistory.getSnapshot,
    transcriptHistory.getSnapshot
  );
}
