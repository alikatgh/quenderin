import { useEffect, useRef, useState } from 'react';
import { Mic } from 'lucide-react';
import { Model } from '../../vendor/handy/components/onboarding/screens/Model.js';
import type { SpeechSetup } from '../../lib/speech/useSpeechSetup.js';
import {
  clearTranscriptHistory,
  setTranscriptHistoryEnabled,
  useTranscriptHistory,
} from '../../lib/speech/useTranscriptHistory.js';

export function VoiceSettingsSection({
  speech,
  focusVoice,
}: {
  speech: SpeechSetup;
  focusVoice?: boolean;
}) {
  const heading = useRef<HTMLHeadingElement>(null);
  useEffect(() => {
    if (focusVoice) heading.current?.focus();
  }, [focusVoice]);
  const [error, setError] = useState<string | null>(null);
  const [historyNotice, setHistoryNotice] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const { catalog, downloads, settings } = speech;
  const history = useTranscriptHistory();
  const lastTranscript = history.entries[0]?.text ?? null;

  async function copyLastTranscript() {
    if (!lastTranscript) return;
    setHistoryNotice(null);
    try {
      await navigator.clipboard.writeText(lastTranscript);
      setHistoryNotice('Copied the last transcript.');
    } catch {
      setHistoryNotice('Could not copy. Select the text from the field and copy it.');
    }
  }

  async function toggle(key: 'voiceEnabled' | 'autoSend', value: boolean) {
    setSaving(true);
    setError(null);
    try {
      await speech.updateSettings({ [key]: value });
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'Could not save voice settings.');
    } finally {
      setSaving(false);
    }
  }

  return (
    <section
      aria-labelledby="voice-settings-heading"
      className="space-y-4 rounded-xl border border-zinc-200 p-4 dark:border-zinc-800"
    >
      <div>
        <h2
          id="voice-settings-heading"
          ref={heading}
          tabIndex={-1}
          className="flex items-center gap-2 text-sm font-semibold"
        >
          <Mic aria-hidden="true" className="size-4 text-qteal-600 dark:text-qteal-300" /> Voice
        </h2>
        <p className="mt-1 text-xs text-zinc-600 dark:text-zinc-400">
          Use a local speech model to dictate into chat.
        </p>
      </div>
      {catalog ? (
        <>
          <div className="flex flex-wrap gap-x-6 gap-y-2">
            <label className="flex items-center gap-2 text-sm">
              <input
                type="checkbox"
                checked={settings?.voiceEnabled ?? false}
                disabled={saving || !settings?.modelId}
                onChange={(e) => void toggle('voiceEnabled', e.target.checked)}
                className="accent-qteal-600"
              />{' '}
              Enable voice dictation
            </label>
            <label className="flex items-center gap-2 text-sm">
              <input
                type="checkbox"
                checked={settings?.autoSend ?? false}
                disabled={saving || !settings?.voiceEnabled}
                aria-describedby="voice-autosend-hint"
                onChange={(e) => void toggle('autoSend', e.target.checked)}
                className="accent-qteal-600"
              />{' '}
              Automatically send transcript
            </label>
          </div>
          <p id="voice-autosend-hint" className="text-xs text-zinc-600 dark:text-zinc-400">
            Auto-send applies to General Chat only. Device-agent goals always stay in the draft
            until you run them.
          </p>
          <Model
            catalog={catalog}
            settings={settings}
            downloads={downloads.snapshots}
            onSelect={speech.refreshDownload}
            onUse={(id) => speech.updateSettings({ modelId: id, voiceEnabled: true })}
            onAction={(action, id) =>
              action === 'remove' ? speech.removeModel(id) : downloads.run(action, id)
            }
          />
        </>
      ) : speech.loadError ? (
        <div>
          <p role="alert" className="text-sm text-red-700 dark:text-red-300">
            {speech.loadError}
          </p>
          <button
            type="button"
            className="mt-2 rounded border px-2 py-1 text-sm"
            onClick={() => void speech.load()}
          >
            Retry loading voice models
          </button>
        </div>
      ) : (
        <p role="status" className="text-sm">
          Loading voice models…
        </p>
      )}
      <div className="space-y-2 rounded-lg border border-zinc-200 p-3 dark:border-zinc-800">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h3 className="text-sm font-medium">Recent transcripts</h3>
            <p className="text-xs text-zinc-600 dark:text-zinc-400">
              {history.enabled
                ? `${history.entries.length} kept on this device · newest first · up to 20.`
                : 'History is off. Dictation still works; transcripts are not kept.'}
            </p>
          </div>
          <label className="flex items-center gap-2 text-sm">
            <input
              type="checkbox"
              checked={history.enabled}
              onChange={(event) => {
                setTranscriptHistoryEnabled(event.target.checked);
                setHistoryNotice(event.target.checked ? null : 'History turned off.');
              }}
              className="accent-qteal-600"
            />{' '}
            Keep history
          </label>
        </div>
        {historyNotice && (
          <p role="status" className="text-xs text-zinc-700 dark:text-zinc-300">
            {historyNotice}
          </p>
        )}
        <div className="flex flex-wrap gap-2">
          <button
            type="button"
            disabled={!lastTranscript}
            onClick={() => void copyLastTranscript()}
            className="rounded border border-zinc-300 px-2 py-1 text-sm disabled:opacity-50 dark:border-zinc-700"
          >
            Copy last transcript
          </button>
          <button
            type="button"
            disabled={history.entries.length === 0}
            onClick={() => {
              clearTranscriptHistory();
              setHistoryNotice('Transcript history cleared.');
            }}
            className="rounded border border-zinc-300 px-2 py-1 text-sm disabled:opacity-50 dark:border-zinc-700"
          >
            Clear history
          </button>
        </div>
      </div>
      <div className="space-y-2 rounded-lg border border-zinc-200 p-3 dark:border-zinc-800">
        <h3 className="text-sm font-medium">Speech model memory</h3>
        <p className="text-xs text-zinc-600 dark:text-zinc-400">
          Desktop starts the local speech engine for each recording and releases it when
          transcription finishes, so no speech model stays resident between recordings.
        </p>
        <button
          type="button"
          disabled
          title="Nothing is loaded"
          className="rounded border border-zinc-300 px-2 py-1 text-sm disabled:opacity-50 dark:border-zinc-700"
        >
          Unload model
        </button>
      </div>
      {error && (
        <p role="alert" className="text-sm text-red-700 dark:text-red-300">
          {error}
        </p>
      )}
      <details className="text-xs text-zinc-600 dark:text-zinc-400">
        <summary className="cursor-pointer">Voice credits and licenses</summary>
        <p className="mt-1">
          Handy and @handy-computer/models are MIT-licensed. Copyright (c) 2025 CJ Pais.
        </p>
        <a
          className="mt-1 inline-block underline"
          href="/api/speech/credits"
          download="Quenderin-third-party-notices.txt"
        >
          Read the third-party notices
        </a>
      </details>
    </section>
  );
}
