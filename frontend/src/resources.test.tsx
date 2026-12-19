import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { axe } from 'vitest-axe';
import { describe, expect, it } from 'vitest';
import type { Change } from './testUtils';
import { dashboard, definition, fakeRuntime, renderApp, resource, settings } from './testUtils';

const BASE = '/runtime-management/main';
const button = (name: string | RegExp) => screen.getByRole('button', { name });
const type = (label: RegExp, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
/** Opens a dropdown and takes an option. */
async function choose(label: RegExp, option: string) {
  fireEvent.click(await screen.findByRole('combobox', { name: label }));
  fireEvent.click(await screen.findByRole('option', { name: option }));
}
const save = async (message: string) => {
  fireEvent.click(button('Save'));
  expect(await screen.findByText(message)).toBeVisible();
};

describe('list', () => {
  it('shows what is invalid or disabled, and offers to add one', async () => {
    fakeRuntime([], {
      resources: [
        resource('policies', 'bad', {}, { problem: 'add at least one rule' }),
        resource('policies', 'off', {}, { metadata: { enabled: false, description: 'Old' } }),
        resource('policies', 'plain'),
      ],
    });
    const { container } = renderApp(`${BASE}/policies`);
    expect(await screen.findByText('add at least one rule')).toBeVisible();
    expect(screen.getByText('Invalid')).toBeVisible();
    expect(screen.getByText('Old')).toBeVisible();
    expect(screen.getByText('Disabled')).toBeVisible();
    expect((await axe(container)).violations).toEqual([]);
    expect(await screen.findByRole('link', { name: 'Add policy' })).toBeVisible();
  });

  it('is read-only for a viewer', async () => {
    fakeRuntime([], { resources: [resource('llm-providers', 'p', { type: 'OLLAMA' })] });
    renderApp(`${BASE}/llm-providers`, { permissions: ['openjcockpit-viewer'] });
    fireEvent.click(await screen.findByRole('link', { name: 'p' }));
    expect(await screen.findByLabelText(/Base URL/)).toBeDisabled();
    expect(screen.queryByRole('button', { name: 'Save' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Test and find/ })).not.toBeInTheDocument();
  });

  it('says when nothing can be loaded', async () => {
    fakeRuntime();
    renderApp(`${BASE}/llm-providers/nope`);
    expect(await screen.findByText('It could not be loaded.')).toBeVisible();
  });
});

describe('secrets', () => {
  it('stores a value that is never shown, and saves only what belongs to the chosen source', async () => {
    const runtime = fakeRuntime();
    const { router, container } = renderApp(`${BASE}/secrets/_new`);
    fireEvent.change(await screen.findByLabelText(/^Name/), { target: { value: 'openai' } });
    const value = screen.getByLabelText(/^Value/);
    expect(value).toHaveAttribute('type', 'password');
    expect(value).toBeRequired();
    fireEvent.change(value, { target: { value: 's3cret' } });
    await waitFor(() => expect(button('Create')).toBeEnabled());
    expect((await axe(container)).violations).toEqual([]);
    fireEvent.click(button('Create'));
    expect(await screen.findByText('openai created.')).toBeVisible();
    expect(router.state.location.pathname).toBe(`${BASE}/secrets/openai`);
    expect(runtime.bodies['POST resources/secrets']).toMatchObject({
      metadata: { name: 'openai', enabled: true },
      spec: { source: 'STORED' },
      secretValue: 's3cret',
    });
  });

  it('can refer to an environment variable or a file instead', async () => {
    const runtime = fakeRuntime([], {
      resources: [resource('secrets', 's', { source: 'STORED' }, { hasValue: true })],
      answers: { 'GET settings': settings({ secretEnvNames: ['MY_KEY', 'OTHER_*'] }) },
    });
    renderApp(`${BASE}/secrets/s`);
    expect(await screen.findByText(/Leave this empty to keep it/)).toBeVisible();
    await choose(/Where the value is/, 'Environment variable');
    await waitFor(() => expect(document.querySelectorAll('datalist option')).toHaveLength(1));
    type(/Environment variable/, 'MY_KEY');
    await save('s saved.');
    expect(runtime.bodies['PUT resources/secrets/s']).toMatchObject({
      spec: { source: 'ENV', key: 'MY_KEY' },
    });
    await choose(/Where the value is/, 'File');
    type(/File name/, 'openai.txt');
    await save('s saved.');
    expect(runtime.bodies['PUT resources/secrets/s']).toMatchObject({
      spec: { source: 'FILE', key: 'openai.txt' },
    });
  });
});

describe('providers and model profiles', () => {
  it('configures a provider, drops settings of another type and finds its models', async () => {
    const runtime = fakeRuntime([], {
      resources: [
        resource('llm-providers', 'azure', {
          type: 'AZURE_OPENAI',
          apiVersion: '2024-10-21',
          headers: { 'X-Team': 'a' },
          maxRetries: 2,
          credentialRef: 'gone',
        }),
        resource('secrets', 'key', {}, { metadata: { displayName: 'Key', description: 'prod' } }),
      ],
      answers: {
        'POST resources/llm-providers/azure/check': {
          ok: true,
          models: ['gpt-a', 'gpt-b'],
          error: null,
        },
      },
    });
    const { container } = renderApp(`${BASE}/llm-providers/azure`);
    expect(await screen.findByLabelText(/API version/)).toHaveValue('2024-10-21');
    expect(screen.getByRole('combobox', { name: /Secret/ })).toHaveTextContent('gone');
    expect((await axe(container)).violations).toEqual([]);
    await choose(/Type/, 'OpenAI-compatible');
    type(/Base URL/, 'http://litellm:4000/v1');
    type(/Extra headers/, 'X-Team: a:b\n\nX-Env:\n');
    type(/Retries/, '');
    type(/Connect timeout/, '5');
    await choose(/Secret/, 'Key');
    expect(screen.getByText(/Save your changes first/)).toBeVisible();
    await save('azure saved.');
    expect((runtime.bodies['PUT resources/llm-providers/azure'] as Change).spec).toEqual({
      type: 'OPENAI_COMPATIBLE',
      baseUrl: 'http://litellm:4000/v1',
      headers: { 'X-Team': 'a:b', 'X-Env': '' },
      connectTimeoutSeconds: 5,
      credentialRef: 'key',
    });
    fireEvent.click(button('Test and find models'));
    expect(await screen.findByText('gpt-b')).toBeVisible();

    runtime.answers['POST resources/llm-providers/azure/check'] = {
      ok: false,
      models: [],
      error: 'the provider answered HTTP 401',
    };
    fireEvent.click(button('Test and find models'));
    expect(await screen.findByText('Failed: the provider answered HTTP 401')).toBeVisible();
    expect(screen.queryByText('gpt-b')).not.toBeInTheDocument();
    runtime.fail = { status: 400, body: { code: 'RESOURCE_INVALID', message: 'type is required' } };
    fireEvent.click(button('Test and find models'));
    expect(await screen.findByText('Not valid: type is required')).toBeVisible();
  });

  it('uses either a model of a provider, with suggestions, or a role of the runtime', async () => {
    const runtime = fakeRuntime([], {
      resources: [
        resource('model-profiles', 'fast', { capabilities: ['TOOLS'] }),
        resource('model-profiles', 'spare', {}, { problem: 'broken' }),
        resource('llm-providers', 'openai'),
        resource('llm-providers', 'new'),
      ],
      answers: {
        'GET dashboard': dashboard({
          providers: { openai: { ok: true, models: ['gpt-x'], error: null, checkedAt: '' } },
        }),
      },
    });
    const { container } = renderApp(`${BASE}/model-profiles/fast`);
    await choose(/Provider/, 'new');
    expect(container.querySelector('datalist option')).toBeNull();
    await choose(/Provider/, 'openai');
    expect(container.querySelector('datalist option')).toHaveValue('gpt-x');
    expect(screen.queryByRole('combobox', { name: /Model role/ })).not.toBeInTheDocument();
    type(/^Model(?! role|s)/, 'gpt-x');
    type(/Temperature/, '0.5');
    fireEvent.click(screen.getByRole('checkbox', { name: /Use tools/ }));
    fireEvent.click(screen.getByRole('checkbox', { name: /See images/ }));
    fireEvent.click(await screen.findByRole('checkbox', { name: /spare.*Invalid/ }));
    await save('fast saved.');
    expect((runtime.bodies['PUT resources/model-profiles/fast'] as Change).spec).toEqual({
      providerRef: 'openai',
      model: 'gpt-x',
      temperature: 0.5,
      capabilities: ['VISION'],
      fallbacks: ['spare'],
    });
    await choose(/Provider/, 'Choose…');
    await choose(/Model role/, 'agent-chat');
    expect(screen.queryByLabelText(/^Model(?! role|s)/)).not.toBeInTheDocument();
    await save('fast saved.');
    expect((runtime.bodies['PUT resources/model-profiles/fast'] as Change).spec).toMatchObject({
      role: 'agent-chat',
    });
  });
});

describe('MCP servers and external agents', () => {
  it('finds the tools of a server and keeps notes', async () => {
    const runtime = fakeRuntime([], {
      resources: [
        resource('mcp-servers', 'crm', { transport: 'SSE', url: 'http://crm', credentialRef: 'k' }),
      ],
      answers: {
        'POST resources/mcp-servers/crm/check': {
          ok: true,
          tools: [{ name: 'find', description: 'Finds' }],
          error: null,
        },
      },
    });
    renderApp(`${BASE}/mcp-servers/crm`);
    expect(await screen.findByLabelText(/Header for the secret/)).toBeVisible();
    fireEvent.click(button('Test and find tools'));
    expect(await screen.findByText('Finds')).toBeVisible();
    type(/Notes/, 'Ask Sales');
    type(/Display name/, 'CRM');
    type(/Description/, 'Customers');
    type(/^Version/, '2');
    type(/Labels/, 'team: sales');
    type(/Tenants/, 'a\nb\na');
    fireEvent.click(screen.getByRole('checkbox', { name: /Enabled/ }));
    await save('crm saved.');
    expect(runtime.bodies['PUT resources/mcp-servers/crm']).toMatchObject({
      notes: 'Ask Sales',
      metadata: {
        displayName: 'CRM',
        description: 'Customers',
        version: '2',
        labels: { team: 'sales' },
        tenants: ['a', 'b'],
        enabled: false,
      },
    });
    for (const label of [/Display name/, /Description/, /^Version/]) type(label, '');
    await save('crm saved.');
    expect(runtime.bodies['PUT resources/mcp-servers/crm']).toMatchObject({
      metadata: { displayName: null, description: null, version: null },
    });
  });

  it('shows published agents and reads the card of an external one', async () => {
    const card = { name: 'Planner', url: 'https://x/a2a' };
    const runtime = fakeRuntime([], {
      resources: [resource('a2a-agents', 'planner', { cardUrl: 'https://x/card' })],
      answers: {
        'GET published-agents': [
          { agentId: 'triage', version: '1', description: 'Sorts', a2a: true },
          { agentId: 'private', version: '1', description: 'Hidden', a2a: false },
        ],
        'POST resources/a2a-agents/planner/check': {
          card: {
            ...card,
            version: '2',
            description: 'Plans',
            skills: [{ id: 's', name: 'Plan' }],
          },
          error: null,
        },
      },
    });
    renderApp(`${BASE}/a2a-agents`);
    expect(await screen.findByRole('link', { name: 'triage' })).toBeVisible();
    expect(await screen.findByText('https://runtime.example/a2a/triage')).toBeVisible();
    expect(screen.queryByText('private')).not.toBeInTheDocument();
    fireEvent.click(await screen.findByRole('link', { name: 'planner' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Read Agent Card' }));
    expect(await screen.findByText('Planner 2')).toBeVisible();
    expect(screen.getByText('Plan')).toBeVisible();
    const path = 'POST resources/a2a-agents/planner/check';
    runtime.answers[path] = { card, error: null };
    fireEvent.click(button('Read Agent Card'));
    expect(await screen.findByText('https://x/a2a')).toBeVisible();
    runtime.answers[path] = { card: null, error: 'no card' };
    fireEvent.click(button('Read Agent Card'));
    expect(await screen.findByText('Failed: no card')).toBeVisible();
  });

  it('says when A2A is off and when nothing is found', async () => {
    fakeRuntime([], {
      resources: [resource('mcp-servers', 'empty')],
      answers: {
        'GET settings': settings({ a2a: false, a2aBaseUrl: null }),
        'GET published-agents': [{ agentId: 'x', version: '1', description: null, a2a: true }],
        'POST resources/mcp-servers/empty/check': { ok: true, tools: [], error: null },
      },
    });
    const { router } = renderApp(`${BASE}/a2a-agents`);
    expect(await screen.findByText(/A2A is turned off/)).toBeVisible();
    expect(await screen.findByText('/a2a/x')).toBeVisible();
    await router.navigate(`${BASE}/mcp-servers/empty`);
    fireEvent.click(await screen.findByRole('button', { name: 'Test and find tools' }));
    expect(await screen.findByText('Nothing found')).toBeVisible();
  });
});

describe('guardrails and policies', () => {
  it('asks for the settings of the chosen check', async () => {
    const runtime = fakeRuntime();
    renderApp(`${BASE}/guardrails/_new`);
    fireEvent.change(await screen.findByLabelText(/^Name/), { target: { value: 'g' } });
    await choose(/^Check/, 'Forbidden patterns');
    type(/Forbidden patterns/, 'foo\nbar');
    fireEvent.click(button('Create'));
    expect(await screen.findByText('g created.')).toBeVisible();
    expect((runtime.bodies['POST resources/guardrails'] as Change).spec).toEqual({
      type: 'DENY_PATTERNS',
      stages: ['INPUT', 'OUTPUT'],
      patterns: ['foo', 'bar'],
    });
    await choose(/^Check/, 'Maximum length');
    type(/Maximum length/, '100');
    await save('g saved.');
    expect((runtime.bodies['PUT resources/guardrails/g'] as Change).spec).toMatchObject({
      type: 'MAX_LENGTH',
      maxLength: 100,
    });
    await choose(/^Check/, 'Answer must be JSON');
    expect(screen.getByLabelText(/Required fields/)).toBeVisible();
  });

  it('edits the rules of a policy', async () => {
    const runtime = fakeRuntime([], {
      resources: [
        resource('policies', 'p', {
          rules: [
            { tools: ['a.*'], effect: 'ALLOW', reason: 'safe' },
            { tools: ['b'], effect: 'DENY' },
          ],
        }),
      ],
    });
    renderApp(`${BASE}/policies/p`);
    fireEvent.click(await screen.findByRole('button', { name: 'Remove rule 1' }));
    const rule = within(screen.getByRole('group', { name: 'Rule 1' }));
    expect(rule.getByLabelText(/Tools/)).toHaveValue('b');
    fireEvent.change(rule.getByLabelText(/Tools/), { target: { value: 'c' } });
    fireEvent.change(rule.getByLabelText(/Reason/), { target: { value: 'risky' } });
    await choose(/Effect/, 'Ask for approval');
    fireEvent.click(button('Add rule'));
    const added = within(screen.getByRole('group', { name: 'Rule 2' }));
    fireEvent.change(added.getByLabelText(/Tools/), { target: { value: 'd' } });
    fireEvent.click(screen.getByRole('checkbox', { name: /Mandatory/ }));
    await save('p saved.');
    expect((runtime.bodies['PUT resources/policies/p'] as Change).spec).toEqual({
      mandatory: true,
      rules: [
        { tools: ['c'], effect: 'REQUIRE_APPROVAL', reason: 'risky' },
        { tools: ['d'], effect: 'ALLOW' },
      ],
    });
  });

  it('starts with one rule when a policy has none', async () => {
    fakeRuntime([], { resources: [resource('policies', 'p', {}, { spec: null, problem: 'x' })] });
    renderApp(`${BASE}/policies/p`);
    expect(await screen.findByText('Not valid: x')).toBeVisible();
    fireEvent.click(await screen.findByRole('button', { name: 'Add rule' }));
    expect(screen.getByRole('group', { name: 'Rule 1' })).toBeVisible();
  });
});

describe('changing and deleting', () => {
  it('never overwrites a change made by someone else', async () => {
    const runtime = fakeRuntime([], {
      resources: [resource('policies', 'p', {}, { metadata: { displayName: 'Old' } })],
    });
    renderApp(`${BASE}/policies/p`);
    const field = await screen.findByLabelText(/Display name/);
    await waitFor(() => expect(field).toBeEnabled());
    fireEvent.submit(field.closest('form')!);
    expect(Object.keys(runtime.bodies)).toEqual([]);
    type(/Display name/, 'typo');
    fireEvent.click(button('Undo changes'));
    expect(screen.getByLabelText(/Display name/)).toHaveValue('Old');
    type(/Display name/, 'Mine');
    runtime.resources[0] = resource(
      'policies',
      'p',
      {},
      { metadata: { displayName: 'Theirs' }, revision: 'r9' },
    );
    runtime.fail = { status: 409, body: { code: 'DEFINITION_CHANGED', message: 'x' } };
    fireEvent.click(button('Save'));
    expect(await screen.findByText(/Someone else changed/)).toBeVisible();
    expect(screen.getByLabelText(/Display name/)).toHaveValue('Mine');
    expect(button('Save')).toBeDisabled();
    fireEvent.click(button('Load the current version'));
    expect(screen.getByLabelText(/Display name/)).toHaveValue('Theirs');
  });

  it('deletes what is not used, and links to what uses the rest', async () => {
    const runtime = fakeRuntime([definition('agents', 'qa')], {
      resources: [
        resource('secrets', 'free', { source: 'ENV', key: 'K' }),
        resource(
          'secrets',
          'used',
          {},
          { usedBy: ['llm-providers/openai', 'active-agent/triage'] },
        ),
      ],
    });
    const { router } = renderApp(`${BASE}/secrets/used`);
    expect(await screen.findByRole('link', { name: 'LLM providers: openai' })).toBeVisible();
    expect(screen.getByRole('link', { name: 'Published agent triage' })).toHaveAttribute(
      'href',
      `${BASE}/agent-bindings/triage/versions`,
    );
    await waitFor(() => expect(button('Delete')).toBeDisabled());
    await router.navigate(`${BASE}/secrets/free`);
    await waitFor(() => expect(button('Delete')).toBeEnabled());
    runtime.fail = { status: 409, body: { code: 'RESOURCE_IN_USE', message: 'llm-providers/x' } };
    fireEvent.click(button('Delete'));
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Delete' }));
    expect(await screen.findByText(/used by: llm-providers\/x/)).toBeVisible();
    fireEvent.click(button('Delete'));
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Delete' }));
    expect(await screen.findByText('free deleted.')).toBeVisible();
    expect(router.state.location.pathname).toBe(`${BASE}/secrets`);
    expect(runtime.requests).toContain(
      'DELETE /api/agent-runtimes/main/management/resources/secrets/free?revision=r1',
    );
  });
});
