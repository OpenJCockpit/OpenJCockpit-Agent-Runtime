import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { axe } from 'vitest-axe';
import { describe, expect, it } from 'vitest';
import { definition, fakeRuntime, renderApp } from './testUtils';

const BASE = '/runtime-management/main';
const editor = () => screen.findByLabelText(/Markdown/);
const button = (name: string) => screen.getByRole('button', { name });
const type = (field: HTMLElement, value: string) => fireEvent.change(field, { target: { value } });

describe('list', () => {
  it('lists files, marks invalid ones and falls back to the file name', async () => {
    fakeRuntime([
      definition('agents', 'qa'),
      definition('agents', 'bare', { description: null }),
      definition('agents', 'broken', {
        name: null,
        description: null,
        problem: 'model is required',
      }),
    ]);
    const { container } = renderApp(`${BASE}/agents`);
    expect(await screen.findByText('About qa')).toBeVisible();
    expect(screen.getByText('bare')).toBeVisible();
    expect(screen.getByRole('link', { name: 'broken' })).toBeVisible();
    expect(screen.getByText('model is required')).toBeVisible();
    expect(screen.getByText('Invalid')).toBeVisible();
    expect((await axe(container)).violations).toEqual([]);
  });

  it('says when there are no files', async () => {
    fakeRuntime();
    renderApp(`${BASE}/skills`);
    expect(await screen.findByText('No files yet')).toBeVisible();
    expect(await screen.findByRole('link', { name: 'Add skill' })).toBeVisible();
  });

  it.each([
    ['a viewer', ['openjcockpit-viewer'], true, /needs the administrator role/],
    ['an admin on a read-only mount', ['openjcockpit-admin'], false, /are read-only/],
  ])('offers %s no changes', async (_, permissions, writable, notice) => {
    fakeRuntime([definition('agents', 'qa')], { writable });
    const { router } = renderApp(`${BASE}/agents`, { permissions });
    expect(await screen.findByText(notice)).toBeVisible();
    expect(screen.queryByRole('link', { name: 'Add agent file' })).not.toBeInTheDocument();
    fireEvent.click(await screen.findByRole('link', { name: 'Name of qa' }));
    expect(await editor()).toHaveAttribute('readonly');
    expect(screen.queryByRole('button', { name: 'Save' })).not.toBeInTheDocument();
    await router.navigate(`${BASE}/agents/_new`);
    type(await screen.findByLabelText(/^Name/), 'x');
    expect(button('Create file')).toBeDisabled();
  });
});

describe('create', () => {
  it('follows the name in the template, creates the file and opens it', async () => {
    const runtime = fakeRuntime();
    const { router } = renderApp(`${BASE}/agents`);
    fireEvent.click(await screen.findByRole('link', { name: 'Add agent file' }));
    const name = await screen.findByLabelText(/^Name/);
    type(name, 'Bad Name');
    expect(screen.getByText(/Use lowercase letters/)).toBeVisible();
    expect(button('Create file')).toBeDisabled();
    type(name, 'triage');
    expect((await editor()) as HTMLTextAreaElement).toHaveDisplayValue(/id: triage/);
    fireEvent.click(button('Create file'));
    expect(await screen.findByText('triage created.')).toBeVisible();
    expect(router.state.location.pathname).toBe(`${BASE}/agents/triage`);
    expect(runtime.files[0]?.content).toContain('id: triage');
  });

  it('keeps edited text when the name changes, and explains a refusal', async () => {
    const runtime = fakeRuntime();
    renderApp(`${BASE}/skills/_new`);
    type(await editor(), 'my own text');
    type(screen.getByLabelText(/^Name/), 'p');
    expect(await editor()).toHaveValue('my own text');
    const refusals = [
      [{ code: 'DEFINITION_INVALID', message: 'name is required' }, /not valid: name is required/],
      [{ code: 'DEFINITION_EXISTS', message: 'x' }, /already exists/],
      [{ message: 'Something else' }, /Something else/],
    ] as const;
    for (const [body, text] of refusals) {
      runtime.fail = { status: 400, body };
      await waitFor(() => expect(button('Create file')).toBeEnabled());
      fireEvent.click(button('Create file'));
      expect(await screen.findByText(text)).toBeVisible();
    }
    fireEvent.click(within(screen.getByRole('alert')).getByRole('button', { name: 'Dismiss' }));
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });
});

