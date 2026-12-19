import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { axe } from 'vitest-axe';
import { describe, expect, it } from 'vitest';
import { fakeRuntime, renderApp, resource, settings } from './testUtils';
import type { Approval } from './types';

const BASE = '/runtime-management/main';

const run = {
  id: 'run-1',
  traceId: 'trace-1',
  tenantId: 'local',
  agentId: 'triage',
  agentVersion: null,
  principal: 'ann',
  status: 'FAILED',
  model: null,
  modelCalls: 0,
  toolCalls: 0,
  inputTokens: 0,
  outputTokens: 0,
  input: null,
  output: null,
  error: 'blocked by pii-protection',
  startedAt: '2026-12-01T10:00:00Z',
  finishedAt: '2026-12-01T10:00:05Z',
};

describe('executions', () => {
  it('filters by agent and opens a run', async () => {
    const runtime = fakeRuntime([], {
      resources: [resource('agent-bindings', 'triage')],
      answers: {
        'GET executions': [run, { ...run, id: 'run-2', status: 'COMPLETED', error: null }],
        'GET executions?agent=triage': [run],
        'GET executions/run-1': { execution: run, events: [] },
      },
    });
    const { container, router } = renderApp(`${BASE}/executions`);
    expect(await screen.findByText('Completed')).toBeVisible();
    expect((await axe(container)).violations).toEqual([]);
    fireEvent.click(screen.getByRole('combobox', { name: 'Agent' }));
    fireEvent.click(await screen.findByRole('option', { name: 'triage' }));
    await waitFor(() => expect(screen.queryByText('Completed')).not.toBeInTheDocument());
    fireEvent.click(await screen.findByRole('link', { name: /Dec 1, 2026/ }));
    expect(await screen.findByRole('alert')).toHaveTextContent('blocked by pii-protection');
    expect(screen.getByText(/a guardrail blocked it/)).toBeVisible();
    expect(router.state.location.pathname).toBe(`${BASE}/executions/run-1`);
    expect(runtime.requests).toContain(
      'GET /api/agent-runtimes/main/management/executions?agent=triage',
    );
  });

  it('shows a viewer the list but not the content', async () => {
    const runtime = fakeRuntime([], { answers: { 'GET executions': [run] } });
    const { router } = renderApp(`${BASE}/executions`, { permissions: [] });
    expect(await screen.findByText('Failed')).toBeVisible();
    expect(screen.queryByRole('link', { name: /Dec 1, 2026/ })).not.toBeInTheDocument();
    await router.navigate(`${BASE}/executions/run-1`);
    expect(await screen.findByText('Only administrators can see this.')).toBeVisible();
    expect(runtime.requests.some((request) => request.includes('executions/run-1'))).toBe(false);
  });

  it('says when there are none', async () => {
    fakeRuntime([], { answers: { 'GET executions': [] } });
    renderApp(`${BASE}/executions`);
    expect(await screen.findByText('No runs yet')).toBeVisible();
  });
});

