import { Link } from 'react-router';
import { useFormatters, useTranslation } from '@openjcockpit/i18n';
import { DataTable, PanelBody, StatusChip, StatusMessage } from '@openjcockpit/ui';
import { RuntimeQuery } from '../RuntimeQuery';
import type { ExecutionDetail } from '../types';
import { useAdmin, useRuntimePaths, useRuntimeQuery } from '../useRuntime';
import { EXECUTION_CHIP } from './executionChip';
import { Facts } from './Facts';
import styles from './Monitoring.module.scss';

/** What a run was asked, answered and did. It shows prompts and answers, so only to admins. */
export function ExecutionView({ id }: { id: string }) {
  const { t } = useTranslation('agentRuntime');
  const { formatDateTime, formatTime, formatNumber } = useFormatters();
  const paths = useRuntimePaths();
  const admin = useAdmin();
  const detail = useRuntimeQuery<ExecutionDetail>(admin ? `executions/${id}` : null, (data) =>
    data?.execution.status === 'RUNNING' ? 1500 : false,
  );
  if (!admin) {
    return (
      <PanelBody>
        <StatusMessage>{t('adminOnly')}</StatusMessage>
      </PanelBody>
    );
  }
  return (
    <PanelBody>
      <RuntimeQuery query={detail} loadFailed={t('executions.loadFailed')}>
        {({ execution, events }) => (
          <>
            <div role="status">
              <StatusChip
                label={t(`executionStatus.${execution.status}`)}
                kind={EXECUTION_CHIP[execution.status]}
              />
              {execution.status === 'RUNNING' && (
                <StatusMessage>
                  {t('executions.waiting')}{' '}
                  <Link to={paths.list('approvals')}>{t('kinds.approvals.title')}</Link>
                </StatusMessage>
              )}
            </div>
            {execution.error && (
              <StatusMessage role="alert" variant="error">
                {execution.error}
              </StatusMessage>
            )}
            <Facts
              facts={[
                [t('executions.agent'), execution.agentId],
                [t('executions.version'), execution.agentVersion],
                [t('executions.model'), execution.model],
                [t('executions.user'), `${execution.principal} (${execution.tenantId})`],
                [t('executions.started'), formatDateTime(execution.startedAt)],
                [
                  t('executions.finished'),
                  execution.finishedAt && formatDateTime(execution.finishedAt),
                ],
                [
                  t('executions.usage'),
                  t('executions.usageText', {
                    modelCalls: formatNumber(execution.modelCalls),
                    toolCalls: formatNumber(execution.toolCalls),
                    input: formatNumber(execution.inputTokens),
                    output: formatNumber(execution.outputTokens),
                  }),
                ],
                [t('executions.trace'), execution.traceId],
              ]}
            />
            <h2>{t('executions.input')}</h2>
            <pre className={styles.text}>{execution.input ?? t('executions.notKept')}</pre>
            {execution.output !== null && (
              <>
                <h2>{t('executions.output')}</h2>
                <pre className={styles.text}>{execution.output}</pre>
              </>
            )}
            {events.length > 0 && (
              <>
                <h2>{t('executions.events')}</h2>
                <DataTable>
                  <thead>
                    <tr>
                      <th>{t('executions.at')}</th>
                      <th>{t('executions.event')}</th>
                      <th>{t('executions.subject')}</th>
                      <th>{t('executions.detail')}</th>
                    </tr>
                  </thead>
                  <tbody>
                    {events.map((event, index) => (
                      <tr key={index}>
                        <td>{formatTime(event.at)}</td>
                        <td>{t(`eventTypes.${event.type}`)}</td>
                        <td>{event.subject}</td>
                        <td>{event.detail}</td>
                      </tr>
                    ))}
                  </tbody>
                </DataTable>
              </>
            )}
          </>
        )}
      </RuntimeQuery>
    </PanelBody>
  );
}
