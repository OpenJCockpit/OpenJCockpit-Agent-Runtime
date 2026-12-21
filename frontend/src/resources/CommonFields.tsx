import { useTranslation } from '@openjcockpit/i18n';
import { CheckboxField, TextField } from '@openjcockpit/ui';
import { LinesField, PairsField } from '../form/fields';
import type { Metadata } from '../types';

interface Props {
  metadata: Metadata;
  onChange: (part: Partial<Metadata>) => void;
}

/** What every resource has. */
export function CommonFields({ metadata, onChange }: Props) {
  const { t } = useTranslation('agentRuntime');
  return (
    <>
      <TextField
        label={t('common.displayName')}
        value={metadata.displayName ?? ''}
        onChange={(displayName) => onChange({ displayName: displayName || null })}
      />
      <TextField
        label={t('common.description')}
        value={metadata.description ?? ''}
        onChange={(description) => onChange({ description: description || null })}
      />
      <TextField
        label={t('common.version')}
        value={metadata.version ?? ''}
        onChange={(version) => onChange({ version: version || null })}
      />
      <LinesField
        label={t('common.tenants')}
        hint={t('common.tenantsHint')}
        value={metadata.tenants}
        onChange={(tenants) => onChange({ tenants })}
      />
      <PairsField
        label={t('common.labels')}
        hint={t('common.labelsHint')}
        value={metadata.labels}
        onChange={(labels) => onChange({ labels })}
      />
      <CheckboxField
        label={t('common.enabled')}
        hint={t('common.enabledHint')}
        checked={metadata.enabled}
        onChange={(enabled) => onChange({ enabled })}
      />
    </>
  );
}
