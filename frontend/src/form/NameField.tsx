import { useTranslation } from '@openjcockpit/i18n';
import { TextField } from '@openjcockpit/ui';
import { isSlug } from '../sections';

interface Props {
  value: string;
  onChange: (value: string) => void;
}

/** The id of something new, which becomes its file name. */
export function NameField({ value, onChange }: Props) {
  const { t } = useTranslation('agentRuntime');
  return (
    <TextField
      label={t('editor.id')}
      hint={t('editor.idHint')}
      error={value && !isSlug(value) ? t('editor.idInvalid') : undefined}
      required
      autoComplete="off"
      spellCheck={false}
      value={value}
      onChange={onChange}
    />
  );
}
