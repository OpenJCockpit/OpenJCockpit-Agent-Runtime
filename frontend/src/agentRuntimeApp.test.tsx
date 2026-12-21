import { fireEvent, renderHook, screen, waitFor, within } from '@testing-library/react';
import { axe } from 'vitest-axe';
import { describe, expect, it } from 'vitest';
import { HUB_CONTRACT_VERSION, isAppDefinition } from '@openjcockpit/hub-contract';
import { app, contractVersion } from './app-entry';
import { agentMarkdown, DEFINITION_KINDS, isSlug, splitMarkdown, template } from './sections';
import { dashboard, definition, fakeRuntime, renderApp, resource } from './testUtils';
import { useShowToast } from './ToastContext';

describe('the remote', () => {
  it('exposes a valid app that the dashboard mounts but does not list', async () => {
    expect(isAppDefinition(app)).toBe(true);
    expect(app.showInNav).toBe(false);
    expect(contractVersion).toBe(HUB_CONTRACT_VERSION);
    await expect(app.loadRoutes()).resolves.toHaveLength(1);
  });
});

describe('toasts', () => {
  it('are dropped outside the shell', () => {
    const { result } = renderHook(() => useShowToast());
    expect(result.current('saved')).toBeUndefined();
  });
});

describe('kinds', () => {
  it('accepts the ids the runtime accepts', () => {
    expect(['a', 'qa-engineer', 'a1'].every(isSlug)).toBe(true);
    expect(['', 'A', 'a--b', '-a', '_new', 'a/b', 'x'.repeat(65)].some(isSlug)).toBe(false);
  });

  it('starts every file with its name in the frontmatter', () => {
    for (const kind of DEFINITION_KINDS) {
      expect(template(kind, 'abc')).toMatch(/^---\n[^#]*abc[^#]*---\n#/);
    }
    expect(template('agents', '')).toContain('id: my-file');
  });

  it('quotes names and separates the text from the settings', () => {
    const file = agentMarkdown('a', 'A: "b"', 'x', '# Role\n---\n');
    expect(file).toContain('name: "A: \\"b\\""');
    expect(splitMarkdown(file).body).toBe('# Role\n---\n');
    expect(splitMarkdown('just text')).toEqual({ settings: '', body: 'just text' });
  });
});

describe('overview and shell', () => {
  it('shows how the runtime is doing', async () => {
    const runtime = fakeRuntime([definition('agents', 'qa'), definition('agents', 'dev')], {
      resources: [
        resource('llm-providers', 'openai', {}, { metadata: { displayName: 'OpenAI prod' } }),
        resource('llm-providers', 'local'),
        resource('llm-providers', 'down'),
        resource('llm-providers', 'silent'),
      ],
      answers: {
        'GET dashboard': dashboard({
          executions: { COMPLETED: 41, FAILED: 7, RUNNING: 5 },
          pendingApprovals: 6,
          activeAgents: [{ agentId: 'triage', version: '4', description: 'Sorts', a2a: true }],
          providers: {
            openai: { ok: true, models: [], error: null, checkedAt: '' },
            silent: { ok: false, models: [], error: null, checkedAt: '' },
            down: { ok: false, models: [], error: 'HTTP 401', checkedAt: '' },
          },
        }),
      },
    });
    const { container } = renderApp();

    expect(await screen.findByRole('heading', { level: 1, name: 'Runtime one' })).toBeVisible();
    for (const count of ['41', '7', '5', '6']) expect(await screen.findByText(count)).toBeVisible();
    expect(screen.getByText('Active: 4')).toBeVisible();
    expect(await screen.findByRole('link', { name: 'OpenAI prod' })).toBeVisible();
    expect(screen.getByText('Reachable')).toBeVisible();
    expect(screen.getByText('Not tested')).toBeVisible();
    expect(screen.getByTitle('HTTP 401')).toHaveTextContent('Not reachable');
    expect(runtime.requests).toContain('GET /api/agent-runtimes/main/management/info');
    expect((await axe(container)).violations).toEqual([]);

    fireEvent.click(
      within(screen.getByRole('navigation', { name: 'Runtime pages' })).getByRole('link', {
        name: 'Agents',
      }),
    );
    expect(await screen.findByRole('link', { name: 'Name of qa' })).toBeVisible();
    expect(screen.getByRole('navigation', { name: 'Agents' })).toBeVisible();
    fireEvent.click(screen.getByRole('link', { name: 'All runtimes' }));
    expect(await screen.findByTestId('all-runtimes')).toBeInTheDocument();
  });

  it('says what to do on an empty runtime', async () => {
    fakeRuntime();
    renderApp();
    expect(await screen.findByText('No agent is published yet')).toBeVisible();
    expect(await screen.findByText('No LLM provider yet')).toBeVisible();
  });

  it.each([
    ['nl', 'Alle runtimes'],
    ['de', 'Alle Runtimes'],
    ['es', 'Todos los runtimes'],
  ] as const)('speaks %s', async (locale, text) => {
    fakeRuntime();
    renderApp(undefined, { locale });
    expect(await screen.findByRole('link', { name: text })).toBeVisible();
  });

  it('goes back to the list of runtimes', async () => {
    fakeRuntime();
    renderApp();
    fireEvent.click(await screen.findByRole('button', { name: 'Back' }));
    expect(await screen.findByTestId('all-runtimes')).toBeInTheDocument();
  });

  it('talks to its own host when opened on the runtime itself', async () => {
    const runtime = fakeRuntime([definition('skills', 'lookup')]);
    const { router } = renderApp('/skills');
    fireEvent.click(await screen.findByRole('link', { name: 'Name of lookup' }));
    expect(await screen.findByLabelText(/Markdown/)).toHaveValue('content of lookup');
    expect(router.state.location.pathname).toBe('/skills/lookup');
    expect(runtime.requests).toContain('GET /api/management/definitions/skills/lookup');
    expect(screen.queryByRole('link', { name: 'All runtimes' })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Back' }));
    await waitFor(() => expect(router.state.location.pathname).toBe('/'));
  });

  it('says when the runtime is down and recovers', async () => {
    const runtime = fakeRuntime([], { reachable: false });
    renderApp();
    expect(await screen.findAllByText('This runtime is not reachable')).not.toHaveLength(0);
    expect(screen.getByRole('heading', { level: 1, name: 'main' })).toBeVisible();
    runtime.reachable = true;
    screen.getAllByRole('button', { name: 'Try again' }).forEach((retry) => fireEvent.click(retry));
    expect(await screen.findByRole('heading', { level: 1, name: 'Runtime one' })).toBeVisible();
  });

  it('has a title when nothing is known about the runtime', async () => {
    fakeRuntime([], { reachable: false });
    renderApp('/');
    expect(await screen.findByRole('heading', { level: 1, name: 'Agent runtime' })).toBeVisible();
  });
});
