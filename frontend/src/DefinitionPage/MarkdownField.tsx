import { useTranslation } from '@openjcockpit/i18n';
import { TextAreaField } from '@openjcockpit/ui';
import styles from './DefinitionPage.module.scss';

interface Props {
  value: string;
  onChange: (value: string) => void;
  readOnly?: boolean;
}

/** The whole file, frontmatter included, exactly as it is on disk. */
export function MarkdownField({ value, onChange, readOnly }: Props) {
  const { t } = useTranslation('agentRuntime');
  return (
    <TextAreaField
      label={t('editor.content')}
      hint={t('editor.contentHint')}
      rows={26}
      spellCheck={false}
      className={styles.code}
      readOnly={readOnly}
      required={!readOnly}
      value={value}
      onChange={onChange}
    />
  );
}
