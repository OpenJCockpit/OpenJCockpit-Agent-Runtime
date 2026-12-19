import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { axe } from 'vitest-axe';
import { describe, expect, it } from 'vitest';
import type { Change } from './testUtils';
import { dashboard, definition, fakeRuntime, renderApp, resource, settings } from './testUtils';
import type { Execution, Problem, Version, VersionStatus } from './types';

const AGENTS = '/runtime-management/main/agent-bindings';
const button = (name: string | RegExp) => screen.getByRole('button', { name });
const type = (label: RegExp, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
async function choose(label: RegExp, option: string | RegExp) {
  fireEvent.click(await screen.findByRole('combobox', { name: label }));
  fireEvent.click(await screen.findByRole('option', { name: option }));
}
const openTab = (name: string) =>
  fireEvent.click(
    within(screen.getByRole('navigation', { name: 'Agent pages' })).getByRole('link', { name }),
  );

const binding = resource(
  'agent-bindings',
  'triage',
  { agentRef: 'triage', modelProfileRef: 'fast' },
  { metadata: { displayName: 'Triage', tenants: ['local', 'acme'] } },
);
const version = (
  number: number,
  status: VersionStatus,
  change: Partial<Version> = {},
): Version => ({
  agentId: 'triage',
  version: number,
  status,
  contentHash: 'abc',
  note: null,
  createdBy: 'ann',
  createdAt: '2026-12-01T10:00:00Z',
  activatedAt: null,
  ...change,
});
const execution = (change: Partial<Execution> = {}): Execution => ({
  id: 'run-1',
  traceId: 'trace-1',
  tenantId: 'local',
  agentId: 'triage',
  agentVersion: '2',
  principal: 'ann',
  status: 'COMPLETED',
  model: 'gpt-x',
  modelCalls: 2,
  toolCalls: 1,
  inputTokens: 1200,
  outputTokens: 30,
  input: 'What is this?',
  output: 'A bug.',
  error: null,
  startedAt: '2026-12-01T10:00:00Z',
  finishedAt: '2026-12-01T10:00:05Z',
  ...change,
});

describe('new agent', () => {
  it('creates the agent file and the binding without anyone editing a file', async () => {
    const runtime = fakeRuntime([], {
      resources: [resource('model-profiles', 'fast', {}, { metadata: { displayName: 'Fast' } })],
      answers: { 'GET agents/triage/versions': [] },
    });
    const { router, container } = renderApp('/runtime-management/main/agents');
    fireEvent.click(await screen.findByRole('link', { name: 'New agent' }));
    fireEvent.change(await screen.findByLabelText(/^Name/), { target: { value: 'triage' } });
    type(/Display name/, 'Triage');
    type(/Description/, 'Sorts issues');
    type(/Instructions and goals/, '# Role\nYou sort issues.');
    type(/Tenants/, 'local\nacme');
    expect(button('Create')).toBeDisabled();
    await choose(/Model profile/, 'Fast');
    expect((await axe(container)).violations).toEqual([]);

    // the second step fails; trying again must not create the file twice
    const refuse = runtime.answers;
    refuse['POST resources/agent-bindings'] = undefined;
    const fetchNow = globalThis.fetch;
    globalThis.fetch = (url, init) =>
      String(url).endsWith('resources/agent-bindings') && init?.method === 'POST'
        ? Promise.resolve(
            new Response(JSON.stringify({ code: 'RESOURCE_INVALID', message: 'no' }), {
              status: 400,
            }),
          )
        : fetchNow(url, init);
    fireEvent.click(button('Create'));
    expect(await screen.findByText('Not valid: no')).toBeVisible();
    expect(runtime.files[0]?.content).toContain('You sort issues.');
    globalThis.fetch = fetchNow;
    delete refuse['POST resources/agent-bindings'];

    fireEvent.click(button('Create'));
    expect(await screen.findByText('triage created.')).toBeVisible();
    expect(router.state.location.pathname).toBe(`${AGENTS}/triage/general`);
    expect(runtime.files).toHaveLength(1);
    expect(runtime.bodies['POST resources/agent-bindings']).toMatchObject({
      metadata: { name: 'triage', displayName: 'Triage', tenants: ['local', 'acme'] },
      spec: { agentRef: 'triage', modelProfileRef: 'fast' },
    });
  });

  it('can use an existing file, and points to what is missing', async () => {
    fakeRuntime([definition('agents', 'qa', { name: null })]);
    renderApp(`${AGENTS}/_new`);
    expect(await screen.findByRole('link', { name: 'Add model profile' })).toBeVisible();
    await choose(/Agent file/, 'qa');
    expect(screen.queryByLabelText(/Instructions and goals/)).not.toBeInTheDocument();
  });
});

describe('configuration', () => {
  it('keeps unsaved settings over all tabs and saves them together', async () => {
    const runtime = fakeRuntime(
      [
        definition('skills', 'lookup'),
        definition('skills', 'broken', { problem: 'x' }),
        definition('agents', 'triage', { description: null }),
      ],
      {
        resources: [
          binding,
          resource('model-profiles', 'fast'),
          resource('mcp-servers', 'crm', {}, { metadata: { displayName: 'CRM' } }),
          resource('mcp-servers', 'down'),
          resource('guardrails', 'no-swearing', {}, { metadata: { enabled: false } }),
          resource('policies', 'careful'),
        ],
        answers: {
          'GET agents/triage/versions': [],
          'GET tools': {
            tools: [
              { id: 'git.read', name: 'git.read', server: null, description: 'Reads', usedBy: [] },
              { id: 'git.log', name: 'git.log', server: null, description: null, usedBy: [] },
              { id: 'crm.find', name: 'find', server: 'crm', description: 'Finds', usedBy: [] },
              { id: 'crm.add', name: 'add', server: 'crm', description: null, usedBy: [] },
            ],
            unavailableServers: { down: 'timeout' },
          },
        },
      },
    );
    const { container } = renderApp(AGENTS);
    expect(await screen.findByText('Not published')).toBeVisible();
    fireEvent.click(screen.getByRole('link', { name: 'Triage' }));
    expect(await screen.findByRole('combobox', { name: /Agent file/ })).toBeVisible();
    expect((await axe(container)).violations).toEqual([]);

    openTab('Model');
    await waitFor(() =>
      expect(screen.getByRole('combobox', { name: /Model profile/ })).toHaveTextContent('fast'),
    );
    openTab('Skills');
    fireEvent.click(await screen.findByRole('checkbox', { name: /Name of lookup/ }));
    openTab('MCP servers');
    expect(await screen.findByText('The server could not be reached: timeout')).toBeVisible();
    fireEvent.click(screen.getByRole('checkbox', { name: /find/ }));
    fireEvent.click(screen.getByRole('checkbox', { name: /add/ }));
    fireEvent.click(screen.getByRole('checkbox', { name: /add/ }));
    openTab('Tools');
    fireEvent.click(await screen.findByRole('checkbox', { name: /git.read/ }));
    openTab('Guardrails');
    expect(await screen.findByRole('checkbox', { name: /no-swearing.*Disabled/ })).toBeVisible();
    fireEvent.click(screen.getByRole('checkbox', { name: /pii-protection.*Built in/ }));
    openTab('Policies');
    fireEvent.click(await screen.findByRole('checkbox', { name: /careful/ }));
    openTab('Execution settings');
    type(/Maximum tool calls/, '9');
    openTab('Versions');
    expect(await screen.findByText(/You have unsaved settings/)).toBeVisible();
    openTab('A2A publication');
    expect(await screen.findByText(/runtime.example\/a2a\/triage/)).toBeVisible();
    fireEvent.click(screen.getByRole('checkbox', { name: /Publish over A2A/ }));
    fireEvent.click(button('Save'));
    expect(await screen.findByText('triage saved.')).toBeVisible();
    expect((runtime.bodies['PUT resources/agent-bindings/triage'] as Change).spec).toEqual({
      agentRef: 'triage',
      modelProfileRef: 'fast',
      skills: ['lookup'],
      mcpServers: [{ serverRef: 'crm', allowedTools: ['find'] }],
      tools: ['git.read'],
      guardrails: ['pii-protection'],
      policies: ['careful'],
      execution: { maxToolCalls: 9 },
      a2a: { enabled: true },
    });
    openTab('Execution settings');
    type(/Maximum tool calls/, '');
    openTab('MCP servers');
    fireEvent.click(await screen.findByRole('checkbox', { name: /find/ }));
    fireEvent.click(button('Save'));
    await waitFor(() =>
      expect((runtime.bodies['PUT resources/agent-bindings/triage'] as Change).spec).toMatchObject({
        execution: {},
        mcpServers: [],
      }),
    );
  });

  it('keeps showing what is chosen but no longer exists', async () => {
    fakeRuntime([], {
      resources: [
        resource('agent-bindings', 'a', {
          skills: ['gone'],
          mcpServers: [{ serverRef: 'old', allowedTools: ['t'] }],
        }),
      ],
      answers: { 'GET settings': settings({ a2a: false, a2aBaseUrl: null }) },
    });
    renderApp(`${AGENTS}/a/skills`);
    expect(
      await screen.findByRole('checkbox', { name: /gone.*No longer available/ }),
    ).toBeChecked();
    openTab('MCP servers');
    expect(await screen.findByRole('checkbox', { name: /^t.*No longer available/ })).toBeChecked();
    openTab('Tools');
    expect(await screen.findByText('There is nothing to choose from yet.')).toBeVisible();
    openTab('A2A publication');
    expect(await screen.findByText(/A2A is turned off/)).toBeVisible();
  });

  it('opens on any tab', async () => {
    fakeRuntime([], { resources: [binding] });
    renderApp(`${AGENTS}/triage/a2a`);
    expect(await screen.findByText(/runtime.example/)).toBeVisible();
  });

  it('says when there are no MCP servers', async () => {
    fakeRuntime([], { resources: [binding] });
    renderApp(`${AGENTS}/triage/mcp-servers`);
    expect(await screen.findByText('There is nothing to choose from yet.')).toBeVisible();
  });

  it('edits the instructions and leaves the settings of the file alone', async () => {
    const runtime = fakeRuntime(
      [definition('agents', 'triage', { content: '---\nid: triage\n---\nOld text' })],
      { resources: [binding] },
    );
    renderApp(`${AGENTS}/triage/instructions`);
    const field = await screen.findByLabelText(/Instructions and goals/);
    await waitFor(() => expect(field).not.toHaveAttribute('readonly'));
    expect(field).toHaveValue('Old text');
    fireEvent.submit(field.closest('form')!);
    expect(runtime.bodies).toEqual({});
    fireEvent.change(field, { target: { value: 'typo' } });
    fireEvent.click(button('Undo changes'));
    expect(field).toHaveValue('Old text');
    fireEvent.change(field, { target: { value: 'New' } });
    fireEvent.change(field, { target: { value: 'New text' } });
    fireEvent.click(button('Save'));
    expect(await screen.findByText('triage saved.')).toBeVisible();
    expect(runtime.files[0]?.content).toBe('---\nid: triage\n---\nNew text');
  });

  it('shows a viewer an unreadable file without buttons', async () => {
    fakeRuntime([definition('agents', 'triage', { content: null, problem: 'too big' })], {
      resources: [binding],
    });
    renderApp(`${AGENTS}/triage/instructions`, { permissions: [] });
    expect(await screen.findByText('The file is not valid: too big')).toBeVisible();
    expect(screen.queryByRole('button', { name: 'Save' })).not.toBeInTheDocument();
  });
});

describe('versions', () => {
  const start = (
    versions: Version[],
    answers: Record<string, unknown> = {},
    permissions?: string[],
  ) => {
    const runtime = fakeRuntime([], {
      resources: [binding],
      answers: {
        'GET dashboard': dashboard({
          activeAgents: [{ agentId: 'triage', version: '4', description: '', a2a: false }],
        }),
        'GET agents/triage/versions': versions,
        ...answers,
      },
    });
    return { runtime, ...renderApp(`${AGENTS}/triage/versions`, permissions && { permissions }) };
  };
  const warning: Problem = { severity: 'WARNING', field: 'policies', message: 'will be denied' };
  const failure: Problem = { severity: 'ERROR', field: 'mcpServers', message: 'crm is down' };

  it('publishes, and shows warnings', async () => {
    const { runtime, container } = start([], {
      'POST agents/triage/publication': { version: version(1, 'ACTIVE'), problems: [warning] },
    });
    expect(await screen.findByText('No versions yet')).toBeVisible();
    expect(await screen.findByText('Active: 4')).toBeVisible();
    type(/Note/, 'first');
    fireEvent.click(button('Publish now'));
    expect(await screen.findByText('Done. No errors found.')).toBeVisible();
    expect(screen.getByText(/policies: will be denied/)).toBeVisible();
    expect(screen.getByLabelText(/Note/)).toHaveValue('');
    expect(runtime.bodies['POST agents/triage/publication']).toEqual({ note: 'first' });
    expect((await axe(container)).violations).toEqual([]);
  });

  it('explains why nothing changed', async () => {
    start([], {
      'POST agents/triage/versions': { version: null, problems: [failure] },
      'POST agents/triage/validation': [failure, warning],
    });
    await screen.findByText('No versions yet');
    type(/Note/, 'keep me');
    fireEvent.click(button('Create draft version'));
    expect(await screen.findByText(/The active version has not changed/)).toBeVisible();
    expect(screen.getByText('Error')).toBeVisible();
    expect(screen.getByLabelText(/Note/)).toHaveValue('keep me');
    fireEvent.click(button('Check configuration'));
    expect(await screen.findByText('Warning')).toBeVisible();
  });

  it('moves versions through their life, and asks before an agent stops', async () => {
    const moved = { version: version(1, 'ACTIVE'), problems: [] };
    const { runtime } = start(
      [
        version(5, 'DRAFT', { note: 'try' }),
        version(4, 'ACTIVE'),
        version(3, 'DEPRECATED'),
        version(2, 'ARCHIVED'),
      ],
      {
        'POST agents/triage/versions/3/status': moved,
        'POST agents/triage/versions/4/status': moved,
      },
    );
    expect(await screen.findByRole('button', { name: 'Validate 5' })).toBeVisible();
    expect(screen.getByText('try')).toBeVisible();
    expect(screen.queryByRole('button', { name: / 2$/ })).not.toBeInTheDocument();
    fireEvent.click(button('Activate 3'));
    await waitFor(() =>
      expect(runtime.bodies['POST agents/triage/versions/3/status']).toEqual({ status: 'ACTIVE' }),
    );
    await waitFor(() => expect(button('Deactivate 4')).toBeEnabled());
    fireEvent.click(button('Deactivate 4'));
    expect(runtime.bodies['POST agents/triage/versions/4/status']).toBeUndefined();
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Deactivate' }));
    await waitFor(() =>
      expect(runtime.bodies['POST agents/triage/versions/4/status']).toEqual({
        status: 'DEPRECATED',
      }),
    );
  });

  it('shows a viewer the versions only', async () => {
    start([version(4, 'ACTIVE')], {}, []);
    expect(await screen.findByText(/by ann/)).toBeVisible();
    expect(screen.queryByRole('button', { name: 'Publish now' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Deactivate/ })).not.toBeInTheDocument();
  });
});

describe('test and history', () => {
  it('runs any version and follows the run', async () => {
    const runtime = fakeRuntime([], {
      resources: [binding],
      answers: {
        'GET agents/triage/versions': [version(2, 'DRAFT')],
        'POST agents/triage/test-runs': { executionId: 'run-1' },
        'GET executions/run-1': {
          execution: execution({ status: 'RUNNING', output: null, finishedAt: null, model: null }),
          events: [],
        },
      },
    });
    renderApp(`${AGENTS}/triage/test`);
    expect(await screen.findByRole('button', { name: 'Run' })).toBeDisabled();
    await choose(/Version/, '2 – Draft');
    await choose(/Tenant/, 'acme');
    type(/Message/, 'What is this?');
    fireEvent.click(button('Run'));
    expect(await screen.findByText(/The run is busy/)).toBeVisible();
    expect(runtime.bodies['POST agents/triage/test-runs']).toEqual({
      version: 2,
      tenant: 'acme',
      message: 'What is this?',
    });
    runtime.answers['GET executions/run-1'] = {
      execution: execution(),
      events: [
        { at: '2026-12-01T10:00:01Z', type: 'TOOL_CALL', subject: 'crm.find', detail: '{}' },
      ],
    };
    expect(await screen.findByText('A bug.', {}, { timeout: 4000 })).toBeVisible();
    expect(screen.getByText('crm.find')).toBeVisible();
    expect(screen.getByText(/1,200 in, 30 out/)).toBeVisible();
    await choose(/Version/, 'Saved settings');
    fireEvent.click(button('Run'));
    await waitFor(() =>
      expect(runtime.bodies['POST agents/triage/test-runs']).toMatchObject({ version: null }),
    );
  });

  it('explains a refusal, and keeps viewers out', async () => {
    const runtime = fakeRuntime([], {
      resources: [resource('agent-bindings', 'triage')],
      answers: { 'GET agents/triage/versions': [] },
    });
    const { unmount } = renderApp(`${AGENTS}/triage/test`);
    fireEvent.change(await screen.findByLabelText(/Message/), { target: { value: 'hi' } });
    runtime.fail = { status: 422, body: { code: 'AGENT_NOT_RUNNABLE', message: 'no tenant' } };
    fireEvent.click(button('Run'));
    expect(await screen.findByText('This agent cannot run: no tenant')).toBeVisible();
    unmount();
    renderApp(`${AGENTS}/triage/test`, { permissions: [] });
    expect(await screen.findByText('Only administrators can see this.')).toBeVisible();
  });

  it('lists the runs of this agent', async () => {
    fakeRuntime([], {
      resources: [binding],
      answers: { 'GET executions?agent=triage': [execution()] },
    });
    renderApp(`${AGENTS}/triage/history`);
    expect(await screen.findByText('triage · 2')).toBeVisible();
  });
});
