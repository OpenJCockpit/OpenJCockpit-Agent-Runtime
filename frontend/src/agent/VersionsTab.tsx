import { useState } from 'react';
import { useFormatters, useTranslation } from '@openjcockpit/i18n';
import {
  ActionRow,
  Actions,
  Button,
  DataTable,
  EmptyState,
  PanelBody,
  StatusChip,
  StatusMessage,
  TextField,
  useConfirmDialog,
  type StatusKind,
} from '@openjcockpit/ui';
import { ActionError } from '../ActionError';
import { RuntimeQuery } from '../RuntimeQuery';
import type { Problem, Publication, Version, VersionStatus } from '../types';
import { useAction } from '../useAction';
import { useAdmin, useRuntimeQuery, useRuntimeSend } from '../useRuntime';

const CHIP: Record<VersionStatus, StatusKind> = {
  DRAFT: 'open',
  VALIDATED: 'review',
  PUBLISHED: 'waiting',
  ACTIVE: 'ok',
  DEPRECATED: 'neutral',
  ARCHIVED: 'neutral',
};

/** What a version can become next. */
const NEXT: Record<VersionStatus, Exclude<VersionStatus, 'DRAFT'>[]> = {
  DRAFT: ['VALIDATED', 'ARCHIVED'],
  VALIDATED: ['PUBLISHED', 'ARCHIVED'],
  PUBLISHED: ['ACTIVE', 'ARCHIVED'],
  ACTIVE: ['DEPRECATED'],
  DEPRECATED: ['ACTIVE', 'ARCHIVED'],
  ARCHIVED: [],
};

/** Checking, publishing and rolling back. A failed step leaves the active version as it is. */
export function VersionsTab({ id }: { id: string }) {
  const { t } = useTranslation('agentRuntime');
  const { formatDateTime } = useFormatters();
  const versions = useRuntimeQuery<Version[]>(`agents/${id}/versions`);
  const { send } = useRuntimeSend();
  const admin = useAdmin();
  const { run, error, clear, pending } = useAction();
  const { confirm, dialog } = useConfirmDialog();
  const [note, setNote] = useState('');
  const [outcome, setOutcome] = useState<{ ok: boolean; problems: Problem[] } | null>(null);

  const execute = (action: () => Promise<{ ok: boolean; problems: Problem[] }>) =>
    run(async () => {
      setOutcome(null);
      setOutcome(await action());
    });
  const change = (path: string, body: object) =>
    execute(async () => {
      const { version, problems } = await send<Publication>('POST', `agents/${id}/${path}`, body);
      if (version) setNote('');
      return { ok: version !== null, problems };
    });
  const check = () =>
    execute(async () => {
      const problems = await send<Problem[]>('POST', `agents/${id}/validation`);
      return { ok: problems.every((problem) => problem.severity === 'WARNING'), problems };
    });

  function move(version: number, status: Exclude<VersionStatus, 'DRAFT'>) {
    const apply = () => change(`versions/${version}/status`, { status });
    if (status !== 'DEPRECATED') return void apply();
    confirm({
      title: t('versions.stopTitle'),
      message: t('versions.stopMessage', { id }),
      confirmLabel: t('versions.to.DEPRECATED'),
      cancelLabel: t('editor.cancel'),
      busyLabel: t('versions.stopping'),
      onConfirm: apply,
    });
  }

  return (
    <PanelBody>
      <ActionError error={error} onDismiss={clear} />
      <StatusMessage>{t('versions.hint')}</StatusMessage>
      {admin && (
        <>
          <TextField label={t('versions.note')} maxLength={512} value={note} onChange={setNote} />
          <ActionRow>
            <Button
              variant="primary"
              disabled={pending}
              onClick={() => void change('publication', { note })}
            >
              {t('versions.publish')}
            </Button>
            <Button
              variant="secondary"
              disabled={pending}
              onClick={() => void change('versions', { note })}
            >
              {t('versions.draft')}
            </Button>
            <Button variant="secondary" disabled={pending} onClick={() => void check()}>
              {t('versions.check')}
            </Button>
          </ActionRow>
        </>
      )}
      <div role="status">
        {outcome && (
          <>
            <StatusMessage variant={outcome.ok ? 'info' : 'error'}>
              {outcome.ok ? t('versions.ok') : t('versions.failed')}
            </StatusMessage>
            <ul>
              {outcome.problems.map(({ severity, field, message }) => (
                <li key={`${field}:${message}`}>
                  <StatusChip
                    label={t(`severity.${severity}`)}
                    kind={severity === 'ERROR' ? 'error' : 'waiting'}
                  />{' '}
                  {field}: {message}
                </li>
              ))}
            </ul>
          </>
        )}
      </div>
      <RuntimeQuery
        query={versions}
        loadFailed={t('versions.loadFailed')}
        isEmpty={(list) => list.length === 0}
        empty={<EmptyState title={t('versions.empty')} hint={t('versions.emptyHint')} />}
      >
        {(list) => (
          <DataTable>
            <thead>
              <tr>
                <th>{t('versions.version')}</th>
                <th>{t('versions.status')}</th>
                <th>{t('versions.created')}</th>
                <th>{t('versions.note')}</th>
                {admin && <th>{t('versions.actions')}</th>}
              </tr>
            </thead>
            <tbody>
              {list.map((row) => (
                <tr key={row.version}>
                  <td title={row.contentHash}>{row.version}</td>
                  <td>
                    <StatusChip label={t(`versionStatus.${row.status}`)} kind={CHIP[row.status]} />
                  </td>
                  <td>
                    {t('versions.by', {
                      date: formatDateTime(row.createdAt),
                      user: row.createdBy,
                    })}
                  </td>
                  <td>{row.note}</td>
                  {admin && (
                    <Actions as="td">
                      {NEXT[row.status].map((status) => (
                        <Button
                          key={status}
                          variant="secondary"
                          disabled={pending}
                          aria-label={`${t(`versions.to.${status}`)} ${row.version}`}
                          onClick={() => move(row.version, status)}
                        >
                          {t(`versions.to.${status}`)}
                        </Button>
                      ))}
                    </Actions>
                  )}
                </tr>
              ))}
            </tbody>
          </DataTable>
        )}
      </RuntimeQuery>
      {dialog}
    </PanelBody>
  );
}
