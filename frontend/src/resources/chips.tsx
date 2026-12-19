import { useTranslation } from '@openjcockpit/i18n';
import { StatusChip } from '@openjcockpit/ui';
import type { Dashboard } from '../types';
import { useRuntimeQuery } from '../useRuntime';

/** Which version of an agent runs. */
export function ActiveChip({ id }: { id: string }) {
  const { t } = useTranslation('agentRuntime');
  const dashboard = useRuntimeQuery<Dashboard>('dashboard').data;
  if (!dashboard) return null;
  const active = dashboard.activeAgents.find((agent) => agent.agentId === id);
  return active ? (
    <StatusChip label={t('agent.active', { version: active.version })} kind="ok" />
  ) : (
    <StatusChip label={t('agent.notPublished')} kind="neutral" />
  );
}

/** How the last check of a provider went. */
export function HealthChip({ id }: { id: string }) {
  const { t } = useTranslation('agentRuntime');
  const dashboard = useRuntimeQuery<Dashboard>('dashboard').data;
  if (!dashboard) return null;
  const check = dashboard.providers[id];
  if (!check) return <StatusChip label={t('health.unknown')} kind="neutral" />;
  return check.ok ? (
    <StatusChip label={t('health.ok')} kind="ok" />
  ) : (
    <StatusChip label={t('health.failed')} kind="error" title={check.error ?? undefined} />
  );
}
