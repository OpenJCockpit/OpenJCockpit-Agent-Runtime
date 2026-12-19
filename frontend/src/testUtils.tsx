import { render } from '@testing-library/react';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { vi } from 'vitest';
import { ADMIN_PERMISSION } from '@openjcockpit/hub-contract';
import { FakeHubSession, FakeHubSessionProvider } from '@openjcockpit/hub-contract/testing';
import { createI18n, I18nProvider, type Locale } from '@openjcockpit/i18n';
import { agentRuntimeRoutes } from './agentRuntimeRoutes';
import {
  DEFINITION_KINDS,
  RESOURCE_KINDS,
  type DefinitionKind,
  type ResourceKind,
} from './sections';
import type {
  Dashboard,
  Definition,
  Metadata,
  Resource,
  ResourceView,
  Settings,
  Spec,
} from './types';

export function definition(
  kind: DefinitionKind,
  id: string,
  change: Partial<Definition> = {},
): Definition {
  return {
    kind,
    id,
    name: `Name of ${id}`,
    description: `About ${id}`,
    content: `content of ${id}`,
    revision: 'r1',
    problem: null,
    files: [],
    ...change,
  };
}

export function resource(
  kind: ResourceKind,
  id: string,
  spec: Spec = {},
  {
    metadata,
    usedBy = [],
    hasValue = null,
    ...change
  }: Partial<Omit<Resource, 'metadata'>> & { metadata?: Partial<Metadata> } & Partial<
      Pick<ResourceView, 'usedBy' | 'hasValue'>
    > = {},
): ResourceView {
  return {
    resource: {
      kind,
      id,
      metadata: { name: id, labels: {}, tenants: [], enabled: true, ...metadata },
      spec,
      notes: null,
      revision: 'r1',
      updatedAt: '2026-12-01T10:00:00Z',
      problem: null,
      ...change,
    },
    usedBy,
    hasValue,
  };
}

export const dashboard = (change: Partial<Dashboard> = {}): Dashboard => ({
  executions: {},
  pendingApprovals: 0,
  activeAgents: [],
  providers: {},
  ...change,
});

export const settings = (change: Partial<Settings> = {}): Settings => ({
  integrated: false,
  aiProvider: 'litellm',
  modelRoles: ['agent-chat'],
  guardrails: ['pii-protection'],
  a2a: true,
  a2aBaseUrl: 'https://runtime.example',
  authentication: true,
  secretStorage: true,
  secretEnvNames: ['OPENAI_API_KEY'],
  secretDirectory: '/run/secrets',
  database: 'POSTGRESQL',
  ...change,
});

/** The body of a change to a resource. */
export interface Change {
  metadata: Metadata;
  spec: Spec;
}

interface FakeRuntime {
  files: Definition[];
  resources: ResourceView[];
  /** Other answers, by `METHOD path`. */
  answers: Record<string, unknown>;
  writable: boolean;
  /** `METHOD path` of every request. */
  requests: string[];
  /** The body of every change, by `METHOD path`; the last one wins. */
  bodies: Record<string, unknown>;
  /** Answers the next change with this error instead of carrying it out. */
  fail?: { status: number; body: object };
  /** False: the gateway in front of the runtime answers 502. */
  reachable: boolean;
}

