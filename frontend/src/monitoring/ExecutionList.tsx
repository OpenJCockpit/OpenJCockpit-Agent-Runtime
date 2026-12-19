import { Link } from 'react-router';
import { useFormatters, useTranslation } from '@openjcockpit/i18n';
import { DataTable, EmptyState, StatusChip } from '@openjcockpit/ui';
import { RuntimeQuery } from '../RuntimeQuery';
import type { Execution } from '../types';
import { useAdmin, useRuntimePaths, useRuntimeQuery } from '../useRuntime';
import { EXECUTION_CHIP } from './executionChip';

/** The latest 200 runs, of one agent when given. */
export function ExecutionList({ agent }: { agent: string }) {
  const { t } = useTranslation('agentRuntime');
  const { formatDateTime, formatNumber } = useFormatters();
  const paths = useRuntimePaths();
  const admin = useAdmin();
  const executions = useRuntimeQuery<Execution[]>(
    `executions${agent && `?agent=${encodeURIComponent(agent)}`}`,
    () => 5000,
  );
  return (
    <RuntimeQuery
      query={executions}
      loadFailed={t('executions.listFailed')}
      isEmpty={(list) => list.length === 0}
      empty={<EmptyState title={t('executions.empty')} />}
    >
      {(list) => (
        <DataTable>
          <thead>
            <tr>
              <th>{t('executions.started')}</th>
              <th>{t('executions.agent')}</th>
              <th>{t('executions.status')}</th>
              <th>{t('executions.model')}</th>
              <th>{t('executions.tokens')}</th>
              <th>{t('executions.user')}</th>
            </tr>
          </thead>
          <tbody>
            {list.map((row) => (
              <tr key={row.id}>
                <td>
                  {admin ? (
                    <Link to={paths.detail('executions', row.id)}>
                      {formatDateTime(row.startedAt)}
                    </Link>
                  ) : (
                    formatDateTime(row.startedAt)
                  )}
                </td>
                <td>{[row.agentId, row.agentVersion].filter(Boolean).join(' · ')}</td>
                <td>
                  <StatusChip
                    label={t(`executionStatus.${row.status}`)}
                    kind={EXECUTION_CHIP[row.status]}
                    title={row.error ?? undefined}
                  />
                </td>
                <td>{row.model}</td>
                <td>{formatNumber(row.inputTokens + row.outputTokens)}</td>
                <td>{row.principal}</td>
              </tr>
            ))}
          </tbody>
        </DataTable>
      )}
    </RuntimeQuery>
  );
}
