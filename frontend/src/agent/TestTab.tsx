import { useState, type FormEvent } from 'react';
import { useTranslation } from '@openjcockpit/i18n';
import {
  ActionRow,
  Button,
  PanelBody,
  SelectField,
  StatusMessage,
  TextAreaField,
} from '@openjcockpit/ui';
import { ActionError } from '../ActionError';
import { ExecutionView } from '../monitoring/ExecutionView';
import type { Version } from '../types';
import { useAction } from '../useAction';
import { useAdmin, useRuntimeQuery, useRuntimeSend } from '../useRuntime';

/** Runs the saved settings or any version, without publishing it. */
export function TestTab({ id, tenants }: { id: string; tenants: string[] }) {
  const { t } = useTranslation('agentRuntime');
  const versions = useRuntimeQuery<Version[]>(`agents/${id}/versions`).data ?? [];
  const { send } = useRuntimeSend();
  const admin = useAdmin();
  const { run, error, clear, pending } = useAction();
  const [version, setVersion] = useState('');
  const [tenant, setTenant] = useState(tenants[0] ?? '');
  const [message, setMessage] = useState('');
  const [executionId, setExecutionId] = useState<string | null>(null);
  if (!admin) {
    return (
      <PanelBody>
        <StatusMessage>{t('adminOnly')}</StatusMessage>
      </PanelBody>
    );
  }

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    void run(async () => {
      const started = await send<{ executionId: string }>('POST', `agents/${id}/test-runs`, {
        version: version ? Number(version) : null,
        tenant,
        message,
      });
      setExecutionId(started.executionId);
    });
  }

  return (
    <>
      <PanelBody as="form" onSubmit={onSubmit}>
        <ActionError error={error} onDismiss={clear} />
        <StatusMessage>{t('test.hint')}</StatusMessage>
        <SelectField
          label={t('test.version')}
          value={version}
          onChange={setVersion}
          options={[
            { value: '', label: t('test.saved') },
            ...versions.map((row) => ({
              value: String(row.version),
              label: `${row.version} – ${t(`versionStatus.${row.status}`)}`,
            })),
          ]}
        />
        <SelectField
          label={t('test.tenant')}
          value={tenant}
          onChange={setTenant}
          options={tenants.map((value) => ({ value, label: value }))}
        />
        <TextAreaField
          label={t('test.message')}
          required
          rows={5}
          value={message}
          onChange={setMessage}
        />
        <ActionRow>
          <Button variant="primary" type="submit" disabled={pending || !message.trim()}>
            {t('test.run')}
          </Button>
        </ActionRow>
      </PanelBody>
      {executionId && <ExecutionView key={executionId} id={executionId} />}
    </>
  );
}
