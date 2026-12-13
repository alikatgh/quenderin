import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest';
import { cleanup, render, screen, fireEvent, waitFor } from '@testing-library/react';
import axe from 'axe-core';
import { RetryState } from '../src/components/RetryState.js';
import { ModelManagerSection } from '../src/components/settings/ModelManagerSection.js';
import { NotesSection } from '../src/components/settings/NotesSection.js';
import { MemorySection } from '../src/components/settings/MemorySection.js';
import { Sidebar } from '../src/components/Sidebar.js';
import { ImageGenerationArea } from '../src/components/ImageGenerationArea.js';
import { VisionArea } from '../src/components/VisionArea.js';

/**
 * r11 (last open item): automated a11y — axe-core over the rendered components, in CI.
 * jsdom has no layout engine, so the color-contrast rule is disabled here (it needs real
 * pixels; contrast stays covered by the manual spot-checks recorded in the r11 report).
 * Everything else axe checks — roles, names, aria wiring, button semantics — runs for real.
 */
async function expectNoAxeViolations(container: HTMLElement) {
  const results = await axe.run(container, {
    rules: { 'color-contrast': { enabled: false } },
  });
  const summary = results.violations
    .map((v) => `${v.id}: ${v.help} (${v.nodes.length} nodes)`)
    .join('\n');
  expect(results.violations, summary).toEqual([]);
}

function mockFetchJson(routes: Record<string, unknown>) {
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      const hit = Object.entries(routes).find(([path]) => url.includes(path));
      if (!hit) return new Response('{}', { status: 404 });
      return new Response(JSON.stringify(hit[1]), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    })
  );
}

// Vitest globals are disabled, so Testing Library cannot register auto-cleanup.
afterEach(cleanup);

beforeEach(() => {
  vi.unstubAllGlobals();
  // The renderer reads ?token= once and caches; a bare jsdom URL means no token — apiFetch
  // then sends no header, which is fine against the mocked fetch.
});

describe('a11y: RetryState', () => {
  it('renders an alert with an accessible Retry button, no axe violations', async () => {
    const { container } = render(
      <RetryState
        message="Couldn't load the model catalog"
        hint="Is the backend running?"
        onRetry={() => {}}
      />
    );
    expect(screen.getByRole('alert')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Retry' })).toBeTruthy();
    await expectNoAxeViolations(container);
  });
});

describe('a11y: ModelManagerSection', () => {
  it('catalog list renders with labeled action buttons, no axe violations', async () => {
    mockFetchJson({
      '/api/models/catalog': {
        activeModelId: 'small-1b',
        catalog: [
          {
            id: 'small-1b',
            label: 'Small 1B',
            ramGb: 1.5,
            sizeLabel: '0.8 GB download',
            paramsBillions: 1,
            quantization: 'Q4_K_M',
            isDownloaded: true,
            fileSizeBytes: 8e8,
          },
          {
            id: 'big-8b',
            label: 'Big 8B',
            ramGb: 6.75,
            sizeLabel: '4.7 GB download',
            paramsBillions: 8,
            quantization: 'Q4_K_M',
            isDownloaded: false,
            fileSizeBytes: 0,
          },
        ],
      },
    });
    const { container } = render(<ModelManagerSection />);
    await waitFor(() => expect(screen.getByText('Small 1B')).toBeTruthy());
    expect(screen.getByRole('button', { name: /Download/ })).toBeTruthy(); // not-downloaded row
    expect(screen.getByRole('button', { name: /Delete/ })).toBeTruthy(); // downloaded (active) row
    expect(screen.getByText('Active')).toBeTruthy(); // active badge on the pinned model
    await expectNoAxeViolations(container);
  });

  it('fetch failure renders the RetryState alert, no axe violations', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => {
        throw new Error('down');
      })
    );
    const { container } = render(<ModelManagerSection />);
    await waitFor(() => expect(screen.getByRole('alert')).toBeTruthy());
    await expectNoAxeViolations(container);
  });

  it('explains an unsupported runtime and disables download/use while keeping delete available', async () => {
    const runtimeMessage = 'Install the pinned Prism llama.cpp runtime to use this model.';
    mockFetchJson({
      '/api/models/catalog': {
        activeModelId: 'standard',
        catalog: [
          {
            id: 'bonsai-new',
            label: 'Bonsai download',
            ramGb: 7,
            sizeLabel: '5.95 GB download',
            paramsBillions: 27.36,
            quantization: 'PTQ1_0',
            isDownloaded: false,
            fileSizeBytes: 0,
            runtimeCompatible: false,
            runtimeMessage,
          },
          {
            id: 'bonsai-existing',
            label: 'Bonsai installed',
            ramGb: 7,
            sizeLabel: '5.95 GB download',
            paramsBillions: 27.36,
            quantization: 'PTQ1_0',
            isDownloaded: true,
            fileSizeBytes: 5946648928,
            runtimeCompatible: false,
            runtimeMessage,
          },
        ],
      },
    });
    const { container } = render(<ModelManagerSection />);
    await waitFor(() => expect(screen.getByText('Bonsai installed')).toBeTruthy());
    expect((screen.getByRole('button', { name: 'Download' }) as HTMLButtonElement).disabled).toBe(
      true
    );
    expect((screen.getByRole('button', { name: 'Use' }) as HTMLButtonElement).disabled).toBe(true);
    expect((screen.getByRole('button', { name: 'Delete' }) as HTMLButtonElement).disabled).toBe(
      false
    );
    expect(screen.getAllByText(runtimeMessage)).toHaveLength(2);
    expect(screen.queryByText('Ready')).toBeNull();
    await expectNoAxeViolations(container);
  });
});

