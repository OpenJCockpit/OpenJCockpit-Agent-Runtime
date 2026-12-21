import { lazy, type ComponentType, type LazyExoticComponent } from 'react';
import type { RouteObject } from 'react-router';
import { WithTranslations } from './registerTranslations';
import type { FormKind } from './resources/ResourcePage';
import { RESOURCE_FIELDS } from './resources/resourceFields';
import { RuntimeShell } from './RuntimeShell/RuntimeShell';
import { DEFINITION_KINDS } from './sections';
import { NEW_SEGMENT } from './useRuntime';

/** `lazy` for a named export, so pages need no default export. */
function lazyNamed<K extends string, P>(
  load: () => Promise<Record<K, ComponentType<P>>>,
  name: K,
): LazyExoticComponent<ComponentType<P>> {
  return lazy(async () => ({ default: (await load())[name] }));
}

const DashboardPage = lazyNamed(() => import('./monitoring/DashboardPage'), 'DashboardPage');
const DefinitionsPage = lazyNamed(
  () => import('./DefinitionsPage/DefinitionsPage'),
  'DefinitionsPage',
);
const DefinitionPage = lazyNamed(() => import('./DefinitionPage/DefinitionPage'), 'DefinitionPage');
const NewDefinitionPage = lazyNamed(
  () => import('./DefinitionPage/NewDefinitionPage'),
  'NewDefinitionPage',
);

const ResourcesPage = lazyNamed(() => import('./resources/ResourcesPage'), 'ResourcesPage');
const ResourcePage = lazyNamed(() => import('./resources/ResourcePage'), 'ResourcePage');
const NewResourcePage = lazyNamed(() => import('./resources/NewResourcePage'), 'NewResourcePage');
const A2aRegistryPage = lazyNamed(() => import('./agent/A2aRegistryPage'), 'A2aRegistryPage');
const NewAgentPage = lazyNamed(() => import('./agent/NewAgentPage'), 'NewAgentPage');
const AgentPage = lazyNamed(() => import('./agent/AgentPage'), 'AgentPage');
const ToolsPage = lazyNamed(() => import('./monitoring/ToolsPage'), 'ToolsPage');
const ExecutionsPage = lazyNamed(() => import('./monitoring/ExecutionsPage'), 'ExecutionsPage');
const ExecutionPage = lazyNamed(() => import('./monitoring/ExecutionPage'), 'ExecutionPage');
const ApprovalsPage = lazyNamed(() => import('./monitoring/ApprovalsPage'), 'ApprovalsPage');
const AuditPage = lazyNamed(() => import('./monitoring/AuditPage'), 'AuditPage');
const ConfigurationPage = lazyNamed(
  () => import('./monitoring/ConfigurationPage'),
  'ConfigurationPage',
);

/** Relative to where they are mounted: below a runtime's id in the dashboard, at the root on the runtime itself. */
export const agentRuntimeRoutes: RouteObject[] = [
  {
    element: (
      <WithTranslations>
        <RuntimeShell />
      </WithTranslations>
    ),
    children: [
      { index: true, element: <DashboardPage /> },
      // The keys give every kind, and every file, its own form state.
      ...DEFINITION_KINDS.flatMap((kind): RouteObject[] => [
        { path: kind, element: <DefinitionsPage key={kind} kind={kind} /> },
        { path: `${kind}/${NEW_SEGMENT}`, element: <NewDefinitionPage key={kind} kind={kind} /> },
        { path: `${kind}/:definitionId`, element: <DefinitionPage key={kind} kind={kind} /> },
      ]),
      ...(Object.keys(RESOURCE_FIELDS) as FormKind[]).flatMap((kind): RouteObject[] => [
        {
          path: kind,
          element:
            kind === 'a2a-agents' ? <A2aRegistryPage /> : <ResourcesPage key={kind} kind={kind} />,
        },
        { path: `${kind}/${NEW_SEGMENT}`, element: <NewResourcePage key={kind} kind={kind} /> },
        { path: `${kind}/:resourceId`, element: <ResourcePage key={kind} kind={kind} /> },
      ]),
      { path: 'agent-bindings', element: <ResourcesPage kind="agent-bindings" /> },
      { path: `agent-bindings/${NEW_SEGMENT}`, element: <NewAgentPage /> },
      { path: 'agent-bindings/:resourceId/:tab?', element: <AgentPage /> },
      { path: 'tools', element: <ToolsPage /> },
      { path: 'executions', element: <ExecutionsPage /> },
      { path: 'executions/:executionId', element: <ExecutionPage /> },
      { path: 'approvals', element: <ApprovalsPage /> },
      { path: 'audit', element: <AuditPage /> },
      { path: 'settings', element: <ConfigurationPage /> },
    ],
  },
];
