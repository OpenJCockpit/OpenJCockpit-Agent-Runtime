import { useState } from 'react';
import { Link } from 'react-router';
import { useFormatters, useTranslation } from '@openjcockpit/i18n';
import {
  ActionRow,
  Button,
  DataTable,
  EmptyState,
  Panel,
  PanelBody,
  PanelHeader,
  PanelTitle,
  StatusChip,
  StatusMessage,
  TextField,
  type StatusKind,
} from '@openjcockpit/ui';
import { ActionError } from '../ActionError';
import { FieldGroup } from '../form/fields';
import { RuntimeQuery } from '../RuntimeQuery';
import type { Approval } from '../types';
import { useAction } from '../useAction';
import { useAdmin, useRuntimePaths, useRuntimeQuery, useRuntimeSend } from '../useRuntime';
import { Facts } from './Facts';
import styles from './Monitoring.module.scss';

const CHIP: Record<Approval['status'], StatusKind> = {
  PENDING: 'waiting',
  APPROVED: 'ok',
  REJECTED: 'error',
  EXPIRED: 'neutral',
};

/** Tool calls that wait for a person, and the decisions so far. */
export function ApprovalsPage() {
  const { t } = useTranslation('agentRuntime');
  const { formatDateTime } = useFormatters();
  const admin = useAdmin();
  const approvals = useRuntimeQuery<Approval[]>(admin ? 'approvals' : null, () => 5000);
  return (
    <Panel>
      <PanelHeader>
        <PanelTitle>{t('kinds.approvals.title')}</PanelTitle>
      </PanelHeader>
      <PanelBody>
        <StatusMessage>{admin ? t('kinds.approvals.hint') : t('adminOnly')}</StatusMessage>
        {admin && (
          <RuntimeQuery
            query={approvals}
            loadFailed={t('approvals.loadFailed')}
            isEmpty={(list) => list.length === 0}
            empty={<EmptyState title={t('approvals.empty')} />}
          >
            {(list) => {
              const decided = list.filter((approval) => approval.status !== 'PENDING');
              return (
                <>
                  {list
                    .filter((approval) => approval.status === 'PENDING')
                    .map((approval) => (
                      <PendingApproval key={approval.id} approval={approval} />
                    ))}
                  {decided.length > 0 && (
                    <DataTable>
                      <thead>
                        <tr>
                          <th>{t('approvals.asked')}</th>
                          <th>{t('executions.agent')}</th>
                          <th>{t('approvals.tool')}</th>
                          <th>{t('executions.status')}</th>
                          <th>{t('approvals.decidedBy')}</th>
                          <th>{t('approvals.comment')}</th>
                        </tr>
                      </thead>
                      <tbody>
                        {decided.map((row) => (
                          <tr key={row.id}>
                            <td>{formatDateTime(row.createdAt)}</td>
                            <td>{row.agentId}</td>
                            <td>{row.toolId}</td>
                            <td>
                              <StatusChip
                                label={t(`approvalStatus.${row.status}`)}
                                kind={CHIP[row.status]}
                              />
                            </td>
                            <td>{row.decidedBy}</td>
                            <td>{row.comment}</td>
                          </tr>
                        ))}
                      </tbody>
                    </DataTable>
                  )}
                </>
              );
            }}
          </RuntimeQuery>
        )}
      </PanelBody>
    </Panel>
  );
}

function PendingApproval({ approval }: { approval: Approval }) {
  const { t } = useTranslation('agentRuntime');
  const { formatDateTime } = useFormatters();
  const paths = useRuntimePaths();
  const { send } = useRuntimeSend();
  const { run, error, clear, pending } = useAction();
  const [comment, setComment] = useState('');
  const { id, agentId, toolId } = approval;

  const decide = (approve: boolean) =>
    run(
      async () => void (await send('POST', `approvals/${id}/decision`, { approve, comment })),
      t(approve ? 'approvals.approved' : 'approvals.rejected', { tool: toolId }),
    );
  return (
    <FieldGroup title={t('approvals.question', { agent: agentId, tool: toolId })}>
      <ActionError error={error} onDismiss={clear} />
      <Facts
        facts={[
          [t('approvals.reason'), approval.reason],
          [t('approvals.policy'), approval.policyId],
          [t('executions.user'), `${approval.requestedBy} (${approval.tenantId})`],
          [t('approvals.expires'), formatDateTime(approval.expiresAt)],
        ]}
      />
      <StatusMessage>{t('approvals.input')}</StatusMessage>
      <pre className={styles.text}>{approval.toolInput}</pre>
      <Link to={paths.detail('executions', approval.executionId)}>{t('approvals.execution')}</Link>
      <TextField
        label={t('approvals.comment')}
        maxLength={512}
        value={comment}
        onChange={setComment}
      />
      <ActionRow>
        <Button variant="primary" disabled={pending} onClick={() => void decide(true)}>
          {t('approvals.approve')}
        </Button>
        <Button variant="danger" disabled={pending} onClick={() => void decide(false)}>
          {t('approvals.reject')}
        </Button>
      </ActionRow>
    </FieldGroup>
  );
}
