import { useFormatters, useTranslation } from '@openjcockpit/i18n';
import {
  DataTable,
  EmptyState,
  Panel,
  PanelBody,
  PanelHeader,
  PanelTitle,
  StatusMessage,
} from '@openjcockpit/ui';
import { RuntimeQuery } from '../RuntimeQuery';
import type { AuditEntry } from '../types';
import { useAdmin, useRuntimeQuery } from '../useRuntime';

/** Who changed or decided what. */
export function AuditPage() {
  const { t } = useTranslation('agentRuntime');
  const { formatDateTime } = useFormatters();
  const admin = useAdmin();
  const entries = useRuntimeQuery<AuditEntry[]>(admin ? 'audit' : null);
  return (
    <Panel>
      <PanelHeader>
        <PanelTitle>{t('kinds.audit.title')}</PanelTitle>
      </PanelHeader>
      <PanelBody>
        <StatusMessage>{admin ? t('kinds.audit.hint') : t('adminOnly')}</StatusMessage>
        {admin && (
          <RuntimeQuery
            query={entries}
            loadFailed={t('audit.loadFailed')}
            isEmpty={(list) => list.length === 0}
            empty={<EmptyState title={t('audit.empty')} />}
          >
            {(list) => (
              <DataTable>
                <thead>
                  <tr>
                    <th>{t('audit.at')}</th>
                    <th>{t('audit.user')}</th>
                    <th>{t('audit.action')}</th>
                    <th>{t('audit.subject')}</th>
                    <th>{t('audit.detail')}</th>
                  </tr>
                </thead>
                <tbody>
                  {list.map((entry, index) => (
                    <tr key={index}>
                      <td>{formatDateTime(entry.at)}</td>
                      <td>{entry.principal}</td>
                      <td>{entry.action}</td>
                      <td>
                        {entry.resourceKind}/{entry.resourceId}
                      </td>
                      <td>{entry.detail}</td>
                    </tr>
                  ))}
                </tbody>
              </DataTable>
            )}
          </RuntimeQuery>
        )}
      </PanelBody>
    </Panel>
  );
}
