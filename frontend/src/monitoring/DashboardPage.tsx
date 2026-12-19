import { Link } from 'react-router';
import { useFormatters, useTranslation } from '@openjcockpit/i18n';
import {
  EmptyState,
  ListRow,
  Panel,
  PanelBody,
  PanelHeader,
  PanelTitle,
  StatusChip,
  TwoColumn,
  buttonClass,
} from '@openjcockpit/ui';
import { HealthChip } from '../resources/chips';
import { RuntimeQuery } from '../RuntimeQuery';
import type { Dashboard, Resource } from '../types';
import { useRuntimeInfo, useRuntimePaths, useRuntimeQuery } from '../useRuntime';
import styles from './Monitoring.module.scss';

/** How the runtime is doing. */
export function DashboardPage() {
  const { t } = useTranslation('agentRuntime');
  const { formatNumber } = useFormatters();
  const paths = useRuntimePaths();
  const dashboard = useRuntimeQuery<Dashboard>('dashboard', () => 15_000);
  const providers = useRuntimeQuery<Resource[]>('resources/llm-providers');
  const info = useRuntimeInfo();
  return (
    <>
      <Panel>
        <PanelHeader>
          <PanelTitle>{t('dashboard.lastDay')}</PanelTitle>
        </PanelHeader>
        <PanelBody>
          <RuntimeQuery query={dashboard} loadFailed={t('dashboard.loadFailed')}>
            {({ executions, pendingApprovals, activeAgents }) => (
              <div className={styles.numbers}>
                {[
                  {
                    label: t('dashboard.completed'),
                    count: executions.COMPLETED ?? 0,
                    to: paths.list('executions'),
                  },
                  {
                    label: t('dashboard.failed'),
                    count: executions.FAILED ?? 0,
                    to: paths.list('executions'),
                  },
                  {
                    label: t('dashboard.running'),
                    count: executions.RUNNING ?? 0,
                    to: paths.list('executions'),
                  },
                  {
                    label: t('dashboard.approvals'),
                    count: pendingApprovals,
                    to: paths.list('approvals'),
                  },
                  {
                    label: t('dashboard.agents'),
                    count: activeAgents.length,
                    to: paths.list('agent-bindings'),
                  },
                ].map(({ label, count, to }) => (
                  <div key={label} className={styles.number}>
                    <strong>{formatNumber(count)}</strong>
                    <Link to={to}>{label}</Link>
                  </div>
                ))}
              </div>
            )}
          </RuntimeQuery>
        </PanelBody>
      </Panel>
      <TwoColumn>
        <Panel>
          <PanelHeader>
            <PanelTitle>{t('dashboard.activeAgents')}</PanelTitle>
          </PanelHeader>
          <PanelBody>
            <RuntimeQuery
              query={dashboard}
              loadFailed={t('dashboard.loadFailed')}
              isEmpty={({ activeAgents }) => activeAgents.length === 0}
              empty={
                <EmptyState
                  title={t('dashboard.noAgents')}
                  hint={t('dashboard.noAgentsHint')}
                  action={
                    <Link
                      className={buttonClass({ variant: 'secondary' })}
                      to={paths.list('agent-bindings')}
                    >
                      {t('kinds.agent-bindings.title')}
                    </Link>
                  }
                />
              }
            >
              {({ activeAgents }) =>
                activeAgents.map((agent) => (
                  <ListRow key={agent.agentId}>
                    <div>
                      <Link to={paths.detail('agent-bindings', agent.agentId)}>
                        {agent.agentId}
                      </Link>
                      <small>{agent.description}</small>
                    </div>
                    <StatusChip label={t('agent.active', { version: agent.version })} kind="ok" />
                  </ListRow>
                ))
              }
            </RuntimeQuery>
          </PanelBody>
        </Panel>
        <Panel>
          <PanelHeader>
            <PanelTitle>{t('kinds.llm-providers.title')}</PanelTitle>
          </PanelHeader>
          <PanelBody>
            <RuntimeQuery
              query={providers}
              loadFailed={t('resource.listFailed')}
              isEmpty={(list) => list.length === 0}
              empty={<EmptyState title={t('dashboard.noProviders')} />}
            >
              {(list) =>
                list.map(({ id, metadata }) => (
                  <ListRow key={id}>
                    <Link to={paths.detail('llm-providers', id)}>{metadata.displayName ?? id}</Link>
                    <HealthChip id={id} />
                  </ListRow>
                ))
              }
            </RuntimeQuery>
          </PanelBody>
        </Panel>
      </TwoColumn>
      <Panel>
        <PanelHeader>
          <PanelTitle>{t('dashboard.resources')}</PanelTitle>
        </PanelHeader>
        <PanelBody>
          <RuntimeQuery query={info} loadFailed={t('dashboard.loadFailed')}>
            {({ kinds }) => (
              <div className={styles.numbers}>
                {kinds.map(({ kind, count }) => (
                  <div key={kind} className={styles.number}>
                    <strong>{formatNumber(count)}</strong>
                    <Link to={paths.list(kind)}>{t(`kinds.${kind}.title`)}</Link>
                  </div>
                ))}
              </div>
            )}
          </RuntimeQuery>
        </PanelBody>
      </Panel>
    </>
  );
}
