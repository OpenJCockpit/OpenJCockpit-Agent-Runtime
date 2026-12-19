import { useTranslation } from '@openjcockpit/i18n';
import type { DefinitionKind, ResourceKind } from '../sections';
import type {
  Dashboard,
  DefinitionSummary,
  Resource,
  Settings,
  Spec,
  ToolInventory,
} from '../types';
import { useRuntimeQuery } from '../useRuntime';

export interface Option {
  value: string;
  label: string;
  hint?: string;
}

/** Where the choices of a field come from. */
export type Source =
  ResourceKind | DefinitionKind | 'modelRoles' | 'secretEnvNames' | 'runtimeTools' | 'models';

const PATHS: Record<Exclude<Source, ResourceKind>, string> = {
  agents: 'definitions/agents',
  skills: 'definitions/skills',
  modelRoles: 'settings',
  secretEnvNames: 'settings',
  runtimeTools: 'tools',
  models: 'dashboard',
};

/** What a field can be set to, or undefined while it loads. */
export function useOptions(source: Source, spec: Spec): Option[] | undefined {
  const { t } = useTranslation('agentRuntime');
  const path = source in PATHS ? PATHS[source as keyof typeof PATHS] : `resources/${source}`;
  const { data } = useRuntimeQuery<unknown>(path);
  const builtIn = useRuntimeQuery<Settings>('settings').data?.guardrails ?? [];
  if (!data) return undefined;
  const plain = (values: string[]) => values.map((value) => ({ value, label: value }));
  switch (source) {
    case 'modelRoles':
      return plain((data as Settings).modelRoles);
    case 'secretEnvNames':
      // NAME_* allows every name that starts so, and is no name itself
      return plain((data as Settings).secretEnvNames.filter((name) => !name.endsWith('*')));
    case 'models':
      return plain((data as Dashboard).providers[String(spec.providerRef)]?.models ?? []);
    case 'runtimeTools':
      return (data as ToolInventory).tools
        .filter((tool) => tool.server === null)
        .map(({ id, description }) => ({ value: id, label: id, hint: description ?? undefined }));
    case 'agents':
    case 'skills':
      return (data as DefinitionSummary[]).map(({ id, name, description, problem }) => ({
        value: id,
        label: name ?? id,
        hint: problem ? t('form.invalid') : (description ?? undefined),
      }));
    default: {
      const resources = (data as Resource[]).map(({ id, metadata, problem }) => ({
        value: id,
        label: metadata.displayName ?? id,
        hint: problem
          ? t('form.invalid')
          : metadata.enabled
            ? (metadata.description ?? undefined)
            : t('form.disabled'),
      }));
      return source === 'guardrails'
        ? [
            ...builtIn.map((id) => ({ value: id, label: id, hint: t('form.builtIn') })),
            ...resources,
          ]
        : resources;
    }
  }
}