describe('a11y: NotesSection', () => {
  it('expander has aria-expanded and the opened list passes axe', async () => {
    mockFetchJson({
      '/api/notes': {
        notes: [
          {
            filename: 'a.md',
            title: 'Note A',
            preview: 'body',
            modifiedAt: 1751500000000,
            sizeBytes: 2048,
          },
        ],
      },
    });
    const { container } = render(<NotesSection />);
    const toggle = screen.getByRole('button', { name: /Saved Notes/ });
    expect(toggle.getAttribute('aria-expanded')).toBe('false');
    fireEvent.click(toggle);
    expect(toggle.getAttribute('aria-expanded')).toBe('true');
    await waitFor(() => expect(screen.getByText('Note A')).toBeTruthy());
    await expectNoAxeViolations(container);
  });
});

describe('a11y: MemorySection', () => {
  it('expander + clear-all affordance pass axe', async () => {
    mockFetchJson({
      '/api/memory/trajectories': {
        total: 1,
        trajectories: [
          { goal: 'open settings', actionCount: 3, timestamp: '2026-07-01T00:00:00Z' },
        ],
      },
    });
    const { container } = render(<MemorySection />);
    const toggle = screen.getByRole('button', { name: /Agent Memory/ });
    fireEvent.click(toggle);
    await waitFor(() => expect(screen.getByText('open settings')).toBeTruthy());
    expect(screen.getByRole('button', { name: /Clear All/ })).toBeTruthy();
    await expectNoAxeViolations(container);
  });
});

describe('a11y: Sidebar, Images, and Vision workspaces', () => {
  it('Sidebar navigation, readiness indicator, and recent sessions pass axe', async () => {
    mockFetchJson({
      '/api/sessions': {
        sessions: [
          {
            id: 'sess-1',
            title: 'Summarize release notes',
            createdAt: '2026-11-22T10:00:00Z',
            updatedAt: '2026-11-22T10:05:00Z',
            messageCount: 3,
          },
        ],
      },
    });
    const { container } = render(
      <Sidebar
        isOpen
        wsReady
        logs={[]}
        readinessStage="ready"
        readinessReady
        currentView="general_chat"
        setCurrentView={vi.fn()}
        onNewGoal={vi.fn()}
        onSelectSession={vi.fn()}
        activeModel="qwen3-4b"
        hardwareTier="standard"
      />
    );
    await waitFor(() => expect(screen.getByText('Summarize release notes')).toBeTruthy());
    await expectNoAxeViolations(container);
  });

  it('ImageGenerationArea passes axe', async () => {
    const { container } = render(<ImageGenerationArea />);
    expect(screen.getByLabelText('Scene caption')).toBeTruthy();
    await expectNoAxeViolations(container);
  });

  it('VisionArea passes axe', async () => {
    const api = {
      models: vi.fn(async () => [
        {
          id: 'fixture',
          label: 'Vision fixture',
          minimumMemoryBytes: 8 * 1024 ** 3,
          artifacts: [
            {
              role: 'model' as const,
              filename: 'model.gguf',
              bytes: 4,
              url: 'https://example.invalid/model',
            },
          ],
        },
      ]),
      status: vi.fn(async () => ({ installed: true, availableMemoryBytes: 16 * 1024 ** 3 })),
      chooseImage: vi.fn(async () => null),
      install: vi.fn(async () => {}),
      verify: vi.fn(async () => {}),
      answer: vi.fn(async () => ({ text: 'Fixture', tokens: 2 })),
      chooseGraniteModel: vi.fn(async () => null),
      answerGranite: vi.fn(async () => ({ text: 'Fixture' })),
      cancel: vi.fn(async () => {}),
      onProgress: vi.fn(() => () => {}),
    };
    const { container } = render(<VisionArea active api={api} />);
    await screen.findByText('Vision fixture');
    await expectNoAxeViolations(container);
  });
});