/** Replaces `fetch` with a runtime that keeps everything in memory. */
export function fakeRuntime(files: Definition[] = [], change: Partial<FakeRuntime> = {}) {
  const runtime: FakeRuntime = {
    files,
    resources: [],
    writable: true,
    requests: [],
    bodies: {},
    reachable: true,
    ...change,
    answers: {
      'GET dashboard': dashboard(),
      'GET settings': settings(),
      'GET tools': { tools: [], unavailableServers: {} },
      ...change.answers,
    },
  };

  function answer(method: string, path: string, body: Record<string, unknown>): [unknown, number?] {
    if (`${method} ${path}` in runtime.answers) return [runtime.answers[`${method} ${path}`]];
    const [area, kind, id] = path.split(/[/?]/) as [string, string, string?];
    if (area === 'info') {
      const kinds = [
        ...DEFINITION_KINDS.map((name) => ({
          kind: name,
          count: runtime.files.filter((file) => file.kind === name).length,
        })),
        ...RESOURCE_KINDS.map((name) => ({
          kind: name,
          count: runtime.resources.filter((view) => view.resource.kind === name).length,
        })),
      ];
      return [{ id: 'main', name: 'Runtime one', writable: runtime.writable, kinds }];
    }
    if (area === 'definitions') {
      const all = runtime.files;
      const index = all.findIndex((file) => file.kind === kind && file.id === id);
      if (method === 'POST') {
        const created = definition(kind as DefinitionKind, String(body.id), {
          content: String(body.content),
        });
        all.push(created);
        return [created, 201];
      }
      if (!id) return [all.filter((file) => file.kind === kind)];
      if (index < 0) return [{ message: 'gone' }, 404];
      if (method === 'PUT') {
        all[index] = { ...all[index]!, content: String(body.content), revision: 'r2' };
      }
      if (method === 'DELETE') {
        all.splice(index, 1);
        return [null, 204];
      }
      return [all[index]];
    }
    if (area === 'resources') {
      const all = runtime.resources;
      const index = all.findIndex((view) => view.resource.kind === kind && view.resource.id === id);
      const { metadata, spec, notes } = body as Partial<Resource>;
      if (method === 'POST') {
        const created = resource(kind as ResourceKind, metadata!.name, spec!, { metadata, notes });
        all.push(created);
        return [created, 201];
      }
      if (!id) {
        return [all.map((view) => view.resource).filter((found) => found.kind === kind)];
      }
      if (index < 0) return [{ message: 'gone' }, 404];
      if (method === 'PUT') {
        const old = all[index]!;
        all[index] = {
          ...old,
          resource: {
            ...old.resource,
            metadata: metadata!,
            spec: spec!,
            notes: notes!,
            revision: 'r2',
          },
        };
      }
      if (method === 'DELETE') {
        all.splice(index, 1);
        return [null, 204];
      }
      return [all[index]];
    }
    return [{ message: `no answer for ${method} ${path}` }, 404];
  }

  vi.stubGlobal('fetch', (url: string, init: RequestInit = {}) => {
    const method = init.method ?? 'GET';
    runtime.requests.push(`${method} ${url}`);
    if (!runtime.reachable) return Promise.resolve(new Response('<html>', { status: 502 }));
    const path = url.split('/management/')[1]!;
    const body = (init.body ? JSON.parse(init.body as string) : {}) as Record<string, unknown>;
    if (method !== 'GET') runtime.bodies[`${method} ${path}`] = body;
    let result = answer.bind(null, method, path, body);
    if (method !== 'GET' && runtime.fail) {
      const { status, body: error } = runtime.fail;
      runtime.fail = undefined;
      result = () => [error, status];
    }
    const [found, status = 200] = result();
    return Promise.resolve(new Response(status === 204 ? null : JSON.stringify(found), { status }));
  });
  return runtime;
}

/** Renders the app where the dashboard mounts it (`/runtime-management/main`), or as opened on the runtime itself. */
export function renderApp(
  path = '/runtime-management/main',
  {
    permissions = [ADMIN_PERMISSION],
    locale = 'en',
  }: { permissions?: string[]; locale?: Locale } = {},
) {
  const router = createMemoryRouter(
    path.startsWith('/runtime-management')
      ? [
          { path: '/runtime-management', element: <section data-testid="all-runtimes" /> },
          { path: '/runtime-management/:runtimeId/*', children: agentRuntimeRoutes },
        ]
      : [{ path: '/*', children: agentRuntimeRoutes }],
    { initialEntries: [path] },
  );
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const view = render(
    <I18nProvider i18n={createI18n({ locale, resources: {} })}>
      <QueryClientProvider client={client}>
        <FakeHubSessionProvider session={new FakeHubSession(permissions)}>
          <RouterProvider router={router} />
        </FakeHubSessionProvider>
      </QueryClientProvider>
    </I18nProvider>,
  );
  return { router, client, ...view };
}