describe('approvals', () => {
  const approval = (id: string, change: Partial<Approval> = {}): Approval => ({
    id,
    executionId: 'run-1',
    tenantId: 'local',
    agentId: 'triage',
    requestedBy: 'ann',
    toolId: 'mail.send',
    toolInput: '{"to":"bob"}',
    policyId: 'careful',
    reason: null,
    status: 'PENDING',
    createdAt: '2026-12-01T10:00:00Z',
    expiresAt: '2026-12-01T10:15:00Z',
    decidedBy: null,
    decidedAt: null,
    comment: null,
    ...change,
  });

  it('shows what is asked and takes a decision', async () => {
    const runtime = fakeRuntime([], {
      answers: {
        'GET approvals': [
          approval('a1'),
          approval('a2', { toolId: 'crm.add', reason: 'writes' }),
          approval('a3', { status: 'REJECTED', decidedBy: 'eve', comment: 'too risky' }),
        ],
        'POST approvals/a1/decision': approval('a1', { status: 'APPROVED' }),
        'POST approvals/a2/decision': approval('a2', { status: 'REJECTED' }),
      },
    });
    const { container } = renderApp(`${BASE}/approvals`);
    const first = within(
      await screen.findByRole('group', { name: 'triage wants to call mail.send' }),
    );
    expect(first.getByText('{"to":"bob"}')).toBeVisible();
    expect(screen.getByText('too risky')).toBeVisible();
    expect((await axe(container)).violations).toEqual([]);
    fireEvent.change(first.getByLabelText('Comment'), { target: { value: 'fine' } });
    fireEvent.click(first.getByRole('button', { name: 'Approve' }));
    expect(await screen.findByText('mail.send approved.')).toBeVisible();
    expect(runtime.bodies['POST approvals/a1/decision']).toEqual({
      approve: true,
      comment: 'fine',
    });
    const second = within(screen.getByRole('group', { name: 'triage wants to call crm.add' }));
    expect(second.getByText('writes')).toBeVisible();
    fireEvent.click(second.getByRole('button', { name: 'Reject' }));
    expect(await screen.findByText('crm.add rejected.')).toBeVisible();
    expect(runtime.bodies['POST approvals/a2/decision']).toMatchObject({ approve: false });
  });

  it('says when nothing waits, and is for administrators', async () => {
    const runtime = fakeRuntime([], { answers: { 'GET approvals': [approval('a')] } });
    const { unmount } = renderApp(`${BASE}/approvals`, { permissions: [] });
    expect(await screen.findByText('Only administrators can see this.')).toBeVisible();
    unmount();
    runtime.answers['GET approvals'] = [];
    renderApp(`${BASE}/approvals`);
    expect(await screen.findByText('Nothing is waiting for approval')).toBeVisible();
  });
});

describe('audit log', () => {
  it('shows who did what, to administrators', async () => {
    const entry = {
      at: '2026-12-01T10:00:00Z',
      principal: 'ann',
      action: 'updated',
      resourceKind: 'policies',
      resourceId: 'careful',
      detail: null,
    };
    const runtime = fakeRuntime([], { answers: { 'GET audit': [entry] } });
    const first = renderApp(`${BASE}/audit`);
    expect(await screen.findByText('policies/careful')).toBeVisible();
    first.unmount();
    runtime.answers['GET audit'] = [];
    const second = renderApp(`${BASE}/audit`);
    expect(await screen.findByText('Nothing recorded yet')).toBeVisible();
    second.unmount();
    renderApp(`${BASE}/audit`, { permissions: [] });
    expect(await screen.findByText('Only administrators can see this.')).toBeVisible();
  });
});

describe('tools and settings', () => {
  it('lists every tool with its origin and users', async () => {
    const runtime = fakeRuntime([], {
      answers: {
        'GET tools': {
          tools: [
            { id: 'git.read', name: 'git.read', server: null, description: 'Reads', usedBy: [] },
            {
              id: 'crm.find',
              name: 'find',
              server: 'crm',
              description: 'Finds',
              usedBy: ['triage'],
            },
          ],
          unavailableServers: { down: 'timeout' },
        },
      },
    });
    const first = renderApp(`${BASE}/tools`);
    expect(await screen.findByText('The runtime')).toBeVisible();
    expect(screen.getByRole('link', { name: 'triage' })).toBeVisible();
    expect(screen.getByRole('link', { name: 'down' })).toBeVisible();
    first.unmount();
    runtime.answers['GET tools'] = { tools: [], unavailableServers: {} };
    renderApp(`${BASE}/tools`);
    expect(await screen.findByText('No tools yet')).toBeVisible();
  });

  it('shows how the runtime was started', async () => {
    const runtime = fakeRuntime();
    const first = renderApp(`${BASE}/settings`);
    expect(await screen.findByText('Standalone')).toBeVisible();
    expect(screen.getByText('PostgreSQL')).toBeVisible();
    expect((await axe(first.container)).violations).toEqual([]);
    first.unmount();
    runtime.answers['GET settings'] = settings({
      integrated: true,
      a2a: false,
      database: 'MEMORY',
    });
    renderApp(`${BASE}/settings`);
    expect(await screen.findByText('Connected to an agent service')).toBeVisible();
    expect(screen.getByText('Off')).toBeVisible();
  });
});
