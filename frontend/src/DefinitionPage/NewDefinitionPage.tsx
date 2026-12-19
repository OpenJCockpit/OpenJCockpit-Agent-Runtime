import { useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router';
import { useTranslation } from '@openjcockpit/i18n';
import { ActionRow, Button, Panel, PanelBody, PanelHeader, PanelTitle } from '@openjcockpit/ui';
import { ActionError } from '../ActionError';
import { NameField } from '../form/NameField';
import { isSlug, template, type DefinitionKind } from '../sections';
import { useAction } from '../useAction';
import { useRuntimePaths, useRuntimeSend, useWriteAccess } from '../useRuntime';
import { MarkdownField } from './MarkdownField';

/** Creates a file from a template that follows the id until the user edits it. */
export function NewDefinitionPage({ kind }: { kind: DefinitionKind }) {
  const { t } = useTranslation('agentRuntime');
  const navigate = useNavigate();
  const paths = useRuntimePaths();
  const canWrite = useWriteAccess();
  const { send } = useRuntimeSend();
  const { run, error, clear, pending } = useAction();
  const [id, setId] = useState('');
  const [edited, setEdited] = useState<string | null>(null);
  const content = edited ?? template(kind, id);

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    void run(
      async () => {
        await send('POST', `definitions/${kind}`, { id, content });
        await navigate(paths.detail(kind, id));
      },
      t('editor.created', { id }),
    );
  }

  return (
    <Panel>
      <PanelHeader>
        <PanelTitle>{t(`kinds.${kind}.add`)}</PanelTitle>
        <Link to={paths.list(kind)}>{t('editor.backToList')}</Link>
      </PanelHeader>
      <PanelBody as="form" onSubmit={onSubmit}>
        <ActionError error={error} onDismiss={clear} />
        <NameField value={id} onChange={setId} />
        <MarkdownField value={content} onChange={setEdited} />
        <ActionRow>
          <Button variant="primary" type="submit" disabled={!canWrite || !isSlug(id) || pending}>
            {t('editor.create')}
          </Button>
        </ActionRow>
      </PanelBody>
    </Panel>
  );
}