describe('edit', () => {
  it('saves the whole file and can undo unsaved changes', async () => {
    const runtime = fakeRuntime([definition('skills', 'p')]);
    const { container } = renderApp(`${BASE}/skills/p`);
    const field = await editor();
    await waitFor(() => expect(field).not.toHaveAttribute('readonly'));
    expect((await axe(container)).violations).toEqual([]);
    fireEvent.submit(field.closest('form')!);
    expect(runtime.requests.some((request) => request.startsWith('PUT'))).toBe(false);
    type(field, 'oops');
    fireEvent.click(button('Undo changes'));
    expect(field).toHaveValue('content of p');
    type(field, 'new');
    type(field, 'new text');
    fireEvent.click(button('Save'));
    expect(await screen.findByText('p saved.')).toBeVisible();
    expect(runtime.files[0]?.content).toBe('new text');
    expect(button('Save')).toBeDisabled();
  });

  it('never overwrites a change made by someone else', async () => {
    const runtime = fakeRuntime([definition('agents', 'qa')]);
    renderApp(`${BASE}/agents/qa`);
    const field = await editor();
    await waitFor(() => expect(field).not.toHaveAttribute('readonly'));
    type(field, 'mine');
    runtime.files[0] = definition('agents', 'qa', { content: 'theirs', revision: 'r9' });
    runtime.fail = { status: 409, body: { code: 'DEFINITION_CHANGED', message: 'x' } };
    fireEvent.click(button('Save'));
    expect(await screen.findByText(/changed since you opened it/)).toBeVisible();
    expect(await screen.findByText(/Someone else changed/)).toBeVisible();
    expect(field).toHaveValue('mine');
    expect(button('Save')).toBeDisabled();
    fireEvent.click(button('Load the current version'));
    expect(field).toHaveValue('theirs');
  });

  it('shows why a file is invalid, also when it cannot be read', async () => {
    fakeRuntime([
      definition('agents', 'huge', {
        name: null,
        content: null,
        revision: null,
        problem: 'too big',
      }),
    ]);
    renderApp(`${BASE}/agents/huge`);
    expect(await screen.findByText('The file is not valid: too big')).toBeVisible();
    expect(screen.getByText('huge')).toBeVisible();
    expect(await editor()).toHaveValue('');
  });

  it('says when a file cannot be loaded', async () => {
    fakeRuntime();
    renderApp(`${BASE}/agents/nope`);
    expect(await screen.findByText('The file could not be loaded.')).toBeVisible();
  });
});

describe('delete', () => {
  it('names everything that goes and returns to the list', async () => {
    const runtime = fakeRuntime([definition('skills', 'lookup', { files: ['references/a.md'] })]);
    const { router } = renderApp(`${BASE}/skills/lookup`);
    expect(await screen.findByText(/not editable here: references\/a.md/)).toBeVisible();
    fireEvent.click(await screen.findByRole('button', { name: 'Delete' }));
    const dialog = screen.getByRole('dialog');
    expect(within(dialog).getByText(/lookup is deleted from the disk/)).toBeVisible();
    expect(within(dialog).getByText(/Also deleted: references\/a.md/)).toBeVisible();
    fireEvent.click(within(dialog).getByRole('button', { name: 'Delete' }));
    expect(await screen.findByText('lookup deleted.')).toBeVisible();
    expect(router.state.location.pathname).toBe(`${BASE}/skills`);
    expect(runtime.files).toEqual([]);
    expect(runtime.requests).toContain(
      'DELETE /api/agent-runtimes/main/management/definitions/skills/lookup?revision=r1',
    );
  });

  it('can delete a file that cannot be read, and reports a lost connection', async () => {
    const runtime = fakeRuntime([definition('agents', 'huge', { content: null, revision: null })]);
    renderApp(`${BASE}/agents/huge`);
    fireEvent.click(await screen.findByRole('button', { name: 'Delete' }));
    const dialog = screen.getByRole('dialog');
    const working = globalThis.fetch;
    globalThis.fetch = () => Promise.reject(new TypeError('Failed to fetch'));
    fireEvent.click(within(dialog).getByRole('button', { name: 'Delete' }));
    expect(await screen.findByText(/Failed to fetch/)).toBeVisible();
    globalThis.fetch = working;
    fireEvent.click(button('Delete'));
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Delete' }));
    expect(await screen.findByText('huge deleted.')).toBeVisible();
    expect(runtime.requests).toContain(
      'DELETE /api/agent-runtimes/main/management/definitions/agents/huge',
    );
  });
});
