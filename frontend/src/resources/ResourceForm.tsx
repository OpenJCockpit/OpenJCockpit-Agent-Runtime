import { useTranslation } from '@openjcockpit/i18n';
import { TextAreaField, TextField } from '@openjcockpit/ui';
import { FieldGroup } from '../form/fields';
import styles from '../form/Form.module.scss';
import type { ResourceKind } from '../sections';
import { CommonFields } from './CommonFields';
import { WITH_NOTES, type Field } from './resourceFields';
import { SpecFields } from './SpecFields';
import type { ResourceDraft } from './useResourceDraft';

interface Props {
  kind: ResourceKind;
  fields: Field[];
  draft: ResourceDraft;
  hasValue: boolean | null;
}

/** All settings of one resource except its name. */
export function ResourceForm({ kind, fields, draft, hasValue }: Props) {
  const { t } = useTranslation('agentRuntime');
  const { value } = draft;
  const stored = kind === 'secrets' && value.spec.source === 'STORED';
  return (
    <div className={styles.columns} key={draft.formKey}>
      <FieldGroup title={t('resource.settings')}>
        <SpecFields fields={fields} spec={value.spec} onChange={draft.changeSpec} />
        {stored && (
          <TextField
            type="password"
            autoComplete="new-password"
            label={t('secret.value')}
            hint={hasValue ? t('secret.keep') : t('secret.hint')}
            required={!hasValue}
            value={value.secretValue}
            onChange={(secretValue) => draft.change({ secretValue })}
          />
        )}
        {WITH_NOTES.includes(kind) && (
          <TextAreaField
            label={t('resource.notes')}
            hint={t('resource.notesHint')}
            rows={4}
            value={value.notes}
            onChange={(notes) => draft.change({ notes })}
          />
        )}
      </FieldGroup>
      <FieldGroup title={t('resource.general')}>
        <CommonFields metadata={value.metadata} onChange={draft.changeMetadata} />
      </FieldGroup>
    </div>
  );
}
